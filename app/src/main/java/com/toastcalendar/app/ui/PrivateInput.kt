package com.toastcalendar.app.ui

import com.toastcalendar.app.R
import com.toastcalendar.app.localization.uiText

import android.content.ClipData
import android.content.ClipDescription
import android.os.PersistableBundle
import android.view.inputmethod.EditorInfo
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.Clipboard
import androidx.compose.ui.platform.ClipboardManager
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.PlatformTextInputMethodRequest
import androidx.compose.ui.text.AnnotatedString

@Suppress("DEPRECATION") // Value-based fields still consume the legacy clipboard local.
@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun PrivateInput(content: @Composable () -> Unit) {
    val clipboard = LocalClipboard.current
    val legacy = LocalClipboardManager.current
    val sensitive = remember(clipboard) {
        object : Clipboard by clipboard {
            override suspend fun setClipEntry(clipEntry: ClipEntry?) {
                clipEntry?.clipData?.markSensitive()
                clipboard.setClipEntry(clipEntry)
            }
        }
    }
    val legacySensitive = remember(legacy) {
        object : ClipboardManager by legacy {
            override fun setText(annotatedString: AnnotatedString) {
                setClip(ClipEntry(ClipData.newPlainText(uiText(R.string.loc_private_input_caf623e8, "私密内容"), annotatedString.text)))
            }
            override fun setClip(clipEntry: ClipEntry?) {
                clipEntry?.clipData?.markSensitive()
                legacy.setClip(clipEntry)
            }
        }
    }
    CompositionLocalProvider(LocalClipboard provides sensitive, LocalClipboardManager provides legacySensitive) {
        NoPersonalizedLearning(content)
    }
}

private fun ClipData.markSensitive() {
    description.extras = (description.extras ?: PersistableBundle()).apply {
        putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun NoPersonalizedLearning(content: @Composable () -> Unit) {
    InterceptPlatformTextInput(
        interceptor = { request, session ->
            session.startInputMethod(PlatformTextInputMethodRequest { attributes ->
                request.createInputConnection(attributes).also {
                    attributes.imeOptions = attributes.imeOptions or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
                }
            })
        },
        content = content,
    )
}
