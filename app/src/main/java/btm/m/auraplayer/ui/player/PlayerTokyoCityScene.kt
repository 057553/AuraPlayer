// SPDX-License-Identifier: AGPL-3.0-or-later
package btm.m.auraplayer.ui.player

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.lerp
import btm.m.auraplayer.playback.TokyoSceneLandmark
import btm.m.auraplayer.playback.TokyoSceneTime
import java.util.Calendar
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

internal data class TokyoLightingState(
    val zenithColor: Color,
    val horizonColor: Color,
    val sunGlowColor: Color,
    val facadeFrontDay: Color,
    val facadeSideDay: Color,
    val facadeNight: Color,
    val celShadowColor: Color,
    val rimHighlightColor: Color,
    val inkOutlineColor: Color,
    val roadBaseColor: Color,
    val towerOrangeColor: Color,
    val towerWhiteColor: Color,
    val towerGlowColor: Color,
    val windowWarmColor: Color,
    val windowCoolColor: Color,
    val billboardAccentA: Color,
    val billboardAccentB: Color,
    val daylight: Float,
    val nightness: Float,
    val cityLights: Float,
    val towerGlow: Float,
    val sunDirX: Float = -0.45f,
    val sunDirY: Float = 0.72f,
    val sunDirZ: Float = 0.52f,
)

internal data class TokyoWalkBlend(
    val shibuya: Float = 0f,
    val tokyoTower: Float = 0f,
    val shinjuku: Float = 0f,
    val asakusa: Float = 0f,
    val odaiba: Float = 0f,
    val dominantLandmark: TokyoSceneLandmark = TokyoSceneLandmark.SHIBUYA_CROSSING,
) {
    fun weightOf(landmark: TokyoSceneLandmark): Float = when (landmark) {
        TokyoSceneLandmark.SHIBUYA_CROSSING -> shibuya
        TokyoSceneLandmark.TOKYO_TOWER -> tokyoTower
        TokyoSceneLandmark.SHINJUKU_NEON -> shinjuku
        TokyoSceneLandmark.ASAKUSA_LANTERN -> asakusa
        TokyoSceneLandmark.ODAIBA_BAY -> odaiba
        TokyoSceneLandmark.CITY_WALK -> 1f
    }

    companion object {
        fun single(landmark: TokyoSceneLandmark): TokyoWalkBlend = when (landmark) {
            TokyoSceneLandmark.SHIBUYA_CROSSING -> TokyoWalkBlend(shibuya = 1f, dominantLandmark = TokyoSceneLandmark.SHIBUYA_CROSSING)
            TokyoSceneLandmark.TOKYO_TOWER -> TokyoWalkBlend(tokyoTower = 1f, dominantLandmark = TokyoSceneLandmark.TOKYO_TOWER)
            TokyoSceneLandmark.SHINJUKU_NEON -> TokyoWalkBlend(shinjuku = 1f, dominantLandmark = TokyoSceneLandmark.SHINJUKU_NEON)
            TokyoSceneLandmark.ASAKUSA_LANTERN -> TokyoWalkBlend(asakusa = 1f, dominantLandmark = TokyoSceneLandmark.ASAKUSA_LANTERN)
            TokyoSceneLandmark.ODAIBA_BAY -> TokyoWalkBlend(odaiba = 1f, dominantLandmark = TokyoSceneLandmark.ODAIBA_BAY)
            TokyoSceneLandmark.CITY_WALK -> TokyoWalkBlend(shibuya = 1f, dominantLandmark = TokyoSceneLandmark.SHIBUYA_CROSSING)
        }
    }
}

internal data class CityWalkBillboardStyle(
    val wallTiltYDeg: Float,
    val wallTiltXDeg: Float,
    val pitchBiasDeg: Float,
    val strideCadence: Float,
)

private val CITY_WALK_TOUR_ORDER = listOf(
    TokyoSceneLandmark.SHIBUYA_CROSSING,
    TokyoSceneLandmark.SHINJUKU_NEON,
    TokyoSceneLandmark.TOKYO_TOWER,
    TokyoSceneLandmark.ASAKUSA_LANTERN,
    TokyoSceneLandmark.ODAIBA_BAY,
)

private const val CITY_WALK_SEGMENT_SECONDS = 11.5f
private const val CITY_WALK_MORPH_SECONDS = 3.2f

internal fun resolveTokyoWalkBlend(
    landmark: TokyoSceneLandmark,
    timeSec: Float,
): TokyoWalkBlend {
    if (landmark != TokyoSceneLandmark.CITY_WALK) {
        return TokyoWalkBlend.single(landmark)
    }
    val totalStops = CITY_WALK_TOUR_ORDER.size
    val totalCycle = totalStops * CITY_WALK_SEGMENT_SECONDS
    val wrappedTime = ((timeSec % totalCycle) + totalCycle) % totalCycle
    val idx = (wrappedTime / CITY_WALK_SEGMENT_SECONDS).toInt().coerceIn(0, totalStops - 1)
    val localTime = wrappedTime - idx * CITY_WALK_SEGMENT_SECONDS
    val curr = CITY_WALK_TOUR_ORDER[idx]
    val next = CITY_WALK_TOUR_ORDER[(idx + 1) % totalStops]
    val morphStart = CITY_WALK_SEGMENT_SECONDS - CITY_WALK_MORPH_SECONDS
    val morphT = if (localTime > morphStart) {
        val raw = ((localTime - morphStart) / CITY_WALK_MORPH_SECONDS).coerceIn(0f, 1f)
        raw * raw * (3f - 2f * raw)
    } else {
        0f
    }
    val wCurr = 1f - morphT
    val wNext = morphT

    fun wFor(target: TokyoSceneLandmark): Float =
        (if (curr == target) wCurr else 0f) + (if (next == target) wNext else 0f)

    return TokyoWalkBlend(
        shibuya = wFor(TokyoSceneLandmark.SHIBUYA_CROSSING),
        tokyoTower = wFor(TokyoSceneLandmark.TOKYO_TOWER),
        shinjuku = wFor(TokyoSceneLandmark.SHINJUKU_NEON),
        asakusa = wFor(TokyoSceneLandmark.ASAKUSA_LANTERN),
        odaiba = wFor(TokyoSceneLandmark.ODAIBA_BAY),
        dominantLandmark = if (morphT >= 0.5f) next else curr,
    )
}

internal fun lerpWalkBlend(a: TokyoWalkBlend, b: TokyoWalkBlend, t: Float): TokyoWalkBlend {
    val c = t.coerceIn(0f, 1f)
    val s = lerpF(a.shibuya, b.shibuya, c)
    val tt = lerpF(a.tokyoTower, b.tokyoTower, c)
    val sj = lerpF(a.shinjuku, b.shinjuku, c)
    val ak = lerpF(a.asakusa, b.asakusa, c)
    val od = lerpF(a.odaiba, b.odaiba, c)
    val sum = (s + tt + sj + ak + od).coerceAtLeast(0.001f)
    val dom = when (maxOf(s, tt, sj, ak, od)) {
        tt -> TokyoSceneLandmark.TOKYO_TOWER
        sj -> TokyoSceneLandmark.SHINJUKU_NEON
        ak -> TokyoSceneLandmark.ASAKUSA_LANTERN
        od -> TokyoSceneLandmark.ODAIBA_BAY
        else -> TokyoSceneLandmark.SHIBUYA_CROSSING
    }
    return TokyoWalkBlend(
        shibuya = s / sum,
        tokyoTower = tt / sum,
        shinjuku = sj / sum,
        asakusa = ak / sum,
        odaiba = od / sum,
        dominantLandmark = dom,
    )
}

internal fun resolveCityWalkBillboardStyle(
    landmark: TokyoSceneLandmark,
    timeSec: Float,
): CityWalkBillboardStyle {
    val blend = resolveTokyoWalkBlend(landmark, timeSec)
    val tiltY = blend.shibuya * 21f +
        blend.shinjuku * 29f +
        blend.tokyoTower * 15f +
        blend.asakusa * 18f +
        blend.odaiba * 13f
    val tiltX = blend.shibuya * 8f +
        blend.shinjuku * 12f +
        blend.tokyoTower * 7f +
        blend.asakusa * 6f +
        blend.odaiba * 5f
    val pitchBias = blend.shibuya * 4.5f +
        blend.shinjuku * 7.5f +
        blend.tokyoTower * 5.0f +
        blend.asakusa * 3.5f +
        blend.odaiba * 2.5f

    return CityWalkBillboardStyle(
        wallTiltYDeg = tiltY,
        wallTiltXDeg = tiltX,
        pitchBiasDeg = pitchBias,
        strideCadence = timeSec * 1.48f,
    )
}

