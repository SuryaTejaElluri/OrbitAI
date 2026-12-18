package com.orbitai.app.data.api

import okhttp3.MultipartBody
import okhttp3.RequestBody
import okhttp3.ResponseBody
import retrofit2.http.Streaming
import retrofit2.Response
import retrofit2.http.Multipart
import retrofit2.http.Part
import retrofit2.http.Body
import retrofit2.http.DELETE
import retrofit2.http.GET
import retrofit2.http.Headers
import retrofit2.http.PATCH
import retrofit2.http.POST
import retrofit2.http.Path
import retrofit2.http.Query

/** Header that tells [com.orbitai.app.data.auth.AuthInterceptor] not to attach the access token. */
const val NO_AUTH_HEADER = "X-Orbit-No-Auth"

interface OrbitApi {
  @Headers("$NO_AUTH_HEADER: 1") @GET("health") suspend fun health(): HealthDto

  @Headers("$NO_AUTH_HEADER: 1") @POST("auth/register") suspend fun register(@Body body: RegisterRequest): TokenPair

  @Headers("$NO_AUTH_HEADER: 1") @POST("auth/login") suspend fun login(@Body body: LoginRequest): TokenPair

  @Headers("$NO_AUTH_HEADER: 1") @POST("auth/logout") suspend fun logout(@Body body: RefreshRequest): Response<Unit>

  @GET("auth/me") suspend fun me(): UserDto

  @POST("chat") suspend fun chat(@Body body: ChatRequest): ChatResponse

  @GET("conversations")
  suspend fun conversations(@Query("limit") limit: Int = 50, @Query("offset") offset: Int = 0): ConversationListDto

  @GET("conversations/{id}") suspend fun conversation(@Path("id") id: String): ConversationDetailDto

  @PATCH("conversations/{id}") suspend fun renameConversation(@Path("id") id: String, @Body body: RenameRequest): ConversationDto

  @DELETE("conversations/{id}") suspend fun deleteConversation(@Path("id") id: String): Response<Unit>

  @Multipart
  @POST("voice/turn")
  suspend fun voiceTurn(@Part audio: MultipartBody.Part, @Part("conversation_id") conversationId: RequestBody?): VoiceTurnDto

  @POST("devices") suspend fun registerDevice(@Body body: DeviceRequest): DeviceDto

  /** Natural voice: raw 24 kHz 16-bit mono PCM, streamed. */
  @Streaming @POST("voice/speak") suspend fun speak(@Body body: SpeakRequest): ResponseBody
}
