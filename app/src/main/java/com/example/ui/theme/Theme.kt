package com.example.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable

// Accent for Star's controls. Keep the global scheme neutral for status and warning colors.
internal val StarAmber = androidx.compose.ui.graphics.Color(0xFFFFCC85)

private val GraphiteColorScheme = darkColorScheme(
    primary = TextPrimary,
    onPrimary = Graphite,
    primaryContainer = GraphiteHigh,
    onPrimaryContainer = TextPrimary,
    inversePrimary = Graphite,
    secondary = TextBody,
    onSecondary = Graphite,
    secondaryContainer = GraphiteHighest,
    onSecondaryContainer = TextPrimary,
    tertiary = StateWarn,
    onTertiary = Graphite,
    tertiaryContainer = StateWarnContainer,
    onTertiaryContainer = StateWarn,
    background = Graphite,
    onBackground = TextPrimary,
    surface = GraphiteRaised,
    onSurface = TextPrimary,
    surfaceVariant = GraphiteHigh,
    onSurfaceVariant = TextMuted,
    surfaceTint = Graphite, // no tinted elevation
    inverseSurface = TextBody,
    inverseOnSurface = Graphite,
    error = StateError,
    onError = Graphite,
    errorContainer = StateErrorContainer,
    onErrorContainer = StateError,
    outline = GraphiteLine,
    outlineVariant = GraphiteLineSoft,
    surfaceBright = GraphiteHighest,
    surfaceDim = Graphite,
    surfaceContainerLowest = Graphite,
    surfaceContainerLow = GraphiteRaised,
    surfaceContainer = GraphiteRaised,
    surfaceContainerHigh = GraphiteHigh,
    surfaceContainerHighest = GraphiteHighest
)

@Composable
fun AuraTheme(
    @Suppress("UNUSED_PARAMETER") darkTheme: Boolean = true, // kept for call-site compatibility; Aura is dark-only
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = GraphiteColorScheme,
        typography = Typography,
        content = content
    )
}

/** Switches readable on graphite: white track with a dark knob when on, gray knob and outline when off. */
@Composable
fun auraSwitchColors(): androidx.compose.material3.SwitchColors = androidx.compose.material3.SwitchDefaults.colors(
    checkedThumbColor = Graphite,
    checkedTrackColor = TextPrimary,
    checkedBorderColor = TextPrimary,
    checkedIconColor = TextPrimary,
    uncheckedThumbColor = TextMuted,
    uncheckedTrackColor = GraphiteHigh,
    uncheckedBorderColor = TextMuted,
    uncheckedIconColor = GraphiteHigh
)
