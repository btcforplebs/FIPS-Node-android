package org.fips.node.galaxy

import org.fips.node.galaxy.MeshRead.Saved
import org.fips.node.galaxy.Meshes.grown
import org.fips.node.galaxy.Meshes.id
import org.fips.node.galaxy.Meshes.mesh
import org.fips.node.galaxy.Meshes.npub
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.hypot

/** What every touch does, and that what is picked is in view. */
class GalaxyPilotTest {
    private fun pilot(read: MeshRead = grown(150), calm: Boolean = true) = GalaxyPilot(calm).apply {
        resize(390.0, 844.0)
        set(GalaxyMap.build(read))
    }

    private fun GalaxyPilot.at(id: String): Shown = lens().point(map.node(id)!!.pos)!!
    private fun GalaxyPilot.seen(ids: List<String>) = ids.all { id -> at(id).let { free.has(it.x, it.y) } }
    private fun GalaxyPilot.tap(id: String) = at(id).let { tap(it.x, it.y) }

    @Test
    fun itOpensAtCloseWithAllInView() {
        val p = pilot()
        assertEquals(Stop.CLOSE, p.stop)
        assertEquals(setOf(GalaxyMap.ME, id(2), id(3)), p.map.nodes.map { it.id }.toSet())
        assertTrue(p.seen(p.map.nodes.map { it.id }))
        assertFalse("nothing to step out of", p.stepOut())
    }

    @Test
    fun eachStop() {
        val p = pilot()
        p.show(Stop.FAR)
        assertEquals(150, p.map.nodes.size)
        assertEquals(Stop.FAR, p.stop)
        assertTrue(p.seen(p.map.nodes.map { it.id }))
        p.show(Stop.DEVICE)
        assertEquals(Stop.DEVICE, p.stop)
        assertEquals(Level.INSIDE, p.level)
        assertEquals(p.stage.disc, p.stage.radius(p.map.node(GalaxyMap.ME)!!, p.at(GalaxyMap.ME)), 1.0)
        p.show(Stop.CLOSE)
        assertEquals(Stop.CLOSE, p.stop)
        assertNull(p.picked)
        assertEquals(3, p.map.nodes.size)
    }

    /** Device, and then back: what was picked is picked again. */
    @Test
    fun aPickLastsThroughDevice() {
        val p = pilot()
        p.pick(id(2))
        p.show(Stop.DEVICE)
        assertEquals(GalaxyMap.ME, p.picked)
        p.show(Stop.FAR)
        assertEquals(id(2), p.picked)
        p.show(Stop.CLOSE)
        assertEquals("round the node, on the whole map", 150, p.map.nodes.size)
        assertTrue(p.seen(listOf(id(2))))
        p.close()
        assertNull(p.picked)
        assertEquals(3, p.map.nodes.size)
    }

    @Test
    fun aTapPicksAndASecondOpens() {
        val p = pilot()
        p.tap(id(3))
        assertEquals(id(3), p.picked)
        p.tick(1_000)
        p.tap(id(3))
        assertEquals(Level.INSIDE, p.level)
        assertEquals(id(3), p.focus)
        assertTrue(p.stepOut())
        assertEquals(Level.AROUND, p.level)
        assertEquals("still picked", id(3), p.picked)
        assertTrue(p.stepOut())
        assertNull(p.picked)
        assertFalse(p.stepOut())
    }

    /** The whole way to any node is in the free part of the page. */
    @Test
    fun theWholeWayIsInView() {
        val p = pilot()
        for (n in p.mesh.nodes) if (!n.me) {
            p.path(n.id)
            assertTrue(n.id, p.seen(p.map.way(n.id)))
            assertFalse("not behind this device", p.covered(p.map.node(n.id)!!, p.lens()))
        }
        assertEquals(Stop.FAR, p.stop)
    }

    @Test
    fun goToFindsWhatIsNotAtThisStop() {
        val p = pilot()
        p.goTo(id(5))
        assertEquals(Stop.FAR, p.stop)
        assertEquals(id(5), p.picked)
        p.goTo(id(3))
        assertEquals(id(3), p.picked)
        val lost = mesh().run { copy(saved = saved + Saved(id(8), npub(8), "tablet", true)) }
        val q = pilot(lost)
        q.goTo(id(8))
        assertEquals("in Close, with no line", Stop.CLOSE, q.stop)
        assertEquals(id(8), q.picked)
    }

    /** The measured page counts: a tall card moves the map up. */
    @Test
    fun itKeepsClearOfTheCard() {
        val p = pilot()
        p.show(Stop.FAR)
        p.goTo(id(5))
        p.room(Box(0.0, 100.0, 390.0, 380.0))
        assertTrue(p.seen(p.map.way(id(5))))
        for (i in p.map.way(id(5))) assertTrue(p.at(i).y < 380)
    }

