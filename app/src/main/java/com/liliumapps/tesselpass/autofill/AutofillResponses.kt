package com.liliumapps.tesselpass.autofill

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.service.autofill.Dataset
import android.service.autofill.Field
import android.service.autofill.FillResponse
import android.service.autofill.InlinePresentation
import android.service.autofill.Presentations
import android.service.autofill.SaveInfo
import android.view.autofill.AutofillId
import android.view.autofill.AutofillValue
import android.view.inputmethod.InlineSuggestionsRequest
import android.widget.RemoteViews
import android.widget.inline.InlinePresentationSpec
import androidx.annotation.DrawableRes
import androidx.annotation.RequiresApi
import androidx.autofill.inline.UiVersions
import androidx.autofill.inline.v1.InlineSuggestionUi
import com.liliumapps.tesselpass.MainActivity
import com.liliumapps.tesselpass.R
import com.liliumapps.tesselpass.domain.ItemType
import com.liliumapps.tesselpass.domain.VaultItem
import com.liliumapps.tesselpass.security.Totp

/** Who is asking for a fill, and how far their claimed website can be trusted. */
data class FillTarget(val form: ParsedForm, val trustedBrowser: Boolean) {
    /** The website to match, only when the browser reporting it is trusted. */
    val trustedDomain: String? get() = if (trustedBrowser) form.webDomain else null
    val label: String get() = trustedDomain ?: form.packageName
}

/**
 * Builds what the Autofill Framework shows: one dataset per matching item, a locked or search
 * entry that opens [AutofillActivity], keyboard (inline) suggestions where the keyboard supports
 * them, and save info so Android offers to save new logins.
 */
class AutofillResponses(private val context: Context) {

    /** Keyboard suggestion slots offered by the keyboard, or null when it offers none. */
    class Inline(val request: InlineSuggestionsRequest?) {
        private var used = 0

        /**
         * The next slot's spec. Ordinary suggestions leave the last slot free for the Search or
         * Unlock chip ([last]), so it's never pushed off the keyboard. Chips are never pinned:
         * some keyboards (Gboard among them) don't draw a pinned chip, and while a keyboard
         * takes inline suggestions Android shows no drop-down, so the user would see nothing.
         */
        fun next(last: Boolean = false, build: (InlinePresentationSpec) -> InlinePresentation?): InlinePresentation? {
            val request = request ?: return null
            val specs = request.inlinePresentationSpecs
            val limit = if (last) request.maxSuggestionCount else request.maxSuggestionCount - 1
            if (specs.isEmpty() || used >= limit) return null
            val spec = specs[minOf(used, specs.size - 1)]
            return build(spec)?.also { used++ }
        }
    }

    /**
     * Logins (or cards, for a card form) that fit the target, best first. An app link only counts
     * when the app's signing certificate matches the one recorded with the link (if recorded).
     */
    fun candidates(items: List<VaultItem>, target: FillTarget, cards: Boolean, appSignature: () -> String?): List<VaultItem> {
        val form = target.form
        val signature by lazy(appSignature)
        val logins = if (!form.hasLogin) emptyList() else items.asSequence()
            .filter { !it.deleted && it.type.fillsLogin() && (!it.fields["password"].isNullOrEmpty() || !it.fields["username"].isNullOrEmpty()) }
            .mapNotNull { item -> strengthFor(item, target, signature)?.let { item to it } }
            .sortedWith(compareByDescending<Pair<VaultItem, AutofillMatcher.Strength>> { it.second }.thenByDescending { it.first.updatedAt })
            .map { it.first }
            .toList()
        val cardItems = if (cards && form.hasCard) items.filter { !it.deleted && it.type == ItemType.CARD && !it.fields["number"].isNullOrBlank() } else emptyList()
        return logins + cardItems
    }

    private fun strengthFor(item: VaultItem, target: FillTarget, signature: String?): AutofillMatcher.Strength? {
        val domain = target.trustedDomain
        if (domain != null) {
            return AutofillMatcher.bestStrength(
                item.allUrls,
                null,
                target.form.packageName,
                setOf(domain),
                trustedWebClient = true,
                pageScheme = target.form.webScheme,
            )
        }
        val pkg = target.form.packageName
        if (pkg !in AppLinks.appIds(item)) return null
        val recorded = AppLinks.recordedSignature(item, pkg)
        return if (recorded == null || recorded.equals(signature, ignoreCase = true)) AutofillMatcher.Strength.APP else null
    }

