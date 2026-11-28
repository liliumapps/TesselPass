package com.liliumapps.tesselpass.ui.screens.vault

import androidx.compose.ui.res.stringResource
import com.liliumapps.tesselpass.R
import com.liliumapps.tesselpass.ui.label
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Casino
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import com.liliumapps.tesselpass.ui.design.QpModalSheet
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.liliumapps.tesselpass.domain.ItemTemplate
import com.liliumapps.tesselpass.domain.ItemType
import com.liliumapps.tesselpass.ui.design.LeadingIcon
import com.liliumapps.tesselpass.ui.design.QpGroup
import com.liliumapps.tesselpass.ui.design.QpRow
import com.liliumapps.tesselpass.ui.design.icon
import com.liliumapps.tesselpass.ui.screens.generator.GeneratorSheet
import com.liliumapps.tesselpass.ui.theme.ext

/** "New": pick a type first, so the form only shows what that kind of secret needs. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NewItemSheet(
    onType: (ItemType) -> Unit,
    onDismiss: () -> Unit,
    onTemplate: ((ItemTemplate) -> Unit)? = null,
    onManageTemplates: (() -> Unit)? = null,
) {
    var generator by remember { mutableStateOf(false) }
    if (generator) {
        GeneratorSheet(onUse = null, onDismiss = { generator = false; onDismiss() })
        return
    }
    QpModalSheet(onDismiss = onDismiss) {
        Column(Modifier.padding(horizontal = 16.dp).navigationBarsPadding().padding(bottom = 16.dp).verticalScroll(rememberScrollState())) {
            Text(stringResource(R.string.new_item_title), style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(horizontal = 6.dp))
            Spacer(Modifier.height(16.dp))
            ItemType.entries.chunked(4).forEach { row ->
                Row(Modifier.fillMaxWidth().padding(bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    row.forEach { type ->
                        Column(
                            Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(16.dp))
                                .clickable { onType(type) }
                                .padding(vertical = 8.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Box(
                                Modifier
                                    .size(52.dp)
                                    .clip(RoundedCornerShape(16.dp))
                                    .background(MaterialTheme.ext.card),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    type.icon(),
                                    contentDescription = null,
                                    tint = MaterialTheme.ext.textMed,
                                )
                            }
                            Spacer(Modifier.height(6.dp))
                            Text(
                                // "Server / SSH" shows as "Server" in the grid.
                                type.label().substringBefore(" /"),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.ext.textMed,
                                textAlign = TextAlign.Center,
                                maxLines = 2,
                            )
                        }
                    }
                    repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
            if (onTemplate != null) TemplateChoices(onTemplate, onManageTemplates = onManageTemplates)
            QpGroup {
                item {
                    QpRow(
                        title = stringResource(R.string.new_item_generate),
                        subtitle = stringResource(R.string.new_item_generate_subtitle),
                        leading = { LeadingIcon(Icons.Filled.Casino, tint = MaterialTheme.colorScheme.primary, background = MaterialTheme.ext.accentSoft) },
                        showChevron = true,
                        onClick = { generator = true },
                    )
                }
            }
        }
    }
}
