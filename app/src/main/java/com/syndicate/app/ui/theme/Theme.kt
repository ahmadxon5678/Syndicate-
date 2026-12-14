package com.syndicate.app.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

private val SyndicateColors = darkColorScheme(
    primary = Syn.Ember,
    onPrimary = Color(0xFF1A0A02),
    primaryContainer = Color(0xFF3B1E10),
    onPrimaryContainer = Syn.Gold,
    secondary = Syn.Violet,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFF28224A),
    onSecondaryContainer = Color(0xFFD5CCFF),
    tertiary = Syn.Mint,
    onTertiary = Color(0xFF01231A),
    tertiaryContainer = Color(0xFF0F3429),
    onTertiaryContainer = Syn.Mint,
    background = Syn.Night,
    onBackground = Syn.Ink,
    surface = Syn.Surface,
    onSurface = Syn.Ink,
    surfaceVariant = Syn.SurfaceHigh,
    onSurfaceVariant = Syn.InkSoft,
    surfaceContainerLowest = Syn.Night,
    surfaceContainerLow = Syn.Surface,
    surfaceContainer = Syn.Surface,
    surfaceContainerHigh = Syn.SurfaceHigh,
    surfaceContainerHighest = Syn.SurfaceTop,
    outline = Syn.Stroke,
    outlineVariant = Syn.Stroke,
    error = Syn.Rose,
    onError = Color.White,
    errorContainer = Color(0xFF45121F),
    onErrorContainer = Color(0xFFFFC2CD)
)

private val SyndicateShapes = Shapes(
    extraSmall = RoundedCornerShape(10.dp),
    small = RoundedCornerShape(14.dp),
    medium = RoundedCornerShape(18.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(30.dp)
)

/** Syndicate is dark by design: the brand is a fire burning at night, on every phone. */
@Composable
fun SyndicateTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = SyndicateColors,
        typography = Typography,
        shapes = SyndicateShapes
    ) {
        CompositionLocalProvider(LocalContentColor provides Syn.Ink, content = content)
    }
}
