package com.liliumapps.tesselpass.ui.screens.item

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddPhotoAlternate
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import com.liliumapps.tesselpass.ui.design.QpModalSheet
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.liliumapps.tesselpass.R
import com.liliumapps.tesselpass.domain.ItemIcon
import com.liliumapps.tesselpass.domain.ItemIcons
import com.liliumapps.tesselpass.domain.ItemType
import com.liliumapps.tesselpass.ui.LocalToast
import com.liliumapps.tesselpass.ui.design.ItemMark
import com.liliumapps.tesselpass.ui.design.LeadingIcon
import com.liliumapps.tesselpass.ui.design.QpGroup
import com.liliumapps.tesselpass.ui.design.QpRow
import com.liliumapps.tesselpass.ui.design.symbolLabel
import com.liliumapps.tesselpass.ui.design.symbolVector
import com.liliumapps.tesselpass.ui.theme.ext
import com.liliumapps.tesselpass.util.IconImages
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

/**
 * Pick an item's icon (Tessel Pass Pro): its type's mark, one of the curated symbols, or a
 * picture from the photo picker, stored as a small custom icon. Needs no permission.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ItemIconSheet(
    title: String,
    type: ItemType,
    current: ItemIcon?,
    onPick: (ItemIcon?) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val toast = LocalToast.current
    val unreadable = stringResource(R.string.item_icon_unreadable)
    val scope = rememberCoroutineScope()
    val pickPhoto = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            scope.launch {
                val png = withContext(Dispatchers.IO) { IconImages.fromUri(context, uri) }
                if (png == null) toast(unreadable) else onPick(ItemIcon.Image(UUID.randomUUID().toString(), png))
            }
        }
    }
    QpModalSheet(onDismiss = onDismiss) {
        Column(Modifier.padding(horizontal = 16.dp).navigationBarsPadding().padding(bottom = 16.dp).verticalScroll(rememberScrollState())) {
            Text(stringResource(R.string.item_icon_title), style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(horizontal = 6.dp))
            Spacer(Modifier.height(12.dp))
            QpGroup {
                item {
                    QpRow(
                        title = stringResource(R.string.item_icon_type),
                        subtitle = stringResource(R.string.item_icon_type_subtitle),
                        leading = { ItemMark(title, type, icon = null, size = 34.dp) },
                        onClick = { onPick(null) },
                    )
                }
                item {
                    QpRow(
                        title = stringResource(R.string.item_icon_photo),
                        subtitle = stringResource(R.string.item_icon_photo_subtitle),
                        leading = {
                            if (current is ItemIcon.Image) {
                                ItemMark(title, type, current, size = 34.dp)
                            } else {
                                LeadingIcon(Icons.Filled.AddPhotoAlternate, tint = MaterialTheme.colorScheme.primary, background = MaterialTheme.ext.accentSoft)
                            }
                        },
                        onClick = { pickPhoto.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                    )
                }
            }
            Spacer(Modifier.height(16.dp))
            val selectedKey = (current as? ItemIcon.Symbol)?.key
            ItemIcons.choices.filter { symbolVector(it.key) != null }.chunked(COLUMNS).forEach { row ->
                Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    row.forEach { choice ->
                        val selected = choice.key == selectedKey
                        val name = symbolLabel(choice.key)?.let { stringResource(it) }.orEmpty()
                        Box(
                            Modifier
                                .weight(1f)
                                .aspectRatio(1f)
                                .clip(RoundedCornerShape(14.dp))
                                .background(if (selected) MaterialTheme.ext.accentSoft else MaterialTheme.ext.card)
                                .then(if (selected) Modifier.border(2.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(14.dp)) else Modifier)
                                .semantics {
                                    contentDescription = name
                                    this.selected = selected
                                }
                                .clickable { onPick(ItemIcon.Symbol(choice.key)) },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                symbolVector(choice.key)!!,
                                contentDescription = null,
                                tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.ext.textMed,
                                modifier = Modifier.size(24.dp),
                            )
                        }
                    }
                    repeat(COLUMNS - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

private const val COLUMNS = 6
