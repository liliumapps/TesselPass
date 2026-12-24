package com.liliumapps.tesselpass.ui.design

import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.isSensitiveData
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.Notes
import androidx.compose.material.icons.filled.AccountBalance
import androidx.compose.material.icons.filled.Badge
import androidx.compose.material.icons.filled.CreditCard
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material.icons.outlined.CurrencyBitcoin
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.runtime.Composable
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import com.liliumapps.tesselpass.R
import com.liliumapps.tesselpass.domain.ItemType
import com.liliumapps.tesselpass.security.PasswordStrength
import com.liliumapps.tesselpass.ui.labelRes
import com.liliumapps.tesselpass.ui.theme.MonoFamily
import com.liliumapps.tesselpass.ui.theme.SecretStyle
import com.liliumapps.tesselpass.ui.theme.ext

// ---- Top bars -------------------------------------------------------------------------

/** Screen top bar: a large collapsing title for top-level screens, a compact one otherwise. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun QpTopBar(
    title: String,
    onBack: (() -> Unit)? = null,
    large: Boolean = false,
    scrollBehavior: TopAppBarScrollBehavior? = null,
    containerColor: Color = Color.Transparent,
    contentColor: Color = MaterialTheme.ext.textHigh,
    titleColor: Color = contentColor,
    largeTitleStyle: TextStyle = MaterialTheme.typography.headlineMedium,
    /** Where a large title starts when there's no back button. */
    titleStart: Dp = 16.dp,
    actions: @Composable RowScope.() -> Unit = {},
) {
    val colors = TopAppBarDefaults.topAppBarColors(
        containerColor = containerColor,
        scrolledContainerColor = containerColor,
        titleContentColor = contentColor,
        navigationIconContentColor = contentColor,
        actionIconContentColor = contentColor,
    )
    val navigation: @Composable () -> Unit = {
        if (onBack != null) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.action_back)) }
        }
    }
    if (large) {
        CollapsingTopBar(
            title = title,
            scrollBehavior = scrollBehavior,
            navigation = if (onBack != null) navigation else null,
            containerColor = containerColor,
            contentColor = contentColor,
            titleColor = titleColor,
            expandedTitleStyle = largeTitleStyle,
            titleStart = titleStart,
            actions = actions,
        )
    } else {
        TopAppBar(
            title = { Text(title, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            navigationIcon = navigation,
            actions = actions,
            colors = colors,
            scrollBehavior = scrollBehavior,
        )
    }
}

// ---- Grouped lists --------------------------------------------------------------------

/** Small uppercase label above a group. */
@Composable
fun SectionHeader(text: String, modifier: Modifier = Modifier, action: (@Composable () -> Unit)? = null) {
    Row(
        modifier = modifier.fillMaxWidth().padding(start = 6.dp, end = 2.dp, top = 18.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text.uppercase(),
            style = MaterialTheme.typography.labelMedium.copy(letterSpacing = 0.9.sp),
            color = MaterialTheme.ext.textLow,
            modifier = Modifier.weight(1f),
        )
        action?.invoke()
    }
}

/** Collects the rows of a [QpGroup]; dividers go between them automatically. */
class QpGroupScope {
    internal val rows = mutableListOf<@Composable () -> Unit>()
    fun item(content: @Composable () -> Unit) {
        rows += content
    }
}

/** A rounded card of rows, the backbone of every list screen. */
@Composable
fun QpGroup(
    modifier: Modifier = Modifier,
    title: String? = null,
    footer: String? = null,
    build: QpGroupScope.() -> Unit,
) {
    val scope = QpGroupScope().apply(build)
    Column(modifier) {
        if (title != null) SectionHeader(title)
        Column(
            Modifier
                .fillMaxWidth()
                .clip(MaterialTheme.shapes.large)
                .background(MaterialTheme.ext.card),
        ) {
            scope.rows.forEachIndexed { index, row ->
                if (index > 0) HorizontalDivider(Modifier.padding(start = 16.dp), color = MaterialTheme.ext.hairline)
                row()
            }
        }
        if (footer != null) {
            Text(
                footer,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.ext.textLow,
                modifier = Modifier.padding(start = 6.dp, end = 6.dp, top = 8.dp),
            )
        }
    }
}

/** A list row: optional leading visual, a title over an optional subtitle, optional trailing. */
@Composable
fun QpRow(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    titleColor: Color = MaterialTheme.ext.textHigh,
    titleStyle: TextStyle = MaterialTheme.typography.bodyLarge,
    leading: (@Composable () -> Unit)? = null,
    trailing: (@Composable RowScope.() -> Unit)? = null,
    showChevron: Boolean = false,
    enabled: Boolean = true,
    onClick: (() -> Unit)? = null,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .then(if (onClick != null && enabled) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (leading != null) {
            leading()
            Spacer(Modifier.width(14.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(
                title,
                style = titleStyle,
                color = if (enabled) titleColor else MaterialTheme.ext.textLow,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (!subtitle.isNullOrEmpty()) {
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.ext.textMed,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (trailing != null) {
            Spacer(Modifier.width(8.dp))
            trailing()
        }
        if (showChevron) {
            Icon(
                Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.ext.textLow,
            )
        }
    }
}

/** A row showing a current choice on the right, opening a picker. */
@Composable
fun QpValueRow(
    title: String,
    value: String,
    modifier: Modifier = Modifier,
    leading: (@Composable () -> Unit)? = null,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    QpRow(
        title = title,
        modifier = modifier,
        leading = leading,
        trailing = {
            Text(value, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.ext.textMed, maxLines = 1)
        },
        showChevron = enabled,
        enabled = enabled,
        onClick = onClick,
    )
}

@Composable
fun QpSwitchRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    leading: (@Composable () -> Unit)? = null,
    enabled: Boolean = true,
) {
    QpRow(
        title = title,
        subtitle = subtitle,
        modifier = modifier,
        leading = leading,
        enabled = enabled,
        onClick = { onCheckedChange(!checked) },
        trailing = {
            Switch(
                checked = checked,
                onCheckedChange = onCheckedChange,
                enabled = enabled,
                colors = SwitchDefaults.colors(checkedTrackColor = MaterialTheme.colorScheme.primary),
            )
        },
    )
}

/** A tinted icon tile for row leadings. */
@Composable
fun LeadingIcon(
    icon: ImageVector,
    tint: Color = MaterialTheme.ext.textMed,
    background: Color = MaterialTheme.colorScheme.surfaceContainer,
    size: Dp = 34.dp,
) {
    Box(
        Modifier.size(size).clip(RoundedCornerShape(10.dp)).background(background),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(size * 0.56f))
    }
}

// ---- Items ----------------------------------------------------------------------------

fun ItemType.icon(): ImageVector = when (this) {
    ItemType.LOGIN -> Icons.Filled.Lock
    ItemType.NOTE -> Icons.AutoMirrored.Filled.Notes
    ItemType.CARD -> Icons.Filled.CreditCard
    ItemType.IDENTITY -> Icons.Filled.Badge
    ItemType.WIFI -> Icons.Filled.Wifi
    ItemType.CRYPTO -> Icons.Outlined.CurrencyBitcoin
    ItemType.SERVER -> Icons.Filled.Terminal
    ItemType.DATABASE -> Icons.Filled.Storage
    ItemType.API_KEY -> Icons.Filled.Key
    ItemType.BANK -> Icons.Filled.AccountBalance
}

/**
 * An item's tile: its initial on a soft colour picked from the title, so the same item always
 * looks the same. Items other than logins carry a small type glyph in the corner.
 */
@Composable
fun Monogram(title: String, type: ItemType, size: Dp = 40.dp) {
    val palette = MaterialTheme.ext.monograms
    val (bg, fg) = palette[Math.floorMod(title.trim().lowercase().hashCode(), palette.size)]
    val letter = title.trim().firstOrNull { it.isLetterOrDigit() }?.uppercaseChar()?.toString()
    Box(Modifier.size(size)) {
        Box(
            Modifier.size(size).clip(RoundedCornerShape(size * 0.3f)).background(bg),
            contentAlignment = Alignment.Center,
        ) {
            if (letter != null) {
                Text(letter, color = fg, fontWeight = FontWeight.ExtraBold, fontSize = (size.value * 0.42f).sp)
            } else {
                Icon(type.icon(), contentDescription = null, tint = fg, modifier = Modifier.size(size * 0.5f))
            }
        }
        if (type != ItemType.LOGIN && letter != null) {
            Box(
                Modifier
                    .align(Alignment.BottomEnd)
                    .size(size * 0.42f)
                    .clip(CircleShape)
                    .background(MaterialTheme.ext.card)
                    .padding(2.dp)
                    .clip(CircleShape)
                    .background(bg),
                contentAlignment = Alignment.Center,
            ) {
                Icon(type.icon(), contentDescription = null, tint = fg, modifier = Modifier.size(size * 0.24f))
            }
        }
    }
}

enum class BadgeTone { Neutral, Accent, Warn, Danger }

@Composable
fun QpBadge(text: String, tone: BadgeTone = BadgeTone.Neutral) {
    val (bg, fg) = when (tone) {
        BadgeTone.Neutral -> MaterialTheme.colorScheme.surfaceContainer to MaterialTheme.ext.textMed
        BadgeTone.Accent -> MaterialTheme.ext.accentSoft to MaterialTheme.colorScheme.primary
        BadgeTone.Warn -> MaterialTheme.ext.warnSoft to MaterialTheme.ext.warn
        BadgeTone.Danger -> MaterialTheme.ext.dangerSoft to MaterialTheme.ext.danger
    }
    Text(
        text,
        style = MaterialTheme.typography.labelSmall,
        color = fg,
        modifier = Modifier.clip(RoundedCornerShape(6.dp)).background(bg).padding(horizontal = 7.dp, vertical = 2.dp),
    )
}

// ---- Buttons --------------------------------------------------------------------------

@Composable
fun PrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    loading: Boolean = false,
    icon: ImageVector? = null,
) {
    Button(
        onClick = onClick,
        enabled = enabled && !loading,
        modifier = modifier.fillMaxWidth().height(54.dp),
        shape = MaterialTheme.shapes.medium,
        contentPadding = PaddingValues(horizontal = 20.dp),
    ) {
        if (loading) {
            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
        } else {
            if (icon != null) {
                Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
            }
            Text(text, style = MaterialTheme.typography.labelLarge.copy(fontSize = 15.sp))
        }
    }
}

@Composable
fun SecondaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    icon: ImageVector? = null,
) {
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.fillMaxWidth().height(54.dp),
        shape = MaterialTheme.shapes.medium,
        colors = ButtonDefaults.outlinedButtonColors(containerColor = MaterialTheme.ext.card, contentColor = MaterialTheme.ext.textHigh),
        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
        }
        Text(text, style = MaterialTheme.typography.labelLarge.copy(fontSize = 15.sp))
    }
}

