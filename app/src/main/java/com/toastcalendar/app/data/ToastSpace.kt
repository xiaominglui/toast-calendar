package com.toastcalendar.app.data

import com.toastcalendar.app.R
import com.toastcalendar.app.localization.uiText

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences

enum class ToastSpace(private val localizedLabel: () -> String) {
    ORDINARY({ uiText(R.string.loc_toast_space_cc54d9dd, "普通空间") }),
    PRIVATE({ uiText(R.string.loc_toast_space_da5e33b4, "私密空间") });

    val label: String get() = localizedLabel()


    val other get() = if (this == ORDINARY) PRIVATE else ORDINARY
    val isPrivate get() = this == PRIVATE

    fun preferences(context: Context, name: String): SharedPreferences =
        context.applicationContext.getSharedPreferences(if (isPrivate) "private_$name" else name, Context.MODE_PRIVATE)

    fun context(context: Context): Context =
        if (isPrivate) PrivateSpaceContext(context.applicationContext) else context.applicationContext
}

private class PrivateSpaceContext(context: Context) : ContextWrapper(context) {
    override fun getSharedPreferences(name: String, mode: Int) = ToastSpace.PRIVATE.preferences(baseContext, name)
    override fun getApplicationContext(): Context = this
}

internal val Context.toastSpace: ToastSpace
    get() = if (applicationContext is PrivateSpaceContext) ToastSpace.PRIVATE else ToastSpace.ORDINARY

internal const val EXTRA_PRIVATE_SPACE = "toast_private_space"
