package org.fips.node.galaxy

import org.fips.node.galaxy.MeshRead.Link
import org.fips.node.galaxy.MeshRead.Saved
import org.fips.node.galaxy.MeshRead.Session
import org.fips.node.galaxy.Meshes.grown
import org.fips.node.galaxy.Meshes.id
import org.fips.node.galaxy.Meshes.mesh
import org.fips.node.galaxy.Meshes.named
import org.fips.node.galaxy.Meshes.npub
import org.fips.node.galaxy.Meshes.told
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.hypot

/** Who is who on the map, what is a line, and where everything is drawn. */
class GalaxyMapTest {
    @Test
    fun theReadIsParsed() {
        val r = MeshRead.parse(
            """{"running":true,"error":null,"node":"0a","npub":"npub1me","links":[{"node":"01","npub":"npub1a","kind":"aware","rtt_ms":4.5,"last_seen_ms":17},
            {"node":"02","npub":"npub1b","kind":"new","rtt_ms":null,"last_seen_ms":0}],
            "tree":{"root":"0f","root_npub":"npub1r","mine":["0a","01","0f"],"peers":[["01","0f"]]},"sessions":[{"node":"03","npub":null,"rtt_ms":9,"ours":false}],
            "routes":[["03","04"]],"more":2,"npubs":[{"node":"04","npub":"npub1d"}],"public":[{"node":"01","npub":"npub1a"}],
            "saved":[{"node":"03","npub":"npub1c","alias":"nas","device":true}]}""",
        )
        assertEquals(listOf(Link("01", LinkKind.AWARE, 4.5), Link("02", LinkKind.OTHER, null)), r.links)
        assertEquals(mapOf("01" to 17L, "02" to 0L), r.heard)
        assertEquals(listOf(listOf("0a", "01", "0f"), listOf("01", "0f")), r.tree)
        assertEquals(listOf(Session("03", 9.0, false)), r.sessions)
        assertEquals(listOf(Saved("03", "npub1c", "nas", true)), r.saved)
        assertEquals(mapOf("01" to "npub1a", "02" to "npub1b", "03" to "npub1c", "04" to "npub1d", "0f" to "npub1r"), r.npubs)
        assertTrue(r.whole)
        assertTrue(MeshRead.parse("""{"running":false}""").run { answered && !whole })
        assertFalse(MeshRead.parse("""{"running":false,"error":"x"}""").answered)
        assertFalse(MeshRead.parse("no").answered)
    }

    /** Every line is a link or a step the node told of, and every dot has a
     *  line that goes on to this device. */
    @Test
    fun everyDotHasARealLine() {
        for (count in listOf(10, 150, 1000)) {
            val read = grown(count)
            val m = GalaxyMap.build(read)
            assertEquals(count, m.nodes.size)
            assertEquals("all of them, and nothing else", told(read), m.lines.map { m.named(it) }.toSet())
            assertEquals("each once", told(read).size, m.lines.size)
            for (n in m.nodes) {
                val way = m.way(n.id)
                assertEquals(GalaxyMap.ME, way.first())
                assertEquals(n.id, way.last())
                way.zipWithNext { a, b -> assertTrue(setOf(a, b) in told(read)) }
            }
        }
        val m = GalaxyMap.build(mesh())
        assertEquals(LinkKind.TCP, m.lines.first { m.named(it) == setOf("me", id(2)) }.link)
        assertNull(m.lines.first { m.named(it) == setOf(id(4), id(1)) }.link)
        assertEquals(listOf(0, 1, 1, 2, 3, 4), listOf(GalaxyMap.ME, id(2), id(3), id(1), id(4), id(5)).map { m.node(it)?.hop })
    }

