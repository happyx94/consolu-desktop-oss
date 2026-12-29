package com.lulabs.consolu.desktop.ui.common

import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.TooltipArea
import androidx.compose.foundation.TooltipPlacement
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.awt.awtEventOrNull
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lulabs.consolu.desktop.ui.theme.LocalTokens
import com.lulabs.consolu.desktop.ui.theme.Tokens
import androidx.compose.runtime.setValue
import androidx.compose.ui.draw.drawWithContent

/**
 * Shared polish pieces (0.1.4): one spacing scale (4 / 8 px grid), short animations (≤ 150 ms), tooltips on every icon,
 * visible keyboard focus rings and accessible names on custom controls.
 */
object Ui {
    val xs = 4.dp
    val s = 8.dp
    val m = 12.dp
    val l = 16.dp
    val xl = 24.dp
    /** Every UI animation is at most this long. */
    const val ANIM_MS = 120
    fun <T> anim() = tween<T>(ANIM_MS)
}

/** Hover / keyboard tooltip in the app's colours (shows after 450 ms, below the pointer). */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun Tip(text: String, modifier: Modifier = Modifier, aboveWithin: androidx.compose.ui.unit.Dp? = null, content: @Composable () -> Unit) {
    val t = LocalTokens.current
    TooltipArea(
        tooltip = {
            Box(Modifier.widthIn(max = aboveWithin ?: TIP_MAX_W).background(if (t.dark) Color(0xFF2A313C) else Color(0xFF232A35), RoundedCornerShape(6.dp)).padding(horizontal = 8.dp, vertical = 4.dp)) {
                Text(text, color = Color(0xFFE9EDF2), fontSize = 12.sp)
            }
        },
        modifier = modifier, delayMillis = 450,
        // aboveWithin: above the item and no wider than it (the side rail: a tooltip to its right would land on the
        // terminal, a heavyweight Swing component that Compose can't draw over)
        tooltipPlacement = if (aboveWithin != null) TooltipPlacement.ComponentRect(anchor = androidx.compose.ui.Alignment.TopCenter, alignment = androidx.compose.ui.Alignment.TopCenter, offset = DpOffset(0.dp, (-4).dp))
            else InWindowCursorPlacement,
        content = content,
    )
}

/** A pointer tooltip is at most this wide; longer text (a long file name) wraps instead of running off the window. */
val TIP_MAX_W = 340.dp

/**
 * Below the pointer, like TooltipPlacement.CursorPoint, but always inside the window: pushed left at the right edge
 * (the Files panel's long names) and shown above the pointer at the bottom edge.
 */
@OptIn(ExperimentalFoundationApi::class)
private object InWindowCursorPlacement : TooltipPlacement {
    @Composable
    override fun positionProvider(cursorPosition: androidx.compose.ui.geometry.Offset): androidx.compose.ui.window.PopupPositionProvider {
        val gap = with(androidx.compose.ui.platform.LocalDensity.current) { 18.dp.roundToPx() }
        return androidx.compose.runtime.remember(cursorPosition, gap) {
            object : androidx.compose.ui.window.PopupPositionProvider {
                override fun calculatePosition(anchorBounds: androidx.compose.ui.unit.IntRect, windowSize: androidx.compose.ui.unit.IntSize,
                                               layoutDirection: androidx.compose.ui.unit.LayoutDirection, popupContentSize: androidx.compose.ui.unit.IntSize): androidx.compose.ui.unit.IntOffset {
                    val (x, y) = TipPlace.at(anchorBounds.left + cursorPosition.x.toInt(), anchorBounds.top + cursorPosition.y.toInt(), gap,
                        popupContentSize.width, popupContentSize.height, windowSize.width, windowSize.height)
                    return androidx.compose.ui.unit.IntOffset(x, y)
                }
            }
        }
    }
}

/** Where a pointer tooltip goes (pure; tested). */
object TipPlace {
    /** Top-left of a [w]×[h] tip for a pointer at ([cx], [cy]) in a [winW]×[winH] window: [gap] below, else above; clamped inside. */
    fun at(cx: Int, cy: Int, gap: Int, w: Int, h: Int, winW: Int, winH: Int): Pair<Int, Int> {
        val x = cx.coerceIn(0, maxOf(0, winW - w))
        var y = cy + gap
        if (y + h > winH) y = cy - h - gap / 3
        return x to y.coerceIn(0, maxOf(0, winH - h))
    }
}

/**
 * Keyboard vs pointer: focus rings show only while the user is driving the UI with the keyboard (like CSS
 * :focus-visible / Windows' focus visuals). Any mouse press switches rings off; any key other than a lone modifier
 * (Tab, arrows, Enter, a Ctrl+Shift shortcut that opened a card …) switches them back on. Fed from one AWT listener installed with the main window.
 */
