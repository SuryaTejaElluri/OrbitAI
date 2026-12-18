package com.orbitai.app.data.auth

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

private val Context.sessionDataStore by preferencesDataStore(name = "orbit_session")
private val SESSION_KEY = stringPreferencesKey("session_v1")

/**
 * Persists the session in DataStore, encrypted with an AES-256-GCM key that never leaves the
 * Android Keystore. The in-memory copy serves OkHttp threads; writes go to disk asynchronously.
 */
class EncryptedTokenStore(private val context: Context, private val scope: CoroutineScope) : TokenStore {
  private val flow = MutableStateFlow(SessionState(loaded = false, session = null))
  override val state: StateFlow<SessionState> = flow

  init {
    scope.launch {
      val stored = context.sessionDataStore.data.first()[SESSION_KEY]
      val session = stored?.let { runCatching { decode(KeystoreCipher.decrypt(it)) }.getOrNull() }
      // Only publish the loaded value if nothing was saved meanwhile.
      if (!flow.value.loaded) flow.value = SessionState(loaded = true, session = session)
    }
  }

  override fun save(session: Session) {
    flow.value = SessionState(true, session)
    scope.launch { context.sessionDataStore.edit { it[SESSION_KEY] = KeystoreCipher.encrypt(encode(session)) } }
  }

  override fun clear() {
    flow.value = SessionState(true, null)
    scope.launch { context.sessionDataStore.edit { it.remove(SESSION_KEY) } }
  }

  private fun encode(s: Session) = s.accessToken + "\n" + s.refreshToken

  private fun decode(raw: String): Session? {
    val parts = raw.split("\n")
    return if (parts.size == 2 && parts.all { it.isNotBlank() }) Session(parts[0], parts[1]) else null
  }
}

private object KeystoreCipher {
  private const val ALIAS = "orbit_session_key"
  private const val TRANSFORMATION = "AES/GCM/NoPadding"
  private const val IV_BYTES = 12

  private fun key(): SecretKey {
    val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
    (keyStore.getEntry(ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
    val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
    generator.init(
      KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
        .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
        .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
        .setKeySize(256)
        .build()
    )
    return generator.generateKey()
  }

  fun encrypt(plain: String): String {
    val cipher = Cipher.getInstance(TRANSFORMATION).apply { init(Cipher.ENCRYPT_MODE, key()) }
    val sealed = cipher.iv + cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
    return Base64.encodeToString(sealed, Base64.NO_WRAP)
  }

  fun decrypt(encoded: String): String {
    val sealed = Base64.decode(encoded, Base64.NO_WRAP)
    val cipher = Cipher.getInstance(TRANSFORMATION)
    cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, sealed, 0, IV_BYTES))
    return String(cipher.doFinal(sealed, IV_BYTES, sealed.size - IV_BYTES), Charsets.UTF_8)
  }
}
