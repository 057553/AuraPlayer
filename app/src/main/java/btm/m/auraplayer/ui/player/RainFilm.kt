package btm.m.auraplayer.ui.player

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import kotlin.math.abs
import kotlin.math.ceil

// A shallow film sampled along one continuous control edge. Heights are in dp.
internal class RainFilm {
    private val water = FloatArray(160)
    private val flux = FloatArray(160)
    private val runoff = FloatArray(160)
    private val edge = LongArray(160)
    private fun point(index: Int) = Offset(edge[index])
    private val body = Path()
    private val rim = Path()
    private var count = 0
    private var time = Float.NaN
    private var elapsed = 0f

    fun advance(now: Float, density: Float, wind: Int, shape: (Float) -> Offset) {
        if (count == 0) {
            val width = abs(shape(1f).x - shape(0f).x) / density
            count = (width / 2.5f).toInt().coerceIn(5, water.size)
        }
        for (i in 0 until count) edge[i] = shape(i.toFloat() / (count - 1)).packedValue
        elapsed = if (time.isNaN()) 0f else (now - time).coerceIn(0f, .12f)
        time = now
        if (elapsed <= 0f) return
        val steps = ceil(elapsed * 90f).toInt()
        val dt = elapsed / steps
        repeat(steps) {
            // Transfer the same volume out of one cell and into its neighbour.
            for (i in 0 until count - 1) {
                val slope = (point(i + 1).y - point(i).y) / density
                val pressure = water[i] - water[i + 1] + slope + wind * .0015f
                val mobile = if (pressure > 0f) water[i] else water[i + 1]
                val force = if (abs(pressure) < .045f) 0f else pressure
                val speed = (flux[i] + force * dt * 180f) / (1f + 14f * dt)
                flux[i] = speed.coerceIn(-water[i + 1] * 30f, water[i] * 30f) * (mobile * 3f).coerceIn(0f, 1f)
            }
            for (i in 0 until count) {
                val net = (if (i == 0) 0f else flux[i - 1]) - flux[i]
                val depth = (water[i] + dt * (net - .045f - .10f * water[i])).coerceAtLeast(0f)
                val capacity = if (i == 0 || i == count - 1) 1.05f else 2.35f
                val spill = if (depth > capacity) depth - capacity * .42f else 0f
                water[i] = depth - spill
                runoff[i] = if (spill > 0f) 1f else (runoff[i] - dt * 2.6f).coerceAtLeast(0f)
            }
        }
    }

    fun deposit(fraction: Float, age: Float, amount: Float) {
        // Splash is drawn for many frames; add its water only on the crossing frame.
        if (age < 0f || age >= elapsed) return
        val center = (fraction.coerceIn(0f, 1f) * (count - 1) + .5f).toInt()
        for (i in -2..2) {
            val index = (center + i).coerceIn(0, count - 1)
            water[index] += amount * (3 - abs(i)) / 9f
        }
    }

    fun draw(scope: DrawScope, strength: Float, thin: Boolean) = with(scope) {
        val scale = density * if (thin) .52f else 1f
        var start = 0
        while (start < count) {
            if (water[start] < .09f) { start++; continue }
            var end = start
            while (end + 1 < count && water[end + 1] >= .09f) end++
            body.rewind()
            rim.rewind()
            val left = point((start - 1).coerceAtLeast(0))
            body.moveTo(left.x, left.y)
            rim.moveTo(left.x, left.y)
            var peak = 0f
            for (i in start..end) {
                val point = point(i)
                val h = water[i].coerceAtMost(2.5f)
                peak = maxOf(peak, h)
                val next = point((i + 1).coerceAtMost(count - 1))
                val top = point.y - scale * h
                val nextTop = next.y - if (i < end) scale * water[i + 1].coerceAtMost(2.5f) else 0f
                val x = (point.x + next.x) * .5f
                val y = (top + nextTop) * .5f
                body.quadraticTo(point.x, top, x, y)
                rim.quadraticTo(point.x, top, x, y)
            }
            val right = point((end + 1).coerceAtMost(count - 1))
            body.lineTo(right.x, right.y)
            rim.lineTo(right.x, right.y)
            for (i in end downTo start) body.lineTo(point(i).x, point(i).y + scale * .55f)
            body.close()
            val alpha = strength * (peak * 1.3f).coerceAtMost(1f)
            drawPath(body, Color(0xFF587996), alpha * .7f)
            drawPath(rim, Color(0xFFE1F1FF), alpha, style = Stroke(density * .72f))
            start = end + 1
        }
        for (i in 0 until count) {
            val remaining = runoff[i]
            if (remaining <= 0f) continue
            val y = (1f - remaining) * (1f - remaining) * scale * 23f
            drawLine(Color(0xFFCEE8FF), point(i) + Offset(0f, y * .55f), point(i) + Offset(0f, y),
                density * .85f, alpha = strength * remaining)
        }
    }
}