    /**
     * A dataset that fills [item] into the form; null when nothing on the form fits it.
     *
     * With [viaScreen], a login that has a one-time code but no code field on this screen is
     * filled through that screen instead if [copyOtp], which also copies the code for the next
     * screen. So is a counter-based code: each one works once, so the counter has to move on
     * when it's really picked. The values then stay out of this response until that pick.
     */
    fun dataset(
        item: VaultItem,
        form: ParsedForm,
        inline: Inline,
        fillOtp: Boolean,
        now: Long,
        copyOtp: Boolean = false,
        viaScreen: ((VaultItem) -> PendingIntent)? = null,
        allItems: List<VaultItem> = emptyList(),
    ): Dataset? {
        val values = valuesFor(item, form, fillOtp, now, allItems)
        if (values.isEmpty()) return null
        val fillsCode = form.first(FieldKind.OTP) != null
        val needsScreen = viaScreen != null && item.type != ItemType.CARD && item.hasTotp &&
            if (fillsCode) fillOtp && item.isHotp else copyOtp
        val resolvedUser = item.fields["username"]?.let { com.liliumapps.tesselpass.domain.FieldReferences.resolvePlain(it, item, allItems, now) }
        val subtitle = when (item.type) {
            ItemType.CARD -> item.fields["number"]?.filter(Char::isDigit)?.takeLast(4)?.let { context.getString(R.string.autofill_card_ending, it) } ?: context.getString(R.string.type_card)
            else -> resolvedUser?.takeIf { it.isNotBlank() } ?: item.subtitle.ifBlank { context.getString(R.string.type_login) }
        }
        val title = item.title.ifBlank { context.getString(R.string.autofill_untitled) }
        val presentation = presentation(title, subtitle, R.drawable.ic_autofill_key)
        val inlinePresentation = inline.next { spec -> inlinePresentation(spec, title, subtitle, R.drawable.ic_autofill_key) }
        val builder = newDataset(presentation, inlinePresentation)
        if (needsScreen) {
            values.forEach { (id, _) -> setValue(builder, id, null) }
            builder.setAuthentication(viaScreen!!(item).intentSender)
        } else {
            values.forEach { (id, value) -> setValue(builder, id, value) }
        }
        return builder.build()
    }

    /** An entry that needs Tessel Pass first (to unlock, or to search): it opens [intent] and fills from its result. */
    fun authDataset(form: ParsedForm, intent: PendingIntent, title: String, subtitle: String, @DrawableRes icon: Int, inline: Inline): Dataset {
        val presentation = presentation(title, subtitle, icon)
        val inlinePresentation = inline.next(last = true) { spec -> inlinePresentation(spec, title, null, icon) }
        val builder = newDataset(presentation, inlinePresentation)
        form.allIds.forEach { setValue(builder, it, null) }
        builder.setAuthentication(intent.intentSender)
        return builder.build()
    }

    /** A strong new password for sign-up and change-password forms. */
    fun generatedPasswordDataset(form: ParsedForm, password: String, inline: Inline): Dataset? {
        val ids = form.idsOf(FieldKind.NEW_PASSWORD).ifEmpty { return null }
        val presentation = presentation(context.getString(R.string.autofill_generated_title), context.getString(R.string.autofill_generated_subtitle), R.drawable.ic_autofill_key)
        val inlinePresentation = inline.next { spec -> inlinePresentation(spec, context.getString(R.string.autofill_generated_inline), null, R.drawable.ic_autofill_key) }
        val builder = newDataset(presentation, inlinePresentation)
        ids.forEach { setValue(builder, it, password) }
        return builder.build()
    }