object FocusVisible {
    var keyboard by androidx.compose.runtime.mutableStateOf(false)
        private set
    @Volatile private var installed = false
    fun install() {
        if (installed) return
        installed = true
        try {
            java.awt.Toolkit.getDefaultToolkit().addAWTEventListener({ e ->
                when (e) {
                    is java.awt.event.MouseEvent -> if (e.id == java.awt.event.MouseEvent.MOUSE_PRESSED && keyboard) keyboard = false
                    is java.awt.event.KeyEvent -> if (e.id == java.awt.event.KeyEvent.KEY_PRESSED && !keyboard && !isModifierOnly(e.keyCode)) keyboard = true
                }
            }, java.awt.AWTEvent.MOUSE_EVENT_MASK or java.awt.AWTEvent.KEY_EVENT_MASK)
        } catch (_: Throwable) { keyboard = true }
    }
    fun isModifierOnly(code: Int): Boolean = code == java.awt.event.KeyEvent.VK_SHIFT || code == java.awt.event.KeyEvent.VK_CONTROL ||
        code == java.awt.event.KeyEvent.VK_ALT || code == java.awt.event.KeyEvent.VK_META || code == java.awt.event.KeyEvent.VK_WINDOWS ||
        code == java.awt.event.KeyEvent.VK_ALT_GRAPH || code == java.awt.event.KeyEvent.VK_CAPS_LOCK
    fun isNavKey(code: Int): Boolean = code == java.awt.event.KeyEvent.VK_TAB || code == java.awt.event.KeyEvent.VK_UP ||
        code == java.awt.event.KeyEvent.VK_DOWN || code == java.awt.event.KeyEvent.VK_LEFT || code == java.awt.event.KeyEvent.VK_RIGHT ||
        code == java.awt.event.KeyEvent.VK_ENTER || code == java.awt.event.KeyEvent.VK_SPACE || code == java.awt.event.KeyEvent.VK_ESCAPE ||
        code == java.awt.event.KeyEvent.VK_HOME || code == java.awt.event.KeyEvent.VK_END
    /** Tests / harness: force a mode. */
    fun set(keyboardMode: Boolean) { keyboard = keyboardMode }
}

/** The focus colour: 3:1+ against the page in both themes (amber on dark; the darker accent text colour on light). */
val Tokens.focus: Color get() = if (dark) accent else accentText

/**
 * A 2 dp focus ring drawn 2 dp outside the element (so it also reads on filled accent buttons) while the element has
 * keyboard focus and the keyboard is driving ([FocusVisible]). Doesn't change layout.
 */
fun Modifier.focusRing(interaction: MutableInteractionSource, radius: Dp = 8.dp, outside: Boolean = true): Modifier = composed {
    val focused by interaction.collectIsFocusedAsState()
    focusRingIf(focused, radius, outside)
}

/** [focusRing] for elements that track their own focus (e.g. onFocusChanged). */
fun Modifier.focusRingIf(focused: Boolean, radius: Dp = 8.dp, outside: Boolean = true): Modifier = composed {
    val t = LocalTokens.current
    if (focused && FocusVisible.keyboard) {
        val c = t.focus; val bgc = t.bg
        this.drawWithContent {
            drawContent()
            val w = 2.dp.toPx(); val o = if (outside) 2.dp.toPx() + w / 2f else -w / 2f  // full-width rows: inside, lists clip
            drawRoundRect(c, topLeft = androidx.compose.ui.geometry.Offset(-o, -o),
                size = androidx.compose.ui.geometry.Size(size.width + 2 * o, size.height + 2 * o),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius((radius.toPx() + o).coerceAtLeast(0f)),
                style = androidx.compose.ui.graphics.drawscope.Stroke(w))
            if (!outside) {
                // inside a filled shape (selected segment, accent row) the ring could match the fill: a 1 dp page-colour
                // line inside it keeps it readable on any fill (Windows' two-tone focus visual)
                val i = w + 0.5.dp.toPx()
                drawRoundRect(bgc, topLeft = androidx.compose.ui.geometry.Offset(i, i),
                    size = androidx.compose.ui.geometry.Size(size.width - 2 * i, size.height - 2 * i),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius((radius.toPx() - i).coerceAtLeast(0f)),
                    style = androidx.compose.ui.graphics.drawscope.Stroke(1.dp.toPx()))
            }
        }
    } else this
}

/**
 * A 32 dp icon button with a tooltip ([label], plus [shortcut] when given), an accessible name, hover fill and a focus
 * ring. Disabled = 38 % alpha; [disabledTip] replaces the tooltip then (e.g. "Open a session first").
 */
