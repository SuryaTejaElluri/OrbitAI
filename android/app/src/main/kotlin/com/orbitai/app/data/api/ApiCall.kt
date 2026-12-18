package com.orbitai.app.data.api

import java.io.IOException
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.serialization.json.Json
import retrofit2.HttpException

/** Every failure the UI needs to tell apart, with a message safe to show the user. */
sealed class OrbitError(override val message: String) : Exception(message) {
  class Network : OrbitError("Can't reach the OrbitAI server. Check your connection and try again.")

  class Unauthorized(message: String) : OrbitError(message)

  class Api(val status: Int, val code: String, message: String) : OrbitError(message)

  class Unexpected : OrbitError("Something went wrong. Please try again.")
}

val OrbitJson = Json {
  ignoreUnknownKeys = true
  explicitNulls = false
  // Send fields even when they equal their Kotlin default (e.g. platform = "android"); the server
  // requires them. Nulls are still left out (explicitNulls = false).
  encodeDefaults = true
}

/** Runs an API call and converts transport/HTTP failures into [OrbitError]. */
suspend fun <T> apiCall(block: suspend () -> T): T =
  try {
    block()
  } catch (e: CancellationException) {
    throw e
  } catch (e: HttpException) {
    throw e.toOrbitError()
  } catch (e: IOException) {
    throw OrbitError.Network()
  } catch (e: OrbitError) {
    throw e
  } catch (e: Exception) {
    throw OrbitError.Unexpected()
  }

fun HttpException.toOrbitError(): OrbitError {
  val body = response()?.errorBody()?.string()
  val parsed = body?.let { runCatching { OrbitJson.decodeFromString(ErrorEnvelope.serializer(), it).error }.getOrNull() }
  val message = parsed?.message ?: "Request failed (${code()})."
  return if (code() == 401) OrbitError.Unauthorized(message) else OrbitError.Api(code(), parsed?.code ?: "http_${code()}", message)
}