    /** One of the user's devices with no path to it is in Go to, not a dot with no line. So is a session. */
    @Test
    fun withNoPathThereIsNoDot() {
        val base = mesh()
        val m = GalaxyMap.build(base.copy(saved = base.saved + Saved(id(8), npub(8), null, true), sessions = base.sessions + Session(id(9), null, null)))
        val listed = GalaxyWords.places(m).flatMap { it.second }.map { it.id }
        for (n in listOf(id(8), id(9))) {
            assertNotNull(m.node(n))
            assertNull(m.node(n)?.pos)
            assertTrue(n in listed)
        }
    }

    @Test
    fun whoIsWho() {
        val base = mesh()
        val m = GalaxyMap.build(base.copy(
            public = setOf(id(2)),
            saved = base.saved + Saved(id(4), npub(4), "old", false),
            npubs = base.npubs + (id(4) to npub(4)),
        ))
        assertEquals("laptop", m.node(id(3))?.name)
        assertEquals("laptop.fips", m.node(id(3))?.shortName)
        assertTrue(m.node(id(3))!!.mine)
        assertEquals("Public node", m.node(id(2))?.name)
        assertEquals("Root", m.node(id(1))?.name)
        assertEquals("old", m.node(id(4))?.name)
        assertFalse("saved before adding let one in", m.node(id(4))!!.mine)
        assertEquals("node ${id(5).take(4)}…${id(5).takeLast(4)}", m.node(id(5))?.name)
        assertEquals(npub(0), m.node(GalaxyMap.ME)?.npub)
    }

    @Test
    fun thisDeviceCanBeTheRoot() {
        val m = GalaxyMap.build(MeshRead(running = true, me = id(0), root = id(0), tree = listOf(listOf(id(0)), listOf(id(2), id(0))), links = listOf(Link(id(2), LinkKind.UDP, null))))
        assertEquals(2, m.nodes.size)
        assertEquals("Device", m.node(GalaxyMap.ME)?.name)
        assertEquals(1, m.lines.size)
        assertFalse(GalaxyMap.build(MeshRead()).running)
    }

    /** Of two ways as short, the one through our own parent in the tree. */
    @Test
    fun anEqualWayGoesThroughOurParent() {
        for (up in listOf(2, 3)) {
            val m = GalaxyMap.build(MeshRead(
                running = true, me = id(0), root = id(1), links = listOf(Link(id(2), LinkKind.UDP, null), Link(id(3), LinkKind.UDP, null)),
                tree = listOf(listOf(id(0), id(up), id(1)), listOf(id(2), id(1)), listOf(id(3), id(1))),
            ))
            assertEquals(id(up), m.node(id(1))?.prev)
        }
    }

    /** Seen earlier: there with its line, dim. One whose path no longer joins ours is left out. */
    @Test
    fun seenEarlier() {
        val now = mesh().copy(routes = emptyList(), sessions = emptyList())
        val steps = mapOf(id(4) to Step(id(1), 97), id(20) to Step(id(21), 99))
        val m = GalaxyMap.build(now, steps)
        assertEquals(97, m.node(id(4))?.day)
        assertEquals(3, m.node(id(4))?.hop)
        val line = m.lines.first { m.named(it) == setOf(id(4), id(1)) }
        assertTrue(line.old)
        assertFalse(m.joined(line))
        assertNull(m.node(id(1))?.day)
        assertNull(m.node(id(20)))
        assertEquals(0, m.left)
        assertEquals("what is known now wins", GalaxyMap.build(mesh()), GalaxyMap.build(mesh(), mapOf(id(4) to Step(id(2), 99))))
    }

    @Test
    fun theNearestAreDrawnAndTheRestCounted() {
        val read = grown(GalaxyMap.MAX_FAR + 400).copy(more = 5)
        val m = GalaxyMap.build(read)
        val placed = m.nodes.count { it.pos != null }
        assertTrue(placed in GalaxyMap.MAX_FAR..GalaxyMap.MAX_FAR + 10)
        assertEquals(405 + GalaxyMap.MAX_FAR, m.left + placed)
        for (n in m.nodes) assertTrue(m.way(n.id).isNotEmpty())
    }

