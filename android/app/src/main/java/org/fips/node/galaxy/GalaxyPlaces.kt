package org.fips.node.galaxy

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** Turns by the golden angle: points that never line up. */
private val GOLDEN = PI * (3 - sqrt(5.0))

/** A place on the map as it is first seen: across and up. */
private data class Flat(val x: Double, val y: Double) {
    fun near(o: Flat, by: Double) = (x - o.x) * (x - o.x) + (y - o.y) * (y - o.y) < by * by
}

/**
 * Where each node went, kept from one read to the next: a node stays in the
 * same direction from this device when the mesh changes round it.
 */
class GalaxyPlaces {
    private class Seat(val way: Spot, val hop: Int)

    /** Which way each node is, as a unit vector. */
    private val seats = HashMap<String, Seat>()

    /** The nodes that had a place on the last map. */
    private var was: Set<String> = emptySet()
    private var rings: List<Double> = emptyList()

    fun clear() {
        seats.clear()
        was = emptySet()
        rings = emptyList()
    }

    /**
     * As the map is first seen, every branch has its own part of the round, and
     * every hop its own band, so lines go outward and no dot covers another.
     * How far each is from this device puts it on its globe, in front or behind.
     */
    fun lay(map: GalaxyMap): GalaxyMap {
        val nodes = map.nodes
        val hops = IntArray(nodes.size) { nodes[it].hop ?: 0 }
        val placed = nodes.indices.filter { hops[it] > 0 }
        rings = sizes(placed.map { hops[it] }, rings)
        val rings = rings
        val count = IntArray(rings.size + 1)
        placed.forEach { count[hops[it]]++ }
        val bands = arrayOfNulls<GalaxyBand>(rings.size + 1)
        for (h in 1..rings.size) if (count[h] > 0) bands[h] = GalaxyBand(if (h > 1) rings[h - 2] else 0.9, rings[h - 1], count[h])

        // The room each branch needs round this device: as much as its fullest
        // hop takes there. Children come after their parents.
        val takes = arrayOfNulls<HashMap<Int, Double>>(nodes.size)
        val need = DoubleArray(nodes.size)
        val below = HashMap<Int, MutableList<Int>>()
        for (i in placed.sortedByDescending { hops[it] }) {
            val own = takes[i] ?: HashMap()
            own.merge(hops[i], bands[hops[i]]!!.each, Double::plus)
            need[i] = own.values.max()
            takes[i] = null
            val up = nodes[i].prev?.let(map::place) ?: continue
            val above = takes[up] ?: HashMap<Int, Double>().also { takes[up] = it }
            own.forEach { (h, t) -> above.merge(h, t, Double::plus) }
            below.getOrPut(up) { ArrayList() } += i
        }
        // The large dots keep the small ones off, on the next hops too.
        fun large(i: Int) = nodes[i].run { mine || link != null || root }
        fun rank(i: Int) = if (large(i)) 0 else if (i in below) 1 else 2
        val room = (rings.lastOrNull() ?: 1.0) * 0.052
        val clear = ArrayList<Flat>()

        // Known nodes stay. One that was away comes back to its old place if it is still free.
        val home = Camera.HOME
        val back = home.back
        val kept = BooleanArray(nodes.size)
        val byRank = placed.sortedBy(::rank)
        for (old in listOf(false, true)) for (i in byRank) {
            if ((nodes[i].id in was) == old) continue
            val s = seats[nodes[i].id]?.takeIf { it.hop == hops[i] } ?: continue
            val v = home.of(s.way) * rings[s.hop - 1]
            val p = Flat(v.x, v.y)
            if (clear.any { it.near(p, room * if (old) 1.0 else 0.6) } || !bands[s.hop]!!.take(p, if (old) 0.95 else 0.4)) continue
            kept[i] = true
            if (large(i)) clear += p
        }
        was = placed.mapTo(HashSet(placed.size * 2)) { nodes[it].id }

        // Out from this device hop by hop, a part of the round for each branch.
        class Open(val at: Int, val mid: Double, val wide: Double)
        class Next(val at: Int, val aim: Double, val part: Double, val far: Double)
        var open = map.place(GalaxyMap.ME)?.let { listOf(Open(it, PI / 2, 2 * PI)) }.orEmpty()
        while (open.isNotEmpty()) {
            val next = ArrayList<Next>()
            for (o in open) {
                val me = nodes[o.at].me
                val sorted = below[o.at]?.sortedWith(compareBy({ -need[it] }, { GalaxyMap.hash(nodes[it].id) }, { nodes[it].id })) ?: continue
                // The largest in the middle, the others on both sides of it by turns.
                val all = sorted.filterIndexed { i, _ -> i % 2 == 1 }.asReversed() + sorted.filterIndexed { i, _ -> i % 2 == 0 }
                val whole = all.sumOf { need[it] }
                // Beside a very large one, the small ones still get some room.
                val parts = all.map { max(need[it] / whole, if (me) min(0.06, 0.5 / all.size) else 0.0) }.toDoubleArray()
                val sum = parts.sum()
                for (k in parts.indices) parts[k] /= sum
                val big = parts.indices.maxBy { parts[it] }
                if (me && parts[big] * o.wide > WIDEST && parts.size > 1) {
                    val left = 1 - WIDEST / o.wide
                    val rest = 1 - parts[big]
                    for (k in parts.indices) parts[k] = if (k == big) 1 - left else parts[k] / rest * left
                }
                // From this device the largest goes up; else the middle of them all is straight out.
                var from = if (me) o.mid - o.wide * (parts.take(big).sum() + parts[big] / 2) else o.mid - o.wide / 2
                all.forEachIndexed { k, i ->
                    val band = bands[hops[i]]!!
                    val part = parts[k] * o.wide
                    // Its own children come straight out from it.
                    next += Next(i, from + part / 2, part, band.outer - band.used * if (i in below) 0.75 else (k * 0.618034) % 1)
                    from += part
                }
            }
            // The large dots first, then those with children, so these get the place they need.
            open = next.sortedBy { rank(it.at) }.mapNotNull { n ->
                val i = n.at
                val id = nodes[i].id
                val hop = hops[i]
                if (!kept[i]) {
                    // One that came nearer or went further stays the way it was.
                    val aim = seats[id]?.let { home.of(it.way) }?.let { atan2(it.y, it.x) } ?: n.aim
                    val p = bands[hop]!!.free(Flat(cos(aim) * n.far, sin(aim) * n.far), clear, room)
                    val r = rings[hop - 1]
                    if (large(i)) clear += p
                    // A branch is all in front or all behind, so its lines stay together when the map turns.
                    val up = nodes[i].prev?.let { seats[it] }
                    val front = if (up == null || hop == 2 && i in below) GalaxyMap.hash(id) and 64UL == 0UL else home.of(up.way).z >= 0
                    val z = sqrt(max(0.0, r * r - p.x * p.x - p.y * p.y)) * if (front) 1 else -1
                    seats[id] = Seat(back.of(Spot(p.x, p.y, z).unit), hop)
                }
                if (i !in below) return@mapNotNull null
                val v = home.of(seats.getValue(id).way)
                // No wider than lines can go outward from it, unless it needs the room.
                val out = 2 * acos(min(1.0, sqrt(v.x * v.x + v.y * v.y) / rings.getOrElse(hop) { rings[hop - 1] }))
                Open(i, atan2(v.y, v.x), min(WIDEST, min(n.part, max(out, need[i] * 2 * PI))))
            }
        }
        // Nodes come and go for hours; don't keep them all.
        if (seats.size > 3 * GalaxyMap.MAX_FAR) seats.keys.retainAll(was)
        return map.copy(
            nodes = nodes.map { n ->
                if (n.me) n.copy(pos = Spot.CENTER)
                else seats[n.id]?.takeIf { n.hop != null }?.let { n.copy(pos = it.way * rings[it.hop - 1]) } ?: n
            },
            rings = rings,
        )
    }

