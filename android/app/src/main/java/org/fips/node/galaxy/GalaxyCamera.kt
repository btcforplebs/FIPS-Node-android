package org.fips.node.galaxy

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.log2
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** Looks at [target] from [dist] away, with the map turned any way. */
data class Camera(
    val target: Spot = Spot.CENTER,
    /** The map's own directions to the reader's: x right, y up, z toward them. */
    val turn: Turn = HOME,
    val dist: Double = 8.0,
    /** 1 while a card is up: the map moves over to leave it room. */
    val aside: Double = 0.0,
) {
    /** Part way ([t], 0 to 1) to [to], turning the short way round. */
    fun toward(to: Camera, t: Double) = Camera(
        Spot.mix(target, to.target, t),
        if (turn == to.turn) turn else turn.toward(to.turn, t),
        dist * (to.dist / dist).pow(t),
        aside + (to.aside - aside) * t,
    )

    /** Turned by [right] and [down], in radians, as a finger on the front of the map would. */
    fun turned(right: Double, down: Double) =
        copy(turn = (Turn.about(Spot(0.0, 1.0, 0.0), right) * Turn.about(Spot(1.0, 0.0, 0.0), down) * turn).steady)

    /** Turned no more than it takes for [spot] to be on the near side, beside
     *  this device and not behind it or in front of it. */
    fun facing(spot: Spot): Camera {
        if (spot.length <= 1e-6) return this
        val v = turn.of(spot.unit)
        val z = v.z.coerceIn(0.45, 0.85)
        if (abs(z - v.z) <= 1e-6) return this
        val flat = hypot(v.x, v.y)
        val side = sqrt(1 - z * z)
        val to = if (flat > 1e-3) Spot(v.x / flat * side, v.y / flat * side, z) else Spot(side * 0.8, side * 0.6, z)
        return copy(turn = (Turn.between(v, to) * turn).steady)
    }

    companion object {
        /** A little from above. */
        val HOME = Turn.about(Spot(1.0, 0.0, 0.0), 0.35)
    }
}

/** A part of the page, dp. */
data class Box(val left: Double, val top: Double, val right: Double, val bottom: Double) {
    val width get() = right - left
    val height get() = bottom - top
    val midX get() = (left + right) / 2
    val midY get() = (top + bottom) / 2
    fun has(x: Double, y: Double) = x in left..right && y in top..bottom
    fun has(o: Box) = o.left >= left && o.right <= right && o.top >= top && o.bottom <= bottom
    fun meets(o: Box) = left < o.right && o.left < right && top < o.bottom && o.top < bottom
}

/** A place of the map on the page, dp. */
class Shown {
    var x = 0.0
    var y = 0.0

    /** How far from the eye. */
    var z = 0.0

    /** Dp for one of the map's own units here. */
    var k = 0.0

    /** Over 1 when nearer than what the camera looks at, under 1 when further. */
    var near = 0.0

    /** How solid: what comes close to the eye clears out of the way. */
    val clear get() = if (near < 2.4) 1.0 else 1 - smooth(near, 2.4, 4.5)
}

