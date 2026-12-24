package org.fips.node.galaxy

import org.fips.node.galaxy.MeshRead.Link
import org.fips.node.galaxy.MeshRead.Saved
import org.fips.node.galaxy.MeshRead.Session
import java.security.MessageDigest

/** Made-up meshes for the tests. */
object Meshes {
    private val ids = HashMap<Int, String>()

    /** The address of node [i]: 32 hex digits. 0 is this device. */
    fun id(i: Int): String = ids.getOrPut(i) {
        MessageDigest.getInstance("SHA-256").digest("map test $i".toByteArray()).take(16).joinToString("") { "%02x".format(it) }
    }

    fun npub(i: Int) = "npub1" + "q".repeat(50) + "%08d".format(i)

    /** Root 1; server 2 (linked, TCP) under it; this device under 2; our laptop
     *  3 (linked) under us; 4 under 1, and 5 under 4: in a session with us, and
     *  a place this device looked up. */
    fun mesh() = MeshRead(
        running = true, me = id(0), npub = npub(0), root = id(1),
        links = listOf(Link(id(2), LinkKind.TCP, 20.0), Link(id(3), LinkKind.LAN, 3.0)),
        tree = listOf(listOf(id(0), id(2), id(1)), listOf(id(2), id(1)), listOf(id(3), id(0), id(2), id(1))),
        routes = listOf(listOf(id(5), id(4), id(1))),
        sessions = listOf(Session(id(5), 90.0, ours = true)),
        npubs = mapOf(id(2) to npub(2), id(3) to npub(3)),
        saved = listOf(Saved(id(3), npub(3), "laptop", true)),
    )

    /** [count] nodes, grown as real meshes are: most join a node that already has many. */
    fun grown(count: Int, seed: Long = 7): MeshRead {
        val base = mesh()
        val way = hashMapOf(2 to listOf(id(2), id(1)), 4 to listOf(id(4), id(1)), 1 to listOf(id(1)))
        val doors = arrayListOf(1, 2, 2, 4)
        val dice = java.util.Random(seed)
        val routes = ArrayList(base.routes)
        for (k in 100 until 100 + count - 6) {
            var up = doors[dice.nextInt(doors.size)]
            while (way.getValue(up).size > 7) up = doors[dice.nextInt(doors.size)]
            way[k] = listOf(id(k)) + way.getValue(up)
            doors += listOf(up, k)
            routes += way.getValue(k).take(2)
        }
        return base.copy(routes = routes)
    }

    fun GalaxyMap.named(l: GalaxyMap.Line) = setOf(nodes[l.a].id, nodes[l.b].id)

    /** Every step this read tells of, and the links. */
    fun told(read: MeshRead): Set<Set<String>> {
        fun key(a: String) = if (a == read.me) GalaxyMap.ME else a
        return (read.tree + read.routes).flatMap { w -> w.zipWithNext { a, b -> setOf(key(a), key(b)) } }.toSet() +
            read.links.map { setOf(GalaxyMap.ME, it.node) }
    }
}
