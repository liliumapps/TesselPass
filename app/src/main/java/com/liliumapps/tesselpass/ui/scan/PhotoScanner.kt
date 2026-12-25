package com.liliumapps.tesselpass.ui.scan

import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.Rect
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.view.CameraController
import androidx.camera.view.LifecycleCameraController
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.material.icons.filled.AutoMode
import androidx.compose.runtime.rememberUpdatedState
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoMode
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.FlashOff
import androidx.compose.material.icons.filled.FlashOn
import androidx.compose.material.icons.filled.FlipToBack
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.SuggestionChipDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.annotation.StringRes
import com.liliumapps.tesselpass.R
import com.liliumapps.tesselpass.ui.fieldLabelRes
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import com.liliumapps.tesselpass.domain.ItemType
import com.liliumapps.tesselpass.domain.scan.ScanParser
import com.liliumapps.tesselpass.ui.design.QpTextField
import com.liliumapps.tesselpass.ui.design.sensitiveData
import com.liliumapps.tesselpass.ui.theme.MonoFamily
import com.liliumapps.tesselpass.ui.theme.ext
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.max
import kotlin.math.min

/** A line of text the recogniser found, with where it sits in the photo (in pixels). */
data class OcrLine(val text: String, val box: Rect)

/** Longest side a photo is kept at; plenty for recognition, and it bounds memory. */
private const val MAX_PHOTO_SIDE = 2000

/**
 * Photograph a card or document, see every piece of text found on it, and choose what goes into
 * which field. Likely values (a card number that passes its check digit, an expiry near "valid
 * thru") are labelled and filled in ahead, to confirm or change. The photo lives only in memory
 * and is dropped when this closes.
 */
