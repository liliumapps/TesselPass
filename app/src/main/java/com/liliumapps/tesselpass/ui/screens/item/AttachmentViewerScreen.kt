package com.liliumapps.tesselpass.ui.screens.item

import androidx.compose.ui.res.stringResource
import com.liliumapps.tesselpass.R
import com.liliumapps.tesselpass.ui.asString
import com.liliumapps.tesselpass.ui.rememberUiToast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.automirrored.filled.WrapText
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.liliumapps.tesselpass.ui.design.EmptyState
import com.liliumapps.tesselpass.ui.design.InfoNote
import com.liliumapps.tesselpass.ui.design.PrimaryButton
import com.liliumapps.tesselpass.ui.design.QpTopBar
import com.liliumapps.tesselpass.ui.design.SecondaryButton
import com.liliumapps.tesselpass.ui.design.formatSize
import com.liliumapps.tesselpass.ui.design.sensitiveData
import com.liliumapps.tesselpass.ui.theme.SecretStyle
import com.liliumapps.tesselpass.ui.theme.ext

/** An attachment opened inside Tessel Pass, with explicit save and share. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AttachmentViewerScreen(
    itemId: String,
    name: String,
    onBack: () -> Unit,
    viewModel: AttachmentViewerViewModel = hiltViewModel(),
) {
    LaunchedEffect(itemId, name) { viewModel.load(itemId, name) }
    val content by viewModel.content.collectAsStateWithLifecycle()
    val message by viewModel.message.collectAsStateWithLifecycle()
    val toast = rememberUiToast()
    val context = LocalContext.current
    var menu by remember { mutableStateOf(false) }
    var handOff by remember { mutableStateOf<Boolean?>(null) } // true = share, false = open with
    var wrap by remember { mutableStateOf(true) }
    LaunchedEffect(message) { message?.let { toast(it); viewModel.clearMessage() } }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("*/*")) { uri ->
        if (uri != null) viewModel.save(uri)
    }
    val dark = content is AttachmentViewerViewModel.Content.Image || content is AttachmentViewerViewModel.Content.Pdf

    val background = if (dark) Color(0xFF0B0C0D) else MaterialTheme.ext.appBackground
    val foreground = if (dark) Color.White else MaterialTheme.ext.textHigh
    Scaffold(
        containerColor = background,
        contentColor = foreground,
        topBar = {
            QpTopBar(title = name, onBack = onBack, containerColor = background, contentColor = foreground) {
                (content as? AttachmentViewerViewModel.Content.Text)?.let { text ->
                    IconButton(onClick = { wrap = !wrap }) { Icon(Icons.AutoMirrored.Filled.WrapText, contentDescription = stringResource(if (wrap) R.string.attachment_no_wrap else R.string.attachment_wrap)) }
                    IconButton(onClick = { viewModel.copyText(text.text) }) { Icon(Icons.Filled.ContentCopy, contentDescription = stringResource(R.string.attachment_copy_all)) }
                }
                Box {
                    IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, contentDescription = stringResource(R.string.action_more)) }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        DropdownMenuItem(text = { Text(stringResource(R.string.item_detail_save_to_device)) }, leadingIcon = { Icon(Icons.Filled.Download, null) }, onClick = { menu = false; save.launch(name) })
                        DropdownMenuItem(text = { Text(stringResource(R.string.attachment_share_menu)) }, leadingIcon = { Icon(Icons.Filled.Share, null) }, onClick = { menu = false; handOff = true })
                        DropdownMenuItem(text = { Text(stringResource(R.string.attachment_open_with)) }, leadingIcon = { Icon(Icons.AutoMirrored.Filled.OpenInNew, null) }, onClick = { menu = false; handOff = false })
                    }
                }
            }
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            when (val c = content) {
                AttachmentViewerViewModel.Content.Loading -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                is AttachmentViewerViewModel.Content.Image -> ZoomableImage(c)
                is AttachmentViewerViewModel.Content.Text -> TextContent(c, wrap)
                is AttachmentViewerViewModel.Content.Pdf -> PdfContent(c.pageCount, viewModel)
                is AttachmentViewerViewModel.Content.Other -> OtherContent(
                    name = name,
                    size = c.size,
                    onSave = { save.launch(name) },
                    onOpenWith = { handOff = false },
                )
                is AttachmentViewerViewModel.Content.Failed -> EmptyState(Icons.Filled.AttachFile, stringResource(R.string.attachment_cant_show), c.message.asString())
            }
        }
    }

    handOff?.let { share ->
        AlertDialog(
            onDismissRequest = { handOff = null },
            title = { Text(stringResource(if (share) R.string.attachment_share_title else R.string.attachment_open_title)) },
            text = {
                Text(
                    stringResource(R.string.attachment_hand_off_body, name),
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    handOff = null
                    viewModel.handOff(share) { runCatching { context.startActivity(it) } }
                }) { Text(stringResource(if (share) R.string.action_share else R.string.action_open)) }
            },
            dismissButton = { TextButton(onClick = { handOff = null }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
}

@Composable
private fun ZoomableImage(content: AttachmentViewerViewModel.Content.Image) {
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    Column(Modifier.fillMaxSize()) {
        Box(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .pointerInput(Unit) {
                    detectTransformGestures { _, pan, zoom, _ ->
                        scale = (scale * zoom).coerceIn(1f, 6f)
                        offset = if (scale == 1f) Offset.Zero else offset + pan
                    }
                }
                .pointerInput(Unit) {
                    detectTapGestures(onDoubleTap = {
                        if (scale > 1f) { scale = 1f; offset = Offset.Zero } else scale = 2.5f
                    })
                },
            contentAlignment = Alignment.Center,
        ) {
            Image(
                bitmap = content.bitmap.asImageBitmap(),
                contentDescription = null,
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize().graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                    translationX = offset.x
                    translationY = offset.y
                },
            )
        }
        PrivacyFooter(stringResource(R.string.attachment_image_footer))
    }
}

@Composable
private fun TextContent(content: AttachmentViewerViewModel.Content.Text, wrap: Boolean) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp)) {
        val horizontal = if (wrap) Modifier else Modifier.horizontalScroll(rememberScrollState())
        SelectionContainer {
            Text(
                content.text,
                style = SecretStyle.copy(fontSize = MaterialTheme.typography.bodyMedium.fontSize, lineHeight = MaterialTheme.typography.bodyLarge.lineHeight, color = MaterialTheme.ext.textHigh),
                softWrap = wrap,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(MaterialTheme.shapes.large)
                    .background(MaterialTheme.ext.card)
                    .then(horizontal)
                    .padding(16.dp)
                    .sensitiveData(),
            )
        }
        if (content.truncated) {
            Spacer(Modifier.height(12.dp))
            InfoNote(stringResource(R.string.attachment_text_truncated))
        }
        Spacer(Modifier.height(12.dp))
        InfoNote(stringResource(R.string.attachment_text_memory_only), icon = Icons.Filled.Lock)
    }
}

