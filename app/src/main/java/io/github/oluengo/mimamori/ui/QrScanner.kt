package io.github.oluengo.mimamori.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.zxing.BinaryBitmap
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import io.github.oluengo.mimamori.R
import java.util.concurrent.Executors

private fun allowed(context: Context) =
    ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

/** Camera preview that reports each new QR it reads. Decoding happens on the phone. */
@Composable
fun QrScanner(modifier: Modifier = Modifier, onCode: (String) -> Unit) {
    val context = LocalContext.current
    var granted by remember { mutableStateOf(allowed(context)) }
    var denied by remember { mutableStateOf(false) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        granted = it
        denied = !it
    }
    LaunchedEffect(Unit) { if (!granted) ask.launch(Manifest.permission.CAMERA) }
    LifecycleResumeEffect(Unit) {
        granted = allowed(context)
        onPauseOrDispose { }
    }
    Box(modifier.clip(RoundedCornerShape(16.dp)).background(Palette.dark), Alignment.Center) {
        if (granted) {
            Camera(onCode)
            Corners()
        } else {
            PlainButton(stringResource(R.string.allow_camera)) {
                if (denied) {
                    // Android may no longer show the question after a refusal.
                    context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)))
                } else {
                    ask.launch(Manifest.permission.CAMERA)
                }
            }
        }
    }
}

@Composable
private fun Camera(onCode: (String) -> Unit) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val report by rememberUpdatedState(onCode)
    val view = remember { PreviewView(context).apply { implementationMode = PreviewView.ImplementationMode.COMPATIBLE } }
    DisposableEffect(owner) {
        val main = ContextCompat.getMainExecutor(context)
        val worker = Executors.newSingleThreadExecutor()
        val future = ProcessCameraProvider.getInstance(context)
        var disposed = false
        var last: String? = null
        val preview = Preview.Builder().build()
        val analysis = ImageAnalysis.Builder().setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST).build()
        analysis.setAnalyzer(worker) { image ->
            val text = image.use(::readQr)
            if (text != null) main.execute {
                if (!disposed && text != last) {
                    last = text
                    report(text)
                }
            }
        }
        future.addListener({
            if (!disposed) {
                preview.setSurfaceProvider(view.surfaceProvider)
                runCatching { future.get().bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis) }
            }
        }, main)
        onDispose {
            disposed = true
            if (future.isDone) runCatching { future.get().unbind(preview, analysis) }
            analysis.clearAnalyzer()
            worker.shutdown()
        }
    }
    AndroidView({ view }, Modifier.fillMaxSize())
}

private fun readQr(image: ImageProxy): String? = runCatching {
    val plane = image.planes[0]
    val bytes = ByteArray(plane.buffer.remaining()).also(plane.buffer::get)
    // The last row may come without its padding.
    val rows = minOf(image.height, bytes.size / plane.rowStride)
    val source = PlanarYUVLuminanceSource(bytes, plane.rowStride, rows, 0, 0, image.width, rows, false)
    QRCodeReader().decode(BinaryBitmap(HybridBinarizer(source))).text
}.getOrNull()

@Composable
private fun Corners() = Canvas(Modifier.size(220.dp)) {
    val arm = 45.dp.toPx()
    val w = size.width
    val path = Path().apply {
        moveTo(0f, arm); lineTo(0f, 0f); lineTo(arm, 0f)
        moveTo(w - arm, 0f); lineTo(w, 0f); lineTo(w, arm)
        moveTo(w, w - arm); lineTo(w, w); lineTo(w - arm, w)
        moveTo(arm, w); lineTo(0f, w); lineTo(0f, w - arm)
    }
    drawPath(path, Color.White, style = Stroke(5.dp.toPx(), cap = StrokeCap.Round))
}
