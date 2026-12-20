package com.uidd.guard

import android.app.KeyguardManager
import android.app.admin.DevicePolicyManager
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.provider.Telephony
import androidx.documentfile.provider.DocumentFile
import java.io.File
import java.io.InputStream
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Locale

enum class Level(val label: String) { SAFE("SAFE"), INFO("INFO"), REVIEW("REVIEW"), DANGER("HIGH RISK") }

data class ScanResult(
    val title: String,
    val level: Level,
    val detail: String,
    val packageName: String? = null,
    val sha256: String? = null,
    val uri: Uri? = null,
)

/** Known-bad SHA-256 hashes: bundled list plus any list the user imports. */
object HashDb {
    private val hashes = HashMap<String, String>()
    private var loaded = false

    fun load(ctx: Context) {
        if (loaded) return
        ctx.assets.open("malware_hashes.txt").use { addFrom(it) }
        val user = File(ctx.filesDir, "user_hashes.txt")
        if (user.exists()) user.inputStream().use { addFrom(it) }
        loaded = true
    }

    /** Accepts any text where each line contains a 64-char hex SHA-256 (CSV exports work too). */
    fun addFrom(input: InputStream): Int {
        var n = 0
        val re = Regex("\\b([a-fA-F0-9]{64})\\b")
        input.bufferedReader().forEachLine { line ->
            if (line.startsWith("#")) return@forEachLine
            val m = re.find(line) ?: return@forEachLine
            val name = line.substring(m.range.last + 1).trim(' ', ',', '"', '\t').take(60)
            hashes[m.value.lowercase(Locale.ROOT)] = name.ifEmpty { "known malware" }
            n++
        }
        return n
    }

    fun import(ctx: Context, uri: Uri): Int {
        val bytes = ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return 0
        val n = addFrom(bytes.inputStream())
        File(ctx.filesDir, "user_hashes.txt").appendBytes(bytes + "\n".toByteArray())
        return n
    }

    fun lookup(sha: String): String? = hashes[sha]
    fun size() = hashes.size
}

fun sha256(input: InputStream): String {
    val md = MessageDigest.getInstance("SHA-256")
    val buf = ByteArray(1 shl 16)
    while (true) { val r = input.read(buf); if (r <= 0) break; md.update(buf, 0, r) }
    return md.digest().joinToString("") { "%02x".format(it) }
}

/** Public stalkerware indicators (Echap, CC BY 4.0): package names and signing-certificate SHA-1s. */
object Stalkerware {
    private val pkgs = HashMap<String, String>()
    private val certs = HashMap<String, String>()
    @Volatile private var loaded = false
    fun load(ctx: Context) {
        if (loaded) return
        synchronized(this) {
            if (loaded) return
            val updated = File(ctx.filesDir, "stalkerware.tsv")
            (if (updated.exists()) updated.inputStream() else ctx.assets.open("stalkerware.tsv")).bufferedReader().forEachLine { l ->
                if (l.startsWith("#")) return@forEachLine
                val p = l.split('\t'); if (p.size < 3) return@forEachLine
                if (p[0] == "P") pkgs[p[1]] = p[2] else if (p[0] == "C") certs[p[1].uppercase(Locale.ROOT)] = p[2]
            }
            loaded = true
        }
    }
    fun reload(ctx: Context) { synchronized(this) { pkgs.clear(); certs.clear(); loaded = false }; load(ctx) }
    fun byPackage(p: String) = pkgs[p]
    fun byCert(sha1: String) = certs[sha1.uppercase(Locale.ROOT)]
    fun families() = (pkgs.values + certs.values).toSet().size
}

object AppScanner {
    fun certSha1s(pi: PackageInfo): List<String> {
        val sigs = if (Build.VERSION.SDK_INT >= 28) pi.signingInfo?.let { if (it.hasMultipleSigners()) it.apkContentsSigners else it.signingCertificateHistory }
        else @Suppress("DEPRECATION") pi.signatures
        return sigs?.map { s -> MessageDigest.getInstance("SHA-1").digest(s.toByteArray()).joinToString("") { "%02X".format(it) } } ?: emptyList()
    }