private data class TokyoLightingKeyframe(
    val hour: Float,
    val state: TokyoLightingState,
)

// Luminous anime Cel-Shading keyframes (clean warm-ivory concrete, lavender-indigo shadows, crisp ink).
private val KEYFRAME_NIGHT = TokyoLightingState(
    zenithColor = Color(0xFF08131F),
    horizonColor = Color(0xFF416583),
    sunGlowColor = Color(0xFF7B98DC),
    facadeFrontDay = Color(0xFF293458),
    facadeSideDay = Color(0xFF1A2340),
    facadeNight = Color(0xFF1F294A),
    celShadowColor = Color(0xFF111832),
    rimHighlightColor = Color(0xFF9AC0FF),
    inkOutlineColor = Color(0xFF0D1226),
    roadBaseColor = Color(0xFF101B29),
    towerOrangeColor = Color(0xFFC45238),
    towerWhiteColor = Color(0xFF6B7BA0),
    towerGlowColor = Color(0xFFFFBE87),
    windowWarmColor = Color(0xFFFFDF9E),
    windowCoolColor = Color(0xFF8BE4FF),
    billboardAccentA = Color(0xFF5AE6FF),
    billboardAccentB = Color(0xFFFF72AA),
    daylight = 0.0f,
    nightness = 1.0f,
    cityLights = 1.0f,
    towerGlow = 1.0f,
    sunDirX = 0.45f,
    sunDirY = 0.64f,
    sunDirZ = 0.62f,
)

private val KEYFRAME_DAWN = TokyoLightingState(
    zenithColor = Color(0xFF344D73),
    horizonColor = Color(0xFFFFB6A2),
    sunGlowColor = Color(0xFFFFC99C),
    facadeFrontDay = Color(0xFF9E8CA8),
    facadeSideDay = Color(0xFF565178),
    facadeNight = Color(0xFF5D577E),
    celShadowColor = Color(0xFF3E3A64),
    rimHighlightColor = Color(0xFFFFD6B8),
    inkOutlineColor = Color(0xFF282246),
    roadBaseColor = Color(0xFF343550),
    towerOrangeColor = Color(0xFFF07352),
    towerWhiteColor = Color(0xFFF8ECEF),
    towerGlowColor = Color(0xFFFFBA7A),
    windowWarmColor = Color(0xFFFFDC9C),
    windowCoolColor = Color(0xFFAFE2FF),
    billboardAccentA = Color(0xFF7AE0FF),
    billboardAccentB = Color(0xFFFF96B6),
    daylight = 0.34f,
    nightness = 0.30f,
    cityLights = 0.45f,
    towerGlow = 0.38f,
    sunDirX = -0.62f,
    sunDirY = 0.36f,
    sunDirZ = 0.70f,
)

private val KEYFRAME_MORNING = TokyoLightingState(
    zenithColor = Color(0xFF246B83),
    horizonColor = Color(0xFFBFD8D8),
    sunGlowColor = Color(0xFFFFF0CA),
    facadeFrontDay = Color(0xFFE0E5EE),
    facadeSideDay = Color(0xFF6B85AE),
    facadeNight = Color(0xFF7D95BC),
    celShadowColor = Color(0xFF506B98),
    rimHighlightColor = Color(0xFFFFFAEA),
    inkOutlineColor = Color(0xFF223357),
    roadBaseColor = Color(0xFF4B5870),
    towerOrangeColor = Color(0xFFF26A44),
    towerWhiteColor = Color(0xFFF6F9FF),
    towerGlowColor = Color(0xFFFFC48A),
    windowWarmColor = Color(0xFFFFE8BE),
    windowCoolColor = Color(0xFFC4EAFF),
    billboardAccentA = Color(0xFF6CD6FF),
    billboardAccentB = Color(0xFFFF98B8),
    daylight = 0.84f,
    nightness = 0.0f,
    cityLights = 0.14f,
    towerGlow = 0.0f,
    sunDirX = -0.52f,
    sunDirY = 0.70f,
    sunDirZ = 0.49f,
)

private val KEYFRAME_NOON = TokyoLightingState(
    zenithColor = Color(0xFF226093),
    horizonColor = Color(0xFF87BCD1),
    sunGlowColor = Color(0xFFFFF8E4),
    facadeFrontDay = Color(0xFFECEAE6),
    facadeSideDay = Color(0xFF6D88B3),
    facadeNight = Color(0xFF849DC2),
    celShadowColor = Color(0xFF516C9A),
    rimHighlightColor = Color(0xFFFFFFFF),
    inkOutlineColor = Color(0xFF213154),
    roadBaseColor = Color(0xFF525F78),
    towerOrangeColor = Color(0xFFF5653D),
    towerWhiteColor = Color(0xFFFAFCFF),
    towerGlowColor = Color(0xFFFFCD9A),
    windowWarmColor = Color(0xFFFFEDC8),
    windowCoolColor = Color(0xFFD6F0FF),
    billboardAccentA = Color(0xFF78DEFF),
    billboardAccentB = Color(0xFFFFA0BE),
    daylight = 1.0f,
    nightness = 0.0f,
    cityLights = 0.10f,
    towerGlow = 0.0f,
    sunDirX = -0.35f,
    sunDirY = 0.86f,
    sunDirZ = 0.37f,
)

private val KEYFRAME_DUSK = TokyoLightingState(
    zenithColor = Color(0xFF252B54),
    horizonColor = Color(0xFFF49A91),
    sunGlowColor = Color(0xFFFFA166),
    facadeFrontDay = Color(0xFF9A7B92),
    facadeSideDay = Color(0xFF42355D),
    facadeNight = Color(0xFF4B3C68),
    celShadowColor = Color(0xFF2F254D),
    rimHighlightColor = Color(0xFFFFB87A),
    inkOutlineColor = Color(0xFF23193D),
    roadBaseColor = Color(0xFF2C2542),
    towerOrangeColor = Color(0xFFEC6444),
    towerWhiteColor = Color(0xFFDDC9DA),
    towerGlowColor = Color(0xFFFF9B52),
    windowWarmColor = Color(0xFFFFD88E),
    windowCoolColor = Color(0xFF8CE0FF),
    billboardAccentA = Color(0xFF5AE6FF),
    billboardAccentB = Color(0xFFFF78A2),
    daylight = 0.24f,
    nightness = 0.45f,
    cityLights = 0.88f,
    towerGlow = 0.92f,
    sunDirX = -0.74f,
    sunDirY = 0.26f,
    sunDirZ = 0.62f,
)

private val TOKYO_CIRCADIAN_KEYFRAMES = listOf(
    TokyoLightingKeyframe(0.0f, KEYFRAME_NIGHT),
    TokyoLightingKeyframe(4.5f, KEYFRAME_NIGHT),
    TokyoLightingKeyframe(5.75f, KEYFRAME_DAWN),
    TokyoLightingKeyframe(8.5f, KEYFRAME_MORNING),
    TokyoLightingKeyframe(12.5f, KEYFRAME_NOON),
    TokyoLightingKeyframe(16.25f, KEYFRAME_MORNING),
    TokyoLightingKeyframe(17.85f, KEYFRAME_DUSK),
    TokyoLightingKeyframe(19.3f, KEYFRAME_NIGHT),
    TokyoLightingKeyframe(24.0f, KEYFRAME_NIGHT),
)

internal fun resolveTokyoLighting(
    setting: TokyoSceneTime,
    hour24: Int,
    minute: Int = 0,
): TokyoLightingState {
    val targetHour = when (setting) {
        TokyoSceneTime.DAWN -> 5.75f
        TokyoSceneTime.MORNING -> 8.5f
        TokyoSceneTime.NOON -> 12.5f
        TokyoSceneTime.DUSK -> 17.85f
        TokyoSceneTime.NIGHT -> 22.0f
        TokyoSceneTime.FOLLOW_SYSTEM -> {
            val wrappedHour = ((hour24 % 24) + 24) % 24
            wrappedHour + minute.coerceIn(0, 59) / 60f
        }
    }
    for (i in 0 until TOKYO_CIRCADIAN_KEYFRAMES.lastIndex) {
        val a = TOKYO_CIRCADIAN_KEYFRAMES[i]
        val b = TOKYO_CIRCADIAN_KEYFRAMES[i + 1]
        if (targetHour <= b.hour || i == TOKYO_CIRCADIAN_KEYFRAMES.lastIndex - 1) {
            val span = (b.hour - a.hour).coerceAtLeast(0.001f)
            val rawT = ((targetHour - a.hour) / span).coerceIn(0f, 1f)
            val smoothT = rawT * rawT * (3f - 2f * rawT)
            return lerpLighting(a.state, b.state, smoothT)
        }
    }
    return KEYFRAME_NIGHT
}

