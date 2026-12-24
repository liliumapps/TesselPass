package com.liliumapps.tesselpass.ui.design

import android.app.Activity
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.nfc.NfcAdapter
import android.nfc.tech.IsoDep
import android.os.Handler
import android.os.Looper
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.KeyOff
import androidx.compose.material.icons.automirrored.filled.FactCheck
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material.icons.filled.VpnKey
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.liliumapps.tesselpass.R
import com.liliumapps.tesselpass.domain.ProFeature
import com.liliumapps.tesselpass.security.yubikey.NfcYubiKey
import com.liliumapps.tesselpass.security.yubikey.OtpStatus
import com.liliumapps.tesselpass.security.yubikey.SlotState
import com.liliumapps.tesselpass.security.yubikey.UsbYubiKey
import com.liliumapps.tesselpass.security.yubikey.YubiKeySession
import com.liliumapps.tesselpass.ui.asString
import com.liliumapps.tesselpass.ui.theme.ext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Finds YubiKeys for [session] while this is on screen: NFC reader mode while the activity is
 * resumed (a key held to the phone), and USB keys plugged in (the OTP HID interface). USB access
 * is asked for (Android's dialog) only while a challenge waits for a key, or shortly after a key
 * is plugged in here; a key whose "always open" choice points to Tessel Pass needs no dialog.
 *
 * With [readSlots] (a screen choosing the slot) each key found is read for what its slots hold
 * ([YubiKeySession.describe], no challenge), and USB access is asked for then too. A Yubico key
 * plugged in without its OTP interface is reported to the session ([YubiKeySession.otpOff]).
 * Only one listener may be active per screen.
 */
@Composable
fun YubiKeyListener(session: YubiKeySession, enabled: Boolean = true, readSlots: Boolean = false) {
    if (!enabled) return
    val context = LocalContext.current
    val activity = LocalActivity.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val wantsSlots by rememberUpdatedState(readSlots)
    val watcher = remember(session) { UsbWatcher(context.applicationContext, session) { session.waiting || wantsSlots } }
    val state by session.state.collectAsStateWithLifecycle()

    DisposableEffect(watcher, activity, lifecycle) {
        val nfc = activity?.let { NfcAdapter.getDefaultAdapter(it) }
        val callback = NfcAdapter.ReaderCallback { tag -> IsoDep.get(tag)?.let(NfcYubiKey::connect)?.let(session::offer) }
        fun readerMode(on: Boolean, act: Activity) {
            runCatching {
                if (on) {
                    nfc?.enableReaderMode(
                        act,
                        callback,
                        NfcAdapter.FLAG_READER_NFC_A or NfcAdapter.FLAG_READER_NFC_B or NfcAdapter.FLAG_READER_SKIP_NDEF_CHECK,
                        null,
                    )
                } else {
                    nfc?.disableReaderMode(act)
                }
            }
        }
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> {
                    activity?.let { readerMode(true, it) }
                    // Permission may have come meanwhile (e.g. Android's "open with" for the key).
                    watcher.scan(askPermission = false)
                }
                Lifecycle.Event.ON_PAUSE -> activity?.let { readerMode(false, it) }
                Lifecycle.Event.ON_STOP -> session.clearCache()
                else -> Unit
            }
        }
        watcher.start()
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) activity?.let { readerMode(false, it) }
            watcher.stop()
        }
    }
    LaunchedEffect(state is YubiKeySession.State.Waiting) {
        if (state is YubiKeySession.State.Waiting) watcher.scan(askPermission = true)
    }
    if (readSlots) {
        LaunchedEffect(session) {
            watcher.scan(askPermission = true)
            suspend fun read() {
                try {
                    session.describe(waitForKey = false)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // Shown by the session's state (e.g. OTP turned off over NFC).
                }
            }
            if (session.hasKey) read()
            session.arrivals.collect { read() }
        }
    }
}

/** USB side of [YubiKeyListener]. [wantsKey]: USB access may be asked for now. */
private class UsbWatcher(private val context: Context, private val session: YubiKeySession, private val wantsKey: () -> Boolean) {
    private val manager: UsbManager? = context.getSystemService(UsbManager::class.java)
    private val handler = Handler(Looper.getMainLooper())
    private val asked = mutableSetOf<String>()
    private var opened: String? = null
    private var registered = false

