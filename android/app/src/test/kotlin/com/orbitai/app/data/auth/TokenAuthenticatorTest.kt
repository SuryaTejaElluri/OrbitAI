package com.orbitai.app.data.auth

import com.orbitai.app.data.api.NO_AUTH_HEADER
import java.io.IOException
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

class TokenAuthenticatorTest {
  private val server = MockWebServer()

  @Before fun setUp() = server.start()

  @After fun tearDown() = server.close()

  private fun client(store: TokenStore, refresher: TokenRefresher) =
    OkHttpClient.Builder().addInterceptor(AuthInterceptor(store)).authenticator(TokenAuthenticator(store, refresher)).build()

  private fun get(client: OkHttpClient, path: String = "/api/v1/auth/me", noAuth: Boolean = false) =
    client.newCall(Request.Builder().url(server.url(path)).apply { if (noAuth) header(NO_AUTH_HEADER, "1") }.build()).execute()

  @Test
  fun `adds bearer token and strips the no-auth marker`() {
    val store = InMemoryTokenStore(Session("access-1", "refresh-1"))
    server.enqueue(MockResponse.Builder().code(200).build())
    server.enqueue(MockResponse.Builder().code(200).build())
    val c = client(store) { null }

    get(c).close()
    assertEquals("Bearer access-1", server.takeRequest().headers["Authorization"])

    get(c, "/api/v1/health", noAuth = true).close()
    val health = server.takeRequest()
    assertNull(health.headers["Authorization"])
    assertNull(health.headers[NO_AUTH_HEADER])
  }

  @Test
  fun `refreshes once on 401 and retries with the new token`() {
    val store = InMemoryTokenStore(Session("old-access", "old-refresh"))
    server.enqueue(MockResponse.Builder().code(401).build()) // GET /me with expired token
    server.enqueue(
      MockResponse.Builder()
        .code(200)
        .body("""{"access_token":"new-access","refresh_token":"new-refresh","token_type":"bearer","expires_in":900}""")
        .build()
    ) // POST /auth/refresh
    server.enqueue(MockResponse.Builder().code(200).body("{}").build()) // retried GET /me

    val refresher = HttpTokenRefresher(OkHttpClient(), server.url("/api/v1/"))
    val response = get(client(store, refresher))

    assertEquals(200, response.code)
    response.close()
    assertEquals("Bearer old-access", server.takeRequest().headers["Authorization"])
    val refresh = server.takeRequest()
    assertEquals("/api/v1/auth/refresh", refresh.url.encodedPath)
    assertNull(refresh.headers["Authorization"])
    assertEquals("Bearer new-access", server.takeRequest().headers["Authorization"])
    assertEquals(Session("new-access", "new-refresh"), store.current())
  }

  @Test
  fun `signs out when the refresh token is rejected`() {
    val store = InMemoryTokenStore(Session("old-access", "stolen-or-expired"))
    server.enqueue(MockResponse.Builder().code(401).build())
    server.enqueue(MockResponse.Builder().code(401).body("""{"error":{"code":"invalid_token","message":"x"}}""").build())

    val response = get(client(store, HttpTokenRefresher(OkHttpClient(), server.url("/api/v1/"))))

    assertEquals(401, response.code)
    response.close()
    assertNull(store.current())
  }

  @Test
  fun `keeps the session when refresh fails because of the network`() {
    val session = Session("old-access", "old-refresh")
    val store = InMemoryTokenStore(session)
    server.enqueue(MockResponse.Builder().code(401).build())

    val response = get(client(store) { throw IOException("offline") })

    assertEquals(401, response.code)
    response.close()
    assertEquals(session, store.current())
  }

  @Test
  fun `does not try to refresh requests that carried no token`() {
    val store = InMemoryTokenStore(null)
    var refreshCalls = 0
    server.enqueue(MockResponse.Builder().code(401).build())

    val response = get(client(store) { refreshCalls++; null })

    assertEquals(401, response.code)
    response.close()
    assertEquals(0, refreshCalls)
  }
}
