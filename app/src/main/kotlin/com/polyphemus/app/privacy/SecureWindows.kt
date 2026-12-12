package com.polyphemus.app.privacy

import android.app.Activity
import android.app.Application
import android.os.Build
import android.os.Bundle
import android.view.WindowManager

/** Every activity window, current and future, follows one policy. Main thread only. */
class SecureWindows : Application.ActivityLifecycleCallbacks {

    private val live = LinkedHashSet<Activity>()
    private var secure = false
    private var hideRecents = false

    /** [secure] sets FLAG_SECURE; [hideRecents] blanks only the Recents card, API 33+. */
    fun update(secure: Boolean, hideRecents: Boolean) {
        this.secure = secure
        this.hideRecents = hideRecents
        live.forEach(::apply)
    }

    private fun apply(activity: Activity) {
        val window = activity.window
        if (secure) {
            window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            activity.setRecentsScreenshotEnabled(!hideRecents)
        }
    }

    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {
        live += activity
        apply(activity)
    }

    override fun onActivityDestroyed(activity: Activity) {
        live -= activity
    }

    override fun onActivityStarted(activity: Activity) {}
    override fun onActivityResumed(activity: Activity) {}
    override fun onActivityPaused(activity: Activity) {}
    override fun onActivityStopped(activity: Activity) {}
    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}
}