    companion object {
        /** How far round a branch may spread, at most: further, and its lines
         *  would run through this device. */
        private const val WIDEST = 4.0

        /** The globes' sizes: the more nodes on one, the more room it gets. They
         *  stay as they are until the mesh has really changed. */
        fun sizes(hops: List<Int>, was: List<Double>): List<Double> {
            val last = hops.maxOrNull() ?: return was.ifEmpty { listOf(2.15) }
            val count = IntArray(last)
            hops.forEach { count[it - 1]++ }
            val all = hops.size.toDouble()
            val out = arrayListOf(2.15 + 1.6 * min(1.0, count[0] / 60.0) + 0.9 * min(1.0, all / 700))
            for (n in count.drop(1)) {
                out += out.last() + 0.55 + 0.45 * max(0.0, 1 - all / 200) + 2.6 * sqrt(n / all) * min(1.0, 0.35 + all / 400)
            }
            val same = was.size == out.size && was.indices.all { abs(was[it] - out[it]) < 0.2 * out[it] }
            return if (same) was else out
        }
    }
}

/** The band of one hop as the map is first seen: between the globe before it
 *  and its own. A new node gets the free place nearest to where it would go. */
private class GalaxyBand(inner: Double, outside: Double, count: Int) {
    val outer = outside * 0.995

