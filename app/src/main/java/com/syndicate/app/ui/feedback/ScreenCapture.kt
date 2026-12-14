package com.syndicate.app.ui.feedback

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.view.PixelCopy
import android.view.View
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream

private const val MAX_SIDE = 1280
private const val JPEG_QUALITY = 82
private const val MAX_BASE64_CHARS = 650_000

/** Gallery images are sampled down to roughly this size on load, so the preview stays sharp. */
private const val MAX_LOAD_SIDE = 2560

fun Context.findActivity(): Activity? {
    var current: Context? = this
    while (current is ContextWrapper) {
        if (current is Activity) return current
        current = current.baseContext
    }
    return null
}

/** Grabs what the user currently sees in this activity's window. */
object ScreenCapture {

    /** Delivers the window pixels on the main thread, or null if the window cannot be captured. */
    fun capture(activity: Activity, onResult: (Bitmap?) -> Unit) {
        val decor = activity.window.decorView
        if (decor.width <= 0 || decor.height <= 0) {
            onResult(null)
            return
        }
        val bitmap = Bitmap.createBitmap(decor.width, decor.height, Bitmap.Config.ARGB_8888)
        try {
            PixelCopy.request(
                activity.window,
                bitmap,
                { result -> onResult(if (result == PixelCopy.SUCCESS) bitmap else drawFallback(decor)) },
                Handler(Looper.getMainLooper())
            )
        } catch (e: IllegalArgumentException) {
            onResult(drawFallback(decor))
        }
    }

    private fun drawFallback(view: View): Bitmap? = runCatching {
        Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888).also { view.draw(Canvas(it)) }
    }.getOrNull()

    /**
     * Encodes a screenshot as a Base64 JPEG: longest side 1280px at quality 82. Only if the result would
     * exceed [MAX_BASE64_CHARS] (keeping the Firestore document well under 1 MB) is it shrunk further.
     */
    suspend fun encode(source: Bitmap): String = withContext(Dispatchers.Default) {
        var side = MAX_SIDE
        var quality = JPEG_QUALITY
        var encoded = ""
        repeat(8) {
            encoded = encodeOnce(source, side, quality)
            if (encoded.length <= MAX_BASE64_CHARS) return@withContext encoded
            side = (side * 0.8f).toInt().coerceAtLeast(320)
            quality = (quality - 4).coerceAtLeast(60)
        }
        encoded
    }

    private fun encodeOnce(source: Bitmap, maxSide: Int, quality: Int): String {
        val scale = maxSide.toFloat() / maxOf(source.width, source.height)
        val scaled = if (scale < 1f) {
            Bitmap.createScaledBitmap(
                source,
                (source.width * scale).toInt().coerceAtLeast(1),
                (source.height * scale).toInt().coerceAtLeast(1),
                true
            )
        } else {
            source
        }
        val bytes = ByteArrayOutputStream().use { out ->
            scaled.compress(Bitmap.CompressFormat.JPEG, quality, out)
            out.toByteArray()
        }
        return Base64.encodeToString(bytes, Base64.NO_WRAP)
    }

    /** Loads a gallery image, sampled down so a large photo never exhausts memory. */
    suspend fun load(context: Context, uri: Uri): Bitmap? = withContext(Dispatchers.IO) {
        runCatching {
            val resolver = context.contentResolver
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            var sample = 1
            while (bounds.outWidth / sample > MAX_LOAD_SIDE || bounds.outHeight / sample > MAX_LOAD_SIDE) sample *= 2
            val options = BitmapFactory.Options().apply { inSampleSize = sample }
            resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
        }.getOrNull()
    }
}
