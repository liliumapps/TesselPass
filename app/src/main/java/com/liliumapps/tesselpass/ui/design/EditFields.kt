package com.liliumapps.tesselpass.ui.design

import androidx.compose.ui.res.stringResource
import com.liliumapps.tesselpass.R
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.liliumapps.tesselpass.ui.theme.SecretStyle
import com.liliumapps.tesselpass.ui.theme.ext

/**
 * A field edited in place inside a [QpGroup]: the label sits small above the value, as on the
 * item's own page, so editing looks like the thing being edited. Tapping anywhere on the row
 * focuses it.
 */
@Composable
fun QpEditRow(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String? = null,
    secret: Boolean = false,
    /** Whether a [secret] is masked with dots and shows a visibility toggle (false for multiline secrets). */
    masked: Boolean = secret,
    /** Marks the input sensitive for accessibility/IME learning even when not masked as a password. */
    sensitive: Boolean = secret,
    mono: Boolean = secret,
    singleLine: Boolean = true,
    minLines: Int = 1,
    keyboardType: KeyboardType = KeyboardType.Text,
    capitalization: KeyboardCapitalization = KeyboardCapitalization.None,
    imeAction: ImeAction = ImeAction.Next,
    isError: Boolean = false,
    supporting: String? = null,
    supportingColor: Color? = null,
    supportingSensitive: Boolean = false,
    labelContent: (@Composable () -> Unit)? = null,
    trailing: (@Composable RowScope.() -> Unit)? = null,
    enabled: Boolean = true,
    /** Runs when the keyboard's action key (Done, Go…) is pressed. */
    onImeAction: (() -> Unit)? = null,
    /** The label is the hint inside the field (as in search), with no label above it. */
    labelAsHint: Boolean = false,
    /**
     * Whether a [secret] is shown, when the caller decides (e.g. after filling in a suggested
     * password); null keeps it to the field's own show/hide toggle. Toggling calls [onRevealedChange].
     */
    revealed: Boolean? = null,
    onRevealedChange: ((Boolean) -> Unit)? = null,
    focusRequester: FocusRequester = remember { FocusRequester() },
) {
    val focus = focusRequester
    val keyboard = LocalSoftwareKeyboardController.current
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    var ownRevealed by rememberSaveable { mutableStateOf(false) }
    val shown = revealed ?: ownRevealed
    val hidden = masked && !shown
    val protect = secret || sensitive
    val textStyle: TextStyle = if (mono) {
        SecretStyle.copy(color = MaterialTheme.ext.textHigh)
    } else {
        MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.ext.textHigh)
    }
    val hint = if (labelAsHint) label else placeholder

    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = if (labelAsHint) 56.dp else 64.dp)
            .clickable(interactionSource = null, indication = null, enabled = enabled) {
                focus.requestFocus()
                keyboard?.show()
            }
            .padding(start = 16.dp, end = if (trailing != null || masked) 4.dp else 16.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            if (!labelAsHint) {
                if (labelContent != null) {
                    labelContent()
                } else {
                    Text(
                        label,
                        style = MaterialTheme.typography.labelMedium,
                        color = when {
                            isError -> MaterialTheme.ext.danger
                            focused -> MaterialTheme.colorScheme.primary
                            else -> MaterialTheme.ext.textMed
                        },
                    )
                }
                Spacer(Modifier.height(4.dp))
            }
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                singleLine = singleLine,
                minLines = minLines,
                textStyle = textStyle,
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                visualTransformation = if (hidden) PasswordVisualTransformation() else VisualTransformation.None,
                keyboardOptions = KeyboardOptions(
                    // A secret keeps a password keyboard even while shown, so keyboards don't learn or suggest it.
                    keyboardType = when {
                        !secret -> keyboardType
                        keyboardType == KeyboardType.Number || keyboardType == KeyboardType.NumberPassword -> KeyboardType.NumberPassword
                        else -> KeyboardType.Password
                    },
                    imeAction = if (singleLine) imeAction else ImeAction.Default,
                    capitalization = capitalization,
                    autoCorrectEnabled = !protect && !mono,
                ),
                keyboardActions = if (onImeAction != null) KeyboardActions(onAny = { onImeAction() }) else KeyboardActions.Default,
                enabled = enabled,
                interactionSource = interaction,
                modifier = Modifier.fillMaxWidth().focusRequester(focus).then(if (protect) Modifier.sensitiveData() else Modifier),
                decorationBox = { inner ->
                    Box {
                        if (value.isEmpty() && hint != null) {
                            Text(hint, style = textStyle.copy(color = MaterialTheme.ext.textLow, fontFamily = MaterialTheme.typography.bodyLarge.fontFamily))
                        }
                        inner()
                    }
                },
            )
            if (supporting != null) {
                Spacer(Modifier.height(4.dp))
                Text(
                    supporting,
                    style = MaterialTheme.typography.bodySmall,
                    color = supportingColor ?: if (isError) MaterialTheme.ext.danger else MaterialTheme.ext.textLow,
                    modifier = if (supportingSensitive) Modifier.sensitiveData() else Modifier,
                )
            }
        }
        trailing?.invoke(this)
        if (masked) {
            IconButton(onClick = { ownRevealed = !shown; onRevealedChange?.invoke(!shown) }) {
                Icon(
                    if (shown) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                    contentDescription = stringResource(if (shown) R.string.action_hide else R.string.action_show),
                    tint = MaterialTheme.ext.textMed,
                )
            }
        }
    }
}
