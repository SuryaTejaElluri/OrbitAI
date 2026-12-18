package com.orbitai.app.data.auth

import com.orbitai.app.data.api.NO_AUTH_HEADER
import com.orbitai.app.data.api.OrbitJson
import com.orbitai.app.data.api.RefreshRequest
import com.orbitai.app.data.api.TokenPair
import java.io.IOException
import okhttp3.Authenticator
import okhttp3.HttpUrl
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.Route

/** Adds `Authorization: Bearer <access token>` unless the request is marked with [NO_AUTH_HEADER]. */
class AuthInterceptor(private val store: TokenStore) : Interceptor {
  override fun intercept(chain: Interceptor.Chain): Response {
    val request = chain.request()
    if (request.header(NO_AUTH_HEADER) != null) {
      return chain.proceed(request.newBuilder().removeHeader(NO_AUTH_HEADER).build())
    }
    val session = store.current() ?: return chain.proceed(request)
    return chain.proceed(request.newBuilder().header("Authorization", "Bearer ${session.accessToken}").build())
  }
}

/**
 * Tells the server the phone's time zone (so "tomorrow at 5" means the user's 5 pm), that this is the
 * Android app, what it can do by itself (open apps, place calls), and which installation is asking (so
 * live-sync hints about our own changes can be told apart).
 */
class TimezoneInterceptor(private val installationId: () -> String = { "" }) : Interceptor {
  override fun intercept(chain: Interceptor.Chain): Response =
    chain.proceed(
      chain
        .request()
        .newBuilder()
        .header("X-Orbit-Timezone", java.util.TimeZone.getDefault().id)
        .header("X-Orbit-Client", "android")
        .header("X-Orbit-Capabilities", "open_app,phone_call,messaging,media,phone_agent")
        .apply { installationId().takeIf { it.isNotEmpty() }?.let { header("X-Orbit-Installation", it) } }
        .build()
    )
}

/** Exchanges a refresh token for a new pair. Returns null when the server rejects it. */
fun interface TokenRefresher {
  @Throws(IOException::class) fun refresh(refreshToken: String): Session?
}

class HttpTokenRefresher(private val client: OkHttpClient, private val baseUrl: HttpUrl) : TokenRefresher {
  override fun refresh(refreshToken: String): Session? {
    val body = OrbitJson.encodeToString(RefreshRequest.serializer(), RefreshRequest(refreshToken))
    val request =
      Request.Builder()
        .url(baseUrl.resolve("auth/refresh")!!)
        .post(body.toRequestBody("application/json".toMediaType()))
        .build()
    client.newCall(request).execute().use { response ->
      if (response.code == 401 || response.code == 422) return null
      if (!response.isSuccessful) throw IOException("Refresh failed with HTTP ${response.code}")
      val pair = OrbitJson.decodeFromString(TokenPair.serializer(), response.body.string())
      return Session(pair.accessToken, pair.refreshToken)
    }
  }
}

/**
 * On a 401, refreshes the session once (rotating the refresh token) and retries the request.
 * If the server rejects the refresh token, the session is cleared, which signs the user out.
 * Network errors during refresh keep the session so the user isn't signed out while offline.
 */
class TokenAuthenticator(private val store: TokenStore, private val refresher: TokenRefresher) : Authenticator {
  private val lock = Any()

  override fun authenticate(route: Route?, response: Response): Request? {
    val sentToken = response.request.header("Authorization")?.removePrefix("Bearer ") ?: return null
    if (priorResponseCount(response) >= 2) return null

    synchronized(lock) {
      val current = store.current() ?: return null
      // Another request already refreshed while this one was in flight: just retry with the new token.
      if (current.accessToken != sentToken) return response.request.withToken(current.accessToken)

      val refreshed =
        try {
          refresher.refresh(current.refreshToken)
        } catch (e: IOException) {
          return null
        }
      if (refreshed == null) {
        store.clear()
        return null
      }
      store.save(refreshed)
      return response.request.withToken(refreshed.accessToken)
    }
  }

  private fun Request.withToken(token: String) = newBuilder().header("Authorization", "Bearer $token").build()

  private fun priorResponseCount(response: Response): Int {
    var count = 0
    var prior = response.priorResponse
    while (prior != null) {
      count++
      prior = prior.priorResponse
    }
    return count
  }
}
