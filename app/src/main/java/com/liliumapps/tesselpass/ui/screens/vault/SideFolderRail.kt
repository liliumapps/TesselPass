package com.liliumapps.tesselpass.ui.screens.vault

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.liliumapps.tesselpass.R
import com.liliumapps.tesselpass.domain.Folder
import com.liliumapps.tesselpass.ui.asString
import com.liliumapps.tesselpass.ui.theme.ext
import com.liliumapps.tesselpass.ui.theme.folderDotColor

/**
 * Full-height left-side notebook index rail (Pro):
 * - Dark-accent rail strip spanning full screen height.
 * - Inactive tabs sit softly in muted text on the dark-accent rail (zero border noise).
 * - Selected tab pops into a clean white (Light) or dark (Dark) pill with colored accent text.
 * - Tight spacing, bottom-aligned when few folders, seamless fades into the rail background.
 * - Sticky Favorites (star) pill at the bottom.
 */
@Composable
fun SideFolderRail(
    state: VaultListUiState,
    selectedPage: Int,
    favoritesActive: Boolean,
    onSelectTab: (FolderTab) -> Unit,
    onToggleFavorites: () -> Unit,
    onLongPressFolder: (Folder) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val haptics = LocalHapticFeedback.current
    val isDark = MaterialTheme.ext.isDark
    val vaultAccent = MaterialTheme.colorScheme.primary
    // Recessed gutter: simply a slightly darker neutral version of the page background (no accent color, no dots).
    val railBg = if (isDark) Color(0xFF0A0B0C) else Color(0xFFECE9E1)
    // Unselected neutral pill: calm step on the recessed gutter.
    val neutralIdlePillBg = if (isDark) Color(0xFF15181A) else Color(0xFFE0DDD4)
    // Selected pill ALWAYS matches the exact page background so it connects seamlessly into the list.
    val activePillBg = MaterialTheme.ext.appBackground
    val softText = if (isDark) Color(0xFFA2A7A9) else Color(0xFF4E5054)
    val starColor = if (isDark) Color(0xFFF6BB5E) else Color(0xFFB87400)
    val tabs = state.tabs
    // When there are only a few folders, give each tab more breathing room and show the Favorites label too.
    val spacious = tabs.size <= 7

    Column(
        modifier = modifier
            .width(40.dp)
            .fillMaxHeight()
            .systemGestureExclusion()
            .background(railBg)
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(bottom = 14.dp),
        horizontalAlignment = Alignment.End,
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
        ) {
            val scrollState = rememberScrollState()
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(scrollState)
                    .defaultMinSize(minHeight = maxHeight)
                    .padding(top = 0.dp, bottom = 12.dp, start = 5.dp, end = 0.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp, Alignment.Bottom),
                horizontalAlignment = Alignment.End,
            ) {
                tabs.forEachIndexed { index, tab ->
                    val isSelected = index == selectedPage && !favoritesActive
                    val folder = (tab as? FolderTab.In)?.let { t -> state.folders.firstOrNull { it.id == t.folderId } }
                    val hasFolderColor = folder != null && folder.colorIndex != 0
                    val rawColor = when {
                        hasFolderColor -> folderDotColor(folder!!.colorIndex)
                        tab == FolderTab.None -> Color(0xFF8C939C)
                        else -> vaultAccent
                    }
                    // Unselected pill: clearly visible folder color tint if set, otherwise calm neutral pill.
                    val pillIdleBg = if (hasFolderColor) {
                        lerp(neutralIdlePillBg, rawColor, if (isDark) 0.30f else 0.38f)
                    } else {
                        neutralIdlePillBg
                    }
                    val activeTextColor = if (isDark) rawColor else lerp(rawColor, Color.Black, 0.28f)
                    val label = state.tabLabel(tab).asString()
                    NotebookTabPill(
                        label = label,
                        dotColor = rawColor,
                        activeTextColor = activeTextColor,
                        selected = isSelected,
                        spacious = spacious,
                        idlePillBg = pillIdleBg,
                        activePillBg = activePillBg,
                        softText = softText,
                        onClick = {
                            if (!scrollState.isScrollInProgress) {
                                if (favoritesActive) onToggleFavorites()
                                onSelectTab(tab)
                            }
                        },
                        onLongPress = folder?.let { f ->
                            {
                                if (!scrollState.isScrollInProgress) {
                                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                    onLongPressFolder(f)
                                }
                            }
                        },
                    )
                }
            }
            // Seamless top & bottom fades matching the accent spine so scrolled tabs dissolve cleanly.
            Box(
                Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .height(16.dp)
                    .background(Brush.verticalGradient(0f to railBg, 1f to railBg.copy(alpha = 0f))),
            )
            Box(
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .height(18.dp)
                    .background(Brush.verticalGradient(0f to railBg.copy(alpha = 0f), 1f to railBg)),
            )
        }

        // Sticky Favorites pill at the bottom of the rail — shows label beside icon when there are few folders.
        val favBg = if (favoritesActive) activePillBg else neutralIdlePillBg
        val favFg = if (favoritesActive) starColor else softText
        val favShape = RoundedCornerShape(topStart = 12.dp, bottomStart = 12.dp)
        Column(
            modifier = Modifier
                .padding(start = 5.dp)
                .fillMaxWidth()
                .defaultMinSize(minHeight = if (spacious) 78.dp else 40.dp)
                .clip(favShape)
                .background(favBg)
                .semantics { selected = favoritesActive }
                .clickable(role = Role.Button, onClickLabel = stringResource(R.string.vault_favourites)) {
                    onToggleFavorites()
                }
                .padding(vertical = if (spacious) 10.dp else 8.dp, horizontal = 2.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterVertically),
        ) {
            Icon(
                imageVector = if (favoritesActive) Icons.Filled.Star else Icons.Outlined.StarBorder,
                contentDescription = stringResource(R.string.vault_favourites),
                tint = favFg,
                modifier = Modifier.size(16.dp),
            )
            if (spacious) {
                Text(
                    text = stringResource(R.string.vault_favourites),
                    color = favFg,
                    fontSize = 10.sp,
                    fontWeight = if (favoritesActive) FontWeight.Bold else FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .verticalLabel()
                        .graphicsLayer { rotationZ = -90f },
                )
            }
        }
    }
}

