package com.syndicate.app.ui.camera

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Typeface
import android.net.Uri
import android.text.TextUtils
import android.util.Base64
import androidx.lifecycle.ViewModel
import com.syndicate.app.data.ai.ProofAuditor
import com.syndicate.app.data.model.Task
import com.syndicate.app.data.repository.SyndicateRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.ByteArrayOutputStream
import java.io.FileOutputStream
import java.text.DateFormat
import java.util.Date

class CameraProofViewModel : ViewModel() {

    fun taskFor(taskId: String): Task? =
        SyndicateRepository.tasks.value.firstOrNull { it.id == taskId }

    /**
     * Rotates the captured frame upright, stamps the task title and capture time onto it,
     * saves it as a JPEG in app-private storage, then moves the task to peer review.
     * Returns true on success.
     */
    suspend fun saveStampedProof(
        context: Context,
        taskId: String,
        taskTitle: String,
        capturedBitmap: Bitmap,
        rotationDegrees: Int
    ): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val matrix = Matrix().apply { postRotate(rotationDegrees.toFloat()) }
            val upright = Bitmap.createBitmap(
                capturedBitmap, 0, 0, capturedBitmap.width, capturedBitmap.height, matrix, true
            )
            val canvasBitmap = upright.copy(Bitmap.Config.ARGB_8888, true)
            stamp(canvasBitmap, taskTitle, System.currentTimeMillis())

            val dir = File(context.filesDir, "proofs").apply { mkdirs() }
            val file = File(dir, "$taskId.jpg")
            FileOutputStream(file).use { canvasBitmap.compress(Bitmap.CompressFormat.JPEG, 88, it) }

            val thumbnail = encodeThumbnail(canvasBitmap)
            val task = taskFor(taskId)
            SyndicateRepository.submitProof(taskId, Uri.fromFile(file).toString(), thumbnail)
            // Fire-and-forget: the AI B.S. Detector must never delay leaving the camera screen.
            if (task != null) ProofAuditor.auditInBackground(task, thumbnail)
            true
        }.getOrDefault(false)
    }

    /**
     * Downscales the stamped photo to at most [THUMBNAIL_MAX_SIDE] px and returns it as a Base64
     * JPEG (quality 65, roughly 30-50 KB) small enough to live inside a Firestore document.
     */
    private fun encodeThumbnail(source: Bitmap): String {
        val scale = THUMBNAIL_MAX_SIDE.toFloat() / maxOf(source.width, source.height)
        val thumbnail = if (scale < 1f) {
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
            thumbnail.compress(Bitmap.CompressFormat.JPEG, THUMBNAIL_QUALITY, out)
            out.toByteArray()
        }
        return Base64.encodeToString(bytes, Base64.NO_WRAP)
    }

    private fun stamp(bitmap: Bitmap, title: String, timestamp: Long) {
        val canvas = Canvas(bitmap)
        val textSize = bitmap.width / 26f
        val padding = textSize * 0.6f
        val bandHeight = textSize * 2f + padding * 3f

        val bandPaint = Paint().apply { color = Color.argb(170, 0, 0, 0) }
        canvas.drawRect(0f, bitmap.height - bandHeight, bitmap.width.toFloat(), bitmap.height.toFloat(), bandPaint)

        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            this.textSize = textSize
            typeface = Typeface.DEFAULT_BOLD
        }
        val timePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(230, 255, 255, 255)
            this.textSize = textSize * 0.9f
        }
        val available = bitmap.width - padding * 2
        val fittedTitle = TextUtils.ellipsize(title, android.text.TextPaint(titlePaint), available, TextUtils.TruncateAt.END)
        val time = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.MEDIUM).format(Date(timestamp))

        canvas.drawText(fittedTitle.toString(), padding, bitmap.height - bandHeight + padding + textSize, titlePaint)
        canvas.drawText(time, padding, bitmap.height - padding, timePaint)
    }

    private companion object {
        const val THUMBNAIL_MAX_SIDE = 480
        const val THUMBNAIL_QUALITY = 65
    }
}
