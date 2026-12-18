package com.orbitai.app.data

import android.content.Context
import android.os.Build
import androidx.core.content.edit
import com.orbitai.app.BuildConfig
import com.orbitai.app.data.api.DeviceRequest
import com.orbitai.app.data.api.VoiceTurnDto
import java.util.UUID
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.RequestBody.Companion.toRequestBody
import com.orbitai.app.data.api.ChatRequest
import com.orbitai.app.data.api.ChatResponse
import com.orbitai.app.data.api.ConversationDetailDto
import com.orbitai.app.data.api.ConversationDto
import com.orbitai.app.data.api.HealthDto
import com.orbitai.app.data.api.LoginRequest
import com.orbitai.app.data.api.OrbitApi
import com.orbitai.app.data.api.RefreshRequest
import com.orbitai.app.data.api.RegisterRequest
import com.orbitai.app.data.api.RenameRequest
import com.orbitai.app.data.api.UserDto
import com.orbitai.app.data.api.apiCall
import com.orbitai.app.data.auth.Session
import com.orbitai.app.data.auth.TokenStore

class AuthRepository(private val api: OrbitApi, private val store: TokenStore) {
  private val deviceName: String = "${Build.MANUFACTURER} ${Build.MODEL}".trim().take(100)

  suspend fun signIn(email: String, password: String) {
    val tokens = apiCall { api.login(LoginRequest(email.trim(), password, deviceName)) }
    store.save(Session(tokens.accessToken, tokens.refreshToken))
  }

  suspend fun register(email: String, password: String, displayName: String?) {
    val tokens = apiCall { api.register(RegisterRequest(email.trim(), password, displayName?.trim()?.ifBlank { null }, deviceName)) }
    store.save(Session(tokens.accessToken, tokens.refreshToken))
  }

  /** Revokes the refresh token on the server (best effort) and always clears the local session. */
  suspend fun signOut() {
    val session = store.current()
    store.clear()
    if (session != null) runCatching { api.logout(RefreshRequest(session.refreshToken)) }
  }

  suspend fun me(): UserDto = apiCall { api.me() }

  suspend fun health(): HealthDto = apiCall { api.health() }
}

class VoiceRepository(private val api: OrbitApi) {
  /** Upload one spoken request; the server transcribes it and answers in the short spoken style. */
  suspend fun turn(wav: ByteArray, conversationId: String?): VoiceTurnDto {
    val audio = MultipartBody.Part.createFormData("audio", "speech.wav", wav.toRequestBody("audio/wav".toMediaType()))
    val conversation = conversationId?.toRequestBody("text/plain".toMediaType())
    return apiCall { api.voiceTurn(audio, conversation) }
  }

  /** Just the words (e.g. a spoken "yes" to a confirmation). */
  suspend fun transcribe(wav: ByteArray): String =
    apiCall { api.transcribe(MultipartBody.Part.createFormData("audio", "speech.wav", wav.toRequestBody("audio/wav".toMediaType()))) }.text
}

/** Registers this installation with the backend after sign-in (idempotent, best effort). */
class DeviceRegistrar(context: Context, private val api: OrbitApi) {
  private val prefs = context.getSharedPreferences("orbit_device", Context.MODE_PRIVATE)

  val installationId: String
    get() = prefs.getString("installation_id", null) ?: UUID.randomUUID().toString().replace("-", "").also { prefs.edit { putString("installation_id", it) } }

  suspend fun register() {
    runCatching {
      apiCall {
        api.registerDevice(
          DeviceRequest(installationId, "${Build.MANUFACTURER} ${Build.MODEL}".trim().take(100), "android", BuildConfig.VERSION_NAME)
        )
      }
    }
  }
}

class ChatRepository(private val api: OrbitApi) {
  suspend fun send(message: String, conversationId: String?, channel: String = "text"): ChatResponse =
    apiCall { api.chat(ChatRequest(message, conversationId, channel)) }

  suspend fun conversations(): List<ConversationDto> = apiCall { api.conversations().items }

  suspend fun conversation(id: String): ConversationDetailDto = apiCall { api.conversation(id) }

  suspend fun rename(id: String, title: String): ConversationDto = apiCall { api.renameConversation(id, RenameRequest(title)) }

  suspend fun delete(id: String) {
    apiCall { api.deleteConversation(id) }
  }
}
