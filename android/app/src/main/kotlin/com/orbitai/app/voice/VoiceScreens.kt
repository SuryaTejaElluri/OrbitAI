package com.orbitai.app.voice

import android.app.role.RoleManager
import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Headphones
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.orbitai.app.AppContainer
import com.orbitai.app.ui.components.OrbitCard
import com.orbitai.app.ui.components.OrbitOrb
import com.orbitai.app.ui.components.SectionLabel
import com.orbitai.app.ui.theme.Spacing
import kotlinx.coroutines.delay

@Composable
private fun rememberVoiceViewModel(container: AppContainer): VoiceViewModel =
  viewModel {
    VoiceViewModel(container.newCapture(), container.speaker, container.voiceRepository, RouterFocus(container.audioRouter)) { turn ->
      if (turn.deviceActions.isNotEmpty()) {
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) { container.deviceActions.perform(turn.deviceActions) }
      }
      if (turn.actions.any { it.agent == "task" }) container.workspace.syncReminders() // "remind me at 5" rings on this phone
    }
  }

/** Re-reads which earbuds are connected whenever the screen comes back or a turn changes phase. */
@Composable
private fun rememberHeadset(container: AppContainer, phase: VoicePhase): String? {
  var headset by remember { mutableStateOf(container.audioRouter.connectedHeadset()) }
  LaunchedEffect(phase) { headset = container.audioRouter.connectedHeadset() }
  LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { headset = container.audioRouter.connectedHeadset() }
  return headset
}

/** The Voice tab. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VoiceScreen(container: AppContainer) {
  val vm = rememberVoiceViewModel(container)
  val state by vm.state.collectAsStateWithLifecycle()
  val headset = rememberHeadset(container, state.phase)

  Column(Modifier.fillMaxSize()) {
    TopAppBar(title = { Text("Voice") }, colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background))
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Spacing.xl)) {
      VoicePanel(
        state = state,
        headsetName = headset,
        onStart = vm::start,
        onHold = vm::hold,
        onFinish = vm::finishListening,
        onCancel = vm::cancel,
        onDismissError = vm::dismissError,
        modifier = Modifier.fillMaxWidth().padding(top = Spacing.lg),
      )
      HandsFreeSetup(Modifier.padding(horizontal = Spacing.screen))
      com.orbitai.app.ui.workspace.HeyOrbitCard(container, Modifier.padding(horizontal = Spacing.screen))
      Spacer(Modifier.height(Spacing.lg))
    }
  }
}

/** How to reach OrbitAI without opening the app, with live status. */
@Composable
private fun HandsFreeSetup(modifier: Modifier) {
  val context = LocalContext.current
  var isAssistant by remember { mutableStateOf(isDefaultAssistant(context)) }
  LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { isAssistant = isDefaultAssistant(context) }

  OrbitCard(modifier) {
    SectionLabel("Talk without opening the app")
    Row(verticalAlignment = Alignment.CenterVertically) {
      Icon(
        if (isAssistant) Icons.Outlined.CheckCircle else Icons.Outlined.Headphones,
        contentDescription = null,
        tint = if (isAssistant) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.primary,
      )
      Spacer(Modifier.width(Spacing.md))
      Text(
        if (isAssistant) "OrbitAI is your digital assistant. Press and hold your earbud to talk, even with the phone locked."
        else "Make OrbitAI your digital assistant, then set your earbuds' press-and-hold to \"Voice assistant\" (in the HeyMelody app for OnePlus Buds).",
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.weight(1f),
      )
    }
    if (!isAssistant) {
      Spacer(Modifier.height(Spacing.md))
      Button(onClick = { openAssistantSettings(context) }, modifier = Modifier.fillMaxWidth()) { Text("Choose digital assistant") }
    }
    Spacer(Modifier.height(Spacing.md))
    Text(
      "Also: add the \"Talk to OrbitAI\" tile to Quick Settings, long-press the app icon, or turn on the Talk notification in Settings.",
      style = MaterialTheme.typography.bodySmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
  }
}

fun isDefaultAssistant(context: Context): Boolean =
  context.getSystemService(RoleManager::class.java)?.isRoleHeld(RoleManager.ROLE_ASSISTANT) == true

private fun openAssistantSettings(context: Context) {
  // The assistant role can't be granted from inside an app; this opens the system chooser.
  val intents = listOf(Intent(Settings.ACTION_VOICE_INPUT_SETTINGS), Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS), Intent(Settings.ACTION_SETTINGS))
  intents.firstOrNull { it.resolveActivity(context.packageManager) != null }?.let { context.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}

/**
 * Full-screen voice overlay opened by the earbud gesture / assistant key, the Quick Settings tile,
 * the notification or the app shortcut. Starts listening immediately and closes after answering.
 */
@Composable
fun VoiceOverlay(container: AppContainer, onClose: () -> Unit, onOpenApp: () -> Unit) {
  val session by container.tokenStore.state.collectAsState()
  Box(Modifier.fillMaxSize().safeDrawingPadding()) {
    IconButton(onClick = onClose, modifier = Modifier.align(Alignment.TopEnd).padding(Spacing.sm)) {
      Icon(Icons.Outlined.Close, contentDescription = "Close")
    }
    when {
      !session.loaded -> OrbitOrb(96.dp, Modifier.align(Alignment.Center))
      session.session == null ->
        Column(Modifier.align(Alignment.Center).padding(Spacing.xl), horizontalAlignment = Alignment.CenterHorizontally) {
          OrbitOrb(96.dp)
          Spacer(Modifier.height(Spacing.lg))
          Text("Sign in to OrbitAI first", style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
          Spacer(Modifier.height(Spacing.lg))
          OutlinedButton(onClick = onOpenApp) { Text("Open OrbitAI") }
        }
      else -> SignedInOverlay(container, onClose)
    }
  }
}

@Composable
private fun SignedInOverlay(container: AppContainer, onClose: () -> Unit) {
  val vm = rememberVoiceViewModel(container)
  val state by vm.state.collectAsStateWithLifecycle()
  val headset = rememberHeadset(container, state.phase)

  // Close a few seconds after answering, unless the user starts another question.
  LaunchedEffect(state.phase, state.turns) {
    if (state.phase == VoicePhase.Idle && state.turns > 0 && state.error == null) {
      delay(4_000)
      onClose()
    }
  }

  Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(top = 64.dp), horizontalAlignment = Alignment.CenterHorizontally) {
    VoicePanel(
      state = state,
      headsetName = headset,
      onStart = vm::start,
      onHold = vm::hold,
      onFinish = vm::finishListening,
      onCancel = vm::cancel,
      onDismissError = vm::dismissError,
      autoStart = true,
      modifier = Modifier.fillMaxWidth(),
    )
  }
}