@Composable
fun IconAction(
    icon: ImageVector, label: String, modifier: Modifier = Modifier, enabled: Boolean = true, shortcut: String? = null,
    disabledTip: String? = null, tint: Color? = null, size: Dp = 32.dp, onClick: () -> Unit,
) {
    val t = LocalTokens.current
    val src = remember { MutableInteractionSource() }
    val hovered by src.collectIsHoveredAsState()
    val tip = if (!enabled && disabledTip != null) disabledTip else if (shortcut != null) "$label  ($shortcut)" else label
    Tip(tip) {
        Box(
            modifier.size(size)
                .background(if (hovered && enabled) t.surface3 else Color.Transparent, RoundedCornerShape(8.dp))
                .focusRing(src)
                .hoverable(src)
                .clickable(interactionSource = src, indication = null, enabled = enabled, onClick = onClick)
                .semantics { contentDescription = label; role = Role.Button },
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, null, tint = (tint ?: t.muted).let { if (enabled) it else it.copy(alpha = 0.38f) }, modifier = Modifier.size(18.dp))
        }
    }
}

/** A small text button (28 dp) for row hover actions: "Connect", "Edit". */
@Composable
fun SmallAction(text: String, primary: Boolean = false, icon: ImageVector? = null, onClick: () -> Unit) {
    val t = LocalTokens.current
    val src = remember { MutableInteractionSource() }
    val hovered by src.collectIsHoveredAsState()
    val bg = when {
        primary -> if (hovered) t.accent else t.accent.copy(alpha = 0.92f)
        hovered -> t.surface3
        else -> t.surface2
    }
    Row(
        Modifier.background(bg, RoundedCornerShape(7.dp)).focusRing(src, 7.dp).hoverable(src)
            .clickable(interactionSource = src, indication = null, onClick = onClick)
            .semantics { role = Role.Button }
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) { Icon(icon, null, tint = if (primary) t.onAccent else t.text, modifier = Modifier.size(15.dp)); Spacer(Modifier.width(4.dp)) }
        Text(text, color = if (primary) t.onAccent else t.text, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}

/** A hover target (rows); [content] gets whether the pointer is over it. */
@Composable
fun HoverBox(modifier: Modifier = Modifier, content: @Composable (hovered: Boolean) -> Unit) {
    val src = remember { MutableInteractionSource() }
    val hovered by src.collectIsHoveredAsState()
    Box(modifier.hoverable(src)) { content(hovered) }
}

/** What a primary-button press on a list row does (pure; RowClicksTest). Uses the OS click count, so double-click speed follows Windows. */
object RowClicks {
    enum class Action { NONE, SELECT, OPEN }
    fun action(primary: Boolean, clickCount: Int): Action = when {
        !primary -> Action.NONE
        clickCount == 2 -> Action.OPEN   // exactly the second click: a triple click doesn't open twice
        clickCount > 2 -> Action.NONE
        else -> Action.SELECT
    }
    fun keyAction(key: androidx.compose.ui.input.key.Key): Action = when (key) {
        androidx.compose.ui.input.key.Key.Enter, androidx.compose.ui.input.key.Key.NumPadEnter -> Action.OPEN
        else -> Action.NONE
    }
}

/**
 * Row click handling that doesn't depend on Compose's double-tap timer: a primary press selects (and focuses) the
 * row, a second press within the OS double-click time opens it (once; a third press does nothing), Enter opens the
 * focused row. Presses a child button already consumed are ignored. Right-click is left to
 * ContextMenuArea. The press is not consumed, so hover / context menus keep working.
 */
fun Modifier.rowClicks(focus: androidx.compose.ui.focus.FocusRequester, onSelect: () -> Unit, onOpen: () -> Unit): Modifier =
    this.focusRequester(focus)
        .focusable()
        .onKeyEvent { e ->
            if (e.type == androidx.compose.ui.input.key.KeyEventType.KeyDown && RowClicks.keyAction(e.key) == RowClicks.Action.OPEN) { onOpen(); true } else false
        }
        .pointerInput(Unit) {
            awaitPointerEventScope {
                while (true) {
                    val ev = awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Main)
                    if (ev.type != androidx.compose.ui.input.pointer.PointerEventType.Press) continue
                    // a child button (hover Connect / Edit / ⋯) already handled this press: a double-click on it must not also open the row
                    if (ev.changes.any { it.isConsumed }) continue
                    val awt = ev.awtEventOrNull
                    val primary = ev.buttons.isPrimaryPressed && (awt == null || awt.button == java.awt.event.MouseEvent.BUTTON1)
                    when (RowClicks.action(primary, awt?.clickCount ?: 1)) {
                        RowClicks.Action.SELECT -> { onSelect(); try { focus.requestFocus() } catch (_: Exception) { } }
                        RowClicks.Action.OPEN -> onOpen()
                        RowClicks.Action.NONE -> {}
                    }
                }
            }
        }