@Composable
private fun PdfContent(pageCount: Int, viewModel: AttachmentViewerViewModel) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val widthPx = with(LocalDensity.current) { (maxWidth - 32.dp).roundToPx() }
        LazyColumn(
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(pageCount) { index ->
                var rendered by remember(index, widthPx) { mutableStateOf(false) }
                val bitmap by produceState<android.graphics.Bitmap?>(null, index, widthPx) {
                    rendered = false
                    value = viewModel.renderPage(index, widthPx)
                    rendered = true
                }
                Box(
                    Modifier.fillMaxWidth().aspectRatio(bitmap?.let { it.width.toFloat() / it.height } ?: 0.707f).clip(MaterialTheme.shapes.small).background(Color.White),
                    contentAlignment = Alignment.Center,
                ) {
                    val page = bitmap
                    when {
                        page != null -> Image(page.asImageBitmap(), contentDescription = stringResource(R.string.attachment_page, index + 1), modifier = Modifier.fillMaxSize())
                        rendered -> Text(stringResource(R.string.attachment_display_failed), style = MaterialTheme.typography.bodyMedium, color = Color(0xFF4E5054))
                        else -> CircularProgressIndicator()
                    }
                }
                Text(
                    stringResource(R.string.attachment_page_of, index + 1, pageCount),
                    style = MaterialTheme.typography.bodySmall,
                    color = Color(0xFFB0B4B8),
                    modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                )
            }
        }
    }
}

@Composable
private fun OtherContent(name: String, size: Int, onSave: () -> Unit, onOpenWith: () -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        EmptyState(
            icon = Icons.Filled.AttachFile,
            title = name,
            body = stringResource(R.string.attachment_no_preview, formatSize(LocalContext.current, size.toLong())),
        )
        PrimaryButton(text = stringResource(R.string.item_detail_save_to_device), icon = Icons.Filled.Download, onClick = onSave)
        Spacer(Modifier.height(10.dp))
        SecondaryButton(text = stringResource(R.string.attachment_open_with), icon = Icons.AutoMirrored.Filled.OpenInNew, onClick = onOpenWith)
        Text(
            stringResource(R.string.attachment_open_with_note),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.ext.textLow,
            modifier = Modifier.padding(top = 10.dp),
        )
    }
}

@Composable
private fun PrivacyFooter(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = Color(0xFF9CA0A4),
        modifier = Modifier.fillMaxWidth().padding(16.dp),
        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
    )
}