    /** Yubico devices plugged in without the OTP interface (OTP turned off over USB). */
    private val otpOff = mutableSetOf<String>()

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val device = IntentCompat.getParcelableExtra(intent, UsbManager.EXTRA_DEVICE, UsbDevice::class.java) ?: return
            when (intent.action) {
                ACTION_PERMISSION -> if (intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)) consider(device, askPermission = false)
                UsbManager.ACTION_USB_DEVICE_ATTACHED -> {
                    consider(device, askPermission = false)
                    // Give Android's own "open with" choice a moment before asking ourselves.
                    handler.postDelayed({ consider(device, askPermission = true) }, ASK_DELAY_MS)
                }
                UsbManager.ACTION_USB_DEVICE_DETACHED -> {
                    // Plugging it in again may ask again (e.g. after access was denied).
                    asked.remove(device.deviceName)
                    if (otpOff.remove(device.deviceName)) session.setOtpOff(otpOff.isNotEmpty())
                    if (device.deviceName == opened) {
                        opened = null
                        session.usbRemoved()
                    }
                }
            }
        }
    }

    fun start() {
        if (manager == null || registered) return
        val filter = IntentFilter().apply {
            addAction(ACTION_PERMISSION)
            addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)
            addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
        }
        ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        registered = true
        scan(askPermission = false)
    }

    fun stop() {
        handler.removeCallbacksAndMessages(null)
        if (registered) runCatching { context.unregisterReceiver(receiver) }
        registered = false
        if (otpOff.isNotEmpty()) {
            otpOff.clear()
            session.setOtpOff(false)
        }
    }

    fun scan(askPermission: Boolean) {
        val devices = runCatching { manager?.deviceList?.values?.toList() }.getOrNull().orEmpty()
        // A key unplugged while this wasn't listening is no longer a problem.
        if (otpOff.retainAll(devices.map { it.deviceName }.toSet())) session.setOtpOff(otpOff.isNotEmpty())
        devices.forEach { consider(it, askPermission) }
    }

    private fun consider(device: UsbDevice, askPermission: Boolean) {
        val manager = manager ?: return
        if (!registered) return
        if (UsbYubiKey.isOtpTurnedOff(device)) {
            // Its interfaces are listed without USB access: nothing to open, just say why.
            if (otpOff.add(device.deviceName)) session.setOtpOff(true)
            return
        }
        if (!UsbYubiKey.isYubiKey(device)) return
        if (opened == device.deviceName && session.hasKey) return
        if (manager.hasPermission(device)) {
            runCatching { UsbYubiKey.open(manager, device) }.onSuccess {
                opened = device.deviceName
                session.offer(it)
            }
        } else if (askPermission && wantsKey() && asked.add(device.deviceName)) {
            val intent = Intent(ACTION_PERMISSION).setPackage(context.packageName)
            val pending = PendingIntent.getBroadcast(context, 0, intent, PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            runCatching { manager.requestPermission(device, pending) }
        }
    }

    private companion object {
        const val ACTION_PERMISSION = "com.liliumapps.tesselpass.USB_PERMISSION"
        const val ASK_DELAY_MS = 1_500L
    }
}

/**
 * What the YubiKey is doing, as a soft card: [active] while something waits for it (it's then
 * the prompt to insert or tap the key), a quieter hint otherwise.
 */
