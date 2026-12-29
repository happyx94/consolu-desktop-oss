package com.lulabs.consolu.desktop.discovery

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import javax.swing.SwingUtilities

/**
 * Session cache of the last scan (Compose state). Scans run on a background thread, never block the UI and never
 * overlap; Hosts asks for one when the last is older than [STALE_MS]. Results live only in memory for this run.
 *
 * 0.1.18: [progress] while scanning, [cancel] (Stop: the running scan ends at once, the last list stays), and
 * [enabled] — false (Settings → Find hosts on my network: Off) cancels the running scan, clears the list and refuses
 * new scans, so no discovery traffic leaves this PC at all.
 */
object DiscoveryState {
    const val STALE_MS = 60_000L

    var found by mutableStateOf<List<Found>>(emptyList()); private set
    var scanning by mutableStateOf(false); private set
    /** A scan has finished at least once this session (before that, an empty list means "not looked yet"). */
    var scanned by mutableStateOf(false); private set
    /** The section is open (per session; it starts folded). */
    var expanded by mutableStateOf(false)
    /** Addresses checked / to check in the running scan (0 / 0 before the sweep starts). */
    var checked by mutableStateOf(0); private set
    var total by mutableStateOf(0); private set
    /** 0..1 for the running scan. */
    val progress: Float get() = if (total <= 0) 0f else (checked.toFloat() / total).coerceIn(0f, 1f)
    @Volatile var lastScanMs = 0L; private set

    /** Scanner (tests / harness inject fake results here; the app uses the real network scan). */
    @Volatile var scanner: (ScanControl) -> List<Found> = { c -> Discovery.scan(control = c) }

    /** Off = no scans at all (kept in step with Settings by AppState). */
    @Volatile var enabled = true
        private set

    /** Scans started this session (tests / harness). */
    @Volatile var started = 0
        private set

    private var current: ScanControl? = null
    private var generation = 0

    fun setEnabled(on: Boolean) {
        onEdt {
            enabled = on
            if (!on) { cancel(); found = emptyList(); scanned = false; lastScanMs = 0L }
        }
    }

    fun scanIfStale(now: Long = System.currentTimeMillis()) { if (!scanning && now - lastScanMs > STALE_MS) scan() }

    fun scan() {
        if (scanning || !enabled) return
        scanning = true
        started++
        checked = 0; total = 0
        val gen = ++generation
        var lastPost = 0L
        val control = ScanControl { d, t ->
            val now = System.nanoTime()
            // ≤ 10 UI updates a second, plus the last one
            if (d >= t || now - lastPost > 100_000_000L) {
                lastPost = now
                SwingUtilities.invokeLater { if (gen == generation && scanning) { checked = d; total = t } }
            }
        }
        current = control
        val run = scanner
        Thread({
            val r = try { run(control) } catch (_: Throwable) { emptyList() }
            SwingUtilities.invokeLater {
                if (gen != generation || control.cancelled) return@invokeLater   // stopped: keep the last list
                found = r; scanned = true; scanning = false; current = null; lastScanMs = System.currentTimeMillis()
            }
        }, "consolu-discovery").apply { isDaemon = true; priority = Thread.NORM_PRIORITY - 1 }.start()
    }

    /** Stop: ends the running scan now (sockets closed, nothing more sent); the list from the last finished scan stays. */
    fun cancel() {
        val c = current ?: return
        current = null
        generation++
        c.cancel()
        scanning = false
        checked = 0; total = 0
    }

    /** Forget everything (tests). */
    fun reset() {
        current?.cancel(); current = null; generation++
        found = emptyList(); scanned = false; scanning = false; lastScanMs = 0L; expanded = false; checked = 0; total = 0; enabled = true
    }

    private fun onEdt(f: () -> Unit) { if (SwingUtilities.isEventDispatchThread()) f() else SwingUtilities.invokeLater(f) }
}
