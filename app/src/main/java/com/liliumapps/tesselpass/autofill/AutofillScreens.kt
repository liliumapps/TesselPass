package com.liliumapps.tesselpass.autofill

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.liliumapps.tesselpass.R
import com.liliumapps.tesselpass.ui.screens.item.ItemTitleHeader
import com.liliumapps.tesselpass.ui.design.QpEditRow
import androidx.compose.ui.text.input.ImeAction
import androidx.core.graphics.drawable.toBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.Image
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.liliumapps.tesselpass.domain.FieldReferences
import com.liliumapps.tesselpass.domain.ItemType
import com.liliumapps.tesselpass.domain.VaultItem
import com.liliumapps.tesselpass.ui.design.BadgeTone
import com.liliumapps.tesselpass.ui.design.EmptyState
import com.liliumapps.tesselpass.ui.design.InfoNote
import com.liliumapps.tesselpass.ui.design.LeadingIcon
import com.liliumapps.tesselpass.ui.design.ItemMark
import com.liliumapps.tesselpass.ui.design.PageColumn
import com.liliumapps.tesselpass.ui.design.PrimaryButton
import com.liliumapps.tesselpass.ui.design.QpGroup
import com.liliumapps.tesselpass.ui.design.QpRow
import com.liliumapps.tesselpass.ui.design.QpSwitchRow
import com.liliumapps.tesselpass.ui.design.QpTextField
import com.liliumapps.tesselpass.ui.design.SearchBox
import com.liliumapps.tesselpass.ui.design.QpTopBar
import com.liliumapps.tesselpass.ui.design.SecondaryButton
import com.liliumapps.tesselpass.ui.design.SectionHeader
import com.liliumapps.tesselpass.ui.theme.ext

/** Who is asking: the website (from a trusted browser), or the app with its icon, name and package. */
@Composable
private fun AskerRow(target: FillTarget, appLabel: String?) {
    val context = LocalContext.current
    val pkg = target.form.packageName
    val icon = remember(pkg) {
        runCatching { context.packageManager.getApplicationIcon(pkg).toBitmap(96, 96).asImageBitmap() }.getOrNull()
    }
    QpGroup {
        item {
            QpRow(
                title = target.trustedDomain ?: appLabel ?: pkg,
                subtitle = when {
                    target.trustedDomain != null -> if (appLabel != null) stringResource(R.string.autofill_asker_website_in, appLabel) else stringResource(R.string.autofill_asker_website_in_browser)
                    appLabel != null -> pkg
                    else -> stringResource(R.string.autofill_asker_app)
                },
                leading = {
                    if (target.trustedDomain == null && icon != null) {
                        Image(icon, contentDescription = null, modifier = Modifier.size(34.dp).clip(RoundedCornerShape(9.dp)))
                    } else {
                        LeadingIcon(if (target.trustedDomain != null) Icons.Filled.Language else Icons.Filled.Apps)
                    }
                },
            )
        }
    }
}

/** How the app or site is named in short labels: the domain, the app's name, else "this app". */
@Composable
private fun shortName(target: FillTarget, appLabel: String?): String = target.trustedDomain ?: appLabel ?: stringResource(R.string.autofill_this_app)

