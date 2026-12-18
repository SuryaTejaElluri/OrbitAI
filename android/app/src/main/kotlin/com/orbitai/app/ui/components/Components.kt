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
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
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

/** OrbitAI's identity (matches the app logo): a breathing core with a star orbiting it. */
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
  val angle = if (reduced) LOGO_STAR_ANGLE else rotation

  Canvas(modifier.size(size)) {
    val r = this.size.minDimension / 2f
    val c = center
    // Same geometry as the app logo (design/orbitai-logo.svg): tilted ellipse orbit, star on it.
    val rx = r * 0.86f
    val ry = rx * (11f / 31f)
    val ringWidth = r * 0.07f
    val oval = Offset(c.x - rx, c.y - ry)
    val ovalSize = androidx.compose.ui.geometry.Size(rx * 2, ry * 2)
    val rad = Math.toRadians(angle.toDouble())
    val star = Offset(c.x + rx * kotlin.math.cos(rad).toFloat(), c.y + ry * kotlin.math.sin(rad).toFloat())
    val starBehind = kotlin.math.sin(rad) < 0 // on the far half of the orbit

    drawCircle(Brush.radialGradient(listOf(Violet400.copy(alpha = 0.4f), Color.Transparent), c, r * 0.8f), r * 0.8f)
    rotate(LOGO_TILT, c) {
      drawArc(Cyan400.copy(alpha = 0.45f), 180f, 180f, false, oval, ovalSize, style = Stroke(ringWidth, cap = StrokeCap.Round))
      if (starBehind) drawStar(star, r, alpha = 0.55f)
      val core = r * 0.47f * scale
      drawCircle(
        Brush.linearGradient(listOf(Color(0xFFB9A2FF), Color(0xFF7C8CF8), Cyan400), start = Offset(c.x - core, c.y - core), end = Offset(c.x + core, c.y + core)),
        radius = core,
        center = c,
      )
      drawCircle(Brush.radialGradient(listOf(Color.White.copy(alpha = 0.5f), Color.Transparent), Offset(c.x - core * 0.35f, c.y - core * 0.47f), core * 0.6f), core, c)
      drawArc(Cyan400, 0f, 180f, false, oval, ovalSize, style = Stroke(ringWidth * 1.1f, cap = StrokeCap.Round))
      if (!starBehind) drawStar(star, r, alpha = 1f)
    }
  }
}

private const val LOGO_TILT = -22f
private const val LOGO_STAR_ANGLE = 23.6f // where the star sits in the static logo

/** OrbitAI's four-point star with a cyan glow. */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawStar(at: Offset, r: Float, alpha: Float) {
  val s = r * 0.17f
  drawCircle(Brush.radialGradient(listOf(Cyan400.copy(alpha = 0.75f * alpha), Color.Transparent), at, s * 1.15f), s * 1.15f, at)
  val k1 = s * 0.15f
  val k2 = s * 0.26f
  val path =
    androidx.compose.ui.graphics.Path().apply {
      moveTo(at.x, at.y - s)
      cubicTo(at.x + k1, at.y - k2, at.x + k2, at.y - k1, at.x + s, at.y)
      cubicTo(at.x + k2, at.y + k1, at.x + k1, at.y + k2, at.x, at.y + s)
      cubicTo(at.x - k1, at.y + k2, at.x - k2, at.y + k1, at.x - s, at.y)
      cubicTo(at.x - k2, at.y - k1, at.x - k1, at.y - k2, at.x, at.y - s)
      close()
    }
  drawPath(path, Color.White.copy(alpha = alpha))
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
