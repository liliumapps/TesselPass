package com.liliumapps.tesselpass.debugtools

import android.content.ClipData
import android.content.ClipboardManager
import android.nfc.NfcAdapter
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

/**
 * Debug builds only: set up the software YubiKey. Hold this phone (screen on, unlocked) against
 * the back of the phone running Tessel Pass when it asks to tap the YubiKey.
 */
class FakeYubiKeyActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = if (isSystemInDarkTheme()) darkColorScheme() else lightColorScheme()) {
                Surface(Modifier.fillMaxSize()) { EmulatorScreen() }
            }
        }
    }
}

@Composable
private fun EmulatorScreen() {
    val context = LocalContext.current
    val nfc = remember { NfcAdapter.getDefaultAdapter(context) }
    val hce = remember { context.packageManager.hasSystemFeature("android.hardware.nfc.hce") }
    var enabled by remember { mutableStateOf(FakeYubiKey.enabled(context)) }
    var answered by remember { mutableIntStateOf(FakeYubiKey.answered) }
    LaunchedEffect(Unit) { while (true) { answered = FakeYubiKey.answered; delay(500) } }

    Column(
        Modifier.safeDrawingPadding().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text("YubiKey emulator", style = MaterialTheme.typography.headlineSmall)
        Text(
            "Test tool in debug builds only. It answers NFC challenge-response like a YubiKey's slots, " +
                "with the secrets below kept in plain app storage. Use test vaults only.",
            style = MaterialTheme.typography.bodyMedium,
        )
        when {
            nfc == null || !hce -> Text("This phone has no NFC card emulation, so it can't act as a key.", color = MaterialTheme.colorScheme.error)
            !nfc.isEnabled -> Text("NFC is off. Turn it on in Android settings.", color = MaterialTheme.colorScheme.error)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Emulator on", style = MaterialTheme.typography.titleMedium)
                Text("Keep this phone's screen on and unlocked, then hold it to the other phone.", style = MaterialTheme.typography.bodySmall)
            }
            Switch(checked = enabled, onCheckedChange = { enabled = it; FakeYubiKey.setEnabled(context, it) })
        }
        Text("Challenges answered: $answered", style = MaterialTheme.typography.bodyMedium)
        SlotCard(1)
        SlotCard(2)
    }
}

@Composable
private fun SlotCard(number: Int) {
    val context = LocalContext.current
    var slot by remember { mutableStateOf(FakeYubiKey.slot(context, number)) }
    fun save(next: FakeYubiKey.Slot) { slot = next; FakeYubiKey.setSlot(context, number, next) }
    val valid = FakeYubiKey.hexToBytes(slot.secretHex)?.let { it.isNotEmpty() && it.size <= 64 } == true
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Slot $number" + if (number == 2) " (KeePassXC's usual slot)" else "", style = MaterialTheme.typography.titleMedium)
            OutlinedTextField(
                value = slot.secretHex,
                onValueChange = { save(slot.copy(secretHex = it.lowercase())) },
                label = { Text("Secret (hex, 20 bytes)") },
                isError = slot.secretHex.isNotEmpty() && !valid,
                textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                modifier = Modifier.fillMaxWidth(),
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Switch(checked = slot.variableInput, onCheckedChange = { save(slot.copy(variableInput = it)) })
                Spacer(Modifier.width(10.dp))
                Text("Variable input (YubiKey default for KeePassXC)", style = MaterialTheme.typography.bodySmall)
            }
            Row {
                TextButton(onClick = { save(slot.copy(secretHex = FakeYubiKey.randomSecretHex())) }) { Text("Generate") }
                TextButton(onClick = {
                    context.getSystemService(ClipboardManager::class.java)
                        .setPrimaryClip(ClipData.newPlainText("Test secret", slot.secretHex))
                }, enabled = valid) { Text("Copy") }
                TextButton(onClick = { save(slot.copy(secretHex = "")) }) { Text("Clear") }
            }
        }
    }
}
