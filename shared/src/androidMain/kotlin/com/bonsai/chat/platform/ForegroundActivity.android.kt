package com.bonsai.chat.platform

import android.app.Activity
import android.app.Application
import android.content.Context
import android.os.Bundle

/**
 * The platform seam for "the screen the user is currently looking at".
 *
 * Later integrations that have to leave the app — the dialler, WhatsApp, Maps,
 * the app's own notification settings — and every runtime-permission prompt need
 * a live Activity, and an Activity is the one thing the shared module cannot
 * construct for itself. This holder is the single accessor for it.
 *
 * Registration is by hand, in the same style as the rest of the composition
 * root: [attach] registers the lifecycle callbacks once against the
 * application, and is idempotent, so the first caller wins and every later
 * caller is a no-op.
 *
 * The reference is dropped on pause and on destroy, so nothing is retained
 * across backgrounding or a configuration change.
 */
object ForegroundActivity {
    private var activity: Activity? = null
    private var attached = false

    fun attach(app: Context) {
        if (attached) return
        val application = app.applicationContext as? Application ?: return
        attached = true
        application.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit

            override fun onActivityStarted(activity: Activity) = Unit

            override fun onActivityResumed(activity: Activity) {
                this@ForegroundActivity.activity = activity
            }

            override fun onActivityPaused(activity: Activity) {
                if (this@ForegroundActivity.activity === activity) this@ForegroundActivity.activity = null
            }

            override fun onActivityStopped(activity: Activity) = Unit

            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit

            override fun onActivityDestroyed(activity: Activity) {
                if (this@ForegroundActivity.activity === activity) this@ForegroundActivity.activity = null
            }
        })
    }

    /**
     * The resumed Activity, or `null` when there is none — before [attach] has
     * run, while the app is backgrounded, and across a configuration change.
     * Never throws, so a caller can ask first and decide what to do second.
     */
    fun current(): Activity? = activity
}
