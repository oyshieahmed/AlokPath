package com.oyshie.banglareader

import android.app.Activity
import android.app.Application
import android.os.Bundle
import com.oyshie.banglareader.speech.Guide
import com.oyshie.banglareader.touch.TouchAnswer
import com.oyshie.banglareader.ui.GuidedCameraActivity
import com.oyshie.banglareader.ui.GuidedTouchActivity
import com.oyshie.banglareader.voice.VoiceControl

/**
 * Stops all spoken guidance as soon as the person leaves the app (home button, app
 * switcher, another app opening). Moving between the app's own screens doesn't count:
 * the next screen starts before the last one stops.
 */
class AlokPathApp : Application() {
    private var started = 0

    override fun onCreate() {
        super.onCreate()
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityStarted(activity: Activity) {
                if (started == 0) Guide.justOpened = true
                started++
                Guide.appVisible = true
            }

            override fun onActivityStopped(activity: Activity) {
                started = maxOf(0, started - 1)
                if (started == 0 && !activity.isChangingConfigurations) {
                    Guide.appVisible = false
                    Guide.stop()
                }
            }

            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {
                // These two read all touches themselves.
                if (activity is GuidedTouchActivity || activity is GuidedCameraActivity) return
                activity.window.callback = TouchAnswer(activity, activity.window.callback)
            }

            override fun onActivityResumed(activity: Activity) = VoiceControl.onScreenShown(activity)
            override fun onActivityPaused(activity: Activity) = VoiceControl.onScreenLeft(activity)
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit

            override fun onActivityDestroyed(activity: Activity) {
                (activity.window.callback as? TouchAnswer)?.release()
                VoiceControl.onScreenClosed(activity)
            }
        })
    }
}