internal fun resolveCurrentTokyoLighting(setting: TokyoSceneTime): TokyoLightingState {
    if (setting != TokyoSceneTime.FOLLOW_SYSTEM) {
        return resolveTokyoLighting(setting, 12, 0)
    }
    val cal = Calendar.getInstance()
    return resolveTokyoLighting(
        setting = setting,
        hour24 = cal.get(Calendar.HOUR_OF_DAY),
        minute = cal.get(Calendar.MINUTE),
    )
}

private fun lerpLighting(a: TokyoLightingState, b: TokyoLightingState, t: Float): TokyoLightingState {
    val sx = lerpF(a.sunDirX, b.sunDirX, t)
    val sy = lerpF(a.sunDirY, b.sunDirY, t)
    val sz = lerpF(a.sunDirZ, b.sunDirZ, t)
    val len = sqrt(sx * sx + sy * sy + sz * sz).coerceAtLeast(0.001f)
    return TokyoLightingState(
        zenithColor = lerp(a.zenithColor, b.zenithColor, t),
        horizonColor = lerp(a.horizonColor, b.horizonColor, t),
        sunGlowColor = lerp(a.sunGlowColor, b.sunGlowColor, t),
        facadeFrontDay = lerp(a.facadeFrontDay, b.facadeFrontDay, t),
        facadeSideDay = lerp(a.facadeSideDay, b.facadeSideDay, t),
        facadeNight = lerp(a.facadeNight, b.facadeNight, t),
        celShadowColor = lerp(a.celShadowColor, b.celShadowColor, t),
        rimHighlightColor = lerp(a.rimHighlightColor, b.rimHighlightColor, t),
        inkOutlineColor = lerp(a.inkOutlineColor, b.inkOutlineColor, t),
        roadBaseColor = lerp(a.roadBaseColor, b.roadBaseColor, t),
        towerOrangeColor = lerp(a.towerOrangeColor, b.towerOrangeColor, t),
        towerWhiteColor = lerp(a.towerWhiteColor, b.towerWhiteColor, t),
        towerGlowColor = lerp(a.towerGlowColor, b.towerGlowColor, t),
        windowWarmColor = lerp(a.windowWarmColor, b.windowWarmColor, t),
        windowCoolColor = lerp(a.windowCoolColor, b.windowCoolColor, t),
        billboardAccentA = lerp(a.billboardAccentA, b.billboardAccentA, t),
        billboardAccentB = lerp(a.billboardAccentB, b.billboardAccentB, t),
        daylight = lerpF(a.daylight, b.daylight, t),
        nightness = lerpF(a.nightness, b.nightness, t),
        cityLights = lerpF(a.cityLights, b.cityLights, t),
        towerGlow = lerpF(a.towerGlow, b.towerGlow, t),
        sunDirX = sx / len,
        sunDirY = sy / len,
        sunDirZ = sz / len,
    )
}

// A slow dolly with a common horizon for the sky, waterfront and street planes.
internal fun tokyoCamera(w: Float, h: Float, tilt: Offset, phase: Float, walk: TokyoWalkBlend): Camera3D {
    val wide = smoothStep(0.72f, 1.6f, w / h)
    val drift = phase * (2f * PI.toFloat() / 30f)
    val height = 9f + walk.shibuya * 4.5f + walk.odaiba * 4f - walk.asakusa * 3.5f - walk.shinjuku * 2f
    val focal = min(w * 0.85f, h * 0.79f)
    return Camera3D(
        x = 3.8f * tilt.x + 1.6f * sin(drift),
        y = height + tilt.y * 0.86f + 0.18f * sin(drift * 2f),
        z = -18f + sin(phase * (2f * PI.toFloat() / 50f)) * 4f,
        sinYaw = 0f, cosYaw = 1f, sinPitch = 0f, cosPitch = 1f,
        focal = focal,
        halfW = w * (0.5f - wide * 0.12f) - tilt.x * h * 0.014f,
        horizonY = h * (lerpF(0.625f, 0.595f, wide) + tilt.y * 0.018f),
    )
}

internal fun drawTokyoCityscapeScene(
    scope: DrawScope,
    lighting: TokyoLightingState,
    phase: Float,
    spatialTilt: Offset,
    walkBlend: TokyoWalkBlend,
    drawFallbackSky: Boolean,
    scratch: TokyoRenderScratch,
) {
    val w = scope.size.width
    val h = scope.size.height
    if (w <= 1f || h <= 1f) return
    val cam = tokyoCamera(w, h, spatialTilt, phase, walkBlend)
    val wide = smoothStep(0.72f, 1.6f, w / h)
    if (drawFallbackSky) {
        scope.drawRect(Brush.verticalGradient(
            0f to lighting.zenithColor,
            cam.horizonY / h to lighting.horizonColor,
            1f to lighting.roadBaseColor,
        ))
    }
    drawSkyline(scope, cam, scratch, lighting, phase, drawFallbackSky)

    // Fade the assembled district as one layer. Per-window alpha during a
    // dissolve makes the backs of buildings show through their front faces.
    for (district in CITY_WALK_TOUR_ORDER) {
        val weight = walkBlend.weightOf(district)
        if (weight <= 0.001f) continue
        val canvas = scope.drawContext.canvas
        if (weight < 0.999f) {
            scratch.dissolve.alpha = weight
            canvas.saveLayer(Rect(Offset.Zero, scope.size), scratch.dissolve)
        }
        when (district) {
            TokyoSceneLandmark.ODAIBA_BAY -> drawOdaibaDistrict(scope, cam, scratch, lighting, phase, wide, 1f)
            TokyoSceneLandmark.SHIBUYA_CROSSING -> drawShibuyaDistrict(scope, cam, scratch, lighting, phase, wide, 1f)
            TokyoSceneLandmark.SHINJUKU_NEON -> drawShinjukuDistrict(scope, cam, scratch, lighting, phase, wide, 1f)
            TokyoSceneLandmark.TOKYO_TOWER -> drawTokyoTowerDistrict(scope, cam, scratch, lighting, phase, wide, 1f)
            TokyoSceneLandmark.ASAKUSA_LANTERN -> drawAsakusaDistrict(scope, cam, scratch, lighting, phase, wide, 1f)
            TokyoSceneLandmark.CITY_WALK -> Unit
        }
        if (weight < 0.999f) canvas.restore()
    }
    drawTokyoAtmosphereVeil(scope, lighting, cam.horizonY)
}

private fun drawSkyline(
    scope: DrawScope,
    cam: Camera3D,
    scratch: TokyoRenderScratch,
    lighting: TokyoLightingState,
    phase: Float,
    fallback: Boolean,
) {
    val glass = lerp(lighting.facadeSideDay, lighting.horizonColor, 0.34f)
    val edge = lerp(glass, lighting.sunGlowColor, 0.17f)
    val windows = lighting.windowWarmColor.copy(alpha = 0.55f * lighting.cityLights)
    val span = (scope.size.width / cam.focal * 10f).toInt().coerceIn(12, 50)
    for (i in -span..span) {
        val seed = (i * 73 + 4021) * (i * 17 + 99) and 255
        val x = i * 19f
        val z = 174f + seed % 27
        val hw = 4.5f + seed % 6
        val height = (12f + seed % 45) * if (abs(i) < 2) 0.53f else 1f
        if (!cam.projectPoint(x - hw, height, z, 0, scratch) ||
            !cam.projectPoint(x + hw, 0f, z, 1, scratch)) continue
        val left = scratch.sx[0]
        val right = scratch.sx[1]
        if (right < 0f || left > scope.size.width) continue
        val top = scratch.sy[0]
        val bottom = scratch.sy[1]
        val width = right - left
        scope.drawRect(glass, Offset(left, top), Size(width, bottom - top))
        scope.drawRect(edge, Offset(left, top), Size(width * 0.23f, bottom - top))
        if (seed % 3 == 0) {
            scope.drawRect(glass, Offset(left + width * 0.16f, top - width * 0.35f), Size(width * 0.64f, width * 0.36f))
            val pulse = 0.55f + 0.4f * sin(phase * PI.toFloat() + i)
            scope.drawCircle(Color(0xFFFF796E).copy(alpha = pulse * lighting.cityLights), width * 0.047f,
                Offset(left + width * 0.22f, top - width * 0.38f))
        }
        if (fallback || lighting.cityLights > 0.2f) {
            for (floor in 1..6) {
                if ((seed shr floor) and 1 == 0) continue
                val y = lerpF(top, bottom, floor / 7f)
                scope.drawLine(windows, Offset(left + width * 0.37f, y), Offset(right - width * 0.1f, y), width * 0.033f)
            }
        }
    }
}

