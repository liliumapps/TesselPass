package com.liliumapps.tesselpass.ui.screens.item

import com.liliumapps.tesselpass.R
import com.liliumapps.tesselpass.ui.UiText
import com.liliumapps.tesselpass.ui.uiText
import com.liliumapps.tesselpass.ui.userMessage
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import com.liliumapps.tesselpass.autofill.AppLinks
import com.liliumapps.tesselpass.credentials.Passkeys
import com.liliumapps.tesselpass.data.repository.OverLimitException
import com.liliumapps.tesselpass.data.repository.ProAccess
import com.liliumapps.tesselpass.data.repository.SettingsRepository
import com.liliumapps.tesselpass.data.repository.text
import com.liliumapps.tesselpass.data.repository.VaultRepository
import com.liliumapps.tesselpass.domain.CustomField
import com.liliumapps.tesselpass.domain.Folder
import com.liliumapps.tesselpass.domain.ItemIcon
import com.liliumapps.tesselpass.domain.ItemTemplate
import com.liliumapps.tesselpass.domain.ItemType
import com.liliumapps.tesselpass.domain.ProFeature
import com.liliumapps.tesselpass.domain.TemplateField
import com.liliumapps.tesselpass.domain.VaultItem
import com.liliumapps.tesselpass.domain.scan.ScanParser
import com.liliumapps.tesselpass.security.PasswordGenerator
import com.liliumapps.tesselpass.security.Totp
import com.liliumapps.tesselpass.util.ScanHandoff
import com.liliumapps.tesselpass.util.SecureClipboard
import java.time.ZoneId
import javax.inject.Inject

data class ItemEditUiState(
    val id: String? = null,
    val isNew: Boolean = true,
    val type: ItemType = ItemType.LOGIN,
    val title: String = "",
    val fields: Map<String, String> = emptyMap(),
    val customFields: List<CustomField> = emptyList(),
    val notes: String = "",
    val tags: List<String> = emptyList(),
    val folderId: String? = null,
    val favorite: Boolean = false,
    val totpSecret: String = "",
    val totpDigits: Int = 6,
    val totpPeriod: Int = 30,
    val totpAlgorithm: String = "SHA1",
    val totpSteam: Boolean = false,
    val totpCounter: Long? = null,
    val totpError: UiText? = null,
    val folders: List<Folder> = emptyList(),
    /** Tags already used in this vault, most used first. */
    val knownTags: List<String> = emptyList(),
    /** Custom field names used on other items, most used first; the screen adds common ones after. */
    val knownFieldNames: List<String> = emptyList(),
    /** A folder typed in the picker; it's created when the item is saved. */
    val newFolder: Folder? = null,
    val expiresAt: Long? = null,
    val excludeFromReports: Boolean = false,
    /** The chosen icon (Pro); null shows the type's mark. */
    val icon: ItemIcon? = null,
    /** The template the item is made from; its fields are among [customFields]. */
    val template: ItemTemplate? = null,
    val saved: Boolean = false,
    val missing: Boolean = false,
    val titleError: Boolean = false,
    /** Folders and tags (lowercase) past the free limits, marked in the pickers. */
    val readOnlyFolderIds: Set<String> = emptySet(),
    val readOnlyTagKeys: Set<String> = emptySet(),
    /** A free limit the last action ran into, shown with the Pro dialog. */
    val limitReached: UiText? = null,
    val saveError: UiText? = null,
) {
    val canSave: Boolean get() = title.isNotBlank() && totpError == null
}

