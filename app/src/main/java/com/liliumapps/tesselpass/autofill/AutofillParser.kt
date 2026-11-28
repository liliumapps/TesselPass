package com.liliumapps.tesselpass.autofill

import android.app.assist.AssistStructure
import android.view.View
import android.view.autofill.AutofillId

/** One fillable field found on screen. */
data class FormField(val id: AutofillId, val kind: FieldKind, val focused: Boolean, val text: String?)

/** The fillable part of a screen: its fields, and who is asking (an app, maybe on a website). */
data class ParsedForm(
    val packageName: String,
    val webDomains: Set<String>,
    val fields: List<FormField>,
    /** The focused text field, for a manual "Autofill" request on a field nothing recognised. */
    val focusedTextId: AutofillId? = null,
    /** The form is a web page shown inside the app (a WebView), not the app's own screen. */
    val inWebView: Boolean = false,
) {
    /** For a manual request: the recognised fields, or else the focused field as a username. */
    fun forManualRequest(): ParsedForm =
        if (fields.isNotEmpty() || focusedTextId == null) this
        else copy(fields = listOf(FormField(focusedTextId, FieldKind.USERNAME, focused = true, text = null)))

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

    fun parse(structure: AssistStructure): ParsedForm {
        val nodes = mutableListOf<AssistStructure.ViewNode>()
        val domains = linkedSetOf<String>()
        val webView = BooleanArray(1)
        for (i in 0 until structure.windowNodeCount) {
            val window = structure.getWindowNodeAt(i)
            // Menus, spinners and other pop-ups aren't forms; filling over them is just noise.
            if (window.title?.toString()?.startsWith(POPUP_WINDOW_TITLE) == true) continue
            collect(window.rootViewNode, nodes, domains, webView)
        }

        val fields = mutableListOf<FormField>()
        val plain = mutableListOf<Pair<Int, AssistStructure.ViewNode>>()
        nodes.forEachIndexed { index, node ->
            val id = node.autofillId ?: return@forEachIndexed
            val info = node.toInfo()
            val kind = FieldClassifier.classify(info)
            if (kind != null) {
                fields += FormField(id, kind, node.isFocused, node.autofillValue?.takeIf { it.isText }?.textValue?.toString())
            } else if (FieldClassifier.isPlainText(info)) {
                plain += index to node
            }
        }
        // A login form with no field marked as the username: the text field right before the
        // first password is the username (as on most sign-in pages).
        if (fields.none { it.kind == FieldKind.USERNAME }) {
            val firstPassword = fields.firstOrNull { it.kind == FieldKind.PASSWORD || it.kind == FieldKind.NEW_PASSWORD }
            val passwordIndex = firstPassword?.let { p -> nodes.indexOfFirst { it.autofillId == p.id } } ?: -1
            plain.lastOrNull { (index, _) -> index < passwordIndex }?.let { (_, node) ->
                fields.add(0, FormField(node.autofillId!!, FieldKind.USERNAME, node.isFocused, node.autofillValue?.takeIf { it.isText }?.textValue?.toString()))
            }
        }
        val pkg = structure.activityComponent?.packageName.orEmpty()
        val focused = nodes.firstOrNull { it.isFocused }?.autofillId
        return ParsedForm(pkg, domains, fields.distinctBy { it.id }, focused, inWebView = webView[0])
    }

    private const val POPUP_WINDOW_TITLE = "PopupWindow:"

    private fun collect(node: AssistStructure.ViewNode, out: MutableList<AssistStructure.ViewNode>, domains: MutableSet<String>, webView: BooleanArray) {
        node.webDomain?.takeIf { it.isNotBlank() }?.let { domains += it.lowercase() }
        if (node.className?.contains("webview", ignoreCase = true) == true) webView[0] = true
        if (node.visibility == View.VISIBLE && node.autofillType == View.AUTOFILL_TYPE_TEXT && node.isEnabled) out += node
        for (i in 0 until node.childCount) collect(node.getChildAt(i), out, domains, webView)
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