private fun drawWalkingRoadBed(
    scope: DrawScope,
    cam: Camera3D,
    scratch: TokyoRenderScratch,
    lighting: TokyoLightingState,
    roadHalfW: Float,
    laneAccentColor: Color,
    phase: Float,
    blend: Float,
    pedestrianPromenade: Boolean = false,
) {
    if (blend <= 0.01f) return
    val horizon = cam.horizonY
    val ground = lighting.roadBaseColor
    val distance = cam.focal * cam.y / 200f
    val near = scope.size.height
    val top = horizon + distance
    scope.drawRect(
        Brush.verticalGradient(
            0f to lerp(ground, lighting.horizonColor, 0.60f),
            0.28f to lerp(ground, lighting.zenithColor, 0.28f),
            1f to lighting.inkOutlineColor,
            startY = top, endY = near,
        ),
        topLeft = Offset(0f, top), size = Size(scope.size.width, near - top), alpha = 0.76f,
    )
    // Long reflections widen towards the viewer, like light on wet paving.
    for (i in -4..4) {
        val tint = when (abs(i) % 3) {
            0 -> lighting.windowWarmColor
            1 -> laneAccentColor
            else -> lighting.billboardAccentB
        }
        val dx = (i * 0.24f - cam.x / 42f) * scope.size.minDimension
        val offset = dx * 0.33f
        val end = dx * 1.32f
        val rx = cam.focal * 0.11f
        val path = scratch.quadPath
        path.reset()
        path.moveTo(cam.halfW + offset, top)
        path.lineTo(cam.halfW + end + rx, near)
        path.lineTo(cam.halfW + end - rx, near)
        path.close()
        val alpha = (0.07f + lighting.cityLights * 0.22f) * (0.84f + 0.16f * sin(phase * 0.56f + i))
        val slope = (end - offset) / (near - top)
        val normal = Offset(rx, -rx * slope) / (1f + slope * slope)
        val origin = Offset(cam.halfW + offset, top)
        scope.drawPath(path, Brush.linearGradient(
            0f to tint.copy(alpha = 0f), 0.5f to tint.copy(alpha = alpha), 1f to tint.copy(alpha = 0f),
            start = origin - normal, end = origin + normal,
        ))
    }

    // Raised Japanese sidewalks with 3D vertical curb riser & tactile yellow Braille blocks
    val sidewalkCol = lerp(lighting.facadeSideDay, lighting.roadBaseColor, 0.38f).copy(alpha = 0.93f * blend)
    val curbRiserCol = lerp(lighting.celShadowColor, lighting.inkOutlineColor, 0.35f).copy(alpha = 0.94f * blend)
    val outerSpan = 160f
    drawGroundRect(scope, cam, scratch, -outerSpan, -roadHalfW, -14f, 185f, sidewalkCol, y = 0.22f)
    drawGroundRect(scope, cam, scratch, roadHalfW, outerSpan, -14f, 185f, sidewalkCol, y = 0.22f)

    val ink = lighting.inkOutlineColor.copy(alpha = 0.84f * blend)
    drawClippedQuad3D(scope, cam, scratch, -roadHalfW, 0f, -14f, -roadHalfW, 0.22f, -14f, -roadHalfW, 0.22f, 185f, -roadHalfW, 0f, 185f, curbRiserCol, ink, 1.15f)
    drawClippedQuad3D(scope, cam, scratch, roadHalfW, 0f, -14f, roadHalfW, 0.22f, -14f, roadHalfW, 0.22f, 185f, roadHalfW, 0f, 185f, curbRiserCol, ink, 1.15f)

    // Iconic Japanese yellow tactile paving strips along both sidewalks
    val tactileCol = lerp(Color(0xFFE5BA42), lighting.horizonColor, 0.16f + 0.36f * lighting.nightness)
        .copy(alpha = lerpF(0.65f, 0.88f, lighting.daylight) * blend)
    drawGroundRect(scope, cam, scratch, -roadHalfW - 1.55f, -roadHalfW - 0.95f, -10f, 155f, tactileCol, y = 0.24f)
    drawGroundRect(scope, cam, scratch, roadHalfW + 0.95f, roadHalfW + 1.55f, -10f, 155f, tactileCol, y = 0.24f)

    val strideSpacing = 20f
    if (!pedestrianPromenade) {
        // Center road dashed divider lines
        val laneDashCol = lerp(Color(0xFFD5DFED), lighting.horizonColor, 0.25f)
            .copy(alpha = lerpF(0.45f, 0.72f, lighting.daylight) * blend)
        for (slot in 0..8) {
            val z0 = slot * strideSpacing - 9f
            if (z0 < -10f || z0 > 165f) continue
            drawGroundRect(scope, cam, scratch, -0.22f, 0.22f, z0, z0 + 7.2f, laneDashCol, y = 0.05f)
        }
        if (lighting.cityLights > 0.12f) {
            for (lane in -1..1 step 2) {
                val light = if (lane < 0) Color(0xFFFF564F) else lighting.windowWarmColor
                for (car in 0..2) {
                    val t = (phase / 20f + car / 3f + lane * 0.083f + 1f) % 1f
                    val z = lerpF(-12f, 132f, if (lane < 0) t else 1f - t)
                    val fade = smoothStep(0f, 0.1f, t) * (1f - smoothStep(0.9f, 1f, t)) * lighting.cityLights
                    for (lamp in -1..1 step 2) {
                        val x = lane * roadHalfW * 0.45f + lamp * 0.87f
                        if (!cam.projectPoint(x, 0.78f, z, 0, scratch) ||
                            !cam.projectPoint(x, 0.78f, z - lane * 6f, 1, scratch)) continue
                        val start = Offset(scratch.sx[0], scratch.sy[0])
                        val end = Offset(scratch.sx[1], scratch.sy[1])
                        val width = cam.focal * 0.19f / scratch.sz[0]
                        scope.drawLine(light.copy(alpha = fade * 0.14f), start, end, width * 5f, StrokeCap.Round)
                        scope.drawLine(light.copy(alpha = fade * 0.72f), start, end, width, StrokeCap.Round)
                        scope.drawCircle(light.copy(alpha = fade), width, start)
                    }
                }
            }
        }
    }

    val curbGlow = laneAccentColor.copy(alpha = (0.20f + 0.42f * lighting.cityLights) * blend)
    for (slot in 0..7) {
        val z0 = slot * strideSpacing - 6f
        if (z0 < -8f || z0 > 155f) continue
        val z1 = z0 + 6.5f
        drawClippedQuad3D(scope, cam, scratch, -roadHalfW - 0.18f, 0.24f, z0, -roadHalfW, 0.24f, z0, -roadHalfW, 0.24f, z1, -roadHalfW - 0.18f, 0.24f, z1, curbGlow)
        drawClippedQuad3D(scope, cam, scratch, roadHalfW, 0.24f, z0, roadHalfW + 0.18f, 0.24f, z0, roadHalfW + 0.18f, 0.24f, z1, roadHalfW, 0.24f, z1, curbGlow)
    }
}