@HiltViewModel
class ItemEditViewModel @Inject constructor(
    private val repository: VaultRepository,
    private val settingsRepository: SettingsRepository,
    private val clipboard: SecureClipboard,
    private val scanHandoff: ScanHandoff,
    private val proAccess: ProAccess,
) : ViewModel() {

    private val _state = MutableStateFlow(ItemEditUiState())
    val state: StateFlow<ItemEditUiState> = _state.asStateFlow()

    private var initialized = false

    /** The item as saved, so limits only apply to what this edit adds. */
    private var original: VaultItem? = null

    fun start(itemId: String?, presetType: ItemType?, presetFolder: String?, presetTemplate: String? = null) {
        // Seed state only once; re-entry (recomposition, config change) must not wipe edits.
        if (initialized) return
        initialized = true
        val folders = repository.folders.value
        val knownTags = repository.items.value.asSequence()
            .filter { !it.deleted }
            .flatMap { it.tags }
            .groupingBy { it }.eachCount()
            .entries.sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key.lowercase() })
            .map { it.key }
        val knownFieldNames = (
            repository.items.value.asSequence()
                .filter { !it.deleted }
                .flatMap { item -> item.customFields.map { it.label.trim() } }
                .filter {
                    it.isNotEmpty() &&
                        !Passkeys.isPasskeyField(it) &&
                        !AppLinks.isAppLinkField(it) &&
                        !VaultItem.EXTRA_URL_FIELD.matches(it)
                }
                .groupingBy { it }.eachCount()
                .entries.sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key.lowercase() })
                .map { it.key }
            ).distinctBy { it.lowercase() }
        val limits = repository.limits()
        if (itemId != null) {
            val item = repository.getById(itemId)
            if (item != null) {
                original = item
                _state.value = ItemEditUiState(
                    id = item.id,
                    isNew = false,
                    type = item.type,
                    title = item.title,
                    fields = item.fields,
                    customFields = item.customFields,
                    notes = item.notes,
                    tags = item.tags,
                    folderId = item.folderId,
                    favorite = item.favorite,
                    totpSecret = item.totpSecret ?: "",
                    totpDigits = item.totpDigits,
                    totpPeriod = item.totpPeriod,
                    totpAlgorithm = item.totpAlgorithm,
                    totpSteam = item.totpSteam,
                    totpCounter = item.totpCounter,
                    folders = folders,
                    knownTags = knownTags,
                    knownFieldNames = knownFieldNames,
                    expiresAt = item.expiresAt,
                    excludeFromReports = item.excludeFromReports,
                    readOnlyFolderIds = limits.readOnlyFolderIds,
                    readOnlyTagKeys = limits.readOnlyTagKeys,
                    icon = item.icon,
                    template = item.templateId?.let { id -> repository.templates.value.firstOrNull { it.id == id } },
                )
            } else {
                // Item disappeared (e.g. external merge/delete): close instead of creating a blank Login.
                _state.value = ItemEditUiState(isNew = false, missing = true)
            }
            return
        }
        val preset = presetType ?: ItemType.LOGIN
        val defaultUser = repository.defaultUsername().takeIf { it.isNotBlank() && preset == ItemType.LOGIN }
        _state.value = ItemEditUiState(
            isNew = true,
            type = preset,
            fields = if (defaultUser != null) mapOf("username" to defaultUser) else emptyMap(),
            folderId = presetFolder,
            folders = folders,
            knownTags = knownTags,
            knownFieldNames = knownFieldNames,
            readOnlyFolderIds = limits.readOnlyFolderIds,
            readOnlyTagKeys = limits.readOnlyTagKeys,
        )
        presetTemplate?.let { id -> repository.templates.value.firstOrNull { it.id == id } }?.let { template ->
            val item = template.newItem(presetFolder)
            _state.value = _state.value.copy(type = item.type, customFields = item.customFields, icon = item.icon, template = template)
        }
        // From the Codes tab: a code scanned before the editor opened.
        scanHandoff.takeOtp()?.let(::applyOtpUri)
    }

    fun setType(type: ItemType) { _state.value = _state.value.copy(type = type) }
    fun setTitle(v: String) { _state.value = _state.value.copy(title = v, titleError = false) }
    fun setField(key: String, value: String) {
        _state.value = _state.value.copy(fields = _state.value.fields + (key to value))
    }
    fun setNotes(v: String) { _state.value = _state.value.copy(notes = v) }

    /** Whether icons can be chosen now; without Pro the screen explains Pro instead. */
    fun canChooseIcon(): Boolean = proAccess.has(ProFeature.ITEM_ICONS)
    /** Whether camera scan-to-fill can be used now; without Pro the screen explains Pro instead. */
    fun canScanToFill(): Boolean = proAccess.has(ProFeature.SCAN_TO_FILL)
    fun setIcon(icon: ItemIcon?) { _state.value = _state.value.copy(icon = icon) }

    /** Set a template field's value: custom field [index], or a new one when the item lacks it. */
    fun setTemplateField(field: TemplateField, index: Int?, value: String) {
        val s = _state.value
        if (index != null && index in s.customFields.indices) {
            updateCustomField(index, s.customFields[index].copy(value = value))
        } else {
            addCustomField(CustomField(field.label, value, secret = field.isSecret))
        }
    }

    /**
     * Fill fields from a scan. Notes are appended; other values replace what's there (the scan
     * review says which ones will). A custom field key fills that field, or adds it; an expiry
     * date that can't be read is skipped.
     */
    fun applyScan(suggestions: List<ScanParser.Suggestion>) {
        var s = _state.value
        suggestions.forEach { sg ->
            val custom = ScanParser.customLabel(sg.key)
            s = when {
                sg.key == ScanParser.TITLE -> s.copy(title = sg.value, titleError = false)
                sg.key == ScanParser.NOTES -> s.copy(notes = listOf(s.notes, sg.value).filter { it.isNotBlank() }.joinToString("\n\n"))
                sg.key == ScanParser.EXPIRES -> ScanParser.parseDate(sg.value)
                    ?.let { s.copy(expiresAt = it.atTime(23, 59, 59).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()) }
                    ?: s
                custom != null -> {
                    val index = s.customFields.indexOfFirst { it.label == custom }
                    if (index >= 0) {
                        s.copy(customFields = s.customFields.toMutableList().also { it[index] = it[index].copy(value = sg.value) })
                    } else {
                        val secret = s.template?.fields?.firstOrNull { it.label == custom }?.isSecret ?: false
                        s.copy(customFields = s.customFields + CustomField(custom, sg.value, secret = secret))
                    }
                }
                else -> s.copy(fields = s.fields + (sg.key to sg.value))
            }
        }
        _state.value = s
    }

    /** Scan keys that already hold something, so the scan review can say what it would replace. */
    fun filledScanKeys(): Set<String> {
        val s = _state.value
        return buildSet {
            s.fields.filterValues { it.isNotBlank() }.keys.forEach(::add)
            s.customFields.filter { it.value.isNotBlank() }.forEach { add(ScanParser.customKey(it.label)) }
            if (s.title.isNotBlank()) add(ScanParser.TITLE)
            if (s.expiresAt != null) add(ScanParser.EXPIRES)
        }
    }

    /** Custom fields a scan can fill: the template's, then the item's own (passkey and app-link data aside). */
    fun scanCustomLabels(): List<String> {
        val s = _state.value
        return (s.template?.fields.orEmpty().map { it.label } + s.customFields.map { it.label })
            .filter {
                it.isNotBlank() &&
                    !Passkeys.isPasskeyField(it) &&
                    !AppLinks.isAppLinkField(it) &&
                    !VaultItem.EXTRA_URL_FIELD.matches(it)
            }
            .distinct()
    }
    fun setFolder(id: String?) {
        val blocked = repository.limits().checkMove(id, original?.folderId)
        _state.value = if (blocked != null) _state.value.copy(limitReached = blocked.text()) else _state.value.copy(folderId = id)
    }

    fun dismissLimit() { _state.value = _state.value.copy(limitReached = null) }

    /** Put the item in a folder named [name], reusing one with that name if it exists. */
    fun createFolder(name: String) {
        val s = _state.value
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return
        val existing = (s.folders + listOfNotNull(s.newFolder)).firstOrNull { it.name.equals(trimmed, ignoreCase = true) }
        val full = repository.limits().checkNewFolder()
        _state.value = if (existing != null) {
            s.copy(folderId = existing.id)
        } else if (full != null) {
            s.copy(limitReached = full.text())
        } else {
            val folder = Folder(name = trimmed, sortOrder = s.folders.size)
            s.copy(newFolder = folder, folderId = folder.id)
        }
    }
    fun setFavorite(v: Boolean) { _state.value = _state.value.copy(favorite = v) }
    fun setExpiresAt(v: Long?) { _state.value = _state.value.copy(expiresAt = v) }
    fun setExcludeFromReports(v: Boolean) { _state.value = _state.value.copy(excludeFromReports = v) }

    /** Copy scanned text with the vault's clipboard rules: marked sensitive, cleared after a while. */
    fun copy(text: String) {
        viewModelScope.launch {
            val seconds = settingsRepository.settings.first().clipboardClearSeconds
            clipboard.copy(text, sensitive = true, clearAfterSeconds = seconds)
        }
    }

    /** A scanned setup QR is an otpauth:// link; it also names the site and account. */
    fun applyOtpUri(uri: String) {
        val config = Totp.parseUri(uri) ?: return
        setTotpFromInput(uri)
        val s = _state.value
        val usernameKey = s.type.schema.firstOrNull { it.key == "username" }?.key
        _state.value = s.copy(
            title = s.title.ifBlank { config.issuer },
            fields = if (usernameKey != null && s.fields[usernameKey].isNullOrBlank() && config.account.isNotBlank()) {
                s.fields + (usernameKey to config.account)
            } else {
                s.fields
            },
        )
    }

    fun setTotpFromInput(raw: String) {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) {
            _state.value = _state.value.copy(
                totpSecret = "",
                totpDigits = 6,
                totpPeriod = 30,
                totpAlgorithm = "SHA1",
                totpSteam = false,
                totpCounter = null,
                totpError = null,
            )
            return
        }
        if (trimmed.startsWith("otpauth://", ignoreCase = true) || trimmed.startsWith("steam://", ignoreCase = true)) {
            val config = Totp.parseUri(trimmed)
            if (config != null) {
                _state.value = _state.value.copy(
                    totpSecret = config.secretBase32,
                    totpDigits = config.safeDigits,
                    totpPeriod = config.safePeriod,
                    totpAlgorithm = config.algorithm,
                    totpSteam = config.steam,
                    totpCounter = config.counter,
                    totpError = null,
                )
            } else {
                _state.value = _state.value.copy(
                    totpSecret = trimmed,
                    totpError = uiText(R.string.item_edit_totp_invalid_uri),
                )
            }
        } else {
            val cleaned = trimmed.replace(" ", "").uppercase()
            // A bare secret uses the standard 6 digits / 30 s / SHA1.
            _state.value = _state.value.copy(
                totpSecret = cleaned,
                totpDigits = 6,
                totpPeriod = 30,
                totpAlgorithm = "SHA1",
                totpSteam = false,
                totpCounter = null,
                totpError = if (Totp.isValidSecret(cleaned)) null else uiText(R.string.item_edit_totp_invalid_secret),
            )
        }
    }

    fun generatePasswordInto(key: String) {
        val pw = PasswordGenerator.generate(PasswordGenerator.Options(length = 20))
        setField(key, pw)
    }

    fun addCustomField(field: CustomField) {
        _state.value = _state.value.copy(customFields = _state.value.customFields + field)
    }

    /** Append an additional URL field (`KP2A_URL_n`). */
    fun addExtraUrl() {
        val taken = _state.value.customFields.map { it.label }.toSet()
        var n = 1
        while ("KP2A_URL_$n" in taken) n++
        addCustomField(CustomField(label = "KP2A_URL_$n", value = "", kind = com.liliumapps.tesselpass.domain.FieldKind.URL)) // l10n-ok: KeePass KP2A_URL attribute key
    }

    fun updateCustomField(index: Int, field: CustomField) {
        val list = _state.value.customFields.toMutableList()
        if (index in list.indices) { list[index] = field; _state.value = _state.value.copy(customFields = list) }
    }

    fun removeCustomField(index: Int) {
        val list = _state.value.customFields.toMutableList()
        if (index in list.indices) { list.removeAt(index); _state.value = _state.value.copy(customFields = list) }
    }

    /** Add one or more tags (KeePass separates tags with commas or semicolons). */
    fun addTag(raw: String) {
        var tags = _state.value.tags
        var blocked: UiText? = null
        val limits = repository.limits()
        raw.split(',', ';').map { it.trim() }.filter { it.isNotEmpty() }.forEach { typed ->
            // Reuse an existing tag's spelling so "work" doesn't become a second "Work".
            val tag = _state.value.knownTags.firstOrNull { it.equals(typed, ignoreCase = true) } ?: typed
            if (tags.none { it.equals(tag, ignoreCase = true) }) {
                val block = limits.checkTags(original?.tags.orEmpty(), tags + tag)
                if (block == null) tags = tags + tag else blocked = blocked ?: block.text()
            }
        }
        _state.value = _state.value.copy(tags = tags, limitReached = blocked)
    }

    fun removeTag(tag: String) {
        _state.value = _state.value.copy(tags = _state.value.tags - tag)
    }

    fun save(now: Long) {
        val s = _state.value
        if (s.title.isBlank()) { _state.value = s.copy(titleError = true); return }
        if (s.totpError != null) return

        val type = s.type
        val existing = s.id?.let { repository.getById(it) }
        // Only the active type's fields are stored; values typed under another type are dropped.
        val schemaKeys = type.schema.map { it.key }.toSet()
        val filteredFields = s.fields.filter { (key, value) -> key in schemaKeys && value.isNotEmpty() }
        // If slot-0 appId was manually changed or cleared, drop any positional slot-0 signature
        // so the previous app's certificate isn't silently bound to a different package.
        val oldAppId = original?.fields?.get("appId")?.trim().orEmpty()
        val newAppId = filteredFields["appId"]?.trim().orEmpty()
        val appIdChanged = oldAppId.isNotEmpty() && oldAppId != newAppId
        val cleanedCustomFields = s.customFields
            .filter { it.label.isNotBlank() }
            .filterNot { appIdChanged && it.label == AppLinks.SIGNATURE_FIELD && '=' !in it.value }
        val item = VaultItem(
            id = s.id ?: java.util.UUID.randomUUID().toString(),
            type = type,
            title = s.title.trim(),
            folderId = s.folderId,
            favorite = s.favorite,
            fields = filteredFields,
            customFields = cleanedCustomFields,
            totpSecret = s.totpSecret.takeIf { it.isNotBlank() },
            totpDigits = s.totpDigits,
            totpPeriod = s.totpPeriod,
            totpAlgorithm = s.totpAlgorithm,
            totpSteam = s.totpSteam,
            totpCounter = s.totpCounter,
            tags = s.tags,
            notes = s.notes,
            createdAt = existing?.createdAt ?: now,
            updatedAt = now,
            deleted = existing?.deleted ?: false,
            expiresAt = s.expiresAt,
            excludeFromReports = s.excludeFromReports,
            icon = s.icon,
            templateId = s.template?.id ?: existing?.templateId,
        )

        viewModelScope.launch {
            try {
                s.newFolder?.takeIf { it.id == s.folderId }?.let { repository.upsertFolder(it) }
                repository.upsert(item)
                _state.value = _state.value.copy(saved = true)
            } catch (e: OverLimitException) {
                _state.value = _state.value.copy(limitReached = e.text)
            } catch (e: Exception) {
                _state.value = _state.value.copy(saveError = e.userMessage(uiText(R.string.vault_error_save_failed)))
            }
        }
    }

    fun clearSaveError() {
        _state.value = _state.value.copy(saveError = null)
    }
}
