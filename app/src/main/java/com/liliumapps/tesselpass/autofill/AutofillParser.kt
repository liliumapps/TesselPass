package com.liliumapps.tesselpass.autofill

import android.app.assist.AssistStructure
import android.view.View
import android.view.autofill.AutofillId

/** One fillable field found on screen, tagged with its enclosing web frame's origin if any. */
data class FormField(
    val id: AutofillId,
    val kind: FieldKind,
    val focused: Boolean,
    val text: String?,
    val webDomain: String? = null,
    val webScheme: String? = null,
)

/** The fillable part of a screen: its fields, and who is asking (an app, maybe on a website). */
data class ParsedForm(
    val packageName: String,
    val webDomains: Set<String>,
    val fields: List<FormField>,
    /** The focused text field, for a manual "Autofill" request on a field nothing recognised. */
    val focusedTextId: AutofillId? = null,
    /** The form is a web page shown inside the app (a WebView), not the app's own screen. */
    val inWebView: Boolean = false,
    /** The active field's scheme (`https`, `http`, …), if reported by the browser/WebView. */
    val webScheme: String? = null,
    /** The focused plain text field's web domain, for manual requests. */
    val focusedWebDomain: String? = null,
    /** The focused plain text field's web scheme, for manual requests. */
    val focusedWebScheme: String? = null,
) {
    /** For a manual request: the recognised fields, or else the focused field as a username. */
    fun forManualRequest(): ParsedForm =
        if (fields.isNotEmpty() || focusedTextId == null) this
        else copy(
            fields = listOf(FormField(focusedTextId, FieldKind.USERNAME, focused = true, text = null, webDomain = focusedWebDomain, webScheme = focusedWebScheme)),
            webDomains = setOfNotNull(focusedWebDomain).ifEmpty { webDomains },
            webScheme = focusedWebScheme ?: webScheme,
        )

    fun idsOf(vararg kinds: FieldKind): List<AutofillId> = fields.filter { it.kind in kinds }.map { it.id }
    fun first(kind: FieldKind): FormField? = fields.firstOrNull { it.kind == kind }
    val allIds: List<AutofillId> get() = fields.map { it.id }
    val hasLogin: Boolean get() = fields.any { it.kind.isLogin }
    val hasCard: Boolean get() = fields.any { it.kind.isCard }
    val webDomain: String? get() = webDomains.firstOrNull()

    /** The value typed into the first field of [kinds], for saving. */
    fun valueOf(vararg kinds: FieldKind): String? =
        kinds.firstNotNullOfOrNull { kind -> fields.firstOrNull { it.kind == kind && !it.text.isNullOrEmpty() }?.text }
}

/** Walks an [AssistStructure] and picks out the fields Tessel Pass can fill. */
object AutofillParser {

    private data class CollectedNode(
        val node: AssistStructure.ViewNode,
        val webDomain: String?,
        val webScheme: String?,
    )

