package pc.android.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import com.google.zxing.*
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import java.util.concurrent.Executors

/** ZXing decode of a camera luminance (Y) plane. Pure function, unit-tested without a camera. */
object QrDecoder {
    private val hints = mapOf(DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE), DecodeHintType.TRY_HARDER to true)
    fun decode(y: ByteArray, width: Int, height: Int, rowStride: Int = width): String? {
        val data = if (rowStride == width) y else ByteArray(width * height).also { for (r in 0 until height) System.arraycopy(y, r * rowStride, it, r * width, width) }
        val src = PlanarYUVLuminanceSource(data, width, height, 0, 0, width, height, false)
        return try { QRCodeReader().decode(BinaryBitmap(HybridBinarizer(src)), hints).text }
        catch (e: ReaderException) { try { QRCodeReader().decode(BinaryBitmap(HybridBinarizer(src.invert())), hints).text } catch (e2: ReaderException) { null } }
    }
    fun fromImage(img: ImageProxy): String? {
        val p = img.planes[0]; val buf = p.buffer; val bytes = ByteArray(buf.remaining()); buf.get(bytes)
        return decode(bytes, img.width, img.height, p.rowStride)
    }
}

/**
 * Camera QR scanner: CameraX (AOSP) preview + ImageAnalysis, ZXing decoding on a background thread. No Google Play
 * services or ML Kit, so it works in F-Droid builds and on GrapheneOS without sandboxed Play. Asks for the camera permission.
 */
@Composable
fun QrScannerView(onResult: (String) -> Unit, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current; val owner = LocalLifecycleOwner.current
    var granted by remember { mutableStateOf(ContextCompat.checkSelfPermission(ctx, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted = it }
    LaunchedEffect(Unit) { if (!granted) ask.launch(Manifest.permission.CAMERA) }
    if (!granted) { Text("Camera permission is needed to scan the code.", modifier = modifier.testTag("pc-camera-denied")); return }
    var done by remember { mutableStateOf(false) }
    val exec = remember { Executors.newSingleThreadExecutor() }
    DisposableEffect(Unit) { onDispose { exec.shutdown() } }
    AndroidView(modifier = modifier.size(260.dp).clip(RoundedCornerShape(20.dp)).testTag("pc-camera"), factory = { c ->
        val view = PreviewView(c)
        val future = ProcessCameraProvider.getInstance(c)
        future.addListener({
            val provider = future.get()
            val preview = Preview.Builder().build().also { it.surfaceProvider = view.surfaceProvider }
            val analysis = ImageAnalysis.Builder().setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST).build()
            analysis.setAnalyzer(exec) { img -> img.use { if (!done) QrDecoder.fromImage(it)?.let { t -> done = true; view.post { onResult(t) } } } }
            provider.unbindAll(); provider.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis)
        }, ContextCompat.getMainExecutor(c))
        view
    })
}