private fun drawShibuyaDistrict(
    scope: DrawScope,
    cam: Camera3D,
    scratch: TokyoRenderScratch,
    lighting: TokyoLightingState,
    phase: Float,
    landscapeMix: Float,
    blend: Float,
) {
    drawWalkingRoadBed(scope, cam, scratch, lighting, roadHalfW = 19f, laneAccentColor = lighting.billboardAccentA, phase = phase, blend = blend, pedestrianPromenade = true)

    // Elevated Yamanote viaduct + animated commuter train across Shibuya!
    drawElevatedTrainViaduct(scope, cam, scratch, lighting, zBridge = 76f, deckY = 22f, phase = phase, blend = blend)

    // 4-way Shibuya Scramble Zebra crosswalks
    val stripeColor = lerp(Color(0xFFC8D2E0), Color(0xFFF3F7FC), lighting.daylight * 0.5f + 0.28f)
        .copy(alpha = lerpF(0.32f, 0.62f, lighting.daylight) * blend)
    for (step in -9..9) {
        val x = step * 1.98f
        drawGroundRect(scope, cam, scratch, x - 0.54f, x + 0.54f, -9f, -4.5f, stripeColor, y = 0.06f)
        drawGroundRect(scope, cam, scratch, x - 0.54f, x + 0.54f, 26f, 31f, stripeColor, y = 0.06f)
        if (abs(step) == 1) continue
        drawDiagonalStripe(scope, cam, scratch, x, 11f + x * 0.72f, 1.9f, 1.12f, -1.39f, stripeColor)
        if (step != 0) drawDiagonalStripe(scope, cam, scratch, x, 11f - x * 0.72f, 1.9f, 1.12f, 1.39f, stripeColor)
    }

    val blockSpacing = 36f
    for (slot in 4 downTo 0) {
        val zCenter = 21f + slot * blockSpacing
        if (zCenter < -10f || zCenter > 175f) continue

        // Secondary background urban block tier so wide landscape (16:9 / 19.5:9) is richly populated
        if (landscapeMix > 0.04f) {
            drawCelBuildingPair(
                scope = scope, cam = cam, scratch = scratch, lighting = lighting,
                xInner = 54f, width = 28f, depth = 24f, zCenter = zCenter + 8f,
                leftHeight = 64f + ((slot + 1) % 3) * 14f,
                rightHeight = 68f + (slot % 3) * 12f,
                style = TokyoBuildingStyle.GLASS_TOWER,
                hasMegaScreen = false, hasBalconies = false, phase = phase,
                blend = blend * (0.65f + 0.30f * landscapeMix),
                seed = 700 + slot * 17,
            )
        }

        drawCelBuildingPair(
            scope = scope,
            cam = cam,
            scratch = scratch,
            lighting = lighting,
            xInner = 20.5f,
            width = 24f,
            depth = 22f,
            zCenter = zCenter,
            leftHeight = if (slot == 0) 38f else 51f + (slot % 2) * 19f,
            rightHeight = if (slot == 0) 47f else 45f + ((slot + 1) % 3) * 14f,
            style = TokyoBuildingStyle.GLASS_TOWER,
            hasMegaScreen = slot < 2,
            hasBalconies = false,
            phase = phase,
            blend = blend,
            seed = 50 + slot * 13,
        )

        // Roadside street trees & glowing Japanese vending machines on sidewalks
        if (slot % 2 == 0) {
            drawStreetTree3D(scope, cam, scratch, -17.6f, zCenter - 11f, 9.2f, lighting, phase, blend, slot * 5)
            drawStreetTree3D(scope, cam, scratch, 17.6f, zCenter + 11f, 9.2f, lighting, phase, blend, slot * 5 + 1)
        } else {
            drawVendingMachine3D(scope, cam, scratch, -19.2f, zCenter - 11f, facingSign = 1f, lighting = lighting, blend = blend, seed = slot)
            drawVendingMachine3D(scope, cam, scratch, 19.2f, zCenter + 11f, facingSign = -1f, lighting = lighting, blend = blend, seed = slot + 1)
        }
    }
}

private fun drawShinjukuDistrict(
    scope: DrawScope,
    cam: Camera3D,
    scratch: TokyoRenderScratch,
    lighting: TokyoLightingState,
    phase: Float,
    landscapeMix: Float,
    blend: Float,
) {
    drawWalkingRoadBed(scope, cam, scratch, lighting, roadHalfW = 11.5f, laneAccentColor = lighting.billboardAccentB, phase = phase, blend = blend)

    // Soft pastel anime rain-mirror sheen across central Kabukicho street
    if (lighting.cityLights > 0.1f &&
        cam.projectPoint(-8.5f, 0.06f, 8f, 0, scratch) &&
        cam.projectPoint(8.5f, 0.06f, 8f, 1, scratch) &&
        cam.projectPoint(8.5f, 0.06f, 125f, 2, scratch) &&
        cam.projectPoint(-8.5f, 0.06f, 125f, 3, scratch)
    ) {
        fillQuad(
            scope, scratch, 0, 1, 2, 3,
            Brush.horizontalGradient(
                0.0f to lighting.billboardAccentB.copy(alpha = 0.22f * lighting.cityLights * blend),
                0.5f to lighting.billboardAccentA.copy(alpha = 0.16f * lighting.cityLights * blend),
                1.0f to Color(0xFFFFB25C).copy(alpha = 0.18f * lighting.cityLights * blend),
                startX = scratch.sx[0].coerceAtMost(scratch.sx[1]),
                endX = scratch.sx[0].coerceAtLeast(scratch.sx[1]),
            ),
        )
    }

    // Iconic crimson Kabukicho Ichibangai Entrance Archway spanning overhead (`z = 54m`)
    drawKabukichoGateArch(scope, cam, scratch, zGate = 54f, halfSpan = 11.5f, lighting = lighting, blend = blend)

    // Dense cel-shaded zakkyo buildings, flanking skyline in landscape, bracket signs & catenary wires!
    val spacing = 22f
    var prevPoleZ: Float? = null
    for (slot in 6 downTo 0) {
        val zCenter = 10f + slot * spacing
        if (zCenter < -8f || zCenter > 160f) continue

        if (landscapeMix > 0.04f) {
            drawCelBuildingPair(
                scope = scope, cam = cam, scratch = scratch, lighting = lighting,
                xInner = 34f, width = 24f, depth = 20f, zCenter = zCenter + 4f,
                leftHeight = 56f + (slot % 3) * 12f,
                rightHeight = 60f + ((slot + 1) % 3) * 14f,
                style = TokyoBuildingStyle.GLASS_TOWER,
                hasMegaScreen = false, hasBalconies = false, phase = phase,
                blend = blend * (0.68f + 0.26f * landscapeMix),
                seed = 820 + slot * 13,
            )
        }

        drawCelBuildingPair(
            scope = scope,
            cam = cam,
            scratch = scratch,
            lighting = lighting,
            xInner = 12.2f,
            width = 18f,
            depth = 15f,
            zCenter = zCenter,
            leftHeight = 26f + (slot % 3) * 12f,
            rightHeight = 27f + ((slot + 1) % 3) * 9f,
            style = TokyoBuildingStyle.ZAKKYO_COMMERCIAL,
            hasMegaScreen = false,
            hasBalconies = true,
            phase = phase,
            blend = blend,
            seed = 120 + slot * 19,
        )
        drawVerticalBracketSign3D(scope, cam, scratch, -12.0f, 3.3f, zCenter - 2.5f, 8.5f, 25.5f, -1, lighting, phase, blend, slot * 7)
        drawVerticalBracketSign3D(scope, cam, scratch, 12.0f, 3.3f, zCenter + 2.5f, 10f, 28.5f, 1, lighting, phase, blend, slot * 11 + 3)
        if (slot % 2 == 1) {
            drawVendingMachine3D(scope, cam, scratch, -11.6f, zCenter + 6.5f, facingSign = 1f, lighting = lighting, blend = blend, seed = slot + 2)
        }

        drawUtilityPole3D(scope, cam, scratch, -10.8f, zCenter, 19f, lighting, blend)
        drawUtilityPole3D(scope, cam, scratch, 10.8f, zCenter + 4f, 19f, lighting, blend)
        if (slot % 2 == 0) {
            drawCatenaryWireSpan(scope, cam, scratch, -10.8f, 17.8f, zCenter, 10.8f, 17.8f, zCenter + 4f, 1.4f, lighting.inkOutlineColor.copy(alpha = 0.68f * blend), 1.0f)
        }
        prevPoleZ?.let { pz ->
            drawCatenaryWireSpan(scope, cam, scratch, -10.8f, 17.5f, pz, -10.8f, 17.5f, zCenter, 1.2f, lighting.inkOutlineColor.copy(alpha = 0.68f * blend), 1.0f)
            drawCatenaryWireSpan(scope, cam, scratch, 10.8f, 17.5f, pz + 4f, 10.8f, 17.5f, zCenter + 4f, 1.2f, lighting.inkOutlineColor.copy(alpha = 0.68f * blend), 1.0f)
        }
        prevPoleZ = zCenter
    }
}

private fun drawKabukichoGateArch(
    scope: DrawScope,
    cam: Camera3D,
    scratch: TokyoRenderScratch,
    zGate: Float,
    halfSpan: Float,
    lighting: TokyoLightingState,
    blend: Float,
) {
    val ow = (26f / (zGate - cam.z).coerceAtLeast(16f)).coerceIn(1.1f, 2.0f)
    val archRed = lerp(Color(0xFFD63838), Color(0xFFFF4A4A), 0.35f + 0.55f * lighting.cityLights)
    for (side in listOf(-1f, 1f)) {
        val xCol = side * halfSpan
        drawCelBox3D(scope, cam, scratch, lighting, xCol - 0.65f, xCol + 0.65f, 0f, 12.8f, zGate - 0.6f, zGate + 0.6f, archRed, 0.08f, ow, blend)
    }
    drawCelBox3D(scope, cam, scratch, lighting, -halfSpan - 0.9f, halfSpan + 0.9f, 11.4f, 15.2f, zGate - 0.7f, zGate + 0.7f, archRed, 0.08f, ow, blend)
    if (cam.projectPoint(-halfSpan * 0.62f, 13.3f, zGate - 0.72f, 0, scratch) &&
        cam.projectPoint(halfSpan * 0.62f, 13.3f, zGate - 0.72f, 1, scratch)
    ) {
        scope.drawLine(
            color = Color(0xFFFFF2DF).copy(alpha = (0.48f + 0.48f * lighting.cityLights) * blend),
            start = Offset(scratch.sx[0], scratch.sy[0]),
            end = Offset(scratch.sx[1], scratch.sy[1]),
            strokeWidth = (ow * 2.2f).coerceAtLeast(2.0f),
            cap = StrokeCap.Round,
        )
    }
}