    fun parse(structure: AssistStructure, includeInvisible: Boolean = false): ParsedForm {
        val rawNodes = mutableListOf<CollectedNode>()
        val windowDomains = linkedSetOf<Pair<String, String?>>()
        val webView = BooleanArray(1)
        for (i in 0 until structure.windowNodeCount) {
            val window = structure.getWindowNodeAt(i)
            // Menus, spinners and other pop-ups aren't forms; filling over them is just noise.
            if (window.title?.toString()?.startsWith(POPUP_WINDOW_TITLE) == true) continue
            collect(
                node = window.rootViewNode,
                inheritedDomain = null,
                inheritedScheme = null,
                parentVisible = true,
                includeInvisible = includeInvisible,
                out = rawNodes,
                windowDomains = windowDomains,
                webView = webView,
            )
        }

        // Android Autofill Compatibility Mode (Edge, Samsung Internet, Opera, Vivaldi, DuckDuckGo,
        // etc.) puts webDomain on the toolbar URL bar sibling instead of the form fields. Only use
        // that window-level domain when no field carries its own webDomain and the visible domain
        // is unambiguous — preserving strict per-frame isolation for native browser autofill.
        val distinctWindowHosts = windowDomains.map { it.first }.distinct()
        val compatFallback = if (rawNodes.none { it.webDomain != null } && distinctWindowHosts.size == 1) {
            val host = distinctWindowHosts.single()
            val scheme = windowDomains.firstNotNullOfOrNull { (d, s) -> s?.takeIf { d == host } }
            host to scheme
        } else {
            null
        }
        val nodes = if (compatFallback != null) {
            rawNodes.map { it.copy(webDomain = compatFallback.first, webScheme = compatFallback.second) }
        } else {
            rawNodes
        }

        val fields = mutableListOf<FormField>()
        val plain = mutableListOf<Pair<Int, CollectedNode>>()
        nodes.forEachIndexed { index, entry ->
            val node = entry.node
            val id = node.autofillId ?: return@forEachIndexed
            val info = node.toInfo()
            val kind = FieldClassifier.classify(info)
            if (kind != null) {
                fields += FormField(
                    id = id,
                    kind = kind,
                    focused = node.isFocused,
                    text = node.autofillValue?.takeIf { it.isText }?.textValue?.toString(),
                    webDomain = entry.webDomain,
                    webScheme = entry.webScheme,
                )
            } else if (FieldClassifier.isPlainText(info)) {
                plain += index to entry
            }
        }
        // A login form with no username in the password field's origin: the plain text field right
        // before that password *in the same web origin* is the username (never crossing iframes).
        val targetPassword = fields.firstOrNull { it.focused && (it.kind == FieldKind.PASSWORD || it.kind == FieldKind.NEW_PASSWORD) }
            ?: fields.firstOrNull { includeInvisible && !it.text.isNullOrEmpty() && (it.kind == FieldKind.NEW_PASSWORD || it.kind == FieldKind.PASSWORD) }
            ?: fields.firstOrNull { it.kind == FieldKind.PASSWORD || it.kind == FieldKind.NEW_PASSWORD }
        if (targetPassword != null &&
            fields.none { it.kind == FieldKind.USERNAME && it.webDomain == targetPassword.webDomain && it.webScheme == targetPassword.webScheme }
        ) {
            val passwordIndex = nodes.indexOfFirst { it.node.autofillId == targetPassword.id }
            plain.lastOrNull { (index, entry) ->
                index < passwordIndex &&
                    entry.webDomain == targetPassword.webDomain &&
                    entry.webScheme == targetPassword.webScheme
            }?.let { (_, entry) ->
                val node = entry.node
                fields.add(
                    0,
                    FormField(
                        id = node.autofillId!!,
                        kind = FieldKind.USERNAME,
                        focused = node.isFocused,
                        text = node.autofillValue?.takeIf { it.isText }?.textValue?.toString(),
                        webDomain = entry.webDomain,
                        webScheme = entry.webScheme,
                    ),
                )
            }
        }

        val uniqueFields = fields.distinctBy { it.id }
        val focusedNode = nodes.firstOrNull { it.node.isFocused }
        val focusedField = uniqueFields.firstOrNull { it.focused }
        // Isolate filling to the focused/active origin so cross-origin iframes cannot receive
        // credentials belonging to a parent page (or vice versa). During save (when focus may have
        // moved to a submit button), prefer the origin of a populated password field.
        val activeDomain: String?
        val activeScheme: String?
        when {
            focusedField != null -> {
                activeDomain = focusedField.webDomain
                activeScheme = focusedField.webScheme
            }
            focusedNode != null -> {
                activeDomain = focusedNode.webDomain
                activeScheme = focusedNode.webScheme
            }
            else -> {
                val savePassword = if (includeInvisible) {
                    uniqueFields.firstOrNull { (it.kind == FieldKind.NEW_PASSWORD || it.kind == FieldKind.PASSWORD) && !it.text.isNullOrEmpty() }
                } else {
                    null
                }
                val fallbackField = savePassword ?: uniqueFields.firstOrNull()
                activeDomain = fallbackField?.webDomain ?: compatFallback?.first
                activeScheme = if (fallbackField != null) fallbackField.webScheme else compatFallback?.second
            }
        }
        val scopedFields = if (activeDomain != null) {
            uniqueFields.filter { it.webDomain == activeDomain && it.webScheme == activeScheme }
        } else {
            // Native screen (or frame with no domain): never include fields that carry a foreign webDomain.
            uniqueFields.filter { it.webDomain == null }
        }
        val pkg = structure.activityComponent?.packageName.orEmpty()
        return ParsedForm(
            packageName = pkg,
            webDomains = setOfNotNull(activeDomain),
            fields = scopedFields,
            focusedTextId = focusedNode?.node?.autofillId,
            inWebView = webView[0] || activeDomain != null,
            webScheme = activeScheme,
            focusedWebDomain = focusedNode?.webDomain,
            focusedWebScheme = focusedNode?.webScheme,
        )
    }

    private const val POPUP_WINDOW_TITLE = "PopupWindow:"

    private fun collect(
        node: AssistStructure.ViewNode,
        inheritedDomain: String?,
        inheritedScheme: String?,
        parentVisible: Boolean,
        includeInvisible: Boolean,
        out: MutableList<CollectedNode>,
        windowDomains: MutableSet<Pair<String, String?>>,
        webView: BooleanArray,
    ) {
        val visible = parentVisible && node.visibility == View.VISIBLE
        if (!visible && !includeInvisible) return
        // Hidden/GONE nodes can never supply or spoof a web origin.
        val ownDomain = if (visible) node.webDomain?.trim()?.takeIf { it.isNotEmpty() }?.lowercase() else null
        val ownScheme = if (visible) node.webScheme?.trim()?.takeIf { it.isNotEmpty() }?.lowercase() else null
        val domain = ownDomain ?: inheritedDomain
        // Only reset inheritedScheme when transitioning to a *different* webDomain.
        val scheme = when {
            ownDomain != null && ownDomain != inheritedDomain -> ownScheme
            ownScheme != null -> ownScheme
            else -> inheritedScheme
        }
        if (visible && ownDomain != null) {
            windowDomains += ownDomain to scheme
        }
        val cls = node.className.orEmpty()
        if (
            cls.contains("webview", ignoreCase = true) ||
            cls.contains("geckoview", ignoreCase = true) ||
            cls.contains("xwalkview", ignoreCase = true) ||
            node.htmlInfo != null ||
            ownDomain != null
        ) {
            webView[0] = true
        }
        if (node.autofillType == View.AUTOFILL_TYPE_TEXT && node.isEnabled) {
            out += CollectedNode(node, domain, scheme)
        }
        for (i in 0 until node.childCount) {
            collect(node.getChildAt(i), domain, scheme, visible, includeInvisible, out, windowDomains, webView)
        }
    }

    private fun AssistStructure.ViewNode.toInfo(): FieldInfo {
        val html = htmlInfo
        val attrs = html?.attributes?.associate { (it.first ?: "") to (it.second ?: "") }.orEmpty()
        return FieldInfo(
            autofillHints = autofillHints?.toList().orEmpty(),
            htmlAttributes = attrs,
            htmlTag = html?.tag,
            inputType = inputType,
            idEntry = idEntry,
            hint = hint,
            contentDescription = contentDescription?.toString(),
        )
    }
}
