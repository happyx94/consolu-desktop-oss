package com.lulabs.consolu.desktop.ui.common

import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import java.awt.Rectangle
import java.util.concurrent.ConcurrentHashMap

/**
 * Element bounds for the screen-check harness (UiBShots): off unless -Dconsolu.uiprobe=1, then named elements report
 * their window-relative pixel bounds so real mouse clicks / wheel events can be aimed at them.
 */
object UiProbe {
    val enabled: Boolean = System.getProperty("consolu.uiprobe") == "1"
    val rects = ConcurrentHashMap<String, Rectangle>()
    /** Text shown by a probed element (harness reads, e.g. a host card's status line). */
    val texts = ConcurrentHashMap<String, String>()
    /** Probed elements in the composition right now ([ProbeShown]; harness: shown / gone). */
    val shown: MutableSet<String> = ConcurrentHashMap.newKeySet()
}

/** Marks [name] as shown while this is composed (harness only; no-op unless -Dconsolu.uiprobe=1). */
@androidx.compose.runtime.Composable
fun ProbeShown(name: String) {
    if (!UiProbe.enabled) return
    androidx.compose.runtime.DisposableEffect(name) { UiProbe.shown += name; onDispose { UiProbe.shown -= name } }
}

fun Modifier.probe(name: String): Modifier = if (!UiProbe.enabled) this else this.onGloballyPositioned {
    val p = it.positionInWindow()   // unclipped, so off-screen / spilling elements report where they really are
    UiProbe.rects[name] = Rectangle(p.x.toInt(), p.y.toInt(), it.size.width, it.size.height)
}