private fun drawTokyoTowerDistrict(
    scope: DrawScope,
    cam: Camera3D,
    scratch: TokyoRenderScratch,
    lighting: TokyoLightingState,
    phase: Float,
    landscapeMix: Float,
    blend: Float,
) {
    drawWalkingRoadBed(scope, cam, scratch, lighting, roadHalfW = 16f, laneAccentColor = lighting.towerGlowColor, phase = phase, blend = blend)

    val spacing = 24f
    for (slot in 5 downTo 0) {
        val zPos = 14f + slot * spacing
        if (zPos < -8f || zPos > 145f) continue

        if (landscapeMix > 0.04f) {
            drawCelBuildingPair(
                scope = scope, cam = cam, scratch = scratch, lighting = lighting,
                xInner = 48f, width = 26f, depth = 20f, zCenter = zPos + 5f,
                leftHeight = 52f + (slot % 2) * 14f,
                rightHeight = 56f + ((slot + 1) % 3) * 12f,
                style = TokyoBuildingStyle.GLASS_TOWER,
                hasMegaScreen = false, hasBalconies = false, phase = phase,
                blend = blend * (0.65f + 0.30f * landscapeMix),
                seed = 900 + slot * 11,
            )
        }

        drawCelBuildingPair(
            scope = scope,
            cam = cam,
            scratch = scratch,
            lighting = lighting,
            xInner = 30f,
            width = 22f,
            depth = 18f,
            zCenter = zPos,
            leftHeight = 20f + (slot % 3) * 11f,
            rightHeight = 17f + ((slot + 1) % 3) * 9f,
            style = TokyoBuildingStyle.ZAKKYO_COMMERCIAL,
            hasMegaScreen = false,
            hasBalconies = true,
            phase = phase,
            blend = blend * 0.94f,
            seed = 210 + slot * 17,
        )

        // Roadside trees & streetlamps
        drawStreetTree3D(scope, cam, scratch, -18.5f, zPos - 7f, 8.8f, lighting, phase, blend, slot * 7)
        drawStreetTree3D(scope, cam, scratch, 18.5f, zPos + 7f, 8.8f, lighting, phase, blend, slot * 7 + 1)
        for (sideX in listOf(-15.2f, 15.2f)) {
            if (cam.projectPoint(sideX, 0f, zPos, 0, scratch) &&
                cam.projectPoint(sideX, 8.6f, zPos, 1, scratch)
            ) {
                scope.drawLine(lighting.inkOutlineColor.copy(alpha = 0.85f * blend), Offset(scratch.sx[0], scratch.sy[0]), Offset(scratch.sx[1], scratch.sy[1]), 2.0f)
                scope.drawCircle(
                    brush = Brush.radialGradient(
                        listOf(lighting.towerGlowColor.copy(alpha = (0.36f + 0.54f * lighting.cityLights) * blend), Color.Transparent),
                        center = Offset(scratch.sx[1], scratch.sy[1]),
                        radius = 12f,
                    ),
                    radius = 12f,
                    center = Offset(scratch.sx[1], scratch.sy[1]),
                )
            }
        }
    }

    val towerZ = cam.focal * 159f / (cam.horizonY - scope.size.height * 0.135f) - 18f
    drawTokyoTowerStructure(scope, cam, scratch, lighting, towerX = 8f, towerZ = towerZ, totalHeight = 126f, phase = phase, blend = blend)
}

private fun drawAsakusaDistrict(
    scope: DrawScope,
    cam: Camera3D,
    scratch: TokyoRenderScratch,
    lighting: TokyoLightingState,
    phase: Float,
    landscapeMix: Float,
    blend: Float,
) {
    drawWalkingRoadBed(scope, cam, scratch, lighting, roadHalfW = 13f, laneAccentColor = Color(0xFFFF724A), phase = phase, blend = blend, pedestrianPromenade = true)

    // Stone Nakamise flagstones (石畳) pattern down center approach
    val stoneCol = lerp(Color(0xFF9EA6B8), lighting.celShadowColor, 0.28f + 0.48f * lighting.nightness)
        .copy(alpha = lerpF(0.45f, 0.72f, lighting.daylight) * blend)
    for (i in 0..23) {
        val fz = i * 3.5f - 14f
        drawGroundRect(scope, cam, scratch, -13f, 13f, fz, fz + 0.07f, stoneCol, y = 0.05f)
    }
    for (i in -3..3) {
        val x = i * 3.5f
        drawGroundRect(scope, cam, scratch, x, x + 0.06f, -14f, 70f, stoneCol, y = 0.05f)
    }

    // Distant Tokyo Skytree truss spire rendered with clean cel contour
    if (cam.projectPoint(32f, 0f, 230f, 0, scratch) &&
        cam.projectPoint(32f, 155f, 230f, 1, scratch)
    ) {
        val skyColor = lerp(Color(0xFF7D97B8), Color(0xFF4CD8FF), lighting.cityLights * 0.6f).copy(alpha = 0.66f * blend)
        scope.drawLine(lighting.inkOutlineColor.copy(alpha = 0.58f * blend), Offset(scratch.sx[0], scratch.sy[0]), Offset(scratch.sx[1], scratch.sy[1]), 4.6f, StrokeCap.Round)
        scope.drawLine(skyColor, Offset(scratch.sx[0], scratch.sy[0]), Offset(scratch.sx[1], scratch.sy[1]), 2.8f, StrokeCap.Round)
    }

    val archSpacing = 24f
    for (slot in 5 downTo 0) {
        val zArch = 10f + slot * archSpacing
        if (zArch < -8f || zArch > 155f) continue

        if (landscapeMix > 0.04f) {
            drawCelBuildingPair(
                scope = scope, cam = cam, scratch = scratch, lighting = lighting,
                xInner = 38f, width = 22f, depth = 18f, zCenter = zArch + 6f,
                leftHeight = 36f + (slot % 3) * 10f,
                rightHeight = 40f + ((slot + 1) % 3) * 10f,
                style = TokyoBuildingStyle.ZAKKYO_COMMERCIAL,
                hasMegaScreen = false, hasBalconies = false, phase = phase,
                blend = blend * (0.62f + 0.30f * landscapeMix),
                seed = 640 + slot * 19,
            )
        }

        // Authentic sloped Kawara-roof Machiya souvenir stalls flanking Nakamise-dori
        drawCelBuildingPair(
            scope = scope,
            cam = cam,
            scratch = scratch,
            lighting = lighting,
            xInner = 16f,
            width = 18f,
            depth = 18f,
            zCenter = zArch,
            leftHeight = 11.5f,
            rightHeight = 11.5f,
            style = TokyoBuildingStyle.MACHIYA_TRADITIONAL,
            hasMegaScreen = false,
            hasBalconies = false,
            phase = phase,
            blend = blend * 0.94f,
            seed = 310 + slot,
        )

        if (slot != 0) continue
        val sway = sin(phase * 1.2f) * 0.18f
        drawKawaraArchGate3D(
            scope = scope,
            cam = cam,
            scratch = scratch,
            z = zArch + 7f,
            halfSpan = 11.4f,
            pillarHeight = 20f,
            lighting = lighting,
            swayOffset = sway,
            blend = blend,
            isMainKaminarimon = true,
        )
    }
}

