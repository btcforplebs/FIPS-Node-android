package org.fips.node.galaxy

import java.io.File

/**
 * The steps in the tree learned in the last 7 days, in one small file on this
 * phone, so the map still shows nodes this one has no path to right now.
 *
 * It holds a node's address, the address of the one after it, and the last day
 * that was known. Never an npub, a name, an IP address, a session, or whom
 * this device looked up: the end of a learned way is where this device went,
 * so only the steps above it are kept. Nothing of the user's own devices.
 */
data class GalaxyMemory(
    /** This node's address. With another one the node was reset, and the rest is void. */
    val me: String? = null,
    val steps: Map<String, Step> = emptyMap(),
) {
    /** With what [read] tells. [mine]: the user's devices, by address. */
    fun learn(read: MeshRead, mine: Set<String>, today: Int): GalaxyMemory {
        val me = read.me ?: return this
        val out = HashMap(if (this.me == null || this.me == me) steps else emptyMap())
        // One seen before it was the user's was kept as a stranger.
        out.entries.removeAll { (id, s) -> id in mine || s.parent in mine }
        fun keep(id: String) = id != me && id !in mine && ADDRESS.matches(id)
        // A way that another one goes on through isn't the end of a search.
        val through = HashSet<String>()
        for (way in read.routes) for (i in 1 until way.size) through += way[i]
        each(read) { id, up, told ->
            if ((told || id in through) && (id in out || out.size < MOST) && keep(id) && keep(up)) out[id] = Step(up, today)
        }
        return GalaxyMemory(me, out)
    }

    /** Without what is over 7 days old. Only as the map opens: nothing goes away under the eye. */
    fun prune(today: Int) = copy(steps = steps.filterValues { it.day in today - DAYS..today + 1 })

    fun encode(): String = buildString {
        append(MARK).append(' ').append(me ?: "-").append('\n')
        for ((id, s) in steps) append(id).append(' ').append(s.parent).append(' ').append(s.day).append('\n')
    }

    companion object {
        const val DAYS = 7
        const val MOST = 5000
        private const val MARK = "map1"
        private val ADDRESS = Regex("[0-9a-f]{32}")

        /** Every step [read] tells of; `told`: by the tree, not by a search. */
        fun each(read: MeshRead, take: (id: String, up: String, told: Boolean) -> Unit) {
            for ((ways, told) in listOf(read.tree to true, read.routes to false)) for (way in ways) {
                for (i in 1 until way.size) if (way[i - 1] != way[i]) take(way[i - 1], way[i], told)
            }
        }

        /** Null for a file that isn't whole. */
        fun decode(text: String): GalaxyMemory? {
            if (!text.endsWith('\n')) return null
            val rows = text.trimEnd('\n').split('\n').map { it.split(' ') }
            val head = rows.first()
            if (head.size != 2 || head[0] != MARK || rows.size - 1 > MOST) return null
            val me = head[1].takeIf { it != "-" }
            if (me != null && !ADDRESS.matches(me)) return null
            val steps = HashMap<String, Step>()
            for (row in rows.drop(1)) {
                val day = row.getOrNull(2)?.toIntOrNull()
                if (row.size != 3 || day == null || !ADDRESS.matches(row[0]) || !ADDRESS.matches(row[1])) return null
                steps[row[0]] = Step(row[1], day)
            }
            return GalaxyMemory(me, steps)
        }
    }
}

/**
 * Makes the map from what the node says now and what was learned before. Its
 * calls take longer than a frame: off the main thread, one at a time.
 */
class GalaxyKeeper(
    /** Null: nothing is kept (the demo). In a folder no backup takes. */
    private val file: File?,
    now: Long,
) {
    private var memory = GalaxyMemory()
    private var saved: GalaxyMemory
    private val places = GalaxyPlaces()

    /** Every step seen since the map opened, also those the file never gets, so
     *  nothing goes away while it is looked at. */
    private var here: Map<String, Step> = emptyMap()
    private var last = MeshRead()
    private var good: Long? = null
    private var made: Pair<MeshRead, GalaxyMap>? = null

    init {
        val had = file?.takeIf { it.exists() }?.let { f -> runCatching { GalaxyMemory.decode(f.readText()) }.getOrNull() }
        memory = (had ?: GalaxyMemory()).prune(Step.day(now))
        saved = had ?: memory
    }

    /** The map after a new read. One that failed changes nothing for a minute. */
    @Synchronized
    fun take(read: MeshRead, now: Long): GalaxyMap {
        val since = good
        val whole = read.answered && (read.whole || !read.running)
        val use = when {
            whole -> read
            since != null && now - since < GRACE_MS -> last
            else -> read
        }
        if (whole) { good = now; last = read }
        // Nothing new.
        made?.let { (from, map) -> if (from == use) return map }
        if (use.whole && use.me != null) {
            val mine = use.saved.filter { it.device }.map { it.node }.toSet()
            // The node was reset: what was seen by the old one goes too.
            if (memory.me != null && memory.me != use.me) here = emptyMap()
            val today = Step.day(now)
            val strangers = memory.steps.any { (id, s) -> id in mine || s.parent in mine }
            memory = memory.learn(use, mine, today)
            // Nodes come and go for hours; don't keep them all.
            val seen = if (here.size > 2 * GalaxyMap.MAX_FAR) HashMap() else HashMap(here)
            GalaxyMemory.each(use) { id, up, _ -> seen[id] = Step(up, today) }
            here = seen
            if (strangers) save()
        }
        val steps = HashMap(memory.steps)
        for ((id, s) in here) if (s.day >= (steps[id]?.day ?: 0)) steps[id] = s
        return GalaxyMap.build(use, steps, places).ready().also { made = use to it }
    }

    @Synchronized
    fun save() {
        val file = file ?: return
        if (memory == saved) return
        // Not written, such as on a full disk: the next save tries again.
        runCatching {
            file.parentFile?.mkdirs()
            val part = File(file.path + ".part")
            part.writeText(memory.encode())
            check(part.renameTo(file))
            saved = memory
        }
    }

    /** "Forget seen nodes": what the node knows now stays on the map. */
    @Synchronized
    fun forget(): GalaxyMap {
        memory = GalaxyMemory(memory.me)
        here = emptyMap()
        // Gone first: the new one may not get written.
        file?.let { f ->
            if (f.exists() && !f.delete()) runCatching { f.writeText("") }
            saved = GalaxyMemory()
        }
        return GalaxyMap.build(last, places = places).ready().also { made = last to it }
    }

    private companion object {
        const val GRACE_MS = 60_000L
    }
}
