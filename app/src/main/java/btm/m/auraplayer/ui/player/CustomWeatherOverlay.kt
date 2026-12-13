package btm.m.auraplayer.ui.player

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.LocalContext
import btm.m.auraplayer.AuraApplication
import btm.m.auraplayer.data.WeatherReport
import btm.m.auraplayer.playback.DayPart
import btm.m.auraplayer.playback.WeatherMode
import btm.m.auraplayer.playback.effect
import kotlinx.coroutines.delay
import java.time.ZoneId
import java.time.ZonedDateTime
import androidx.compose.ui.geometry.Size
import btm.m.auraplayer.playback.WeatherSettings
import btm.m.auraplayer.playback.WeatherStyle
import kotlin.math.sin
import kotlin.random.Random

private data class Drop(val x: Float, val y: Float, val depth: Float, val phase: Float)

private val drops by lazy {
    val random = Random(317)
    List(540) { Drop(random.nextFloat(), random.nextFloat(), random.nextFloat(), random.nextFloat() * 6.28f) }
}

internal class WeatherMotion {
    var fall by mutableFloatStateOf(0f)
    var drift by mutableFloatStateOf(0f)
}

internal data class WeatherScene(
    val settings: WeatherSettings,
    val part: DayPart,
    val dark: Boolean,
    val surface: Color,
    val motion: WeatherMotion,
)

@Composable
internal fun rememberPlayerWeather(settings: WeatherSettings, animate: Boolean, isDark: Boolean, surface: Color): WeatherScene {
    val repository = (LocalContext.current.applicationContext as AuraApplication).weather
    val source by repository.source.collectAsState()
    var report by remember(source, settings.mode) { mutableStateOf<WeatherReport?>(null) }
    var part by remember { mutableStateOf(DayPart.at(ZonedDateTime.now().hour)) }
    LaunchedEffect(settings.mode, source, animate) {
        if (!animate) return@LaunchedEffect
        val live = settings.mode == WeatherMode.LIVE
        if (live && source == null) {
            repository.load()
            return@LaunchedEffect
        }
        while (true) {
            val selected = source
            if (live && selected?.place != null && selected.valid) report = repository.fetch(selected).report
            val now = ZonedDateTime.now(report?.zone ?: ZoneId.systemDefault())
            part = DayPart.at(now.hour)
            delay((60L - now.second) * 1000L)
        }
    }
    val style = if (settings.mode == WeatherMode.MANUAL) settings.style else settings.effect(part, report?.sky)
    return rememberWeatherScene(settings.copy(style = style), animate, isDark, part, surface)
}

@Composable
internal fun rememberWeatherScene(settings: WeatherSettings, animate: Boolean, isDark: Boolean, part: DayPart, surface: Color): WeatherScene {
    val motion = remember { WeatherMotion() }
    val current by rememberUpdatedState(settings)
    val running = animate && settings.style != WeatherStyle.OFF
    // Integrate velocity so changing a slider never relocates the entire field.
    LaunchedEffect(running) {
        if (!running || coroutineContext[MotionDurationScale]?.scaleFactor == 0f) return@LaunchedEffect
        var previous = withFrameNanos { it }
        while (true) {
            val now = withFrameNanos { it }
            val dt = ((now - previous) / 1e9f).coerceAtMost(.05f) * current.speed / 100f
            previous = now
            motion.fall += dt
            motion.drift += dt * current.wind * .006f
        }
    }
    return WeatherScene(settings, part, isDark, surface, motion)
}

