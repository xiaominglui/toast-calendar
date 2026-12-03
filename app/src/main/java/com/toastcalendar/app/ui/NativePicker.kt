package com.toastcalendar.app.ui

import android.app.Dialog
import android.view.WindowManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember

/** Native picker windows need their own secure flag and must close when the private UI locks. */
@Composable
internal fun rememberNativePicker(): (Dialog) -> Unit {
    val privateSpace = LocalPrivateSpace.current
    val active = remember { arrayOfNulls<Dialog>(1) }
    DisposableEffect(Unit) {
        onDispose { active[0]?.dismiss(); active[0] = null }
    }
    return remember(privateSpace) {
        { dialog ->
            active[0]?.dismiss()
            if (privateSpace) dialog.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            active[0] = dialog
            dialog.setOnDismissListener { if (active[0] === dialog) active[0] = null }
            dialog.show()
        }
    }
}

@Composable
internal fun nativeDialogTheme(): Int = when {
    LocalPrivateSpace.current && LocalToastPalette.current.dark -> com.toastcalendar.app.R.style.Theme_ToastCalendar_PickerPrivateDark
    LocalPrivateSpace.current -> com.toastcalendar.app.R.style.Theme_ToastCalendar_PickerPrivate
    LocalToastPalette.current.dark -> com.toastcalendar.app.R.style.Theme_ToastCalendar_PickerDark
    LocalToastPalette.current.toasted -> com.toastcalendar.app.R.style.Theme_ToastCalendar_PickerToast
    else -> com.toastcalendar.app.R.style.Theme_ToastCalendar_PickerLight
}
