package de.local.spritpreise.ui

import androidx.compose.material3.*
import androidx.compose.ui.graphics.Color

// Eigene Farben für Android 8 bis 11, abgeleitet aus der Farbe des App-Symbols (#00696E)
val BRAND_LIGHT = lightColorScheme(
    primary = Color(0xFF1A696D), onPrimary = Color(0xFFE5FEFF), primaryContainer = Color(0xFFA8EFF3), onPrimaryContainer = Color(0xFF005B60),
    inversePrimary = Color(0xFFB3FAFF), secondary = Color(0xFF4A6365), onSecondary = Color(0xFFE5FEFF), secondaryContainer = Color(0xFFCCE8E9),
    onSecondaryContainer = Color(0xFF3D5658), tertiary = Color(0xFF3D637F), onTertiary = Color(0xFFF5F9FF), tertiaryContainer = Color(0xFFB5DCFC),
    onTertiaryContainer = Color(0xFF274F69), background = Color(0xFFF6FAFA), onBackground = Color(0xFF2A3435), surface = Color(0xFFF6FAFA),
    onSurface = Color(0xFF2A3435), surfaceVariant = Color(0xFFDAE5E5), onSurfaceVariant = Color(0xFF566162), surfaceTint = Color(0xFF1A696D),
    inverseSurface = Color(0xFF0A0F0F), inverseOnSurface = Color(0xFF999E9E), error = Color(0xFFA83836), onError = Color(0xFFFFF7F6),
    errorContainer = Color(0xFFFFDAD6), onErrorContainer = Color(0xFF6E0A12), outline = Color(0xFF727D7D), outlineVariant = Color(0xFFA9B4B4),
    scrim = Color(0xFF000000), surfaceBright = Color(0xFFF6FAFA), surfaceDim = Color(0xFFD1DCDD), surfaceContainer = Color(0xFFE7EFF0),
    surfaceContainerHigh = Color(0xFFE1EAEA), surfaceContainerHighest = Color(0xFFDAE5E5), surfaceContainerLow = Color(0xFFEEF5F5), surfaceContainerLowest = Color(0xFFFFFFFF))
val BRAND_DARK = darkColorScheme(
    primary = Color(0xFF9BD0D3), onPrimary = Color(0xFF0C474B), primaryContainer = Color(0xFF255A5D), onPrimaryContainer = Color(0xFFB8EDF0),
    inversePrimary = Color(0xFF33676A), secondary = Color(0xFFB1CCCD), onSecondary = Color(0xFF2C4446), secondaryContainer = Color(0xFF273F41),
    onSecondaryContainer = Color(0xFFA9C4C6), tertiary = Color(0xFFCFE8FF), onTertiary = Color(0xFF315772), tertiaryContainer = Color(0xFF274F69),
    onTertiaryContainer = Color(0xFFCFE8FF), background = Color(0xFF0A0F0F), onBackground = Color(0xFFDCE8E8), surface = Color(0xFF0A0F0F),
    onSurface = Color(0xFFDCE8E8), surfaceVariant = Color(0xFF1D2828), onSurfaceVariant = Color(0xFFA2ADAE), surfaceTint = Color(0xFF9BD0D3),
    inverseSurface = Color(0xFFF6FAFA), inverseOnSurface = Color(0xFF515656), error = Color(0xFFFA746F), onError = Color(0xFF490006),
    errorContainer = Color(0xFF7A2A20), onErrorContainer = Color(0xFFFFDAD4), outline = Color(0xFF6D7778), outlineVariant = Color(0xFF3F4A4A),
    scrim = Color(0xFF000000), surfaceBright = Color(0xFF242E2F), surfaceDim = Color(0xFF0A0F0F), surfaceContainer = Color(0xFF192122),
    surfaceContainerHigh = Color(0xFF1D2828), surfaceContainerHighest = Color(0xFF283434), surfaceContainerLow = Color(0xFF0E1515), surfaceContainerLowest = Color(0xFF000000))
