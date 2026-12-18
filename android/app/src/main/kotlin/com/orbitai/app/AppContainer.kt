package com.orbitai.app

import android.content.Context
import com.orbitai.app.data.AuthRepository
import com.orbitai.app.data.ChatRepository
import com.orbitai.app.data.DeviceRegistrar
import com.orbitai.app.data.WorkspaceRepository
import com.orbitai.app.data.auth.TimezoneInterceptor
import com.orbitai.app.reminders.ReminderScheduler
import com.orbitai.app.data.VoiceRepository
import com.orbitai.app.voice.AudioRouter
import com.orbitai.app.voice.MicCapture
import com.orbitai.app.voice.NaturalSpeaker
import com.orbitai.app.voice.SmartSpeaker
import com.orbitai.app.voice.SpeechCapture
import com.orbitai.app.voice.Speaker
import com.orbitai.app.voice.TtsSpeaker
import com.orbitai.app.voice.VoicePrefs
import com.orbitai.app.data.api.OrbitApi
import com.orbitai.app.data.api.OrbitJson
import com.orbitai.app.data.auth.AuthInterceptor
import com.orbitai.app.data.auth.EncryptedTokenStore
import com.orbitai.app.data.auth.HttpTokenRefresher
import com.orbitai.app.data.auth.TokenAuthenticator
import com.orbitai.app.data.auth.TokenStore
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory

/** Manual dependency container: one instance per process, created by [OrbitApp]. */
class AppContainer(context: Context) {
  val apiBaseUrl: String = BuildConfig.API_BASE_URL
  private val baseUrl = apiBaseUrl.toHttpUrl()
  private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

  val tokenStore: TokenStore = EncryptedTokenStore(context.applicationContext, appScope)

  private val baseClient: OkHttpClient =
    OkHttpClient.Builder()
      .connectTimeout(15, TimeUnit.SECONDS)
      .readTimeout(60, TimeUnit.SECONDS) // AI replies can take a while
      .writeTimeout(30, TimeUnit.SECONDS)
      .build()

  private val apiClient: OkHttpClient =
    baseClient
      .newBuilder()
      .addInterceptor(AuthInterceptor(tokenStore))
      .addInterceptor(TimezoneInterceptor { installationIdOrEmpty() })
      .authenticator(TokenAuthenticator(tokenStore, HttpTokenRefresher(baseClient, baseUrl)))
      .apply {
        if (BuildConfig.DEBUG) {
          // Headers are never logged: they carry tokens.
          addInterceptor(HttpLoggingInterceptor().apply { level = HttpLoggingInterceptor.Level.BASIC })
        }
      }
      .build()

  private val api: OrbitApi =
    Retrofit.Builder()
      .baseUrl(baseUrl)
      .client(apiClient)
      .addConverterFactory(OrbitJson.asConverterFactory("application/json".toMediaType()))
      .build()
      .create(OrbitApi::class.java)

  val authRepository = AuthRepository(api, tokenStore)
  val chatRepository = ChatRepository(api)
  val voiceRepository = VoiceRepository(api)
  val deviceRegistrar = DeviceRegistrar(context.applicationContext, api)
  val deviceActions = com.orbitai.app.device.DeviceActions(context.applicationContext)
  val appActions by lazy { com.orbitai.app.agent.AppActions(context.applicationContext, api, deviceActions) }
  val wakeModel = com.orbitai.app.wake.WakeModel(context.applicationContext)
  val liveSync by lazy { com.orbitai.app.sync.LiveSync(baseClient, baseUrl, tokenStore, { deviceRegistrar.installationId }) }
  val workspace = WorkspaceRepository(api, ReminderScheduler(context.applicationContext))

  // Voice: Android's audio routing; replies in OrbitAI's natural voice, or the phone's own (free) voice.
  val audioRouter = AudioRouter(context.applicationContext)
  val voicePrefs = VoicePrefs(context.applicationContext)
  val speaker: Speaker by lazy {
    SmartSpeaker(
      natural = NaturalSpeaker(api) { voicePrefs.voiceName },
      phone = TtsSpeaker(context.applicationContext),
      useNatural = { voicePrefs.naturalVoice },
    )
  }

  fun newCapture(): SpeechCapture = MicCapture(appContext, audioRouter)

  private val appContext = context.applicationContext

  private val devicePrefs = context.getSharedPreferences("orbit_device", Context.MODE_PRIVATE)

  private fun installationIdOrEmpty(): String = devicePrefs.getString("installation_id", null).orEmpty()
}
