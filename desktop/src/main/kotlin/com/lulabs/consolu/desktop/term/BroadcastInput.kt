package com.lulabs.consolu.desktop.term

/** 0.1.20 Type into all tabs: the pure parts (BroadcastInputTest). */
object BroadcastInput {
    /**
     * Bytes the terminal sends for the mouse (X10 `ESC [ M`, SGR `ESC [ <`) or focus changes (`ESC [ I` / `ESC [ O`)
     * while a program asked for them: they're about this screen, not text to repeat in other tabs.
     */
    fun isReport(s: String): Boolean = s.startsWith("\u001b[M") || s.startsWith("\u001b[<") || s == "\u001b[I" || s == "\u001b[O"

    /**
     * 0.1.21: Esc pressed [ESC_STOP_PRESSES] times in a row within [ESC_STOP_MS] stops typing into all tabs. Three, not two:
     * vim users hit Esc twice out of habit, and that must keep going to every tab.
     */
    const val ESC_STOP_PRESSES = 3
    const val ESC_STOP_MS = 900L
}

/**
 * Esc · Esc · Esc: true on the [presses]-th Esc in a row when the first and the last are at most [windowMs] apart; anything
 * typed between resets it, and so does a stop (the next Esc starts over).
 */
class EscStop(private val presses: Int = BroadcastInput.ESC_STOP_PRESSES, private val windowMs: Long = BroadcastInput.ESC_STOP_MS) {
    private val times = ArrayDeque<Long>()

    fun input(text: String, now: Long = System.currentTimeMillis()): Boolean {
        if (text != "\u001b") { times.clear(); return false }
        times.addLast(now)
        while (times.size > presses) times.removeFirst()
        // presses too far apart: drop the old ones from the front until the run fits the window again
        while (times.size > 1 && now - times.first() !in 0..windowMs) times.removeFirst()
        if (times.size < presses) return false
        times.clear()
        return true
    }

    fun reset() { times.clear() }
}
