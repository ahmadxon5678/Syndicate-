package com.syndicate.app.ui.ember

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import com.syndicate.app.data.game.EmberSkin
import kotlin.math.sin

enum class EmberMood { BLAZING, READY, HUNGRY, ASLEEP }

/** Ember grows up with the user's level. */
enum class EmberStage(val scale: Float, val sparks: Int) {
    SPARK(0.74f, 0), FLAME(0.84f, 3), BLAZE(0.93f, 6), INFERNO(1f, 10);

    companion object {
        fun forLevel(level: Int): EmberStage = when {
            level >= 20 -> INFERNO
            level >= 10 -> BLAZE
            level >= 5 -> FLAME
            else -> SPARK
        }
    }
}

private class EmberPalette(val deep: Int, val base: Int, val light: Int, val core: Int)

private fun paletteFor(skin: EmberSkin): EmberPalette = when (skin) {
    EmberSkin.EMBER -> EmberPalette(0xFFD92B16.toInt(), 0xFFFF6A2B.toInt(), 0xFFFFB938.toInt(), 0xFFFFF0B8.toInt())
    EmberSkin.AZURE -> EmberPalette(0xFF1B52E0.toInt(), 0xFF2F9BFF.toInt(), 0xFF6FE3FF.toInt(), 0xFFE4FBFF.toInt())
    EmberSkin.VERDANT -> EmberPalette(0xFF0B8F5E.toInt(), 0xFF1FD18A.toInt(), 0xFF9CF27A.toInt(), 0xFFF0FFD6.toInt())
    EmberSkin.AMETHYST -> EmberPalette(0xFF5B23D6.toInt(), 0xFF8B5CFF.toInt(), 0xFFE08BFF.toInt(), 0xFFFBE6FF.toInt())
    EmberSkin.SOLAR -> EmberPalette(0xFFE08A00.toInt(), 0xFFFFC107.toInt(), 0xFFFFEE58.toInt(), 0xFFFFFFE0.toInt())
    EmberSkin.PHANTOM -> EmberPalette(0xFF3B3F58.toInt(), 0xFF8D93B8.toInt(), 0xFFD5D9F2.toInt(), 0xFFFFFFFF.toInt())
}

/**
 * Draws Ember with the platform canvas, so the in-app character, the home-screen widget and share
 * cards are all the same creature. [phase] runs 0 to 1 and loops; it drives the flicker and blinking.
 */
object EmberArt {

    private fun flamePath(w: Float, h: Float, sway: Float, inset: Float): Path {
        fun x(v: Float) = (0.5f + (v - 0.5f) * (1f - inset)) * w
        fun y(v: Float) = (0.96f - (0.96f - v) * (1f - inset)) * h
        return Path().apply {
            moveTo(x(0.5f), y(0.96f))
            cubicTo(x(0.22f), y(0.96f), x(0.08f), y(0.76f), x(0.13f), y(0.58f))
            cubicTo(x(0.17f), y(0.42f), x(0.31f), y(0.36f), x(0.36f), y(0.22f))
            cubicTo(x(0.39f + sway * 0.3f), y(0.15f), x(0.45f + sway * 0.6f), y(0.08f), x(0.54f + sway), y(0.02f))
            cubicTo(x(0.56f + sway * 0.6f), y(0.16f), x(0.66f), y(0.22f), x(0.75f), y(0.34f))
            cubicTo(x(0.87f), y(0.48f), x(0.93f), y(0.66f), x(0.85f), y(0.79f))
            cubicTo(x(0.78f), y(0.91f), x(0.64f), y(0.96f), x(0.5f), y(0.96f))
            close()
        }
    }

    private fun dim(color: Int, amount: Float): Int {
        val r = (Color.red(color) * amount + 46 * (1 - amount)).toInt()
        val g = (Color.green(color) * amount + 48 * (1 - amount)).toInt()
        val b = (Color.blue(color) * amount + 60 * (1 - amount)).toInt()
        return Color.argb(Color.alpha(color), r, g, b)
    }