// ---- Fields ---------------------------------------------------------------------------

/**
 * The text field used everywhere: card-coloured, 16dp corners. With [secret], input is masked
 * with a reveal toggle and set in the mono face.
 */
/**
 * A form field: the edit-entry style (label above the value) in its own card, so standalone
 * fields (passwords, names, search-free forms) look like the item editor. Fields stack with a
 * little space between cards.
 */
@Composable
fun QpTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    secret: Boolean = false,
    masked: Boolean = secret,
    sensitive: Boolean = secret,
    mono: Boolean = secret,
    singleLine: Boolean = true,
    minLines: Int = 1,
    placeholder: String? = null,
    keyboardType: KeyboardType = KeyboardType.Text,
    imeAction: ImeAction = ImeAction.Next,
    isError: Boolean = false,
    supportingText: String? = null,
    enabled: Boolean = true,
    /** Shown before a [secret]'s show/hide toggle, e.g. a "Suggest a password" button. */
    trailing: (@Composable () -> Unit)? = null,
    /** Runs when the keyboard's action key (Done, Go…) is pressed. */
    onImeAction: (() -> Unit)? = null,
    /** Whether a [secret] is shown, when the caller decides; null keeps it to the show/hide toggle. */
    revealed: Boolean? = null,
    onRevealedChange: ((Boolean) -> Unit)? = null,
    focusRequester: FocusRequester = remember { FocusRequester() },
) {
    Box(
        modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.large)
            .background(MaterialTheme.ext.card)
            .then(if (isError) Modifier.border(1.dp, MaterialTheme.ext.danger, MaterialTheme.shapes.large) else Modifier),
    ) {
        QpEditRow(
            label = label,
            value = value,
            onValueChange = onValueChange,
            placeholder = placeholder,
            secret = secret,
            masked = masked,
            sensitive = sensitive,
            mono = mono,
            singleLine = singleLine,
            minLines = minLines,
            keyboardType = keyboardType,
            imeAction = imeAction,
            isError = isError,
            supporting = supportingText,
            enabled = enabled,
            onImeAction = onImeAction,
            trailing = trailing?.let { content -> { content() } },
            labelAsHint = true,
            revealed = revealed,
            onRevealedChange = onRevealedChange,
            focusRequester = focusRequester,
        )
    }
}

