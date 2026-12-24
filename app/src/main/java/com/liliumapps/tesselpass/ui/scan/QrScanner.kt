package com.liliumapps.tesselpass.ui.scan

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.view.CameraController
import androidx.camera.view.LifecycleCameraController
import androidx.camera.view.PreviewView
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FlashOff
import androidx.compose.material.icons.filled.FlashOn
import androidx.compose.material.icons.filled.Image
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.liliumapps.tesselpass.R
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.LuminanceSource
import com.google.zxing.MultiFormatReader
import com.google.zxing.NotFoundException
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/** Reads QR codes with ZXing, entirely in memory. */
object QrDecoder {
    private val hints = mapOf(
        DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE),
        DecodeHintType.TRY_HARDER to true,
        // Light-on-dark codes, as on a site in dark mode.
        DecodeHintType.ALSO_INVERTED to true,
    )

    fun decode(source: LuminanceSource): String? {
        val reader = MultiFormatReader().apply { setHints(hints) }
        return try {
            reader.decodeWithState(BinaryBitmap(HybridBinarizer(source))).text
        } catch (_: NotFoundException) {
            null
        } catch (_: Exception) {
            null
        } finally {
            reader.reset()
        }
    }

    /** The luminance plane of a camera frame. */
    fun decode(image: ImageProxy): String? {
        val plane = image.planes.firstOrNull() ?: return null
        val buffer = plane.buffer.duplicate().apply { rewind() }
        val data = ByteArray(buffer.remaining()).also { buffer.get(it) }
        val rowStride = plane.rowStride
        val height = image.height
        if (data.size < rowStride * (height - 1) + image.width) return null
        return decode(PlanarYUVLuminanceSource(data, rowStride, height, 0, 0, image.width, height, false))
    }

    fun decode(bitmap: Bitmap): String? {
        val pixels = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        return decode(RGBLuminanceSource(bitmap.width, bitmap.height, pixels))
    }
}

/** A picked image, scaled down so a large photo can't exhaust memory. */
fun loadPickedBitmap(context: Context, uri: Uri, maxSide: Int = 2000): Bitmap {
    // ImageDecoder also applies the photo's EXIF rotation.
    val source = ImageDecoder.createSource(context.contentResolver, uri)
    return ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        val longest = maxOf(info.size.width, info.size.height)
        if (longest > maxSide) {
            val scale = maxSide.toFloat() / longest
            decoder.setTargetSize((info.size.width * scale).toInt(), (info.size.height * scale).toInt())
        }
    }
}

/**
 * Scan a one-time code QR (an `otpauth://` link) with the camera, or read one from a screenshot.
 * [accept] decides whether a decoded value is usable; when it isn't, [rejectMessage] is shown and
 * scanning carries on. [title] and [hint] replace the one-time code wording for other QR codes.
 */
@Composable
fun QrScanDialog(
    accept: (String) -> Boolean,
    rejectMessage: String,
    onResult: (String) -> Unit,
    onDismiss: () -> Unit,
    title: String? = null,
    hint: String? = null,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var notice by remember { mutableStateOf<String?>(null) }
    val noQrFound = stringResource(R.string.scan_qr_none_found)
    val pickImage = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val text = withContext(Dispatchers.Default) {
                runCatching { loadPickedBitmap(context, uri).let { bmp -> QrDecoder.decode(bmp).also { bmp.recycle() } } }.getOrNull()
            }
            when {
                text == null -> notice = noQrFound
                accept(text) -> onResult(text)
                else -> notice = rejectMessage
            }
        }
    }
    val fromImage = { pickImage.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }

    ScanWindow(onDismiss) {
        CameraGate(
            why = stringResource(R.string.scan_qr_camera_why),
            onDismiss = onDismiss,
            fallback = { TextButton(onClick = fromImage) { Text(stringResource(R.string.scan_choose_screenshot)) } },
        ) {
            QrCamera(
                accept = accept,
                rejectMessage = rejectMessage,
                notice = notice,
                onNotice = { notice = it },
                onResult = onResult,
                onDismiss = onDismiss,
                onFromImage = fromImage,
                title = title,
                hint = hint,
            )
        }
    }
}