    /** Asks Android to offer saving when the user submits a login form. */
    fun saveInfo(form: ParsedForm): SaveInfo? {
        val passwords = form.idsOf(FieldKind.PASSWORD, FieldKind.NEW_PASSWORD)
        if (passwords.isEmpty()) return null
        val usernames = form.idsOf(FieldKind.USERNAME)
        val type = SaveInfo.SAVE_DATA_TYPE_PASSWORD or if (usernames.isNotEmpty()) SaveInfo.SAVE_DATA_TYPE_USERNAME else 0
        return SaveInfo.Builder(type, passwords.toTypedArray())
            .apply { if (usernames.isNotEmpty()) setOptionalIds(usernames.toTypedArray()) }
            // Many apps keep the screen after signing in; save once all login fields are gone.
            .setFlags(SaveInfo.FLAG_SAVE_ON_ALL_VIEWS_INVISIBLE)
            .build()
    }

    /**
     * The fill sheet (Android 13+): when the app supports it and logins match, focusing a login
     * field opens a bottom sheet with the suggestions instead of a dropdown.
     */
    fun enableFillDialog(builder: FillResponse.Builder, form: ParsedForm, header: RemoteViews) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val triggers = form.idsOf(FieldKind.USERNAME, FieldKind.PASSWORD).ifEmpty { return }
        builder.setDialogHeader(header)
        builder.setFillDialogTriggerIds(*triggers.toTypedArray())
    }

    // ---- Values ----------------------------------------------------------------------

    private fun valuesFor(
        item: VaultItem,
        form: ParsedForm,
        fillOtp: Boolean,
        now: Long,
        allItems: List<VaultItem> = emptyList(),
    ): List<Pair<AutofillId, String>> = buildList {
        fun resolve(raw: String?): String? = raw?.let { com.liliumapps.tesselpass.domain.FieldReferences.resolve(it, item, allItems, now) }
        // Fields shown in the clear never get a password or code a reference leads to.
        fun plain(raw: String?): String? = raw?.let { com.liliumapps.tesselpass.domain.FieldReferences.resolvePlain(it, item, allItems, now) }
        val activeDomain = form.webDomain
        val activeScheme = form.webScheme
        form.fields.forEach { field ->
            // Defense-in-depth: never fill a field belonging to a different origin than the active form.
            if (field.webDomain != activeDomain || (activeDomain != null && field.webScheme != activeScheme)) return@forEach
            val value = when (field.kind) {
                FieldKind.USERNAME -> plain(item.fields["username"])
                FieldKind.PASSWORD -> resolve(item.fields["password"])
                FieldKind.NEW_PASSWORD -> null
                FieldKind.OTP -> if (fillOtp && item.hasTotp) runCatching { Totp.generate(totpConfig(item), now) }.getOrNull() else null
                FieldKind.CARD_NUMBER -> resolve(item.fields["number"])?.filter(Char::isDigit)
                FieldKind.CARD_HOLDER -> plain(item.fields["cardholder"])
                FieldKind.CARD_CVC -> resolve(item.fields["cvv"])
                FieldKind.CARD_EXPIRY -> plain(item.fields["expiry"])
                FieldKind.CARD_EXPIRY_MONTH -> plain(item.fields["expiry"])?.substringBefore('/')?.trim()
                FieldKind.CARD_EXPIRY_YEAR -> plain(item.fields["expiry"])?.substringAfter('/', "")?.trim()?.let { if (it.length == 2) "20$it" else it }
            }
            val fits = if (item.type == ItemType.CARD) field.kind.isCard else field.kind.isLogin
            if (fits && !value.isNullOrEmpty()) add(field.id to value)
        }
    }

    fun totpConfig(item: VaultItem) = Totp.Config(
        secretBase32 = item.totpSecret.orEmpty(),
        digits = item.totpDigits,
        periodSeconds = item.totpPeriod,
        algorithm = item.totpAlgorithm,
        steam = item.totpSteam,
        counter = item.totpCounter,
    )

    // ---- Presentations ---------------------------------------------------------------

    /** The line above the suggestions naming who is asking, so a lookalike site stands out. */
    fun header(target: FillTarget, appLabel: String?): RemoteViews =
        presentation(
            title = "Tessel Pass", // l10n-ok: brand name
            subtitle = target.trustedDomain?.let { context.getString(R.string.autofill_header_for, it) }
                ?: context.getString(
                    if (target.form.inWebView) R.string.autofill_header_for_web_page else R.string.autofill_header_for,
                    appLabel ?: target.form.packageName,
                ),
            icon = R.drawable.ic_autofill_key,
        )

    fun presentation(title: String, subtitle: String, @DrawableRes icon: Int): RemoteViews =
        RemoteViews(context.packageName, R.layout.autofill_item).apply {
            setTextViewText(R.id.autofill_title, title)
            setTextViewText(R.id.autofill_subtitle, subtitle)
            setImageViewResource(R.id.autofill_icon, icon)
        }

    // InlineSuggestionUi's content is only usable through its slice; androidx.autofill marks the
    // getter restricted by mistake (Google's autofill sample does the same).
    @SuppressLint("RestrictedApi")
    private fun inlinePresentation(spec: InlinePresentationSpec, title: String, subtitle: String?, @DrawableRes icon: Int): InlinePresentation? {
        if (!UiVersions.getVersions(spec.style).contains(UiVersions.INLINE_UI_VERSION_1)) return null
        val content = InlineSuggestionUi.newContentBuilder(attribution())
            .setTitle(title)
            .apply { if (!subtitle.isNullOrBlank()) setSubtitle(subtitle) }
            .setStartIcon(Icon.createWithResource(context, icon))
            .build()
        return InlinePresentation(content.slice, spec, false)
    }

    /** Long-pressing a keyboard suggestion opens Tessel Pass. */
    private fun attribution(): PendingIntent = PendingIntent.getActivity(
        context,
        REQUEST_ATTRIBUTION,
        Intent(context, MainActivity::class.java),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    /**
     * A dataset shown as [menu] in the drop-down, as [inline] on the keyboard and, on Android 13+,
     * as [menu] in the fill bottom sheet too.
     */
    @Suppress("DEPRECATION")
    private fun newDataset(menu: RemoteViews, inline: InlinePresentation?): Dataset.Builder =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Dataset.Builder(presentations(menu, inline))
        } else {
            Dataset.Builder(menu).apply {
                if (inline != null) setInlinePresentation(inline)
            }
        }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private fun presentations(menu: RemoteViews, inline: InlinePresentation?): Presentations =
        Presentations.Builder()
            .setMenuPresentation(menu)
            .setDialogPresentation(menu)
            .apply { inline?.let(::setInlinePresentation) }
            .build()

    /** Sets [id]'s value; a null value means "filled after authentication". */
    @Suppress("DEPRECATION")
    private fun setValue(builder: Dataset.Builder, id: AutofillId, value: String?) {
        val autofillValue = value?.let(AutofillValue::forText)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            builder.setField(id, autofillValue?.let { Field.Builder().setValue(it).build() })
        } else {
            builder.setValue(id, autofillValue)
        }
    }

    private fun ItemType.fillsLogin(): Boolean = this != ItemType.CARD && this != ItemType.NOTE

    companion object {
        private const val REQUEST_ATTRIBUTION = 9_100

        /** Logins already linked to the target's website or app (certificate checked), best match first. */
        fun linkedLogins(items: List<VaultItem>, target: FillTarget, signature: String?): List<VaultItem> =
            items.asSequence()
                .filter { !it.deleted && it.type == ItemType.LOGIN }
                .mapNotNull { item ->
                    val domain = target.trustedDomain
                    val strength = if (domain != null) {
                        AutofillMatcher.bestStrength(
                            item.allUrls,
                            null,
                            target.form.packageName,
                            setOf(domain),
                            trustedWebClient = true,
                            pageScheme = target.form.webScheme,
                        )
                    } else {
                        val matchesApp = target.form.packageName in AppLinks.appIds(item) &&
                            AppLinks.recordedSignature(item, target.form.packageName).let { it == null || it.equals(signature, ignoreCase = true) }
                        if (matchesApp) AutofillMatcher.Strength.APP else null
                    }
                    strength?.let { item to it }
                }
                .sortedWith(compareByDescending<Pair<VaultItem, AutofillMatcher.Strength>> { it.second }.thenByDescending { it.first.updatedAt })
                .map { it.first }
                .toList()
    }
}
