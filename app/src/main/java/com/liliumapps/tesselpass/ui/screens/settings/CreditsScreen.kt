package com.liliumapps.tesselpass.ui.screens.settings

import android.content.ActivityNotFoundException
import android.content.Intent
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.core.net.toUri
import com.liliumapps.tesselpass.R
import com.liliumapps.tesselpass.ui.design.PageColumn
import com.liliumapps.tesselpass.ui.design.QpGroup
import com.liliumapps.tesselpass.ui.design.QpRow
import com.liliumapps.tesselpass.ui.design.QpTopBar
import com.liliumapps.tesselpass.ui.theme.ext

private const val SOURCE_REPO_URL = "https://github.com/liliumapps/TesselPass"

/** Tessel Pass's own licence and third-party work it ships with. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CreditsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val credits = listOf(
        "kotpass" to stringResource(R.string.credits_kotpass),
        "zxcvbn4j" to stringResource(R.string.credits_zxcvbn),
        "EFF large wordlist" to "${stringResource(R.string.credits_eff)} · creativecommons.org/licenses/by/3.0/us/",
        "Manrope" to stringResource(R.string.credits_manrope),
        "JetBrains Mono" to stringResource(R.string.credits_jetbrains_mono),
        "Okio" to stringResource(R.string.credits_okio),
        "Public Suffix List" to "${stringResource(R.string.credits_psl)} · publicsuffix.org",
        stringResource(R.string.credits_privileged_browsers) to stringResource(R.string.credits_privileged_browsers_detail),
        "ZXing" to stringResource(R.string.credits_zxing),
        "ML Kit Text Recognition" to stringResource(R.string.credits_mlkit),
        "CameraX" to stringResource(R.string.credits_camerax),
        // Proper names and licence identifiers only: nothing to translate.
        "kotlinx-coroutines, kotlinx-serialization" to "JetBrains · Apache 2.0",
        "AndroidX, Jetpack Compose, Material 3, Hilt, Guava" to "Google · Apache 2.0",
    )
    Scaffold(containerColor = androidx.compose.ui.graphics.Color.Transparent, topBar = { QpTopBar(title = stringResource(R.string.credits_title), onBack = onBack) }) { padding ->
        PageColumn(Modifier.padding(padding).verticalScroll(rememberScrollState())) {
            QpGroup {
                item {
                    QpRow(
                        title = stringResource(R.string.app_name),
                        subtitle = "GNU GPL v3.0 · github.com/liliumapps/TesselPass", // l10n-ok: license & repo URL
                        showChevron = true,
                        onClick = {
                            try {
                                context.startActivity(Intent(Intent.ACTION_VIEW, SOURCE_REPO_URL.toUri()))
                            } catch (_: ActivityNotFoundException) {
                            }
                        },
                    )
                }
            }
            QpGroup(footer = stringResource(R.string.credits_footer)) {
                credits.forEach { (name, detail) -> item { QpRow(title = name, subtitle = detail) } }
            }
        }
    }
}
