package com.toastcalendar.app.ui

import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SheetState
import androidx.compose.material3.SheetValue
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState

@OptIn(ExperimentalMaterial3Api::class)
internal class DraftSheet(
    val state: SheetState,
    val onDismissRequest: () -> Unit,
)

/** Keeps the sheet and its window callbacks stable while the form's draft changes. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun rememberDraftSheet(
    hasUnsavedChanges: Boolean,
    onDiscardRequested: () -> Unit,
    onDismiss: () -> Unit,
): DraftSheet {
    val currentDirty = rememberUpdatedState(hasUnsavedChanges)
    val currentDiscardRequest = rememberUpdatedState(onDiscardRequested)
    val currentDismiss = rememberUpdatedState(onDismiss)
    // Material3 1.2.1 uses this callback as a rememberSaveable input. Capturing the
    // changing dirty Boolean directly resets SheetState to Hidden and replays show().
    val confirmValueChange: (SheetValue) -> Boolean = remember {
        { target ->
            if (target == SheetValue.Hidden && currentDirty.value) {
                currentDiscardRequest.value()
                false
            } else true
        }
    }
    val state = rememberModalBottomSheetState(
        skipPartiallyExpanded = true,
        confirmValueChange = confirmValueChange,
    )
    return remember(state) {
        DraftSheet(state) {
            // That Material3 version also retains the initial popup dismiss callback.
            // Read current handlers here so Back and scrim taps use the latest draft.
            if (currentDirty.value) currentDiscardRequest.value() else currentDismiss.value()
        }
    }
}
