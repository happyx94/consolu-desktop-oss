package com.lulabs.consolu.desktop.term

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class Osc52FilterTest {
    private fun b64(s: String) = java.util.Base64.getEncoder().encodeToString(s.toByteArray(Charsets.UTF_8))

    @Test fun bellTerminatedWriteIsTakenOutAndCopied() {
        val got = ArrayList<String>()
        val f = Osc52Filter { got.add(it) }
        val out = f.filter("before\u001b]52;c;${b64("hello")}\u0007after")
        assertEquals("beforeafter", out)
        assertEquals(listOf("hello"), got)
    }

    @Test fun stTerminatedAndEmptySelectionWork() {
        val got = ArrayList<String>()
        val f = Osc52Filter { got.add(it) }
        assertEquals("", f.filter("\u001b]52;;${b64("tmux text")}\u001b\\"))
        assertEquals(listOf("tmux text"), got)
    }

    @Test fun splitAcrossReadsAtEveryPoint() {
        val seq = "x\u001b]52;c;${b64("中文 copy ✓")}\u0007y"
        for (cut in 1 until seq.length) {
            val got = ArrayList<String>()
            val f = Osc52Filter { got.add(it) }
            val out = f.filter(seq.substring(0, cut)) + f.filter(seq.substring(cut))
            assertEquals("cut $cut", "xy", out)
            assertEquals("cut $cut", listOf("中文 copy ✓"), got)
        }
    }

    @Test fun otherEscapeSequencesPassThroughUnchanged() {
        val f = Osc52Filter { throw AssertionError("no copy") }
        val s = "\u001b[31mred\u001b[0m \u001b]0;title\u0007 \u001b]8;;https://example.com\u001b\\link\u001b]8;;\u001b\\ \u001b]5x \u001b\u001b[1m"
        assertEquals(s, f.filter(s))
        // and split one char at a time
        val g = Osc52Filter { throw AssertionError("no copy") }
        assertEquals(s, s.map { g.filter(it.toString()) }.joinToString(""))
    }

    @Test fun readRequestsAreNeverAnswered() {
        var copies = 0
        val f = Osc52Filter { copies++ }
        assertEquals("ab", f.filter("a\u001b]52;c;?\u0007b"))
        assertEquals(0, copies)
    }

    @Test fun badOrEmptyOrHugeDataCopiesNothing() {
        var copies = 0
        val f = Osc52Filter(maxBase64Chars = 64) { copies++ }
        assertEquals("", f.filter("\u001b]52;c;\u0007"))
        assertEquals("", f.filter("\u001b]52;c;!!!not base64!!!\u0007"))
        assertEquals("ok", f.filter("\u001b]52;c;" + "QUJD".repeat(100) + "\u0007ok"))
        assertEquals(0, copies)
    }

    @Test fun cancelAndInterruptedSequencesAreDropped() {
        val got = ArrayList<String>()
        val f = Osc52Filter { got.add(it) }
        assertEquals("ab", f.filter("a\u001b]52;c;QUJD\u0018b"))
        // an ESC that isn't ST ends the body; what follows is ordinary output
        assertEquals("\u001b[1mbold", f.filter("\u001b]52;c;QUJD\u001b[1mbold"))
        assertEquals(emptyList<String>(), got)
    }

    @Test fun eightBitStringTerminatorEndsIt() {
        val got = ArrayList<String>()
        val f = Osc52Filter { got.add(it) }
        assertEquals("ab", f.filter("a\u001b]52;c;${b64("c1")}\u009cb"))
        assertEquals(listOf("c1"), got)
    }

    @Test fun heldPrefixComesBackAtTheEnd() {
        val f = Osc52Filter { throw AssertionError("no copy") }
        assertEquals("x", f.filter("x\u001b]5"))
        assertEquals("\u001b]5", f.flush())
        assertEquals("", f.flush())
    }

    @Test fun plainChunksPassThroughWithoutCopying() {
        val f = Osc52Filter { }
        assertEquals(true, f.passesThrough("hello".toCharArray(), 0, 5))
        assertEquals(false, f.passesThrough("a\u001b[m".toCharArray(), 0, 4))
        f.filter("\u001b]52;c;QU")
        assertEquals(false, f.passesThrough("JD".toCharArray(), 0, 2)) // in the middle of a sequence
    }

    @Test fun missingPaddingStillDecodes() {
        assertEquals("ab", Osc52Filter.decode("YWI"))
        assertNull(Osc52Filter.decode("?"))
        assertNull(Osc52Filter.decode(""))
    }
}
