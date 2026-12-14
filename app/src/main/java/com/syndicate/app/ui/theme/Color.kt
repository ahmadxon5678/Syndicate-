package com.syndicate.app.ui.theme

import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color

/** Syndicate brand palette: a near-black night sky lit by Ember's fire. */
object Syn {
    val Night = Color(0xFF0A0B12)
    val Surface = Color(0xFF14161F)
    val SurfaceHigh = Color(0xFF1D2029)
    val SurfaceTop = Color(0xFF282C38)
    val Stroke = Color(0xFF2C303D)

    val Ink = Color(0xFFF6F4EF)
    val InkSoft = Color(0xFFB4B6C2)
    val InkFaint = Color(0xFF7D8090)

    val Ember = Color(0xFFFF6A2B)
    val EmberDeep = Color(0xFFE5391F)
    val Gold = Color(0xFFFFB938)
    val Violet = Color(0xFF8B6CFF)
    val Sky = Color(0xFF4CC2FF)
    val Mint = Color(0xFF35E0A1)
    val Rose = Color(0xFFFF4D6A)

    val EmberGradient = Brush.horizontalGradient(listOf(Ember, Gold))
    val VioletGradient = Brush.horizontalGradient(listOf(Violet, Sky))
    val MintGradient = Brush.horizontalGradient(listOf(Mint, Sky))
    val RoseGradient = Brush.horizontalGradient(listOf(Rose, Ember))
}