@Composable
fun PhotoScanDialog(
    type: ItemType,
    onFill: (List<ScanParser.Suggestion>) -> Unit,
    onCopy: (String) -> Unit,
    onDismiss: () -> Unit,
    /** Keys that already hold a value: found values for them wait to be confirmed, never fill unasked. */
    filled: Set<String> = emptySet(),
    /** The item's custom (and template) fields, which can be filled too. */
    customLabels: List<String> = emptyList(),
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var photo by remember { mutableStateOf<Bitmap?>(null) }
    var lines by remember { mutableStateOf<List<OcrLine>>(emptyList()) }
    var reading by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf<String?>(null) }
    val noText = stringResource(R.string.scan_photo_no_text)
    val cantOpen = stringResource(R.string.scan_photo_cant_open)
    // Field key -> what will be filled, kept across retakes and the other side of a card.
    val chosen = remember { mutableStateMapOf<String, ScanParser.Suggestion>() }
    // Values found for fields that already hold something: offered, but only filled when confirmed.
    val alsoFound = remember { mutableStateMapOf<String, ScanParser.Suggestion>() }
    // Take the photo by itself once a card number or passport MRZ reads cleanly. A retake is
    // manual (the same card would only be snapped again), with the switch to turn it back on.
    var autoCapture by remember { mutableStateOf(supportsAutoCapture(type)) }
    var tookAutomatically by remember { mutableStateOf(false) }
    var readingRegion by remember { mutableStateOf(false) }
    val captureGen = remember { AtomicInteger(0) }
    var ocrJob by remember { mutableStateOf<Job?>(null) }
    var regionJob by remember { mutableStateOf<Job?>(null) }
    val birthKey = ScanParser.customKey(stringResource(R.string.scan_label_birth_date))

    fun use(bitmap: Bitmap, automatic: Boolean = false) {
        ocrJob?.cancel()
        regionJob?.cancel()
        val gen = captureGen.incrementAndGet()
        photo = bitmap
        lines = emptyList()
        reading = true
        readingRegion = false
        failed = null
        tookAutomatically = automatic
        ocrJob = scope.launch {
            val found = runCatching { recognize(bitmap) }.getOrElse { emptyList() }
            if (captureGen.get() != gen || photo !== bitmap) return@launch
            lines = found
            reading = false
            if (found.isEmpty()) failed = noText
            ScanParser.suggest(type, found.joinToString("\n") { it.text })
                .filter { it.key != ScanParser.NOTES }
                .map { if (it.key == ScanParser.BIRTH_DATE) it.copy(key = birthKey) else it }
                .forEach { sg ->
                    when {
                        sg.key in chosen -> Unit
                        sg.key in filled -> alsoFound.putIfAbsent(sg.key, sg)
                        else -> chosen[sg.key] = sg
                    }
                }
        }
    }

    /**
     * Read the text in [region] of the photo (held and dragged over), for text the first pass
     * missed or only part of a line. The crop is enlarged first, which helps small print. Calls
     * [onFound] with the lines it covers, empty when nothing could be read there.
     */
    fun readRegion(region: Rect, onFound: (List<Int>) -> Unit) {
        val current = photo ?: return
        val gen = captureGen.get()
        regionJob?.cancel()
        readingRegion = true
        regionJob = scope.launch {
            val found = runCatching { recognizeRegion(current, region) }.getOrElse { emptyList() }
            if (captureGen.get() != gen || photo !== current) return@launch
            readingRegion = false
            val merged = lines.toMutableList()
            val indices = found.map { line ->
                merged.indexOfFirst { it.text == line.text && Rect.intersects(it.box, line.box) }
                    .takeIf { it >= 0 } ?: merged.size.also { merged += line }
            }
            lines = merged
            onFound(indices.distinct())
        }
    }
    val pickPhoto = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            withContext(Dispatchers.IO) { runCatching { loadPickedBitmap(context, uri, MAX_PHOTO_SIDE) }.getOrNull() }
                ?.let(::use) ?: run { failed = cantOpen }
        }
    }
    val choosePhoto = { pickPhoto.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
    DisposableEffect(Unit) {
        onDispose {
            ocrJob?.cancel()
            regionJob?.cancel()
            captureGen.incrementAndGet()
            photo = null
        }
    }

    ScanWindow(onDismiss) {
        val current = photo
        if (current == null) {
            CameraGate(
                why = stringResource(R.string.scan_photo_camera_why),
                onDismiss = onDismiss,
                fallback = { TextButton(onClick = choosePhoto) { Text(stringResource(R.string.scan_choose_photo)) } },
            ) {
                CaptureCamera(
                    type = type,
                    onCaptured = { bitmap, automatic -> use(bitmap, automatic) },
                    onChoosePhoto = choosePhoto,
                    onDismiss = onDismiss,
                    error = failed,
                    autoCapture = autoCapture,
                    onAutoCapture = { autoCapture = it },
                )
            }
        } else {
            Review(
                type = type,
                photo = current,
                lines = lines,
                reading = reading,
                failed = failed,
                chosen = chosen,
                alsoFound = alsoFound,
                filled = filled,
                targets = scanTargets(type, customLabels, birthKey),
                tookAutomatically = tookAutomatically,
                readingRegion = readingRegion,
                onReadRegion = ::readRegion,
                onRetake = {
                    ocrJob?.cancel()
                    regionJob?.cancel()
                    captureGen.incrementAndGet()
                    photo = null
                    lines = emptyList()
                    reading = false
                    readingRegion = false
                    failed = null
                    autoCapture = false
                },
                onCopy = onCopy,
                onFill = { onFill(chosen.values.toList()) },
                onDismiss = onDismiss,
            )
        }
    }
}

// ---- Capture ------------------------------------------------------------------------