/** A secret shown in the mono face, or as a quiet row of dots until revealed. */
@Composable
fun SecretValue(value: String, revealed: Boolean, modifier: Modifier = Modifier, style: TextStyle = SecretStyle) {
    Text(
        if (revealed) value else "•".repeat(value.length.coerceIn(8, 14)),
        style = style.copy(color = MaterialTheme.ext.textHigh, letterSpacing = if (revealed) style.letterSpacing else 2.sp),
        modifier = modifier.sensitiveData(),
    )
}

/**
 * Marks a secret on screen (a password, a one-time code, the master password field): only
 * accessibility tools that assist users (screen readers…) may read it, not every accessibility
 * service an app installs.
 */
fun Modifier.sensitiveData(): Modifier = semantics { isSensitiveData = true }

// ---- Strength -------------------------------------------------------------------------

/** Five segments and one line of text: "Good · 60 bits". */
@Composable
fun StrengthLine(result: PasswordStrength.Result, modifier: Modifier = Modifier, detail: String? = null) {
    val segments = when (result.level) {
        PasswordStrength.Level.Empty -> 0
        PasswordStrength.Level.Critical -> 1
        PasswordStrength.Level.Weak -> 2
        PasswordStrength.Level.Fair -> 3
        PasswordStrength.Level.Good -> 4
        PasswordStrength.Level.Strong -> 5
    }
    val ramp = MaterialTheme.ext.strength
    val color by animateColorAsState(ramp[(segments - 1).coerceIn(0, ramp.size - 1)], tween(250), label = "strength")
    Column(modifier) {
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.fillMaxWidth()) {
            repeat(5) { i ->
                val fill by animateFloatAsState(if (i < segments) 1f else 0f, tween(250), label = "seg$i")
                Box(
                    Modifier
                        .weight(1f)
                        .height(4.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(androidx.compose.ui.graphics.lerp(MaterialTheme.colorScheme.surfaceContainerHighest, color, fill)),
                )
            }
        }
        if (result.level != PasswordStrength.Level.Empty) {
            Row(Modifier.padding(top = 6.dp)) {
                result.level.labelRes()?.let { Text(stringResource(it), style = MaterialTheme.typography.labelMedium, color = color) }
                val bits = result.entropyBits.toInt()
                Text(
                    " · " + pluralStringResource(R.plurals.strength_about_bits, bits, bits) + (detail?.let { " — $it" } ?: ""),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.ext.textMed,
                )
            }
        }
    }
}