    /** Risk from dangerous permission combinations (shared by installed-app and APK-file scans). */
    fun permissionRisk(perms: Set<String>): Pair<Int, List<String>> {
        fun has(vararg ps: String) = ps.any { "android.permission.$it" in perms }
        var score = 0; val reasons = ArrayList<String>()
        if (has("READ_SMS", "RECEIVE_SMS", "SEND_SMS")) { score += 2; reasons += "Can read/send SMS, so it could steal OTP codes" }
        if (has("BIND_ACCESSIBILITY_SERVICE")) { score += 2; reasons += "Has an accessibility service (can read the screen and tap)" }
        if (has("BIND_NOTIFICATION_LISTENER_SERVICE")) { score += 1; reasons += "Can read all notifications" }
        if (has("BIND_DEVICE_ADMIN")) { score += 2; reasons += "Asks for device admin (hard to uninstall)" }
        if (has("SYSTEM_ALERT_WINDOW")) { score += 1; reasons += "Can draw over other apps (overlay attacks)" }
        if (has("REQUEST_INSTALL_PACKAGES")) { score += 1; reasons += "Can install other apps" }
        if (has("READ_CALL_LOG", "PROCESS_OUTGOING_CALLS")) { score += 1; reasons += "Reads your call history" }
        if (has("READ_CONTACTS") && has("INTERNET") && has("READ_SMS")) { score += 1; reasons += "Contacts + SMS + internet (data theft pattern)" }
        if (has("RECORD_AUDIO") && has("CAMERA") && has("ACCESS_FINE_LOCATION") && has("RECEIVE_BOOT_COMPLETED")) {
            score += 2; reasons += "Mic, camera, location and auto-start together (spyware pattern)" }
        if (has("ACCESS_BACKGROUND_LOCATION")) { score += 1; reasons += "Tracks location in the background" }
        if (has("QUERY_ALL_PACKAGES") && has("BIND_ACCESSIBILITY_SERVICE")) { score += 1; reasons += "Watches which apps you use" }
        return score to reasons
    }

    private val TRUSTED_STORES = setOf(
        "com.android.vending", "com.google.android.feedback", "com.sec.android.app.samsungapps",
        "com.huawei.appmarket", "com.xiaomi.market", "com.xiaomi.mipicks", "com.oppo.market",
        "com.heytap.market", "com.vivo.appstore", "com.bbk.appstore", "com.amazon.venezia",
        "com.transsion.phoenix",
    )