@androidx.annotation.OptIn(ExperimentalGetImage::class)
@Composable
private fun CaptureCamera(
    type: ItemType,
    onCaptured: (Bitmap, automatic: Boolean) -> Unit,
    onChoosePhoto: () -> Unit,
    onDismiss: () -> Unit,
    error: String?,
    autoCapture: Boolean,
    onAutoCapture: (Boolean) -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var torch by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var captureError by remember { mutableStateOf<String?>(null) }
    val captureFailed = stringResource(R.string.scan_photo_capture_failed)
    val canAuto = supportsAutoCapture(type)
    val controller = remember {
        LifecycleCameraController(context).apply {
            setEnabledUseCases(if (canAuto) CameraController.IMAGE_CAPTURE or CameraController.IMAGE_ANALYSIS else CameraController.IMAGE_CAPTURE)
            imageCaptureMode = ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY
        }
    }
    val active = remember { AtomicBoolean(true) }
    DisposableEffect(lifecycleOwner) {
        controller.bindToLifecycle(lifecycleOwner)
        onDispose {
            active.set(false)
            controller.unbind()
        }
    }
    LaunchedEffect(torch) { controller.enableTorch(torch) }

    fun capture(automatic: Boolean = false) {
        if (busy || !active.get()) return
        busy = true
        captureError = null
        controller.takePicture(
            ContextCompat.getMainExecutor(context),
            object : ImageCapture.OnImageCapturedCallback() {
                override fun onCaptureSuccess(image: ImageProxy) {
                    if (!active.get()) {
                        image.close()
                        return
                    }
                    val bitmap = runCatching { image.use { it.toUprightBitmap() } }.getOrNull()
                    busy = false
                    if (!active.get()) return
                    if (bitmap != null) onCaptured(bitmap, automatic) else captureError = captureFailed
                }

                override fun onError(exception: ImageCaptureException) {
                    if (!active.get()) return
                    busy = false
                    captureError = captureFailed
                }
            },
        )
    }

    // Live check of the preview: two frames in a row that read cleanly take the photo.
    val autoOn = canAuto && autoCapture
    val currentCapture by rememberUpdatedState { capture(automatic = true) }
    DisposableEffect(autoOn) {
        if (!autoOn) return@DisposableEffect onDispose { }
        val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        val hits = AtomicInteger(0)
        val done = AtomicBoolean(false)
        val main = ContextCompat.getMainExecutor(context)
        val frames = Executors.newSingleThreadExecutor()
        controller.setImageAnalysisAnalyzer(frames) { proxy ->
            val media = proxy.image
            if (done.get() || media == null) {
                proxy.close()
                return@setImageAnalysisAnalyzer
            }
            try {
                recognizer.process(InputImage.fromMediaImage(media, proxy.imageInfo.rotationDegrees))
                    .addOnSuccessListener(main) { text ->
                        if (!done.get() && readsCleanly(type, text.text.lines())) {
                            if (hits.incrementAndGet() >= 2 && done.compareAndSet(false, true)) currentCapture()
                        } else {
                            hits.set(0)
                        }
                    }
                    // Closing the frame lets the next one in; until then the camera drops frames.
                    .addOnCompleteListener(main) { proxy.close() }
            } catch (_: Throwable) {
                proxy.close()
            }
        }
        onDispose {
            done.set(true)
            controller.clearImageAnalysisAnalyzer()
            // Close recognizer on the same single-thread executor so it never races recognizer.process().
            frames.execute { runCatching { recognizer.close() } }
            frames.shutdown()
        }
    }

    Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onDismiss) { Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.action_close), tint = Color.White) }
            Text(stringResource(scanTitle(type)), style = MaterialTheme.typography.titleMedium, color = Color.White, modifier = Modifier.weight(1f))
            if (canAuto) {
                IconButton(onClick = { onAutoCapture(!autoCapture) }) {
                    Icon(
                        if (autoCapture) Icons.Filled.AutoMode else Icons.Outlined.AutoMode,
                        contentDescription = stringResource(if (autoCapture) R.string.scan_auto_off else R.string.scan_auto_on),
                        tint = if (autoCapture) MaterialTheme.colorScheme.inversePrimary else Color.White,
                    )
                }
            }
            IconButton(onClick = { torch = !torch }) {
                Icon(if (torch) Icons.Filled.FlashOn else Icons.Filled.FlashOff, contentDescription = if (torch) stringResource(R.string.scan_light_off) else stringResource(R.string.scan_light_on), tint = Color.White)
            }
        }
        Spacer(Modifier.weight(0.3f))
        // The preview is the frame: what's inside it is exactly what's photographed.
        Box(
            Modifier
                .padding(horizontal = 16.dp)
                .fillMaxWidth()
                .aspectRatio(frameRatio(type))
                .clip(RoundedCornerShape(20.dp))
                .border(2.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(20.dp)),
        ) {
            AndroidView(
                factory = { ctx -> PreviewView(ctx).apply { scaleType = PreviewView.ScaleType.FILL_CENTER; this.controller = controller } },
                modifier = Modifier.fillMaxSize(),
            )
        }
        Spacer(Modifier.height(14.dp))
        Text(
            captureError ?: error ?: if (autoOn) stringResource(R.string.scan_auto_hint) else stringResource(captureHint(type)),
            style = MaterialTheme.typography.bodyMedium,
            color = if (captureError != null || error != null) Color(0xFFFFB4A9) else ScanTextMuted,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp),
        )
        Spacer(Modifier.weight(0.7f))
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 20.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.weight(1f)) {
                IconButton(onClick = onChoosePhoto) { Icon(Icons.Filled.Image, contentDescription = stringResource(R.string.scan_choose_photo), tint = Color.White) }
            }
            // Shutter
            Box(
                Modifier
                    .size(76.dp)
                    .border(4.dp, Color.White, CircleShape)
                    .padding(8.dp)
                    .clip(CircleShape)
                    .background(if (busy) ScanTextMuted else Color.White)
                    .clickable(enabled = !busy, onClickLabel = stringResource(R.string.scan_take_photo)) { capture() },
                contentAlignment = Alignment.Center,
            ) {
                if (busy) CircularProgressIndicator(Modifier.size(28.dp), color = ScanBackground, strokeWidth = 3.dp)
            }
            Spacer(Modifier.weight(1f))
        }
    }
}

