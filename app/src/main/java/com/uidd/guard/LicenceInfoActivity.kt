package com.uidd.guard

import android.os.Bundle
import android.text.format.DateUtils
import android.widget.Button
import android.widget.TextView
import androidx.appcompat.app.AlertDialog

/** Settings > Licence: who it belongs to, plan, expiry, masked key, and removal. */
class LicenceInfoActivity : BaseActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (licenceRedirected) return
        setContentView(R.layout.activity_licence_info)
        title = "Licence"
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        val l = LicenceManager.saved(this)
        val info = findViewById<TextView>(R.id.info)
        if (!LicenceManager.required) {
            info.text = "This ${BuildConfig.STORE} edition of UIDD Guard does not need a licence key."
            findViewById<Button>(R.id.remove).isEnabled = false
            return
        }
        info.text = if (l == null) "No licence on this phone." else buildString {
            append("Licensed to: ${l.holder.ifBlank { "—" }}\n")
            append("Plan: ${l.plan.ifBlank { "—" }}\n")
            append("Expires: ${l.expiresOn ?: "Never"}\n")
            append("Key: ${LicenceManager.masked(l.key)}\n")
            append("Devices: ${l.devices} of ${l.maxDevices}\n")
            append("Last checked: ${DateUtils.getRelativeTimeSpanString(l.checkedAt)}")
        }
        findViewById<Button>(R.id.remove).setOnClickListener {
            AlertDialog.Builder(this).setTitle("Remove licence from this phone?")
                .setMessage("UIDD Guard will lock until a licence key is entered again. To move the licence to another phone, contact UIDD so the device slot can be freed.")
                .setPositiveButton("Remove") { _, _ -> LicenceManager.remove(this, "The licence was removed from this phone."); LicenceActivity.open(this) }
                .setNegativeButton("Cancel", null).show()
        }
    }
    override fun onSupportNavigateUp(): Boolean { finish(); return true }
}