    @Test
    fun aPinchKeepsWhatIsUnderTheFingers() {
        val p = pilot()
        p.show(Stop.FAR)
        val n = p.map.nodes.first { it.hop == 2 && p.anchor(p.at(it.id).x, p.at(it.id).y) == it.id }
        val at = p.at(n.id)
        repeat(8) { p.zoom(0.9, at.x, at.y, n.id) }
        val to = p.at(n.id)
        assertTrue(hypot(to.x - at.x, to.y - at.y) < 1)
        repeat(60) { p.zoom(1.2, at.x, at.y, n.id) }
        assertEquals("this device goes back to the middle", 0.0, p.camera().target.length, 0.01)
        assertEquals("the stop stays the chosen one", Stop.FAR, p.stop)
    }

    @Test
    fun turnedByHandItStaysWhereItIs() {
        val p = pilot()
        p.show(Stop.FAR)
        p.turn(80.0, 30.0)
        val cam = p.camera()
        p.set(GalaxyMap.build(grown(150, seed = 8)))
        assertEquals(cam, p.camera())
        p.show(Stop.FAR)
        assertEquals("the stop rights it again", Camera.HOME, p.camera().turn)
    }

    @Test
    fun aFlickRunsOut() {
        val p = pilot(calm = false)
        while (p.tick(p.now + 16)) Unit
        p.show(Stop.FAR)
        while (p.tick(p.now + 16)) Unit
        p.fling(900.0, 0.0)
        val from = p.camera().turn
        assertTrue(p.tick(p.now + 16))
        val start = p.now
        while (p.tick(p.now + 16)) Unit
        assertTrue(p.now - start in 300L..2_500L)
        assertTrue(p.camera().turn != from)
        p.fling(20.0, 0.0)
        assertFalse("too slow", p.tick(p.now + 16))
    }

    @Test
    fun aFlightEndsWhereItWasGoing() {
        val p = pilot(calm = false)
        val still = pilot()
        p.show(Stop.FAR); still.show(Stop.FAR)
        p.goTo(id(5)); still.goTo(id(5))
        var last = p.camera()
        while (p.tick(p.now + 16)) {
            val c = p.camera()
            assertTrue("no jump", (c.target - last.target).length < 1.5)
            last = c
        }
        assertEquals(still.camera().dist, p.camera().dist, 0.2)
    }

    /** A changed mesh: nodes that stay don't jump, and new ones fade in. */
    @Test
    fun aChangeIsDrawnOverAMoment() {
        val p = pilot(calm = false)
        p.show(Stop.FAR)
        while (p.tick(p.now + 16)) Unit
        val read = grown(150)
        p.set(GalaxyMap.build(read.copy(routes = read.routes.drop(5) + listOf(listOf(id(900), id(1))))))
        assertTrue(p.shifting)
        val i = p.map.place(id(900))!!
        assertEquals(0.0, p.solid(i), 1e-9)
        assertTrue(p.gone.isNotEmpty())
        while (p.tick(p.now + 16)) Unit
        assertFalse(p.shifting)
        assertEquals(p.map.nodes[i].pos, p.spot(i))
        assertEquals(1.0, p.solid(i), 0.0)
    }

    @Test
    fun aPickedNodeThatGoesIsLetGo() {
        val p = pilot()
        p.goTo(id(5))
        p.set(GalaxyMap.build(mesh().copy(routes = emptyList(), sessions = emptyList())))
        assertNull(p.picked)
        p.lookInside(id(3))
        p.set(GalaxyMap())
        assertFalse(p.map.running)
        p.set(GalaxyMap.build(mesh()))
        assertTrue(p.map.running)
    }

    /** Names never touch each other or the controls, and stay on the page. */
    @Test
    fun namesKeepApart() {
        val names = GalaxyNames()
        val page = Box(0.0, 0.0, 390.0, 844.0)
        val bar = Box(0.0, 0.0, 390.0, 90.0)
        val r = java.util.Random(3)
        val dots = GalaxyNames.Dots(390.0, 844.0)
        val all = List(120) { GalaxyNames.Seat("n$it", "name $it", r.nextDouble() * 390, r.nextDouble() * 844, 6.0, Tone.PLAIN, it % 3, 2.0, shy = it % 2 == 0) }
        all.forEach { dots.add(it.x, it.y, 3.0) }
        val up = names.lay(all, listOf(bar), dots, page) { 60.0 to 14.0 }
        assertTrue(up.size > 10)
        for (a in up) {
            assertTrue(page.has(a.box) && !a.box.meets(bar))
            assertTrue(up.none { it !== a && it.box.meets(a.box) })
            if (a.id.drop(1).toInt() % 2 == 0) assertEquals(0, dots.under(a.box))
        }
        val again = names.lay(all, listOf(bar), dots, page) { 60.0 to 14.0 }
        assertEquals("they stay where they are", up.associate { it.id to it.box }, again.filter { n -> up.any { it.id == n.id } }.associate { it.id to it.box })
    }
}
