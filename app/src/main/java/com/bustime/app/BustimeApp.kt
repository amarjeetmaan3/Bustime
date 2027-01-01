package com.bustime.app

import android.app.Activity
import android.app.Application
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.view.ViewGroup
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding

/**
 * Android 15+ draws apps edge-to-edge when targetSdk is 35 or higher (and ignores the opt-out at 36).
 * To keep every screen's content clear of the status bar, navigation bar, camera cut-out and keyboard,
 * pad each activity's content area by the system insets once, in one place.
 */
class BustimeApp : Application() {
    override fun onCreate() {
        super.onCreate()
        // Apply saved System / Light / Dark preference before the first screen renders.
        com.bustime.app.utils.ThemeHelper.apply(this)
        // Load cached ticker/content settings from disk immediately so HomeActivity never waits to show them.
        com.bustime.app.data.RemoteContentSettings.init(this)
        // Fetch ad settings in the background now so the first route tap never waits for the network.
        com.bustime.app.ads.AdMobAdsManager.warmUp(this)
        if (Build.VERSION.SDK_INT >= 29) {
            registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
                override fun onActivityPostCreated(activity: Activity, savedInstanceState: Bundle?) {
                    val isDark = (activity.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                        Configuration.UI_MODE_NIGHT_YES
                    val isEdgeToEdge = Build.VERSION.SDK_INT >= 35
                    WindowCompat.getInsetsController(activity.window, activity.window.decorView).apply {
                        // On API 35+, edge-to-edge draws the window bg (@color/bgScreen) behind the status bar;
                        // on older APIs, statusBarColor is dark indigo (@color/heroStart).
                        isAppearanceLightStatusBars = if (isEdgeToEdge) !isDark else false
                        isAppearanceLightNavigationBars = !isDark
                    }
                    val content = activity.findViewById<ViewGroup>(android.R.id.content) ?: return
                    ViewCompat.setOnApplyWindowInsetsListener(content) { view, insets ->
                        val bars = insets.getInsets(
                            WindowInsetsCompat.Type.systemBars() or
                                WindowInsetsCompat.Type.displayCutout() or
                                WindowInsetsCompat.Type.ime()
                        )
                        view.updatePadding(bars.left, bars.top, bars.right, bars.bottom)
                        WindowInsetsCompat.CONSUMED
                    }
                    ViewCompat.requestApplyInsets(content)
                }
                override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
                override fun onActivityStarted(activity: Activity) = Unit
                override fun onActivityResumed(activity: Activity) = Unit
                override fun onActivityPaused(activity: Activity) = Unit
                override fun onActivityStopped(activity: Activity) = Unit
                override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
                override fun onActivityDestroyed(activity: Activity) = Unit
            })
        }
    }
}
