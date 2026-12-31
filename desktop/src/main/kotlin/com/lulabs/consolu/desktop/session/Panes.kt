package com.lulabs.consolu.desktop.session

/** Which way a pane splits: RIGHT = side by side (new pane on the right), DOWN = stacked (new pane below). */
enum class SplitDir { RIGHT, DOWN }

/** Arrow directions for moving the focus between panes and resizing them. */
enum class PaneDir { LEFT, RIGHT, UP, DOWN }

/**
 * The layout of a split tab (0.1.19, Windows Terminal style): a binary tree whose leaves are pane ids (each pane is a
 * [Tab] with its own session) and whose inner nodes split their area in two at [Split.ratio]. Immutable; every change
 * returns a new tree (pure, PanesTest).
 */
sealed class PaneNode {
    data class Leaf(val id: String) : PaneNode()
    data class Split(val dir: SplitDir, val ratio: Float, val a: PaneNode, val b: PaneNode) : PaneNode()
}

/** A rectangle in pixels (pane or divider). */
data class PaneRect(val x: Int, val y: Int, val w: Int, val h: Int) {
    val right: Int get() = x + w
    val bottom: Int get() = y + h
}

/** A divider between the two halves of a split: [path] from the root (false = a, true = b) names the split. */
data class PaneDivider(val path: List<Boolean>, val dir: SplitDir, val rect: PaneRect, val area: PaneRect)

object Panes {
    const val MIN_RATIO = 0.1f
    const val MAX_RATIO = 0.9f
    /** Most panes in one tab (each is an SSH session; beyond this the panes get too small to use). */
    const val MAX_PANES = 8
    /** One keyboard resize step (Alt+Shift+Arrow), as a share of the split's area. */
    const val RESIZE_STEP = 0.05f

    fun leaves(n: PaneNode): List<String> = when (n) {
        is PaneNode.Leaf -> listOf(n.id)
        is PaneNode.Split -> leaves(n.a) + leaves(n.b)
    }

    fun contains(n: PaneNode, id: String): Boolean = when (n) {
        is PaneNode.Leaf -> n.id == id
        is PaneNode.Split -> contains(n.a, id) || contains(n.b, id)
    }

    /** [target] becomes a split: [target] keeps the first half, [newId] gets the second (right / below). */
    fun split(n: PaneNode, target: String, newId: String, dir: SplitDir): PaneNode = when (n) {
        is PaneNode.Leaf -> if (n.id == target) PaneNode.Split(dir, 0.5f, n, PaneNode.Leaf(newId)) else n
        is PaneNode.Split -> n.copy(a = split(n.a, target, newId, dir), b = split(n.b, target, newId, dir))
    }

    /** The tree without [id]; its sibling takes the freed space. Null when [id] was the only pane. */
    fun remove(n: PaneNode, id: String): PaneNode? = when (n) {
        is PaneNode.Leaf -> if (n.id == id) null else n
        is PaneNode.Split -> {
            val a = remove(n.a, id); val b = remove(n.b, id)
            when {
                a == null -> b
                b == null -> a
                else -> n.copy(a = a, b = b)
            }
        }
    }

    /** The pane that takes over when [id] closes: the first leaf of its sibling subtree (null = none). */
    fun heir(n: PaneNode, id: String): String? {
        if (n !is PaneNode.Split) return null
        return when {
            n.a == PaneNode.Leaf(id) -> leaves(n.b).first()
            n.b == PaneNode.Leaf(id) -> leaves(n.a).last()
            contains(n.a, id) -> heir(n.a, id)
            contains(n.b, id) -> heir(n.b, id)
            else -> null
        }
    }

    /** Keeps only the leaves in [keep] (restore: hosts deleted meanwhile drop out). Null when none is left. */
    fun retain(n: PaneNode, keep: Set<String>): PaneNode? = when (n) {
        is PaneNode.Leaf -> if (n.id in keep) n else null
        is PaneNode.Split -> {
            val a = retain(n.a, keep); val b = retain(n.b, keep)
            when { a == null -> b; b == null -> a; else -> n.copy(a = a, b = b) }
        }
    }

    /**
     * Restore guard (a damaged or hand-edited open_tabs.json): drops empty and repeated leaves (the first one stays: one
     * pane can't be shown twice) and every leaf past [max]. Null when none is left.
     */
    fun dedupe(n: PaneNode, max: Int = MAX_PANES): PaneNode? {
        val seen = HashSet<String>()
        fun go(x: PaneNode): PaneNode? = when (x) {
            is PaneNode.Leaf -> if (x.id.isEmpty() || x.id in seen || seen.size >= max) null else { seen.add(x.id); x }
            is PaneNode.Split -> {
                val a = go(x.a); val b = go(x.b)
                when { a == null -> b; b == null -> a; else -> x.copy(a = a, b = b) }
            }
        }
        return go(n)
    }

