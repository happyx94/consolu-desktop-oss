package com.lulabs.consolu.desktop.term

/**
 * 1.3.0: OSC 52 clipboard writes (`ESC ] 52 ; c ; <base64> BEL` or `… ESC \`), the way tmux (`set-clipboard on`),
 * Neovim, Vim's osc52 plugins and many CLIs copy to the clipboard of the PC you're sitting at.
 *
 * Sits between the SSH channel and the terminal emulator ([SshTtyConnector]): every OSC 52 sequence is taken out of the
 * stream (the emulator never sees it), and a write calls [onCopy] with the decoded text. Everything else passes through
 * unchanged, including sequences split across reads. A clipboard *read* (`?`) is never answered: a remote program can
 * put text on the clipboard, but never see what's on it.
 *
 * Pure and single-threaded (one instance per connector, used from its read thread); Osc52FilterTest.
 */
class Osc52Filter(
    private val maxBase64Chars: Int = MAX_BASE64,
    private val onCopy: (String) -> Unit,
) {
    private enum class St { TEXT, PREFIX, BODY, BODY_ESC }

    private var st = St.TEXT
    /** How many chars of [START] matched so far (in [St.PREFIX]). */
    private var matched = 0
    private val body = StringBuilder()
    private var overflow = false

    /** Number of writes passed to [onCopy] (tests). */
    var copies = 0
        private set

    /**
     * Filters [n] chars of [buf] from [off]; returns the chars to hand to the emulator (may be empty while a sequence is
     * still arriving). A prefix that turns out not to be OSC 52 comes back out unchanged.
     */
    fun filter(buf: CharArray, off: Int, n: Int): String {
        val out = StringBuilder(n)
        for (i in off until off + n) step(buf[i], out)
        return out.toString()
    }

    /** Nothing held back and no ESC in the chunk: it can go through as is (the common case, no copying). */
    fun passesThrough(buf: CharArray, off: Int, n: Int): Boolean {
        if (st != St.TEXT) return false
        for (i in off until off + n) if (buf[i] == ESC) return false
        return true
    }

    /** At the end of the stream: a held-back prefix (`ESC`, `ESC ]5` …) that never became OSC 52 comes back out. */
    fun flush(): String {
        val held = if (st == St.PREFIX) START.substring(0, matched) else ""
        st = St.TEXT; matched = 0; body.setLength(0)
        return held
    }

    fun filter(s: String): String = s.toCharArray().let { filter(it, 0, it.size) }

    private fun step(c: Char, out: StringBuilder) {
        when (st) {
            St.TEXT -> if (c == ESC) { st = St.PREFIX; matched = 1 } else out.append(c)
            St.PREFIX -> when {
                c == START[matched] -> { matched++; if (matched == START.length) { st = St.BODY; body.setLength(0); overflow = false } }
                else -> {
                    // not ours: give back what was held, then look at this char afresh (it may start a new ESC)
                    out.append(START, 0, matched)
                    st = St.TEXT; matched = 0
                    step(c, out)
                }
            }
            St.BODY -> when (c) {
                BEL, ST8 -> finish()
                ESC -> st = St.BODY_ESC
                CAN, SUB -> { st = St.TEXT; body.setLength(0) } // cancelled: drop it
                else -> if (body.length < maxBase64Chars + 8) body.append(c) else overflow = true
            }
            St.BODY_ESC -> if (c == '\\') finish() else {
                // ESC inside the body starts a new sequence: this one is dropped unfinished
                st = St.TEXT; body.setLength(0)
                step(ESC, out); step(c, out)
            }
        }
    }

    private fun finish() {
        st = St.TEXT
        val s = body.toString(); body.setLength(0)
        if (overflow) return
        val semi = s.indexOf(';')
        if (semi < 0) return
        val data = s.substring(semi + 1)
        val text = decode(data, maxBase64Chars) ?: return
        copies++
        try { onCopy(text) } catch (_: Throwable) { }
    }

    companion object {
        private const val ESC = '\u001b'
        private const val BEL = '\u0007'
        private const val CAN = '\u0018'
        private const val SUB = '\u001a'
        /** 8-bit string terminator (the 8-bit OSC introducer 0x9D isn't recognised: it reaches the emulator, which ignores it). */
        private const val ST8 = '\u009c'
        private const val START = "\u001b]52;"
        /** ~1 MiB of text once decoded: far more than any real copy, small enough that a runaway stream can't flood memory. */
        const val MAX_BASE64 = 1_400_000

        /**
         * The text of an OSC 52 data field, or null when there's nothing to copy: a read request (`?`), an empty field
         * (some programs send it to clear the clipboard; the PC's clipboard is left alone), bad base64, or too long.
         */
        fun decode(data: String, max: Int = MAX_BASE64): String? {
            val d = data.filterNot { it.isWhitespace() }
            if (d.isEmpty() || d == "?" || d.length > max) return null
            val bytes = try { java.util.Base64.getDecoder().decode(d) } catch (_: IllegalArgumentException) {
                try { java.util.Base64.getDecoder().decode(d.trimEnd('=').let { it + "=".repeat((4 - it.length % 4) % 4) }) } catch (_: IllegalArgumentException) { return null }
            }
            if (bytes.isEmpty()) return null
            return String(bytes, Charsets.UTF_8)
        }
    }
}
