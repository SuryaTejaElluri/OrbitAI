package com.orbitai.app.ui.auth

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.orbitai.app.AppContainer
import com.orbitai.app.ui.components.ErrorBanner
import com.orbitai.app.ui.components.OrbitOrb
import com.orbitai.app.ui.theme.Spacing

@Composable
fun AuthScreen(container: AppContainer) {
  val vm: AuthViewModel = viewModel { AuthViewModel(container.authRepository) }
  val state by vm.state.collectAsStateWithLifecycle()
  val focus = LocalFocusManager.current
  var showPassword by rememberSaveable { mutableStateOf(false) }
  val registering = state.mode == AuthMode.Register

  Column(
    Modifier
      .fillMaxSize()
      .safeDrawingPadding()
      .imePadding()
      .verticalScroll(rememberScrollState())
      .padding(horizontal = Spacing.xl),
    horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    Spacer(Modifier.height(48.dp))
    OrbitOrb(112.dp)
    Spacer(Modifier.height(Spacing.lg))
    Text("OrbitAI", style = MaterialTheme.typography.displaySmall, color = MaterialTheme.colorScheme.onBackground)
    Text(
      "One AI brain. Every device. One continuous context.",
      style = MaterialTheme.typography.bodyMedium,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      textAlign = TextAlign.Center,
      modifier = Modifier.padding(top = Spacing.xs),
    )
    Spacer(Modifier.height(Spacing.xxl))

    Column(Modifier.widthIn(max = 440.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Spacing.md)) {
      SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        AuthMode.entries.forEachIndexed { index, mode ->
          SegmentedButton(
            selected = state.mode == mode,
            onClick = { vm.setMode(mode) },
            shape = SegmentedButtonDefaults.itemShape(index, AuthMode.entries.size),
            enabled = !state.busy,
          ) {
            Text(if (mode == AuthMode.SignIn) "Sign in" else "Create account")
          }
        }
      }

      AnimatedVisibility(registering) {
        OutlinedTextField(
          value = state.displayName,
          onValueChange = vm::setDisplayName,
          label = { Text("Your name (optional)") },
          singleLine = true,
          enabled = !state.busy,
          keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
          colors = fieldColors(),
          modifier = Modifier.fillMaxWidth(),
        )
      }

      OutlinedTextField(
        value = state.email,
        onValueChange = vm::setEmail,
        label = { Text("Email") },
        singleLine = true,
        enabled = !state.busy,
        isError = state.emailError != null,
        supportingText = state.emailError?.let { { Text(it) } },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = ImeAction.Next),
        colors = fieldColors(),
        modifier = Modifier.fillMaxWidth(),
      )

      OutlinedTextField(
        value = state.password,
        onValueChange = vm::setPassword,
        label = { Text("Password") },
        singleLine = true,
        enabled = !state.busy,
        isError = state.passwordError != null,
        supportingText = (state.passwordError ?: if (registering) "At least 8 characters" else null)?.let { { Text(it) } },
        visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
        trailingIcon = {
          IconButton(onClick = { showPassword = !showPassword }) {
            Icon(
              if (showPassword) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
              contentDescription = if (showPassword) "Hide password" else "Show password",
            )
          }
        },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { focus.clearFocus(); vm.submit() }),
        colors = fieldColors(),
        modifier = Modifier.fillMaxWidth(),
      )

      state.error?.let { ErrorBanner(it) }

      Button(
        onClick = { focus.clearFocus(); vm.submit() },
        enabled = !state.busy,
        modifier = Modifier.fillMaxWidth().height(52.dp),
        shape = MaterialTheme.shapes.medium,
      ) {
        if (state.busy) {
          CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
        } else {
          Text(if (registering) "Create account" else "Sign in", style = MaterialTheme.typography.titleSmall)
        }
      }

      Text(
        "Your conversations stay in your own OrbitAI account. AI keys never leave the server.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth().padding(top = Spacing.sm),
      )
    }
    Spacer(Modifier.height(Spacing.xxl))
  }
}

@Composable
private fun fieldColors() =
  OutlinedTextFieldDefaults.colors(
    focusedContainerColor = MaterialTheme.colorScheme.surfaceContainer,
    unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainer,
    disabledContainerColor = MaterialTheme.colorScheme.surfaceContainer,
    unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
  )