private fun drawOdaibaDistrict(
    scope: DrawScope,
    cam: Camera3D,
    scratch: TokyoRenderScratch,
    lighting: TokyoLightingState,
    phase: Float,
    landscapeMix: Float,
    blend: Float,
) {
    val waterline = cam.horizonY + cam.focal * cam.y / 196f
    val waterDepth = scope.size.height - waterline
    val surface = lerp(lighting.zenithColor, lighting.roadBaseColor, 0.5f)
    scope.drawRect(
        Brush.verticalGradient(
            listOf(lighting.horizonColor.copy(alpha = 0.18f), surface.copy(alpha = 0.66f)),
            startY = waterline, endY = scope.size.height,
        ),
        topLeft = Offset(0f, waterline), size = Size(scope.size.width, waterDepth),
    )
    // Short broken streaks line up with the two bridge towers and the wheel.
    val wheelX = 66f + 9f * landscapeMix
    for (i in -3..3) {
        val x = when (i) {
            -2 -> -38f
            2 -> 38f
            3 -> wheelX
            else -> i * 21f
        }
        val z = if (i == 3) 172f else 136f
        if (!cam.projectPoint(x, 0f, z, 0, scratch)) continue
        val center = scratch.sx[0]
        val tint = when (i) {
            3 -> lighting.billboardAccentB
            -2, 2 -> lighting.windowWarmColor
            else -> lighting.windowCoolColor
        }
        for (r in 0..34) {
            val depth = (r + 0.5f) / 35f
            val wave = sin(r * 37.1f + phase * 1.12f + i * 12.4f)
            val half = (0.005f + 0.021f * depth) * cam.focal * (1.42f + wave)
            val dx = cam.focal * (0.012f + 0.04f * depth) * sin(r * 11f + i * 7f + phase * 0.75f)
            val y = waterline + (depth + wave * 0.008f) * waterDepth
            val alpha = (0.14f + 0.46f * lighting.cityLights) * (1f - depth) * (0.65f + 0.35f * wave)
            scope.drawLine(tint.copy(alpha = alpha), Offset(center + dx - half, y), Offset(center + dx + half, y),
                waterDepth * (0.002f + 0.008f * depth), StrokeCap.Round)
        }
    }

    // Waterfront offices on the far bank.
    drawCelBuilding3D(
        scope, cam, scratch, lighting, -78f, 168f, 30f, 24f, 64f,
        isRightWall = true, style = TokyoBuildingStyle.GLASS_TOWER,
        hasMegaScreen = true, hasBalconies = false, phase = phase, blend = blend * 0.88f, seed = 512,
    )

    // 2. Iconic Rainbow Bridge with double-tier H-frame cel pylons & suspension cables
    val bz = 136f
    val deckY = 18f
    val pylonH = 54f
    val towerCol = lerp(Color(0xFFE6EEF8), Color(0xFF94A5C4), lighting.nightness * 0.55f).copy(alpha = 0.96f * blend)
    val bridgeLight = lerp(Color(0xFFFFDEA8), lighting.billboardAccentA, lighting.nightness * 0.5f).copy(alpha = (0.48f + 0.48f * lighting.cityLights) * blend)

    for (px in listOf(-38f, 38f)) {
        for (legOff in listOf(-2.4f, 2.4f)) {
            drawCelBox3D(scope, cam, scratch, lighting, px + legOff - 0.8f, px + legOff + 0.8f, 0f, pylonH, bz - 0.8f, bz + 0.8f, towerCol, 0.22f, 1.1f, blend)
        }
        if (cam.projectPoint(px - 2.4f, pylonH - 8f, bz, 4, scratch) &&
            cam.projectPoint(px + 2.4f, pylonH - 8f, bz, 5, scratch) &&
            cam.projectPoint(px - 2.4f, deckY + 12f, bz, 6, scratch) &&
            cam.projectPoint(px + 2.4f, deckY + 12f, bz, 7, scratch)
        ) {
            scope.drawLine(towerCol, Offset(scratch.sx[4], scratch.sy[4]), Offset(scratch.sx[5], scratch.sy[5]), 3.0f)
            scope.drawLine(towerCol, Offset(scratch.sx[6], scratch.sy[6]), Offset(scratch.sx[7], scratch.sy[7]), 2.6f)
        }
    }

    drawCelBox3D(scope, cam, scratch, lighting, -125f, 125f, deckY, deckY + 3.0f, bz - 1.2f, bz + 1.2f, towerCol, 0.22f, 1.1f, blend)
    if (cam.projectPoint(-125f, deckY + 3.0f, bz - 1.2f, 0, scratch) &&
        cam.projectPoint(125f, deckY + 3.0f, bz - 1.2f, 1, scratch)
    ) {
        scope.drawLine(bridgeLight, Offset(scratch.sx[0], scratch.sy[0]), Offset(scratch.sx[1], scratch.sy[1]), 2.4f)
    }

    val cableSegments = 14
    for (seg in 0 until cableSegments) {
        val u0 = seg / cableSegments.toFloat()
        val u1 = (seg + 1) / cableSegments.toFloat()
        val x0 = lerpF(-38f, 38f, u0)
        val x1 = lerpF(-38f, 38f, u1)
        val sag0 = 4f * u0 * (1f - u0)
        val sag1 = 4f * u1 * (1f - u1)
        val y0 = lerpF(pylonH, deckY + 5f, sag0)
        val y1 = lerpF(pylonH, deckY + 5f, sag1)
        if (cam.projectPoint(x0, y0, bz, 4, scratch) &&
            cam.projectPoint(x1, y1, bz, 5, scratch) &&
            cam.projectPoint(x0, deckY + 3.0f, bz, 6, scratch)
        ) {
            scope.drawLine(bridgeLight, Offset(scratch.sx[4], scratch.sy[4]), Offset(scratch.sx[5], scratch.sy[5]), 2.2f)
            if (seg > 0) {
                scope.drawLine(towerCol.copy(alpha = 0.56f * blend), Offset(scratch.sx[4], scratch.sy[4]), Offset(scratch.sx[6], scratch.sy[6]), 1.0f)
            }
        }
    }

    for (anchor in listOf(Pair(-38f, -110f), Pair(38f, 110f))) {
        if (cam.projectPoint(anchor.first, pylonH, bz, 4, scratch) &&
            cam.projectPoint(anchor.second, deckY + 3f, bz, 5, scratch)
        ) {
            scope.drawLine(bridgeLight, Offset(scratch.sx[4], scratch.sy[4]), Offset(scratch.sx[5], scratch.sy[5]), 1.9f)
        }
    }

    // 3. Detailed spoked Daikanransha Ferris Wheel with rotating passenger cabins
    drawSpokedFerrisWheel3D(
        scope = scope,
        cam = cam,
        scratch = scratch,
        wx = wheelX,
        wy = 42f,
        wz = 172f,
        radiusWorld = 24f,
        phase = phase,
        lighting = lighting,
        blend = blend,
    )
}

private fun drawCelBuildingPair(
    scope: DrawScope,
    cam: Camera3D,
    scratch: TokyoRenderScratch,
    lighting: TokyoLightingState,
    xInner: Float,
    width: Float,
    depth: Float,
    zCenter: Float,
    leftHeight: Float,
    rightHeight: Float,
    style: TokyoBuildingStyle,
    hasMegaScreen: Boolean,
    hasBalconies: Boolean,
    phase: Float,
    blend: Float,
    seed: Int,
) {
    drawCelBuilding3D(scope, cam, scratch, lighting, -(xInner + width * 0.5f), zCenter, width, depth, leftHeight, isRightWall = true, style = style, hasMegaScreen = hasMegaScreen, hasBalconies = hasBalconies, phase = phase, blend = blend, seed = seed)
    drawCelBuilding3D(scope, cam, scratch, lighting, (xInner + width * 0.5f), zCenter, width, depth, rightHeight, isRightWall = false, style = style, hasMegaScreen = hasMegaScreen, hasBalconies = hasBalconies, phase = phase, blend = blend, seed = seed + 7)
}

