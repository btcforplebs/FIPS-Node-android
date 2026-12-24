package org.fips.node.ui

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import org.fips.node.galaxy.Box
import org.fips.node.galaxy.GalaxyApp
import org.fips.node.galaxy.GalaxyMap
import org.fips.node.galaxy.GalaxyNames
import org.fips.node.galaxy.GalaxyPilot
import org.fips.node.galaxy.GalaxyWords
import org.fips.node.galaxy.Lens
import org.fips.node.galaxy.Level
import org.fips.node.galaxy.LinkKind
import org.fips.node.galaxy.Reach
import org.fips.node.galaxy.Shown
import org.fips.node.galaxy.Stop
import org.fips.node.galaxy.Tone
import org.fips.node.galaxy.smooth
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/** The map's colours. One meaning each, and gold only ever means "yours". */
object GalaxyInk {
    const val PAGE = 0xFF0D1117.toInt()
    const val YOU = 0xFFA8E0F5.toInt()
    const val MINE = 0xFFF2C46D.toInt()
    const val FAR = 0xFFA3ADC2.toInt()
    const val ROOT = 0xFFE9ECF3.toInt()
    const val TREE = 0xFF93A6C4.toInt()
    const val RING = 0xFF5C6A8C.toInt()
    const val WHITE = 0xFFFFFFFF.toInt()
    const val APP = 0xFF17405A.toInt()

    /** An opened node: one of the user's, and any other. */
    const val MINE_DISC = 0xFF2A2415.toInt()
    const val DISC = 0xFF1B2230.toInt()

    /** How strong a node is that isn't there now. */
    const val PAST = 0.45

    fun of(link: LinkKind) = when (link) {
        LinkKind.UDP -> 0xFF6FB1DC
        LinkKind.TCP -> 0xFF98A2F0
        LinkKind.BLUETOOTH -> 0xFF2FE0B5
        LinkKind.AWARE -> 0xFFFF7DB4
        LinkKind.LAN -> 0xFF9FCF3C
        LinkKind.USB -> 0xFFC392E6
        LinkKind.OTHER -> 0xFFBDB8B2
    }.toInt()

    fun of(n: GalaxyMap.Node) = when {
        n.me -> YOU
        n.public && !n.root -> FAR
        n.mine -> MINE
        n.root -> ROOT
        n.link != null -> of(n.link)
        else -> FAR
    }

    fun of(tone: Tone) = when (tone) {
        Tone.PLAIN -> 0xFFF0F2F6
        Tone.MINE -> 0xFFF2C46D
        Tone.QUIET -> 0xFFBCC6D8
        Tone.HOP -> 0xFF8492AE
    }.toInt()

    fun alpha(color: Int, a: Double): Int = (color and 0x00FFFFFF) or ((a.coerceIn(0.0, 1.0) * 255).roundToInt() shl 24)
}

/**
 * Draws one frame of the map: a network diagram on thin globes. Every line is
 * a link or a step in the tree that this device knows of; this device's own
 * links are the strongest, in the colour of what carries them.
 */
