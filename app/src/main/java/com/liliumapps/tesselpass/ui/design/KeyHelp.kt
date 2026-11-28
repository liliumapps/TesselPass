package com.liliumapps.tesselpass.ui.design

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.liliumapps.tesselpass.R
import com.liliumapps.tesselpass.security.yubikey.YubiKeySession
import com.liliumapps.tesselpass.ui.theme.ext

/** The parts of a vault's key that have a help page: what they are, who they're for, what losing one means. */
enum class KeyHelp(@param:StringRes val title: Int, @param:StringRes val about: Int) {
    KEY_FILE(R.string.key_file_help_title, R.string.key_file_help_about),
    YUBIKEY(R.string.yubikey_help_title, R.string.yubikey_help_about),
}

/**
 * What a place with the key file and YubiKey choices shows: the choices, or one of their inner pages
 * in their place, with a back arrow ([KeyPageContent]). The ⓘ help and "Test key" open there, not
 * in a dialog of their own.
 */
enum class KeyPage { CHOICES, TEST, KEY_FILE_HELP, YUBIKEY_HELP }

/**
 * An inner [KeyPage] (not [KeyPage.CHOICES]): the key file's or the YubiKey's help, or "Test key",
 * under a back arrow ([onBack]) to the choices. For "Test key", a [YubiKeyListener] must be active.
 */
@Composable
fun KeyPageContent(page: KeyPage, session: YubiKeySession, onBack: () -> Unit) {
    when (page) {
        KeyPage.CHOICES -> Unit
        KeyPage.TEST -> YubiKeyTestPage(session, onBack = onBack)
        KeyPage.KEY_FILE_HELP, KeyPage.YUBIKEY_HELP -> Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            val help = if (page == KeyPage.KEY_FILE_HELP) KeyHelp.KEY_FILE else KeyHelp.YUBIKEY
            SheetPageHeader(stringResource(help.title), onBack = onBack)
            KeyHelpContent(help)
        }
    }
}

/** The ⓘ button beside "Key file" or "YubiKey" that opens its help. */
@Composable
fun KeyHelpButton(help: KeyHelp, onClick: () -> Unit) {
    IconButton(onClick = onClick) {
        Icon(Icons.Outlined.Info, contentDescription = stringResource(help.about), tint = MaterialTheme.ext.textMed)
    }
}

/**
 * An inner [KeyPage] (help or "Test key") in its own bottom sheet, for a full screen such as setup,
 * so the screen's choices stay where they are underneath. Sheets show the page in place instead.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun KeyPageSheet(page: KeyPage, session: YubiKeySession, onDismiss: () -> Unit) {
    when (page) {
        KeyPage.CHOICES -> Unit
        KeyPage.KEY_FILE_HELP -> KeyHelpSheet(KeyHelp.KEY_FILE, onDismiss)
        KeyPage.YUBIKEY_HELP -> KeyHelpSheet(KeyHelp.YUBIKEY, onDismiss)
        KeyPage.TEST -> QpModalSheet(onDismiss = onDismiss) {
            Column(Modifier.padding(horizontal = 16.dp).navigationBarsPadding().padding(bottom = 16.dp).verticalScroll(rememberScrollState())) {
                YubiKeyTestPage(session, onBack = onDismiss)
            }
        }
    }
}

/** [KeyHelpContent] in its own bottom sheet, for a screen. A sheet shows it in place instead, under a [SheetPageHeader]. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun KeyHelpSheet(help: KeyHelp, onDismiss: () -> Unit) {
    QpModalSheet(onDismiss = onDismiss) {
        Column(Modifier.padding(horizontal = 16.dp).navigationBarsPadding().padding(bottom = 16.dp).verticalScroll(rememberScrollState())) {
            KeyHelpContent(help, showTitle = true)
        }
    }
}

/** The top of an inner page of a sheet: a back arrow to the sheet's main page, and the page's title. */
@Composable
fun SheetPageHeader(title: String, onBack: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onBack) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.action_back))
        }
        Spacer(Modifier.width(4.dp))
        Text(title, style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.ext.textHigh)
    }
}

/**
 * Plain words about a key file or a YubiKey, with a small moving picture: what it is, that it's
 * optional, a fair warning about losing it, and how to be ready. The YubiKey's page also says
 * which keys work and how to set one up. [showTitle] when the page has no [SheetPageHeader].
 */
@Composable
fun KeyHelpContent(help: KeyHelp, modifier: Modifier = Modifier, showTitle: Boolean = false) {
    val keyFile = help == KeyHelp.KEY_FILE
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val art = Modifier.align(Alignment.CenterHorizontally).padding(vertical = 8.dp).size(width = 180.dp, height = 108.dp)
        if (keyFile) KeyFileIllustration(art) else YubiKeyIllustration(art)
        if (showTitle) {
            Text(stringResource(help.title), style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.ext.textHigh, modifier = Modifier.padding(horizontal = 6.dp))
        }
        HelpText(stringResource(if (keyFile) R.string.key_file_help_what else R.string.yubikey_help_what), strong = true)

        HelpHeading(R.string.key_help_who_title)
        HelpText(stringResource(if (keyFile) R.string.key_file_help_who else R.string.key_help_who))

        HelpHeading(R.string.key_help_lost_title)
        InfoNote(stringResource(if (keyFile) R.string.key_file_help_lost else R.string.yubikey_help_lost), tone = BadgeTone.Warn)

        HelpHeading(R.string.key_help_ready_title)
        val ready = if (keyFile) {
            listOf(R.string.key_file_help_copy, R.string.key_file_help_apart, R.string.key_file_help_phone, R.string.key_file_help_backups, R.string.key_file_help_remove)
        } else {
            listOf(R.string.yubikey_help_backup_key, R.string.yubikey_help_secret, R.string.yubikey_help_backups, R.string.yubikey_help_remove)
        }
        ready.forEach { Bullet(stringResource(it)) }

        if (!keyFile) {
            HelpHeading(R.string.yubikey_help_which_title)
            HelpText(stringResource(R.string.yubikey_help_which))
            HelpText(stringResource(R.string.yubikey_setup_help))
            Spacer(Modifier.height(4.dp))
            YubiKeySetupSteps()
        }
    }
}

@Composable
private fun HelpHeading(@StringRes text: Int) {
    Text(
        stringResource(text),
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.ext.textHigh,
        modifier = Modifier.padding(start = 6.dp, end = 6.dp, top = 10.dp),
    )
}

@Composable
private fun HelpText(text: String, strong: Boolean = false) {
    Text(
        text,
        style = if (strong) MaterialTheme.typography.bodyLarge else MaterialTheme.typography.bodyMedium,
        color = if (strong) MaterialTheme.ext.textHigh else MaterialTheme.ext.textMed,
        modifier = Modifier.padding(horizontal = 6.dp),
    )
}

@Composable
private fun Bullet(text: String) {
    Row(Modifier.padding(horizontal = 6.dp)) {
        Text("•", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary, modifier = Modifier.width(16.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.ext.textMed)
    }
}
