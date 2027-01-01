package com.lulabs.consolu.desktop.term

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 1.21.0: links with characters java.net.URI turns down but browsers take ([TermLinks.webForm]). */
class WebFormLinksTest {
    /** What would open (the web form); [TermLinks.find] itself keeps the text as printed. */
    private fun urls(line: String) = TermLinks.find(line).map { TermLinks.webForm(it.second) }

    @Test fun bracketsPipesAndBracesBecomeLinks() {
        assertEquals(listOf("https://shop.example/items?filter%5Bstatus%5D=open&ids%5B%5D=1"), urls("see https://shop.example/items?filter[status]=open&ids[]=1 now"))
        assertEquals(listOf("http://10.0.0.5:9200/_search?q=a%7Cb"), urls("GET http://10.0.0.5:9200/_search?q=a|b"))
        assertEquals(listOf("https://api.example/v1/users/%7Bid%7D/keys"), urls("route https://api.example/v1/users/{id}/keys"))
        assertEquals(listOf("https://x.example/a%5Eb"), urls("https://x.example/a^b"))
        for (u in urls("https://shop.example/items?filter[status]=open http://10.0.0.5:9200/_search?q=a|b https://x.example/%7B"))
            assertTrue(u, TermLinks.isSafe(u))
    }

    @Test fun aLonePercentIsEncodedAndAnEscapeIsKept() {
        assertEquals("https://x.example/p?off=50%25", TermLinks.webForm("https://x.example/p?off=50%"))
        assertEquals("https://x.example/a%20b%7c", TermLinks.webForm("https://x.example/a%20b%7c"))
        assertEquals("https://x.example/%25zz", TermLinks.webForm("https://x.example/%zz"))
        assertTrue(TermLinks.isSafe("https://x.example/p?off=50%"))
    }

    @Test fun theHostIsNeverChanged() {
        assertEquals("http://[::1]:8080/x%5B1%5D", TermLinks.webForm("http://[::1]:8080/x[1]"))
        assertEquals("https://a|b.example/", TermLinks.webForm("https://a|b.example/"))
        assertFalse(TermLinks.isSafe("https://a|b.example/"))
        assertEquals("https://example.com", TermLinks.webForm("https://example.com"))
        assertFalse("a backslash stays and is refused", TermLinks.isSafe("https://x.example/a\\b"))
        assertFalse(TermLinks.isSafe("file:///C:/x[1]"))
        assertFalse(TermLinks.isSafe("javascript://x.example/%0Aalert(1)|"))
    }

    @Test fun webFormIsStableAndPlainLinksAreUnchanged() {
        for (u in listOf("https://example.com/a?b=1&c=2#top", "https://en.wikipedia.org/wiki/Foo_(bar)", "https://x.example/%7B"))
            assertEquals(u, TermLinks.webForm(u))
        val once = TermLinks.webForm("https://x.example/{a}|[b]%")
        assertEquals(once, TermLinks.webForm(once))
    }

    @Test fun theLinkOpensInItsWebForm() {
        val opened = java.util.concurrent.LinkedBlockingQueue<String>()
        assertTrue(TermLinks.open("https://x.example/q?a=[1]") { opened.add(it) })
        assertEquals("https://x.example/q?a=%5B1%5D", opened.poll(5, java.util.concurrent.TimeUnit.SECONDS))
    }

    /** The link covers the text as printed (the whole address, brackets included). */
    @Test fun theRangeIsTheTextAsPrinted() {
        val line = "open https://x.example/q?a[b]=c|d please"
        val f = TermLinks.find(line).single()
        assertEquals("https://x.example/q?a[b]=c|d", line.substring(f.first))
        val items = UrlFilter { }.apply(line)!!.items
        assertEquals(1, items.size)
        assertEquals(5, items[0].startOffset)
        assertEquals(5 + "https://x.example/q?a[b]=c|d".length, items[0].endOffset)
    }

    /** 1.22.0 (1.21 review N1): the link keeps the text as printed, so Copy link copies what's on screen. */
    @Test fun copyLinkCopiesTheTextAsPrinted() {
        val line = "see https://shop.example/items?filter[status]=open|x now"
        assertEquals("https://shop.example/items?filter[status]=open|x", TermLinks.find(line).single().second)
        val info = UrlFilter { }.apply(line)!!.items.single().linkInfo
        assertEquals("https://shop.example/items?filter[status]=open|x", TermLinks.urlOf(info))
        val opened = java.util.concurrent.LinkedBlockingQueue<String>()
        assertTrue(TermLinks.open(TermLinks.urlOf(info)!!) { opened.add(it) })
        assertEquals("https://shop.example/items?filter%5Bstatus%5D=open%7Cx", opened.poll(5, java.util.concurrent.TimeUnit.SECONDS))
    }

    /** A shell pipe right after an address isn't part of it; a `|` in the query still is. */
    @Test fun aShellPipeEndsTheLink() {
        val line = "curl -s https://api.example/v1/x|jq ."
        val f = TermLinks.find(line).single()
        assertEquals("https://api.example/v1/x", f.second)
        assertEquals(line.indexOf('|'), f.first.last + 1)
        assertEquals(listOf("https://x.example/a"), urls("|https://x.example/a|"))
        assertEquals(listOf("https://x.example/a_(b)"), urls("|https://x.example/a_(b)|"))
        assertEquals(listOf("https://x.example/a"), urls("(https://x.example/a)|"))
        assertEquals(listOf("http://10.0.0.5:9200/_search?q=a%7Cb"), urls("GET http://10.0.0.5:9200/_search?q=a|b"))
        assertEquals(listOf("https://x.example/p#a%7Cb"), urls("https://x.example/p#a|b"))
        assertEquals(listOf("https://x.example/a"), urls("https://x.example/a^"))
        assertEquals("https://a|b.example/x", TermLinks.cutPipe("https://a|b.example/x"))
        assertTrue(TermLinks.find("https://a|b.example/x").none { TermLinks.isSafe(it.second) })
    }
}