/**
 * Pick any login (or card) to fill. Picking can also remember the app or website for that
 * login, so it's suggested directly next time.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PickScreen(
    viewModel: AutofillViewModel,
    target: FillTarget,
    appLabel: String?,
    /** Logins that already fit this app or site, shown first. */
    suggested: List<VaultItem>,
    canRemember: Boolean = true,
    onPick: (VaultItem, remember: Boolean) -> Unit,
    onBlock: () -> Unit,
    onCancel: () -> Unit,
) {
    val items by viewModel.items.collectAsStateWithLifecycle()
    var query by rememberSaveable { mutableStateOf("") }
    var remember by rememberSaveable { mutableStateOf(true) }
    val form = target.form
    val q = query.trim().lowercase()
    fun VaultItem.matchesQuery() = q.isEmpty() || title.lowercase().contains(q) || subtitle.lowercase().contains(q) || allUrls.any { u -> u.lowercase().contains(q) }
    val suggestedIds = remember(suggested) { suggested.map { it.id }.toSet() }
    val top = remember(suggested, q) { suggested.filter { it.matchesQuery() } }
    val rest = remember(items, suggestedIds, q) {
        items.asSequence()
            .filter { !it.deleted && it.id !in suggestedIds }
            .filter { (form.hasLogin && it.type != ItemType.CARD && it.type != ItemType.NOTE) || (form.hasCard && it.type == ItemType.CARD) }
            .filter { it.matchesQuery() }
            .sortedBy { it.title.lowercase() }
            .toList()
    }
    val forLabel = shortName(target, appLabel)
    // A WebView in an app that isn't a trusted browser can claim any website.
    val unverifiedSite = !target.trustedBrowser && form.webDomain != null

    Scaffold(
        containerColor = MaterialTheme.ext.appBackground,
        topBar = { QpTopBar(title = stringResource(R.string.autofill_pick_title), onBack = onCancel) },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize().imePadding()) {
            Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                AskerRow(target, appLabel)
                if (unverifiedSite) {
                    InfoNote(
                        stringResource(R.string.autofill_pick_unverified_site, appLabel ?: form.packageName, form.webDomain.orEmpty()),
                        icon = Icons.Filled.Warning,
                        tone = BadgeTone.Warn,
                    )
                }
                SearchBox(query = query, onQuery = { query = it }, placeholder = stringResource(R.string.autofill_pick_search))
            }
            if (top.isEmpty() && rest.isEmpty()) {
                EmptyState(
                    Icons.Filled.Search,
                    stringResource(if (query.isBlank()) R.string.autofill_pick_empty else R.string.autofill_pick_no_matches),
                    stringResource(R.string.autofill_pick_empty_hint),
                )
            } else {
                LazyColumn(Modifier.weight(1f), contentPadding = androidx.compose.foundation.layout.PaddingValues(start = 16.dp, end = 16.dp, bottom = 16.dp)) {
                    if (top.isNotEmpty()) {
                        item(key = "h-suggested") { SectionHeader(stringResource(R.string.autofill_pick_suggested_for, forLabel)) }
                        item(key = "g-suggested") {
                            QpGroup {
                                top.forEach { entry -> item { PickRow(entry) { onPick(entry, false) } } }
                            }
                        }
                    }
                    if (rest.isNotEmpty()) {
                        item(key = "h-rest") { SectionHeader(stringResource(if (top.isEmpty()) R.string.autofill_pick_a_login else R.string.autofill_pick_other_logins)) }
                        item(key = "g-rest") {
                            QpGroup {
                                rest.forEach { entry -> item { PickRow(entry) { onPick(entry, canRemember && remember) } } }
                            }
                        }
                    }
                }
            }
            if (rest.isNotEmpty() && canRemember) {
                // Picking from the other logins can link that login to this app or site.
                QpGroup(Modifier.padding(horizontal = 16.dp).padding(top = 4.dp)) {
                    item { QpSwitchRow(title = stringResource(R.string.autofill_pick_remember), checked = remember, onCheckedChange = { remember = it }) }
                }
            }
            TextButton(onClick = onBlock, modifier = Modifier.padding(horizontal = 8.dp).navigationBarsPadding()) {
                Text(stringResource(R.string.autofill_pick_never_offer, shortName(target, appLabel)), color = MaterialTheme.ext.textMed)
            }
        }
    }
}

@Composable
private fun PickRow(item: VaultItem, onClick: () -> Unit) {
    QpRow(
        title = item.title.ifBlank { stringResource(R.string.autofill_untitled) },
        subtitle = item.subtitle,
        leading = { ItemMark(item) },
        onClick = onClick,
    )
}

