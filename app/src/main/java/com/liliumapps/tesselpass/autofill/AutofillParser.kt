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

    fun parse(structure: AssistStructure): ParsedForm {
        val nodes = mutableListOf<CollectedNode>()
        val webView = BooleanArray(1)
        for (i in 0 until structure.windowNodeCount) {
            val window = structure.getWindowNodeAt(i)
            // Menus, spinners and other pop-ups aren't forms; filling over them is just noise.
            if (window.title?.toString()?.startsWith(POPUP_WINDOW_TITLE) == true) continue
            collect(window.rootViewNode, inheritedDomain = null, inheritedScheme = null, out = nodes, webView = webView)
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
        // A login form with no field marked as the username: the text field right before the
        // first password *in the same web origin* is the username (never crossing iframe origins).
        if (fields.none { it.kind == FieldKind.USERNAME }) {
            val firstPassword = fields.firstOrNull { it.kind == FieldKind.PASSWORD || it.kind == FieldKind.NEW_PASSWORD }
            val passwordIndex = firstPassword?.let { p -> nodes.indexOfFirst { it.node.autofillId == p.id } } ?: -1
            plain.lastOrNull { (index, entry) ->
                index < passwordIndex &&
                    entry.webDomain == firstPassword?.webDomain &&
                    entry.webScheme == firstPassword?.webScheme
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
        // Isolate filling to the focused/active field's origin so cross-origin iframes cannot
        // receive credentials belonging to a parent page (or vice versa).
        val activeField = uniqueFields.firstOrNull { it.focused } ?: uniqueFields.firstOrNull()
        val activeDomain = activeField?.webDomain ?: focusedNode?.webDomain
        val activeScheme = if (activeField?.webDomain != null) activeField.webScheme else focusedNode?.webScheme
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
        out: MutableList<CollectedNode>,
        webView: BooleanArray,
    ) {
        // Ignore invisible / GONE subtrees completely so hidden nodes cannot spoof web domains.
        if (node.visibility != View.VISIBLE) return
        val ownDomain = node.webDomain?.trim()?.takeIf { it.isNotEmpty() }?.lowercase()
        val ownScheme = node.webScheme?.trim()?.takeIf { it.isNotEmpty() }?.lowercase()
        val domain = ownDomain ?: inheritedDomain
        // A new webDomain starts a fresh origin context: don't inherit an ancestor's scheme onto it.
        val scheme = when {
            ownDomain != null -> ownScheme
            ownScheme != null -> ownScheme
            else -> inheritedScheme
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
            collect(node.getChildAt(i), domain, scheme, out, webView)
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
