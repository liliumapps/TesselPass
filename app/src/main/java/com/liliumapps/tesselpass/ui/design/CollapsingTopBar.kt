package com.liliumapps.tesselpass.ui.design

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.lerp
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import com.liliumapps.tesselpass.ui.theme.ext

private val CollapsedHeight = 64.dp
private val ExpandedHeight = 116.dp

/**
 * A large title that shrinks and slides into the toolbar as the content scrolls. Unlike the
 * Material large bar (which cross-fades a second, small title in), there is one title whose
 * size and position follow the scroll exactly, so the motion is continuous.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CollapsingTopBar(
    title: String,
    scrollBehavior: TopAppBarScrollBehavior?,
    navigation: (@Composable () -> Unit)? = null,
    containerColor: Color = MaterialTheme.ext.appBackground,
    contentColor: Color = MaterialTheme.ext.textHigh,
    titleColor: Color = contentColor,
    /** The expanded title's style; it shrinks to titleLarge as it collapses. */
    expandedTitleStyle: TextStyle = MaterialTheme.typography.headlineMedium,
    titleStart: Dp = 16.dp,
    actions: @Composable RowScope.() -> Unit = {},
) {
    val density = LocalDensity.current
    val state = scrollBehavior?.state
    val limit = with(density) { -(ExpandedHeight - CollapsedHeight).toPx() }
    SideEffect { if (state != null && state.heightOffsetLimit != limit) state.heightOffsetLimit = limit }
    val fraction = state?.collapsedFraction ?: 0f
    val height: Dp = with(density) { ExpandedHeight + (state?.heightOffset ?: 0f).toDp() }
    var actionsWidth by remember { mutableIntStateOf(0) }
    val actionsDp = with(density) { actionsWidth.toDp() }

    val bigStyle = expandedTitleStyle
    val smallStyle = MaterialTheme.typography.titleLarge.copy(fontWeight = bigStyle.fontWeight ?: MaterialTheme.typography.titleLarge.fontWeight)
    val style = lerp(bigStyle, smallStyle, fraction).copy(color = titleColor)
    // Where the title sits: under the toolbar when expanded, inside it when collapsed.
    val startCollapsed = if (navigation != null) 56.dp else titleStart
    val start = lerp(titleStart, startCollapsed, fraction)
    // Collapsed, the title is centred on the toolbar row using its real height (the line
    // height differs from the font size), so it lines up with the icons beside it.
    var titleHeight by remember { mutableIntStateOf(0) }
    val titleHeightDp = with(density) { titleHeight.toDp() }
    val expandedTop = CollapsedHeight + 6.dp
    val collapsedTop = (CollapsedHeight - titleHeightDp) / 2
    val top = lerp(expandedTop, collapsedTop, fraction)
    val end = lerp(16.dp, actionsDp + 8.dp, fraction)

    Box(
        Modifier
            .fillMaxWidth()
            .background(containerColor)
            .windowInsetsPadding(TopAppBarDefaults.windowInsets)
            .height(height),
    ) {
        CompositionLocalProvider(LocalContentColor provides contentColor) {
            Row(Modifier.fillMaxWidth().height(CollapsedHeight).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                if (navigation != null) navigation()
                Box(Modifier.weight(1f))
                Row(Modifier.onSizeChanged { actionsWidth = it.width }, verticalAlignment = Alignment.CenterVertically, content = actions)
            }
        }
        Text(
            title,
            style = style,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .onSizeChanged { titleHeight = it.height }
                .offset(x = start, y = top)
                .padding(end = start + end),
        )
    }
}