/** The frame, cropped to what the preview showed, turned upright and scaled down. */
private fun ImageProxy.toUprightBitmap(): Bitmap {
    val full = toBitmap()
    val crop = cropRect.takeIf { !it.isEmpty && it.width() <= full.width && it.height() <= full.height }
        ?: Rect(0, 0, full.width, full.height)
    val longest = max(crop.width(), crop.height())
    val scale = if (longest > MAX_PHOTO_SIDE) MAX_PHOTO_SIDE.toFloat() / longest else 1f
    val matrix = Matrix().apply {
        postScale(scale, scale)
        postRotate(imageInfo.rotationDegrees.toFloat())
    }
    val upright = Bitmap.createBitmap(full, crop.left, crop.top, crop.width(), crop.height(), matrix, true)
    if (upright !== full) full.recycle()
    return upright
}

/** Cards and passports have something to wait for: a number that passes its check digits. */
private fun supportsAutoCapture(type: ItemType) = type == ItemType.CARD || type == ItemType.IDENTITY

/** Whether a preview frame's text has what [type]'s photo is for, so it can be taken. */
private fun readsCleanly(type: ItemType, lines: List<String>): Boolean {
    val cleaned = lines.map { it.trim() }.filter { it.isNotEmpty() }
    return when (type) {
        ItemType.CARD -> ScanParser.cardNumber(cleaned) != null
        ItemType.IDENTITY -> ScanParser.passportMrz(cleaned) != null
        else -> false
    }
}

private fun frameRatio(type: ItemType): Float = when (type) {
    ItemType.CARD -> 1.586f // ID-1 card
    ItemType.IDENTITY -> 1.42f // passport data page
    else -> 0.8f
}

@StringRes
private fun captureHint(type: ItemType): Int = when (type) {
    ItemType.CARD -> R.string.scan_hint_card
    ItemType.IDENTITY -> R.string.scan_hint_identity
    ItemType.BANK -> R.string.scan_hint_bank
    ItemType.WIFI -> R.string.scan_hint_wifi
    else -> R.string.scan_hint_other
}

/** The camera's title, "Scan payment card", one per type so each language can phrase it. */
@StringRes
private fun scanTitle(type: ItemType): Int = when (type) {
    ItemType.LOGIN -> R.string.scan_title_login
    ItemType.NOTE -> R.string.scan_title_note
    ItemType.CARD -> R.string.scan_title_card
    ItemType.IDENTITY -> R.string.scan_title_identity
    ItemType.WIFI -> R.string.scan_title_wifi
    ItemType.CRYPTO -> R.string.scan_title_crypto
    ItemType.SERVER -> R.string.scan_title_server
    ItemType.DATABASE -> R.string.scan_title_database
    ItemType.API_KEY -> R.string.scan_title_api_key
    ItemType.BANK -> R.string.scan_title_bank
}

// ---- Recognition --------------------------------------------------------------------

/** Lines found in [bitmap], in reading order: top to bottom, then left to right. */
suspend fun recognize(bitmap: Bitmap): List<OcrLine> {
    val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    try {
        val text = suspendCancellableCoroutine { cont ->
            recognizer.process(InputImage.fromBitmap(bitmap, 0))
                .addOnSuccessListener { cont.resume(it) }
                .addOnFailureListener { cont.resumeWithException(it) }
        }
        val lines = text.textBlocks.flatMap { it.lines }.mapNotNull { line ->
            val box = line.boundingBox ?: return@mapNotNull null
            line.text.trim().takeIf { it.isNotEmpty() }?.let { OcrLine(it, box) }
        }
        val rowHeight = lines.map { it.box.height() }.sorted().getOrNull(lines.size / 2)?.coerceAtLeast(1) ?: 1
        return lines.sortedWith(compareBy<OcrLine> { it.box.centerY() / rowHeight }.thenBy { it.box.left })
    } finally {
        recognizer.close()
    }
}

/**
 * Lines found in [region] of [photo], in the photo's coordinates. The crop is padded a little
 * and enlarged, since text the whole-photo pass missed is often small.
 */
