package com.uidd.guard

import android.content.Context
import android.os.Bundle
import android.view.ViewGroup
import android.view.WindowManager
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.appcompat.app.AppCompatActivity
import androidx.preference.PreferenceManager
import java.io.File

object Prefs {
    private fun p(c: Context) = PreferenceManager.getDefaultSharedPreferences(c)
    fun anonymous(c: Context) = p(c).getBoolean("anonymous", false)
    fun setAnonymous(c: Context, v: Boolean) = p(c).edit().putBoolean("anonymous", v).apply()
    fun alarmSound(c: Context) = p(c).getBoolean("alarm_sound", true)
    fun vibrate(c: Context) = p(c).getBoolean("vibrate", true)
    fun saveAlertPhotos(c: Context) = p(c).getBoolean("save_alert_photos", true) && !anonymous(c)
    fun intruderDefault(c: Context) = p(c).getBoolean("intruder_default", false)
    fun autoDeleteDays(c: Context) = p(c).getString("auto_delete", "0")?.toIntOrNull() ?: 0
    /** Added to every confidence threshold: low = stricter, high = more detections. */
    fun thresholdOffset(c: Context) = when (p(c).getString("sensitivity", "normal")) { "low" -> 0.1f; "high" -> -0.08f; else -> 0f }

    fun wipeTemp(c: Context) {
        c.cacheDir.listFiles()?.forEach { f -> if (f.name.startsWith("analyze_") || f.name.startsWith("lab_input") || f.name == "anon") f.deleteRecursively() }
    }

    fun autoDelete(c: Context) {
        val days = autoDeleteDays(c); if (days <= 0) return
        val cutoff = System.currentTimeMillis() - days * 86_400_000L
        File(c.filesDir, "reports").listFiles()?.filter { it.lastModified() < cutoff }?.forEach { it.deleteRecursively() }
    }
}

/** Every screen: blocks screenshots and hides content in Recents while Anonymous mode is on. */
open class BaseActivity : AppCompatActivity() {
    /** True when this screen was closed because the app has no valid licence; subclasses return early. */
    protected var licenceRedirected = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        applySecure()
        licenceGate()
    }

    /** Every screen except activation asks the same source: is the app licensed? */
    private fun licenceGate(): Boolean {
        if (this is LicenceActivity || LicenceManager.isLicensed(this)) return true
        licenceRedirected = true
        LicenceActivity.open(this)
        finish()
        return false
    }
    override fun onPostCreate(savedInstanceState: Bundle?) {
        super.onPostCreate(savedInstanceState)
        if (licenceRedirected) return
        // Android 15+ draws apps edge-to-edge. Pad the window's root by the system bars, display cutout
        // and keyboard so the action bar and content never sit under the status/navigation bars.
        val root = (window.decorView as ViewGroup).getChildAt(0) ?: return
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val b = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout() or WindowInsetsCompat.Type.ime())
            v.setPadding(b.left, b.top, b.right, b.bottom)
            WindowInsetsCompat.CONSUMED
        }
        ViewCompat.requestApplyInsets(root)
    }
    override fun onResume() { super.onResume(); applySecure(); if (!licenceRedirected) licenceGate() }
    private fun applySecure() {
        if (Prefs.anonymous(this)) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
    }
}