// ---- Time -----------------------------------------------------------------------------

/** The current time, updated every second while on screen. */
@Composable
fun rememberTicker(): Long {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            now = System.currentTimeMillis()
            delay(1000L - now % 1000L)
        }
    }
    return now
}

/** A thin ring that empties as a code's period runs out, with the seconds left inside. */
@Composable
fun CountdownRing(fraction: Float, secondsLeft: Int, size: Dp = 32.dp) {
    val urgent = secondsLeft <= 5
    val color = if (urgent) MaterialTheme.ext.danger else MaterialTheme.colorScheme.primary
    val track = MaterialTheme.colorScheme.surfaceContainerHighest
    val animated by animateFloatAsState(fraction, tween(900), label = "ring")
    Box(Modifier.size(size), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(size)) {
            val stroke = this.size.width * 0.11f
            drawArc(track, 0f, 360f, false, style = Stroke(stroke))
            drawArc(color, -90f, 360f * animated, false, style = Stroke(stroke, cap = StrokeCap.Round))
        }
        Text(
            secondsLeft.toString(),
            style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFamily, fontSize = (size.value * 0.32f).sp),
            color = if (urgent) MaterialTheme.ext.danger else MaterialTheme.ext.textMed,
        )
    }
}

// ---- Misc -----------------------------------------------------------------------------

