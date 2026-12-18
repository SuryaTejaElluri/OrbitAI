package com.orbitai.app

import android.app.Activity
import android.app.Application
import android.content.Context
import android.os.Bundle
import com.orbitai.app.device.ForegroundActivity
import com.orbitai.app.sync.ReminderSyncWorker
import com.orbitai.app.voice.TalkNotification
import com.orbitai.app.wake.WakeController

class OrbitApp : Application() {
  lateinit var container: AppContainer
    private set

  override fun onCreate() {
    super.onCreate()
    container = AppContainer(this)
    TalkNotification.sync(this, container.voicePrefs.talkNotification)
    ReminderSyncWorker.schedule(this) // tasks added on the laptop ring here even if the app isn't opened
    registerActivityLifecycleCallbacks(
      object : ActivityLifecycleCallbacks {
        override fun onActivityResumed(activity: Activity) {
          ForegroundActivity.set(activity)
          WakeController.refresh(activity) // e.g. earbuds already connected when "Hey Orbit" was turned on
        }

        override fun onActivityPaused(activity: Activity) {
          if (ForegroundActivity.current === activity) ForegroundActivity.set(null)
        }

        override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {}

        override fun onActivityStarted(activity: Activity) {}

        override fun onActivityStopped(activity: Activity) {}

        override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}

        override fun onActivityDestroyed(activity: Activity) {}
      }
    )
  }
}

val Context.appContainer: AppContainer
  get() = (applicationContext as OrbitApp).container
