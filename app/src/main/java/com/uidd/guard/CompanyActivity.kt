package com.uidd.guard

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Button

class CompanyActivity : BaseActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (licenceRedirected) return
        setContentView(R.layout.activity_company)
        title = "About UIDD"
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        fun link(id: Int, uri: String) = findViewById<Button>(id).setOnClickListener {
            try { startActivity(Intent(if (uri.startsWith("tel:")) Intent.ACTION_DIAL else Intent.ACTION_VIEW, Uri.parse(uri))) } catch (_: Exception) {}
        }
        link(R.id.web, "https://uiddevelopers.com")
        link(R.id.email, "mailto:uiddevelopersoffice@gmail.com?subject=UIDD%20Guard")
        link(R.id.call, "tel:+94764353012")
        link(R.id.whatsapp, "https://wa.me/94764353012")
        link(R.id.facebook, "https://www.facebook.com/profile.php?id=61575013245619")
        link(R.id.instagram, "https://instagram.com/uiddevelopers")
    }
    override fun onSupportNavigateUp(): Boolean { finish(); return true }
}
