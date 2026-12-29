package com.lulabs.consolu.desktop.ui.common

import androidx.compose.runtime.Composable
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.platform.PlatformTextInputInterceptor

/**
 * Whether the keyboard is in a text field (0.1.19): a Compose field of the main window (tab rename, Files path,
 * Settings inputs …) has an open text input session, or a Swing text component (the terminal's find bar) owns the AWT
 * focus. The window's key handler then leaves keys a field uses itself (Ctrl+Shift+Z = redo, Alt+Arrow) to the field.
 */
object TextFocus {
    @Volatile private var sessions = 0

    fun typing(): Boolean = sessions > 0 ||
        java.awt.KeyboardFocusManager.getCurrentKeyboardFocusManager().focusOwner is javax.swing.text.JTextComponent

    /** Counts the text input sessions started inside [content] (every Compose text field asks for one while focused). */
    @OptIn(ExperimentalComposeUiApi::class)
    @Composable
    fun Track(content: @Composable () -> Unit) {
        InterceptPlatformTextInput(interceptor = PlatformTextInputInterceptor { request, next ->
            sessions++
            try { next.startInputMethod(request) } finally { sessions-- }
        }, content = content)
    }
}
