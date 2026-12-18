package com.orbitai.app.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.Logout
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.orbitai.app.AppContainer
import com.orbitai.app.BuildConfig
import com.orbitai.app.data.api.UserDto
import com.orbitai.app.ui.components.OrbitCard
import com.orbitai.app.ui.components.SectionLabel
import com.orbitai.app.ui.theme.Spacing
import kotlinx.coroutines.launch
import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Switch
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import com.orbitai.app.voice.TalkNotification
import com.orbitai.app.voice.NATURAL_VOICES
import androidx.compose.foundation.horizontalScroll
import androidx.compose.material3.FilterChip

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(container: AppContainer, onBack: () -> Unit) {
  var user by remember { mutableStateOf<UserDto?>(null) }
  var confirmSignOut by remember { mutableStateOf(false) }
  val scope = rememberCoroutineScope()
  LaunchedEffect(Unit) { user = runCatching { container.authRepository.me() }.getOrNull() }

  Column(Modifier.fillMaxSize()) {
    TopAppBar(
      title = { Text("Settings & Privacy") },
      navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") } },
      colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
    )
    Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = Spacing.screen), verticalArrangement = Arrangement.spacedBy(Spacing.lg)) {
      OrbitCard {
        SectionLabel("Account")
        Field("Name", user?.displayName ?: "—")
        Field("Email", user?.email ?: "—")
      }
      OrbitCard {
        SectionLabel("Server")
        Field("Backend", container.apiBaseUrl)
        Field("App version", BuildConfig.VERSION_NAME + if (BuildConfig.DEBUG) " (debug)" else "")
      }
      VoiceSettings(container)
      com.orbitai.app.ui.workspace.AppActionsCard()
      com.orbitai.app.ui.workspace.HeyOrbitCard(container)
      OrbitCard {
        SectionLabel("Privacy")
        Text(
          "Your sign-in tokens are encrypted with a key kept in this phone's secure hardware keystore. " +
            "AI keys stay on the OrbitAI server. Conversations are stored in your account only; " +
            "long-term memory is created only when you ask (Phase 3).",
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
      OutlinedButton(
        onClick = { confirmSignOut = true },
        modifier = Modifier.fillMaxWidth().height(52.dp),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
      ) {
        Icon(Icons.AutoMirrored.Outlined.Logout, contentDescription = null)
        Spacer(Modifier.padding(start = Spacing.sm))
        Text("Sign out")
      }
      Spacer(Modifier.height(Spacing.lg))
    }
  }

  if (confirmSignOut) {
    AlertDialog(
      onDismissRequest = { confirmSignOut = false },
      title = { Text("Sign out of OrbitAI?") },
      text = { Text("This phone will be signed out. Your conversations stay in your account.") },
      confirmButton = {
        TextButton(onClick = { confirmSignOut = false; scope.launch { container.authRepository.signOut() } }) {
          Text("Sign out", color = MaterialTheme.colorScheme.error)
        }
      },
      dismissButton = { TextButton(onClick = { confirmSignOut = false }) { Text("Cancel") } },
    )
  }
}

@Composable
private fun VoiceSettings(container: AppContainer) {
  val context = LocalContext.current
  val prefs = container.voicePrefs
  var lockScreen by remember { mutableStateOf(prefs.allowOnLockScreen) }
  var talkNotification by remember { mutableStateOf(prefs.talkNotification && TalkNotification.canPost(context)) }
  val notificationPermission =
    rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
      talkNotification = granted
      prefs.talkNotification = granted
      TalkNotification.sync(context, granted)
    }

  OrbitCard {
    SectionLabel("Voice")
    SwitchRow(
      title = "Answer on the lock screen",
      detail = "Talk through your earbuds with the phone locked. Off: unlock first.",
      checked = lockScreen,
    ) {
      lockScreen = it
      prefs.allowOnLockScreen = it
    }
    var natural by remember { mutableStateOf(prefs.naturalVoice) }
    var voiceName by remember { mutableStateOf(prefs.voiceName) }
    val scope = rememberCoroutineScope()
    SwitchRow(
      title = "Natural voice",
      detail = "OrbitAI's lifelike voice, streamed from the server (uses your OpenAI account, about a cent per few replies). Off: your phone's free built-in voice.",
      checked = natural,
    ) {
      natural = it
      prefs.naturalVoice = it
    }
    if (natural) {
      Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
        NATURAL_VOICES.forEach { (id, label) ->
          FilterChip(
            selected = voiceName == id,
            onClick = {
              voiceName = id
              prefs.voiceName = id
            },
            label = { Text(label) },
          )
        }
      }
    }
    TextButton(onClick = { scope.launch { container.speaker.speak("Hi, I'm OrbitAI. This is how I'll sound in your earbuds.") } }) {
      Text("Play a sample")
    }
    SwitchRow(
      title = "Talk notification",
      detail = "A quiet notification with a Talk button, always one tap away.",
      checked = talkNotification,
    ) { enabled ->
      if (enabled && !TalkNotification.canPost(context) && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
      } else {
        talkNotification = enabled
        prefs.talkNotification = enabled
        TalkNotification.sync(context, enabled)
      }
    }
  }
}

@Composable
private fun SwitchRow(title: String, detail: String, checked: Boolean, onChange: (Boolean) -> Unit) {
  Row(
    Modifier
      .fillMaxWidth()
      .toggleable(value = checked, role = Role.Switch, onValueChange = onChange)
      .padding(vertical = Spacing.sm),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Column(Modifier.weight(1f).padding(end = Spacing.md)) {
      Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface)
      Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    Switch(checked = checked, onCheckedChange = null)
  }
}

@Composable
private fun Field(label: String, value: String) {
  Row(Modifier.fillMaxWidth().padding(vertical = Spacing.sm)) {
    Text(label, Modifier.weight(0.35f), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Text(value, Modifier.weight(0.65f), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
  }
}