suspend fun recognizeRegion(photo: Bitmap, region: Rect): List<OcrLine> {
    val pad = max(8, min(region.width(), region.height()) / 6)
    val crop = Rect(region.left - pad, region.top - pad, region.right + pad, region.bottom + pad)
    if (!crop.intersect(0, 0, photo.width, photo.height) || crop.width() < 8 || crop.height() < 8) return emptyList()
    val scale = (REGION_TEXT_HEIGHT / crop.height()).coerceIn(1f, 4f)
    val piece = withContext(Dispatchers.Default) {
        Bitmap.createBitmap(photo, crop.left, crop.top, crop.width(), crop.height(), Matrix().apply { postScale(scale, scale) }, true)
    }
    // Do not recycle `piece` in finally: cancelling `regionJob` unwinds before ML Kit's worker
    // thread finishes reading the bitmap pixels. GC reclaims the small 240px crop safely.
    return recognize(piece).map { line ->
        val b = line.box
        OcrLine(
            line.text,
            Rect(
                crop.left + (b.left / scale).toInt(),
                crop.top + (b.top / scale).toInt(),
                crop.left + (b.right / scale).toInt(),
                crop.top + (b.bottom / scale).toInt(),
            ),
        )
    }
}

/** How tall a dragged-over region is scaled to before reading it, in pixels. */
private const val REGION_TEXT_HEIGHT = 240f

