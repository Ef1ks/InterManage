package app.retilo.collector.ui

import android.Manifest
import android.content.pm.PackageManager
import android.view.ViewGroup
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.retilo.collector.core.Journal
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.NotFoundException
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.common.HybridBinarizer
import java.util.concurrent.Executors

/** Skan aparatem, gdy urządzenie nie ma skanera Zebry. */
@Composable
fun CameraScan(onCode: (String) -> Unit, onClose: () -> Unit) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    var allowed by remember { mutableStateOf(context.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) }
    var refused by remember { mutableStateOf(false) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        allowed = it
        refused = !it
    }
    LaunchedEffect(Unit) { if (!allowed) permission.launch(Manifest.permission.CAMERA) }
    BackHandler(onBack = onClose)
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        if (allowed) {
            val view = remember {
                PreviewView(context).apply { layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT) }
            }
            AndroidView({ view }, Modifier.fillMaxSize())
            DisposableEffect(owner) {
                val worker = Executors.newSingleThreadExecutor()
                val main = ContextCompat.getMainExecutor(context)
                val future = ProcessCameraProvider.getInstance(context)
                var open = true
                future.addListener({
                    if (!open) return@addListener
                    try {
                        val preview = Preview.Builder().build().also { it.surfaceProvider = view.surfaceProvider }
                        val analysis = ImageAnalysis.Builder().setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST).build()
                        val reader = CodeReader()
                        analysis.setAnalyzer(worker) { image ->
                            val code = image.use(reader::read)
                            if (code != null) main.execute {
                                if (open) {
                                    open = false
                                    onCode(code)
                                }
                            }
                        }
                        val provider = future.get()
                        provider.unbindAll()
                        provider.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis)
                    } catch (error: Exception) {
                        Journal.write("Aparat", error)
                        onClose()
                    }
                }, main)
                onDispose {
                    open = false
                    if (future.isDone) runCatching { future.get().unbindAll() }
                    worker.shutdown()
                }
            }
        }
        Row(
            Modifier.fillMaxWidth().background(Color.Black.copy(alpha = 0.6f)).windowInsetsPadding(WindowInsets.safeDrawing).padding(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconAction(Icons.Close, "Zamknij", tint = Color.White, onClick = onClose)
            Text(if (refused) "Aplikacja nie ma zgody na aparat" else "Skieruj aparat na kod", style = Type.strong, color = Color.White)
        }
    }
}

private class CodeReader {
    private val reader = MultiFormatReader().apply {
        setHints(
            mapOf(
                DecodeHintType.POSSIBLE_FORMATS to listOf(
                    BarcodeFormat.EAN_13, BarcodeFormat.EAN_8, BarcodeFormat.UPC_A, BarcodeFormat.UPC_E, BarcodeFormat.CODE_128, BarcodeFormat.CODE_39,
                    BarcodeFormat.ITF, BarcodeFormat.QR_CODE, BarcodeFormat.DATA_MATRIX,
                ),
                DecodeHintType.TRY_HARDER to true,
            ),
        )
    }

    fun read(image: ImageProxy): String? {
        val plane = image.planes[0]
        val buffer = plane.buffer
        val stride = plane.rowStride
        val bytes = ByteArray(stride * image.height)
        buffer.get(bytes, 0, minOf(buffer.remaining(), bytes.size))
        // Kod trzymany poziomo i pionowo: drugie podejście na obrazie obróconym o 90°.
        return decode(bytes, stride, image.width, image.height) ?: decode(turned(bytes, stride, image.width, image.height), image.height, image.height, image.width)
    }

    private fun decode(bytes: ByteArray, stride: Int, width: Int, height: Int): String? = try {
        reader.decodeWithState(BinaryBitmap(HybridBinarizer(PlanarYUVLuminanceSource(bytes, stride, height, 0, 0, width, height, false)))).text
    } catch (_: NotFoundException) {
        null
    } finally {
        reader.reset()
    }

    private fun turned(bytes: ByteArray, stride: Int, width: Int, height: Int): ByteArray {
        val result = ByteArray(width * height)
        for (y in 0 until height) for (x in 0 until width) result[x * height + height - 1 - y] = bytes[y * stride + x]
        return result
    }
}
