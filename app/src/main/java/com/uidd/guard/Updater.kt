package com.uidd.guard

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import androidx.preference.PreferenceManager
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Self-updating:
 *  • Spyware database: refreshed daily from the public Echap stalkerware-indicators repository.
 *  • App + AI model: from the latest GitHub Release of UIDD's repository.
 *      - APK asset (*.apk) → offered as an app update (one tap; Android confirms the install)
 *      - detector.onnx (+ labels.json) assets → AI model installed automatically
 *    Each asset's SHA-256 digest from GitHub is verified before use.
 */
object Updater {
    const val DEFAULT_REPO = "uiddevelopers/UIDD-Guard"
    private const val IOC_URL = "https://raw.githubusercontent.com/AssoEchap/stalkerware-indicators/master/ioc.yaml"
    private const val WORK = "uidd_guard_auto_update"

    private fun p(c: Context) = PreferenceManager.getDefaultSharedPreferences(c)
    fun repo(c: Context): String = p(c).getString("update_repo", DEFAULT_REPO)?.trim()
        ?.removePrefix("https://github.com/")?.removeSuffix(".git")?.trim('/')?.takeIf { it.count { ch -> ch == '/' } == 1 } ?: DEFAULT_REPO
    fun releasesPage(c: Context) = "https://github.com/${repo(c)}/releases"
    fun autoEnabled(c: Context) = p(c).getBoolean("auto_update", true)
    fun wifiOnly(c: Context) = p(c).getBoolean("wifi_only", false)
    fun lastDbUpdate(c: Context) = p(c).getLong("db_updated", 0L)
    fun lastCheck(c: Context) = p(c).getLong("last_check", 0L)
    fun modelVersion(c: Context): String = p(c).getString("model_tag", null) ?: "built-in"
    fun pending(c: Context): JSONObject? = if (!BuildConfig.SELF_UPDATE) null else p(c).getString("pending_update", null)?.let { try { JSONObject(it) } catch (_: Exception) { null } }

