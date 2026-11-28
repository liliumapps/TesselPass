package com.liliumapps.tesselpass.ui.design

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.unit.Velocity
import com.liliumapps.tesselpass.ui.theme.ext

/**
 * The one ModalBottomSheet in the app; every sheet is built on it. What scrolls inside may never
 * move the sheet when it runs out at the bottom: given the rest of a fling, the sheet nudges and
 * settles again, which flickers. Pulling down from the top still reaches it, to close it.
 * `SheetsTest` keeps every sheet on this.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QpModalSheet(onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.ext.appBackground,
    ) {
        val keepSheetStill = remember { KeepSheetStill() }
        Column(modifier = Modifier.nestedScroll(keepSheetStill), content = content)
    }
}

/** Takes what the content leaves of an upward scroll or fling, so the sheet never moves for it. */
private class KeepSheetStill : NestedScrollConnection {
    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset =
        if (available.y < 0f) Offset(0f, available.y) else Offset.Zero

    override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity =
        if (available.y < 0f) Velocity(0f, available.y) else Velocity.Zero
}
