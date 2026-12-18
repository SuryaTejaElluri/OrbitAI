package com.orbitai.app.voice

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Headphones
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.PhoneAndroid
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import kotlinx.coroutines.withTimeoutOrNull
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.orbitai.app.ui.components.ErrorBanner
import com.orbitai.app.ui.components.MarkdownText
import com.orbitai.app.ui.components.OrbitCard
import com.orbitai.app.ui.components.OrbitOrb
import com.orbitai.app.ui.components.SectionLabel
import com.orbitai.app.ui.theme.Spacing

private const val HOLD_THRESHOLD_MS = 400L

/**
 * The push-to-talk experience, shared by the Voice tab and the lock-screen/earbud overlay.
 * Tap the orb: hands-free (stops when you stop talking). Press and hold: talk while held.
 */
@Composable
fun VoicePanel(
  state: VoiceUiState,
  headsetName: String?,
  onStart: () -> Unit,
  onHold: (Boolean) -> Unit,
  onFinish: () -> Unit,
  onCancel: () -> Unit,
  onDismissError: () -> Unit,
  modifier: Modifier = Modifier,
  autoStart: Boolean = false,
) {
  val context = LocalContext.current
  var hasMic by remember {
    mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED)
  }
  var startAfterGrant by remember { mutableStateOf(false) }
  val permission =
    rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
      hasMic = granted
      if (granted && startAfterGrant) onStart()
      startAfterGrant = false
    }
  val startOrAsk = {
    if (hasMic) onStart()
    else {
      startAfterGrant = true
      permission.launch(Manifest.permission.RECORD_AUDIO)
    }
  }
  LaunchedEffect(autoStart) { if (autoStart) startOrAsk() }

  val phase by rememberUpdatedState(state.phase)
  val micGranted by rememberUpdatedState(hasMic)
  val ask by rememberUpdatedState(startOrAsk)
  val hold by rememberUpdatedState(onHold)
  val finish by rememberUpdatedState(onFinish)
  val cancel by rememberUpdatedState(onCancel)

  val scale by animateFloatAsState(if (state.phase == VoicePhase.Listening) 1f + state.level * 0.35f else 1f, label = "level")
  val status =
    when (state.phase) {
      VoicePhase.Idle -> if (hasMic) "Tap to talk, or hold while you speak" else "OrbitAI needs your microphone to listen"
      VoicePhase.Listening -> "Listening…"
      VoicePhase.Thinking -> "Thinking…"
      VoicePhase.Speaking -> "Speaking…"
    }

  Column(modifier, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(Spacing.lg)) {
    InputChip(headsetName)

    Box(
      Modifier
        .size(200.dp)
        .clip(CircleShape)
        .semantics {
          role = Role.Button
          contentDescription = if (state.phase == VoicePhase.Listening) "Stop and send" else "Talk to OrbitAI"
          stateDescription = status
        }
        // Keyed on Unit (state read through rememberUpdatedState) so a press in progress survives
        // the switch to "Listening".
        .pointerInput(Unit) {
          detectTapGestures(
            onPress = {
              when (phase) {
                VoicePhase.Idle -> {
                  if (!micGranted) {
                    ask()
                    return@detectTapGestures
                  }
                  ask() // starts listening
                  val releasedQuickly = withTimeoutOrNull(HOLD_THRESHOLD_MS) { tryAwaitRelease() } != null
                  if (!releasedQuickly) {
                    // Push-to-talk: keep listening through pauses while held, send on release.
                    hold(true)
                    tryAwaitRelease()
                    finish()
                  }
                }
                VoicePhase.Listening -> finish()
                VoicePhase.Speaking, VoicePhase.Thinking -> cancel()
              }
            }
          )
        },
      contentAlignment = Alignment.Center,
    ) {
      OrbitOrb(200.dp, Modifier.scale(scale), active = state.phase != VoicePhase.Idle)
      if (state.phase == VoicePhase.Idle) {
        Icon(Icons.Outlined.Mic, contentDescription = null, tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(36.dp))
      }
    }

    Text(status, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface, textAlign = TextAlign.Center)

    when {
      !hasMic && state.phase == VoicePhase.Idle -> Button(onClick = startOrAsk) { Text("Allow microphone") }
      state.phase == VoicePhase.Listening -> Button(onClick = onFinish) { Text("Send") }
      state.phase != VoicePhase.Idle ->
        OutlinedButton(onClick = onCancel) {
          Icon(Icons.Outlined.Stop, contentDescription = null)
          Spacer(Modifier.width(Spacing.sm))
          Text("Stop")
        }
    }

    state.error?.let { ErrorBanner(it, Modifier.padding(horizontal = Spacing.screen), "Dismiss", onDismissError) }

    if (state.heard != null) {
      OrbitCard(Modifier.padding(horizontal = Spacing.screen)) {
        SectionLabel("You said")
        Text(state.heard, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
        state.reply?.let {
          Spacer(Modifier.height(Spacing.lg))
          SectionLabel("OrbitAI")
          MarkdownText(it)
        }
      }
    }
  }
}

@Composable
private fun InputChip(headsetName: String?) {
  Row(
    Modifier.clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainerHigh).padding(horizontal = 14.dp, vertical = 8.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Icon(
      if (headsetName != null) Icons.Outlined.Headphones else Icons.Outlined.PhoneAndroid,
      contentDescription = null,
      tint = if (headsetName != null) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.onSurfaceVariant,
      modifier = Modifier.size(18.dp),
    )
    Spacer(Modifier.width(Spacing.sm))
    Text(
      headsetName?.let { "Using $it" } ?: "Phone microphone and speaker",
      style = MaterialTheme.typography.labelLarge,
      color = MaterialTheme.colorScheme.onSurface,
    )
  }
}
