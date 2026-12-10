package app.ferry

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import android.util.Size
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.ReaderException
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import java.util.concurrent.Executors

/** What the QR code in the Mac's Ferry window says: `ferry://pair?id=…&name=…&hosts=…&port=…&key=…`. */
data class PairingLink(val id: String, val name: String, val hosts: List<String>, val port: Int, val key: String) {
    companion object {
        fun parse(text: String): PairingLink? {
            val uri = runCatching { Uri.parse(text.trim()) }.getOrNull() ?: return null
            if (uri.scheme != "ferry" || uri.host != "pair") return null
            val id = uri.getQueryParameter("id")?.takeIf { it.isNotBlank() } ?: return null
            val key = uri.getQueryParameter("key")?.takeIf { it.isNotBlank() } ?: return null
            val port = uri.getQueryParameter("port")?.toIntOrNull()?.takeIf { it in 1..65535 } ?: return null
            val hosts = uri.getQueryParameter("hosts").orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() }
            val name = uri.getQueryParameter("name")?.takeIf { it.isNotBlank() } ?: "Mac"
            return PairingLink(id, name, hosts, port, key)
        }
    }
}

/**
 * Camera viewfinder that reads QR codes. Asks for the camera the first time it's shown and
 * explains what to do if that's refused. [onScan] gets every distinct code it reads.
 */
@Composable
fun QrScanner(onScan: (String) -> Unit, modifier: Modifier = Modifier, cornerRadius: androidx.compose.ui.unit.Dp = 20.dp) {
    val context = LocalContext.current
    var granted by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
    }
    var asked by remember { mutableStateOf(false) }
    val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        granted = it
        asked = true
    }
    LaunchedEffect(Unit) { if (!granted) request.launch(Manifest.permission.CAMERA) }

    Box(
        modifier
            .clip(SquircleShape(cornerRadius))
            .background(Color.Black),
        contentAlignment = Alignment.Center,
    ) {
        if (granted) {
            CameraPreview(onScan)
            // Where to hold the code.
            Box(
                Modifier
                    .size(200.dp)
                    .border(3.dp, Color.White.copy(alpha = 0.9f), FerryShapes.scanFrame)
            )
        } else if (asked) {
            Column(
                Modifier.padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    "Ferry needs the camera to scan the QR code on your Mac. It's only used while this scanner is open.",
                    color = Color.White,
                    textAlign = TextAlign.Center,
                    style = MaterialTheme.typography.bodyMedium,
                )
                Button(onClick = {
                    // After a second "no", Android stops asking, so send the user to Settings instead.
                    val activity = context as? android.app.Activity
                    if (activity != null && !activity.shouldShowRequestPermissionRationale(Manifest.permission.CAMERA)) {
                        context.startActivity(
                            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
                        )
                    } else {
                        request.launch(Manifest.permission.CAMERA)
                    }
                }) { Text("Allow camera") }
            }
        }
    }
}

@Composable
private fun CameraPreview(onScan: (String) -> Unit) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val latestOnScan by rememberUpdatedState(onScan)
    val previewView = remember {
        PreviewView(context).apply {
            scaleType = PreviewView.ScaleType.FILL_CENTER
            // The sheet is its own window; a TextureView draws there reliably, a SurfaceView can stay black.
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
        }
    }

    DisposableEffect(lifecycleOwner) {
        val executor = Executors.newSingleThreadExecutor()
        val reader = QRCodeReader()
        val hints = mapOf(
            DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE),
            DecodeHintType.TRY_HARDER to true,
        )
        var lastText: String? = null
        val analysis = ImageAnalysis.Builder()
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            .setResolutionSelector(
                ResolutionSelector.Builder()
                    .setResolutionStrategy(ResolutionStrategy(Size(1280, 720), ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER))
                    .build()
            )
            .build()
        analysis.setAnalyzer(executor) { image ->
            image.use {
                // The Y plane alone is a greyscale picture, which is all the QR decoder needs.
                val plane = it.planes[0]
                val buffer = plane.buffer
                val bytes = ByteArray(buffer.remaining()).also(buffer::get)
                val width = it.width
                val height = it.height
                val source = PlanarYUVLuminanceSource(bytes, plane.rowStride, height, 0, 0, width, height, false)
                val text = try {
                    reader.decode(BinaryBitmap(HybridBinarizer(source)), hints).text
                } catch (e: ReaderException) {
                    null
                } finally {
                    reader.reset()
                }
                if (text != null && text != lastText) {
                    lastText = text
                    ContextCompat.getMainExecutor(context).execute { latestOnScan(text) }
                }
            }
        }
        val preview = Preview.Builder().build().also { it.surfaceProvider = previewView.surfaceProvider }
        val future = ProcessCameraProvider.getInstance(context)
        var provider: ProcessCameraProvider? = null
        var disposed = false
        future.addListener({
            if (disposed) return@addListener
            provider = runCatching {
                future.get().also { it.bindToLifecycle(lifecycleOwner, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis) }
            }.onFailure { Ferry.toast("Couldn't open the camera.") }.getOrNull()
        }, ContextCompat.getMainExecutor(context))
        onDispose {
            disposed = true
            provider?.unbind(preview, analysis)
            analysis.clearAnalyzer()
            executor.shutdown()
        }
    }

    AndroidView(factory = { previewView }, modifier = Modifier.fillMaxSize())
}