// ---- Review -------------------------------------------------------------------------

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Review(
    type: ItemType,
    photo: Bitmap,
    lines: List<OcrLine>,
    reading: Boolean,
    failed: String?,
    chosen: MutableMap<String, ScanParser.Suggestion>,
    alsoFound: MutableMap<String, ScanParser.Suggestion>,
    filled: Set<String>,
    targets: List<ScanTarget>,
    tookAutomatically: Boolean,
    readingRegion: Boolean,
    onReadRegion: (Rect, (List<Int>) -> Unit) -> Unit,
    onRetake: () -> Unit,
    onCopy: (String) -> Unit,
    onFill: () -> Unit,
    onDismiss: () -> Unit,
) {
    var regionEmpty by remember(photo) { mutableStateOf(false) }
    // Lines tapped, in the order tapped; their text joined is what gets used.
    val selected = remember(photo) { mutableStateListOf<Int>() }
    var draft by remember(photo) { mutableStateOf("") }
    LaunchedEffect(selected.toList(), lines) {
        draft = selected.mapNotNull { lines.getOrNull(it)?.text }.joinToString(" ")
    }

    val texts = lines.map { it.text }
    fun labelOf(sg: ScanParser.Suggestion): String = targets.firstOrNull { it.key == sg.key }?.label ?: sg.key
    // Line -> the field it fills, for labels on the photo.
    val labelled = buildMap {
        chosen.values.forEach { sg -> ScanParser.sourceLines(sg.value, texts).forEach { putIfAbsent(it, shortLabel(labelOf(sg))) } }
    }

    Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onDismiss) { Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.action_close), tint = Color.White) }
            Text(stringResource(R.string.scan_choose_what_to_fill), style = MaterialTheme.typography.titleMedium, color = Color.White, modifier = Modifier.weight(1f))
            TextButton(onClick = onFill, enabled = chosen.isNotEmpty()) {
                Text(if (chosen.isEmpty()) stringResource(R.string.scan_fill) else pluralStringResource(R.plurals.scan_fill_count, chosen.size, chosen.size), color = if (chosen.isEmpty()) ScanTextMuted else MaterialTheme.colorScheme.inversePrimary)
            }
        }
        Box(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 12.dp)) {
            PhotoWithText(
                photo = photo,
                lines = lines,
                selected = selected,
                labelled = labelled,
                onTap = { i -> regionEmpty = false; if (i in selected) selected.remove(i) else selected.add(i) },
                onRegion = { region ->
                    // A hold also lands as a tap on the line under it; what the region reads replaces that.
                    regionEmpty = false
                    selected.clear()
                    onReadRegion(region) { found ->
                        if (found.isEmpty()) regionEmpty = true else selected.addAll(found)
                    }
                },
            )
            if (reading || readingRegion) {
                Row(
                    Modifier.align(Alignment.Center).clip(RoundedCornerShape(50)).background(Color(0xCC000000)).padding(horizontal = 18.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CircularProgressIndicator(Modifier.size(18.dp), color = Color.White, strokeWidth = 2.dp)
                    Spacer(Modifier.width(10.dp))
                    Text(stringResource(R.string.scan_reading_text), color = Color.White, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            TextButton(onClick = onRetake) {
                Icon(Icons.Filled.Refresh, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                Text("  " + stringResource(R.string.scan_retake), color = Color.White)
            }
            if (type == ItemType.CARD || type == ItemType.IDENTITY) {
                TextButton(onClick = onRetake) {
                    Icon(Icons.Filled.FlipToBack, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                    Text("  " + stringResource(R.string.scan_other_side), color = Color.White)
                }
            }
            if (tookAutomatically) {
                Spacer(Modifier.weight(1f))
                Text(
                    stringResource(R.string.scan_taken_automatically),
                    style = MaterialTheme.typography.labelMedium,
                    color = ScanTextMuted,
                    modifier = Modifier.align(Alignment.CenterVertically).padding(end = 8.dp),
                )
            }
        }

        // The panel: what's selected, where it can go, and what will be filled.
        Column(
            Modifier
                .fillMaxWidth()
                .heightIn(max = 360.dp)
                .clip(RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp))
                .background(MaterialTheme.ext.appBackground)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
        ) {
            if (selected.isNotEmpty()) {
                QpTextField(value = draft, onValueChange = { draft = it }, label = stringResource(R.string.scan_selected_text), secret = true, masked = false, mono = true)
                Spacer(Modifier.height(10.dp))
                Text(stringResource(R.string.scan_put_it_in), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.ext.textMed)
                Spacer(Modifier.height(4.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    targets.forEach { (key, label) ->
                        SuggestionChip(
                            onClick = {
                                val value = draft.trim()
                                if (value.isNotEmpty()) {
                                    chosen[key] = if (key == ScanParser.NOTES) {
                                        ScanParser.Suggestion(key, R.string.scan_target_notes, listOfNotNull(chosen[key]?.value, value).joinToString("\n"))
                                    } else {
                                        ScanParser.Suggestion(key, R.string.scan_target_field, value)
                                    }
                                    alsoFound.remove(key)
                                }
                                selected.clear()
                            },
                            label = { Text(label) },
                            shape = CircleShape,
                        )
                    }
                    SuggestionChip(
                        onClick = { onCopy(draft.trim()); selected.clear() },
                        label = { Text(stringResource(R.string.action_copy)) },
                        icon = { Icon(Icons.Filled.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp)) },
                        shape = CircleShape,
                        colors = SuggestionChipDefaults.suggestionChipColors(iconContentColor = MaterialTheme.colorScheme.primary),
                    )
                }
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.TouchApp, contentDescription = null, tint = MaterialTheme.ext.textMed, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(10.dp))
                    Column {
                        Text(
                            failed ?: if (reading) stringResource(R.string.scan_reading_photo) else stringResource(R.string.scan_tap_hint),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.ext.textMed,
                        )
                        if (!reading) {
                            Text(
                                stringResource(if (regionEmpty) R.string.scan_region_none else R.string.scan_region_hint),
                                style = MaterialTheme.typography.bodySmall,
                                color = if (regionEmpty) MaterialTheme.ext.warn else MaterialTheme.ext.textLow,
                            )
                        }
                    }
                }
            }

            if (chosen.isNotEmpty()) {
                Spacer(Modifier.height(16.dp))
                Text(stringResource(R.string.scan_will_fill), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.ext.textMed)
                Spacer(Modifier.height(6.dp))
                Column(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.large).background(MaterialTheme.ext.card)) {
                    targets.mapNotNull { (key, _) -> chosen[key] }.forEach { sg ->
                        Row(Modifier.fillMaxWidth().padding(start = 16.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(labelOf(sg), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.ext.textMed)
                                Text(
                                    sg.value,
                                    style = MaterialTheme.typography.bodyLarge.copy(fontFamily = MonoFamily),
                                    color = MaterialTheme.ext.textHigh,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.sensitiveData(),
                                )
                                // Never silently: say when this overwrites what the field holds now.
                                if (sg.key in filled && sg.key != ScanParser.NOTES) {
                                    Text(stringResource(R.string.scan_replaces), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.ext.warn)
                                }
                            }
                            IconButton(onClick = { chosen.remove(sg.key) }) {
                                Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.scan_dont_fill, labelOf(sg)), tint = MaterialTheme.ext.textMed)
                            }
                        }
                    }
                }
            }

            // Found, but the field already holds something: replace only when asked.
            val waiting = targets.mapNotNull { (key, _) -> alsoFound[key]?.takeIf { key !in chosen } }
            if (waiting.isNotEmpty()) {
                Spacer(Modifier.height(16.dp))
                Text(stringResource(R.string.scan_already_filled), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.ext.textMed)
                Spacer(Modifier.height(6.dp))
                Column(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.large).background(MaterialTheme.ext.card)) {
                    waiting.forEach { sg ->
                        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(labelOf(sg), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.ext.textMed)
                                Text(
                                    sg.value,
                                    style = MaterialTheme.typography.bodyLarge.copy(fontFamily = MonoFamily),
                                    color = MaterialTheme.ext.textMed,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.sensitiveData(),
                                )
                            }
                            TextButton(onClick = { chosen[sg.key] = sg; alsoFound.remove(sg.key) }) {
                                Text(stringResource(R.string.scan_replace))
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Lock, contentDescription = null, tint = MaterialTheme.ext.textLow, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.scan_private_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.ext.textLow)
            }
        }
    }
}

