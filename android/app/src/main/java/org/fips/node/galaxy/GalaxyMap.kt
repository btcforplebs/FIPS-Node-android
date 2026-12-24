package org.fips.node.galaxy

import org.fips.node.NodeStatus
import kotlin.math.max

/** A step up the tree: the node after this one, and the last day (since 1970)
 *  that was known. */
data class Step(val parent: String, val day: Int) {
    companion object {
        fun day(ms: Long): Int = (ms / 86_400_000L).toInt()
    }
}

/**
 * The map: this device in the middle, a globe per hop, and a line for every
 * link and every step in the tree that this node knows of. Nothing here is a
 * guess, and nothing is looked up. Never changed once made.
 */
data class GalaxyMap(
    val running: Boolean = false,
    val nodes: List<Node> = emptyList(),
    val lines: List<Line> = emptyList(),
    /** Each globe's radius, the first hop's first. */
    val rings: List<Double> = emptyList(),
    /** Nodes this one knows of that are nowhere on the map. */
    val left: Int = 0,
    /** The one globe of [close], however far its nodes really are. */
    val span: Int? = null,
) {
    data class Node(
        /** The node's address; [ME] for this device. */
        val id: String,
        val name: String = "",
        /** `myiphone.fips`, for a device with a nickname. */
        val shortName: String? = null,
        val npub: String? = null,
        val root: Boolean = false,
        /** One of the user's devices: it may open connections to this one. */
        val mine: Boolean = false,
        val public: Boolean = false,
        /** The direct link to it now. */
        val link: LinkKind? = null,
        /** That link hasn't been heard since this device changed network. */
        val waiting: Boolean = false,
        /** The way to it goes through such a link. */
        val cut: Boolean = false,
        /** An end-to-end session with it now, and whether this device opened it. */
        val session: Boolean = false,
        val ours: Boolean? = null,
        /** How it is reached; only for a device of the user's. */
        val reach: Reach? = null,
        val rttMs: Double? = null,
        /** The node above it in the tree. */
        val parent: String? = null,
        /** Hops from this device; null when its place isn't known. */
        val hop: Int? = null,
        /** The node before it on the way from this device. */
        val prev: String? = null,
        val pos: Spot? = null,
        /** The day it was last seen, when the node doesn't know it now. */
        val day: Int? = null,
    ) {
        val me: Boolean get() = id == ME

        /** The user's, and nothing is known of it now. */
        val lost: Boolean get() = mine && hop == null && !session
    }

    /** From the nearer node [a] to [b], as indexes into [nodes]. [link] is null
     *  for a step in the tree; [old] ones were learned earlier. */
    data class Line(val a: Int, val b: Int, val link: LinkKind? = null, val old: Boolean = false)

    private val index: Map<String, Int> by lazy {
        HashMap<String, Int>(nodes.size * 2).also { nodes.forEachIndexed { i, n -> it[n.id] = i } }
    }

    fun node(id: String?): Node? = id?.let { index[it] }?.let { nodes[it] }
    fun place(id: String): Int? = index[id]

    /** How many nodes come right after each one on the way out. */
    val kids: IntArray by lazy {
        IntArray(nodes.size).also { k -> for (n in nodes) if (n.hop != null) n.prev?.let(::place)?.let { k[it]++ } }
    }

    /** Neither the user's, linked, in a session nor the root. */
    val plain: BooleanArray by lazy {
        BooleanArray(nodes.size) { i -> nodes[i].run { span == null && !(me || mine || root || session || link != null) } }
    }

    /** The lines whose two ends are connected now, as far as this device knows. */
    val joined: List<Line> by lazy { lines.filter(::joined) }

    fun joined(l: Line): Boolean {
        val a = nodes[l.a]
        val b = nodes[l.b]
        if (a.waiting || b.waiting || a.cut || b.cut) return false
        return l.link != null || !l.old && a.day == null && b.day == null && a.reach != Reach.Gone && b.reach != Reach.Gone
    }

    /** Which nodes have a path to them now, all the way from this device. */
    val reached: BooleanArray by lazy {
        val out = BooleanArray(nodes.size)
        val old = lines.filter { it.old }.map { it.b }.toSet()
        nodes.forEachIndexed { i, n ->
            out[i] = n.me || n.hop != null && n.day == null && !n.waiting && !n.cut && i !in old &&
                n.prev?.let(::place)?.let { out[it] } == true
        }
        out
    }

    val maxHop: Int by lazy { span ?: max(2, nodes.maxOfOrNull { it.hop ?: 0 } ?: 0) }

    fun globe(hop: Int): Double = globe(hop, rings)

    /** This device to [id], both included; empty when the way isn't known. */
    fun way(id: String): List<String> {
        if (node(id)?.hop == null) return emptyList()
        return generateSequence(id) { node(it)?.prev }.take(nodes.size + 1).toList().asReversed()
    }

    /** With how each of the user's devices is reached. By npub. */
    fun say(reach: Map<String, Reach>): GalaxyMap {
        if (nodes.none { it.mine }) return this
        return copy(nodes = nodes.map { n ->
            if (!n.mine) n else n.copy(reach = if (n.link != null) Reach.Linked else reach[n.npub] ?: Reach.Checking)
        })
    }

    /** With the links in [quiet], by address, marked as silent. */
    fun hush(quiet: Set<String>): GalaxyMap {
        if (quiet.isEmpty()) return this
        val off = BooleanArray(nodes.size)
        // Every node comes after the one before it on its way.
        return copy(nodes = nodes.mapIndexed { i, n ->
            val waiting = n.link != null && n.id in quiet
            val cut = !waiting && n.prev?.let(::place)?.let { off[it] } == true
            off[i] = waiting || cut
            if (off[i]) n.copy(waiting = waiting, cut = cut) else n
        })
    }

    /** This device's direct links and all of the user's devices, round it like
     *  the hours of a clock: the user's first, public nodes last. Only a link
     *  is a line. */
    val close: GalaxyMap by lazy {
        val me = node(ME)
        if (!running || me == null) return@lazy this
        val all = nodes.filter { !it.me && (it.mine || it.link != null) }
            .sortedWith(compareBy({ if (it.mine) 0 else if (it.public) 2 else 1 }, { hash(it.id) }, { it.id }))
        // Past a few they take turns further out, so names have room.
        val rows = if (all.size <= 8) 1 else if (all.size <= 20) 2 else 3
        val back = Camera.HOME.back
        val lines = ArrayList<Line>()
        val placed = all.mapIndexed { i, n ->
            val a = Math.PI / 2 - 2 * Math.PI * i / all.size
            if (n.link != null) lines += Line(0, i + 1, n.link)
            n.copy(
                pos = back.of(Spot(Math.cos(a), Math.sin(a), 0.0)) * (WHEEL * (1 + 0.42 * (i % rows))),
                prev = if (n.link == null) null else ME,
                day = null,
            )
        }
        GalaxyMap(true, listOf(me) + placed, lines, listOf(WHEEL * (1 + 0.42 * (rows - 1))), span = 1)
    }

    /** Works out now what a frame would otherwise wait for. */
    fun ready(): GalaxyMap = apply { index; kids; plain; joined; reached; maxHop; if (span == null && running) close.ready() }

    companion object {
        const val ME = "me"

        /** Nodes drawn at most, the nearest first. */
        const val MAX_FAR = 3000

        /** The globes drawn at most. */
        private const val MAX_SHELLS = 14

        /** How far from this device the nodes of [close] are. */
        private const val WHEEL = 2.5

        fun globe(hop: Int, rings: List<Double>): Double = when {
            rings.isEmpty() -> 1.3 + 0.85 * hop
            hop < 1 -> 0.0
            hop <= rings.size -> rings[hop - 1]
            else -> rings.last() + 0.85 * (hop - rings.size)
        }

        /** The hops whose globes are drawn: all of them, or in a very deep tree
         *  the nearest, then evenly out to the last. */
        fun shells(maxHop: Int): List<Int> {
            if (maxHop <= MAX_SHELLS) return (1..max(1, maxHop)).toList()
            val near = MAX_SHELLS / 2
            val rest = MAX_SHELLS - near
            return (1..near) + (1..rest).map { near + (maxHop - near) * it / rest }
        }

        /** A steady number per node (FNV-1a), so ties never change places. */
        fun hash(s: String): ULong {
            var h = 0xCBF29CE484222325UL
            for (c in s) h = (h xor c.code.toULong()) * 0x100000001B3UL
            return h
        }

        private fun shortName(npub: String?, node: String): String = when {
            npub != null -> NodeStatus.short(npub)
            node.length > 10 -> "node ${node.take(4)}…${node.takeLast(4)}"
            else -> "node $node"
        }

        /** The map of [read], with [learned] steps of the last days joined on.
         *  [places] keeps every node where it was. */
        fun build(read: MeshRead, learned: Map<String, Step> = emptyMap(), places: GalaxyPlaces = GalaxyPlaces()): GalaxyMap {
            if (!read.running) {
                places.clear()
                return GalaxyMap()
            }
            return places.lay(known(read, learned))
        }

        private class Made(val id: String) {
            var mine = false
            var link: LinkKind? = null
            var session = false
            var ours: Boolean? = null
            var rttMs: Double? = null
            var hop: Int? = null
            var prev: String? = null
            var day: Int? = null
        }

        /** Everything but where it is drawn: who is who, and how far. */
        fun known(read: MeshRead, learned: Map<String, Step> = emptyMap()): GalaxyMap {
            fun key(a: String) = if (a == read.me) ME else a

            // The tree: child to parent.
            val parent = HashMap<String, String>()
            val found = LinkedHashMap<String, Made>()
            fun make(id: String) = found.getOrPut(id) { Made(id) }
            make(ME)
            for (way in read.tree + read.routes) {
                way.forEach { make(key(it)) }
                for (i in 1 until way.size) if (way[i - 1] != way[i]) parent.putIfAbsent(key(way[i - 1]), key(way[i]))
            }
            val root = read.root?.let(::key)?.also(::make)
            for (l in read.links) if (key(l.node) != ME) make(l.node).apply { link = l.kind; rttMs = l.rttMs }
            for (s in read.sessions) if (key(s.node) != ME) {
                make(s.node).apply { session = true; ours = s.ours; rttMs = rttMs ?: s.rttMs }
            }
            for (s in read.saved) if (s.device && key(s.node) != ME) make(s.node).mine = true

            // The learned steps join on to what is known now, and change none of it.
            val current = HashSet(found.keys)
            for ((id, s) in learned) if (id != read.me && s.parent != read.me) {
                for (i in listOf(id, s.parent)) if (i !in found) make(i).day = s.day
            }

            // How far: over links and the tree's branches, nearest first.
            val next = HashMap<String, LinkedHashSet<String>>()
            fun join(a: String, b: String) {
                next.getOrPut(a) { LinkedHashSet() }.add(b)
                next.getOrPut(b) { LinkedHashSet() }.add(a)
            }
            parent.forEach { (a, b) -> join(a, b) }
            for (n in found.values) if (n.link != null) join(ME, n.id)
            val order = arrayListOf(found.getValue(ME).apply { hop = 0 })
            var at = 0
            while (at < order.size) {
                val from = order[at++]
                // Of two ways as short, the one through our own parent in the tree.
                next[from.id].orEmpty().filter { found.getValue(it).hop == null }
                    .sortedWith(compareBy({ from.id != ME || it != parent[ME] }, { hash(it) }, { it }))
                    .forEach { id -> order += found.getValue(id).apply { hop = from.hop!! + 1; prev = from.id } }
            }
            attach(learned, parent, found, order)
            found.values.removeAll { it.id !in current && it.hop == null }

            // The nearest, and everyone we have something to do with, with the way to them.
            val counted = found.values.filter { it.id in current && (it.hop != null || !it.mine) }
            val keep = HashSet<String>()
            order.take(MAX_FAR).forEach { keep += it.id }
            for (n in found.values) if (n.mine || n.link != null || n.session || n.id == root) {
                var up: String? = n.id
                while (up != null && keep.add(up)) up = found.getValue(up).prev
            }
            val placed = order.filter { it.id in keep }
            val homeless = found.values.filter { it.hop == null && it.id in keep }.sortedBy { it.id }

            val alias = read.saved.associate { it.node to it.alias }
            val nodes = (placed + homeless).map { n ->
                val npub = if (n.id == ME) read.npub else read.npubs[n.id]
                val called = alias[n.id]?.takeIf { it.isNotEmpty() }
                val public = n.id in read.public && !n.mine
                Node(
                    id = n.id,
                    name = when {
                        n.id == ME -> "Device"
                        called != null -> called
                        public -> GalaxyWords.PUBLIC_NODE
                        n.id == root -> "Root"
                        else -> shortName(npub, n.id)
                    },
                    shortName = called?.let { "$it.fips" },
                    npub = npub, root = n.id == root && n.id != ME, mine = n.mine, public = public,
                    link = n.link, session = n.session, ours = n.ours, rttMs = n.rttMs,
                    parent = parent[n.id], hop = n.hop, prev = n.prev, day = n.day,
                )
            }
            val index = HashMap<String, Int>(nodes.size * 2)
            nodes.forEachIndexed { i, n -> index[n.id] = i }
            return GalaxyMap(
                running = true,
                nodes = nodes,
                lines = trace(nodes, index, parent),
                left = read.more + counted.size - placed.count { it.id in current },
            )
        }

        /** Learned steps go out from the nodes that have a place, nearest first. */
        private fun attach(learned: Map<String, Step>, parent: Map<String, String>, found: Map<String, Made>, order: MutableList<Made>) {
            val next = HashMap<String, MutableList<String>>()
            // A node with a parent now has no use for an older one.
            for ((id, s) in learned) if (id !in parent && id != s.parent && id in found && s.parent in found) {
                next.getOrPut(id) { ArrayList() } += s.parent
                next.getOrPut(s.parent) { ArrayList() } += id
            }
            if (next.isEmpty()) return
            val rows = ArrayList<MutableList<Made>>()
            fun put(n: Made) {
                while (rows.size <= n.hop!!) rows += ArrayList<Made>()
                rows[n.hop!!] += n
            }
            order.filter { it.id in next }.forEach(::put)
            var hop = 0
            while (hop < rows.size) {
                for (at in rows[hop]) for (id in next[at.id].orEmpty().sortedWith(compareBy({ hash(it) }, { it }))) {
                    val n = found.getValue(id)
                    if (n.hop != null) continue
                    n.hop = hop + 1
                    n.prev = at.id
                    order += n
                    put(n)
                }
                hop++
            }
        }

        /** The way to each node, and the steps in the tree beside it. */
        private fun trace(nodes: List<Node>, index: Map<String, Int>, parent: Map<String, String>): List<Line> = buildList {
            nodes.forEachIndexed { i, n ->
                if (n.hop == null) return@forEachIndexed
                val from = n.prev?.let { index[it] }
                if (from != null) {
                    val step = parent[n.id] == n.prev || parent[n.prev] == n.id
                    add(Line(from, i, if (nodes[from].me) n.link else null, old = !step && n.link == null))
                }
                val up = parent[n.id]
                val k = up?.let { index[it] }
                if (k != null && up != n.prev && nodes[k].prev != n.id) {
                    val hop = nodes[k].hop ?: return@forEachIndexed
                    add(if (hop <= n.hop) Line(k, i) else Line(i, k))
                }
            }
        }
    }
}
