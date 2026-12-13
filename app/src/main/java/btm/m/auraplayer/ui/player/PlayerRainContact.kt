package btm.m.auraplayer.ui.player

import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import btm.m.auraplayer.R
import btm.m.auraplayer.playback.WeatherStyle
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.sqrt
import kotlin.math.tan
import kotlin.random.Random

internal val LocalControlRain = compositionLocalOf<WeatherScene?> { null }

private val sprayLight = Color(0xFFE1F1FF)
private val edgeMist = Brush.radialGradient(
    0f to sprayLight, .45f to sprayLight.copy(alpha = .42f), .78f to sprayLight.copy(alpha = .07f),
    1f to sprayLight.copy(alpha = 0f), center = Offset.Zero, radius = 1f,
)
private val filament = Brush.horizontalGradient(
    0f to sprayLight.copy(alpha = 0f), .7f to sprayLight.copy(alpha = .72f), 1f to sprayLight,
    startX = -1f, endX = 0f,
)

internal fun DrawScope.rainSplash(hit: Offset, age: Float, seed: Float, strength: Float, thin: Boolean = false) {
    if (age < 0f || age >= .22f) return
    val mistLife = age / (if (thin) .10f else .145f)
    if (mistLife < 1f) {
        val halfWidth = density * (if (thin) 4f + mistLife else 5f + 2f * mistLife)
        val halfHeight = density * (if (thin) .75f else 1.15f)
        withTransform({
            translate(hit.x, hit.y)
            scale(halfWidth, halfHeight, Offset.Zero)
        }) {
            drawRect(edgeMist, Offset(-1f, -1f), Size(2f, 2f), strength * .76f * (1f - mistLife) * (1f - mistLife))
        }
    }
    val count = if (thin) 3 else 3 + (seed * 3f).toInt().coerceAtMost(2)
    for (i in 0 until count) {
        val variation = (seed * 7.31f + i * .618034f) % 1f
        val duration = if (thin) .12f + variation * .02f else .16f + variation * .06f
        val f = age / duration
        if (f >= 1f) continue
        val elevation = (i + seed) / count
        val angle = if (thin) 42f + 28f * elevation else 25f + 45f * elevation
        val height = density * (5f + elevation * (if (thin) 1.5f else 6f + 3f * variation))
        val side = if ((i + (seed * 10f).toInt()) % 2 == 0) 1f else -1f
        // Differentiate the ballistic path so the streak stays tangent even at the apex.
        val dx = side * 4f * height / tan(Math.toRadians(angle.toDouble()).toFloat())
        val dy = 4f * height * (2f * f - 1f)
        val head = hit + Offset(dx * f, -4f * height * f * (1f - f))
        val length = density * (if (thin) 2.5f + variation else 3.4f + 2.6f * variation) * (1f - .62f * f)
        val trail = minOf(length, f * sqrt(dx * dx + dy * dy))
        if (trail <= 0f) continue
        val width = density * (if (thin) .6f else .65f + variation * .4f)
        withTransform({
            translate(head.x, head.y)
            rotate(Math.toDegrees(atan2(dy, dx).toDouble()).toFloat(), Offset.Zero)
            scale(trail, width, Offset.Zero)
        }) {
            drawRect(filament, Offset(-1f, -.5f), Size(1f, 1f), strength * (1f - f * f))
        }
    }
}

// Use the visible vector outlines, including the gap between the pause bars.
private fun iconEdge(icon: Int, fraction: Float): Offset {
    val half = if (fraction < .5f) 0f else 1f
    val u = fraction * 2f - half
    return when (icon) {
        R.drawable.ic_player_pause -> Offset((7f + 17f * half + 7f * u) / 38f, 2f / 38f)
        R.drawable.ic_player_play -> Offset((8f + 25f * fraction) / 38f, (2f + 13f * fraction) / 38f)
        else -> {
            val x = (2f + 19.5f * half + 14f * u) / 40f
            Offset(if (icon == R.drawable.ic_player_previous) 1f - x else x, (9f + 8f * u) / 40f)
        }
    }
}