@Composable
fun YubiKeyPrompt(
    state: YubiKeySession.State,
    modifier: Modifier = Modifier,
    active: Boolean = true,
    onCancel: (() -> Unit)? = null,
) {
    val nfcOff = rememberNfcOff()
    val (title, detail) = promptText(state)
    val failed = state is YubiKeySession.State.Failed
    val emphasised = active || state !is YubiKeySession.State.Idle
    val background = when {
        failed -> MaterialTheme.ext.dangerSoft
        emphasised -> MaterialTheme.ext.accentSoft
        else -> MaterialTheme.colorScheme.surfaceContainer
    }
    val tint = when {
        failed -> MaterialTheme.ext.danger
        emphasised -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.ext.textMed
    }
    Column(modifier.fillMaxWidth().clip(MaterialTheme.shapes.large).background(background).padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            when (state) {
                YubiKeySession.State.Reading -> CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp, color = tint)
                else -> Icon(
                    when (state) {
                        YubiKeySession.State.Touch -> Icons.Filled.TouchApp
                        YubiKeySession.State.Read -> Icons.Filled.CheckCircle
                        is YubiKeySession.State.Failed -> Icons.Filled.ErrorOutline
                        else -> Icons.Filled.Key
                    },
                    contentDescription = null,
                    tint = tint,
                    modifier = Modifier.size(22.dp),
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleSmall, color = if (failed) MaterialTheme.ext.danger else MaterialTheme.ext.textHigh)
                if (detail != null) Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.ext.textMed)
                AnimatedVisibility(nfcOff && state is YubiKeySession.State.Waiting) {
                    Text(stringResource(R.string.yubikey_nfc_off), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.ext.warn)
                }
                AnimatedVisibility(state is YubiKeySession.State.Waiting && state.otpOff) {
                    Text(stringResource(R.string.yubikey_error_otp_off_usb), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.ext.warn)
                }
            }
            if (onCancel != null) TextButton(onClick = onCancel) { Text(stringResource(R.string.action_cancel)) }
        }
    }
}

/** What [state] says to the person: a title, and a detail line for the waiting states. */
@Composable
private fun promptText(state: YubiKeySession.State): Pair<String, String?> = when (state) {
    is YubiKeySession.State.Waiting -> stringResource(if (state.again) R.string.yubikey_prompt_again else R.string.yubikey_prompt_insert) to
        stringResource(R.string.yubikey_prompt_insert_detail)
    YubiKeySession.State.Touch -> stringResource(R.string.yubikey_prompt_touch) to stringResource(R.string.yubikey_prompt_touch_detail)
    YubiKeySession.State.Reading -> stringResource(R.string.yubikey_prompt_reading) to null
    YubiKeySession.State.Read -> stringResource(R.string.yubikey_prompt_read) to null
    is YubiKeySession.State.Failed -> state.text.asString() to null
    YubiKeySession.State.Idle -> stringResource(R.string.yubikey_prompt_insert) to stringResource(R.string.yubikey_prompt_insert_detail)
}

/**
 * [YubiKeyPrompt] as one line, for a row inside a card (the unlock screen's card under the
 * password): the live state (tap or insert, touch the key, read, or failed with the reason), and
 * [slot] shown quietly at the end. [active] while something waits for the key.
 */
@Composable
fun YubiKeyStatusLine(
    state: YubiKeySession.State,
    slot: Int,
    modifier: Modifier = Modifier,
    active: Boolean = false,
    onCancel: (() -> Unit)? = null,
) {
    val nfcOff = rememberNfcOff()
    val (title, detail) = promptText(state)
    val failed = state is YubiKeySession.State.Failed
    val emphasised = active || (state !is YubiKeySession.State.Idle && !failed)
    val tint = when {
        failed -> MaterialTheme.ext.danger
        emphasised -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.ext.textMed
    }
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        when (state) {
            YubiKeySession.State.Reading -> CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = tint)
            else -> Icon(
                when (state) {
                    YubiKeySession.State.Touch -> Icons.Filled.TouchApp
                    YubiKeySession.State.Read -> Icons.Filled.CheckCircle
                    is YubiKeySession.State.Failed -> Icons.Filled.ErrorOutline
                    else -> Icons.Filled.VpnKey
                },
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(18.dp),
            )
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, color = if (failed) MaterialTheme.ext.danger else MaterialTheme.ext.textHigh)
            // The how-to line only while the key is asked for; at rest the title says enough.
            if (active && detail != null) Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.ext.textMed)
            AnimatedVisibility(nfcOff && state is YubiKeySession.State.Waiting) {
                Text(stringResource(R.string.yubikey_nfc_off), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.ext.warn)
            }
            AnimatedVisibility(state is YubiKeySession.State.Waiting && state.otpOff) {
                Text(stringResource(R.string.yubikey_error_otp_off_usb), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.ext.warn)
            }
        }
        Spacer(Modifier.width(8.dp))
        Text(stringResource(R.string.yubikey_slot, slot), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.ext.textLow)
        if (onCancel != null) TextButton(onClick = onCancel) { Text(stringResource(R.string.action_cancel)) }
    }
}

