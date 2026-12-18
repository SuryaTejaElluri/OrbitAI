package com.orbitai.app.ui.more

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.CheckCircleOutline
import androidx.compose.material.icons.outlined.Devices
import androidx.compose.material.icons.outlined.Hub
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.TaskAlt
import androidx.compose.material.icons.outlined.TravelExplore
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.navigation3.runtime.NavKey
import com.orbitai.app.AgentActivity
import com.orbitai.app.Devices
import com.orbitai.app.Research
import com.orbitai.app.SettingsKey
import com.orbitai.app.Tasks
import com.orbitai.app.ui.components.ChipTone
import com.orbitai.app.ui.components.NavRow
import com.orbitai.app.ui.components.OrbitCard
import com.orbitai.app.ui.components.SectionLabel
import com.orbitai.app.ui.components.StatusChip
import com.orbitai.app.ui.theme.Spacing

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MoreScreen(onOpen: (NavKey) -> Unit) {
  Column(Modifier.fillMaxSize()) {
    TopAppBar(title = { Text("More") }, colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background))
    Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = Spacing.screen), verticalArrangement = Arrangement.spacedBy(Spacing.lg)) {
      OrbitCard {
        SectionLabel("Workspace")
        NavRow(Icons.Outlined.TaskAlt, "Tasks & Planning", "Deadlines, priorities, daily plans", { onOpen(Tasks) })
        NavRow(Icons.Outlined.TravelExplore, "Research & Documents", "Answers from your own knowledge", { onOpen(Research) })
        NavRow(Icons.Outlined.Hub, "Agent Activity", "What your agents did, approvals", { onOpen(AgentActivity) })
      }
      OrbitCard {
        SectionLabel("System")
        NavRow(Icons.Outlined.Devices, "Connected Devices", "Phone, earbuds, laptop, watch", { onOpen(Devices) })
        NavRow(Icons.Outlined.Settings, "Settings & Privacy", "Account, server, sign out", { onOpen(SettingsKey) })
      }
    }
  }
}

/** Honest placeholder for features from later phases: what it will do and when. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ComingSoonScreen(title: String, icon: ImageVector, phase: String, summary: String, points: List<String>, onBack: (() -> Unit)? = null) {
  Column(Modifier.fillMaxSize()) {
    TopAppBar(
      title = { Text(title) },
      navigationIcon = { if (onBack != null) IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") } },
      colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
    )
    Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = Spacing.screen), verticalArrangement = Arrangement.spacedBy(Spacing.lg)) {
      OrbitCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
          Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(32.dp))
          Spacer(Modifier.weight(1f))
          StatusChip("Arrives in $phase", ChipTone.Planned)
        }
        Spacer(Modifier.height(Spacing.lg))
        Text(summary, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
      }
      OrbitCard {
        SectionLabel("What it will do")
        points.forEach { point ->
          Row(Modifier.padding(vertical = Spacing.xs), verticalAlignment = Alignment.Top) {
            Icon(Icons.Outlined.CheckCircleOutline, contentDescription = null, tint = MaterialTheme.colorScheme.secondary, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(Spacing.md))
            Text(point, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
          }
        }
      }
    }
  }
}