    /** How deep the band is used: with a few nodes they stay by their globe's edge. */
    val used: Double = (outside - inner) * 0.72 * min(1.0, max(0.4, count * 0.55 / (2 * PI * outside)))

    /** The part of the band one node takes. */
    val each: Double
    private var apart: Double
    private var taken = HashMap<Long, MutableList<Flat>>()

    init {
        val area = PI * (outside * outside - (outside - used) * (outside - used)) * 0.42
        apart = min(0.75, sqrt(area / max(1, count)))
        // With only a few, one takes as much of the round as it is wide.
        each = min(apart * apart / area, apart * 1.2 / (2 * PI * outside))
    }

    private fun cell(v: Double) = floor(v / apart).toInt()
    private fun key(x: Int, y: Int) = (x.toLong() shl 32) or (y.toLong() and 0xFFFFFFFFL)

    /** False when another is there. */
    fun take(p: Flat, least: Double): Boolean {
        val cx = cell(p.x)
        val cy = cell(p.y)
        val by = apart * least
        for (x in cx - 1..cx + 1) for (y in cy - 1..cy + 1) {
            val there = taken[key(x, y)] ?: continue
            for (q in there) if (q.near(p, by)) return false
        }
        taken.getOrPut(key(cx, cy)) { ArrayList(2) } += p
        return true
    }

    /** Searched in a spiral out from [aim], inside the band. [off]: the large
     *  dots, and how far others stay from them. */
    fun free(aim: Flat, off: List<Flat>, away: Double): Flat {
        var by = away
        while (true) {
            // Rather a little closer to its neighbours than far from its own branch.
            for ((least, tries) in TRIES) for (i in 0 until tries) {
                val a = i * GOLDEN
                val far = apart * 0.3 * sqrt(i.toDouble())
                val p = Flat(aim.x + cos(a) * far, aim.y + sin(a) * far)
                val r = sqrt(p.x * p.x + p.y * p.y)
                if (r > outer || r < outer - used * 1.02 || off.any { it.near(p, by) }) continue
                if (take(p, least)) return p
            }
            // Full near here: closer together from here on.
            val all = taken.values.flatten()
            apart *= 0.75
            by *= 0.75
            taken = HashMap()
            for (p in all) taken.getOrPut(key(cell(p.x), cell(p.y))) { ArrayList(2) } += p
        }
    }

    private companion object {
        val TRIES = listOf(1.0 to 90, 0.8 to 160, 0.64 to 260, 0.52 to 400, 1.0 to 3000)
    }
}
