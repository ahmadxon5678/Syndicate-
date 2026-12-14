package com.syndicate.app.ui.camera

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.TextButton
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import com.syndicate.app.ui.theme.Syn
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.launch

@Composable
fun CameraProofScreen(
    taskId: String,
    onSubmitted: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: CameraProofViewModel = viewModel()
) {
    val context = LocalContext.current
    val task = remember(taskId) { viewModel.taskFor(taskId) }

    var hasPermission by remember { mutableStateOf(hasCameraPermission(context)) }
    var permissionRequested by remember { mutableStateOf(false) }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasPermission = granted
        permissionRequested = true
    }

    LaunchedEffect(Unit) {
        if (!hasPermission) permissionLauncher.launch(Manifest.permission.CAMERA)
    }

    Box(modifier = modifier.fillMaxSize()) {
        when {
            task == null -> MessagePanel(
                title = "Task not found",
                body = "This commitment no longer exists.",
                primaryLabel = "Back",
                onPrimary = onCancel,
                onCancel = null
            )

            !hasPermission -> MessagePanel(
                title = "Camera access needed",
                body = if (permissionRequested) {
                    "Proof must be a live photo taken right now. Grant camera access to continue."
                } else {
                    "Requesting camera access..."
                },
                primaryLabel = "Grant camera access",
                onPrimary = {
                    // After a permanent denial the system dialog no longer appears, so fall back to app settings.
                    if (permissionRequested) {
                        context.startActivity(
                            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                                .setData(Uri.fromParts("package", context.packageName, null))
                        )
                    } else {
                        permissionLauncher.launch(Manifest.permission.CAMERA)
                    }
                },
                onCancel = onCancel
            )

            else -> CameraCapture(
                taskTitle = task.action,
                proofDescription = task.proofDescription,
                taskId = taskId,
                viewModel = viewModel,
                onSubmitted = onSubmitted,
                onCancel = onCancel
            )
        }
    }
}

@Composable
private fun CameraCapture(
    taskTitle: String,
    proofDescription: String,
    taskId: String,
    viewModel: CameraProofViewModel,
    onSubmitted: () -> Unit,
    onCancel: () -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()

    val previewView = remember { PreviewView(context) }
    val imageCapture = remember {
        ImageCapture.Builder()
            .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
            .build()
    }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(previewView) {
        val providerFuture = ProcessCameraProvider.getInstance(context)
        providerFuture.addListener({
            try {
                val provider = providerFuture.get()
                val preview = Preview.Builder().build().also {
                    it.surfaceProvider = previewView.surfaceProvider
                }
                provider.unbindAll()
                provider.bindToLifecycle(
                    lifecycleOwner,
                    CameraSelector.DEFAULT_BACK_CAMERA,
                    preview,
                    imageCapture
                )
            } catch (e: Exception) {
                error = "Could not start the camera: ${e.message}"
            }
        }, ContextCompat.getMainExecutor(context))
    }

    Box(modifier = Modifier.fillMaxSize()) {
        AndroidView(factory = { previewView }, modifier = Modifier.fillMaxSize())

        Column(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .background(
                    Brush.verticalGradient(
                        0f to Syn.Night.copy(alpha = 0.95f),
                        0.65f to Syn.Night.copy(alpha = 0.75f),
                        1f to Color.Transparent
                    )
                )
                .statusBarsPadding()
                .padding(start = 20.dp, end = 20.dp, top = 10.dp, bottom = 34.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            val legible = Shadow(Color.Black, blurRadius = 8f)
            Text(taskTitle, style = MaterialTheme.typography.titleLarge.copy(shadow = legible), color = Syn.Ink)
            Text(proofDescription, style = MaterialTheme.typography.bodyMedium.copy(shadow = legible), color = Syn.Ink)
        }

        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .background(Brush.verticalGradient(listOf(Color.Transparent, Syn.Night.copy(alpha = 0.85f))))
                .navigationBarsPadding()
                .padding(start = 20.dp, end = 20.dp, top = 34.dp, bottom = 18.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            error?.let {
                Text(it, color = Syn.Rose, textAlign = TextAlign.Center)
            }
            Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                TextButton(
                    onClick = onCancel,
                    enabled = !busy,
                    modifier = Modifier.align(Alignment.CenterStart)
                ) { Text("Cancel", color = Syn.Ink) }
                Box(
                    modifier = Modifier
                        .size(82.dp)
                        .border(4.dp, Color.White, CircleShape)
                        .padding(8.dp)
                        .clip(CircleShape)
                        .background(if (busy) Syn.InkFaint else Color.White)
                        .clickable(enabled = !busy) {
                            busy = true
                            error = null
                            imageCapture.takePicture(
                                ContextCompat.getMainExecutor(context),
                                object : ImageCapture.OnImageCapturedCallback() {
                                    override fun onCaptureSuccess(image: ImageProxy) {
                                        val bitmap = try {
                                            image.toBitmap()
                                        } catch (e: Exception) {
                                            null
                                        }
                                        val rotation = image.imageInfo.rotationDegrees
                                        image.close()
                                        if (bitmap == null) {
                                            busy = false
                                            error = "Could not read the photo. Try again."
                                            return
                                        }
                                        scope.launch {
                                            val saved = viewModel.saveStampedProof(
                                                context, taskId, taskTitle, bitmap, rotation
                                            )
                                            busy = false
                                            if (saved) onSubmitted() else error = "Could not save the photo. Try again."
                                        }
                                    }

                                    override fun onError(exception: ImageCaptureException) {
                                        busy = false
                                        error = "The camera didn't take that. Try again."
                                    }
                                }
                            )
                        },
                    contentAlignment = Alignment.Center
                ) {
                    if (busy) CircularProgressIndicator(color = Syn.Night, modifier = Modifier.size(30.dp))
                }
            }
        }
    }
}

@Composable
private fun MessagePanel(
    title: String,
    body: String,
    primaryLabel: String,
    onPrimary: () -> Unit,
    onCancel: (() -> Unit)?
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        Text(
            body,
            style = MaterialTheme.typography.bodyMedium,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(vertical = 12.dp)
        )
        Button(onClick = onPrimary) { Text(primaryLabel) }
        if (onCancel != null) {
            OutlinedButton(onClick = onCancel, modifier = Modifier.padding(top = 8.dp)) { Text("Cancel") }
        }
    }
}

private fun hasCameraPermission(context: Context): Boolean =
    ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
