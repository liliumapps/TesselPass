package com.liliumapps.tesselpass.ui.navigation

import android.net.Uri
import androidx.annotation.StringRes
import com.liliumapps.tesselpass.R

/** Central registry of navigation routes after unlock. */
object Routes {
    const val HOME = "home"
    const val ITEM_DETAIL = "item/{id}"
    const val ADD_ITEM = "add?type={type}&folder={folder}"
    const val EDIT_ITEM = "edit/{id}"
    const val ATTACHMENT = "attachment/{id}/{name}"
    const val FOLDERS = "folders"
    const val TRASH = "trash"
    const val SETTINGS = "settings"
    const val CHANGE_MASTER = "change_master"
    const val IMPORT_EXPORT = "import_export"
    const val CREDITS = "credits"
    const val CHECK = "check"
    const val TEMPLATES = "templates"
    const val HOW_IT_WORKS = "how_it_works"
    const val ADD_FROM_TEMPLATE = "add_template/{template}?folder={folder}"

    fun itemDetail(id: String) = "item/$id"
    fun editItem(id: String) = "edit/$id"
    fun attachment(id: String, name: String) = "attachment/$id/${Uri.encode(name)}"
    fun addItem(type: String? = null, folder: String? = null) = "add?type=${type.orEmpty()}&folder=${folder.orEmpty()}"
    fun addFromTemplate(template: String, folder: String? = null) = "add_template/$template?folder=${folder.orEmpty()}"
}

/** Bottom navigation tabs. Settings (and the password check inside it) lives in the top bar. */
enum class HomeTab(@param:StringRes val label: Int) { VAULT(R.string.home_tab_vault), CODES(R.string.home_tab_codes) }
