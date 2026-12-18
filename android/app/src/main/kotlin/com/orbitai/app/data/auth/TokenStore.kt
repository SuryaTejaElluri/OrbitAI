package com.orbitai.app.data.auth

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

data class Session(val accessToken: String, val refreshToken: String)

/** Where the signed-in session lives. Loaded = false until storage has been read once. */
data class SessionState(val loaded: Boolean, val session: Session?)

interface TokenStore {
  val state: StateFlow<SessionState>

  /** Current session without suspending (used by OkHttp threads). */
  fun current(): Session? = state.value.session

  fun save(session: Session)

  fun clear()
}

/** In-memory store for tests and previews. */
class InMemoryTokenStore(initial: Session? = null) : TokenStore {
  private val flow = MutableStateFlow(SessionState(loaded = true, session = initial))
  override val state: StateFlow<SessionState> = flow

  override fun save(session: Session) {
    flow.value = SessionState(true, session)
  }

  override fun clear() {
    flow.value = SessionState(true, null)
  }
}