    @Suppress("DEPRECATION")
    fun scan(ctx: Context, includeSystem: Boolean, progress: (Int, Int) -> Unit): List<ScanResult> {
        HashDb.load(ctx)
        val pm = ctx.packageManager
        Stalkerware.load(ctx)
        @Suppress("DEPRECATION")
        val flags = PackageManager.GET_PERMISSIONS or (if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES)
        val pkgs = pm.getInstalledPackages(flags)

        val accessibility = (Settings.Secure.getString(ctx.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: "")
        val notifListeners = (Settings.Secure.getString(ctx.contentResolver, "enabled_notification_listeners") ?: "")
        val dpm = ctx.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
        val admins = dpm.activeAdmins?.map { it.packageName }?.toSet() ?: emptySet()
        val smsApp = try { Telephony.Sms.getDefaultSmsPackage(ctx) } catch (_: Exception) { null }

        val out = ArrayList<ScanResult>()
        pkgs.forEachIndexed { i, p ->
            progress(i + 1, pkgs.size)
            val ai = p.applicationInfo ?: return@forEachIndexed
            val isSystem = ai.flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0
            if (p.packageName == ctx.packageName) return@forEachIndexed
            if (isSystem && !includeSystem) return@forEachIndexed
            out += analyse(ctx, pm, p, ai, isSystem, accessibility, notifListeners, admins, smsApp)
        }
        return out.sortedWith(compareByDescending<ScanResult> { it.level.ordinal }.thenBy { it.title.lowercase() })
    }

    @Suppress("DEPRECATION")
    private fun analyse(
        ctx: Context, pm: PackageManager, p: PackageInfo, ai: ApplicationInfo, isSystem: Boolean,
        accessibility: String, notif: String, admins: Set<String>, smsApp: String?,
    ): ScanResult {
        val pkg = p.packageName
        val name = try { pm.getApplicationLabel(ai).toString() } catch (_: Exception) { pkg }
        val perms = p.requestedPermissions?.toSet() ?: emptySet()
        val reasons = ArrayList<String>()
        var score = 0

        val installer = try {
            if (Build.VERSION.SDK_INT >= 30) pm.getInstallSourceInfo(pkg).installingPackageName
            else pm.getInstallerPackageName(pkg)
        } catch (_: Exception) { null }
        val sideloaded = !isSystem && (installer == null || installer !in TRUSTED_STORES)
        if (sideloaded) { score += 2; reasons += "Not installed from an app store (installer: ${installer ?: "unknown"})" }

        if (accessibility.contains("$pkg/")) { score += 3; reasons += "Accessibility service is ON: it can read your screen and tap for you" }
        if (pkg in admins) { score += 3; reasons += "Device admin is active: it can be hard to uninstall" }
        if (notif.contains("$pkg/")) { score += 2; reasons += "Reads all your notifications (OTP codes, messages)" }
        val (pScore, pReasons) = permissionRisk(if (pkg == smsApp) perms.filter { !it.contains("SMS") }.toSet() else perms)
        score += pScore; reasons += pReasons
        val stalker = Stalkerware.byPackage(pkg) ?: AppScanner.certSha1s(p).firstNotNullOfOrNull { Stalkerware.byCert(it) }
        if (stalker != null) { score += 20; reasons.add(0, "KNOWN SPYWARE / STALKERWARE: $stalker (public stalkerware database)") }
        if (!isSystem && pm.getLaunchIntentForPackage(pkg) == null) { score += 2; reasons += "No app icon: it is hidden from your launcher" }
        if (ai.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0) { score += 1; reasons += "Debuggable build" }
        if (ai.targetSdkVersion in 1..25 && !isSystem) { score += 1; reasons += "Targets old Android (${ai.targetSdkVersion}) to dodge permission rules" }

        var sha: String? = null
        try {
            val f = File(ai.sourceDir)
            if (f.canRead() && f.length() < 400L * 1024 * 1024) sha = f.inputStream().use { sha256(it) }
        } catch (_: Exception) {}
        val known = sha?.let { HashDb.lookup(it) }
        if (known != null) { score += 20; reasons.add(0, "MATCHES KNOWN MALWARE HASH: $known") }

        // Being from a trusted store reduces risk from powerful permissions.
        if (!sideloaded && known == null && stalker == null) score = (score - 2).coerceAtLeast(0)

        val level = when {
            known != null || stalker != null || score >= 7 -> Level.DANGER
            score >= 4 -> Level.REVIEW
            score >= 2 -> Level.INFO
            else -> Level.SAFE
        }
        val detail = buildString {
            append(pkg)
            if (isSystem) append(" (system)")
            append("\nRisk score: $score")
            if (reasons.isNotEmpty()) append("\n• " + reasons.joinToString("\n• "))
        }
        return ScanResult(name, level, detail, pkg, sha)
    }
}

object FileScanner {
    private val EICAR = "X5O!P%@AP[4\\PZX54(P^)7CC)7}\$EICAR-STANDARD-ANTIVIRUS-TEST-FILE!\$H+H*"
    private val RISKY_EXT = setOf("apk", "apks", "xapk", "exe", "bat", "cmd", "vbs", "js", "jar", "sh", "scr", "msi", "ps1", "dex")
    private val SAFE_LOOKING = setOf("jpg", "jpeg", "png", "pdf", "doc", "docx", "mp4", "mp3", "txt", "xls", "xlsx")

    fun scan(ctx: Context, tree: Uri, progress: (Int) -> Unit): List<ScanResult> {
        HashDb.load(ctx)
        val root = DocumentFile.fromTreeUri(ctx, tree) ?: return emptyList()
        val out = ArrayList<ScanResult>()
        var count = 0
        fun walk(dir: DocumentFile, depth: Int) {
            if (depth > 12) return
            for (f in dir.listFiles()) {
                if (f.isDirectory) { walk(f, depth + 1); continue }
                count++; progress(count)
                checkFile(ctx, f)?.let { out += it }
            }
        }
        walk(root, 0)
        out.add(0, ScanResult("Folder scan finished", if (out.any { it.level == Level.DANGER }) Level.DANGER else Level.SAFE,
            "$count files checked, ${out.size} flagged. Known-bad hash list: ${HashDb.size()} entries."))
        return out
    }

