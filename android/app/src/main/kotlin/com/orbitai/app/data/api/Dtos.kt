package com.orbitai.app.data.api

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

// Mirrors docs/API_CONTRACTS.md (backend /api/v1).

@Serializable
data class RegisterRequest(
  val email: String,
  val password: String,
  @SerialName("display_name") val displayName: String? = null,
  @SerialName("device_name") val deviceName: String? = null,
)

@Serializable
data class LoginRequest(
  val email: String,
  val password: String,
  @SerialName("device_name") val deviceName: String? = null,
)

@Serializable data class RefreshRequest(@SerialName("refresh_token") val refreshToken: String)

@Serializable
data class TokenPair(
  @SerialName("access_token") val accessToken: String,
  @SerialName("refresh_token") val refreshToken: String,
  @SerialName("token_type") val tokenType: String = "bearer",
  @SerialName("expires_in") val expiresIn: Int = 0,
)

@Serializable
data class UserDto(
  val id: String,
  val email: String,
  @SerialName("display_name") val displayName: String? = null,
  @SerialName("created_at") val createdAt: String,
)

@Serializable
data class ChatRequest(
  val message: String,
  @SerialName("conversation_id") val conversationId: String? = null,
  val channel: String = "text",
)

@Serializable
data class MessageDto(
  val id: String,
  val role: String,
  val content: String,
  val channel: String = "text",
  @SerialName("created_at") val createdAt: String,
)

@Serializable
data class ChatResponse(
  @SerialName("conversation_id") val conversationId: String,
  @SerialName("user_message") val userMessage: MessageDto,
  @SerialName("assistant_message") val assistantMessage: MessageDto,
  val actions: List<ActionDto> = emptyList(),
  @SerialName("pending_approvals") val pendingApprovals: List<PendingApprovalDto> = emptyList(),
  /** Things this phone should do itself: open an app, call a contact. */
  @SerialName("device_actions") val deviceActions: List<DeviceActionDto> = emptyList(),
)

@Serializable
data class ConversationDto(
  val id: String,
  val title: String,
  @SerialName("created_at") val createdAt: String,
  @SerialName("updated_at") val updatedAt: String,
  @SerialName("message_count") val messageCount: Int,
)

@Serializable
data class ConversationDetailDto(
  val id: String,
  val title: String,
  @SerialName("updated_at") val updatedAt: String,
  @SerialName("message_count") val messageCount: Int,
  val messages: List<MessageDto>,
)

@Serializable data class ConversationListDto(val items: List<ConversationDto>, val total: Int)

@Serializable data class RenameRequest(val title: String)

@Serializable data class HealthDto(val status: String, val version: String)

@Serializable
data class VoiceTurnDto(
  val transcript: String,
  @SerialName("conversation_id") val conversationId: String,
  @SerialName("user_message") val userMessage: MessageDto,
  @SerialName("assistant_message") val assistantMessage: MessageDto,
  val actions: List<ActionDto> = emptyList(),
  @SerialName("pending_approvals") val pendingApprovals: List<PendingApprovalDto> = emptyList(),
  /** Things this phone should do itself: open an app, call a contact. */
  @SerialName("device_actions") val deviceActions: List<DeviceActionDto> = emptyList(),
)

@Serializable data class SpeakRequest(val text: String, val voice: String? = null)

@Serializable
data class DeviceRequest(
  @SerialName("installation_id") val installationId: String,
  val name: String,
  val platform: String = "android",
  @SerialName("app_version") val appVersion: String? = null,
)

@Serializable
data class DeviceDto(
  val id: String,
  val name: String,
  val platform: String,
  @SerialName("app_version") val appVersion: String? = null,
  @SerialName("has_push") val hasPush: Boolean = false,
  val online: Boolean = false,
  @SerialName("last_seen_at") val lastSeenAt: String,
)

@Serializable data class ErrorEnvelope(val error: ErrorBody)

@Serializable
data class ErrorBody(
  val code: String,
  val message: String,
  @SerialName("request_id") val requestId: String? = null,
)
