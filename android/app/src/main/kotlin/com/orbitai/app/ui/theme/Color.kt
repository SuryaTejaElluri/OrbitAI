package com.orbitai.app.ui.theme

import androidx.compose.ui.graphics.Color

// OrbitAI dark palette: deep space background, violet "intelligence" primary, cyan "signal" accent.
// Text/background pairs below meet WCAG AA (4.5:1) or better.

// Surfaces (darkest -> lightest)
val Space950 = Color(0xFF07070D) // app background
val Space900 = Color(0xFF0E0E17) // surface
val Space850 = Color(0xFF14141F) // cards
val Space800 = Color(0xFF1B1B29) // raised cards, inputs
val Space700 = Color(0xFF272738) // borders, dividers
val Space600 = Color(0xFF3A3A50) // strong borders

// Text
val TextPrimary = Color(0xFFEDEDF5)   // 16.9:1 on Space950
val TextSecondary = Color(0xFFA3A3B8) // 7.9:1 on Space950
val TextTertiary = Color(0xFF8A8AA3)  // 5.6:1 on Space950 (captions only)

// Brand
val Violet400 = Color(0xFFA78BFA)     // primary on dark, 7.4:1 on Space950
val Violet300 = Color(0xFFC4B5FD)
val Violet900 = Color(0xFF2A1D57)     // primary container
val Violet950 = Color(0xFF160F33)
val Cyan400 = Color(0xFF22D3EE)       // accent / live signal, 10.6:1 on Space950
val Cyan950 = Color(0xFF062A33)

// Status
val Success = Color(0xFF34D399)
val Warning = Color(0xFFFBBF24)
val Danger = Color(0xFFF87171)
val DangerContainer = Color(0xFF3B1218)