    /** At first sight nothing covers anything, each node is on its hop's globe,
     *  and lines go outward. */
    @Test
    fun readableAtEverySize() {
        for ((count, apart) in listOf(10 to 0.4, 150 to 0.1, 1000 to 0.04)) {
            val m = GalaxyMap.build(grown(count))
            val flat = m.nodes.filter { !it.me }.map { n ->
                assertEquals(m.globe(n.hop!!), n.pos!!.length, 1e-6)
                Camera.HOME.of(n.pos)
            }
            var least = Double.MAX_VALUE
            for (i in flat.indices) for (k in 0 until i) least = minOf(least, hypot(flat[i].x - flat[k].x, flat[i].y - flat[k].y))
            assertTrue("$count nodes: $least", least > apart)
            assertTrue("clear of this device", flat.all { hypot(it.x, it.y) > 0.6 })
        }
    }

    @Test
    fun nodesStayPutWhenTheMeshChanges() {
        val places = GalaxyPlaces()
        val read = grown(300)
        val a = GalaxyMap.build(read, places = places)
        assertEquals("the same again", a, GalaxyMap.build(read, places = places))
        val b = GalaxyMap.build(read.copy(routes = read.routes.dropLast(6) + listOf(listOf(id(900), id(4)))), places = places)
        val moved = a.nodes.count { n -> b.node(n.id)?.pos?.let { (it - n.pos!!).length > 1e-9 } == true }
        assertEquals(0, moved)
        assertNotNull(b.node(id(900))?.pos)
    }

    /** Close: the links and all of the user's devices, and only a link is a line. */
    @Test
    fun closeHoldsTheLinksAndYourDevices() {
        val base = mesh()
        val m = GalaxyMap.build(base.copy(public = setOf(id(2)), saved = base.saved + Saved(id(5), npub(5), "cabin", true)))
        val c = m.close
        assertEquals(setOf(GalaxyMap.ME, id(2), id(3), id(5)), c.nodes.map { it.id }.toSet())
        assertEquals("public nodes last", id(2), c.nodes.last().id)
        assertEquals(setOf(setOf("me", id(2)), setOf("me", id(3))), c.lines.map { c.named(it) }.toSet())
        assertEquals("how far it really is", 4, c.node(id(5))?.hop)
        assertEquals(1, c.maxHop)
        assertTrue(c.plain.none { it })
    }

    @Test
    fun aSilentLinkAndWhatIsBehindItHaveNoLine() {
        val m = GalaxyMap.build(mesh()).hush(setOf(id(2)))
        assertTrue(m.node(id(2))!!.waiting)
        assertEquals(listOf(true, true, true, false), listOf(1, 4, 5, 3).map { m.node(id(it))!!.cut })
        assertEquals(listOf(setOf("me", id(3))), m.joined.map { m.named(it) })
        assertEquals(2, m.reached.count { it })
        assertEquals("1 direct connection, 1 reconnecting", GalaxyWords.links(m))
        assertEquals(1, m.close.joined.size)
    }

    @Test
    fun reachIsForYourDevicesOnly() {
        val base = mesh()
        val m = GalaxyMap.build(base.copy(saved = base.saved + Saved(id(5), npub(5), "cabin", true), npubs = base.npubs + (id(5) to npub(5))))
        val a = m.say(emptyMap())
        assertEquals(listOf(Reach.Linked, Reach.Checking, null), listOf(3, 5, 4).map { a.node(id(it))?.reach })
        val gone = m.say(mapOf(npub(5) to Reach.Gone))
        assertEquals(Reach.Gone, gone.node(id(5))?.reach)
        assertFalse(gone.joined.any { id(5) in gone.named(it) })
    }

    @Test
    fun globesAreCapped() {
        assertEquals((1..14).toList(), GalaxyMap.shells(14))
        assertEquals(14, GalaxyMap.shells(40).size)
        assertEquals(40, GalaxyMap.shells(40).last())
    }
}