/**
 * Whether NFC is switched off, kept current: checked again when the screen comes back and when
 * NFC is turned on or off (NfcAdapter.ACTION_ADAPTER_STATE_CHANGED).
 */
@Composable
private fun rememberNfcOff(): Boolean {
    val context = LocalContext.current
    fun check() = NfcAdapter.getDefaultAdapter(context)?.isEnabled == false
    var off by remember { mutableStateOf(check()) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { off = check() }
    DisposableEffect(context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                off = check()
            }
        }
        // A system broadcast, so it reaches a receiver that isn't exported.
        ContextCompat.registerReceiver(context, receiver, IntentFilter(NfcAdapter.ACTION_ADAPTER_STATE_CHANGED), ContextCompat.RECEIVER_NOT_EXPORTED)
        onDispose { runCatching { context.unregisterReceiver(receiver) } }
    }
    return off
}

/** What slot [slot] holds, in one line under the slot toggle ("Slot 1 · empty"). */
@Composable
private fun slotStateLine(slot: Int, state: SlotState): String = when (state) {
    SlotState.EMPTY -> stringResource(R.string.yubikey_slot_state_empty, slot)
    SlotState.TOUCH_TRIGGERED -> stringResource(R.string.yubikey_slot_state_otp, slot)
    SlotState.PROGRAMMED_NOT_TOUCH -> stringResource(R.string.yubikey_slot_state_challenge, slot)
    SlotState.UNKNOWN -> stringResource(R.string.yubikey_slot_state_programmed, slot)
}

/**
 * "Slot 1 | Slot 2", in the style of the theme choice in Settings. With [status] (the key was
 * read) a slot that can't answer a challenge is greyed out and can't be chosen.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun YubiKeySlotChoice(slot: Int, onSlot: (Int) -> Unit, modifier: Modifier = Modifier, status: OtpStatus? = null, enabled: Boolean = true) {
    val toggle = YubiKeySlotToggle(status, slot)
    SingleChoiceSegmentedButtonRow(modifier.fillMaxWidth()) {
        YubiKeySlotToggle.SLOTS.forEachIndexed { index, option ->
            SegmentedButton(
                selected = slot == option,
                onClick = { onSlot(option) },
                enabled = enabled && toggle.usable(option),
                shape = SegmentedButtonDefaults.itemShape(index, YubiKeySlotToggle.SLOTS.size),
            ) { Text(stringResource(R.string.yubikey_slot, option)) }
        }
    }
}

/**
 * The slot choice as screens use it, under "Use a YubiKey": the slot toggle, read from the key as
 * soon as it's plugged in or tapped (with [listen], this composable is the screen's
 * [YubiKeyListener]; otherwise the screen's listener must have readSlots on). It picks the only
 * slot that can answer, greys out the others with the reason in a line under the toggle, and when
 * neither can, says so and shows how to set one up. [onTest] adds "Test key". Callers keep their
 * confirm button off while [OtpStatus.noneCanAnswer].
 */
@Composable
fun YubiKeySlotPicker(
    session: YubiKeySession,
    slot: Int,
    onSlot: (Int) -> Unit,
    modifier: Modifier = Modifier,
    listen: Boolean = false,
    enabled: Boolean = true,
    onTest: (() -> Unit)? = null,
) {
    if (listen) YubiKeyListener(session, readSlots = true)
    val status by session.slotStatus.collectAsStateWithLifecycle()
    val otpOff by session.otpOff.collectAsStateWithLifecycle()
    val state by session.state.collectAsStateWithLifecycle()
    val toggle = YubiKeySlotToggle(status, slot)
    val pick by rememberUpdatedState(onSlot)
    val current by rememberUpdatedState(slot)
    LaunchedEffect(status) {
        YubiKeySlotToggle(status, current).autoPick?.let { pick(it) }
    }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        YubiKeySlotChoice(slot = slot, onSlot = onSlot, status = status, enabled = enabled)
        toggle.lines.forEach { (line, holds) ->
            Text(
                slotStateLine(line, holds),
                style = MaterialTheme.typography.bodySmall,
                color = if (toggle.usable(line)) MaterialTheme.ext.textMed else MaterialTheme.ext.textLow,
                modifier = Modifier.padding(horizontal = 6.dp),
            )
        }
        when {
            otpOff -> InfoNote(stringResource(R.string.yubikey_error_otp_off_usb), tone = BadgeTone.Warn)
            state is YubiKeySession.State.Failed -> InfoNote((state as YubiKeySession.State.Failed).text.asString(), tone = BadgeTone.Danger)
            status == null -> Text(
                stringResource(R.string.yubikey_slots_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.ext.textMed,
                modifier = Modifier.padding(horizontal = 6.dp),
            )
        }
        if (toggle.noneUsable) {
            InfoNote(stringResource(R.string.yubikey_none_usable), tone = BadgeTone.Warn)
            YubiKeySetupSteps()
        }
        if (onTest != null) {
            TextButton(onClick = onTest, enabled = enabled) {
                Icon(Icons.AutoMirrored.Filled.FactCheck, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.yubikey_test))
            }
        }
    }
}

