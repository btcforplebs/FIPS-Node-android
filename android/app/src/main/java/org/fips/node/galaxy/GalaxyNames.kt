package org.fips.node.galaxy

import kotlin.math.floor

/** What a word on the map is about: its colour and size. */
enum class Tone { PLAIN, MINE, QUIET, HOP }

/**
 * Which names are on the map and where. A name is left out before it would
 * touch another, one that is up keeps its side of its node, and it takes more
 * room to come up than to stay, so names don't flicker as the map turns.
 */
class GalaxyNames {
    /** A name that would like to be up. */
    class Seat(
        val id: String,
        val text: String,
        /** What it names, and how far from its middle the words stay. */
        val x: Double,
        val y: Double,
        val off: Double,
        val tone: Tone,
        /** The lowest gets its place first. */
        val rank: Int,
        /** [Shown.near]. */
        val near: Double,
        /** Left out before it would hide a dot. The others only try not to. */
        val shy: Boolean = false,
        /** For words that sit on a place, not beside one: the places to try, x and y in turn. */
        val ways: DoubleArray? = null,
    )

    class Name(val id: String, val text: String, val tone: Tone, val box: Box, val side: Int)

    /** The dots to keep off, in squares of the page so that only those near a
     *  name are looked at: there are thousands. */
    class Dots(width: Double, height: Double) {
        private val across = (width / CELL).toInt() + 1
        private val down = (height / CELL).toInt() + 1
        private val first = IntArray(across * down) { -1 }
        private var next = IntArray(256)
        private var at = DoubleArray(256 * 3)
        private var widest = 0.0
        private var size = 0

        fun clear() {
            first.fill(-1)
            size = 0
            widest = 0.0
        }

        private fun column(x: Double) = floor(x / CELL).toInt().coerceIn(0, across - 1)
        private fun row(y: Double) = floor(y / CELL).toInt().coerceIn(0, down - 1)

        fun add(x: Double, y: Double, r: Double) {
            if (size == next.size) {
                next = next.copyOf(size * 2)
                at = at.copyOf(size * 6)
            }
            at[size * 3] = x
            at[size * 3 + 1] = y
            at[size * 3 + 2] = r
            if (r > widest) widest = r
            val cell = row(y) * across + column(x)
            next[size] = first[cell]
            first[cell] = size++
        }

        /** How many are under [b], counting no further than [most]. */
        fun under(b: Box, most: Int = Int.MAX_VALUE): Int {
            var n = 0
            for (r in row(b.top - widest)..row(b.bottom + widest)) for (c in column(b.left - widest)..column(b.right + widest)) {
                var i = first[r * across + c]
                while (i >= 0) {
                    val x = at[i * 3]
                    val y = at[i * 3 + 1]
                    val d = at[i * 3 + 2]
                    if (x - d < b.right && x + d > b.left && y - d < b.bottom && y + d > b.top && ++n >= most) return n
                    i = next[i]
                }
            }
            return n
        }

        private companion object {
            const val CELL = 40.0
        }
    }

    /** Which side of its node each name that is up has. */
    private var sides: Map<String, Int> = emptyMap()

    /** [size] gives a name's width and height; [taken] is where no word may go. */
    fun lay(all: List<Seat>, taken: List<Box>, dots: Dots?, bounds: Box, size: (Seat) -> Pair<Double, Double>): List<Name> {
        val used = ArrayList(taken)
        val out = ArrayList<Name>()
        val kept = HashMap<String, Int>()
        for (s in all.sortedWith(compareBy({ it.rank }, { if (it.id in sides) 0 else 1 }))) {
            val was = sides[s.id]
            if (s.near < if (was == null) COMES else GOES) continue
            val (w, h) = size(s)
            var best: Box? = null
            var side = -1
            var least = Int.MAX_VALUE
            val count = s.ways?.let { it.size / 2 } ?: if (s.off > 0) SIDES else 1
            // The one it has first.
            for (k in (if (was != null && was < count) -1 else 0) until count) {
                val i = if (k < 0) was!! else k
                if (k >= 0 && i == was) continue
                val b = box(s, w, h, i)
                val room = if (i == was) b.out(2.0, 1.0) else b.out(7.0, 4.0)
                if (!bounds.has(room) || used.any { it.meets(room) }) continue
                // The one it has only has to stay off them; a new one has to be clear.
                val hides = dots?.under(if (i == was) b.out(3.0, 1.0) else b.out(5.0, 2.0), if (s.shy) 1 else least) ?: 0
                if (hides < least) { best = b; side = i; least = hides }
                if (hides == 0) break
            }
            if (best == null || s.shy && least > 0) continue
            used += best.out(2.0, 1.0)
            kept[s.id] = side
            out += Name(s.id, s.text, s.tone, best, side)
        }
        sides = kept
        return out
    }

    private fun Box.out(x: Double, y: Double) = Box(left - x, top - y, right + x, bottom + y)

    /** Under it, over it, right, left, and the corners; then the same a little further off. */
    private fun box(s: Seat, w: Double, h: Double, i: Int): Box {
        val ways = s.ways
        if (ways != null || s.off <= 0) {
            val x = ways?.get(i * 2) ?: s.x
            val y = ways?.get(i * 2 + 1) ?: s.y
            return Box(x - w / 2, y - h / 2, x + w / 2, y + h / 2)
        }
        val far = i >= 8
        val v = s.off + if (far) 13 else 2
        val side = s.off + if (far) 16 else 5
        val d = s.off * 0.72 + if (far) 11 else 2
        val x = when (i % 8) { 0, 1 -> -w / 2; 2 -> side; 3 -> -side - w; 4, 6 -> d; else -> -d - w }
        val y = when (i % 8) { 0 -> v; 1 -> -v - h; 2, 3 -> -h / 2; 4, 5 -> d - h * 0.2; else -> -d - h * 0.8 }
        return Box(s.x + x, s.y + y, s.x + x + w, s.y + y + h)
    }

    private companion object {
        /** How near a node is when its name comes up, and when it goes. */
        const val COMES = 1.0
        const val GOES = 0.92
        const val SIDES = 16
    }
}
