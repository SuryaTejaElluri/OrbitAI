package com.orbitai.app.sync

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.orbitai.app.appContainer
import com.orbitai.app.data.auth.TokenStore
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject

/**
 * Live sync while the app is open: a WebSocket that tells this phone when something changed on
 * another device (a task added on the laptop, a memory saved by voice...). Events are hints only;
 * screens refetch what they show. The access token travels in the first message, not in the URL.
 */
class LiveSync(
  client: OkHttpClient,
  private val apiBase: HttpUrl,
  private val tokens: TokenStore,
  private val installationId: () -> String,
) {
  private val client = client.newBuilder().pingInterval(25, TimeUnit.SECONDS).readTimeout(0, TimeUnit.SECONDS).build()
  private val _changes = MutableSharedFlow<Set<String>>(extraBufferCapacity = 16)

  /** Topics that changed elsewhere: "tasks", "memories", "documents", "conversations", "devices"... */
  val changes: SharedFlow<Set<String>> = _changes
  private var socket: WebSocket? = null
  private var wanted = false
  private var retryMs = 2_000L

  fun start() {
    wanted = true
    if (socket == null) connect()
  }

  fun stop() {
    wanted = false
    socket?.close(1000, "app in background")
    socket = null
  }

  private fun connect() {
    val token = tokens.current()?.accessToken ?: return
    val url = apiBase.resolve("events")!!.newBuilder().scheme(if (apiBase.isHttps) "https" else "http").build()
    socket =
      client.newWebSocket(
        Request.Builder().url(url).build(),
        object : WebSocketListener() {
          override fun onOpen(webSocket: WebSocket, response: Response) {
            val hello = JSONObject().put("type", "auth").put("token", token).put("platform", "android").put("installation_id", installationId())
            webSocket.send(hello.toString())
          }

          override fun onMessage(webSocket: WebSocket, text: String) {
            val event = runCatching { JSONObject(text) }.getOrNull() ?: return
            when (event.optString("type")) {
              "ready" -> retryMs = 2_000L
              "changed" -> {
                if (event.optString("source") == installationId()) return // our own change
                val topics = event.optJSONArray("topics") ?: return
                _changes.tryEmit((0 until topics.length()).map { topics.getString(it) }.toSet())
              }
            }
          }

          override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = retry(webSocket)

          override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) = retry(webSocket)
        },
      )
  }

  private fun retry(closed: WebSocket) {
    if (socket !== closed) return
    socket = null
    if (!wanted) return
    // The token may have expired: the next API call refreshes it; reconnect with backoff.
    Thread {
        Thread.sleep(retryMs)
        retryMs = (retryMs * 2).coerceAtMost(60_000L)
        if (wanted && socket == null) connect()
      }
      .start()
  }
}

/** Every ~15 minutes (when online), re-read open tasks so reminders set on other devices ring here. */
class ReminderSyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
  override suspend fun doWork(): Result {
    val container = applicationContext.appContainer
    if (container.tokenStore.current() == null) return Result.success()
    container.workspace.syncReminders()
    return Result.success()
  }

  companion object {
    fun schedule(context: Context) {
      val request =
        PeriodicWorkRequestBuilder<ReminderSyncWorker>(15, TimeUnit.MINUTES)
          .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
          .build()
      WorkManager.getInstance(context).enqueueUniquePeriodicWork("reminder-sync", ExistingPeriodicWorkPolicy.KEEP, request)
    }
  }
}