/** A soft banner for a short explanation, warning or error. */
@Composable
fun InfoNote(text: String, modifier: Modifier = Modifier, icon: ImageVector? = null, tone: BadgeTone = BadgeTone.Neutral) {
    val (bg, fg) = when (tone) {
        BadgeTone.Neutral -> MaterialTheme.colorScheme.surfaceContainer to MaterialTheme.ext.textMed
        BadgeTone.Accent -> MaterialTheme.ext.accentSoft to MaterialTheme.colorScheme.onPrimaryContainer
        // A warning reads calmly: soft amber behind ordinary text; only the icon is amber.
        BadgeTone.Warn -> MaterialTheme.ext.warnSoft to MaterialTheme.ext.textHigh
        BadgeTone.Danger -> MaterialTheme.ext.dangerSoft to MaterialTheme.ext.danger
    }
    val iconTint = if (tone == BadgeTone.Warn) MaterialTheme.ext.warn else fg
    // Warnings always carry the warning sign.
    val shownIcon = icon ?: if (tone == BadgeTone.Warn) Icons.Filled.WarningAmber else null
    Row(
        modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium).background(bg).padding(14.dp),
        verticalAlignment = Alignment.Top,
    ) {
        if (shownIcon != null) {
            Icon(shownIcon, contentDescription = null, tint = iconTint, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(10.dp))
        }
        Text(text, style = MaterialTheme.typography.bodyMedium, color = fg)
    }
}

@Composable
fun EmptyState(icon: ImageVector, title: String, body: String, modifier: Modifier = Modifier, action: (@Composable () -> Unit)? = null) {
    Column(
        modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 48.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier.size(64.dp).clip(RoundedCornerShape(20.dp)).background(MaterialTheme.colorScheme.surfaceContainer),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = null, tint = MaterialTheme.ext.textMed, modifier = Modifier.size(28.dp))
        }
        Spacer(Modifier.height(16.dp))
        Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.ext.textHigh)
        Spacer(Modifier.height(4.dp))
        Text(
            body,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.ext.textMed,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        )
        if (action != null) {
            Spacer(Modifier.height(16.dp))
            action()
        }
    }
}

/** The page body column used under top bars: horizontal margins and bottom breathing room. */
@Composable
fun PageColumn(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(modifier.padding(horizontal = 16.dp).padding(bottom = 32.dp), content = content)
}