/** The check that marks the chosen row of a choice ("No key file", "Use a YubiKey"…). */
@Composable
fun ChoiceCheck(selected: Boolean) {
    if (selected) Icon(Icons.Filled.CheckCircle, contentDescription = stringResource(R.string.action_selected), tint = MaterialTheme.colorScheme.primary)
}

/**
 * The YubiKey choice, the same wherever one is chosen (a new vault, opening a database, Unlock
 * options, Settings): "No YubiKey" or "Use a YubiKey", and once the latter is chosen, the slot
 * toggle and "Test key" right under it ([YubiKeySlotPicker]). [slot] is null for no YubiKey.
 * [title] heads the group, with the help button ([onHelp]) beside it.
 */
@Composable
fun YubiKeyChoice(
    session: YubiKeySession,
    slot: Int?,
    onSlot: (Int?) -> Unit,
    modifier: Modifier = Modifier,
    title: String? = null,
    onHelp: (() -> Unit)? = null,
    onTest: (() -> Unit)? = null,
    listen: Boolean = false,
    enabled: Boolean = true,
) {
    // The slot last chosen, so "Use a YubiKey" comes back to it after "No YubiKey".
    var last by rememberSaveable { mutableIntStateOf(slot ?: YubiKeySlotToggle.USUAL) }
    LaunchedEffect(slot) { if (slot != null) last = slot }
    Column(modifier) {
        if (title != null) SectionHeader(title, action = onHelp?.let { { KeyHelpButton(KeyHelp.YUBIKEY, it) } })
        Column(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.large).background(MaterialTheme.ext.card)) {
            QpRow(
                title = stringResource(R.string.unlock_yubikey_none),
                leading = { LeadingIcon(Icons.Filled.KeyOff) },
                trailing = { ChoiceCheck(slot == null) },
                enabled = enabled,
                onClick = { if (slot != null) onSlot(null) },
            )
            HorizontalDivider(Modifier.padding(start = 16.dp), color = MaterialTheme.ext.hairline)
            QpRow(
                title = stringResource(R.string.unlock_yubikey_use),
                leading = { LeadingIcon(Icons.Filled.VpnKey) },
                trailing = { ChoiceCheck(slot != null) },
                enabled = enabled,
                onClick = { if (slot == null) onSlot(last) },
            )
            AnimatedVisibility(visible = slot != null) {
                YubiKeySlotPicker(
                    session,
                    slot = slot ?: last,
                    onSlot = { onSlot(it) },
                    listen = listen,
                    enabled = enabled,
                    onTest = onTest,
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 8.dp),
                )
            }
        }
    }
}

