package com.uidd.guard

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.ProgressBar
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Activation screen: shown at first open and whenever there is no valid licence. Nothing else opens until it passes. */
class LicenceActivity : BaseActivity() {
    companion object {
        fun open(from: Activity) {
            from.startActivity(Intent(from, LicenceActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
        }
    }

    private lateinit var input: EditText
    private lateinit var activate: Button
    private lateinit var progress: ProgressBar
    private lateinit var message: TextView
    private var formatting = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_licence)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)   // keep the key out of screenshots and Recents
        supportActionBar?.hide()
        input = findViewById(R.id.keyInput)
        activate = findViewById(R.id.activate)
        progress = findViewById(R.id.progress)
        message = findViewById(R.id.message)

        findViewById<TextView>(R.id.buy).text = "Buy a licence (${LicenceManager.PRICE_LABEL})"
        findViewById<View>(R.id.buy).setOnClickListener { openUrl(LicenceManager.BUY_URL) }
        findViewById<View>(R.id.help).setOnClickListener { openUrl(LicenceManager.HELP_URL) }

        // Auto-uppercase and auto-dashes, for typing and pasting alike.
        input.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable) {
                if (formatting) return
                val f = LicenceManager.format(s.toString())
                if (f != s.toString()) { formatting = true; s.replace(0, s.length, f); formatting = false }
                if (message.tag == "error") showMessage(null)
            }
        })
        input.setOnEditorActionListener { _, id, _ -> if (id == EditorInfo.IME_ACTION_DONE) { tryActivate(); true } else false }
        activate.setOnClickListener { tryActivate() }

        // Pre-fill the saved key (e.g. when it needs an internet re-check) and explain why we're here.
        LicenceManager.saved(this)?.let { input.setText(it.key) }
        showMessage(LicenceManager.pendingMessage ?: LicenceManager.stateMessage(this), error = true)
        LicenceManager.pendingMessage = null

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() { finishAffinity() }   // no way past this screen without a licence
        })
    }

    private fun tryActivate() {
        val key = input.text.toString().trim()
        if (!LicenceManager.looksValid(key)) {
            showMessage("Enter the full key: UIDD-XXXXX-XXXXX-XXXXX-XXXXX", error = true); return
        }
        setLoading(true)
        lifecycleScope.launch {
            val r = withContext(Dispatchers.IO) { LicenceManager.verify(this@LicenceActivity, key) }
            setLoading(false)
            when (r) {
                is LicenceManager.Result.Valid -> {
                    if (LicenceManager.isExpired(r.licence.expiresOn)) { showMessage(LicenceManager.message("expired"), true); return@launch }
                    startActivity(Intent(this@LicenceActivity, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
                    finish()
                }
                is LicenceManager.Result.Invalid -> showMessage(r.message, error = true)
                LicenceManager.Result.Offline -> showMessage(LicenceManager.message("offline"), error = true)
                is LicenceManager.Result.ServerError -> showMessage("The licence server is not answering right now (error ${r.code}). Try again later.", error = true)
            }
        }
    }

    private fun setLoading(on: Boolean) {
        activate.isEnabled = !on
        input.isEnabled = !on
        activate.text = if (on) "Checking…" else "Activate"
        progress.visibility = if (on) View.VISIBLE else View.GONE
    }

    private fun showMessage(text: String?, error: Boolean = false) {
        message.text = text ?: ""
        message.visibility = if (text.isNullOrBlank()) View.GONE else View.VISIBLE
        message.tag = if (error) "error" else null
    }

    private fun openUrl(u: String) = try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(u))) } catch (_: Exception) {}
}
