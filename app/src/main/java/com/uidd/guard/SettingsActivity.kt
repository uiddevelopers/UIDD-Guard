package com.uidd.guard

import android.os.Bundle
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.preference.Preference
import androidx.preference.PreferenceFragmentCompat
import java.io.File

class SettingsActivity : BaseActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (licenceRedirected) return
        title = "Settings"
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        if (savedInstanceState == null) supportFragmentManager.beginTransaction().replace(android.R.id.content, Frag()).commit()
    }
    override fun onSupportNavigateUp(): Boolean { finish(); return true }

    class Frag : PreferenceFragmentCompat() {
        override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
            setPreferencesFromResource(R.xml.prefs, rootKey)
            findPreference<Preference>("clear_reports")?.setOnPreferenceClickListener {
                AlertDialog.Builder(requireContext()).setTitle("Delete all reports?").setMessage("This cannot be undone.")
                    .setPositiveButton("Delete") { _, _ ->
                        File(requireContext().filesDir, "reports").deleteRecursively()
                        Toast.makeText(requireContext(), "All reports deleted", Toast.LENGTH_SHORT).show()
                    }.setNegativeButton("Cancel", null).show(); true
            }
            findPreference<Preference>("clear_cache")?.setOnPreferenceClickListener {
                Prefs.wipeTemp(requireContext()); Toast.makeText(requireContext(), "Temporary files wiped", Toast.LENGTH_SHORT).show(); true
            }
            findPreference<Preference>("auto_update")?.setOnPreferenceChangeListener { _, _ -> view?.post { Updater.schedule(requireContext()) }; true }
            findPreference<Preference>("wifi_only")?.setOnPreferenceChangeListener { _, _ -> view?.post { Updater.schedule(requireContext()) }; true }
            findPreference<Preference>("anonymous")?.setOnPreferenceChangeListener { _, v ->
                if (v == true) Prefs.wipeTemp(requireContext())
                requireActivity().window.let { w ->
                    if (v == true) w.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE) else w.clearFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
                }; true
            }
        }
    }
}
