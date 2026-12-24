package org.fips.node.galaxy

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** A point on the map, this node at zero: x right, y up, z toward the reader. */
data class Spot(val x: Double, val y: Double, val z: Double) {
    operator fun plus(o: Spot) = Spot(x + o.x, y + o.y, z + o.z)
    operator fun minus(o: Spot) = Spot(x - o.x, y - o.y, z - o.z)
    operator fun times(k: Double) = Spot(x * k, y * k, z * k)
    fun dot(o: Spot) = x * o.x + y * o.y + z * o.z
    fun cross(o: Spot) = Spot(y * o.z - z * o.y, z * o.x - x * o.z, x * o.y - y * o.x)
    val length get() = sqrt(dot(this))
    val unit get() = this * (1 / length)

    companion object {
        val CENTER = Spot(0.0, 0.0, 0.0)
        fun mix(a: Spot, b: Spot, t: Double) = a + (b - a) * t
    }
}

/** A turn about any axis, as a unit quaternion: it never locks up, whichever
 *  way the map is dragged. */
data class Turn(val w: Double, val x: Double, val y: Double, val z: Double) {
    /** This turn after [o]. */
    operator fun times(o: Turn) = Turn(
        w * o.w - x * o.x - y * o.y - z * o.z,
        w * o.x + x * o.w + y * o.z - z * o.y,
        w * o.y - x * o.z + y * o.w + z * o.x,
        w * o.z + x * o.y - y * o.x + z * o.w,
    )

    val back get() = Turn(w, -x, -y, -z)

    fun of(p: Spot): Spot {
        val v = Spot(x, y, z)
        val c = v.cross(p) * 2.0
        return p + c * w + v.cross(c)
    }

    private fun dot(o: Turn) = w * o.w + x * o.x + y * o.y + z * o.z

    /** Kept a pure turn, however many were put together. */
    val steady: Turn get() = sqrt(dot(this)).let { Turn(w / it, x / it, y / it, z / it) }

    /** Part way ([t], 0 to 1) to [to], the short way round. */
    fun toward(to: Turn, t: Double): Turn {
        val d = dot(to)
        val sign = if (d < 0) -1.0 else 1.0
        val angle = acos(abs(d).coerceAtMost(1.0))
        val (a, b) = if (angle < 1e-4) (1 - t) to t * sign
        else (sin((1 - t) * angle) / sin(angle)) to sin(t * angle) / sin(angle) * sign
        return Turn(w * a + to.w * b, x * a + to.x * b, y * a + to.y * b, z * a + to.z * b).steady
    }

    companion object {
        /** By [angle] radians about [axis], a unit vector. */
        fun about(axis: Spot, angle: Double): Turn {
            val s = sin(angle / 2)
            return Turn(cos(angle / 2), axis.x * s, axis.y * s, axis.z * s)
        }

        /** The smallest turn that brings the unit vector [a] to [b]. */
        fun between(a: Spot, b: Spot): Turn {
            val axis = a.cross(b)
            if (axis.length < 1e-9) return if (a.dot(b) > 0) Turn(1.0, 0.0, 0.0, 0.0) else about(a.beside, PI)
            return Turn(1 + a.dot(b), axis.x, axis.y, axis.z).steady
        }
    }
}

/** Some unit vector square to this one. */
val Spot.beside: Spot get() = cross(if (abs(y) < 0.9 * length) Spot(0.0, 1.0, 0.0) else Spot(1.0, 0.0, 0.0)).unit

/** Soft from 0 to 1 as [x] goes from [a] to [b]. */
fun smooth(x: Double, a: Double, b: Double): Double {
    val t = ((x - a) / (b - a)).coerceIn(0.0, 1.0)
    return t * t * (3 - 2 * t)
}