/** How to set up a slot for HMAC-SHA1 challenge-response in Yubico's apps (Tessel Pass never programs the key). */
@Composable
fun YubiKeySetupSteps(modifier: Modifier = Modifier) {
    val steps = listOf(
        R.string.yubikey_setup_step_app,
        R.string.yubikey_setup_step_otp,
        R.string.yubikey_setup_step_slot,
        R.string.yubikey_setup_step_type,
        R.string.yubikey_setup_step_backup,
    )
    Column(
        modifier.fillMaxWidth().clip(MaterialTheme.shapes.large).background(MaterialTheme.colorScheme.surfaceContainer).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(stringResource(R.string.yubikey_setup_steps_title), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.ext.textHigh)
        steps.forEachIndexed { index, step ->
            Row {
                Text("${index + 1}.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.ext.textMed, modifier = Modifier.width(22.dp))
                Text(
                    stringResource(step),
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (step == R.string.yubikey_setup_step_slot) MaterialTheme.ext.warn else MaterialTheme.ext.textMed,
                )
            }
        }
    }
}

/**
 * "Test key": with the key connected, reads both slots and sends a random throwaway challenge
 * (never vault data) to each that might answer, then shows per slot whether it works; with
 * [startAtOnce], as soon as it's shown. The screen's [YubiKeyListener] must be active.
 */
@Composable
fun YubiKeyTestPanel(session: YubiKeySession, modifier: Modifier = Modifier, startAtOnce: Boolean = false) {
    val scope = rememberCoroutineScope()
    val state by session.state.collectAsStateWithLifecycle()
    var running by remember { mutableStateOf(false) }
    var job by remember { mutableStateOf<Job?>(null) }
    var result by remember { mutableStateOf<YubiKeySession.KeyTest?>(null) }
    fun start() {
        result = null
        session.clearFailure()
        running = true
        job = scope.launch {
            try {
                result = session.testKey()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // The session's state says what went wrong.
            } finally {
                running = false
            }
        }
    }
    if (startAtOnce) LaunchedEffect(Unit) { start() }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(stringResource(R.string.yubikey_test_subtitle), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.ext.textMed, modifier = Modifier.padding(horizontal = 6.dp))
        if (running) {
            YubiKeyPrompt(state = state, active = true, onCancel = { job?.cancel() })
        } else if (result == null && state is YubiKeySession.State.Failed) {
            YubiKeyPrompt(state = state, active = false)
        }
        result?.let { test ->
            Column(
                Modifier.fillMaxWidth().clip(MaterialTheme.shapes.large).background(MaterialTheme.colorScheme.surfaceContainer).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                test.status?.let {
                    Text(stringResource(R.string.yubikey_test_firmware, it.firmware), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.ext.textMed)
                }
                listOf(1, 2).forEach { slot ->
                    val outcome = test.slot(slot)
                    val works = outcome == YubiKeySession.SlotTest.WORKS
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            if (works) Icons.Filled.CheckCircle else Icons.Filled.ErrorOutline,
                            contentDescription = null,
                            tint = if (works) MaterialTheme.colorScheme.primary else MaterialTheme.ext.textMed,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(10.dp))
                        Text(testLabel(slot, outcome), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.ext.textHigh)
                    }
                }
                if (test.slot1 != YubiKeySession.SlotTest.WORKS && test.slot2 != YubiKeySession.SlotTest.WORKS) {
                    YubiKeySetupSteps()
                }
            }
        }
        SecondaryButton(
            text = stringResource(if (result == null) R.string.yubikey_test else R.string.yubikey_test_again),
            enabled = !running,
            onClick = ::start,
        )
    }
}

@Composable
private fun testLabel(slot: Int, outcome: YubiKeySession.SlotTest): String = when (outcome) {
    YubiKeySession.SlotTest.WORKS -> stringResource(R.string.yubikey_test_works, slot)
    YubiKeySession.SlotTest.EMPTY -> stringResource(R.string.yubikey_slot_state_empty, slot)
    YubiKeySession.SlotTest.HOLDS_OTP -> stringResource(R.string.yubikey_slot_state_otp, slot)
    YubiKeySession.SlotTest.NOT_CHALLENGE_RESPONSE -> stringResource(R.string.yubikey_test_no_answer, slot)
    YubiKeySession.SlotTest.TOUCH_TIMEOUT -> stringResource(R.string.yubikey_test_touch_timeout, slot)
    YubiKeySession.SlotTest.ERROR -> stringResource(R.string.yubikey_test_error, slot)
}

/**
 * "Test key" as an inner page of a sheet: it takes the sheet's place, with a back arrow ([onBack])
 * to the sheet's choices, and starts the test at once. The sheet's [YubiKeyListener] must be active.
 */
@Composable
fun YubiKeyTestPage(session: YubiKeySession, onBack: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SheetPageHeader(stringResource(R.string.yubikey_test_title), onBack = onBack)
        YubiKeyTestPanel(session, startAtOnce = true)
    }
}
