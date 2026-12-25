package com.uidd.guard

import android.os.Build
import android.os.Bundle
import android.text.Html
import android.widget.TextView
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** "Details" (app, AI model, databases, storage, device) and "About this system" pages. */
class InfoActivity : BaseActivity() {
    companion object {
        const val EXTRA_PAGE = "page"; const val PAGE_DETAILS = "details"; const val PAGE_SYSTEM = "system"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (licenceRedirected) return
        setContentView(R.layout.activity_info)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        val body = findViewById<TextView>(R.id.body)
        if (intent.getStringExtra(EXTRA_PAGE) == PAGE_SYSTEM) {
            title = "About this system"
            body.text = Html.fromHtml(SYSTEM, Html.FROM_HTML_MODE_COMPACT)
        } else {
            title = "Details"
            body.text = "Loading…"
            lifecycleScope.launch {
                val html = withContext(Dispatchers.IO) { details() }
                body.text = Html.fromHtml(html, Html.FROM_HTML_MODE_COMPACT)
            }
        }
    }
    override fun onSupportNavigateUp(): Boolean { finish(); return true }

    private fun h(t: String) = "<br><b><font color='#38BDF8'>$t</font></b><br>"
    private fun size(b: Long) = if (b > 1 shl 20) "%.1f MB".format(b / 1048576.0) else "${b / 1024} KB"

    private fun details(): String {
        val pi = packageManager.getPackageInfo(packageName, 0)
        HashDb.load(this); Stalkerware.load(this)
        val labels = try { assets.open("labels.json").bufferedReader().readText().count { it == ',' } + 1 } catch (_: Exception) { 0 }
        val model = try { assets.openFd("detector.onnx").length } catch (_: Exception) { 0L }
        val reports = File(filesDir, "reports").listFiles()?.filter { it.isDirectory } ?: emptyList()
        val used = reports.sumOf { d -> d.walkTopDown().filter { it.isFile }.sumOf { it.length() } }
        val cache = cacheDir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
        return buildString {
            append(h("Application"))
            append("Name: UIDD Guard<br>Version: ${pi.versionName} (${BuildConfig.STORE} edition)<br>Package: $packageName<br>Developer: UIDD — UI Designers and Developers<br>")
            append(h("AI models"))
            append("Object detector: YOLOv8-s, Open Images V7<br>Object types: $labels<br>Model size: ${size(model)}<br>")
            append("Text reading (OCR), scene labels (400+), extra objects, QR/barcodes: Google ML Kit (on-device)<br>")
            append(h("Security databases"))
            append("Known spyware families: ${Stalkerware.families()}<br>Known-malware hashes: ${HashDb.size()} (import more in the scanner)<br>Spyware source: Echap stalkerware-indicators<br>")
            append(h("Storage"))
            append("Saved reports: ${reports.size} (${size(used)})<br>Temporary files: ${size(cache)}<br>Auto-delete reports: ${Prefs.autoDeleteDays(this@InfoActivity).let { if (it == 0) "never" else "after $it days" }}<br>")
            append(h("Privacy"))
            append("Anonymous mode: ${if (Prefs.anonymous(this@InfoActivity)) "ON" else "OFF"}<br>Data uploaded: none (all analysis is on this phone)<br>")
            append(h("This device"))
            append("${Build.MANUFACTURER} ${Build.MODEL}<br>Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})<br>Security patch: ${Build.VERSION.SECURITY_PATCH}<br>CPU: ${Build.SUPPORTED_ABIS.firstOrNull()}<br>")
        }
    }

    private val SYSTEM = """
<b><font color='#38BDF8'>What is UIDD Guard?</font></b><br>
An all-in-one AI security toolkit for Android, developed by UIDD. It combines an AI detection camera, photo and file forensics, and malware/spyware scanning in one app. Everything runs <b>on your phone</b>. No photos, files or results are uploaded.<br>
<br><b><font color='#38BDF8'>📷 AI Detection Camera</font></b><br>
Detects 601 kinds of objects live (people, weapons, electronics, furniture, animals, vehicles…). Weapons such as knives, guns and swords trigger an alarm, a vibration and a saved alert photo. <b>Intruder mode</b> also alerts on any person or bag. <b>Analyze</b> takes a full-quality photo and makes a detailed report.<br>
<br><b><font color='#38BDF8'>🖼 Photo &amp; Screenshot Analysis</font></b><br>
Finds every object, reads all text, and reads laptop/phone screens: which apps are open, URLs, searches, which AI tool is in use (ChatGPT, Gemini, Claude…), files, code, emails, phone numbers and prices. Also scans QR codes for risky links and warns when passwords or OTPs are visible.<br>
<br><b><font color='#38BDF8'>🧪 Files Lab</font></b><br>
Analyzes any file: the real file type vs its name, fake extensions, PDF JavaScript/launch actions, Office macros and remote templates, archives with hidden programs, APK permissions and spyware signatures, malware patterns (PowerShell, ransomware notes, keyloggers…), photo GPS/EXIF, data hidden after the image, embedded files and steganography. Videos are scanned frame by frame with AI. <b>Remove hidden data</b> saves a clean copy of a photo.<br>
<br><b><font color='#38BDF8'>🛡 Malware &amp; Spyware Scanner</font></b><br>
Checks installed apps against a public database of known stalkerware families (by package name and signing certificate), and scores warning signs: accessibility abuse, device admin, notification and SMS access, hidden icons, apps from outside stores. It also scans folders for dangerous files and checks screen lock, USB debugging, root and security patches.<br>
<br><b><font color='#38BDF8'>📄 Reports</font></b><br>
Every analysis becomes a PDF report with the UIDD Guard branding that you can share. You can turn on auto-delete in Settings.<br>
<br><b><font color='#38BDF8'>🕶 Anonymous mode</font></b><br>
Saves nothing (no reports, no alert photos), wipes temporary files, blocks screenshots of the app and hides it in Recent apps.<br>
<br><b><font color='#38BDF8'>Limits</font></b><br>
AI can be wrong, so check important results yourself. The scanner finds known spyware and warning signs. It is not a replacement for Google Play Protect. Text reading works best with clear, close photos of English text.<br>
<br><b><font color='#38BDF8'>Credits &amp; licences</font></b><br>
• YOLOv8 by Ultralytics (AGPL-3.0), trained on Google Open Images V7<br>
• Google ML Kit · ONNX Runtime (MIT) · Android CameraX<br>
• Stalkerware indicators by Echap (CC BY 4.0)<br>
<br>Privacy policy: github.com/uiddevelopers/UIDD-Guard/blob/main/docs/PRIVACY.md<br>
<br>© UIDD — UI Designers and Developers · uiddevelopers.com
"""
}
