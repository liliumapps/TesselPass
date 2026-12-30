package com.liliumapps.tesselpass.ui.screens.codes

import com.liliumapps.tesselpass.util.systemConfirmsCopy
import com.liliumapps.tesselpass.ui.design.sensitiveData
import androidx.compose.foundation.background
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.liliumapps.tesselpass.domain.VaultItem
import com.liliumapps.tesselpass.security.Totp
import com.liliumapps.tesselpass.R
import com.liliumapps.tesselpass.ui.ShowErrors
import com.liliumapps.tesselpass.ui.LocalToast
import androidx.compose.ui.res.stringResource
import com.liliumapps.tesselpass.ui.design.CountdownRing
import com.liliumapps.tesselpass.ui.design.EmptyState
import com.liliumapps.tesselpass.ui.design.ItemMark
import com.liliumapps.tesselpass.ui.design.QpTopBar
import com.liliumapps.tesselpass.ui.screens.home.HomeBarClearance
import com.liliumapps.tesselpass.ui.design.rememberTicker
import com.liliumapps.tesselpass.ui.screens.authenticator.AuthenticatorViewModel
import com.liliumapps.tesselpass.ui.theme.CodeStyle
import com.liliumapps.tesselpass.ui.theme.SecretStyle
import com.liliumapps.tesselpass.ui.theme.ext

fun VaultItem.totpConfig() = Totp.Config(
    secretBase32 = totpSecret.orEmpty(),
    digits = totpDigits,
    periodSeconds = totpPeriod,
    algorithm = totpAlgorithm,
    steam = totpSteam,
    counter = totpCounter,
)

/** "482 913" / "48 29 13 7". */
fun groupCode(code: String): String = when (code.length) {
    6 -> code.substring(0, 3) + " " + code.substring(3)
    8 -> code.substring(0, 4) + " " + code.substring(4)
    else -> code
}

/** Every one-time code in the vault, large and tap-to-copy. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun CodesScreen(
    onItem: (String) -> Unit,
    onSettings: () -> Unit,
    onAddCode: () -> Unit,
    viewModel: AuthenticatorViewModel = hiltViewModel(),
) {
    ShowErrors(viewModel.errors)
    val items by viewModel.totpItems.collectAsStateWithLifecycle()
    val readOnly by viewModel.readOnly.collectAsStateWithLifecycle()
    val toast = LocalToast.current
    val codeCopied = stringResource(R.string.codes_copied)
    val now = rememberTicker()
    val scroll = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    Scaffold(
        modifier = Modifier.nestedScroll(scroll.nestedScrollConnection),
        containerColor = androidx.compose.ui.graphics.Color.Transparent,
        topBar = {
            QpTopBar(title = stringResource(R.string.home_tab_codes), large = true, scrollBehavior = scroll) {
                IconButton(onClick = onSettings) { Icon(Icons.Filled.Settings, contentDescription = stringResource(R.string.vault_settings)) }
            }
        },
    ) { padding ->
        if (items.isEmpty()) {
            EmptyState(
                icon = Icons.Outlined.Timer,
                title = stringResource(R.string.codes_empty_title),
                body = stringResource(R.string.codes_empty_body),
                modifier = Modifier.padding(padding),
                action = if (readOnly) null else ({ TextButton(onClick = onAddCode) { Text(stringResource(R.string.codes_scan_qr)) } }),
            )
            return@Scaffold
        }
        LazyColumn(
            Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = HomeBarClearance),
        ) {
            items(items, key = { it.id }) { item ->
                val config = item.totpConfig()
                val code = Totp.generate(config, now)
                val seconds = Totp.secondsRemaining(config, now)
                Row(
                    Modifier
                        .padding(bottom = 10.dp)
                        .fillMaxWidth()
                        .clip(MaterialTheme.shapes.large)
                        .background(MaterialTheme.ext.card)
                        .combinedClickable(
                            onClick = {
                                viewModel.copyCode(item, code)
                                if (!systemConfirmsCopy) toast(codeCopied)
                            },
                            onLongClick = { onItem(item.id) },
                        )
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ItemMark(item)
                    Spacer(Modifier.width(16.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            listOf(item.title, item.subtitle).filter { it.isNotBlank() }.joinToString(" · "),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.ext.textMed,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(groupCode(code), style = CodeStyle.copy(color = MaterialTheme.ext.textHigh), modifier = Modifier.sensitiveData())
                        if (item.isHotp) {
                            Text(
                                stringResource(R.string.codes_hotp_counter, item.totpCounter ?: 0L),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.ext.textLow,
                            )
                        } else if (seconds <= 5) {
                            val next = Totp.generate(config, now + seconds * 1000L)
                            Text(stringResource(R.string.codes_next, groupCode(next)), style = SecretStyle.copy(color = MaterialTheme.ext.textLow, fontSize = MaterialTheme.typography.bodySmall.fontSize), modifier = Modifier.sensitiveData())
                        }
                    }
                    if (item.isHotp) {
                        if (!readOnly) {
                            IconButton(onClick = { viewModel.advanceHotp(item.id) }) {
                                Icon(Icons.Filled.Refresh, contentDescription = stringResource(R.string.codes_hotp_next), tint = MaterialTheme.colorScheme.primary)
                            }
                        }
                    } else {
                        CountdownRing(fraction = Totp.progress(config, now), secondsLeft = seconds, size = 36.dp)
                    }
                }
            }
            item {
                Text(
                    stringResource(R.string.codes_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.ext.textLow,
                    modifier = Modifier.fillMaxWidth().padding(8.dp),
                )
            }
        }
    }
}