@Composable
internal fun CustomWeatherOverlay(
    scene: WeatherScene,
    foreground: Boolean = false,
    reveal: Float = 1f,
    coverTop: Float = .14f,
    coverHeight: Float = .72f,
    glass: FullscreenPlayerCard? = null,
) {
    val (settings, part, isDark, surface, motion) = scene
    val style = settings.style
    val stars = style == WeatherStyle.STARS
    if (style == WeatherStyle.OFF || reveal <= 0f) return
    val snow = style == WeatherStyle.SNOW
    val storm = style == WeatherStyle.STORM
    val drizzle = style == WeatherStyle.DRIZZLE
    val darkInk = !isDark
    val color = lerp(if (darkInk) Color(0xFF364760) else Color(0xFFF2F8FF), surface, .13f)
    val rain = lerp(color, if (isDark) Color(0xFFB7C7DD) else Color(0xFF455572), .62f)
    Box(Modifier.fillMaxSize().clipToBounds()) {
        val atmosphere = style == WeatherStyle.SUN || style == WeatherStyle.CLOUD || style == WeatherStyle.MIST
        if (!foreground || atmosphere || (!stars && coverHeight > 0f)) {
            WeatherSky(settings, part, isDark, surface, { motion.fall }, { motion.drift }, foreground, reveal,
                coverTop, coverHeight)
        }
        if (atmosphere) return@Box
        val streak = remember(rain) {
            Brush.verticalGradient(
                0f to rain.copy(alpha = 0f), .52f to rain.copy(alpha = .25f),
                .87f to rain.copy(alpha = .72f), 1f to rain, startY = -1f, endY = 0f,
            )
        }
        val lens = remember(color) {
            Brush.radialGradient(
                0f to color, .32f to color.copy(alpha = .78f), .72f to color.copy(alpha = .23f),
                1f to color.copy(alpha = 0f), center = Offset.Zero, radius = 1f,
            )
        }
        val glassFilm = if (foreground && glass != null && !snow && !stars) remember(style) { RainFilm() } else null
        Canvas(Modifier.matchParentSize()) {
            if (size.isEmpty()) return@Canvas
            val t = motion.fall
            if (glass != null && glassFilm != null) {
                glassFilm.advance(t, density, settings.wind) { fraction ->
                    Offset(glass.left.toPx() + 30f * density + (glass.width.toPx() - 60f * density) * fraction, glass.top.toPx())
                }
            }
            val wind = motion.drift
            val unit = density * settings.size / 100f
            val strength = settings.opacity / 100f * reveal
            val area = (size.width * size.height / (density * density * 305000f)).coerceIn(.38f, 1.5f)
            val base = when (style) {
                WeatherStyle.STARS -> 185
                WeatherStyle.STORM -> 254
                WeatherStyle.SNOW -> 156
                WeatherStyle.DRIZZLE -> 164
                else -> 195
            }
            val count = (base * settings.density / 100f * area).toInt().coerceIn(1, drops.size)
            for (index in 0 until count) {
                val p = drops[index]
                val z = p.depth * p.depth
                // Depth stays fixed across frames, including while the cover is moving.
                val nearPlane = if (stars) .84f else if (snow) .68f else .78f
                if (foreground != (z > nearPlane)) continue
                val focus = ((z - nearPlane) / (1f - nearPlane)).coerceIn(0f, 1f)
                if (stars) {
                    val x = (p.x * size.width + (wind + .18f * t) * density * (1f + z + 12f * focus)).mod(size.width)
                    val point = Offset(x, p.y * size.height + focus * density * 6f * sin(t * .6f + p.phase))
                    val flicker = .67f + .32f * sin(p.phase + t * (.44f + z))
                    val alpha = strength * (.45f + .55f * z) * flicker
                    val radius = unit * (.32f + .96f * z + 1.3f * focus)
                    val light = if (index % 7 == 0) Color(0xFFFFE1AE) else color
                    drawCircle(light.copy(alpha = alpha), radius, point)
                    if (foreground) {
                        withTransform({ translate(point.x, point.y); scale(radius * 4f, radius * 4f, Offset.Zero) }) {
                            drawCircle(lens, 1f, Offset.Zero, alpha = alpha * .46f)
                        }
                        if (index % 3 == 0) {
                            val h = Offset(radius * 2.9f, 0f)
                            val v = Offset(0f, radius * 4f)
                            drawLine(light.copy(alpha = alpha * .66f), point - h, point + h, radius * .43f)
                            drawLine(light.copy(alpha = alpha * .66f), point - v, point + v, radius * .43f)
                        }
                    }
                    continue
                }
                val flake = snow || (style == WeatherStyle.SLEET && index % 2 == 0)
                val far = p.depth < .54f
                val plane = when {
                    foreground -> focus
                    far -> p.depth / .54f
                    else -> (p.depth - .54f) / .35f
                }
                val velocity = when {
                    flake -> 19f + 82f * z
                    far -> 132f + 89f * plane
                    foreground -> 610f + 188f * plane
                    else -> 302f + 162f * plane
                }
                val speed = density * velocity * when {
                    drizzle -> .71f
                    storm -> 1.32f
                    else -> 1f
                }
                val lean = if (flake) 0f else if (storm) -.19f else .051f + .015f * sin(p.phase)
                val sway = sin(p.phase + t * (.57f + .63f * z))
                val flutter = if (flake) density * (8f + 19f * z) * (sway + sin(p.phase * 2f + t * .31f)) else 0f
                val span = unit * when {
                    flake -> .65f + 2.1f * z + 4.7f * focus
                    else -> velocity * (if (drizzle) .028f else if (storm) .058f else .044f)
                }
                val x = (p.x * size.width + speed * (wind + lean * t) + flutter).mod(size.width)
                val bob = if (flake) density * 4f * sin(p.phase + t * 1.32f) else 0f
                val y = (p.y * size.height + t * speed + span + bob).mod(size.height + 2f * span) - span
                val head = Offset(x, y)
                val fade = 1f - .65f * (y / size.height).coerceIn(0f, 1f).let { it * it }
                if (flake) {
                    val alpha = strength * fade * (.36f + .62f * p.depth) * (1f - .4f * focus)
                    val tilt = .67f + .31f * sin(t * (1.3f + z) + p.phase)
                    withTransform({
                        translate(x, y)
                        rotate(65f * sway + p.phase * 30f, Offset.Zero)
                        scale(span, span * (if (foreground) .9f else tilt), Offset.Zero)
                    }) {
                        drawCircle(lens, 1f, Offset.Zero, alpha = alpha)
                        if (!far) {
                            drawCircle(color, .45f, Offset.Zero, alpha = alpha * (1f - focus))
                            drawCircle(color, .18f, Offset(.38f, -.21f), alpha = alpha * (1f - focus))
                        }
                    }
                    continue
                }
                val slope = settings.wind * .006f + lean
                val width = settings.size / 100f * when {
                    far -> .55f + .43f * plane
                    foreground -> 1.8f + 1.45f * plane
                    else -> 1f + .5f * plane
                }
                val alpha = strength * fade * when {
                    far -> .12f + .1f * plane
                    foreground -> .38f - .13f * plane
                    else -> .34f + .2f * plane
                }
                if (foreground && glass != null && y >= glass.top.toPx()) {
                    val distance = y - glass.top.toPx()
                    val hitX = x - distance * slope
                    val inset = 30f * density
                    val widthPx = glass.width.toPx() - 2f * inset
                    val localX = hitX - glass.left.toPx() - inset
                    if (widthPx > 0f && localX in 0f..widthPx) {
                        glassFilm?.deposit(localX / widthPx, distance / speed, (1.2f + focus) * settings.size / 100f)
                        rainSplash(Offset(hitX, glass.top.toPx()), distance / speed * 100f / settings.speed, p.x, strength)
                        continue
                    }
                }
                withTransform({
                    translate(head.x, head.y)
                    rotate(-Math.toDegrees(kotlin.math.atan(slope).toDouble()).toFloat(), Offset.Zero)
                    scale(width, span, Offset.Zero)
                }) {
                    if (foreground) {
                        drawRect(streak, Offset(-1.65f, -1f), Size(3.3f, 1f), alpha * .14f)
                        drawRect(streak, Offset(-.93f, -1f), Size(1.86f, 1f), alpha * .32f)
                    }
                    drawRect(streak, Offset(-.5f, -1f), Size(1f, 1f), alpha)
                }
            }
            glassFilm?.draw(this, strength, thin = false)
        }
    }
}
