package com.orbitai.app.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

// OrbitAI is dark-only by design: it reads as an "OS layer", and stays comfortable in earbuds-and-phone use at night.
private val OrbitColors =
  darkColorScheme(
    primary = Violet400,
    onPrimary = Violet950,
    primaryContainer = Violet900,
    onPrimaryContainer = Violet300,
    secondary = Cyan400,
    onSecondary = Cyan950,
    secondaryContainer = Cyan950,
    onSecondaryContainer = Cyan400,
    tertiary = Violet300,
    background = Space950,
    onBackground = TextPrimary,
    surface = Space900,
    onSurface = TextPrimary,
    surfaceVariant = Space800,
    onSurfaceVariant = TextSecondary,
    surfaceContainerLowest = Space950,
    surfaceContainerLow = Space900,
    surfaceContainer = Space850,
    surfaceContainerHigh = Space800,
    surfaceContainerHighest = Space700,
    outline = Space600,
    outlineVariant = Space700,
    error = Danger,
    onError = Space950,
    errorContainer = DangerContainer,
    onErrorContainer = Danger,
  )

private val OrbitShapes =
  Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp),
  )

/** Spacing scale (4dp grid). Use these instead of raw numbers in screens. */
object Spacing {
  val xs = 4.dp
  val sm = 8.dp
  val md = 12.dp
  val lg = 16.dp
  val xl = 24.dp
  val xxl = 32.dp
  val screen = 20.dp // horizontal screen padding
}

@Composable
fun OrbitAITheme(content: @Composable () -> Unit) {
  MaterialTheme(colorScheme = OrbitColors, typography = Typography, shapes = OrbitShapes, content = content)
}
