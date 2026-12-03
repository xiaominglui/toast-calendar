package com.toastcalendar.app.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Rect as AndroidRect
import android.view.ActionMode
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalTextToolbar
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.TextToolbar
import androidx.compose.ui.platform.TextToolbarStatus

/**
 * Material3 1.2.1 hosts its sheet in a WindowManager panel without a DecorView.
 * A text field's normal startActionMode call therefore has no window to create it.
 * Let the Activity window create the real Android floating toolbar, with the sheet's
 * Compose view as its origin so selection geometry and scrolling stay in that window.
 */
@Composable
internal fun ProvideSheetTextToolbar(content: @Composable () -> Unit) {
    val view = LocalView.current
    val decor = remember(view) { view.context.findActivity()?.window?.decorView as? ViewGroup }
    val defaultToolbar = LocalTextToolbar.current
    val toolbar = remember(view, decor) { decor?.let { SheetTextToolbar(view, it) } }
    DisposableEffect(toolbar, view) {
        val observer = view.viewTreeObserver
        val focusListener = ViewTreeObserver.OnWindowFocusChangeListener { focused ->
            toolbar?.onWindowFocusChanged(focused)
        }
        observer.addOnWindowFocusChangeListener(focusListener)
        onDispose {
            toolbar?.hide()
            if (observer.isAlive) observer.removeOnWindowFocusChangeListener(focusListener)
        }
    }
    CompositionLocalProvider(LocalTextToolbar provides (toolbar ?: defaultToolbar), content = content)
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> if (baseContext !== this) baseContext.findActivity() else null
    else -> null
}

private class SheetTextToolbar(
    private val originatingView: View,
    private val windowDecor: ViewGroup,
) : TextToolbar {
    private var actionMode: ActionMode? = null
    private var selectionRect = Rect.Zero
    private var actions: Map<Int, () -> Unit> = emptyMap()

    override val status: TextToolbarStatus
        get() = if (actionMode == null) TextToolbarStatus.Hidden else TextToolbarStatus.Shown

    override fun showMenu(
        rect: Rect,
        onCopyRequested: (() -> Unit)?,
        onPasteRequested: (() -> Unit)?,
        onCutRequested: (() -> Unit)?,
        onSelectAllRequested: (() -> Unit)?,
    ) {
        selectionRect = rect
        actions = buildMap {
            onCopyRequested?.let { put(android.R.id.copy, it) }
            onPasteRequested?.let { put(android.R.id.paste, it) }
            onCutRequested?.let { put(android.R.id.cut, it) }
            onSelectAllRequested?.let { put(android.R.id.selectAll, it) }
        }
        if (actions.isEmpty()) {
            hide()
        } else if (actionMode == null && originatingView.isAttachedToWindow) {
            actionMode = windowDecor.startActionModeForChild(
                originatingView, callback, ActionMode.TYPE_FLOATING,
            )
            actionMode?.onWindowFocusChanged(originatingView.hasWindowFocus())
        } else {
            actionMode?.invalidate()
            actionMode?.invalidateContentRect()
        }
    }

    override fun hide() {
        val previous = actionMode
        actionMode = null
        previous?.finish()
    }

    fun onWindowFocusChanged(focused: Boolean) {
        actionMode?.onWindowFocusChanged(focused)
    }

    private val callback = object : ActionMode.Callback2() {
        override fun onCreateActionMode(mode: ActionMode, menu: Menu): Boolean {
            updateMenu(menu)
            return actions.isNotEmpty()
        }

        override fun onPrepareActionMode(mode: ActionMode, menu: Menu): Boolean {
            updateMenu(menu)
            return true
        }

        override fun onGetContentRect(mode: ActionMode, view: View, outRect: AndroidRect) {
            // Compose 1.6 supplies owner-local coordinates. Android converts them to
            // the screen through originatingView, including the sheet's IME offset.
            outRect.set(selectionRect.left.toInt(), selectionRect.top.toInt(),
                selectionRect.right.toInt(), selectionRect.bottom.toInt())
        }

        override fun onActionItemClicked(mode: ActionMode, item: MenuItem): Boolean {
            val action = actions[item.itemId] ?: return false
            action()
            // Selecting all changes the range, so keep the menu available for Copy
            // or Cut. Compose refreshes its bounds and callbacks with the new range.
            if (item.itemId != android.R.id.selectAll && actionMode === mode) hide()
            return true
        }

        override fun onDestroyActionMode(mode: ActionMode) {
            if (actionMode === mode) actionMode = null
        }
    }

    private fun updateMenu(menu: Menu) {
        val entries = listOf(
            android.R.id.copy to android.R.string.copy,
            android.R.id.paste to android.R.string.paste,
            android.R.id.cut to android.R.string.cut,
            android.R.id.selectAll to android.R.string.selectAll,
        )
        entries.forEachIndexed { order, (id, title) ->
            if (id !in actions) menu.removeItem(id)
            else if (menu.findItem(id) == null) {
                menu.add(Menu.NONE, id, order, title).setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM)
            }
        }
    }
}