@Composable
private fun QrCamera(
    accept: (String) -> Boolean,
    rejectMessage: String,
    notice: String?,
    onNotice: (String?) -> Unit,
    onResult: (String) -> Unit,
    onDismiss: () -> Unit,
    onFromImage: () -> Unit,
    title: String?,
    hint: String?,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val executor = remember { Executors.newSingleThreadExecutor() }
    var torch by remember { mutableStateOf(false) }
    var done by remember { mutableStateOf(false) }
    val currentAccept by rememberUpdatedState(accept)
    val currentResult by rememberUpdatedState(onResult)
    val controller = remember {
        LifecycleCameraController(context).apply {
            setEnabledUseCases(CameraController.IMAGE_ANALYSIS)
            imageAnalysisBackpressureStrategy = ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST
        }
    }
    DisposableEffect(lifecycleOwner) {
        val disposed = AtomicBoolean(false)
        var lastRejected: String? = null
        controller.setImageAnalysisAnalyzer(executor) { proxy ->
            if (disposed.get() || done) {
                proxy.close()
                return@setImageAnalysisAnalyzer
            }
            val text = proxy.use { QrDecoder.decode(it) }
            if (text != null && !disposed.get() && !done) {
                android.os.Handler(android.os.Looper.getMainLooper()).post {
                    if (disposed.get() || done) return@post
                    if (currentAccept(text)) {
                        done = true
                        currentResult(text)
                    } else if (text != lastRejected) {
                        lastRejected = text
                        onNotice(rejectMessage)
                    }
                }
            }
        }
        controller.bindToLifecycle(lifecycleOwner)
        onDispose {
            disposed.set(true)
            controller.clearImageAnalysisAnalyzer()
            controller.unbind()
            executor.shutdown()
        }
    }
    LaunchedEffect(torch) { controller.enableTorch(torch) }

    Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onDismiss) { Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.action_close), tint = Color.White) }
            Text(title ?: stringResource(R.string.scan_qr_title), style = MaterialTheme.typography.titleMedium, color = Color.White, modifier = Modifier.weight(1f))
            IconButton(onClick = { torch = !torch }) {
                Icon(if (torch) Icons.Filled.FlashOn else Icons.Filled.FlashOff, contentDescription = if (torch) stringResource(R.string.scan_light_off) else stringResource(R.string.scan_light_on), tint = Color.White)
            }
        }
        Spacer(Modifier.weight(0.4f))
        Box(
            Modifier
                .padding(horizontal = 48.dp)
                .fillMaxWidth()
                .aspectRatio(1f)
                .clip(RoundedCornerShape(28.dp))
                .border(3.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(28.dp)),
        ) {
            AndroidView(
                factory = { ctx -> PreviewView(ctx).apply { scaleType = PreviewView.ScaleType.FILL_CENTER; this.controller = controller } },
                modifier = Modifier.fillMaxSize(),
            )
        }
        Spacer(Modifier.height(20.dp))
        Text(
            notice ?: hint ?: stringResource(R.string.scan_qr_hint),
            style = MaterialTheme.typography.bodyMedium,
            color = if (notice != null) Color(0xFFFFB4A9) else ScanTextMuted,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 32.dp),
        )
        Spacer(Modifier.weight(0.6f))
        Row(Modifier.fillMaxWidth().padding(bottom = 16.dp), horizontalArrangement = Arrangement.Center) {
            TextButton(onClick = { onNotice(null); onFromImage() }) {
                Icon(Icons.Filled.Image, contentDescription = null, tint = Color.White)
                Text("  " + stringResource(R.string.scan_choose_screenshot), color = Color.White)
            }
        }
    }
}
