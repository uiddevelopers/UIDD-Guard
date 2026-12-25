package com.uidd.guard

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.ActionBarDrawerToggle
import androidx.appcompat.app.AlertDialog
import androidx.core.view.GravityCompat
import androidx.drawerlayout.widget.DrawerLayout
import androidx.exifinterface.media.ExifInterface
import androidx.lifecycle.lifecycleScope
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.navigation.NavigationView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

class MainActivity : BaseActivity() {
    private lateinit var drawer: DrawerLayout
    private lateinit var nav: NavigationView

    private val pickImage = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) lifecycleScope.launch {
            val f = withContext(Dispatchers.IO) { try { importImage(this@MainActivity, uri) } catch (_: Exception) { null } }
            if (f == null) Toast.makeText(this@MainActivity, "Could not open that image", Toast.LENGTH_LONG).show()
            else startActivity(Intent(this@MainActivity, ReportActivity::class.java)
                .putExtra(ReportActivity.EXTRA_IMAGE, f.path).putExtra(ReportActivity.EXTRA_SOURCE, "Gallery image"))
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (licenceRedirected) return
        setContentView(R.layout.activity_main)
        val toolbar = findViewById<MaterialToolbar>(R.id.toolbar)
        setSupportActionBar(toolbar)
        drawer = findViewById(R.id.drawer)
        nav = findViewById(R.id.nav)
        val toggle = ActionBarDrawerToggle(this, drawer, toolbar, R.string.open, R.string.close)
        drawer.addDrawerListener(toggle); toggle.syncState()
        toggle.drawerArrowDrawable.color = getColor(R.color.accent)

        nav.setNavigationItemSelectedListener { item ->
            when (item.itemId) {
                R.id.nav_home -> {}
                R.id.nav_teach -> startActivity(Intent(this, TeachActivity::class.java))
                R.id.nav_updates -> startActivity(Intent(this, UpdatesActivity::class.java))
                R.id.nav_about -> startActivity(Intent(this, CompanyActivity::class.java))
                R.id.nav_details -> startActivity(Intent(this, InfoActivity::class.java).putExtra(InfoActivity.EXTRA_PAGE, InfoActivity.PAGE_DETAILS))
                R.id.nav_system -> startActivity(Intent(this, InfoActivity::class.java).putExtra(InfoActivity.EXTRA_PAGE, InfoActivity.PAGE_SYSTEM))
                R.id.nav_settings -> startActivity(Intent(this, SettingsActivity::class.java))
                R.id.nav_anon -> toggleAnonymous()
            }
            drawer.closeDrawer(GravityCompat.START)
            item.itemId == R.id.nav_home
        }
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (drawer.isDrawerOpen(GravityCompat.START)) drawer.closeDrawer(GravityCompat.START)
                else { isEnabled = false; onBackPressedDispatcher.onBackPressed() }
            }
        })

        findViewById<View>(R.id.cardCamera).setOnClickListener { startActivity(Intent(this, CameraActivity::class.java)) }
        findViewById<View>(R.id.cardScan).setOnClickListener { startActivity(Intent(this, ScanActivity::class.java)) }
        findViewById<View>(R.id.cardPhoto).setOnClickListener { pickImage.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
        findViewById<View>(R.id.cardHistory).setOnClickListener { startActivity(Intent(this, HistoryActivity::class.java)) }
        findViewById<View>(R.id.cardTeach).setOnClickListener { startActivity(Intent(this, TeachActivity::class.java)) }
        findViewById<View>(R.id.cardFiles).setOnClickListener { startActivity(Intent(this, FileLabActivity::class.java)) }
        findViewById<View>(R.id.footer).setOnClickListener { startActivity(Intent(this, CompanyActivity::class.java)) }
        findViewById<View>(R.id.byline).setOnClickListener { startActivity(Intent(this, CompanyActivity::class.java)) }

        lifecycleScope.launch(Dispatchers.IO) {
            Prefs.autoDelete(this@MainActivity)
            Updater.schedule(this@MainActivity)
            if (Prefs.anonymous(this@MainActivity)) Prefs.wipeTemp(this@MainActivity)
        }
        lifecycleScope.launch(Dispatchers.Default) { try { Detector.get(this@MainActivity) } catch (_: Throwable) {} }
    }

    override fun onResume() {
        super.onResume()
        nav.setCheckedItem(R.id.nav_home)
        refreshAnonUi()
        Updater.pending(this)?.let { j ->
            if (shownUpdate) return@let; shownUpdate = true
            AlertDialog.Builder(this).setTitle("Update available: ${j.optString("versionName")}")
                .setMessage(j.optString("notes").ifEmpty { "A new version of UIDD Guard is ready." })
                .setPositiveButton("Update") { _, _ -> startActivity(Intent(this, UpdatesActivity::class.java)) }
                .setNegativeButton("Later", null).show()
        }
    }
    private var shownUpdate = false

    private fun refreshAnonUi() {
        val on = Prefs.anonymous(this)
        nav.menu.findItem(R.id.nav_anon).title = if (on) "Anonymous mode: ON" else "Anonymous mode: OFF"
        nav.getHeaderView(0).findViewById<TextView>(R.id.headerAnon).visibility = if (on) View.VISIBLE else View.GONE
        findViewById<View>(R.id.anonBanner).visibility = if (on) View.VISIBLE else View.GONE
    }

    private fun toggleAnonymous() {
        if (Prefs.anonymous(this)) {
            Prefs.setAnonymous(this, false); refreshAnonUi(); recreate()
            Toast.makeText(this, "Anonymous mode OFF", Toast.LENGTH_SHORT).show(); return
        }
        AlertDialog.Builder(this).setTitle("Turn on Anonymous mode?")
            .setMessage("While it is on:\n\n• Reports are not saved to Saved Reports (you can still share them right away)\n" +
                "• Camera alert photos are not saved\n• Temporary files are wiped\n• Screenshots and screen recording of this app are blocked, and it is hidden in Recent apps\n\n" +
                "Everything already runs on your phone. Nothing is uploaded either way.")
            .setPositiveButton("Turn on") { _, _ ->
                Prefs.setAnonymous(this, true); Prefs.wipeTemp(this); refreshAnonUi(); recreate()
                Toast.makeText(this, "Anonymous mode ON", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Cancel", null).show()
    }
}

/** Decodes an image (max ~3000px, EXIF rotation applied) into a cache JPEG for analysis. */
fun importImage(ctx: Context, uri: Uri): File {
    val cr = ctx.contentResolver
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    cr.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it, null, bounds) }
    var sample = 1
    while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= 3000) sample *= 2
    var bmp = cr.openInputStream(uri)!!.use {
        BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample; inPreferredConfig = Bitmap.Config.ARGB_8888 })
    }!!
    val deg = try {
        cr.openInputStream(uri)!!.use { ExifInterface(it).rotationDegrees }
    } catch (_: Exception) { 0 }
    if (deg != 0) bmp = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, Matrix().apply { postRotate(deg.toFloat()) }, true)
    return saveForAnalysis(ctx, bmp)
}

fun saveForAnalysis(ctx: Context, bmp: Bitmap): File {
    val f = File(ctx.cacheDir, "analyze_${System.currentTimeMillis()}.jpg")
    ctx.cacheDir.listFiles()?.filter { it.name.startsWith("analyze_") }?.forEach { it.delete() }
    FileOutputStream(f).use { bmp.compress(Bitmap.CompressFormat.JPEG, 95, it) }
    return f
}
