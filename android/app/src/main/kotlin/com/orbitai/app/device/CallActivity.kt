package com.orbitai.app.device

import android.Manifest
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Call
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.orbitai.app.appContainer
import com.orbitai.app.ui.components.OrbitCard
import com.orbitai.app.ui.theme.OrbitAITheme
import com.orbitai.app.ui.theme.Spacing
import kotlinx.coroutines.delay

/**
 * "Call Priya": finds Priya in the phone's contacts, then calls after a short countdown the user can
 * cancel. Several matches -> the user picks; none -> says so. Also opened by a reminder's Call button
 * (the tap is the confirmation, so it calls straight away). Works over the lock screen.
 */
class CallActivity : ComponentActivity() {
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    enableEdgeToEdge(
      statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
      navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
    )
    setShowWhenLocked(true)
    setTurnScreenOn(true)
    val name = intent.getStringExtra(EXTRA_NAME).orEmpty()
    val immediate = intent.getBooleanExtra(EXTRA_IMMEDIATE, false)
    val actions = appContainer.deviceActions
    setContent {
      OrbitAITheme {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
          CallScreen(
            name = name,
            immediate = immediate,
            actions = actions,
            onCall = { number ->
              actions.call(number, this)
              finish()
            },
            onClose = ::finish,
          )
        }
      }
    }
  }

  companion object {
    private const val EXTRA_NAME = "name"
    private const val EXTRA_IMMEDIATE = "immediate"
    const val COUNTDOWN_SECONDS = 3

    fun intent(context: Context, name: String, immediate: Boolean = false): Intent =
      Intent(context, CallActivity::class.java)
        .putExtra(EXTRA_NAME, name)
        .putExtra(EXTRA_IMMEDIATE, immediate)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
  }
}

@Composable
private fun CallScreen(name: String, immediate: Boolean, actions: DeviceActions, onCall: (String) -> Unit, onClose: () -> Unit) {
  var canRead by remember { mutableStateOf(actions.canReadContacts()) }
  var refresh by remember { mutableIntStateOf(0) }
  val ask =
    rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
      canRead = actions.canReadContacts()
      refresh++
    }
  val choices = remember(canRead, refresh) { if (canRead) actions.findContacts(name) else emptyList() }
  var picked by remember(choices) { mutableStateOf(ContactRanker.single(choices)) }

  Column(
    Modifier.fillMaxSize().safeDrawingPadding().padding(Spacing.screen),
    verticalArrangement = Arrangement.Center,
    horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    when {
      !canRead -> {
        Message("To call $name, OrbitAI needs to look them up in your contacts. Contacts stay on this phone.")
        Spacer(Modifier.height(Spacing.lg))
        Button(onClick = { ask.launch(arrayOf(Manifest.permission.READ_CONTACTS, Manifest.permission.CALL_PHONE)) }) { Text("Allow contacts and calls") }
        TextButtonRow(onClose)
      }
      choices.isEmpty() -> {
        Message("I couldn't find \"$name\" in your contacts.")
        TextButtonRow(onClose)
      }
      picked != null -> Countdown(picked!!, if (immediate) 0 else CallActivity.COUNTDOWN_SECONDS, onCall, onClose)
      else -> {
        Text("Which $name?", style = MaterialTheme.typography.headlineSmall)
        Spacer(Modifier.height(Spacing.lg))
        choices.take(6).forEach { choice ->
          OrbitCard(Modifier.fillMaxWidth().padding(vertical = 4.dp), onClick = { picked = choice }) {
            Row(verticalAlignment = Alignment.CenterVertically) {
              Icon(Icons.Outlined.Person, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
              Spacer(Modifier.width(Spacing.md))
              Column {
                Text(choice.name, style = MaterialTheme.typography.titleMedium)
                Text(choice.number, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
              }
            }
          }
        }
        TextButtonRow(onClose)
      }
    }
  }
}

@Composable
private fun Countdown(choice: ContactRanker.Choice, seconds: Int, onCall: (String) -> Unit, onClose: () -> Unit) {
  var left by remember(choice) { mutableIntStateOf(seconds) }
  LaunchedEffect(choice) {
    while (left > 0) {
      delay(1000)
      left--
    }
    onCall(choice.number)
  }
  Icon(Icons.Outlined.Call, contentDescription = null, tint = MaterialTheme.colorScheme.secondary, modifier = Modifier.size(56.dp))
  Spacer(Modifier.height(Spacing.lg))
  Text("Calling ${choice.name}", style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
  Text(choice.number, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
  Spacer(Modifier.height(Spacing.md))
  if (left > 0) Text("in $left…", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
  Spacer(Modifier.height(Spacing.xl))
  Row(horizontalArrangement = Arrangement.spacedBy(Spacing.md)) {
    OutlinedButton(onClick = onClose) { Text("Cancel") }
    Button(onClick = { onCall(choice.number) }) { Text("Call now") }
  }
}

@Composable
private fun Message(text: String) {
  Text(text, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
}

@Composable
private fun TextButtonRow(onClose: () -> Unit) {
  Spacer(Modifier.height(Spacing.lg))
  OutlinedButton(onClick = onClose) { Text("Close") }
}
