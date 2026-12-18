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
private fun Field(label: String, value: String) {
  Row(Modifier.fillMaxWidth().padding(vertical = Spacing.sm)) {
    Text(label, Modifier.weight(0.35f), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Text(value, Modifier.weight(0.65f), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
  }
}