    fun draw(
        canvas: Canvas,
        size: Float,
        phase: Float,
        mood: EmberMood,
        stage: EmberStage,
        skin: EmberSkin
    ) {
        val p = paletteFor(skin)
        val brightness = when (mood) {
            EmberMood.BLAZING -> 1f
            EmberMood.READY -> 0.96f
            EmberMood.HUNGRY -> 0.62f
            EmberMood.ASLEEP -> 0.4f
        }
        val deep = dim(p.deep, brightness)
        val base = dim(p.base, brightness)
        val light = dim(p.light, brightness)
        val core = dim(p.core, brightness)

        val wave = sin(phase * 2 * Math.PI.toFloat())
        val wave2 = sin(phase * 4 * Math.PI.toFloat() + 1f)
        val energy = if (mood == EmberMood.BLAZING) 1.3f else if (mood == EmberMood.ASLEEP) 0.3f else 0.8f
        val sway = (wave * 0.055f + wave2 * 0.022f) * energy
        val stretch = 1f + wave2 * 0.022f * energy

        if (mood == EmberMood.BLAZING || mood == EmberMood.READY) drawSparks(canvas, size, phase, stage, light)

        canvas.save()
        val moodScale = if (mood == EmberMood.ASLEEP) 0.86f else 1f
        val scale = stage.scale * moodScale
        canvas.scale(scale, scale * stretch, size / 2f, size * 0.6f)

        // Soft glow behind the flame.
        val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        glowPaint.shader = RadialGradient(
            size / 2f, size * 0.62f, size * 0.62f,
            intArrayOf(withAlpha(base, if (mood == EmberMood.BLAZING) 120 else 60), withAlpha(base, 0)),
            null, Shader.TileMode.CLAMP
        )
        canvas.drawCircle(size / 2f, size * 0.62f, size * 0.62f, glowPaint)

        val outer = Paint(Paint.ANTI_ALIAS_FLAG)
        outer.shader = LinearGradient(0f, size, 0f, 0f, intArrayOf(deep, base, light), floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
        canvas.drawPath(flamePath(size, size, sway, 0f), outer)

        val middle = Paint(Paint.ANTI_ALIAS_FLAG)
        middle.shader = LinearGradient(0f, size, 0f, size * 0.25f, intArrayOf(base, light), null, Shader.TileMode.CLAMP)
        canvas.drawPath(flamePath(size, size, -sway * 0.7f, 0.24f), middle)

        val inner = Paint(Paint.ANTI_ALIAS_FLAG)
        inner.shader = LinearGradient(0f, size, 0f, size * 0.45f, intArrayOf(light, core), null, Shader.TileMode.CLAMP)
        canvas.drawPath(flamePath(size, size, sway * 0.5f, 0.52f), inner)

        drawFace(canvas, size, phase, mood)
        canvas.restore()

    }

    private fun withAlpha(color: Int, alpha: Int) = Color.argb(alpha, Color.red(color), Color.green(color), Color.blue(color))

    private fun drawFace(canvas: Canvas, size: Float, phase: Float, mood: EmberMood) {
        val eyeY = size * 0.66f
        val spread = size * 0.115f
        val cx = size / 2f
        val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF2A1208.toInt() }
        val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFF2A1208.toInt()
            style = Paint.Style.STROKE
            strokeWidth = size * 0.022f
            strokeCap = Paint.Cap.ROUND
        }

        val blinking = phase in 0.47f..0.52f
        if (mood == EmberMood.ASLEEP || blinking) {
            listOf(cx - spread, cx + spread).forEach { x ->
                val eye = RectF(x - size * 0.045f, eyeY - size * 0.03f, x + size * 0.045f, eyeY + size * 0.03f)
                canvas.drawArc(eye, 10f, 160f, false, line)
            }
        } else {
            val eyeH = if (mood == EmberMood.HUNGRY) size * 0.042f else size * 0.058f
            listOf(cx - spread, cx + spread).forEach { x ->
                canvas.drawOval(RectF(x - size * 0.042f, eyeY - eyeH, x + size * 0.042f, eyeY + eyeH), ink)
                val shine = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
                canvas.drawCircle(x + size * 0.014f, eyeY - eyeH * 0.42f, size * 0.014f, shine)
            }
        }

        val mouthY = eyeY + size * 0.085f
        when (mood) {
            EmberMood.BLAZING -> {
                val mouth = Path().apply {
                    addArc(RectF(cx - size * 0.06f, mouthY - size * 0.05f, cx + size * 0.06f, mouthY + size * 0.05f), 0f, 180f)
                    close()
                }
                canvas.drawPath(mouth, ink)
            }

            EmberMood.READY ->
                canvas.drawArc(RectF(cx - size * 0.045f, mouthY - size * 0.04f, cx + size * 0.045f, mouthY + size * 0.03f), 20f, 140f, false, line)

            EmberMood.HUNGRY ->
                canvas.drawArc(RectF(cx - size * 0.04f, mouthY, cx + size * 0.04f, mouthY + size * 0.06f), 200f, 140f, false, line)

            EmberMood.ASLEEP -> canvas.drawCircle(cx, mouthY + size * 0.005f, size * 0.012f, ink)
        }
    }

    private fun drawSparks(canvas: Canvas, size: Float, phase: Float, stage: EmberStage, color: Int) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        repeat(stage.sparks) { i ->
            val seed = (i * 37 % 100) / 100f
            val t = (phase + seed) % 1f
            val x = size * (0.2f + 0.6f * ((i * 53 % 100) / 100f)) + sin((t + seed) * 12f) * size * 0.03f
            val y = size * (0.72f - t * 0.72f)
            paint.color = withAlpha(color, ((1f - t) * 230).toInt())
            canvas.drawCircle(x, y, size * (0.012f + 0.012f * (1f - t)), paint)
        }
    }

    /** A still Ember for the widget and share cards. */
    fun bitmap(sizePx: Int, mood: EmberMood, stage: EmberStage, skin: EmberSkin): Bitmap {
        val bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        draw(Canvas(bitmap), sizePx.toFloat(), 0.2f, mood, stage, skin)
        return bitmap
    }
}