/** The photo with a box over every line of text; tap a box to select it. Pinch to zoom. */
@Composable
private fun PhotoWithText(
    photo: Bitmap,
    lines: List<OcrLine>,
    selected: List<Int>,
    labelled: Map<Int, String>,
    onTap: (Int) -> Unit,
    /** A region held and dragged over, in the photo's pixels, to read again. */
    onRegion: (Rect) -> Unit,
) {
    val accent = MaterialTheme.colorScheme.primary
    // The region being dragged out, in the photo's on-screen (unzoomed) coordinates.
    var dragFrom by remember(photo) { mutableStateOf<Offset?>(null) }
    var dragTo by remember(photo) { mutableStateOf<Offset?>(null) }
    val measurer = rememberTextMeasurer()
    val labelStyle = TextStyle(color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
    var zoom by remember(photo) { mutableFloatStateOf(1f) }
    var pan by remember(photo) { mutableStateOf(Offset.Zero) }
    val image = remember(photo) { photo.asImageBitmap() }
    val touchSlop = with(LocalDensity.current) { 8.dp.toPx() }

    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .pointerInput(photo) {
                detectTransformGestures { _, p, z, _ ->
                    zoom = (zoom * z).coerceIn(1f, 5f)
                    pan = if (zoom == 1f) Offset.Zero else pan + p
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        val density = LocalDensity.current
        val boxW = with(density) { maxWidth.toPx() }
        val boxH = with(density) { maxHeight.toPx() }
        val fit = min(boxW / photo.width, boxH / photo.height)
        val w = with(density) { (photo.width * fit).toDp() }
        val h = with(density) { (photo.height * fit).toDp() }
        Box(
            Modifier
                .size(w, h)
                .graphicsLayer {
                    scaleX = zoom
                    scaleY = zoom
                    translationX = pan.x
                    translationY = pan.y
                }
                .clip(RoundedCornerShape(12.dp))
                // Taps arrive in the photo's own (untransformed) coordinates.
                .pointerInput(lines) {
                    detectTapGestures { at ->
                        val x = at.x / fit
                        val y = at.y / fit
                        val slop = touchSlop / fit / zoom
                        lines.indices
                            .filter { i -> lines[i].box.let { x >= it.left - slop && x <= it.right + slop && y >= it.top - slop && y <= it.bottom + slop } }
                            .minByOrNull { lines[it].box.width() * lines[it].box.height() }
                            ?.let(onTap)
                    }
                }
                // Hold, then drag over text without a box (or part of a line) to read just that.
                .pointerInput(photo, fit) {
                    detectDragGesturesAfterLongPress(
                        onDragStart = { at -> dragFrom = at; dragTo = at },
                        onDrag = { change, amount -> change.consume(); dragTo = (dragTo ?: change.position) + amount },
                        onDragEnd = {
                            val a = dragFrom
                            val b = dragTo
                            dragFrom = null
                            dragTo = null
                            if (a != null && b != null) {
                                val left = (min(a.x, b.x) / fit).toInt()
                                val top = (min(a.y, b.y) / fit).toInt()
                                val right = (max(a.x, b.x) / fit).toInt()
                                val bottom = (max(a.y, b.y) / fit).toInt()
                                // A hold without much of a drag reads a strip around the finger.
                                val region = if (right - left < MIN_REGION || bottom - top < MIN_REGION / 2) {
                                    val cx = (left + right) / 2
                                    val cy = (top + bottom) / 2
                                    Rect(cx - photo.width / 6, cy - photo.height / 30 - MIN_REGION / 2, cx + photo.width / 6, cy + photo.height / 30 + MIN_REGION / 2)
                                } else {
                                    Rect(left, top, right, bottom)
                                }
                                onRegion(region)
                            }
                        },
                        onDragCancel = { dragFrom = null; dragTo = null },
                    )
                },
        ) {
            Image(image, contentDescription = stringResource(R.string.scan_photo_description), contentScale = ContentScale.FillBounds, modifier = Modifier.fillMaxSize())
            androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
                // Dim the photo a little so the boxes stand out.
                drawRect(Color.Black.copy(alpha = 0.25f))
                val pad = 3.dp.toPx() / zoom
                val corner = CornerRadius(4.dp.toPx() / zoom)
                val stroke = 1.5.dp.toPx() / zoom
                lines.forEachIndexed { i, line ->
                    val topLeft = Offset(line.box.left * fit - pad, line.box.top * fit - pad)
                    val size = Size(line.box.width() * fit + 2 * pad, line.box.height() * fit + 2 * pad)
                    val isSelected = i in selected
                    val label = labelled[i]
                    val fill = when {
                        isSelected -> accent.copy(alpha = 0.55f)
                        label != null -> accent.copy(alpha = 0.22f)
                        else -> Color.White.copy(alpha = 0.16f)
                    }
                    drawRoundRect(fill, topLeft, size, corner)
                    drawRoundRect(
                        if (isSelected || label != null) accent else Color.White.copy(alpha = 0.85f),
                        topLeft, size, corner,
                        style = Stroke(width = if (isSelected) stroke * 1.6f else stroke),
                    )
                    if (label != null && !isSelected) {
                        val measured = measurer.measure(label, labelStyle.copy(fontSize = (11 / zoom).sp))
                        val tagPad = 4.dp.toPx() / zoom
                        val tagTop = (topLeft.y - measured.size.height - tagPad * 1.5f).coerceAtLeast(0f)
                        drawRoundRect(
                            accent,
                            Offset(topLeft.x, tagTop),
                            Size(measured.size.width + 2 * tagPad, measured.size.height + tagPad),
                            CornerRadius(tagPad),
                        )
                        drawText(measured, topLeft = Offset(topLeft.x + tagPad, tagTop + tagPad / 2))
                    }
                    if (isSelected && selected.size > 1) {
                        val order = (selected.indexOf(i) + 1).toString()
                        val measured = measurer.measure(order, labelStyle.copy(fontSize = (11 / zoom).sp))
                        val r = max(measured.size.width, measured.size.height) / 2f + 3.dp.toPx() / zoom
                        val center = Offset(topLeft.x + size.width, topLeft.y)
                        drawCircle(Color.White, r, center)
                        drawText(measured, color = accent, topLeft = center - Offset(measured.size.width / 2f, measured.size.height / 2f))
                    }
                }
                val from = dragFrom
                val to = dragTo
                if (from != null && to != null) {
                    val topLeft = Offset(min(from.x, to.x), min(from.y, to.y))
                    val size = Size(kotlin.math.abs(to.x - from.x), kotlin.math.abs(to.y - from.y))
                    drawRoundRect(accent.copy(alpha = 0.25f), topLeft, size, corner)
                    drawRoundRect(accent, topLeft, size, corner, style = Stroke(width = stroke * 1.6f))
                }
            }
        }
    }
}

/** A place scanned text can go: a field [key] (see [ScanParser.Suggestion.key]) and its shown name. */
data class ScanTarget(val key: String, val label: String)

/**
 * Where scanned text can go for [type]: its fields, the item's custom fields, then (for
 * documents and cards) the date of birth and the item's expiry, then title and notes.
 */
@Composable
private fun scanTargets(type: ItemType, customLabels: List<String>, birthKey: String): List<ScanTarget> {
    val schema = type.schema.map { ScanTarget(it.key, stringResource(type.fieldLabelRes(it))) }
    val custom = customLabels.map { ScanTarget(ScanParser.customKey(it), it) }
    val extra = buildList {
        if (type == ItemType.IDENTITY && custom.none { it.key == birthKey }) {
            add(ScanTarget(birthKey, stringResource(R.string.scan_label_birth_date)))
        }
        if (type == ItemType.IDENTITY || type == ItemType.CARD) {
            add(ScanTarget(ScanParser.EXPIRES, stringResource(R.string.scan_label_item_expires)))
        }
    }
    return schema + custom + extra + listOf(
        ScanTarget(ScanParser.TITLE, stringResource(R.string.scan_target_title)),
        ScanTarget(ScanParser.NOTES, stringResource(R.string.scan_target_notes)),
    )
}

/** Shorter than this (in photo pixels), a drag is taken as a hold on one spot. */
private const val MIN_REGION = 40

/** A field name without its hint, "Expiry (MM/YY)" -> "Expiry", for the tags on the photo. */
private fun shortLabel(label: String): String = label.substringBefore(" (").substringBefore(" /")
