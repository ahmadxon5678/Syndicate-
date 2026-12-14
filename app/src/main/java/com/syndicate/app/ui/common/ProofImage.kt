package com.syndicate.app.ui.common

import android.graphics.BitmapFactory
import android.util.Base64
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import coil3.compose.AsyncImage
import com.syndicate.app.data.model.Task
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Renders a task's proof photo; tapping it opens a fullscreen pinch-to-zoom lightbox. The Base64
 * thumbnail synced through Firestore is preferred so the photo shows on any phone; the local file / remote
 * URL is the fallback. Draws nothing without a photo.
 */
@Composable
fun ProofImage(
    task: Task,
    modifier: Modifier = Modifier,
    contentScale: ContentScale = ContentScale.Crop
) {
    var zoomed by remember { mutableStateOf(false) }
    val base64 = task.proofPhotoBase64

    if (!base64.isNullOrEmpty()) {
        val bitmap by produceState<ImageBitmap?>(initialValue = null, base64) {
            value = withContext(Dispatchers.Default) {
                runCatching {
                    val bytes = Base64.decode(base64, Base64.DEFAULT)
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
                }.getOrNull()
            }
        }
        bitmap?.let {
            Image(
                bitmap = it,
                contentDescription = "Proof photo for ${task.action}",
                contentScale = contentScale,
                modifier = modifier.clickable { zoomed = true }
            )
            if (zoomed) ZoomableImageDialog(image = it, onDismiss = { zoomed = false })
        }
    } else if (task.proofPhotoUrl != null) {
        AsyncImage(
            model = task.proofPhotoUrl,
            contentDescription = "Proof photo for ${task.action}",
            contentScale = contentScale,
            modifier = modifier.clickable { zoomed = true }
        )
        if (zoomed) {
            ZoomableDialog(onDismiss = { zoomed = false }) { zoomModifier ->
                AsyncImage(
                    model = task.proofPhotoUrl,
                    contentDescription = "Zoomed proof photo",
                    contentScale = ContentScale.Fit,
                    modifier = zoomModifier
                )
            }
        }
    }
}
