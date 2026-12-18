package com.orbitai.app.data

import android.os.Build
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
