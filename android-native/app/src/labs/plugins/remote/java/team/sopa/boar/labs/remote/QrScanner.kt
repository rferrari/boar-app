package team.sopa.boar.labs.remote

import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.lifecycle.awaitInstance
import androidx.camera.view.PreviewView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.ReaderException
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import kotlinx.coroutines.CancellationException
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * The back camera, reading QR codes on the phone (CameraX for the frames, ZXing for the code: no Google Play services,
 * nothing sent anywhere). [onCode] gets the first code's text once, on the main thread; [onFailed]: the camera can't open.
 */
@Composable
internal fun QrScanner(modifier: Modifier, onFailed: () -> Unit, onCode: (String) -> Unit) {
    val ctx = LocalContext.current
    val owner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    val report by rememberUpdatedState(onCode)
    val failed by rememberUpdatedState(onFailed)
    val view = remember { PreviewView(ctx) }
    val worker = remember { Executors.newSingleThreadExecutor() }
    val found = remember { AtomicBoolean(false) }
    val provider = remember { AtomicReference<ProcessCameraProvider?>() }
    LaunchedEffect(Unit) {
        try {
            val p = ProcessCameraProvider.awaitInstance(ctx).also(provider::set)
            val preview = Preview.Builder().build().also { it.setSurfaceProvider(view.surfaceProvider) }
            val analysis = ImageAnalysis.Builder().setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST).build()
            val reader = QRCodeReader()
            analysis.setAnalyzer(worker) { image ->
                val text = image.use { decode(reader, it) }
                if (text != null && found.compareAndSet(false, true)) ContextCompat.getMainExecutor(ctx).execute { report(text) }
            }
            p.unbindAll()
            p.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // No back camera, or another app holds it.
            android.util.Log.w("BOAR", "qr camera: ${e.javaClass.simpleName}: ${e.message?.take(200)}")
            failed()
        }
    }
    DisposableEffect(Unit) {
        onDispose {
            provider.get()?.unbindAll()
            worker.shutdown()
        }
    }
    AndroidView({ view }, modifier)
}

/** The frame's brightness plane is all a QR code needs. */
private fun decode(reader: QRCodeReader, image: ImageProxy): String? {
    val plane = image.planes.firstOrNull() ?: return null
    val buf = plane.buffer
    val bytes = ByteArray(buf.remaining()).also { buf.get(it) }
    val source = PlanarYUVLuminanceSource(bytes, plane.rowStride, image.height, 0, 0, image.width, image.height, false)
    return try {
        reader.decode(BinaryBitmap(HybridBinarizer(source)), mapOf(DecodeHintType.TRY_HARDER to true)).text
    } catch (_: ReaderException) {
        null
    } finally {
        reader.reset()
    }
}