@Composable
internal fun Modifier.rainContact(
    track: Dp = 0.dp,
    corner: Dp = 0.dp,
    icon: Int = 0,
    waveThumb: Dp = 0.dp,
    cover: Boolean = false,
    scene: WeatherScene? = LocalControlRain.current,
): Modifier {
    if (scene == null) return this
    val settings = scene.settings
    val storm = settings.style == WeatherStyle.STORM
    val drizzle = settings.style == WeatherStyle.DRIZZLE
    val rate = when (settings.style) {
        WeatherStyle.STORM -> 1.45f
        WeatherStyle.DRIZZLE -> .72f
        WeatherStyle.SLEET -> .58f
        WeatherStyle.RAIN -> 1f
        else -> return this
    }
    val seed = remember { Random.nextFloat() }
    val split = icon != 0 && icon != R.drawable.ic_player_play
    val films = remember(scene.motion, icon, settings.style) { Array(if (split) 2 else 1) { RainFilm() } }
    val rain = if (scene.dark) sprayLight else Color(0xFF24364F)
    return drawWithContent {
        drawContent()
        if (size.isEmpty()) return@drawWithContent
        val unit = density * settings.size / 100f
        val strength = settings.opacity / 100f
        val radius = corner.toPx().coerceAtMost(size.minDimension / 2f)
        val thickness = track.toPx().coerceAtMost(size.height)
        val trackY = if (waveThumb > 0.dp) {
            (size.height * .72f).coerceIn(waveThumb.toPx() + 2.dp.toPx(),
                (size.height - waveThumb.toPx()).coerceAtLeast(size.height * .5f))
        } else size.height * .5f
        val lanes = if (cover) 2 else (size.width / (68f * density)).toInt().coerceIn(1, 8)
        val period = (1.42f / (rate * sqrt(settings.density / 100f))).coerceIn(.65f, 3.5f)
        val now = scene.motion.fall
        val clock = now / period + seed
        fun edgeAt(fraction: Float): Offset {
            val x = size.width * fraction
            return when {
                cover -> Offset(radius + (size.width - 2f * radius) * fraction, 0f)
                track > 0.dp -> Offset(x, trackY - thickness / 2f)
                icon != 0 -> {
                    val point = iconEdge(icon, fraction)
                    Offset(point.x * size.width, point.y * size.height)
                }
                else -> {
                    val dx = (abs(x - size.width / 2f) - size.width / 2f + radius).coerceAtLeast(0f)
                    Offset(x, radius - sqrt((radius * radius - dx * dx).coerceAtLeast(0f)))
                }
            }
        }
        films.forEachIndexed { section, film ->
            film.advance(now, density, settings.wind) { local ->
                edgeAt((section + local * .9999f) / films.size)
            }
        }
        for (lane in 0 until lanes) {
            val phase = clock + lane * .618034f
            val age = (phase % 1f) * period - .18f
            val u = .07f + .86f * ((phase.toInt() * .381966f + seed + lane * .73f) % 1f)
            val fraction = (lane + u) / lanes
            val hit = edgeAt(fraction)
            if (age < 0f) {
                val velocity = density * (if (storm) 810f else if (drizzle) 440f else 660f)
                val slope = settings.wind * .006f + if (storm) -.19f else .051f
                val path = Offset(slope, 1f) * velocity
                val head = hit + path * age
                val alpha = strength * (1f + age / .18f).coerceIn(0f, 1f)
                for (step in 0..5) {
                    drawLine(rain, head - path * (.005f * step), head - path * (.005f * (step + 1)),
                        .72f * unit, StrokeCap.Round, alpha = alpha * .65f * (1f - step / 6f))
                }
                continue
            }
            val segment = fraction * films.size
            films[segment.toInt()].deposit(segment % 1f, age, (3.5f + 2f * u) * settings.size / 100f)
            rainSplash(hit, age * 100f / settings.speed, u, strength, thin = track > 0.dp)
        }
        films.forEach { it.draw(this, strength, thin = track > 0.dp) }
    }
}