@Composable
private fun NotebookTabPill(
    label: String,
    dotColor: Color,
    activeTextColor: Color,
    selected: Boolean,
    spacious: Boolean,
    idlePillBg: Color,
    activePillBg: Color,
    softText: Color,
    onClick: () -> Unit,
    onLongPress: (() -> Unit)? = null,
) {
    val bg = if (selected) activePillBg else idlePillBg
    val textColor = if (selected) activeTextColor else softText
    // Rounded on the left, flush into the list page on the right (notebook divider tab).
    val shape = RoundedCornerShape(topStart = 12.dp, bottomStart = 12.dp)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = if (spacious) 88.dp else 56.dp)
            .clip(shape)
            .background(bg)
            .semantics { this.selected = selected }
            .pointerInput(onClick, onLongPress) {
                detectTapGestures(
                    onTap = { onClick() },
                    onLongPress = onLongPress?.let { lp -> { lp() } },
                )
            }
            .padding(vertical = if (spacious) 14.dp else 10.dp, horizontal = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterVertically),
    ) {
        Box(
            Modifier
                .size(if (selected) 5.dp else 4.dp)
                .clip(CircleShape)
                .background(if (selected) activeTextColor else dotColor.copy(alpha = 0.88f)),
        )
        Text(
            text = label,
            color = textColor,
            fontSize = 10.5.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .verticalLabel()
                .graphicsLayer { rotationZ = -90f },
        )
    }
}

/** Measures a composable rotated 90 degrees so vertical tab text takes exact vertical space. */
private fun Modifier.verticalLabel() = layout { measurable, constraints ->
    val placeable = measurable.measure(
        constraints.copy(
            minWidth = 0,
            maxWidth = 84.dp.roundToPx(),
            minHeight = 0,
            maxHeight = constraints.maxWidth,
        ),
    )
    layout(placeable.height, placeable.width) {
        placeable.place(
            x = -(placeable.width / 2 - placeable.height / 2),
            y = -(placeable.height / 2 - placeable.width / 2),
        )
    }
}
