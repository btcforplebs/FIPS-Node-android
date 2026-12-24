package org.fips.node.galaxy

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/** What the map shows: the buttons along the bottom. */
enum class Stop(val word: String) {
    /** This device's apps. */
    DEVICE("Device"),

    /** Its direct links and the user's devices. The map opens here. */
    CLOSE("Close"),

    /** Every node it knows a path to. */
    FAR("Far"),
}

/** How near the camera is. */
enum class Level {
    /** The whole mesh. */
    WHOLE,

    /** This device and what is round it. */
    AROUND,

    /** One node, with this device. */
    NODE,

    /** Inside a node. */
    INSIDE,
}

/**
 * Moving round the map: the camera, the stops, and what every touch does. No
 * drawing and no clock here, so the moves are tested: [tick] says what time it
 * is, in ms, and everything is in dp.
 */
class GalaxyPilot(
    /** Cut, don't fly: the user has animations off. */
    var calm: Boolean = false,
) {
    private class Flight(val from: Camera, val to: Camera, val start: Long, val ms: Long) {
        val end get() = start + ms
    }

    /** A flick: the map turns on, and runs out softly. Dp a second. */
    private class Coast(val vx: Double, val vy: Double, val start: Long) {
        val end = start + (ln(max(1.0, hypot(vx, vy) / 12)) / DRAG * 1000).toLong()

        /** How long, in effect, it has gone at full speed by [at]. */
        fun gone(at: Long) = (1 - exp(-DRAG * (at.coerceIn(start, end) - start) / 1000.0)) / DRAG
    }

    /** The change from the last map to this one, drawn over a moment. */
    private class Shift(val from: Map<String, Spot>, val gone: List<Spot>, val start: Long) {
        val end get() = start + SHIFT_MS
        fun part(at: Long) = ((at - start) / SHIFT_MS.toDouble()).coerceIn(0.0, 1.0)
    }

    /** What is on the page now: [mesh], or the part of it a stop shows. */
    var map = GalaxyMap()
        private set

    /** All of the mesh this device knows. */
    var mesh = GalaxyMap()
        private set
    var stage = GalaxyStage()
        private set
    var level = Level.AROUND
        private set

    /** The node [level] NODE and INSIDE are about. */
    var focus = GalaxyMap.ME
        private set
    var picked: String? = null
        private set

    /** Close or Far: what is behind an opened Device. */
    var scene = Stop.CLOSE
        private set
    var now = 0L
        private set

    private var cam = Camera(dist = stage.around)
    private var flight: Flight? = null
    private var coast: Coast? = null
    private var shift: Shift? = null

    /** Where each of [map]'s nodes comes from in [shift], in its order. */
    private var shiftFrom = emptyArray<Spot?>()

    /** Close, round one node: on the map of all of them. */
    private var wide = false

    /** The camera is where a stop or a pick put it, not a hand. */
    private var posed = true

    /** Far, with the way to a picked node in view. */
    private var framed = false

    /** The page between the title, the card and the buttons, as measured, and whether a card was up. */
    private var measured: Pair<Boolean, Box>? = null

    /** What was picked when Device was chosen: the other stops go back to it. */
    private var before: String? = null

    private val base get() = if (scene == Stop.CLOSE) Level.AROUND else Level.WHOLE
    private val part get() = if (scene == Stop.CLOSE && !wide) mesh.close else mesh

    /** The stop the map is at. */
    val stop: Stop get() = if (level == Level.INSIDE && focus == GalaxyMap.ME) Stop.DEVICE else scene

    // ---- time ----

    /** It is [ms] now. True while something still moves. */
    fun tick(ms: Long): Boolean {
        now = ms
        flight?.let { if (ms >= it.end) { cam = it.to; flight = null } }
        coast?.let { if (ms >= it.end) { cam = camera(ms); coast = null } }
        shift?.let { if (ms >= it.end) shift = null }
        return flight != null || coast != null || shift != null
    }

    fun camera(at: Long = now): Camera {
        coast?.let { c -> c.gone(at).let { return slid(cam, c.vx * it, c.vy * it) } }
        val f = flight ?: return cam
        val t = ((min(at, f.end) - f.start) / f.ms.toDouble()).coerceIn(0.0, 1.0)
        return f.from.toward(f.to, if (t < 0.5) 4 * t * t * t else 1 - (-2 * t + 2).pow(3) / 2)
    }

    /** Where it will come to rest. */
    private val rest get() = camera(Long.MAX_VALUE)

    fun lens(at: Long = now) = Lens(camera(at), stage)

    /** Between two maps now. */
    val shifting get() = shift != null

    /** Where the [i]th node is drawn now. */
    fun spot(i: Int): Spot? {
        val pos = map.nodes[i].pos ?: return null
        val s = shift ?: return pos
        val from = shiftFrom.getOrNull(i) ?: return pos
        return if (from === pos) pos else Spot.mix(from, pos, s.part(now))
    }

    /** How solid it is: one that has just come fades in. */
    fun solid(i: Int): Double = shift?.let { if (shiftFrom.getOrNull(i) == null) it.part(now) else 1.0 } ?: 1.0

    /** Where the nodes were that have just gone, and how solid they still are. */
    val gone: List<Spot> get() = shift?.gone.orEmpty()
    val goneSolid: Double get() = shift?.let { 1 - it.part(now) } ?: 0.0

    // ---- what it looks at ----

    fun set(new: GalaxyMap) {
        val first = !mesh.running
        mesh = new
        if (mesh.node(picked) == null) picked = null
        val had = map
        take(part)
        if (map == had || !map.running) return
        // Where the hand has put it, it stays. Else it follows what is there now.
        if (first) pose(cut = true) else if (posed) pose()
    }

    private fun take(new: GalaxyMap) {
        if (new === map || new == map) return
        val old = map
        map = new
        if (!calm && old.running && new.running) {
            val from = HashMap<String, Spot>(old.nodes.size * 2)
            for (n in old.nodes) n.pos?.let { from[n.id] = it }
            val gone = old.nodes.mapNotNull { n -> n.pos.takeIf { new.node(n.id)?.pos == null } }
            if (gone.isNotEmpty() || new.nodes.any { from[it.id] != it.pos }) shift = Shift(from, gone, now)
        }
        shift?.let { s -> shiftFrom = Array(new.nodes.size) { s.from[new.nodes[it].id] } }
        if (new.node(focus) == null) {
            level = base
            focus = GalaxyMap.ME
            wide = false
        }
        stage = GalaxyStage(stage.width, stage.height, new.maxHop, new.nodes.size, new.rings)
    }

    fun resize(width: Double, height: Double) {
        if (width <= 0 || height <= 0 || width == stage.width && height == stage.height) return
        stage = GalaxyStage(width, height, map.maxHop, map.nodes.size, map.rings)
        measured = null
        cut(shot(level, focus))
    }

    /** The title, the card and the buttons leave [r] free: what is shown moves clear of them. */
    fun room(r: Box) {
        if (r.width <= 80 || r.height <= 80) return
        val card = picked != null
        measured?.let { (had, m) ->
            if (had == card && abs(m.left - r.left) + abs(m.top - r.top) + abs(m.right - r.right) + abs(m.bottom - r.bottom) < 3) return
        }
        measured = card to r
        if (posed && level != Level.INSIDE && map.running) pose()
    }

    /** The part of the page that is free now. */
    val free: Box get() = measured?.takeIf { it.first == (picked != null) }?.second ?: stage.room(picked != null)

    // ---- where to stand ----

    /** To where this stop, or what is picked, belongs. */
    private fun pose(cut: Boolean = false) {
        val n = map.node(picked)
        val to = if (framed && level == Level.WHOLE && n != null) wayTo(n) else shot(level, focus)
        posed = true
        if (cut) return cut(to)
        val from = rest
        if ((from.target - to.target).length <= 0.004 && abs(from.dist - to.dist) <= 0.004 * to.dist && from.aside == to.aside && from.turn == to.turn) return
        fly(to, flight?.let { max(350, it.end - now) } ?: 450)
    }

    /** As near as all of [ids] fit in the free part of the page, with their names. */
    private fun fitted(c: Camera, ids: List<String>, least: Double, most: Double): Camera {
        val nodes = ids.mapNotNull(map::node).filter { it.pos != null }
        if (nodes.isEmpty()) return c
        val room = free
        // Room for the names beside them, less where the page is narrow.
        val side = min(64.0, room.width * 0.09)
        val below = min(30.0, room.height * 0.08)
        var target = nodes.fold(Spot.CENTER) { sum, n -> sum + n.pos!! } * (1.0 / nodes.size)
        var dist = least
        val p = Shown()
        while (true) {
            var fits = false
            for (turn in 0 until 4) {
                val lens = Lens(c.copy(target = target, dist = dist), stage)
                var left = Double.MAX_VALUE
                var top = Double.MAX_VALUE
                var right = -Double.MAX_VALUE
                var bottom = -Double.MAX_VALUE
                val seen = nodes.all { n ->
                    if (!lens.point(n.pos!!, p)) return@all false
                    val r = stage.radius(n, p)
                    val x = r + if (n.me) 8.0 else side
                    val y = r + if (n.me) 8.0 else below
                    left = min(left, p.x - x); right = max(right, p.x + x)
                    top = min(top, p.y - y); bottom = max(bottom, p.y + y)
                    true
                }
                if (!seen) { fits = false; break }
                fits = right - left <= room.width + 1 && bottom - top <= room.height + 1
                target += lens.spot((left + right) / 2, (top + bottom) / 2) - lens.spot(room.midX, room.midY)
            }
            if (fits || dist >= most) return c.copy(target = target, dist = dist)
            dist = min(most, dist * 1.05)
        }
    }

    /** Round one node. This device is clear of the title and the card too, or not on the page at all. */
    private fun round(n: GalaxyMap.Node, c: Camera): Camera {
        if (n.prev == GalaxyMap.ME) return fitted(c, listOf(GalaxyMap.ME, n.id), stage.one * 0.8, stage.whole * 1.1)
        val near = fitted(c, listOf(n.id), stage.one, stage.one)
        val me = map.node(GalaxyMap.ME) ?: return near
        val p = Lens(near, stage).point(me.pos)?.takeIf { it.clear > 0.02 } ?: return near
        val r = stage.radius(me, p) + 4
        val disc = Box(p.x - r, p.y - r, p.x + r, p.y + r)
        if (!disc.meets(Box(0.0, 0.0, stage.width, stage.height)) || free.has(disc)) return near
        return fitted(c, listOf(GalaxyMap.ME, n.id), stage.one, stage.whole * 1.1)
    }

    /** The whole way to a node, as near as it fits beside the card. */
    private fun wayTo(n: GalaxyMap.Node): Camera {
        var c = rest.copy(aside = 1.0)
        val pos = n.pos
        if (pos != null && covered(n, Lens(Camera(Spot.CENTER, c.turn, stage.whole, 1.0), stage))) c = c.facing(pos)
        val ids = map.way(n.id).takeIf { it.size > 1 } ?: listOf(GalaxyMap.ME, n.id)
        val to = fitted(c, ids, stage.one, stage.whole * 1.1)
        // From nearer this device can be in front of it again.
        if (pos == null || !covered(n, Lens(to, stage))) return to
        return fitted(to.facing(pos), ids, stage.one, stage.whole * 1.1)
    }

    private fun shot(l: Level, id: String): Camera {
        val c = rest.copy(aside = if (picked == null) 0.0 else 1.0)
        val n = map.node(id)
        val pos = n?.pos
        if (l == Level.INSIDE) {
            val target = pos ?: Spot.CENTER
            return c.copy(target = target, dist = n?.let(stage::inside) ?: stage.around).facing(target)
        }
        if (l == Level.NODE && pos != null) return round(n, c.facing(pos))
        if (scene == Stop.CLOSE && !wide) return fitted(c, map.nodes.map { it.id }, stage.one * 0.8, stage.whole * 3)
        return c.copy(target = Spot.CENTER, dist = stage.whole)
    }

    // ---- moves ----

    private fun cut(c: Camera) {
        flight = null
        coast = null
        cam = c
    }

    private fun fly(to: Camera, ms: Long) {
        val from = camera()
        if (calm || ms <= 0 || from == to) return cut(to)
        coast = null
        flight = Flight(from, to, now, ms)
    }

    private fun go(to: Level, id: String = GalaxyMap.ME) {
        var l = to
        if (l == Level.NODE) map.node(id)?.let { l = if (it.me) Level.AROUND else if (it.mine) Level.INSIDE else l }
        if (l < Level.NODE || l == Level.NODE && mesh.node(id)?.pos == null) l = base
        if (l != Level.INSIDE) {
            wide = l == Level.NODE
            framed = false
        }
        // Its focus first: the map under it may change.
        focus = GalaxyMap.ME
        take(part)
        posed = true
        // A node with no place on the map can be read about, not flown to.
        if (l > Level.AROUND && map.node(id)?.pos == null) l = base
        level = l
        focus = if (l > Level.AROUND) id else GalaxyMap.ME
        fly(shot(l, focus), 1000)
    }

    /** A second tap: fly to it, then look inside. */
    fun deeper(id: String) {
        val n = map.node(id) ?: return
        if (level == Level.INSIDE && focus == id) return
        picked = id
        before = null
        go(if (n.me || n.mine || level == Level.NODE && focus == id) Level.INSIDE else Level.NODE, id)
    }

    fun lookInside(id: String) {
        picked = id
        before = null
        go(Level.INSIDE, id)
    }

    /** One step out. False when there is none: the page is left. */
    fun stepOut(): Boolean {
        if (level == Level.INSIDE && focus != GalaxyMap.ME) {
            go(if (wide) Level.NODE else base, focus)
            return true
        }
        if (level <= Level.AROUND && picked == null) return false
        picked = null
        go(Level.WHOLE)
        return true
    }

    /** As the map opened. */
    fun home() {
        picked = null
        level = Level.AROUND
        focus = GalaxyMap.ME
        scene = Stop.CLOSE
        wide = false
        framed = false
        posed = true
        take(part)
        cut(rest.copy(turn = Camera.HOME))
        fly(shot(Level.AROUND, focus), 1000)
    }

    /** Far, with the whole way to a node. */
    fun path(id: String) {
        picked = id
        scene = Stop.FAR
        level = Level.WHOLE
        focus = GalaxyMap.ME
        wide = false
        framed = true
        take(part)
        fly(map.node(id)?.let(::wayTo) ?: shot(Level.WHOLE, focus), 1000)
        posed = true
    }

    /** [stay]: from near, don't pull back to show the whole way. */
    fun pick(id: String?, stay: Boolean = false) {
        picked = id
        val n = map.node(id)
        if (n == null) {
            if (level == Level.NODE) return go(Level.AROUND)
            if (level < Level.INSIDE && (posed || scene == Stop.CLOSE)) {
                framed = false
                return pose()
            }
            return makeRoom()
        }
        if (scene == Stop.CLOSE && !wide) {
            level = base
            focus = GalaxyMap.ME
            return pose()
        }
        if (level == Level.NODE) return go(Level.NODE, n.id)
        val c = rest.copy(aside = 1.0)
        if (!stay || c.dist > stage.whole * 0.6) {
            level = base
            focus = GalaxyMap.ME
            framed = true
            posed = true
            return fly(wayTo(n), 800)
        }
        // Close by hand: the view stays, and only comes over when the card would cover it.
        val p = Lens(c, stage).point(n.pos) ?: return makeRoom()
        if (free.has(p.x, p.y)) makeRoom() else fly(c.copy(target = n.pos ?: Spot.CENTER), 500)
    }

    /** This device is in front of it. */
    fun covered(n: GalaxyMap.Node, lens: Lens): Boolean {
        if (n.me) return false
        val me = map.node(GalaxyMap.ME) ?: return false
        val a = lens.point(me.pos) ?: return false
        val p = lens.point(n.pos) ?: return false
        return covers(me, a, p)
    }

    /** The same, for ones that are worked out already. */
    fun covers(me: GalaxyMap.Node, a: Shown, p: Shown) = p.z > a.z && hypot(p.x - a.x, p.y - a.y) < stage.radius(me, a) * a.clear

    /** From the list: the map comes back to where its way shows. */
    fun goTo(id: String) {
        if (id == GalaxyMap.ME) home()
        if (level == Level.INSIDE) {
            level = base
            focus = GalaxyMap.ME
            wide = false
            take(part)
        }
        // Not at this stop: to the one that has it.
        if (map.node(id)?.pos == null) {
            if (mesh.node(id)?.pos != null) return path(id)
            home()
        }
        pick(id)
    }

    /** The card's ✕. */
    fun close() {
        if (level > Level.AROUND) go(Level.AROUND)
        pick(null)
    }

    /** Slide over for the card, or back. */
    private fun makeRoom() {
        val c = rest
        val aside = if (picked == null) 0.0 else 1.0
        if (c.aside != aside) fly(c.copy(aside = aside), flight?.let { max(350, it.end - now) } ?: 350)
    }

    /** Always moves, also when it is at that stop already: that rights the map again. */
    fun show(s: Stop) {
        if (!map.running) return
        if (s == Stop.DEVICE) {
            val was = if (stop == Stop.DEVICE) before else picked.takeIf { it != GalaxyMap.ME }
            deeper(GalaxyMap.ME)
            before = was
            return
        }
        if (stop == Stop.DEVICE) picked = mesh.node(before)?.id
        before = null
        // This device itself is what Device is for.
        if (picked == GalaxyMap.ME) picked = null
        // As it opened, whichever way it was turned.
        val from = camera()
        cut(from.copy(turn = Camera.HOME))
        scene = s
        framed = false
        val n = mesh.node(picked)?.takeIf { it.pos != null }
        wide = s == Stop.CLOSE && n != null
        level = if (wide) Level.NODE else base
        focus = if (wide) n!!.id else GalaxyMap.ME
        take(part)
        val to = shot(level, focus)
        cam = from
        fly(to, 1000)
        posed = true
    }

    // ---- by hand ----

    /** A drag, in dp: the map follows the finger, any way round. */
    fun turn(dx: Double, dy: Double) {
        if (level == Level.INSIDE) return
        cut(slid(camera(), dx, dy).copy(aside = if (picked == null) 0.0 else 1.0))
        posed = false
    }

    /** Turned as a finger moves it. From far out it turns round this device;
     *  near a node the globe slides under the finger, so all of it can be reached. */
    private fun slid(c: Camera, dx: Double, dy: Double): Camera {
        val out = c.target.length
        if (out <= 1e-6) return c.turned(dx * 0.006, dy * 0.006)
        val by = min(0.006, c.dist / (stage.lens * out))
        val to = c.turned(dx * by, dy * by)
        // The same place in front of the reader, on the turned globe.
        return to.copy(target = to.turn.back.of(c.turn.of(c.target)))
    }

    /** The finger let go, moving this many dp a second. */
    fun fling(vx: Double, vy: Double) {
        val speed = hypot(vx, vy)
        if (calm || level == Level.INSIDE || flight != null || !speed.isFinite() || speed <= 60) return
        cut(camera())
        posed = false
        val k = min(1.0, 2600 / speed)
        coast = Coast(vx * k, vy * k, now)
    }

    /** What a pinch at a point holds on to: the front one of the nodes near it. */
    fun anchor(x: Double, y: Double): String? = if (level == Level.INSIDE) focus else hit(x, y, 44.0)

    /** Zoomed by hand, [f] under 1 is closer: what is under the fingers stays there. [on] is the node it holds on to. */
    fun zoom(f: Double, x: Double, y: Double, on: String?) {
        if (f <= 0 || !f.isFinite() || level == Level.INSIDE && f <= 1) return
        val c = camera()
        val hold = map.node(on)
        val fixed = hold?.pos ?: Lens(c, stage).spot(x, y)
        // Only what is picked, the user's or this device opens by coming close.
        val least = hold?.takeIf { it.me || it.mine || it.id == picked }?.let(stage::inside) ?: 0.9
        val dist = max(least, min(stage.whole * 1.1, c.dist * f))
        var target = fixed + (c.target - fixed) * (dist / c.dist)
        // Coming out, this device goes back to the middle.
        val far = stage.globe(stage.maxHop) * min(1.0, 1.6 * max(0.0, 1 - dist / stage.whole))
        val out = target.length
        if (out > far) target *= far / out
        val to = c.copy(target = target, dist = dist)
        cut(to)
        posed = false
        (hold ?: map.node(picked) ?: map.node(GalaxyMap.ME))?.let { settle(to, it) }
        cam = cam.copy(aside = if (picked == null) 0.0 else 1.0)
    }

    /** A step closer or further, for a screen reader. */
    fun zoom(closer: Boolean) {
        val aim = map.node(picked) ?: map.node(focus) ?: return
        val from = rest
        val f = if (closer) 0.62 else 1.6
        val to = if (closer) aim.pos ?: Spot.CENTER else Spot.CENTER
        val part = min(1.0, abs(ln(f)) * 1.6)
        var c = from.copy(target = Spot.mix(from.target, to, part))
        if (closer) c = c.toward(c.facing(to), part)
        c = c.copy(dist = max(stage.inside(aim), min(stage.whole * 1.1, from.dist * f)), aside = if (picked == null) 0.0 else 1.0)
        posed = false
        fly(c, 260)
        settle(c, aim)
    }

    /** The level follows the zoom. By hand the stop stays the one that was chosen. */
    private fun settle(c: Camera, aim: GalaxyMap.Node) {
        val away = aim.pos?.let { (c.target - it).length } ?: 99.0
        if (away < GalaxyStage.body(aim) + 0.05 && c.dist < stage.inside(aim) * 1.7) {
            level = Level.INSIDE
            focus = aim.id
            picked = picked ?: aim.id
            return
        }
        if (level != Level.INSIDE) return
        level = if (wide) Level.NODE else base
        focus = if (wide) picked ?: focus else GalaxyMap.ME
        if (picked == GalaxyMap.ME) picked = null
    }

    // ---- what is where ----

    /** The front one of the nodes under the finger, else the nearest within [reach]. */
    fun hit(x: Double, y: Double, reach: Double = 18.0): String? {
        val lens = lens()
        val me = map.node(GalaxyMap.ME)
        val a = lens.point(me?.pos)
        val p = Shown()
        var best: String? = null
        var least = Double.MAX_VALUE
        var depth = Double.MAX_VALUE
        map.nodes.forEachIndexed { i, n ->
            val at = spot(i) ?: return@forEachIndexed
            if (!lens.point(at, p) || p.clear <= 0.3 && n.id != picked) return@forEachIndexed
            // Behind this device it can't be seen.
            if (!n.me && a != null && covers(me!!, a, p)) return@forEachIndexed
            // The user's, and what this device is linked to, take a tap from a stranger beside them.
            val lead = if (n.me) 0 else if (n.mine || n.link != null) 6 else if (p.near < 1) -4 else 0
            val off = max(0.0, hypot(p.x - x, p.y - y) - stage.radius(n, p) - 1.5)
            val d = off - lead
            if (off < reach && (d < least || d == least && p.z < depth)) {
                best = n.id
                least = d
                depth = p.z
            }
        }
        return best
    }

    /** Too many under the finger to tell apart. This device, the user's and its links always count. */
    private fun crowded(x: Double, y: Double, id: String): Boolean {
        val n = map.node(id) ?: return false
        if (n.me || n.mine || n.link != null || n.root) return false
        val lens = lens()
        if (lens.cam.dist <= stage.one * 1.05) return false
        val p = Shown()
        return map.nodes.asSequence().filter { !it.me && it.pos != null }
            .filter { lens.point(it.pos!!, p) && p.near > 0.9 && hypot(p.x - x, p.y - y) < 13 }
            .take(2).count() > 1
    }

    /** Closer, to where the finger was. */
    private fun nearer(id: String) {
        picked = null
        val n = map.node(id) ?: return
        var c = camera().copy(target = n.pos ?: Spot.CENTER)
        if (covered(n, lens())) c = c.facing(c.target)
        level = base
        focus = GalaxyMap.ME
        posed = false
        fly(c.copy(dist = max(stage.one, c.dist * 0.4), aside = 0.0), 700)
    }

    /** How far the node in focus is opened, 0 to 1. */
    fun open(radius: Double) = smooth(radius / stage.disc, 0.45, 0.95)

    private class Tap(val at: Long, val x: Double, val y: Double, val id: String)
    private var last: Tap? = null

    fun tap(x: Double, y: Double) {
        // The map may have moved since the first of two quick taps: keep what it hit.
        val twice = last?.takeIf { now - it.at < 380 && hypot(it.x - x, it.y - y) < 14 }?.id
        val id = twice ?: hit(x, y)
        last = id?.let { Tap(now, x, y, it) }
        when {
            level == Level.INSIDE -> if (id != focus && twice == null) stepOut()
            id == null -> pick(null)
            id == picked -> deeper(id)
            crowded(x, y, id) -> nearer(id)
            else -> pick(id, stay = true)
        }
    }

    private companion object {
        const val DRAG = 4.0
        const val SHIFT_MS = 700L
    }
}
