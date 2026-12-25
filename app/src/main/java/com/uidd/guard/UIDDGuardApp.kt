package com.uidd.guard

import android.app.Activity
import android.app.Application
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper

/** Starts the silent licence re-check when the app opens, and sends the user to activation if it fails. */
class UIDDGuardApp : Application() {
    @Volatile private var resumed: Activity? = null
    private var started = false

    override fun onCreate() {
        super.onCreate()
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityStarted(a: Activity) {
                if (!started) { started = true; LicenceManager.recheckIfStale(this@UIDDGuardApp) { lockNow() } }
            }
            override fun onActivityResumed(a: Activity) { resumed = a }
            override fun onActivityPaused(a: Activity) { if (resumed === a) resumed = null }
            override fun onActivityCreated(a: Activity, b: Bundle?) {}
            override fun onActivityStopped(a: Activity) {}
            override fun onActivitySaveInstanceState(a: Activity, b: Bundle) {}
            override fun onActivityDestroyed(a: Activity) {}
        })
    }

    /** Called from the background check when the licence was removed. */
    private fun lockNow() {
        Handler(Looper.getMainLooper()).post {
            val a = resumed ?: return@post            // not on screen: the next screen opened will redirect
            if (a !is LicenceActivity) LicenceActivity.open(a)
        }
    }
}
