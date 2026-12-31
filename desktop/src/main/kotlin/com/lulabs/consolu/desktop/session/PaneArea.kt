package com.lulabs.consolu.desktop.session

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import com.lulabs.consolu.desktop.i18n.tr
import com.lulabs.consolu.desktop.ui.common.probe
import com.lulabs.consolu.desktop.ui.theme.LocalTokens

/** Space between two panes: the divider you drag lives in it (nothing may be drawn over a heavyweight terminal). */
private val PANE_GAP = 6.dp
/** The focused pane's accent outline, drawn in the pane's own margin (around the terminal, never over it). */
private val PANE_EDGE = 1.5.dp

/** Places a child at exactly [r] (pixels) inside its parent. */
private fun Modifier.at(r: PaneRect): Modifier = layout { m, _ ->
    val p = m.measure(Constraints.fixed(r.w.coerceAtLeast(0), r.h.coerceAtLeast(0)))
    layout(r.w.coerceAtLeast(0), r.h.coerceAtLeast(0)) { p.place(r.x, r.y) }
}

/**
 * 0.1.19: the panes of one tab ([active] = the focused pane). A tab that was never split is one pane filling the area
 * (no outline, exactly as before). A split tab lays its panes out from its [PaneNode] tree with a [PANE_GAP] between
 * them; each pane is the usual [TerminalPane] (its own status strip, find bar and font size), the focused one with a
 * subtle accent outline. Each pane is keyed by its id, so splitting or closing a pane never re-creates the terminals
 * that stay; dividers sit in the gaps and can be dragged. A zoomed pane (Ctrl+Shift+Z) fills the whole area.
 */
@Composable
internal fun PaneArea(engine: SessionEngine, active: Tab) {
    val t = LocalTokens.current
    val group = active.group
    val tree = engine.layoutOf(group) ?: PaneNode.Leaf(active.id)
    val zoomed = engine.zoomedPane(group)?.takeIf { Panes.contains(tree, it) }
    val split = tree is PaneNode.Split
    val density = LocalDensity.current
    BoxWithConstraints(Modifier.fillMaxSize().probe("pane-area")) {
        val w = constraints.maxWidth
        val h = constraints.maxHeight
        val gap = with(density) { PANE_GAP.roundToPx() }
        val rects = if (!split) mapOf(active.id to PaneRect(0, 0, w, h)) else if (zoomed != null) mapOf(zoomed to PaneRect(0, 0, w, h)) else Panes.rects(tree, w, h, gap)
        for ((id, r) in rects) key(id) {
            val pane = engine.tabById(id)
            if (pane != null) {
                val focused = id == active.id
                val edge = when {
                    !split -> Modifier
                    focused && zoomed == null -> Modifier.border(PANE_EDGE,
                        (com.lulabs.consolu.desktop.ui.theme.hostTint(HostTints.colorOf(engine.stores, pane.host), t.dark) ?: t.accent).copy(alpha = 0.9f)).padding(PANE_EDGE)
                    else -> Modifier.border(PANE_EDGE, Color.Transparent).padding(PANE_EDGE)
                }
                Box(Modifier.at(r).probe("pane:$id").then(edge)
                    // a press on a pane's own chrome (status strip, connect card) focuses that pane; its terminal reports
                    // its own clicks ([TerminalView.onFocus])
                    .pointerInput(id) {
                        awaitPointerEventScope {
                            while (true) {
                                val e = awaitPointerEvent(PointerEventPass.Initial)
                                if (e.type == PointerEventType.Press && engine.activeId != id) engine.activate(id)
                            }
                        }
                    }) {
                    TerminalPane(engine, pane, if (focused) "term-pad" else "term-pad:$id")
                }
            }
        }
        if (split && zoomed == null) for (d in Panes.dividers(tree, w, h, gap)) key("div:" + d.path.joinToString("") { if (it) "b" else "a" }) {
            DividerHandle(engine, group, d, gap)
        }
    }
}

/** A drag handle in the gap between two panes: a hairline that turns accent on hover / drag, a resize pointer. */
@Composable
private fun DividerHandle(engine: SessionEngine, group: String, d: PaneDivider, gap: Int) {
    val t = LocalTokens.current
    val hover = remember { MutableInteractionSource() }
    val hovered by hover.collectIsHoveredAsState()
    var dragging by remember { mutableStateOf(false) }
    val cur by rememberUpdatedState(d)
    val across = d.dir == SplitDir.RIGHT
    val cursor = PointerIcon(java.awt.Cursor(if (across) java.awt.Cursor.E_RESIZE_CURSOR else java.awt.Cursor.N_RESIZE_CURSOR))
    val path = d.path.joinToString("") { if (it) "b" else "a" }
    Box(Modifier.at(d.rect).probe("pane-div:$group:$path")
        .hoverable(hover).pointerHoverIcon(cursor)
        .semantics { contentDescription = tr("pane.divider") }
        // 1.12.0: a double-click shares the split evenly again. Windows gives the release the press's click count even when
        // the mouse moved in between, so a click-then-drag must not count: only a release where it was pressed, no drag.
        .pointerInput(group, path, "even") {
            awaitPointerEventScope {
                var down: java.awt.Point? = null
                while (true) {
                    val e = awaitPointerEvent(PointerEventPass.Initial)
                    val m = e.nativeEvent as? java.awt.event.MouseEvent
                    if (e.type == PointerEventType.Press && m != null) down = m.point
                    val still = m != null && down != null && kotlin.math.abs(m.x - down!!.x) <= 3 && kotlin.math.abs(m.y - down!!.y) <= 3
                    if (e.type == PointerEventType.Release && m != null && m.clickCount == 2 && m.button == java.awt.event.MouseEvent.BUTTON1 && still && !dragging) {
                        engine.evenSplit(group, cur.path)
                        engine.tabById(engine.activeId)?.terminal?.focus()
                    }
                }
            }
        }
        .pointerInput(group, path) {
            detectDragGestures(
                onDragStart = { dragging = true },
                onDragEnd = { dragging = false; engine.tabById(engine.activeId)?.terminal?.focus() },
                onDragCancel = { dragging = false },
            ) { change, _ ->
                change.consume()
                val c = cur
                val ratio = if (across) (c.rect.x + change.position.x - c.area.x - gap / 2f) / (c.area.w - gap).coerceAtLeast(1)
                else (c.rect.y + change.position.y - c.area.y - gap / 2f) / (c.area.h - gap).coerceAtLeast(1)
                engine.setPaneRatio(group, c.path, ratio)
            }
        }, contentAlignment = Alignment.Center) {
        val line = if (hovered || dragging) t.accent else t.line
        if (across) Box(Modifier.width(if (hovered || dragging) 2.dp else 1.dp).fillMaxHeight().background(line))
        else Box(Modifier.height(if (hovered || dragging) 2.dp else 1.dp).fillMaxWidth().background(line))
    }
}