    fun schedule(c: Context) {
        val wm = WorkManager.getInstance(c)
        if (!autoEnabled(c)) { wm.cancelUniqueWork(WORK); return }
        val req = PeriodicWorkRequestBuilder<UpdateWorker>(24, TimeUnit.HOURS)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(if (wifiOnly(c)) NetworkType.UNMETERED else NetworkType.CONNECTED).build())
            .build()
        wm.enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.UPDATE, req)
    }

    /** "2.10.1" > "2.9" etc. */
    fun newer(a: String, b: String): Boolean {
        val x = a.trimStart('v', 'V').split('.', '-').map { it.toIntOrNull() ?: 0 }
        val y = b.trimStart('v', 'V').split('.', '-').map { it.toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(x.size, y.size)) { val d = x.getOrElse(i) { 0 } - y.getOrElse(i) { 0 }; if (d != 0) return d > 0 }
        return false
    }

    private fun get(url: String, timeoutMs: Int = 20000): HttpURLConnection {
        require(url.startsWith("https://")) { "Updates must use HTTPS" }
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = timeoutMs; c.readTimeout = timeoutMs * 3
        c.setRequestProperty("User-Agent", "UIDD-Guard")
        c.setRequestProperty("Accept", if (url.contains("api.github.com")) "application/vnd.github+json" else "*/*")
        if (c.responseCode !in 200..299) throw IllegalStateException("HTTP ${c.responseCode} from ${URL(url).host}")
        return c
    }

    private fun download(url: String, out: File, expectSha: String?) {
        val tmp = File(out.path + ".part")
        get(url, 30000).inputStream.use { i -> tmp.outputStream().use { i.copyTo(it) } }
        if (!expectSha.isNullOrBlank()) {
            val sha = tmp.inputStream().use { sha256(it) }
            if (!sha.equals(expectSha.trim(), true)) { tmp.delete(); throw SecurityException("Checksum mismatch, update rejected") }
        }
        out.delete(); tmp.renameTo(out)
    }

    /** Downloads and parses the stalkerware IOC YAML into the TSV format the scanner uses. */
    fun updateThreatDb(c: Context): String {
        val yaml = get(IOC_URL).inputStream.bufferedReader().readText()
        val sb = StringBuilder("# Source: github.com/AssoEchap/stalkerware-indicators (CC BY 4.0)\n")
        var name = "?"; var key = ""; var p = 0; var cc = 0
        for (raw in yaml.lineSequence()) {
            when {
                Regex("^- name\\s*:.*").matches(raw) -> { name = raw.substringAfter(":").trim(); key = "" }
                Regex("^  (\\w+):\\s*$").matches(raw) -> key = raw.trim().removeSuffix(":")
                Regex("^ {2,6}- .+").matches(raw) -> {
                    val v = raw.trim().removePrefix("- ").trim().trim('\'', '"')
                    if (key == "packages") { sb.append("P\t$v\t$name\tstalkerware\n"); p++ }
                    else if (key == "certificates") { sb.append("C\t${v.uppercase(Locale.ROOT)}\t$name\tstalkerware\n"); cc++ }
                }
                Regex("^  \\w+:.+").matches(raw) -> key = ""
            }
        }
        if (p < 50) throw IllegalStateException("Downloaded list looked wrong; kept the old one")
        File(c.filesDir, "stalkerware.tsv").writeText(sb.toString())
        Stalkerware.reload(c)
        p(c).edit().putLong("db_updated", System.currentTimeMillis()).apply()
        return "Spyware database updated: $p packages, $cc certificates"
    }

    private fun currentModelSha(c: Context): String {
        p(c).getString("model_sha", null)?.let { return it }
        val f = File(c.filesDir, "models/detector.onnx")
        val sha = (if (f.exists()) f.inputStream() else c.assets.open("detector.onnx")).use { sha256(it) }
        p(c).edit().putString("model_sha", sha).apply()
        return sha
    }

    /** Reads the latest GitHub Release. Installs AI model updates automatically; app updates need one tap. */
    fun checkAppAndModel(c: Context): List<String> {
        val msgs = ArrayList<String>()
        val rel = JSONObject(get("https://api.github.com/repos/${repo(c)}/releases/latest").inputStream.bufferedReader().readText())
        p(c).edit().putLong("last_check", System.currentTimeMillis()).apply()
        val tag = rel.optString("tag_name")
        val assets = rel.optJSONArray("assets")
        fun asset(pred: (String) -> Boolean): JSONObject? {
            if (assets == null) return null
            for (i in 0 until assets.length()) { val a = assets.getJSONObject(i); if (pred(a.optString("name").lowercase(Locale.ROOT))) return a }
            return null
        }
        fun digest(a: JSONObject?) = a?.optString("digest")?.removePrefix("sha256:")?.takeIf { it.length == 64 } ?: ""

        val currentName = c.packageManager.getPackageInfo(c.packageName, 0).versionName ?: "0"
        val apk = asset { it.endsWith(".apk") }
        if (!BuildConfig.SELF_UPDATE) {
            // Google Play version: Play installs app updates, so never download or offer an APK.
            p(c).edit().remove("pending_update").apply()
            msgs += "App updates are installed by Google Play (installed: $currentName)"
        } else if (apk != null && newer(tag, currentName)) {
            val j = JSONObject().put("versionName", tag.trimStart('v', 'V')).put("notes", rel.optString("body").take(1500))
                .put("apkUrl", apk.getString("browser_download_url")).put("apkSha256", digest(apk))
            p(c).edit().putString("pending_update", j.toString()).apply()
            msgs += "New app version $tag is available on GitHub"
        } else { p(c).edit().remove("pending_update").apply(); msgs += "App is up to date ($currentName, latest release $tag)" }

        val model = asset { it == "detector.onnx" }
        val mSha = digest(model)
        if (model != null && mSha.isNotEmpty() && !mSha.equals(currentModelSha(c), true)) {
            val dir = File(c.filesDir, "models").apply { mkdirs() }
            val labels = asset { it == "labels.json" }
            if (labels != null) download(labels.getString("browser_download_url"), File(dir, "labels.json"), digest(labels))
            download(model.getString("browser_download_url"), File(dir, "detector.onnx"), mSha)
            p(c).edit().putString("model_sha", mSha).putString("model_tag", tag).apply()
            Detector.reset()
            msgs += "AI model updated from release $tag"
        } else msgs += "AI model is up to date (${modelVersion(c)})"
        return msgs
    }

    fun runAll(c: Context): List<String> {
        val out = ArrayList<String>()
        out += try { updateThreatDb(c) } catch (e: Exception) { "Spyware database: ${e.message}" }
        out += try { checkAppAndModel(c) } catch (e: Exception) {
            listOf("App/model check: " + (if (e.message?.contains("404") == true) "no release published yet on github.com/${repo(c)}" else e.message ?: "GitHub not reachable"))
        }
        return out
    }

    /** Downloads the new APK (checksum-verified) and opens Android's installer. */
    fun downloadAndInstall(c: Context, j: JSONObject) {
        check(BuildConfig.SELF_UPDATE) { "App updates come from Google Play" }
        if (Build.VERSION.SDK_INT >= 26 && !c.packageManager.canRequestPackageInstalls()) {
            c.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${c.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            throw IllegalStateException("Allow 'Install unknown apps' for UIDD Guard, then tap Install again")
        }
        val dir = File(c.cacheDir, "updates").apply { mkdirs() }
        val apk = File(dir, "UIDD-Guard-update.apk")
        download(j.getString("apkUrl"), apk, j.optString("apkSha256"))
        val uri = FileProvider.getUriForFile(c, c.packageName + ".files", apk)
        c.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}

class UpdateWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result { Updater.runAll(applicationContext); return Result.success() }
}
