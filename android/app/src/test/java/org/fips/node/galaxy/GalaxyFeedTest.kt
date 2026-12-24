package org.fips.node.galaxy

import org.fips.node.NodeStatus.SavedPeer
import org.fips.node.galaxy.MeshRead.Saved
import org.fips.node.galaxy.Meshes.id
import org.fips.node.galaxy.Meshes.mesh
import org.fips.node.galaxy.Meshes.npub
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** What is remembered and what never is, the checks of the user's devices,
 *  silent links, the public count, and the words. */
class GalaxyFeedTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val day = 86_400_000L
    private val now = 20_000 * day
    private val nothing = mesh().copy(routes = emptyList(), sessions = emptyList())

    // ---- what is kept ----

    /** Addresses only. Not the end of a search, and nothing of the user's devices. */
    @Test
    fun theFileHoldsNoSecrets() {
        val file = File(tmp.root, "map")
        val keeper = GalaxyKeeper(file, now)
        val read = mesh().run { copy(routes = routes + listOf(listOf(id(7), id(3)))) }
        keeper.take(read, now)
        keeper.save()
        val text = file.readText()
        assertTrue(text.lines().drop(1).filter { it.isNotEmpty() }.all { it.matches(Regex("[0-9a-f]{32} [0-9a-f]{32} \\d+")) })
        assertTrue("a step above a search's end", "${id(4)} ${id(1)}" in text)
        assertTrue("a linked node's own", "${id(2)} ${id(1)}" in text)
        assertFalse("whom this device looked up", id(5) in text)
        assertFalse("the user's device", id(3) in text)
        assertFalse(id(7) in text)
        assertFalse("npub" in text || "laptop" in text)
    }

    @Test
    fun itRemembersForSevenDaysAndForgets() {
        val file = File(tmp.root, "map")
        GalaxyKeeper(file, now).apply { take(mesh(), now); save() }
        val later = GalaxyKeeper(file, now + 7 * day)
        assertEquals(20_000, later.take(nothing, now + 7 * day).node(id(4))?.day)
        assertNull(GalaxyKeeper(file, now + 8 * day).take(nothing, now + 8 * day).node(id(4)))
        assertNull(later.forget().node(id(4)))
        later.save()
        assertNull(GalaxyKeeper(file, now + 7 * day).take(nothing, now + 7 * day).node(id(4)))
    }

    @Test
    fun aResetNodeForgetsAndSoDoesABrokenFile() {
        val file = File(tmp.root, "map")
        GalaxyKeeper(file, now).apply { take(mesh(), now); save() }
        val other = nothing.copy(me = id(50), tree = listOf(listOf(id(50), id(2), id(1)), listOf(id(2), id(1))))
        assertNull(GalaxyKeeper(file, now).take(other, now).node(id(4)))
        for (bad in listOf("", "map1 -", "map2 -\n", file.readText().dropLast(5), file.readText() + "x y 3\n")) {
            assertNull(bad.take(9), GalaxyMemory.decode(bad))
            val broken = File(tmp.root, "bad").apply { writeText(bad) }
            assertNull(GalaxyKeeper(broken, now).take(nothing, now).node(id(4)))
        }
        assertEquals(GalaxyMemory(), GalaxyMemory.decode(GalaxyMemory().encode()))
    }

    /** One seen before it was added was kept as a stranger. */
    @Test
    fun anAddedDeviceIsNoStrangerInTheFile() {
        val file = File(tmp.root, "map")
        GalaxyKeeper(file, now).apply { take(mesh(), now); save() }
        assertTrue(id(4) in file.readText())
        GalaxyKeeper(file, now).take(mesh().run { copy(saved = saved + Saved(id(4), npub(4), null, true)) }, now)
        assertFalse(id(4) in file.readText())
    }

    @Test
    fun aFailedReadChangesNothingForAMinute() {
        val keeper = GalaxyKeeper(null, now)
        val map = keeper.take(mesh(), now)
        assertEquals(map, keeper.take(MeshRead(error = "no answer"), now + 59_000))
        assertEquals(map, keeper.take(mesh().copy(error = "part", links = emptyList()), now + 59_000))
        assertFalse(keeper.take(MeshRead(error = "no answer"), now + 61_000).running)
        keeper.take(mesh(), now + 62_000)
        assertFalse("it said it is off", keeper.take(MeshRead(), now + 63_000).running)
        // A node that goes while the map is open stays on it, dim.
        keeper.take(mesh(), now + 64_000)
        assertNotNull(keeper.take(nothing, now + 66_000).node(id(5))?.day)
    }

    // ---- checks ----

    @Test
    fun whichDevicesAreCheckedAndWhen() {
        val c = GalaxyChecks()
        val own = (1..6).map { "d$it" }.toSet()
        assertEquals("linked ones need none, four at once", listOf("d2", "d3", "d4", "d5"), c.due(own, setOf("d1"), 0))
        assertTrue(c.due(own, setOf("d1"), 2_000).isEmpty())
        c.got("d2", Answer.Reached(3))
        assertEquals(Reach.Away(3), c.reach["d2"])
        assertEquals(listOf("d6"), c.due(own, setOf("d1"), 4_000))
        for (d in listOf("d3", "d4", "d5", "d6")) c.got(d, Answer.Reached(null))
        assertEquals("after 30 s", listOf("d2", "d3", "d4", "d5"), c.due(own, setOf("d1"), 30_000))
        c.pause()
        assertEquals("what was known stands", Reach.Away(3), c.reach["d2"])
        assertEquals(4, c.due(own, setOf("d1"), 31_000).size)
    }

    @Test
    fun oneMissDoesNotSayItIsGone() {
        val c = GalaxyChecks()
        fun ask(at: Long, a: Answer): Reach { assertEquals(listOf("d"), c.due(setOf("d"), emptySet(), at)); c.got("d", a); return c.reach.getValue("d") }
        assertEquals(Reach.Checking, ask(0, Answer.Missed))
        assertEquals("asked again at once", Reach.Gone, ask(2_000, Answer.Missed))
        assertEquals(Reach.Away(2), ask(32_000, Answer.Reached(2)))
        assertEquals(Reach.Away(2), ask(62_000, Answer.Unsure))
        assertEquals(Reach.Away(2), ask(64_000, Answer.Unsure))
        assertEquals(Reach.Away(2), ask(94_000, Answer.Unsure))
        assertEquals(Reach.Gone, ask(124_000, Answer.Unsure))
        assertEquals("a check that didn't run says nothing", Reach.Gone, ask(154_000, Answer.None))
        // A link says it all; when it goes, the device is asked anew.
        c.due(setOf("d"), setOf("d"), 156_000)
        assertEquals(listOf("d"), c.due(setOf("d"), emptySet(), 158_000))
        assertEquals(Reach.Checking, c.reach["d"])
    }

    @Test
    fun theCoresAnswers() {
        assertEquals(
            listOf(null, Answer.Reached(3), Answer.Reached(null), Answer.Missed, Answer.Unsure, Answer.None, Answer.None),
            listOf("running", "reached 3", "reached", "missed", "unsure", "none", "").map(Answer::of),
        )
    }

    // ---- silent links ----

    @Test
    fun onlyWhatArrivesEndsASilence() {
        val change = listOf(100_000L)
        fun quiet(heard: Long, at: Long) = GalaxySilence.quiet(mapOf("a" to heard), change, at).isNotEmpty()
        assertFalse("no change", GalaxySilence.quiet(mapOf("a" to 1L), emptyList(), 100_000).isNotEmpty())
        assertFalse(quiet(98_000, 107_900))
        assertTrue(quiet(98_000, 108_000))
        assertTrue("a straggler from the old network proves nothing", quiet(101_000, 109_000))
        assertFalse("heard over the new one", quiet(103_000, 130_000))
        assertFalse("the node doesn't say", quiet(0, 130_000))
        assertTrue("the first change after it counts", GalaxySilence.quiet(mapOf("a" to 98_000L), listOf(100_000, 107_000), 108_500).isNotEmpty())
        // Heard every 5 s: never marked, whenever the change was.
        for (at in 0L..60_000L step 500) for (c in 0L..5_000L step 250) {
            assertTrue(GalaxySilence.quiet(mapOf("a" to (1_000_000 + at / 5_000 * 5_000)), listOf(1_000_000 + c), 1_000_000 + at).isEmpty())
        }
    }

    @Test
    fun onlyAnotherNetworkIsAChange() {
        val n = NetworkChanges()
        listOf("wifi" to 1L, "wifi" to 2L, "mobile" to 3L, "mobile" to 4L, "" to 5L, "wifi" to 6L).forEach { (s, at) -> n.saw(s, at) }
        assertEquals(listOf(3L, 5L, 6L), n.times)
        repeat(200) { n.saw("$it", it.toLong()) }
        assertEquals(50, n.times.size)
    }

    // ---- the public count ----

    @Test
    fun thePublicListIsReadSeldom() {
        var reads = 0
        var answer = 700
        var kept: Pair<Int, Long>? = null
        fun crowd() = GalaxyCrowd({ reads++; answer }, { kept }, { n, at -> kept = n to at })
        val c = crowd()
        c.look(now); c.look(now + 2_000); c.look(now + 29 * 60_000)
        assertEquals(1, reads)
        assertEquals("About 700 public nodes worldwide, not your connections", c.line)
        crowd().apply { look(now + 60_000); assertEquals(700, count) }
        assertEquals("the app opened again", 1, reads)
        answer = -1
        c.look(now + 30 * 60_000)
        assertNull("nothing while it isn't known", c.line)
        c.look(now + 31 * 60_000)
        assertEquals(2, reads)
        c.look(now + 32 * 60_000)
        assertEquals(3, reads)
    }

    // ---- words ----

    private val map = GalaxyMap.build(mesh().copy(public = setOf(id(2))), mapOf(id(9) to Step(id(4), 19_998)))
    private fun card(i: Int, side: GalaxySide = GalaxySide(vpn = true), m: GalaxyMap = map) = GalaxyWords.card(m.node(id(i))!!, m, side, today = 20_000).lines.map { it.text }

    @Test
    fun theCards() {
        assertEquals(
            listOf("Can’t connect to this device", "4 hops away", "Not directly connected", "Your device contacted it",
                "Way through the tree: Public node › Root › ${map.node(id(4))!!.name}. The real route can be shorter.", "Round trip 90 ms"),
            card(5),
        )
        assertEquals(listOf("Can connect to this device", "1 hop away", "Direct link over LAN", "laptop.fips", "Round trip 3.0 ms"), card(3))
        assertEquals("Can connect to this device while the VPN is on", card(3, GalaxySide())[0])
        assertEquals(GalaxyWords.PUBLIC_LINE, card(2)[0])
        assertEquals("Can’t connect to this device, except to apps open to the mesh", card(5, GalaxySide(listOf(GalaxyApp(1, "x", 1, listOf(80)))))[0])
        assertTrue("4 hops away when last seen" in card(9) && "Not there now, seen 2 days ago" in card(9))
        val quiet = map.hush(setOf(id(2)))
        assertTrue("Reconnecting…" in card(2, m = quiet))
        assertTrue("The connection on the way to it is reconnecting" in card(5, m = quiet))
        assertFalse(card(2, m = quiet).any { it.startsWith("Round trip") })
        assertTrue("Can’t reach it right now" in card(3, m = map.copy(nodes = map.nodes.map { if (it.mine) it.copy(link = null, reach = Reach.Gone) else it })))
    }

    @Test
    fun hiddenNamesStayHidden() {
        val side = GalaxySide(hidden = true)
        for (n in map.nodes) for (inside in listOf(false, true)) {
            val said = GalaxyWords.card(n, map, side, inside).spoken + GalaxyWords.row(n, true)
            assertFalse(said, "laptop" in said || "npub" in said || "node " + n.id.take(4) in said)
            assertNull(GalaxyWords.npub(n, hidden = true))
        }
        assertEquals("Your device, 1 hop away", GalaxyWords.card(map.node(id(3))!!, map, side).spoken.split(", ").take(2).joinToString(", "))
        assertEquals(npub(3), GalaxyWords.npub(map.node(id(3))!!, hidden = false))
    }

    @Test
    fun whoGetsTheAddButton() {
        val known = map.copy(nodes = map.nodes.map { if (it.id == id(4) || it.id == id(1)) it.copy(npub = npub(4)) else it })
        fun of(i: Int, vararg saved: SavedPeer) = Adding.of(known.node(id(i))!!, saved.toList())
        assertEquals(Adding.Can(npub(4)), of(4))
        assertEquals("its address is kept", Adding.Can(npub(4), "203.0.113.7:2121"), of(4, SavedPeer(npub(4), "203.0.113.7:2121", false)))
        assertEquals(Adding.No, of(4, SavedPeer(npub(4), null, true)))
        assertEquals("Public nodes can’t be added.", of(2).line)
        assertEquals(Adding.NoKey, of(5))
        assertEquals(Adding.No, of(3))
        assertEquals(Adding.No, Adding.of(known.node(GalaxyMap.ME)!!, emptyList()))
    }

    @Test
    fun theHeaderAndTheList() {
        val pilot = GalaxyPilot(calm = true)
        pilot.set(map)
        assertEquals("2 direct connections", GalaxyWords.where(pilot, false))
        pilot.show(Stop.FAR)
        assertEquals("one seen earlier isn't counted", "5 nodes your device knows a path to", GalaxyWords.where(pilot, false))
        pilot.pick(id(3))
        assertEquals(listOf("laptop", "One of your devices"), listOf(false, true).map { GalaxyWords.where(pilot, it) })
        assertEquals(listOf("This device", "Your devices", "Direct connections", "Everything else"), GalaxyWords.places(map).map { it.first })
        assertEquals(map.nodes.size, GalaxyWords.places(map).sumOf { it.second.size })
        assertEquals(listOf(id(3)), GalaxyWords.places(map, " LAPtop.f").flatMap { it.second }.map { it.id })
        assertEquals(listOf(id(5)), GalaxyWords.places(map, id(5).take(9)).flatMap { it.second }.map { it.id })
        assertEquals("Seen earlier", GalaxyWords.row(map.node(id(9))!!, false).second)
    }

    @Test
    fun portsUnderAnApp() {
        fun line(vararg p: Int) = GalaxyApp(1, "x", 1, p.toList()).portLine
        assertEquals(listOf("No open port", "Port 80", "Ports 1, 2, 3, 4", "Ports 1, 2, 3 +2 more"), listOf(line(), line(80), line(1, 2, 3, 4), line(1, 2, 3, 4, 5)))
    }
}
