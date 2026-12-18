package com.orbitai.app.ui.components

import android.provider.Settings
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.orbitai.app.ui.theme.Cyan400
import com.orbitai.app.ui.theme.Spacing
import com.orbitai.app.ui.theme.Violet400
import com.orbitai.app.ui.theme.Violet900

/** True when the user turned animations off in system settings. */
@Composable
fun rememberReducedMotion(): Boolean {
  val context = LocalContext.current
  return remember {
    Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
  }
}

/** OrbitAI's identity: a softly breathing violet-to-cyan orb with an orbit ring. */
@Composable
fun OrbitOrb(size: Dp, modifier: Modifier = Modifier, active: Boolean = false) {
  val reduced = rememberReducedMotion()
  val transition = rememberInfiniteTransition(label = "orb")
  val pulse by
    transition.animateFloat(
      initialValue = 0.92f,
      targetValue = 1f,
      animationSpec = infiniteRepeatable(tween(if (active) 700 else 2600, easing = FastOutSlowInEasing), RepeatMode.Reverse),
      label = "pulse",
    )
  val rotation by
    transition.animateFloat(
      initialValue = 0f,
      targetValue = 360f,
      animationSpec = infiniteRepeatable(tween(if (active) 2400 else 9000)),
      label = "rotation",
    )
  val scale = if (reduced) 1f else pulse
  val angle = if (reduced) 45f else rotation

  Canvas(modifier.size(size)) {
    val r = this.size.minDimension / 2f
    // Halo
    drawCircle(Brush.radialGradient(listOf(Violet400.copy(alpha = 0.28f), Color.Transparent), center, r), r)
    // Core
    drawCircle(
      Brush.linearGradient(listOf(Violet400, Cyan400), start = Offset(0f, 0f), end = Offset(this.size.width, this.size.height)),
      radius = r * 0.52f * scale,
    )
    drawCircle(Brush.radialGradient(listOf(Color.White.copy(alpha = 0.35f), Color.Transparent), center.copy(x = center.x - r * 0.15f, y = center.y - r * 0.18f), r * 0.4f), r * 0.5f * scale)
    // Orbit ring with a satellite
    drawCircle(Cyan400.copy(alpha = 0.35f), radius = r * 0.82f, style = androidx.compose.ui.graphics.drawscope.Stroke(width = r * 0.035f))
    val rad = Math.toRadians(angle.toDouble())
    drawCircle(Cyan400, radius = r * 0.075f, center = Offset(center.x + (r * 0.82f * kotlin.math.cos(rad)).toFloat(), center.y + (r * 0.82f * kotlin.math.sin(rad)).toFloat()))
  }
}

@Composable
fun OrbitCard(modifier: Modifier = Modifier, onClick: (() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
  val shape = MaterialTheme.shapes.large
  Column(
    modifier
      .fillMaxWidth()
      .clip(shape)
      .background(MaterialTheme.colorScheme.surfaceContainer)
      .border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape)
      .then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier)
      .padding(Spacing.lg),
    content = content,
  )
}

enum class ChipTone { Live, Ready, Planned, Danger }

@Composable
fun StatusChip(text: String, tone: ChipTone, modifier: Modifier = Modifier) {
  val (fg, bg) =
    when (tone) {
      ChipTone.Live -> MaterialTheme.colorScheme.secondary to MaterialTheme.colorScheme.secondaryContainer
      ChipTone.Ready -> MaterialTheme.colorScheme.primary to Violet900
      ChipTone.Planned -> MaterialTheme.colorScheme.onSurfaceVariant to MaterialTheme.colorScheme.surfaceContainerHigh
      ChipTone.Danger -> MaterialTheme.colorScheme.error to MaterialTheme.colorScheme.errorContainer
    }
  Row(
    modifier.clip(CircleShape).background(bg).padding(horizontal = 10.dp, vertical = 4.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    if (tone == ChipTone.Live || tone == ChipTone.Danger) {
      Box(Modifier.size(6.dp).clip(CircleShape).background(fg))
      Spacer(Modifier.width(6.dp))
    }
    Text(text, style = MaterialTheme.typography.labelMedium, color = fg)
  }
}

@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier) {
  Text(
    text.uppercase(),
    modifier = modifier.padding(bottom = Spacing.sm),
    style = MaterialTheme.typography.labelSmall,
    color = MaterialTheme.colorScheme.onSurfaceVariant,
  )
}

@Composable
fun NavRow(icon: ImageVector, title: String, subtitle: String?, onClick: () -> Unit, trailing: @Composable (() -> Unit)? = null) {
  Row(
    Modifier
      .fillMaxWidth()
      .clip(MaterialTheme.shapes.medium)
      .clickable(role = Role.Button, onClick = onClick)
      .padding(vertical = Spacing.md, horizontal = Spacing.sm),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Box(
      Modifier.size(40.dp).clip(MaterialTheme.shapes.small).background(MaterialTheme.colorScheme.surfaceContainerHigh),
      contentAlignment = Alignment.Center,
    ) {
      Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
    }
    Column(Modifier.weight(1f).padding(horizontal = Spacing.md)) {
      Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface)
      if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    if (trailing != null) trailing()
    Icon(Icons.Outlined.ChevronRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
  }
}

@Composable
fun ErrorBanner(message: String, modifier: Modifier = Modifier, actionLabel: String? = null, onAction: (() -> Unit)? = null) {
  Row(
    modifier
      .fillMaxWidth()
      .clip(MaterialTheme.shapes.medium)
      .background(MaterialTheme.colorScheme.errorContainer)
      .padding(start = Spacing.md, end = Spacing.xs, top = Spacing.xs, bottom = Spacing.xs),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
  ) {
    Icon(Icons.Outlined.ErrorOutline, contentDescription = null, tint = MaterialTheme.colorScheme.error)
    Text(message, Modifier.weight(1f).padding(vertical = Spacing.sm), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onErrorContainer)
    if (actionLabel != null && onAction != null) TextButton(onClick = onAction) { Text(actionLabel) }
  }
}