/** The page the map is on, in dp, and how far the camera goes on it. */
data class GalaxyStage(
    val width: Double = 390.0,
    val height: Double = 844.0,
    val maxHop: Int = 3,
    val count: Int = 0,
    val rings: List<Double> = emptyList(),
) {
    /** Not a tablet. */
    val phone = width < 600

    /** The least radius of a plain node: finer when there are many. */
    private val dot = min(1.8, max(0.9, 1.8 * sqrt(600.0 / max(1, count))))
    private val few = min(4.2, max(1.35, 34 / sqrt(max(1, count).toDouble())))
    private val scale = if (phone) 1.0 else 1.25

    fun globe(hop: Int) = GalaxyMap.globe(hop, rings)
    val lens = min(width * 1.25, height) * 0.95

    /** How far to stand so a sphere of radius [r] fits. */
    fun fit(r: Double): Double {
        val half = min(width * 0.47, height * if (phone) 0.33 else 0.36)
        return r * sqrt(1 + (lens / max(1.0, half)).pow(2))
    }

    /** An opened node's size on the page. */
    val disc = min(width, height) * if (phone) 0.435 else 0.3
    fun inside(n: GalaxyMap.Node) = lens * body(n) / disc
    val whole = fit(globe(maxHop))
    val around = min(whole * 0.7, fit(if (phone) globe(1) * 1.12 else globe(2)))
    val one = fit(1.5)

    /** A dot of the map: larger with fewer of them, and the more hangs from it. */
    fun dotRadius(n: GalaxyMap.Node, kids: Int, p: Shown): Double {
        val least = when {
            n.me -> 15.0
            n.mine -> max(5.5, few)
            n.root || n.link != null -> max(4.4, few)
            kids == 0 -> few
            else -> few * min(1.9, 1 + 0.22 * log2(1.0 + kids))
        }
        return radius(least * scale, body(n), p)
    }

    /** Its radius as a finger finds it: never too small, and smaller further back. */
    fun radius(n: GalaxyMap.Node, p: Shown): Double =
        radius(if (n.me) 15.0 else if (n.mine) 7.0 else if (n.root || n.link != null) 5.0 else if (n.session) 3.2 else dot, body(n), p)

    private fun radius(least: Double, body: Double, p: Shown) =
        max(least * min(1.7, max(0.55, p.near * sqrt(p.near))), body * p.k)

    /** The part of the page between the title and the buttons, or the card, till it has been measured. */
    fun room(card: Boolean): Box {
        val top = if (phone) 118.0 else 84.0
        val left = if (card && !phone) 378.0 else 0.0
        val end = if (card && phone) height - 358 else height - if (phone) 150 else 110
        return Box(left, top, width, top + max(120.0, end - top))
    }

    /** The tallest card that leaves the map in view on a phone: it ends at
     *  [bottom], and stays under an opened node's disc. */
    fun cardRoom(inside: Boolean, bottom: Double): Double =
        max(120.0, bottom - if (inside) height * PHONE_ASIDE + disc + 8 else height * 0.47)

    companion object {
        /** How far down a phone's map centers while a card is up. */
        const val PHONE_ASIDE = 0.38

        /** A node's radius in the map's own units. */
        fun body(n: GalaxyMap.Node) = if (n.me) 0.56 else if (n.mine) 0.17 else if (n.root) 0.12 else if (n.link != null) 0.11 else 0.045
    }
}

/** One moment's view: places on the map to points on the page. */
class Lens(val cam: Camera, stage: GalaxyStage) {
    private val lens = stage.lens
    private val cx = stage.width * (0.5 + if (stage.phone) 0.0 else 0.08 * cam.aside)
    private val cy = stage.height * if (stage.phone) 0.46 - (0.46 - GalaxyStage.PHONE_ASIDE) * cam.aside else 0.435
    private val f: Spot
    private val r: Spot
    private val u: Spot
    private val eye: Spot
    private val least = cam.dist * 0.08

    init {
        val back = cam.turn.back
        f = back.of(Spot(0.0, 0.0, -1.0))
        r = back.of(Spot(1.0, 0.0, 0.0))
        u = back.of(Spot(0.0, 1.0, 0.0))
        eye = cam.target - f * cam.dist
    }

    /** False when it is behind the eye. */
    fun point(p: Spot, into: Shown): Boolean {
        val dx = p.x - eye.x
        val dy = p.y - eye.y
        val dz = p.z - eye.z
        val z = dx * f.x + dy * f.y + dz * f.z
        if (z < least) return false
        val k = lens / z
        into.x = cx + (dx * r.x + dy * r.y + dz * r.z) * k
        into.y = cy - (dx * u.x + dy * u.y + dz * u.z) * k
        into.z = z
        into.k = k
        into.near = cam.dist / z
        return true
    }

    fun point(p: Spot?): Shown? = p?.let { spot -> Shown().takeIf { point(spot, it) } }

    /** The two ends of a line as seen, cut off where it goes behind the eye. */
    fun line(a: Spot, b: Spot, from: Shown, to: Shown): Boolean {
        val end = cam.dist * 0.081
        val za = (a - eye).dot(f)
        val zb = (b - eye).dot(f)
        if (za <= end && zb <= end) return false
        val p = if (za > end) a else Spot.mix(a, b, (end - za) / (zb - za) + 1e-6)
        val q = if (zb > end) b else Spot.mix(b, a, (end - zb) / (za - zb) + 1e-6)
        return point(p, from) && point(q, to)
    }

    /** The place under a point of the page, as far away as what the camera looks at. */
    fun spot(x: Double, y: Double): Spot = cam.target + (r * (x - cx) - u * (y - cy)) * (cam.dist / lens)

    /** The edge of a sphere round this device as it is seen, at each of
     *  [angles] round from the right. Null from inside it: it has none there. */
    fun edge(radius: Double, angles: DoubleArray): List<Spot>? {
        val far = eye.length
        if (far <= radius * 1.02) return null
        val n = eye * (1 / far)
        val side = (r - n * r.dot(n)).unit
        val up = n.cross(side)
        val s = radius / far
        val middle = n * (radius * s)
        val wide = radius * sqrt(1 - s * s)
        return angles.map { a -> middle + (side * cos(a) + up * sin(a)) * wide }
    }
}
