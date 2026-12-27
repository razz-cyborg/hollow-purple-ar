package com.example.hollowpurple

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Matrix
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarker
import java.util.concurrent.Executors
import kotlin.math.max

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { HollowPurpleApp() }
    }
}

@Composable
fun HollowPurpleApp() {
    val context = androidx.compose.ui.platform.LocalContext.current
    var granted by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(
                context, Manifest.permission.CAMERA
            ) == PackageManager.PERMISSION_GRANTED
        )
    }

    var handStatus by remember { mutableStateOf("Starting hand tracker...") }
    var fingerInfo by remember { mutableStateOf("") }

    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted = it }

    LaunchedEffect(Unit) {
        if (!granted) launcher.launch(Manifest.permission.CAMERA)
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF080014))
    ) {
        if (granted) {
            AndroidView(
                factory = { ctx ->
                    val view = PreviewView(ctx).apply {
                        scaleType = PreviewView.ScaleType.FILL_CENTER
                    }

                    val executor = Executors.newSingleThreadExecutor()
                    val mainHandler = Handler(Looper.getMainLooper())
                    val providerFuture =
                        ProcessCameraProvider.getInstance(ctx)

                    providerFuture.addListener({
                        val provider = providerFuture.get()

                        try {
                            val baseOptions = BaseOptions.builder()
                                .setModelAssetPath("hand_landmarker.task")
                                .build()

                            val options =
                                HandLandmarker.HandLandmarkerOptions.builder()
                                    .setBaseOptions(baseOptions)
                                    .setRunningMode(RunningMode.VIDEO)
                                    .setNumHands(1)
                                    .build()

                            val landmarker =
                                HandLandmarker.createFromOptions(ctx, options)

                            val preview = Preview.Builder().build()
                            preview.surfaceProvider = view.surfaceProvider

                            val analysis = ImageAnalysis.Builder()
                                .setBackpressureStrategy(
                                    ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST
                                )
                                .setOutputImageFormat(
                                    ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888
                                )
                                .build()

                            analysis.setAnalyzer(executor) { image ->
                                try {
                                    val plane = image.planes[0]
                                    val buffer = plane.buffer
                                    val bytes = ByteArray(buffer.remaining())
                                    buffer.get(bytes)

                                    val width = image.width
                                    val height = image.height
                                    val pixels = IntArray(width * height)

                                    for (y in 0 until height) {
                                        for (x in 0 until width) {
                                            val i = y * plane.rowStride +
                                                x * plane.pixelStride
                                            val r = bytes[i].toInt() and 255
                                            val g = bytes[i + 1].toInt() and 255
                                            val b = bytes[i + 2].toInt() and 255
                                            val a = if (plane.pixelStride >= 4)
                                                bytes[i + 3].toInt() and 255
                                            else 255

                                            pixels[y * width + x] =
                                                (a shl 24) or (r shl 16) or
                                                (g shl 8) or b
                                        }
                                    }

                                    val raw = Bitmap.createBitmap(
                                        width, height, Bitmap.Config.ARGB_8888
                                    )
                                    raw.setPixels(
                                        pixels, 0, width, 0, 0, width, height
                                    )

                                    val rotation = image.imageInfo.rotationDegrees
                                    val matrix = Matrix().apply {
                                        postRotate(rotation.toFloat())
                                    }

                                    val bitmap = if (rotation != 0) {
                                        Bitmap.createBitmap(
                                            raw, 0, 0, width, height, matrix, true
                                        )
                                    } else raw

                                    val mpImage =
                                        BitmapImageBuilder(bitmap).build()

                                    val timestamp = SystemClock.uptimeMillis()
                                    val result = landmarker.detectForVideo(
                                        mpImage, timestamp
                                    )

                                    val hand = result.landmarks().firstOrNull()

                                    if (hand != null && hand.size > 12) {
                                        val index = hand[8]
                                        val middle = hand[12]

                                        val message = String.format(
                                            java.util.Locale.US,
                                            "Index: %.2f, %.2f\nMiddle: %.2f, %.2f",
                                            index.x(), index.y(),
                                            middle.x(), middle.y()
                                        )

                                        mainHandler.post {
                                            handStatus = "HAND DETECTED"
                                            fingerInfo = message
                                        }
                                    } else {
                                        mainHandler.post {
                                            handStatus = "Show your hand to the camera"
                                            fingerInfo = ""
                                        }
                                    }

                                    if (bitmap !== raw) bitmap.recycle()
                                    raw.recycle()
                                } catch (e: Exception) {
                                    mainHandler.post {
                                        handStatus = "Tracker error: ${e.message}"
                                    }
                                } finally {
                                    image.close()
                                }
                            }

                            provider.unbindAll()
                            provider.bindToLifecycle(
                                context as ComponentActivity,
                                CameraSelector.DEFAULT_BACK_CAMERA,
                                preview,
                                analysis
                            )

                        } catch (e: Exception) {
                            mainHandler.post {
                                handStatus = "Camera error: ${e.message}"
                            }
                        }
                    }, ContextCompat.getMainExecutor(ctx))

                    view
                },
                modifier = Modifier.fillMaxSize()
            )
        }

        Column(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 42.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                "HOLLOW PURPLE",
                color = Color(0xFFCE8AFF),
                style = MaterialTheme.typography.headlineMedium
            )
            Spacer(Modifier.height(12.dp))
            Text(handStatus, color = Color.White)
            Spacer(Modifier.height(8.dp))
            Text(fingerInfo, color = Color(0xFFBDA5FF))
        }
    }
}