    /** Renames leaves ([map] old id → new id; unknown ids stay). */
    fun mapIds(n: PaneNode, map: (String) -> String): PaneNode = when (n) {
        is PaneNode.Leaf -> PaneNode.Leaf(map(n.id))
        is PaneNode.Split -> n.copy(a = mapIds(n.a, map), b = mapIds(n.b, map))
    }

    /** Sets the ratio of the split at [path] (clamped). */
    fun setRatio(n: PaneNode, path: List<Boolean>, ratio: Float): PaneNode {
        if (n !is PaneNode.Split) return n
        if (path.isEmpty()) return n.copy(ratio = ratio.coerceIn(MIN_RATIO, MAX_RATIO))
        return if (!path[0]) n.copy(a = setRatio(n.a, path.drop(1), ratio)) else n.copy(b = setRatio(n.b, path.drop(1), ratio))
    }

    /** The split at [path], or null. */
    fun at(n: PaneNode, path: List<Boolean>): PaneNode.Split? {
        var cur: PaneNode = n
        for (p in path) cur = (cur as? PaneNode.Split)?.let { if (p) it.b else it.a } ?: return null
        return cur as? PaneNode.Split
    }

    /**
     * Pixel rectangles of every pane in a [w]×[h] area, [gap] px between the two halves of each split (the divider).
     * Each half keeps at least 1 px.
     */
    fun rects(n: PaneNode, w: Int, h: Int, gap: Int): Map<String, PaneRect> {
        val out = LinkedHashMap<String, PaneRect>()
        layout(n, PaneRect(0, 0, w, h), gap, emptyList(), out, null)
        return out
    }

    /** The dividers (drag handles) of [n] laid out in [w]×[h]. */
    fun dividers(n: PaneNode, w: Int, h: Int, gap: Int): List<PaneDivider> {
        val out = ArrayList<PaneDivider>()
        layout(n, PaneRect(0, 0, w, h), gap, emptyList(), LinkedHashMap(), out)
        return out
    }

    private fun layout(n: PaneNode, r: PaneRect, gap: Int, path: List<Boolean>, panes: MutableMap<String, PaneRect>, divs: MutableList<PaneDivider>?) {
        when (n) {
            is PaneNode.Leaf -> panes[n.id] = r
            is PaneNode.Split -> if (n.dir == SplitDir.RIGHT) {
                val avail = (r.w - gap).coerceAtLeast(2)
                val aw = Math.round(avail * n.ratio).coerceIn(1, avail - 1)
                val bw = avail - aw
                val ra = PaneRect(r.x, r.y, aw, r.h)
                val rb = PaneRect(r.x + aw + gap, r.y, bw, r.h)
                divs?.add(PaneDivider(path, n.dir, PaneRect(r.x + aw, r.y, gap, r.h), r))
                layout(n.a, ra, gap, path + false, panes, divs); layout(n.b, rb, gap, path + true, panes, divs)
            } else {
                val avail = (r.h - gap).coerceAtLeast(2)
                val ah = Math.round(avail * n.ratio).coerceIn(1, avail - 1)
                val bh = avail - ah
                val ra = PaneRect(r.x, r.y, r.w, ah)
                val rb = PaneRect(r.x, r.y + ah + gap, r.w, bh)
                divs?.add(PaneDivider(path, n.dir, PaneRect(r.x, r.y + ah, r.w, gap), r))
                layout(n.a, ra, gap, path + false, panes, divs); layout(n.b, rb, gap, path + true, panes, divs)
            }
        }
    }

    /**
     * The pane next to [id] in direction [d] (Alt+Arrow): among the panes whose facing edge touches [id]'s edge, the one
     * that overlaps it most along the other axis; ties go to the one nearest [id]'s centre. Null at the edge.
     */
    fun neighbor(n: PaneNode, id: String, d: PaneDir, prefer: String? = null): String? {
        val rs = rects(n, 10_000, 10_000, 10)
        val me = rs[id] ?: return null
        val tol = 12
        var best: String? = null; var bestOverlap = 0; var bestDist = Int.MAX_VALUE
        for ((other, r) in rs) {
            if (other == id) continue
            val touches = when (d) {
                PaneDir.LEFT -> kotlin.math.abs(r.right - me.x) <= tol
                PaneDir.RIGHT -> kotlin.math.abs(r.x - me.right) <= tol
                PaneDir.UP -> kotlin.math.abs(r.bottom - me.y) <= tol
                PaneDir.DOWN -> kotlin.math.abs(r.y - me.bottom) <= tol
            }
            if (!touches) continue
            val overlap = if (d == PaneDir.LEFT || d == PaneDir.RIGHT) minOf(r.bottom, me.bottom) - maxOf(r.y, me.y) else minOf(r.right, me.right) - maxOf(r.x, me.x)
            if (overlap <= 0) continue
            // 1.12.0: going back the way you came lands on the pane you came from (Alt+Right then Alt+Left is a round trip)
            if (other == prefer) return other
            val dist = if (d == PaneDir.LEFT || d == PaneDir.RIGHT) kotlin.math.abs((r.y + r.h / 2) - (me.y + me.h / 2)) else kotlin.math.abs((r.x + r.w / 2) - (me.x + me.w / 2))
            // two panes sharing the edge about evenly (rounding): the nearer one, then the top / left one, as you read
            val tie = kotlin.math.abs(overlap - bestOverlap) <= tol
            val firstInReading = best != null && (if (d == PaneDir.LEFT || d == PaneDir.RIGHT) r.y < rs.getValue(best!!).y else r.x < rs.getValue(best!!).x)
            if ((!tie && overlap > bestOverlap) || (tie && (dist < bestDist - tol || (kotlin.math.abs(dist - bestDist) <= tol && firstInReading)))) { best = other; bestOverlap = overlap; bestDist = dist }
        }
        return best
    }