private fun drawTokyoTowerStructure(
    scope: DrawScope,
    cam: Camera3D,
    scratch: TokyoRenderScratch,
    lighting: TokyoLightingState,
    towerX: Float,
    towerZ: Float,
    totalHeight: Float,
    phase: Float,
    blend: Float,
) {
    val tiers = 14
    val unit = cam.focal / (towerZ - cam.z) * 0.42f
    fun towerHalfWidth(y: Float): Float {
        val hNorm = y.coerceIn(0f, totalHeight)
        return 19.5f * exp(-hNorm * 0.032f) + 1.25f
    }

    if (lighting.towerGlow > 0.08f && cam.projectPoint(towerX, totalHeight * 0.54f, towerZ, 0, scratch)) {
        val center = Offset(scratch.sx[0], scratch.sy[0])
        val haloRadius = scope.size.minDimension * 0.38f
        scope.drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(lighting.towerGlowColor.copy(alpha = 0.28f * lighting.towerGlow * blend), Color.Transparent),
                center = center,
                radius = haloRadius,
            ),
            radius = haloRadius,
            center = center,
        )
    }

    val inkCol = lighting.inkOutlineColor.copy(alpha = 0.80f * blend)

    for (tier in 0 until tiers) {
        val y0 = totalHeight * (tier.toFloat() / tiers)
        val y1 = totalHeight * ((tier + 1).toFloat() / tiers)
        val w0 = towerHalfWidth(y0)
        val w1 = towerHalfWidth(y1)
        val dayMetal = if (tier >= 7 && tier % 3 == 1) lighting.towerWhiteColor else lighting.towerOrangeColor
        val litMetal = lerp(dayMetal, lighting.towerGlowColor, lighting.towerGlow * 0.72f)
        val backStrut = litMetal.copy(alpha = 0.56f * blend)
        val frontStrut = litMetal.copy(alpha = 0.96f * blend)

        val projected = cam.projectPoint(towerX - w0, y0, towerZ - w0, 0, scratch) &&
            cam.projectPoint(towerX + w0, y0, towerZ - w0, 1, scratch) &&
            cam.projectPoint(towerX + w0, y0, towerZ + w0, 2, scratch) &&
            cam.projectPoint(towerX - w0, y0, towerZ + w0, 3, scratch) &&
            cam.projectPoint(towerX - w1, y1, towerZ - w1, 4, scratch) &&
            cam.projectPoint(towerX + w1, y1, towerZ - w1, 5, scratch) &&
            cam.projectPoint(towerX + w1, y1, towerZ + w1, 6, scratch) &&
            cam.projectPoint(towerX - w1, y1, towerZ + w1, 7, scratch)
        if (!projected) continue

        val legWidth = unit * lerpF(4.2f, 1.6f, tier / tiers.toFloat())
        val braceWidth = legWidth * 0.45f

        drawTowerEdge(scope, scratch, 3, 7, backStrut, legWidth * 0.85f)
        drawTowerEdge(scope, scratch, 2, 6, backStrut, legWidth * 0.85f)
        drawTowerEdge(scope, scratch, 3, 6, backStrut, braceWidth * 0.8f)
        drawTowerEdge(scope, scratch, 2, 7, backStrut, braceWidth * 0.8f)

        drawTowerEdge(scope, scratch, 0, 4, inkCol, legWidth + unit)
        drawTowerEdge(scope, scratch, 1, 5, inkCol, legWidth + unit)
        drawTowerEdge(scope, scratch, 0, 4, frontStrut, legWidth)
        drawTowerEdge(scope, scratch, 1, 5, frontStrut, legWidth)
        drawTowerEdge(scope, scratch, 0, 5, frontStrut, braceWidth)
        drawTowerEdge(scope, scratch, 1, 4, frontStrut, braceWidth)
        drawTowerEdge(scope, scratch, 4, 5, frontStrut, braceWidth * 1.15f)
    }

    drawTowerDeck(scope, cam, scratch, towerX, towerZ, totalHeight * 0.54f, 7.8f, 6.8f, lighting, blend)
    drawTowerDeck(scope, cam, scratch, towerX, towerZ, totalHeight * 0.85f, 4.4f, 4.8f, lighting, blend)

    if (cam.projectPoint(towerX, totalHeight, towerZ, 0, scratch) &&
        cam.projectPoint(towerX, totalHeight + 22f, towerZ, 1, scratch) &&
        cam.projectPoint(towerX, totalHeight + 42f, towerZ, 2, scratch)
    ) {
        val spireLower = lerp(lighting.towerOrangeColor, lighting.towerGlowColor, lighting.towerGlow * 0.7f).copy(alpha = 0.96f * blend)
        val spireUpper = lerp(lighting.towerWhiteColor, Color.White, lighting.towerGlow * 0.4f).copy(alpha = 0.94f * blend)
        scope.drawLine(inkCol, Offset(scratch.sx[0], scratch.sy[0]), Offset(scratch.sx[2], scratch.sy[2]), unit * 3.6f, StrokeCap.Round)
        scope.drawLine(spireLower, Offset(scratch.sx[0], scratch.sy[0]), Offset(scratch.sx[1], scratch.sy[1]), unit * 2.2f, StrokeCap.Round)
        scope.drawLine(spireUpper, Offset(scratch.sx[1], scratch.sy[1]), Offset(scratch.sx[2], scratch.sy[2]), unit * 1.6f, StrokeCap.Round)

        val beaconPulse = (0.35f + 0.65f * sin(phase * PI.toFloat() * 2.4f)).coerceIn(0f, 1f)
        val tip = Offset(scratch.sx[2], scratch.sy[2])
        scope.drawCircle(Color(0xFFFF4646).copy(alpha = beaconPulse * 0.45f * blend), 5f * unit, tip)
        scope.drawCircle(Color(0xFFFFD8C4).copy(alpha = (0.45f + 0.55f * beaconPulse) * blend), 1.9f * unit, tip)
    }
}

private fun drawTowerDeck(
    scope: DrawScope,
    cam: Camera3D,
    scratch: TokyoRenderScratch,
    tx: Float,
    tz: Float,
    deckY: Float,
    halfW: Float,
    deckH: Float,
    lighting: TokyoLightingState,
    blend: Float,
) {
    val hw = halfW
    val deckBody = lerp(lighting.towerWhiteColor, lighting.towerGlowColor, lighting.towerGlow * 0.45f)
    drawCelBox3D(scope, cam, scratch, lighting, tx - hw, tx + hw, deckY, deckY + deckH, tz - hw, tz + hw, deckBody, 0.16f, 1.2f, blend)

    val winY0 = deckY + deckH * 0.34f
    val winY1 = deckY + deckH * 0.72f
    val windowTint = lerp(Color(0xFF2B4D70), Color(0xFFFFDFA6), lighting.towerGlow * 0.85f).copy(alpha = 0.94f * blend)
    drawClippedQuad3D(scope, cam, scratch, tx - hw * 0.9f, winY0, tz - hw - 0.04f, tx + hw * 0.9f, winY0, tz - hw - 0.04f, tx + hw * 0.9f, winY1, tz - hw - 0.04f, tx - hw * 0.9f, winY1, tz - hw - 0.04f, windowTint)
}

private fun drawTowerEdge(
    scope: DrawScope,
    scratch: TokyoRenderScratch,
    i0: Int,
    i1: Int,
    color: Color,
    strokeWidth: Float,
) {
    scope.drawLine(
        color = color,
        start = Offset(scratch.sx[i0], scratch.sy[i0]),
        end = Offset(scratch.sx[i1], scratch.sy[i1]),
        strokeWidth = strokeWidth,
        cap = StrokeCap.Round,
    )
}

private fun drawGroundRect(
    scope: DrawScope,
    cam: Camera3D,
    scratch: TokyoRenderScratch,
    x0: Float,
    x1: Float,
    z0: Float,
    z1: Float,
    color: Color,
    y: Float = 0.04f,
) {
    drawClippedQuad3D(
        scope, cam, scratch,
        x0, y, z0,
        x1, y, z0,
        x1, y, z1,
        x0, y, z1,
        color,
    )
}

private fun drawDiagonalStripe(
    scope: DrawScope,
    cam: Camera3D,
    scratch: TokyoRenderScratch,
    cx: Float,
    cz: Float,
    halfLen: Float,
    halfWid: Float,
    slope: Float,
    color: Color,
) {
    val dx = halfLen
    val dz = halfLen * slope
    val nx = -slope * halfWid * 0.7f
    val nz = halfWid * 0.7f
    drawClippedQuad3D(
        scope, cam, scratch,
        cx - dx - nx, 0.06f, cz - dz - nz,
        cx + dx - nx, 0.06f, cz + dz - nz,
        cx + dx + nx, 0.06f, cz + dz + nz,
        cx - dx + nx, 0.06f, cz - dz + nz,
        color,
    )
}

private fun drawTokyoAtmosphereVeil(scope: DrawScope, lighting: TokyoLightingState, horizon: Float) {
    val line = horizon / scope.size.height
    val ink = Color(0xFF08101F)
    val daylight = lighting.daylight
    scope.drawRect(Brush.verticalGradient(
        0f to ink.copy(alpha = 0.38f + 0.12f * daylight),
        0.32f to ink.copy(alpha = 0.24f + 0.19f * daylight),
        line - 0.11f to ink.copy(alpha = 0.12f + 0.10f * daylight),
        line to lighting.horizonColor.copy(alpha = 0.13f),
        line + 0.12f to ink.copy(alpha = 0.19f + 0.12f * daylight),
        1f to ink.copy(alpha = 0.58f),
    ))
    val wide = smoothStep(0.72f, 1.6f, scope.size.width / scope.size.height)
    scope.drawRect(Brush.horizontalGradient(
        0f to ink.copy(alpha = 0.24f),
        0.43f to ink.copy(alpha = 0.12f),
        1f to ink.copy(alpha = 0.12f + wide * 0.34f),
    ))
}