class GalaxyPainter(
    /** Px a dp. */
    private val u: Float,
    fontScale: Float,
) {
    private val text = fontScale.coerceIn(1f, 1.6f)
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val pen = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val medium = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    private val inks = Tone.entries.map { tone ->
        Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
            color = GalaxyInk.of(tone)
            typeface = if (tone == Tone.MINE) Typeface.create(Typeface.DEFAULT, 600, false) else medium
            textSize = text * when (tone) { Tone.PLAIN, Tone.MINE -> 13.5f; Tone.QUIET -> 11.5f; Tone.HOP -> 11f }
        }
    }
    private val label = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        color = GalaxyInk.PAGE
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        textAlign = Paint.Align.CENTER
    }
    private val box = RectF()
    private val names = GalaxyNames()
    private var dots: GalaxyNames.Dots? = null
    private var dotsFor = 0.0 to 0.0
    private val sizes = HashMap<String, Pair<Double, Double>>()

    // One per node, kept from frame to frame: with thousands of them there is
    // no time to make them again.
    private val batch = GalaxyBatch(u)
    private var points = emptyArray<Shown>()
    private var radius = DoubleArray(0)
    private var solid = DoubleArray(0)
    private var order = LongArray(0)
    private val from = Shown()
    private val to = Shown()

    private lateinit var canvas: Canvas
    private lateinit var pilot: GalaxyPilot
    private lateinit var lens: Lens

    /** [off]: the switches of the key that are off, a link's name or "tree".
     *  [chrome]: the controls over the map, dp: no word goes under them.
     *  Returns how far the node in focus is opened, 0 to 1. */
    fun draw(canvas: Canvas, pilot: GalaxyPilot, apps: List<GalaxyApp>, off: Set<String>, hidden: Boolean, chrome: Collection<Box>): Double {
        canvas.drawColor(GalaxyInk.PAGE)
        val map = pilot.map
        if (!map.running) return 0.0
        canvas.save()
        canvas.scale(u, u)
        this.canvas = canvas
        this.pilot = pilot
        lens = pilot.lens()
        val open = frame(map, apps, off, hidden, chrome)
        canvas.restore()
        return open
    }

    private fun frame(map: GalaxyMap, apps: List<GalaxyApp>, off: Set<String>, hidden: Boolean, chrome: Collection<Box>): Double {
        val stage = pilot.stage
        val nodes = map.nodes
        val picked = pilot.picked?.let(map::place) ?: -1
        val way = pilot.picked?.let(map::way).orEmpty().mapNotNull(map::place)
        val lit = way.size > 1
        val onWay = if (lit) way.toSet() else emptySet()
        val still = !pilot.shifting

        // One ring for each hop, where the map is by hops.
        val hops = nodes.size > 1 && !(pilot.scene == Stop.CLOSE && pilot.level == Level.AROUND)
        if (hops) rings(map, stage.maxHop)

        // Where each node is, how large and how strong; below zero behind the eye.
        if (points.size < nodes.size) {
            points = Array(nodes.size) { points.getOrNull(it) ?: Shown() }
            radius = DoubleArray(nodes.size)
            solid = DoubleArray(nodes.size)
            order = LongArray(nodes.size)
        }
        var count = 0
        for (i in nodes.indices) {
            solid[i] = -1.0
            val n = nodes[i]
            val p = points[i]
            val at = pilot.spot(i) ?: continue
            if (!lens.point(at, p)) continue
            val whole = pilot.solid(i)
            var a = whole * p.clear * light(p.near)
            if (n.day != null || n.waiting || n.cut || n.reach == Reach.Gone) a *= GalaxyInk.PAST
            if (n.me || i == picked || lit && i in onWay) a = max(a, whole) else if (lit) a *= QUIET
            solid[i] = a
            val r = stage.dotRadius(n, map.kids[i], p)
            radius[i] = r
            if (a <= 0.02 || p.x < -r || p.x > stage.width + r || p.y < -r || p.y > stage.height + r) continue
            // Sorted by depth, with the node's index in the low half.
            order[count++] = (p.z.toFloat().toRawBits().toLong() shl 32) or i.toLong()
        }
        order.sort(0, count)

        // The tree first. The lines that others hang from are a little stronger.
        val many = min(1.0, 320.0 / max(1, stage.count))
        val thin = (0.7 + 0.5 * many).toFloat()
        val strong = (1.1 + 0.4 * many).toFloat()
        val links = ArrayList<GalaxyMap.Line>()
        val path = ArrayList<GalaxyMap.Line>()
        val tree = TREE !in off
        for (l in map.joined) {
            if (lit && l.b in onWay && l.a in onWay && nodes[l.b].prev == nodes[l.a].id) { path += l; continue }
            if (l.link != null) { if (l.link.name !in off) links += l; continue }
            if (!tree || !ends(l)) continue
            if (max(from.x, to.x) < 0 || min(from.x, to.x) > stage.width || max(from.y, to.y) < 0 || min(from.y, to.y) > stage.height) continue
            var s = 0.92 * (light(from.near) + light(to.near)) / 2 * (0.3 + 0.7 * min(from.clear, to.clear))
            if (!still) s *= min(pilot.solid(l.a), pilot.solid(l.b))
            if (lit) s *= QUIET
            batch.line(canvas, from, to, if (map.kids[l.b] > 0) strong else thin, GalaxyInk.alpha(GalaxyInk.TREE, s))
        }
        batch.flush(canvas)
        for (l in links) if (ends(l)) {
            stroke(GalaxyInk.alpha(GalaxyInk.PAGE, 0.9), 6f)
            stroke(GalaxyInk.alpha(GalaxyInk.of(l.link!!), if (lit) QUIET * 1.5 else max(0.75, light(to.near))), 3.2f)
        }

        // Far to near: runs of plain nodes, and each of the others by itself.
        for (g in pilot.gone) if (lens.point(g, from)) batch.dot(canvas, from.x, from.y, 2.0, GalaxyInk.alpha(GalaxyInk.FAR, 0.6 * pilot.goneSolid))
        val focus = map.place(pilot.focus)?.takeIf { solid[it] >= 0 }
        val open = focus?.let { pilot.open(stage.radius(nodes[it], points[it])) } ?: 0.0
        for (k in count - 1 downTo 0) {
            val i = order[k].toInt()
            if (lit && i in onWay || open > 0 && i == focus) continue
            if (map.plain[i] && i != picked) {
                val p = points[i]
                // A dark rim, so a line behind it doesn't touch it.
                batch.dot(canvas, p.x, p.y, radius[i] + 1, GalaxyInk.PAGE)
                batch.dot(canvas, p.x, p.y, radius[i], GalaxyInk.alpha(GalaxyInk.FAR, solid[i]))
                continue
            }
            batch.flush(canvas)
            body(nodes[i], i, picked == i, false, apps, hidden)
        }
        batch.flush(canvas)
        // The way out to what is picked: over everything, end to end.
        for (l in path) if (ends(l)) stroke(GalaxyInk.PAGE, if (l.link == null) 7f else 9f)
        for (l in path) if (ends(l)) stroke(l.link?.let(GalaxyInk::of) ?: GalaxyInk.WHITE, if (l.link == null) 3f else 4.6f)
        if (lit) for (k in count - 1 downTo 0) {
            val i = order[k].toInt()
            if (i in onWay && !(open > 0 && i == focus)) body(nodes[i], i, picked == i, true, apps, hidden)
        }
        if (open < 0.5) words(map, count, onWay, picked, hops, hidden, chrome)
        if (open > 0 && focus != null) {
            canvas.drawColor(GalaxyInk.alpha(GalaxyInk.PAGE, 0.86 * open))
            // Inside this device its own links stay lit.
            if (nodes[focus].me) own(map, focus, open, off, hidden, chrome)
            opened(nodes[focus], focus, open)
        }
        return open
    }

    /** A line's two ends, into [from] and [to]. */
    private fun ends(l: GalaxyMap.Line): Boolean {
        val a = l.a
        val b = l.b
        if (solid[a] >= 0 && solid[b] >= 0) {
            copy(points[a], from)
            copy(points[b], to)
            return true
        }
        return lens.line(pilot.spot(a) ?: return false, pilot.spot(b) ?: return false, from, to)
    }

    private fun copy(a: Shown, b: Shown) {
        b.x = a.x; b.y = a.y; b.z = a.z; b.k = a.k; b.near = a.near
    }

    /** Further back is fainter, but never gone. */
    private fun light(near: Double) = 0.34 + 0.66 * smooth(near, 0.6, 1.15)

    /** A round ring for each hop, fainter than any link. */
    private fun rings(map: GalaxyMap, last: Int) {
        val lines = FloatArray(4 * STEPS)
        pen.color = GalaxyInk.alpha(GalaxyInk.RING, 0.28)
        pen.strokeWidth = 1f
        pen.strokeCap = Paint.Cap.BUTT
        for (h in GalaxyMap.shells(last)) {
            var n = 0
            var on = false
            for (s in lens.edge(map.globe(h), ROUND) ?: continue) {
                // From near, a part of it is behind the reader.
                if (!lens.point(s, to)) { on = false; continue }
                if (on) {
                    lines[n++] = from.x.toFloat(); lines[n++] = from.y.toFloat()
                    lines[n++] = to.x.toFloat(); lines[n++] = to.y.toFloat()
                }
                copy(to, from)
                on = true
            }
            canvas.drawLines(lines, 0, n, pen)
        }
    }

    // ---- shapes ----

    /** From [from] to [to]. */
    private fun stroke(color: Int, width: Float) {
        pen.color = color
        pen.strokeWidth = width
        pen.strokeCap = Paint.Cap.ROUND
        canvas.drawLine(from.x.toFloat(), from.y.toFloat(), to.x.toFloat(), to.y.toFloat(), pen)
    }

    private fun disc(p: Shown, r: Double, color: Int) {
        fill.color = color
        canvas.drawCircle(p.x.toFloat(), p.y.toFloat(), r.toFloat(), fill)
    }

    private fun ring(p: Shown, r: Double, color: Int, width: Float) {
        pen.color = color
        pen.strokeWidth = width
        canvas.drawCircle(p.x.toFloat(), p.y.toFloat(), r.toFloat(), pen)
    }

    private fun square(x: Double, y: Double, s: Double, color: Int) {
        box.set((x - s / 2).toFloat(), (y - s / 2).toFloat(), (x + s / 2).toFloat(), (y + s / 2).toFloat())
        val corner = (s * 0.28).toFloat()
        fill.color = color
        canvas.drawRoundRect(box, corner, corner, fill)
        pen.color = GalaxyInk.PAGE
        pen.strokeWidth = 1.5f
        canvas.drawRoundRect(box, corner, corner, pen)
    }

    private fun body(n: GalaxyMap.Node, i: Int, picked: Boolean, onWay: Boolean, apps: List<GalaxyApp>, hidden: Boolean) {
        val p = points[i]
        val r = radius[i]
        val a = solid[i]
        val color = if (onWay && !n.mine && n.link == null && !n.me) GalaxyInk.WHITE else GalaxyInk.of(n)
        disc(p, r + if (n.mine) 5.5 else if (n.root) 4.5 else 1.5, GalaxyInk.PAGE)
        disc(p, r, GalaxyInk.alpha(color, a))
        if (n.me) device(p, r, apps, hidden)
        if (n.mine) ring(p, r + 3.5, GalaxyInk.alpha(GalaxyInk.MINE, a), 1.8f)
        if (n.root && !n.mine) ring(p, r + 3, GalaxyInk.alpha(color, 0.8 * a), 1.4f)
        if (picked) ring(p, r + if (n.mine) 8 else 6, GalaxyInk.WHITE, 2.4f)
    }

    /** This device: its name where it fits, and a square per app. The white ones
     *  on the edge are open to the mesh. */
    private fun device(p: Shown, r: Double, apps: List<GalaxyApp>, hidden: Boolean) {
        val shut = apps.count { !it.open }.coerceAtMost(3)
        val doors = apps.count { it.open }.coerceAtMost(3)
        val roomy = r > 26 && apps.isNotEmpty()
        if (!hidden && r >= ROOMY) {
            label.textSize = (r * 0.31).coerceIn(11.0, 40.0).toFloat()
            val y = p.y - if (roomy && shut > 0) r * 0.2 else 0.0
            canvas.drawText("Device", p.x.toFloat(), y.toFloat() - (label.ascent() + label.descent()) / 2, label)
        }
        if (!roomy) return
        val s = r * 0.3
        for (i in 0 until shut) square(p.x + (i - (shut - 1) / 2.0) * s * 1.35, p.y + r * 0.28, s, GalaxyInk.APP)
        for (i in 0 until doors) {
            val t = -PI / 2 + (i - (doors - 1) / 2.0) * 0.6
            square(p.x + r * cos(t), p.y + r * sin(t), s, GalaxyInk.WHITE)
        }
    }

    private fun opened(n: GalaxyMap.Node, i: Int, open: Double) {
        val p = points[i]
        val r = pilot.stage.radius(n, p)
        if (n.me) return disc(p, r, GalaxyInk.YOU)
        val color = GalaxyInk.of(n)
        disc(p, r, if (n.mine) GalaxyInk.MINE_DISC else GalaxyInk.DISC)
        ring(p, r, color, 3f)
        disc(p, r, GalaxyInk.alpha(color, 1 - open))
    }

    /** This device's own links, going out from its opened disc, each with whom it goes to. */
    private fun own(map: GalaxyMap, me: Int, open: Double, off: Set<String>, hidden: Boolean, chrome: Collection<Box>) {
        val c = points[me]
        val stage = pilot.stage
        val r = stage.radius(map.nodes[me], c)
        val seats = ArrayList<GalaxyNames.Seat>()
        for (l in map.joined) {
            if (l.link == null || l.link.name in off) continue
            val n = map.nodes[l.b]
            // As it goes at first: the far end is off the page, or behind the reader.
            if (n.pos == null || !lens.point(n.pos * 0.1, to)) continue
            val far = hypot(to.x - c.x, to.y - c.y)
            if (far <= 0.5) continue
            val dx = (to.x - c.x) / far
            val dy = (to.y - c.y) / far
            fun at(p: Shown, by: Double) { p.x = c.x + dx * by; p.y = c.y + dy * by }
            at(from, r)
            at(to, stage.width + stage.height)
            stroke(GalaxyInk.alpha(GalaxyInk.of(l.link), open), 4f)
            if (hidden) continue
            // Clear of the disc whichever way it goes.
            val ways = DoubleArray(OUT.size * 2) { k -> (r + OUT[k / 2]).let { if (k % 2 == 0) c.x + dx * it else c.y + dy * it } }
            val tone = if (n.mine) Tone.MINE else if (n.public) Tone.QUIET else Tone.PLAIN
            seats += GalaxyNames.Seat("own ${n.id}", n.name, 0.0, 0.0, 0.0, tone, if (n.mine) 0 else 1, 2.0, ways = ways)
        }
        if (open > 0.9) put(names.lay(seats, chrome.toList(), null, page(), ::size))
    }

    // ---- words ----

    private fun page() = Box(6.0, 6.0, pilot.stage.width - 6, pilot.stage.height - 6)

    /** Which names and labels would like to be up, and the ones that fit. */
    private fun words(map: GalaxyMap, count: Int, onWay: Set<Int>, picked: Int, hops: Boolean, hidden: Boolean, chrome: Collection<Box>) {
        val stage = pilot.stage
        // Dp for one step of the map, at what the camera looks at.
        val scale = stage.lens / lens.cam.dist
        val close = scale > 62 || stage.count <= 40
        val seats = ArrayList<GalaxyNames.Seat>()
        val taken = ArrayList(chrome)
        val seen = dots?.takeIf { dotsFor == stage.width to stage.height } ?: GalaxyNames.Dots(stage.width, stage.height)
        dots = seen
        dotsFor = stage.width to stage.height
        seen.clear()
        val me = map.place(GalaxyMap.ME)?.takeIf { solid[it] >= 0 }
        for (k in count - 1 downTo 0) {
            val i = order[k].toInt()
            val n = map.nodes[i]
            val p = points[i]
            val r = radius[i]
            val onIt = i in onWay
            val ours = !map.plain[i] && (n.me || n.mine || n.link != null || n.root) || onIt || i == picked
            if (solid[i] > 0.05) seen.add(p.x, p.y, r)
            if (ours) taken += Box(p.x - r - 3, p.y - r - 3, p.x + r + 3, p.y + r + 3)
            if (hidden || n.me && r >= ROOMY || p.clear <= 0.5) continue
            // Beside a lit way only its own nodes are named.
            if (onWay.isNotEmpty() && !onIt) continue
            if (!(ours || n.session && close || close && p.near > 0.97)) continue
            if (me != null && !n.me && pilot.covers(map.nodes[me], points[me], p)) continue
            val rank = when {
                n.me || i == picked -> 0
                onIt -> 1
                n.mine -> 2
                n.root -> 3
                n.link != null -> 4
                n.session -> 5
                else -> 6
            }
            val how = GalaxyWords.reach(n)
            seats += GalaxyNames.Seat(
                n.id, if (how == null) n.name else "${n.name}\n$how", p.x, p.y,
                off = r + if (n.mine || n.root) 5 else if (i == picked) 7 else 2,
                tone = if (n.reach == Reach.Gone || n.waiting) Tone.QUIET else if (n.mine) Tone.MINE else if (n.public || !ours) Tone.QUIET else Tone.PLAIN,
                rank = rank, near = if (ours) 2.0 else p.near + 0.03,
                shy = !(n.me || n.mine || n.root || onIt || i == picked),
            )
        }
        if (hops) for (h in GalaxyMap.shells(stage.maxHop)) {
            val ways = lens.edge(map.globe(h), HOP_WORDS)?.mapNotNull { lens.point(it) } ?: continue
            if (ways.isEmpty()) continue
            val at = DoubleArray(ways.size * 2) { if (it % 2 == 0) ways[it / 2].x else ways[it / 2].y }
            seats += GalaxyNames.Seat("hop $h", GalaxyWords.many(h, "hop"), 0.0, 0.0, 0.0, Tone.HOP, 7, 2.0, shy = true, ways = at)
        }
        // In Close a name goes beside its line, not on it.
        if (pilot.scene == Stop.CLOSE && pilot.level == Level.AROUND) for (l in map.joined) if (ends(l)) {
            val steps = max(1, (hypot(to.x - from.x, to.y - from.y) / 7).toInt())
            for (k in 0..steps) seen.add(from.x + (to.x - from.x) * k / steps, from.y + (to.y - from.y) * k / steps, 1.0)
        }
        put(names.lay(seats, taken, seen, page(), ::size))
    }

    private fun put(up: List<GalaxyNames.Name>) {
        for (n in up) {
            box.set(n.box.left.toFloat() - 3, n.box.top.toFloat() - 0.5f, n.box.right.toFloat() + 3, n.box.bottom.toFloat() + 0.5f)
            fill.color = GalaxyInk.alpha(GalaxyInk.PAGE, 0.86)
            canvas.drawRoundRect(box, 4f, 4f, fill)
            // The name, and under it how it is reached.
            var y = n.box.top.toFloat()
            n.text.split('\n').forEachIndexed { row, word ->
                val ink = inks[(if (row == 0) n.tone else Tone.QUIET).ordinal]
                val wide = ink.measureText(word)
                canvas.drawText(word, n.box.midX.toFloat() - wide / 2, y - ink.ascent(), ink)
                y += ink.descent() - ink.ascent()
            }
        }
    }

    private fun size(s: GalaxyNames.Seat): Pair<Double, Double> {
        if (sizes.size > 4000) sizes.clear()
        return sizes.getOrPut("${s.tone.ordinal}${s.text}") {
            var wide = 0f
            var high = 0f
            s.text.split('\n').forEachIndexed { row, word ->
                val ink = inks[(if (row == 0) s.tone else Tone.QUIET).ordinal]
                wide = max(wide, ink.measureText(word))
                high += ink.descent() - ink.ascent()
            }
            wide.toDouble() to high.toDouble()
        }
    }

    companion object {
        /** The key's switch for the lines between other nodes. */
        const val TREE = "tree"

        /** Everything beside the way to what is picked. */
        private const val QUIET = 0.26

        /** The least radius "Device" fits in: smaller, it stands under the disc. */
        private const val ROOMY = 24.0

        /** Lines a ring is drawn with. */
        private const val STEPS = 90
        private val ROUND = DoubleArray(STEPS + 1) { it * 2 * PI / STEPS }

        /** Where round a ring its hop count may stand. */
        private val HOP_WORDS = doubleArrayOf(
            -1.25, -1.6, -0.9, -1.4, -1.8, -1.1, -2.0, -0.7, -2.2, -0.5, -2.4, -0.3,
            -2.65, -2.9, -0.1, -3.2, -6.1, -3.5, -5.8, -3.8, -5.5, -4.1, -5.2, -4.7,
        )

        /** How far out along an opened device's link its name may stand. */
        private val OUT = doubleArrayOf(44.0, 60.0, 80.0, 100.0, 124.0)
    }
}
