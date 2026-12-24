package org.fips.node.ui

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Shader
import org.fips.node.galaxy.Shown
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Plain dots and thin lines, thousands to one drawing call: each is a square
 * cut from one small picture and coloured. A call each would take longer than
 * a frame on a phone. They come out in the order they were given. In dp, on a
 * canvas scaled by [u] px a dp.
 */
internal class GalaxyBatch(private val u: Float) {
    private val sheet = BitmapShader(picture(1.1f * u + 1), Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG).apply { shader = sheet }
    private val alone = Paint(Paint.ANTI_ALIAS_FLAG)

    private val at = FloatArray(ROOM * 8)
    private val from = FloatArray(ROOM * 8)
    private val colors = IntArray(ROOM * 4)
    private val corners = ShortArray(ROOM * 6) { ((it / 6) * 4 + CORNERS[it % 6]).toShort() }
    private var count = 0

    fun dot(canvas: Canvas, xDp: Double, yDp: Double, rDp: Double, color: Int) {
        val x = (xDp * u).toFloat()
        val y = (yDp * u).toFloat()
        val r = (rDp * u).toFloat()
        // The smallest disc that isn't stretched; the largest dots are few.
        val i = DISCS.indexOfFirst { it / 2f - EDGE >= r }
        if (i < 0) {
            flush(canvas)
            alone.color = color
            canvas.drawCircle(xDp.toFloat(), yDp.toFloat(), rDp.toFloat(), alone)
            return
        }
        val size = DISCS[i].toFloat()
        val far = r * (size / 2) / (size / 2 - EDGE)
        val left = LEFT[i].toFloat()
        square(canvas, x - far, y - far, x + far, y - far, x + far, y + far, x - far, y + far, left, 0f, left + size, size, color)
    }

    fun line(canvas: Canvas, a: Shown, b: Shown, width: Float, color: Int) {
        val ax = (a.x * u).toFloat()
        val ay = (a.y * u).toFloat()
        val bx = (b.x * u).toFloat()
        val by = (b.y * u).toFloat()
        val length = hypot(bx - ax, by - ay)
        if (length < 0.5f) return
        val half = (width * u + 1) / 2
        val dx = -(by - ay) / length * half
        val dy = (bx - ax) / length * half
        square(
            canvas, ax + dx, ay + dy, bx + dx, by + dy, bx - dx, by - dy, ax - dx, ay - dy,
            LINE + 2f, 0f, LINE + 6f, HIGH.toFloat(), color,
        )
    }

    /** Four corners in order, and the part of the picture that fills them. */
    private fun square(
        canvas: Canvas, x0: Float, y0: Float, x1: Float, y1: Float, x2: Float, y2: Float, x3: Float, y3: Float,
        left: Float, top: Float, right: Float, bottom: Float, color: Int,
    ) {
        if (count == ROOM) flush(canvas)
        val i = count * 8
        at[i] = x0; at[i + 1] = y0; at[i + 2] = x1; at[i + 3] = y1
        at[i + 4] = x2; at[i + 5] = y2; at[i + 6] = x3; at[i + 7] = y3
        from[i] = left; from[i + 1] = top; from[i + 2] = right; from[i + 3] = top
        from[i + 4] = right; from[i + 5] = bottom; from[i + 6] = left; from[i + 7] = bottom
        colors.fill(color, count * 4, count * 4 + 4)
        count++
    }

    /** Draw what was given so far. */
    fun flush(canvas: Canvas) {
        if (count == 0) return
        canvas.save()
        canvas.scale(1 / u, 1 / u)
        canvas.drawVertices(Canvas.VertexMode.TRIANGLES, count * 8, at, 0, from, 0, colors, 0, corners, 0, count * 6, paint)
        canvas.restore()
        count = 0
    }

    private companion object {
        /** Squares in one call: their corners are numbered in 16 bits. */
        const val ROOM = 8192
        val CORNERS = intArrayOf(0, 1, 2, 0, 2, 3)

        /** The picture's discs, px across, side by side, then a line lying
         *  flat. A disc is never shrunk by more than half, so it stays round. */
        val DISCS = intArrayOf(8, 14, 25, 46, 88)
        val LEFT = DISCS.runningFold(0) { left, size -> left + size + 2 }
        val LINE = LEFT.last()
        const val HIGH = 88

        /** From a disc's edge to its square's. */
        const val EDGE = 1f

        /** White, clear outside: the colour comes with each square. [wide]: a
         *  line's width on screen with its soft edges, px. */
        fun picture(wide: Float): Bitmap {
            val width = LINE + 8
            val pixels = IntArray(width * HIGH)
            fun put(x: Int, y: Int, a: Float) {
                pixels[y * width + x] = Color.argb((a.coerceIn(0f, 1f) * 255).roundToInt(), 255, 255, 255)
            }
            DISCS.forEachIndexed { i, size ->
                for (y in 0 until size) for (x in 0 until size) {
                    val off = hypot(x + 0.5f - size / 2f, y + 0.5f - size / 2f)
                    put(LEFT[i] + x, y, size / 2f - EDGE - off + 0.5f)
                }
            }
            for (y in 0 until HIGH) {
                val part = (y + 0.5f) / HIGH
                for (x in LINE until width) put(x, y, min(part, 1 - part) * wide)
            }
            return Bitmap.createBitmap(pixels, width, HIGH, Bitmap.Config.ARGB_8888)
        }
    }
}
