package com.liliumapps.tesselpass.data.repository

import com.liliumapps.tesselpass.R
import com.liliumapps.tesselpass.domain.LimitBlock
import com.liliumapps.tesselpass.ui.UiText
import com.liliumapps.tesselpass.ui.uiPlural
import com.liliumapps.tesselpass.ui.uiText

/**
 * A change [VaultRepository] refused because it goes past the free limits. Shown with
 * `ProRequiredDialog(ProFeature.HIGHER_LIMITS)` and [text] as the reason.
 */
class OverLimitException(val block: LimitBlock) : Exception("Past the free vault limits") {
    val text: UiText get() = block.text()
}

private const val MB = 1024L * 1024L

/** The short line saying which free limit [this] is, e.g. "Free vaults can have up to 10 folders." */
fun LimitBlock.text(): UiText = when (this) {
    is LimitBlock.TooManyFolders -> uiPlural(R.plurals.limits_folders, max)
    is LimitBlock.ReadOnlyFolder -> uiPlural(R.plurals.limits_folder_read_only, max)
    is LimitBlock.TooManyTags -> uiPlural(R.plurals.limits_tags, max)
    is LimitBlock.ReadOnlyTag -> uiPlural(R.plurals.limits_tag_read_only, max, max, tag)
    is LimitBlock.TooManyAttachments -> uiPlural(R.plurals.limits_attachments, max)
    is LimitBlock.AttachmentTooLarge -> uiText(R.string.limits_attachment_size, (maxBytes / MB).toInt())
    is LimitBlock.ItemTooLarge -> uiText(R.string.limits_item_size, (maxBytes / MB).toInt())
}
