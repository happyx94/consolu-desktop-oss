package com.lulabs.consolu.desktop.term

import org.junit.Assert.assertEquals
import org.junit.Test

/** 1.5.0: OSC 7 paths decode the way shells encode them. */
class Osc7DecodeTest {
    @Test fun percentEscapesAnywhere() {
        assertEquals("/srv/a b", OscScanner.fileUrlPath("file://web-1/srv/a%20b"))
        assertEquals("/srv/a ", OscScanner.fileUrlPath("file://web-1/srv/a%20"))          // at the very end
        assertEquals("/srv/100%", OscScanner.fileUrlPath("file://web-1/srv/100%25"))
        assertEquals("/srv/中文", OscScanner.fileUrlPath("file://web-1/srv/%E4%B8%AD%E6%96%87"))
        assertEquals("/srv/中文", OscScanner.fileUrlPath("file://web-1/srv/中文"))          // raw UTF-8 left as is
        assertEquals("/srv/5%", OscScanner.fileUrlPath("file://web-1/srv/5%"))              // a lone % stays
        assertEquals("/srv/5%2", OscScanner.fileUrlPath("file://web-1/srv/5%2"))
        assertEquals("/srv/%zz", OscScanner.fileUrlPath("file://web-1/srv/%zz"))            // not hex: kept, path not dropped
        assertEquals("/srv/%１Ａ", OscScanner.fileUrlPath("file://web-1/srv/%１Ａ"))          // full-width digits aren't hex
        assertEquals("/srv/\uD83D\uDE80 x", OscScanner.fileUrlPath("file://web-1/srv/\uD83D\uDE80%20x"))  // emoji next to an escape
    }

    @Test fun scannerReportsTheDecodedFolder() {
        val got = ArrayList<OscScanner.Event>()
        val s = OscScanner { got.add(it) }
        s.feed("\u001b]7;file://web-1/tmp/a%20b%25c/%E4%B8%AD\u0007")
        s.feed("\u001b]7;file://web-1/srv/x%20\u001b\\")
        assertEquals(listOf<OscScanner.Event>(OscScanner.Event.Cwd("/tmp/a b%c/中", host = "web-1"), OscScanner.Event.Cwd("/srv/x ", host = "web-1")), got)
    }
}
