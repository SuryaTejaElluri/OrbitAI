package com.orbitai.app

import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable

// The 9 primary screens from the product spec, plus conversation history.

@Serializable data object Dashboard : NavKey

/** [nonce] makes every "new conversation" a fresh screen with its own state. */
@Serializable data class Assistant(val conversationId: String? = null, val nonce: Long = 0) : NavKey

@Serializable data object Conversations : NavKey

@Serializable data object Voice : NavKey

@Serializable data object Memory : NavKey

@Serializable data object More : NavKey

@Serializable data object Tasks : NavKey

@Serializable data object Research : NavKey

@Serializable data object Devices : NavKey

@Serializable data object AgentActivity : NavKey

@Serializable data object SettingsKey : NavKey
