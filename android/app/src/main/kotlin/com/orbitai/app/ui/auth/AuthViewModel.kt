package com.orbitai.app.ui.auth

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.orbitai.app.data.AuthRepository
import com.orbitai.app.data.api.OrbitError
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class AuthMode { SignIn, Register }

data class AuthUiState(
  val mode: AuthMode = AuthMode.SignIn,
  val email: String = "",
  val password: String = "",
  val displayName: String = "",
  val busy: Boolean = false,
  val emailError: String? = null,
  val passwordError: String? = null,
  val error: String? = null,
)

class AuthViewModel(private val auth: AuthRepository) : ViewModel() {
  private val _state = MutableStateFlow(AuthUiState())
  val state: StateFlow<AuthUiState> = _state

  fun setMode(mode: AuthMode) = _state.update { it.copy(mode = mode, error = null, emailError = null, passwordError = null) }

  fun setEmail(value: String) = _state.update { it.copy(email = value, emailError = null, error = null) }

  fun setPassword(value: String) = _state.update { it.copy(password = value, passwordError = null, error = null) }

  fun setDisplayName(value: String) = _state.update { it.copy(displayName = value.take(100)) }

  fun submit() {
    val s = _state.value
    if (s.busy) return
    val emailError = if (!EMAIL.matches(s.email.trim())) "Enter a valid email address." else null
    val passwordError =
      when {
        s.password.isEmpty() -> "Enter your password."
        s.mode == AuthMode.Register && s.password.length < 8 -> "Use at least 8 characters."
        s.password.length > 128 -> "Use at most 128 characters."
        else -> null
      }
    if (emailError != null || passwordError != null) {
      _state.update { it.copy(emailError = emailError, passwordError = passwordError) }
      return
    }

    _state.update { it.copy(busy = true, error = null) }
    viewModelScope.launch {
      try {
        if (s.mode == AuthMode.SignIn) auth.signIn(s.email, s.password) else auth.register(s.email, s.password, s.displayName)
        // Success: the session store changes and the app switches to the main shell by itself.
        // Reset the form (keeping the email) so it's clean if the user signs out later.
        _state.value = AuthUiState(email = s.email.trim())
      } catch (e: OrbitError) {
        _state.update { it.copy(busy = false, error = e.message) }
      }
    }
  }

  companion object {
    private val EMAIL = Regex("""^[^\s@]+@[^\s@]+\.[^\s@]+$""")
  }
}
