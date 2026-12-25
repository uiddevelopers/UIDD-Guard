package com.uidd.guard

import android.os.Bundle
import android.text.format.DateUtils
import android.widget.Button
import android.widget.TextView
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class UpdatesActivity : BaseActivity() {
    private lateinit var info: TextView
    private lateinit var log: TextView
    private lateinit var install: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (licenceRedirected) return
        setContentView(R.layout.activity_updates)
        title = "Updates"
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        info = findViewById(R.id.info); log = findViewById(R.id.log); install = findViewById(R.id.install)
        findViewById<Button>(R.id.check).setOnClickListener { check() }
        if (!BuildConfig.SELF_UPDATE) findViewById<Button>(R.id.github).text = "Open UIDD Guard on Google Play"
        findViewById<Button>(R.id.github).setOnClickListener {
            if (!BuildConfig.SELF_UPDATE) {
                try { startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("market://details?id=$packageName"))) }
                catch (_: Exception) { startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("https://play.google.com/store/apps/details?id=$packageName"))) }
                return@setOnClickListener
            }
            startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(Updater.releasesPage(this))))
        }
        install.setOnClickListener {
            val j = Updater.pending(this) ?: return@setOnClickListener
            install.isEnabled = false; install.text = "Downloading…"
            lifecycleScope.launch {
                val err = withContext(Dispatchers.IO) { try { Updater.downloadAndInstall(this@UpdatesActivity, j); null } catch (e: Exception) { e.message } }
                install.isEnabled = true; install.text = "Install update"
                err?.let { log.text = it }
            }
        }
        refresh()
    }
    override fun onSupportNavigateUp(): Boolean { finish(); return true }

    private fun ago(t: Long) = if (t == 0L) "never" else DateUtils.getRelativeTimeSpanString(t).toString()

    private fun refresh() {
        Stalkerware.load(this)
        val v = packageManager.getPackageInfo(packageName, 0).versionName
        val pend = Updater.pending(this)
        info.text = "App version: $v\nAI model version: ${Updater.modelVersion(this)}\n" +
            "Spyware database: ${Stalkerware.families()} families, updated ${ago(Updater.lastDbUpdate(this))}\n" +
            "Last update check: ${ago(Updater.lastCheck(this))}\n" +
            "Automatic updates: ${if (Updater.autoEnabled(this)) "ON (daily${if (Updater.wifiOnly(this)) ", Wi-Fi only" else ""})" else "OFF"}\n" +
            (if (BuildConfig.SELF_UPDATE) "Update source: GitHub Releases, ${Updater.repo(this)}"
             else "App updates: Google Play\nAI model & database updates: GitHub, ${Updater.repo(this)}")
        if (pend != null) {
            install.visibility = android.view.View.VISIBLE
            log.text = "Version ${pend.optString("versionName")} is available.\n${pend.optString("notes")}"
        } else install.visibility = android.view.View.GONE
    }

    private fun check() {
        log.text = "Checking for updates…"
        lifecycleScope.launch {
            val res = withContext(Dispatchers.IO) { Updater.runAll(this@UpdatesActivity) }
            log.text = res.joinToString("\n") { "• $it" }
            refresh()
            if (Updater.pending(this@UpdatesActivity) != null) log.append("\n\nTap 'Install update' to get the new version.")
        }
    }
}