/**
 * Confirm saving a login Android caught on submit: update the matching login's password, or
 * save a new one, linked to the app or website it was typed into.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SaveScreen(
    viewModel: AutofillViewModel,
    saveToken: String? = null,
    appLabel: (String) -> String?,
    signatureOf: (String) -> String?,
    isBrowser: (String) -> Boolean = { false },
    onDone: () -> Unit,
    onCancel: () -> Unit,
) {
    val pending = remember(saveToken) { viewModel.handoff.peek(saveToken) }
    if (pending == null) {
        LaunchedEffect(Unit) { onCancel() }
        return
    }
    val items by viewModel.items.collectAsStateWithLifecycle()
    val label = appLabel(pending.packageName)
    val form = ParsedForm(pending.packageName, setOfNotNull(pending.webDomain), listOf(), null)
    val target = FillTarget(form, trustedBrowser = pending.webDomain != null)
    val signature = remember(pending.packageName, pending.signature) { pending.signature ?: signatureOf(pending.packageName) }
    // Logins already linked to this site or app, matched like a fill would.
    val linked = remember(items, target, signature) {
        AutofillResponses.linkedLogins(items, target, signature)
    }
    val cleanPendingUser = pending.username.trim()
    val sameUser = if (cleanPendingUser.isNotEmpty()) {
        linked.firstOrNull { FieldReferences.resolvePlain(it.fields["username"].orEmpty(), it, items).trim().equals(cleanPendingUser, ignoreCase = true) }
    } else {
        null
    }
    val unchanged = sameUser != null && FieldReferences.resolve(sameUser.fields["password"].orEmpty(), sameUser, items) == pending.password

    var title by rememberSaveable { mutableStateOf(pending.webDomain?.removePrefix("www.") ?: label ?: pending.packageName) }
    var username by rememberSaveable { mutableStateOf(pending.username) }
    var password by remember { mutableStateOf(pending.password) }
    var asNew by rememberSaveable { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }

    if (unchanged) {
        // Signed in with the saved password: nothing to save.
        LaunchedEffect(Unit) { viewModel.handoff.remove(saveToken); onDone() }
        return
    }

    val updating = sameUser != null && !asNew
    val browserPkg = remember(pending.packageName) { isBrowser(pending.packageName) }
    val save = {
        if (!saving && password.isNotEmpty() && (updating || title.isNotBlank())) {
            saving = true
            val onErr = { saving = false; onCancel() }
            if (updating) {
                viewModel.save(pending, saveToken, sameUser!!.title, username, password, existing = sameUser, signature = signature, isBrowser = browserPkg, done = onDone, onError = onErr)
            } else {
                viewModel.save(pending, saveToken, title, username, password, existing = null, signature = signature, isBrowser = browserPkg, done = onDone, onError = onErr)
            }
        }
    }
    Scaffold(
        containerColor = MaterialTheme.ext.appBackground,
        topBar = {
            QpTopBar(title = stringResource(if (updating) R.string.autofill_save_title_update else R.string.autofill_save_title_new), onBack = onCancel) {
                TextButton(onClick = save, enabled = !saving && password.isNotEmpty() && (updating || title.isNotBlank())) { Text(stringResource(R.string.action_save)) }
            }
        },
    ) { padding ->
        PageColumn(Modifier.padding(padding).imePadding().verticalScroll(rememberScrollState())) {
            AskerRow(target, label)
            if (updating) {
                InfoNote(
                    stringResource(R.string.autofill_save_update_note, sameUser!!.title),
                    modifier = Modifier.padding(top = 12.dp),
                )
            }
            // The same layout as the item editor: the name up top, then the fields in one card.
            ItemTitleHeader(
                title = if (updating) sameUser!!.title else title,
                type = ItemType.LOGIN,
                canChangeType = false,
                titleError = false,
                onTitle = { if (!updating) title = it },
                onType = {},
            )
            QpGroup {
                item { QpEditRow(label = stringResource(R.string.field_login_username), value = username, onValueChange = { username = it }, placeholder = stringResource(R.string.autofill_save_username_placeholder)) }
                item { QpEditRow(label = stringResource(R.string.field_login_password), value = password, onValueChange = { password = it }, secret = true, imeAction = ImeAction.Done, onImeAction = { save() }) }
            }
            Spacer(Modifier.height(12.dp))
            if (updating) {
                TextButton(onClick = { asNew = true }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.autofill_save_as_new)) }
            }
            TextButton(onClick = onCancel, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.action_not_now)) }
            TextButton(onClick = { viewModel.block(pending.webDomain ?: pending.packageName) { viewModel.handoff.remove(saveToken); onDone() } }, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.autofill_save_never, shortName(target, label)), color = MaterialTheme.ext.textMed)
            }
        }
    }
}
