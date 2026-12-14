package com.syndicate.app.ui.share

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.Typeface
import androidx.core.content.FileProvider
import androidx.core.content.res.ResourcesCompat
import com.syndicate.app.R
import com.syndicate.app.data.game.GameEngine
import com.syndicate.app.ui.ember.EmberArt
import com.syndicate.app.ui.ember.EmberMood
import com.syndicate.app.ui.ember.EmberStage
import java.io.File
import java.io.FileOutputStream

/** Weekly recap numbers, also shown on the shareable image. */
data class RecapStats(
    val proofs: Int,
    val focusMinutes: Int,
    val resisted: Int,
    val xp: Int,
    val activeDays: Int,
    val streak: Int
)

/** Renders shareable 4:5 images so a good week can travel outside the app. */
object ShareCards {

    private const val W = 1080
    private const val H = 1350

    private fun font(context: Context): Typeface =
        ResourcesCompat.getFont(context, R.font.outfit) ?: Typeface.DEFAULT

    private fun baseCard(): Pair<Bitmap, Canvas> {
        val bitmap = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val bg = Paint().apply {
            shader = LinearGradient(0f, 0f, 0f, H.toFloat(), 0xFF171A26.toInt(), 0xFF0A0B12.toInt(), Shader.TileMode.CLAMP)
        }
        canvas.drawRect(0f, 0f, W.toFloat(), H.toFloat(), bg)
        val glow = Paint().apply {
            shader = RadialGradient(W / 2f, 430f, 620f, 0x66FF6A2B, 0x00FF6A2B, Shader.TileMode.CLAMP)
        }
        canvas.drawRect(0f, 0f, W.toFloat(), H.toFloat(), glow)
        return bitmap to canvas
    }

    private fun text(context: Context, size: Float, color: Int, bold: Boolean = true) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create(font(context), if (bold) Typeface.BOLD else Typeface.NORMAL)
        textSize = size
        this.color = color
        textAlign = Paint.Align.CENTER
    }

    private fun drawEmber(canvas: Canvas, size: Int, top: Float) {
        val game = GameEngine.state.value
        val ember = EmberArt.bitmap(size, EmberMood.BLAZING, EmberStage.forLevel(game.level), game.emberSkin)
        canvas.drawBitmap(ember, (W - size) / 2f, top, null)
    }

    private fun footer(context: Context, canvas: Canvas) {
        canvas.drawText("SYNDICATE", W / 2f, H - 120f, text(context, 44f, Color.WHITE))
        canvas.drawText("Prove it. Together.", W / 2f, H - 66f, text(context, 32f, 0xFFB4B6C2.toInt(), bold = false))
    }

    fun shareStreak(context: Context, days: Int) {
        val (bitmap, canvas) = baseCard()
        drawEmber(canvas, 520, 130f)
        canvas.drawText("$days", W / 2f, 860f, text(context, 230f, 0xFFFFB938.toInt()))
        canvas.drawText("day streak", W / 2f, 950f, text(context, 64f, Color.WHITE))
        canvas.drawText("Every day proven with a live photo.", W / 2f, 1030f, text(context, 36f, 0xFFB4B6C2.toInt(), bold = false))
        footer(context, canvas)
        share(context, bitmap, "I'm on a $days-day streak on Syndicate. Think you can keep up?")
    }

    fun shareRecap(context: Context, stats: RecapStats) {
        val (bitmap, canvas) = baseCard()
        drawEmber(canvas, 360, 90f)
        canvas.drawText("My week on Syndicate", W / 2f, 540f, text(context, 62f, Color.WHITE))
        val rows = listOf(
            "${stats.proofs}" to "proofs submitted",
            "${stats.focusMinutes / 60}h ${stats.focusMinutes % 60}m" to "deep focus",
            "${stats.resisted}" to "distractions beaten",
            "${stats.activeDays}/7" to "days showed up"
        )
        rows.forEachIndexed { index, (value, label) ->
            val y = 680f + index * 130f
            canvas.drawText(value, W / 2f, y, text(context, 78f, 0xFFFFB938.toInt()))
            canvas.drawText(label, W / 2f, y + 46f, text(context, 34f, 0xFFB4B6C2.toInt(), bold = false))
        }
        footer(context, canvas)
        share(context, bitmap, "My week on Syndicate: ${stats.proofs} proofs and ${stats.focusMinutes} minutes of deep focus.")
    }

    private fun share(context: Context, bitmap: Bitmap, caption: String) {
        val dir = File(context.cacheDir, "share").apply { mkdirs() }
        val file = File(dir, "syndicate-share.png")
        FileOutputStream(file).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "image/png"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_TEXT, caption)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(send, "Share").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}