    /**
     * Alt+Shift+Arrow: moves the nearest divider of [id] along the arrow's axis by [step] (the divider goes the way the
     * arrow points, like Windows Terminal). Unchanged when [id] has no such divider.
     */
    fun resize(n: PaneNode, id: String, d: PaneDir, step: Float = RESIZE_STEP): PaneNode {
        val dir = if (d == PaneDir.LEFT || d == PaneDir.RIGHT) SplitDir.RIGHT else SplitDir.DOWN
        val sign = if (d == PaneDir.RIGHT || d == PaneDir.DOWN) 1 else -1
        val path = nearestSplit(n, id, dir) ?: return n
        val s = at(n, path) ?: return n
        return setRatio(n, path, s.ratio + sign * step)
    }

    /** Path of the deepest split along [dir] that has [id] on one side. */
    private fun nearestSplit(n: PaneNode, id: String, dir: SplitDir, path: List<Boolean> = emptyList()): List<Boolean>? {
        if (n !is PaneNode.Split) return null
        val side = when { contains(n.a, id) -> false; contains(n.b, id) -> true; else -> return null }
        val deeper = nearestSplit(if (side) n.b else n.a, id, dir, path + side)
        return deeper ?: if (n.dir == dir) path else null
    }

    // ------------------------------------------------------------------------------------- open_tabs.json form
    /** Compact text form, leaves as [index] of each pane: `R0.5(0,D0.35(1,2))`. */
    fun encode(n: PaneNode, index: (String) -> Int?): String? = when (n) {
        is PaneNode.Leaf -> index(n.id)?.toString()
        is PaneNode.Split -> {
            val a = encode(n.a, index); val b = encode(n.b, index)
            when {
                a == null -> b
                b == null -> a
                else -> (if (n.dir == SplitDir.RIGHT) "R" else "D") + "%.3f".format(java.util.Locale.ROOT, n.ratio).trimEnd('0').trimEnd('.') + "($a,$b)"
            }
        }
    }

    /** Lenient parse of [encode]'s form (leaf ids are the index strings); null on anything malformed. */
    fun decode(s: String): PaneNode? = try {
        val p = Parser(s.trim()); val n = p.node(0); if (p.i == p.s.length) n else null
    } catch (_: Exception) { null }

    private class Parser(val s: String) {
        var i = 0
        fun node(depth: Int): PaneNode {
            require(depth < 16)
            val c = s[i]
            if (c.isDigit()) { val st = i; while (i < s.length && s[i].isDigit()) i++; return PaneNode.Leaf(s.substring(st, i)) }
            val dir = when (c) { 'R' -> SplitDir.RIGHT; 'D' -> SplitDir.DOWN; else -> error("bad") }
            i++
            val st = i; while (i < s.length && (s[i].isDigit() || s[i] == '.')) i++
            val ratio = s.substring(st, i).toFloat().coerceIn(MIN_RATIO, MAX_RATIO)
            require(s[i] == '('); i++
            val a = node(depth + 1)
            require(s[i] == ','); i++
            val b = node(depth + 1)
            require(s[i] == ')'); i++
            return PaneNode.Split(dir, ratio, a, b)
        }
    }
}

/**
 * 1.1.0: after Split right / down the new pane gets the keyboard. Its terminal only exists once the shell is up, and in the
 * meantime the old pane can get the focus back without the user asking for it (the tab menu closing hands it back to
 * whatever had it). That used to make the old pane the focused one again, so the new pane never got the keys.
 */
object PaneFocus {
    /** A press in a terminal this recent means the user clicked it. */
    const val CLICK_MS = 600L

    /**
     * A terminal of the split tab got the keyboard while [pending] (the new pane, still connecting) waits: true = leave the
     * new pane as the focused one. A click into the old pane ([clicked]) still wins.
     */
    fun keepForNewPane(pending: String?, gotFocus: String, clicked: Boolean): Boolean = pending != null && pending != gotFocus && !clicked
}
