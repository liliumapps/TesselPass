package com.liliumapps.tesselpass.ui.screens.item

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Notes
import androidx.compose.material.icons.automirrored.filled.ShortText
import androidx.compose.material.icons.filled.AlternateEmail
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Event
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Phone
import androidx.compose.material.icons.filled.Pin
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import com.liliumapps.tesselpass.R
import com.liliumapps.tesselpass.domain.FieldKind
import com.liliumapps.tesselpass.ui.theme.ext
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/** An icon for each kind of field, beside its name in the kind picker. */
internal fun FieldKind.icon(): ImageVector = when (this) {
    FieldKind.TEXT -> Icons.AutoMirrored.Filled.ShortText
    FieldKind.SECRET -> Icons.Filled.Lock
    FieldKind.MULTILINE -> Icons.AutoMirrored.Filled.Notes
    FieldKind.EMAIL -> Icons.Filled.AlternateEmail
    FieldKind.URL -> Icons.Filled.Link
    FieldKind.NUMBER -> Icons.Filled.Pin
    FieldKind.DATE -> Icons.Filled.Event
    FieldKind.PHONE -> Icons.Filled.Phone
}

/** The keyboard a field of this kind is typed with. */
internal fun FieldKind.keyboard(): KeyboardType = when (this) {
    FieldKind.EMAIL -> KeyboardType.Email
    FieldKind.URL -> KeyboardType.Uri
    FieldKind.NUMBER -> KeyboardType.Number
    FieldKind.PHONE -> KeyboardType.Phone
    else -> KeyboardType.Text
}

/** [value] as an ISO date, or null when it isn't one. */
internal fun isoDate(value: String): LocalDate? = runCatching { LocalDate.parse(value.trim()) }.getOrNull()

/** A stored date shown the local way ("15 Apr 2031"); anything else as typed. */
internal fun shownDate(value: String): String =
    isoDate(value)?.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)) ?: value

/** The calendar button after a date field: picks a day and hands it back as an ISO date. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DateFieldButton(value: String, onPick: (String) -> Unit) {
    var picking by remember { mutableStateOf(false) }
    IconButton(onClick = { picking = true }) {
        Icon(Icons.Filled.CalendarMonth, contentDescription = stringResource(R.string.item_edit_pick_date), tint = MaterialTheme.ext.textMed)
    }
    if (picking) {
        val initial = (isoDate(value) ?: LocalDate.now()).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        val state = rememberDatePickerState(initialSelectedDateMillis = initial)
        DatePickerDialog(
            onDismissRequest = { picking = false },
            confirmButton = {
                TextButton(onClick = {
                    state.selectedDateMillis?.let { utc -> onPick(Instant.ofEpochMilli(utc).atZone(ZoneOffset.UTC).toLocalDate().toString()) }
                    picking = false
                }) { Text(stringResource(R.string.item_edit_date_set)) }
            },
            dismissButton = { TextButton(onClick = { picking = false }) { Text(stringResource(R.string.action_cancel)) } },
        ) { DatePicker(state = state) }
    }
}