    private fun checkFile(ctx: Context, f: DocumentFile): ScanResult? {
        val name = f.name ?: return null
        val parts = name.lowercase(Locale.ROOT).split('.')
        val ext = if (parts.size > 1) parts.last() else ""
        val reasons = ArrayList<String>()
        var level = Level.SAFE

        if (parts.size >= 3 && parts[parts.size - 2] in SAFE_LOOKING && ext in RISKY_EXT) {
            level = Level.DANGER; reasons += "Double extension: pretends to be .${parts[parts.size - 2]} but is .$ext"
        }
        if (ext in RISKY_EXT && level != Level.DANGER) {
            level = Level.REVIEW
            reasons += if (ext.startsWith("apk") || ext == "xapk") "App installer: only install if you trust where it came from" else "Executable/script file"
        }

        var sha: String? = null
        if (f.length() in 1..(200L * 1024 * 1024)) {
            try {
                ctx.contentResolver.openInputStream(f.uri)?.use { s ->
                    val head = ByteArray(128)
                    val n = s.read(head)
                    if (n > 0 && String(head, 0, n, Charsets.ISO_8859_1).contains(EICAR)) {
                        level = Level.DANGER; reasons += "EICAR antivirus test file detected"
                    }
                }
                sha = ctx.contentResolver.openInputStream(f.uri)?.use { sha256(it) }
            } catch (_: Exception) {}
        }
        sha?.let { HashDb.lookup(it) }?.let { level = Level.DANGER; reasons.add(0, "MATCHES KNOWN MALWARE HASH: $it") }

        if (level == Level.SAFE) return null
        val detail = "Size: ${f.length() / 1024} KB\n• " + reasons.joinToString("\n• ")
        return ScanResult(name, level, detail, sha256 = sha, uri = f.uri)
    }
}

object DeviceCheck {
    fun run(ctx: Context): List<ScanResult> {
        val out = ArrayList<ScanResult>()
        val km = ctx.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
        out += if (km.isDeviceSecure) ScanResult("Screen lock", Level.SAFE, "A PIN, pattern or password is set.")
        else ScanResult("Screen lock", Level.DANGER, "No secure screen lock. Anyone holding the phone can open it. Set one in Settings › Security.")

        val dev = Settings.Global.getInt(ctx.contentResolver, Settings.Global.DEVELOPMENT_SETTINGS_ENABLED, 0) == 1
        val adb = Settings.Global.getInt(ctx.contentResolver, Settings.Global.ADB_ENABLED, 0) == 1
        out += when {
            adb -> ScanResult("USB debugging", Level.REVIEW, "USB debugging is ON. Turn it off in Developer options when you aren't using it.")
            dev -> ScanResult("Developer options", Level.INFO, "Developer options are enabled, but USB debugging is off.")
            else -> ScanResult("Developer options", Level.SAFE, "Off.")
        }

        val patch = Build.VERSION.SECURITY_PATCH
        try {
            val d = SimpleDateFormat("yyyy-MM-dd", Locale.US).parse(patch)
            val days = ((System.currentTimeMillis() - (d?.time ?: 0)) / 86_400_000L).toInt()
            val lvl = when { days > 365 -> Level.DANGER; days > 180 -> Level.REVIEW; else -> Level.SAFE }
            out += ScanResult("Security patch", lvl, "Patch level $patch ($days days old). Install system updates if available.")
        } catch (_: Exception) {
            out += ScanResult("Security patch", Level.INFO, "Patch level: $patch")
        }

        val suPaths = listOf("/system/bin/su", "/system/xbin/su", "/sbin/su", "/system/app/Superuser.apk", "/data/local/xbin/su", "/data/local/bin/su", "/system/sd/xbin/su")
        val rooted = suPaths.any { File(it).exists() } || (Build.TAGS?.contains("test-keys") == true)
        out += if (rooted) ScanResult("Root", Level.REVIEW, "Root/test-keys indicators found. Rooted phones are easier for malware to take over.")
        else ScanResult("Root", Level.SAFE, "No root indicators found.")

        @Suppress("DEPRECATION")
        if (Build.VERSION.SDK_INT < 26) {
            val unknown = Settings.Secure.getInt(ctx.contentResolver, Settings.Secure.INSTALL_NON_MARKET_APPS, 0) == 1
            out += ScanResult("Unknown sources", if (unknown) Level.REVIEW else Level.SAFE,
                if (unknown) "Installing apps from unknown sources is allowed." else "Blocked.")
        } else {
            out += ScanResult("Unknown sources", Level.INFO, "On Android 8+, this is allowed per app. Check Settings › Apps › Special access › Install unknown apps and turn off anything you don't recognise.")
        }

        out += ScanResult("Android version", if (Build.VERSION.SDK_INT < 28) Level.REVIEW else Level.SAFE,
            "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}) on ${Build.MANUFACTURER} ${Build.MODEL}")
        return out
    }
}
