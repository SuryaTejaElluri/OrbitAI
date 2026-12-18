package com.orbitai.app

import android.app.Application
import android.content.Context
import com.orbitai.app.voice.TalkNotification

class OrbitApp : Application() {
  lateinit var container: AppContainer
    private set

  override fun onCreate() {
    super.onCreate()
    container = AppContainer(this)
    TalkNotification.sync(this, container.voicePrefs.talkNotification)
  }
}

val Context.appContainer: AppContainer
  get() = (applicationContext as OrbitApp).container
