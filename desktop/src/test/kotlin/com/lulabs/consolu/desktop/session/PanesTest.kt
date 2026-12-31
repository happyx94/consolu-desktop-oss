package com.lulabs.consolu.desktop.session

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PanesTest {
    private val one = PaneNode.Leaf("a")

    @Test fun splitAddsBesideTheTarget() {
        val t = Panes.split(one, "a", "b", SplitDir.RIGHT)
        assertEquals(listOf("a", "b"), Panes.leaves(t))
        val t2 = Panes.split(t, "b", "c", SplitDir.DOWN)
        assertEquals(listOf("a", "b", "c"), Panes.leaves(t2))
        assertTrue(t2 is PaneNode.Split && t2.dir == SplitDir.RIGHT && t2.b is PaneNode.Split)
        // unknown target: unchanged
        assertEquals(t2, Panes.split(t2, "zz", "d", SplitDir.DOWN))
    }

    @Test fun removeCollapsesAndHeirIsTheSibling() {
        val t = Panes.split(Panes.split(one, "a", "b", SplitDir.RIGHT), "b", "c", SplitDir.DOWN)
        assertEquals("c", Panes.heir(t, "b"))
        assertTrue(Panes.heir(t, "a") in setOf("b", "c"))
        val r = Panes.remove(t, "b")!!
        assertEquals(listOf("a", "c"), Panes.leaves(r))
        assertTrue(r is PaneNode.Split && (r as PaneNode.Split).b == PaneNode.Leaf("c"))
        assertNull(Panes.remove(one, "a"))
        assertEquals(PaneNode.Leaf("a"), Panes.retain(t, setOf("a")))
        assertNull(Panes.retain(t, emptySet()))
    }

    @Test fun rectsTileTheAreaWithGaps() {
        val t = Panes.split(Panes.split(one, "a", "b", SplitDir.RIGHT), "b", "c", SplitDir.DOWN)
        val rs = Panes.rects(t, 1006, 606, 6)
        val a = rs["a"]!!; val b = rs["b"]!!; val c = rs["c"]!!
        assertEquals(0, a.x); assertEquals(606, a.h)
        assertEquals(a.w + 6, b.x); assertEquals(1006, b.x + b.w); assertEquals(1006, c.x + c.w)
        assertEquals(b.h + 6, c.y); assertEquals(606, c.y + c.h)
        assertEquals(2, Panes.dividers(t, 1006, 606, 6).size)
        // pixel sums are exact at odd sizes too (no 1 px holes)
        for (w in listOf(101, 333, 1919)) {
            val r = Panes.rects(t, w, 77, 5)
            assertEquals(w, r["b"]!!.x + r["b"]!!.w); assertEquals(r["a"]!!.w + 5, r["b"]!!.x)
        }
    }

    @Test fun ratiosClampAndResizeMovesTheNearestDivider() {
        val t = Panes.split(one, "a", "b", SplitDir.RIGHT)
        val wide = Panes.setRatio(t, emptyList(), 2f) as PaneNode.Split
        assertEquals(Panes.MAX_RATIO, wide.ratio, 1e-6f)
        val g = Panes.resize(t, "a", PaneDir.RIGHT) as PaneNode.Split
        assertEquals(0.55f, g.ratio, 1e-4f)
        val s = Panes.resize(t, "b", PaneDir.LEFT) as PaneNode.Split
        assertEquals(0.45f, s.ratio, 1e-4f)
        // no vertical divider: Up/Down leave it
        assertEquals(t, Panes.resize(t, "a", PaneDir.UP))
    }

    @Test fun neighborsFollowTheLayout() {
        // a | (b / c)
        val t = Panes.split(Panes.split(one, "a", "b", SplitDir.RIGHT), "b", "c", SplitDir.DOWN)
        assertEquals("b", Panes.neighbor(t, "a", PaneDir.RIGHT))   // both touch a's right edge evenly: the top one
        assertEquals("c", Panes.neighbor(t, "a", PaneDir.RIGHT, prefer = "c"))   // 1.12.0: back to the pane you came from
        assertEquals("b", Panes.neighbor(t, "a", PaneDir.RIGHT, prefer = "zz"))   // a pane not on that edge doesn't count
        assertNull(Panes.neighbor(t, "b", PaneDir.RIGHT, prefer = "a"))          // … nor one on the other side
        assertEquals("a", Panes.neighbor(t, "b", PaneDir.LEFT))
        assertEquals("a", Panes.neighbor(t, "c", PaneDir.LEFT))
        assertEquals("c", Panes.neighbor(t, "b", PaneDir.DOWN))
        assertEquals("b", Panes.neighbor(t, "c", PaneDir.UP))
        assertNull(Panes.neighbor(t, "a", PaneDir.LEFT))
        assertNull(Panes.neighbor(t, "b", PaneDir.RIGHT))
        assertNull(Panes.neighbor(one, "a", PaneDir.RIGHT))
    }

    @Test fun encodeDecodeRoundTrip() {
        val t = Panes.setRatio(Panes.split(Panes.split(one, "a", "b", SplitDir.RIGHT), "b", "c", SplitDir.DOWN), listOf(true), 0.35f)
        val idx = mapOf("a" to 0, "b" to 1, "c" to 2)
        val s = Panes.encode(t, idx::get)
        assertEquals("R0.5(0,D0.35(1,2))", s)
        val back = Panes.decode(s!!)
        assertNotNull(back)
        assertEquals(Panes.mapIds(t) { idx[it].toString() }, back)
        // a pane that wasn't saved drops out of the form
        assertEquals("D0.35(1,2)", Panes.encode(t) { if (it == "a") null else idx[it] })
        for (bad in listOf("", "R(0,1)", "R0.5(0,1", "X0.5(0,1)", "R0.5(0,1)junk", "R0.5(0)")) assertNull(bad, Panes.decode(bad))
        assertFalse(Panes.contains(back!!, "9"))
    }

    @Test fun restoreDropsRepeatedPanesAndCapsTheTab() {
        // the same pane in two leaves: one pane, shown once
        val twice = Panes.decode("R0.5(0,0)")!!
        assertEquals(PaneNode.Leaf("0"), Panes.dedupe(twice))
        val mixed = Panes.decode("R0.5(0,D0.5(1,0))")!!
        assertEquals(listOf("0", "1"), Panes.leaves(Panes.dedupe(mixed)!!))
        // more than MAX_PANES: the first eight stay
        var big: PaneNode = PaneNode.Leaf("p0")
        for (i in 1 until 11) big = Panes.split(big, "p${i - 1}", "p$i", SplitDir.RIGHT)
        val capped = Panes.dedupe(big)!!
        assertEquals((0 until Panes.MAX_PANES).map { "p$it" }, Panes.leaves(capped))
        // empty ids (unknown entries) drop out
        assertEquals(PaneNode.Leaf("a"), Panes.dedupe(PaneNode.Split(SplitDir.DOWN, 0.5f, PaneNode.Leaf(""), PaneNode.Leaf("a"))))
    }
}
