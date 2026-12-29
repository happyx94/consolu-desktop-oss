package com.lulabs.consolu.desktop.ui.common

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import com.lulabs.consolu.desktop.ui.theme.LocalTokens

/**
 * Where a menu opens next to its anchor, kept inside the window (pure; MenuPlacementTest):
 * below the anchor, left edges aligned; flips to end at the anchor's right edge when it would cross the window's
 * right edge, opens upwards when there's no room below, and finally clamps to the window with a [margin].
 */
object MenuPlacement {
    fun place(anchor: IntRect, window: IntSize, popup: IntSize, margin: Int = 4): IntOffset {
        var x = anchor.left
        if (x + popup.width > window.width - margin) x = anchor.right - popup.width
        var y = anchor.bottom
        if (y + popup.height > window.height - margin) {
            val up = anchor.top - popup.height
            y = if (up >= margin) up else window.height - margin - popup.height
        }
        x = x.coerceIn(margin, (window.width - margin - popup.width).coerceAtLeast(margin))
        y = y.coerceIn(margin, (window.height - margin - popup.height).coerceAtLeast(margin))
        return IntOffset(x, y)
    }
}

private object ClampedProvider : PopupPositionProvider {
    override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize): IntOffset =
        MenuPlacement.place(anchorBounds, windowSize, popupContentSize)
}

/**
 * Drop-in for Material's DropdownMenu that never spills past the window edge (the file ⋮ menu was clipped at the
 * right edge at 300 % in 0.1.3). Put it in a Box with the anchor; use Material DropdownMenuItem rows inside.
 */
@Composable
fun AppMenu(expanded: Boolean, onDismissRequest: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    if (!expanded) return
    val t = LocalTokens.current
    Popup(popupPositionProvider = ClampedProvider, onDismissRequest = onDismissRequest, properties = PopupProperties(focusable = true)) {
        Column(
            Modifier.probe("menu").width(IntrinsicSize.Max).widthIn(min = 168.dp, max = 320.dp)
                .shadow(8.dp, RoundedCornerShape(10.dp))
                .background(t.surface, RoundedCornerShape(10.dp))
                .border(1.dp, t.line, RoundedCornerShape(10.dp))
                .verticalScroll(rememberScrollState())
                .padding(vertical = 4.dp),
            content = content,
        )
    }
}
