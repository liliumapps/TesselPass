package com.liliumapps.tesselpass.ui.screens.vault

import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.liliumapps.tesselpass.R
import com.liliumapps.tesselpass.domain.ItemTemplate
import com.liliumapps.tesselpass.domain.ItemType
import com.liliumapps.tesselpass.domain.ProFeature
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DashboardCustomize
import com.liliumapps.tesselpass.ui.design.ItemMark
import com.liliumapps.tesselpass.ui.design.LeadingIcon
import com.liliumapps.tesselpass.ui.design.ProBadge
import com.liliumapps.tesselpass.ui.design.ProRequiredDialog
import com.liliumapps.tesselpass.ui.design.QpGroup
import com.liliumapps.tesselpass.ui.design.QpRow
import com.liliumapps.tesselpass.ui.screens.templates.TemplatesViewModel

/** "New item": the vault's own custom forms/templates (Pro), after the built-in types. */
@Composable
internal fun TemplateChoices(
    onTemplate: (ItemTemplate) -> Unit,
    onManageTemplates: (() -> Unit)? = null,
    viewModel: TemplatesViewModel = hiltViewModel(),
) {
    val templates by viewModel.templates.collectAsStateWithLifecycle()
    val isPro by viewModel.isPro.collectAsStateWithLifecycle()
    var explaining by remember { mutableStateOf(false) }
    if (templates.isEmpty() && onManageTemplates == null) return
    QpGroup(Modifier.padding(bottom = 12.dp), title = stringResource(R.string.templates_new_item_header)) {
        templates.forEach { template ->
            item {
                QpRow(
                    title = template.name,
                    leading = { ItemMark(template.name, ItemType.NOTE, template.icon, size = 34.dp) },
                    trailing = if (isPro) null else { { ProBadge() } },
                    showChevron = true,
                    onClick = { if (viewModel.canEdit()) onTemplate(template) else explaining = true },
                )
            }
        }
        if (onManageTemplates != null) {
            item {
                QpRow(
                    title = stringResource(R.string.templates_title),
                    subtitle = stringResource(R.string.templates_settings_subtitle),
                    leading = { LeadingIcon(Icons.Filled.DashboardCustomize) },
                    trailing = if (isPro) null else { { ProBadge() } },
                    showChevron = true,
                    onClick = { if (viewModel.canEdit()) onManageTemplates() else explaining = true },
                )
            }
        }
    }
    if (explaining) ProRequiredDialog(ProFeature.ITEM_TEMPLATES) { explaining = false }
}
