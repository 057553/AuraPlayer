// SPDX-License-Identifier: AGPL-3.0-or-later
package btm.m.auraplayer.ui.player

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

internal class TokyoRenderScratch {
    val dissolve = Paint()
    val glassPaths = Array(4) { Path() }
    val sx = FloatArray(32)
    val sy = FloatArray(32)
    val sz = FloatArray(32)

    // Pre-allocated camera-space & near-plane clipping buffers (zero per-frame GC churn).
    val inX = FloatArray(8)
    val inY = FloatArray(8)
    val inZ = FloatArray(8)
    val outX = FloatArray(12)
    val outY = FloatArray(12)
    val outZ = FloatArray(12)
    val polySx = FloatArray(12)
    val polySy = FloatArray(12)

    val quadPath = Path()
    val strokePath = Path()
}

internal data class Camera3D(
    val x: Float,
    val y: Float,
    val z: Float,
    val sinYaw: Float,
    val cosYaw: Float,
    val sinPitch: Float,
    val cosPitch: Float,
    val focal: Float,
    val halfW: Float,
    val horizonY: Float,
)

internal enum class TokyoBuildingStyle {
    GLASS_TOWER,
    ZAKKYO_COMMERCIAL,
    MACHIYA_TRADITIONAL,
}

private const val NEAR_CLIP_Z = 2.2f

internal fun Camera3D.toViewSpace(
    wx: Float,
    wy: Float,
    wz: Float,
    idx: Int,
    outX: FloatArray,
    outY: FloatArray,
    outZ: FloatArray,
) {
    val dx = wx - x
    val dy = wy - y
    val dz = wz - z
    val rx = dx * cosYaw - dz * sinYaw
    val rz0 = dx * sinYaw + dz * cosYaw
    val ry = dy * cosPitch - rz0 * sinPitch
    val rz = dy * sinPitch + rz0 * cosPitch
    outX[idx] = rx
    outY[idx] = ry
    outZ[idx] = rz
}

internal fun Camera3D.projectPoint(
    wx: Float,
    wy: Float,
    wz: Float,
    idx: Int,
    scratch: TokyoRenderScratch,
): Boolean {
    val dx = wx - x
    val dy = wy - y
    val dz = wz - z
    val rx = dx * cosYaw - dz * sinYaw
    val rz0 = dx * sinYaw + dz * cosYaw
    val ry = dy * cosPitch - rz0 * sinPitch
    val rz = dy * sinPitch + rz0 * cosPitch
    if (rz <= NEAR_CLIP_Z) return false
    scratch.sx[idx] = halfW + (rx / rz) * focal
    scratch.sy[idx] = horizonY - (ry / rz) * focal
    scratch.sz[idx] = rz
    return true
}

/**
 * Clips a 3D quad in camera view space against [NEAR_CLIP_Z] so close foreground
 * architecture slides smoothly off-screen instead of abruptly popping.
 */
internal fun Camera3D.clipAndBuildQuad(
    wx0: Float, wy0: Float, wz0: Float,
    wx1: Float, wy1: Float, wz1: Float,
    wx2: Float, wy2: Float, wz2: Float,
    wx3: Float, wy3: Float, wz3: Float,
    scratch: TokyoRenderScratch,
): Int {
    toViewSpace(wx0, wy0, wz0, 0, scratch.inX, scratch.inY, scratch.inZ)
    toViewSpace(wx1, wy1, wz1, 1, scratch.inX, scratch.inY, scratch.inZ)
    toViewSpace(wx2, wy2, wz2, 2, scratch.inX, scratch.inY, scratch.inZ)
    toViewSpace(wx3, wy3, wz3, 3, scratch.inX, scratch.inY, scratch.inZ)

    val z0 = scratch.inZ[0]
    val z1 = scratch.inZ[1]
    val z2 = scratch.inZ[2]
    val z3 = scratch.inZ[3]
    if (z0 <= NEAR_CLIP_Z && z1 <= NEAR_CLIP_Z && z2 <= NEAR_CLIP_Z && z3 <= NEAR_CLIP_Z) {
        return 0
    }

    var outCount = 0
    if (z0 > NEAR_CLIP_Z && z1 > NEAR_CLIP_Z && z2 > NEAR_CLIP_Z && z3 > NEAR_CLIP_Z) {
        for (i in 0 until 4) {
            val inv = focal / scratch.inZ[i]
            scratch.polySx[i] = halfW + scratch.inX[i] * inv
            scratch.polySy[i] = horizonY - scratch.inY[i] * inv
        }
        return 4
    }

    var prevIdx = 3
    var prevZ = scratch.inZ[prevIdx]
    var prevIn = prevZ >= NEAR_CLIP_Z
    for (currIdx in 0 until 4) {
        val currZ = scratch.inZ[currIdx]
        val currIn = currZ >= NEAR_CLIP_Z
        if (currIn != prevIn) {
            val denom = currZ - prevZ
            val t = if (abs(denom) > 1e-5f) (NEAR_CLIP_Z - prevZ) / denom else 0f
            scratch.outX[outCount] = lerpF(scratch.inX[prevIdx], scratch.inX[currIdx], t)
            scratch.outY[outCount] = lerpF(scratch.inY[prevIdx], scratch.inY[currIdx], t)
            scratch.outZ[outCount] = NEAR_CLIP_Z
            outCount++
        }
        if (currIn) {
            scratch.outX[outCount] = scratch.inX[currIdx]
            scratch.outY[outCount] = scratch.inY[currIdx]
            scratch.outZ[outCount] = currZ
            outCount++
        }
        prevIdx = currIdx
        prevZ = currZ
        prevIn = currIn
    }
    if (outCount < 3) return 0
    for (i in 0 until outCount) {
        val inv = focal / scratch.outZ[i]
        scratch.polySx[i] = halfW + scratch.outX[i] * inv
        scratch.polySy[i] = horizonY - scratch.outY[i] * inv
    }
    return outCount
}

internal fun drawClippedPoly(
    scope: DrawScope,
    scratch: TokyoRenderScratch,
    count: Int,
    fillColor: Color,
    outlineColor: Color? = null,
    outlineWidth: Float = 1.2f,
) {
    if (count < 3) return
    val path = scratch.quadPath
    path.reset()
    path.moveTo(scratch.polySx[0], scratch.polySy[0])
    for (i in 1 until count) {
        path.lineTo(scratch.polySx[i], scratch.polySy[i])
    }
    path.close()
    scope.drawPath(path = path, color = fillColor, style = Fill)
    if (outlineColor != null && outlineColor.alpha > 0.01f && outlineWidth > 0.2f) {
        scope.drawPath(
            path = path,
            color = outlineColor,
            style = Stroke(width = outlineWidth, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
    }
}

internal fun drawClippedQuad3D(
    scope: DrawScope,
    cam: Camera3D,
    scratch: TokyoRenderScratch,
    wx0: Float, wy0: Float, wz0: Float,
    wx1: Float, wy1: Float, wz1: Float,
    wx2: Float, wy2: Float, wz2: Float,
    wx3: Float, wy3: Float, wz3: Float,
    fillColor: Color,
    outlineColor: Color? = null,
    outlineWidth: Float = 1.15f,
): Boolean {
    val count = cam.clipAndBuildQuad(
        wx0, wy0, wz0,
        wx1, wy1, wz1,
        wx2, wy2, wz2,
        wx3, wy3, wz3,
        scratch,
    )
    if (count < 3) return false
    drawClippedPoly(scope, scratch, count, fillColor, outlineColor, outlineWidth)
    return true
}

internal fun lerpF(a: Float, b: Float, t: Float): Float = a + (b - a) * t

internal fun smoothStep(edge0: Float, edge1: Float, x: Float): Float {
    val t = ((x - edge0) / (edge1 - edge0)).coerceIn(0f, 1f)
    return t * t * (3f - 2f * t)
}

internal fun fillQuad(
    scope: DrawScope,
    scratch: TokyoRenderScratch,
    i0: Int,
    i1: Int,
    i2: Int,
    i3: Int,
    color: Color,
) {
    val path = scratch.quadPath
    path.reset()
    path.moveTo(scratch.sx[i0], scratch.sy[i0])
    path.lineTo(scratch.sx[i1], scratch.sy[i1])
    path.lineTo(scratch.sx[i2], scratch.sy[i2])
    path.lineTo(scratch.sx[i3], scratch.sy[i3])
    path.close()
    scope.drawPath(path = path, color = color, style = Fill)
}

internal fun fillQuad(
    scope: DrawScope,
    scratch: TokyoRenderScratch,
    i0: Int,
    i1: Int,
    i2: Int,
    i3: Int,
    brush: Brush,
) {
    val path = scratch.quadPath
    path.reset()
    path.moveTo(scratch.sx[i0], scratch.sy[i0])
    path.lineTo(scratch.sx[i1], scratch.sy[i1])
    path.lineTo(scratch.sx[i2], scratch.sy[i2])
    path.lineTo(scratch.sx[i3], scratch.sy[i3])
    path.close()
    scope.drawPath(path = path, brush = brush, style = Fill)
}

internal fun strokeQuad(
    scope: DrawScope,
    scratch: TokyoRenderScratch,
    i0: Int,
    i1: Int,
    i2: Int,
    i3: Int,
    color: Color,
    width: Float,
) {
    val path = scratch.strokePath
    path.reset()
    path.moveTo(scratch.sx[i0], scratch.sy[i0])
    path.lineTo(scratch.sx[i1], scratch.sy[i1])
    path.lineTo(scratch.sx[i2], scratch.sy[i2])
    path.lineTo(scratch.sx[i3], scratch.sy[i3])
    path.close()
    scope.drawPath(
        path = path,
        color = color,
        style = Stroke(width = width, cap = StrokeCap.Round, join = StrokeJoin.Round),
    )
}

/** Quantized 3-step anime cel shading for a face normal against directional sunlight. */
internal fun shadeCelSurface(
    baseColor: Color,
    lighting: TokyoLightingState,
    nx: Float,
    ny: Float,
    nz: Float,
    fogT: Float,
): Color {
    val ndotl = nx * lighting.sunDirX + ny * lighting.sunDirY + nz * lighting.sunDirZ
    val midStep = smoothStep(-0.22f, 0.04f, ndotl)
    val litStep = smoothStep(0.30f, 0.56f, ndotl)
    val celShade = lerp(
        lighting.celShadowColor,
        lerp(baseColor, lighting.facadeNight, lighting.nightness * 0.72f),
        0.38f + 0.62f * midStep,
    )
    val sunlit = lerp(
        celShade,
        lerp(baseColor, lighting.sunGlowColor, 0.24f * (0.4f + 0.6f * lighting.daylight)),
        litStep * (0.35f + 0.65f * lighting.daylight),
    )
    val upFill = if (ny > 0.5f) lerp(sunlit, lighting.zenithColor, 0.22f * lighting.daylight) else sunlit
    return lerp(upFill, lighting.horizonColor, fogT)
}

/** Renders all camera-visible faces of an axis-aligned 3D cel prism with clean ink contour lines. */
internal fun drawCelBox3D(
    scope: DrawScope,
    cam: Camera3D,
    scratch: TokyoRenderScratch,
    lighting: TokyoLightingState,
    xL: Float,
    xR: Float,
    yB: Float,
    yT: Float,
    zF: Float,
    zB: Float,
    baseColor: Color,
    fogT: Float,
    outlineWidth: Float,
    blend: Float,
) {
    val ink = lerp(lighting.inkOutlineColor, lighting.horizonColor, fogT * 0.62f)
        .copy(alpha = 0.32f * blend)

    // Back-to-front visibility: far side faces -> top/bottom -> nearest front face.
    if (cam.x < xL) {
        val c = shadeCelSurface(baseColor, lighting, -1f, 0f, 0f, fogT).copy(alpha = 0.98f * blend)
        drawClippedQuad3D(scope, cam, scratch, xL, yB, zB, xL, yB, zF, xL, yT, zF, xL, yT, zB, c, ink, outlineWidth)
    }
    if (cam.x > xR) {
        val c = shadeCelSurface(baseColor, lighting, 1f, 0f, 0f, fogT).copy(alpha = 0.98f * blend)
        drawClippedQuad3D(scope, cam, scratch, xR, yB, zF, xR, yB, zB, xR, yT, zB, xR, yT, zF, c, ink, outlineWidth)
    }
    if (cam.y > yT) {
        val c = shadeCelSurface(baseColor, lighting, 0f, 1f, 0f, fogT).copy(alpha = 0.98f * blend)
        drawClippedQuad3D(scope, cam, scratch, xL, yT, zF, xR, yT, zF, xR, yT, zB, xL, yT, zB, c, ink, outlineWidth)
    } else if (cam.y < yB) {
        val c = lerp(lighting.celShadowColor, lighting.horizonColor, fogT * 0.85f).copy(alpha = 0.96f * blend)
        drawClippedQuad3D(scope, cam, scratch, xL, yB, zB, xR, yB, zB, xR, yB, zF, xL, yB, zF, c, ink, outlineWidth)
    }
    if (cam.z < zF) {
        val c = shadeCelSurface(baseColor, lighting, 0f, 0f, -1f, fogT).copy(alpha = 0.99f * blend)
        drawClippedQuad3D(scope, cam, scratch, xL, yB, zF, xR, yB, zF, xR, yT, zF, xL, yT, zF, c, ink, outlineWidth)
    }
}

internal fun drawCelBuilding3D(
    scope: DrawScope,
    cam: Camera3D,
    scratch: TokyoRenderScratch,
    lighting: TokyoLightingState,
    cx: Float,
    cz: Float,
    w: Float,
    d: Float,
    h: Float,
    isRightWall: Boolean,
    style: TokyoBuildingStyle,
    hasMegaScreen: Boolean,
    hasBalconies: Boolean,
    phase: Float,
    blend: Float,
    seed: Int,
) {
    if (blend <= 0.01f || cz + d * 0.5f <= NEAR_CLIP_Z) return
    val hw = w * 0.5f
    val hd = d * 0.5f
    val xL = cx - hw
    val xR = cx + hw
    val zF = cz - hd
    val zB = cz + hd
    // Inner street-facing wall points toward x = 0; isRightWall == true sits on the left side of the avenue.
    val sideX = if (isRightWall) xR else xL
    val sideNormalX = if (isRightWall) 1f else -1f

    val fogT = ((cz - 14f) / 170f).coerceIn(0f, 1f) * 0.44f
    val distRef = (cz - cam.z).coerceAtLeast(16f)
    val ow = (34f / distRef).coerceIn(0.85f, 1.85f)
    val inkCol = lerp(lighting.inkOutlineColor, lighting.horizonColor, fogT * 0.62f).copy(alpha = 0.42f * blend)
    val shadowBandCol = lerp(lighting.celShadowColor, lighting.horizonColor, fogT * 0.78f).copy(alpha = 0.34f * blend)
    val rimCol = lighting.rimHighlightColor.copy(alpha = lerpF(0.30f, 0.72f, lighting.daylight) * blend)

    // Soft pastel anime architectural facade palette varied deterministically per plot
    val paletteVariant = when (style) {
        TokyoBuildingStyle.GLASS_TOWER -> when (seed % 3) {
            0 -> lerp(lighting.facadeFrontDay, Color(0xFFD6E5F5), 0.28f)
            1 -> lerp(lighting.facadeFrontDay, Color(0xFFE7ECF4), 0.35f)
            else -> lerp(lighting.facadeFrontDay, Color(0xFFCDE0EE), 0.25f)
        }
        TokyoBuildingStyle.ZAKKYO_COMMERCIAL -> when (seed % 3) {
            0 -> lerp(lighting.facadeFrontDay, Color(0xFFECE2D6), 0.30f)
            1 -> lerp(lighting.facadeFrontDay, Color(0xFFDAD4DC), 0.26f)
            else -> lerp(lighting.facadeFrontDay, Color(0xFFC8D5DC), 0.24f)
        }
        TokyoBuildingStyle.MACHIYA_TRADITIONAL -> lerp(Color(0xFFF0E8DC), lighting.facadeFrontDay, 0.38f)
    }

    // 1. Directional ground shadow cast onto street / sidewalk along sun shadow direction
    val groundShadowLen = (h * 0.24f).coerceIn(3.5f, 13f) * (0.35f + 0.65f * lighting.daylight)
    val shX0 = sideX
    val shX1 = sideX + sideNormalX * groundShadowLen
    val shCol = lighting.celShadowColor.copy(alpha = lerpF(0.18f, 0.34f, lighting.daylight) * blend)
    drawClippedQuad3D(
        scope, cam, scratch,
        shX0, 0.05f, zF,
        shX1, 0.05f, zF + groundShadowLen * 0.35f,
        shX1, 0.05f, zB + groundShadowLen * 0.35f,
        shX0, 0.05f, zB,
        shCol,
    )

    // 2. Main cel-shaded architectural mass (all visible walls + roof slab)
    drawCelBox3D(scope, cam, scratch, lighting, xL, xR, 0f, h, zF, zB, paletteVariant, fogT, ow, blend)

    // Side-wall & front-face base colors for consistent architectural detailing
    val sideShadedCol = shadeCelSurface(paletteVariant, lighting, sideNormalX, 0f, 0f, fogT).copy(alpha = 0.98f * blend)
    val frontShadedCol = shadeCelSurface(paletteVariant, lighting, 0f, 0f, -1f, fogT).copy(alpha = 0.99f * blend)

    // Parapet cornice shadow band under roofline on front & street side
    if (cam.z < zF) {
        drawClippedQuad3D(
            scope, cam, scratch,
            xL, h * 0.92f, zF - 0.03f,
            xR, h * 0.92f, zF - 0.03f,
            xR, h, zF - 0.03f,
            xL, h, zF - 0.03f,
            shadowBandCol,
        )
        // Bright anime key-light rim along sunlit vertical corner & roof edge
        if (cam.projectPoint(xL, h, zF, 0, scratch) && cam.projectPoint(xR, h, zF, 1, scratch)) {
            scope.drawLine(rimCol, Offset(scratch.sx[0], scratch.sy[0]), Offset(scratch.sx[1], scratch.sy[1]), ow * 1.1f, StrokeCap.Round)
        }
        val cornerX = if (lighting.sunDirX * sideNormalX > 0f) sideX else (if (isRightWall) xL else xR)
        if (cam.projectPoint(cornerX, 0f, zF, 0, scratch) && cam.projectPoint(cornerX, h, zF, 1, scratch)) {
            scope.drawLine(rimCol.copy(alpha = rimCol.alpha * 0.72f), Offset(scratch.sx[0], scratch.sy[0]), Offset(scratch.sx[1], scratch.sy[1]), ow * 0.95f)
        }
    }

    // 3. Rooftop architecture (sloped Kawara roof for Machiya OR stepped penthouse + tanks/rails for modern)
    if (style == TokyoBuildingStyle.MACHIYA_TRADITIONAL) {
        val eaveXInner = sideX + sideNormalX * 1.45f
        val eaveXOuter = if (isRightWall) xL - 0.5f else xR + 0.5f
        val tileDark = lerp(Color(0xFF3A435E), lighting.horizonColor, fogT).copy(alpha = 0.97f * blend)
        val tileLit = lerp(Color(0xFF566384), lighting.rimHighlightColor, 0.25f * lighting.daylight).copy(alpha = 0.97f * blend)
        val ridgeY = h + 4.4f
        val ridgeX = cx
        // Pitched tiled gable slope facing street + front pediment triangle + cast eave shadow
        drawClippedQuad3D(
            scope, cam, scratch,
            eaveXInner, h - 0.2f, zF - 0.6f,
            eaveXInner, h - 0.2f, zB + 0.6f,
            ridgeX, ridgeY, zB + 0.6f,
            ridgeX, ridgeY, zF - 0.6f,
            if (isRightWall == (lighting.sunDirX > 0f)) tileLit else tileDark,
            inkCol,
            ow * 0.9f,
        )
        drawClippedQuad3D(
            scope, cam, scratch,
            eaveXOuter, h - 0.2f, zF - 0.6f,
            eaveXInner, h - 0.2f, zF - 0.6f,
            ridgeX, ridgeY, zF - 0.6f,
            ridgeX, ridgeY, zF - 0.6f,
            sideShadedCol,
            inkCol,
            ow * 0.85f,
        )
        // Eave cast shadow strip under Machiya overhang
        drawClippedQuad3D(
            scope, cam, scratch,
            sideX + sideNormalX * 0.04f, h - 1.5f, zF,
            sideX + sideNormalX * 0.04f, h - 1.5f, zB,
            sideX + sideNormalX * 0.04f, h, zB,
            sideX + sideNormalX * 0.04f, h, zF,
            shadowBandCol,
        )
    } else {
        // Stepped mechanical penthouse + rooftop railing + water tank / comm mast
        val phW = w * 0.48f
        val phD = d * 0.48f
        val phH = if (style == TokyoBuildingStyle.GLASS_TOWER) 5.2f + (seed % 3) * 2.2f else 3.6f + (seed % 2) * 1.6f
        val phXL = cx - phW * 0.5f
        val phXR = cx + phW * 0.5f
        val phZF = cz - phD * 0.5f
        val phZB = cz + phD * 0.5f
        drawCelBox3D(
            scope, cam, scratch, lighting,
            phXL, phXR, h, h + phH, phZF, phZB,
            lerp(paletteVariant, lighting.facadeSideDay, 0.28f),
            fogT,
            ow * 0.85f,
            blend,
        )
        // Roof antenna + blinking aircraft warning beacon
        if (seed % 2 == 0 &&
            cam.projectPoint(cx, h + phH, cz, 0, scratch) &&
            cam.projectPoint(cx, h + phH + 7.5f, cz, 1, scratch)
        ) {
            scope.drawLine(inkCol, Offset(scratch.sx[0], scratch.sy[0]), Offset(scratch.sx[1], scratch.sy[1]), ow * 0.9f, StrokeCap.Round)
            if (lighting.cityLights > 0.22f) {
                val p = (0.42f + 0.58f * sin(phase * 3.1f + seed)).coerceIn(0f, 1f)
                scope.drawCircle(Color(0xFFFF5E6C).copy(alpha = p * lighting.cityLights * blend), 2.2f, Offset(scratch.sx[1], scratch.sy[1]))
            }
        }
    }

    // 4. Street-facing ground-floor commercial podium + storefront glass & warm interior glow
    val podiumH = if (style == TokyoBuildingStyle.MACHIYA_TRADITIONAL) 5.2f else (h * 0.17f).coerceIn(5.0f, 8.8f)
    val podiumInset = 0.05f * sideNormalX
    val shopGlass = if (lighting.cityLights > 0.25f) {
        lerp(lighting.windowWarmColor, Color(0xFFFFE0A3), 0.45f).copy(alpha = (0.55f + 0.35f * lighting.cityLights) * blend)
    } else {
        lerp(Color(0xFF4F7CA3), lighting.horizonColor, 0.36f + fogT * 0.4f).copy(alpha = 0.84f * blend)
    }
    drawClippedQuad3D(
        scope, cam, scratch,
        sideX + podiumInset, 0.45f, zF + 1.2f,
        sideX + podiumInset, 0.45f, zB - 1.2f,
        sideX + podiumInset, podiumH - 1.2f, zB - 1.2f,
        sideX + podiumInset, podiumH - 1.2f, zF + 1.2f,
        shopGlass,
        inkCol.copy(alpha = inkCol.alpha * 0.72f),
        ow * 0.72f,
    )
    // Projecting retail awning / canopy casting a clean underside shadow
    val awnOut = sideX + sideNormalX * 1.55f
    val awnCol = if (style == TokyoBuildingStyle.MACHIYA_TRADITIONAL) {
        lerp(Color(0xFF2F4878), lighting.facadeSideDay, 0.3f).copy(alpha = 0.94f * blend)
    } else {
        lerp(lighting.billboardAccentA, paletteVariant, 0.58f).copy(alpha = 0.92f * blend)
    }
    drawClippedQuad3D(
        scope, cam, scratch,
        sideX, podiumH - 0.1f, zF + 0.8f,
        sideX, podiumH - 0.1f, zB - 0.8f,
        awnOut, podiumH - 1.15f, zB - 0.8f,
        awnOut, podiumH - 1.15f, zF + 0.8f,
        awnCol,
        inkCol,
        ow * 0.75f,
    )

    if (style == TokyoBuildingStyle.MACHIYA_TRADITIONAL) {
        val timber = lerp(lighting.inkOutlineColor, Color(0xFF944332), 0.45f)
        for (slat in 0..12) {
            val z = lerpF(zF + 0.7f, zB - 0.7f, slat / 12f)
            drawClippedQuad3D(scope, cam, scratch, sideX, 0f, z, sideX, h - 1f, z,
                sideX, h - 1f, z + 0.20f, sideX, 0f, z + 0.20f, timber)
        }
        for (k in 0..2) {
            val z = lerpF(zF + 2.5f, zB - 2.5f, k * 0.5f)
            drawChochinLantern3D(scope, cam, scratch, awnOut, podiumH - 1.8f, z, lighting, blend, 0.72f)
        }
        return
    }

    // Glass reflects a continuous strip of sky. Window masks are batched by
    // material so the number of draw calls doesn't grow with the floor count.
    val glassTower = style == TokyoBuildingStyle.GLASS_TOWER
    val floors = ((h - podiumH) / if (glassTower) 3.2f else 4.1f).toInt().coerceIn(2, 22)
    val faceX = sideX + 0.04f * sideNormalX
    val glass = lerp(lighting.zenithColor, lighting.celShadowColor, 0.38f + fogT * 0.30f)
    val reflected = lerp(lighting.horizonColor, lighting.facadeSideDay, 0.34f)
    val glazing = Brush.verticalGradient(
        0f to glass, 0.58f to reflected, 1f to lighting.facadeNight,
        startY = cam.horizonY - cam.focal * (h - cam.y) / distRef,
        endY = cam.horizonY + cam.focal * (cam.y - podiumH) / distRef,
    )
    for (face in 0..1) {
        val front = face == 1
        if (front && cam.z >= zF) continue
        val columns = if (glassTower) 7 else 5
        val paths = scratch.glassPaths
        for (path in paths) path.rewind()
        for (fl in 0 until floors) {
            val floorH = (h - podiumH - 1f) / floors
            val y0 = podiumH + (fl + 0.18f) * floorH
            val y1 = y0 + floorH * if (glassTower) 0.90f else 0.63f
            for (column in 0 until columns) {
                val u0 = (column + if (glassTower) 0.065f else 0.14f) / columns
                val u1 = (column + if (glassTower) 0.935f else 0.86f) / columns
                val ax = if (front) lerpF(xL, xR, u0) else faceX
                val bx = if (front) lerpF(xL, xR, u1) else faceX
                val az = if (front) zF else lerpF(zF, zB, u0)
                val bz = if (front) zF else lerpF(zF, zB, u1)
                val count = cam.clipAndBuildQuad(ax, y0, az, bx, y0, bz, bx, y1, bz, ax, y1, az, scratch)
                if (count == 0) continue
                val hash = (seed * 41 + fl * 117 + column * 53 + column * fl * 3 + face * 7) and 63
                val material = when {
                    hash < 9 -> 1
                    hash < 15 -> 2
                    hash < 23 || (fl + seed) % 9 == 0 -> 3
                    else -> 0
                }
                val path = paths[material]
                path.moveTo(scratch.polySx[0], scratch.polySy[0])
                for (k in 1 until count) path.lineTo(scratch.polySx[k], scratch.polySy[k])
                path.close()
            }
        }
        scope.drawPath(paths[0], glazing, alpha = blend * if (front) 0.67f else 0.90f)
        scope.drawPath(paths[1], lerp(glass, lighting.windowWarmColor, lighting.cityLights * 0.91f), alpha = blend)
        scope.drawPath(paths[2], lerp(reflected, lighting.windowCoolColor, lighting.cityLights * 0.82f), alpha = blend)
        scope.drawPath(paths[3], lighting.inkOutlineColor, alpha = 0.58f * blend)
    }
    if (hasBalconies) {
        for (fl in 1 until floors step 3) {
            val y = podiumH + fl * (h - podiumH - 1f) / floors
            drawClippedQuad3D(scope, cam, scratch, awnOut, y, zF, awnOut, y, zB,
                awnOut, y + 0.7f, zB, awnOut, y + 0.7f, zF, frontShadedCol, inkCol, ow * 0.45f)
        }
    }
    if (hasMegaScreen) {
        val base = if (isRightWall) lighting.billboardAccentA else lighting.billboardAccentB
        val top = h * if (isRightWall) 0.58f else 0.76f
        val low = top - minOf(14f, h * 0.29f)
        val az = zF + 0.8f
        val bz = zB - 0.8f
        if (!cam.projectPoint(faceX, low, az, 0, scratch) || !cam.projectPoint(faceX, low, bz, 1, scratch) ||
            !cam.projectPoint(faceX, top, bz, 2, scratch) || !cam.projectPoint(faceX, top, az, 3, scratch)) return
        fillQuad(scope, scratch, 0, 1, 2, 3, Brush.linearGradient(
            listOf(lerp(base, lighting.inkOutlineColor, 0.66f), base, lighting.windowWarmColor),
            start = Offset(scratch.sx[3], scratch.sy[3]), end = Offset(scratch.sx[1], scratch.sy[1]),
        ))
        // A ribbon of light crosses the screen in perspective.
        val ribbon = scratch.strokePath
        ribbon.rewind()
        for (k in 0..30) {
            val u = k / 30f
            val v = 0.5f + 0.22f * sin(u * 7f + phase * 0.8f + seed) + 0.06f * cos(u * 15f - phase)
            if (cam.projectPoint(faceX, lerpF(low, top, v), lerpF(az, bz, u), 4, scratch)) {
                if (k == 0) ribbon.moveTo(scratch.sx[4], scratch.sy[4]) else ribbon.lineTo(scratch.sx[4], scratch.sy[4])
            }
        }
        val line = cam.focal * 0.32f / distRef
        scope.drawPath(ribbon, Color.White, alpha = 0.24f, style = Stroke(line * 5f))
        scope.drawPath(ribbon, Color.White, alpha = 0.83f, style = Stroke(line))
    }
}

internal fun drawStreetTree3D(
    scope: DrawScope,
    cam: Camera3D,
    scratch: TokyoRenderScratch,
    wx: Float,
    wz: Float,
    height: Float,
    lighting: TokyoLightingState,
    phase: Float,
    blend: Float,
    seed: Int,
) {
    if (wz <= NEAR_CLIP_Z) return
    val crownY = height * 0.68f
    if (!cam.projectPoint(wx, 0f, wz, 0, scratch) ||
        !cam.projectPoint(wx, crownY, wz, 1, scratch) ||
        !cam.projectPoint(wx + 2.8f, crownY, wz, 2, scratch)
    ) return

    val ink = lighting.inkOutlineColor.copy(alpha = 0.82f * blend)
    val ow = (26f / scratch.sz[0].coerceAtLeast(12f)).coerceIn(0.9f, 1.8f)

    // Tree ground shadow ellipse
    val sway = sin(phase * 1.4f + seed) * 0.22f
    if (cam.projectPoint(wx + lighting.sunDirX * 2.4f, 0.05f, wz + 1.2f, 3, scratch)) {
        val sr = abs(scratch.sx[2] - scratch.sx[1]).coerceIn(4f, 26f) * 0.92f
        scope.drawCircle(
            lighting.celShadowColor.copy(alpha = (0.18f + 0.16f * lighting.daylight) * blend),
            sr * 0.85f,
            Offset(scratch.sx[3], scratch.sy[3]),
        )
    }

    // Trunk with clean outline
    val trunkCol = lerp(Color(0xFF6B4C3E), lighting.celShadowColor, lighting.nightness * 0.55f).copy(alpha = 0.95f * blend)
    scope.drawLine(ink, Offset(scratch.sx[0], scratch.sy[0]), Offset(scratch.sx[1], scratch.sy[1]), ow * 2.1f, StrokeCap.Round)
    scope.drawLine(trunkCol, Offset(scratch.sx[0], scratch.sy[0]), Offset(scratch.sx[1], scratch.sy[1]), ow * 1.3f, StrokeCap.Round)

    // Two-tone anime foliage puff clusters (deep shadow base + sunlit top canopy + ink outline)
    val c = Offset(scratch.sx[1] + sway, scratch.sy[1])
    val r = abs(scratch.sx[2] - scratch.sx[1])
    val leafShadow = lerp(Color(0xFF2D594B), lighting.celShadowColor, 0.35f + lighting.nightness * 0.45f).copy(alpha = 0.96f * blend)
    val leafLit = lerp(leafShadow, Color(0xFF86B888), 0.15f + 0.72f * lighting.daylight).copy(alpha = 0.96f * blend)

    for (lobe in 0..2) {
        val lx = c.x + (lobe - 1) * r * 0.52f
        val ly = c.y + (if (lobe == 1) -r * 0.28f else r * 0.08f)
        val lr = r * (if (lobe == 1) 0.86f else 0.68f)
        scope.drawCircle(leafShadow, lr, Offset(lx, ly))
        scope.drawCircle(leafLit, lr * 0.82f, Offset(lx + lighting.sunDirX * lr * 0.16f, ly - lr * 0.14f))
        scope.drawCircle(ink, lr, Offset(lx, ly), style = Stroke(width = ow * 0.9f))
    }
}

internal fun drawVendingMachine3D(
    scope: DrawScope,
    cam: Camera3D,
    scratch: TokyoRenderScratch,
    x: Float,
    z: Float,
    facingSign: Float,
    lighting: TokyoLightingState,
    blend: Float,
    seed: Int,
) {
    if (z <= NEAR_CLIP_Z) return
    val halfW = 0.9f
    val halfD = 0.7f
    val h = 2.6f
    val bodyCol = if (seed % 2 == 0) Color(0xFFEBF2F9) else Color(0xFFD94B4B)
    drawCelBox3D(scope, cam, scratch, lighting, x - halfW, x + halfW, 0f, h, z - halfD, z + halfD, bodyCol, 0.08f, 1.0f, blend)
    // Glowing drink display showcase facing the street
    val faceX = if (facingSign > 0f) x + halfW + 0.04f else x - halfW - 0.04f
    val displayGlow = lerp(Color(0xFFCDEEFF), Color(0xFFEAF9FF), lighting.cityLights)
        .copy(alpha = (0.72f + 0.24f * lighting.cityLights) * blend)
    drawClippedQuad3D(
        scope, cam, scratch,
        faceX, h * 0.34f, z - halfD * 0.78f,
        faceX, h * 0.34f, z + halfD * 0.78f,
        faceX, h * 0.88f, z + halfD * 0.78f,
        faceX, h * 0.88f, z - halfD * 0.78f,
        displayGlow,
        lighting.inkOutlineColor.copy(alpha = 0.75f * blend),
        0.85f,
    )
}

internal fun drawVerticalBracketSign3D(
    scope: DrawScope,
    cam: Camera3D,
    scratch: TokyoRenderScratch,
    xWall: Float,
    protrude: Float,
    z: Float,
    yBot: Float,
    yTop: Float,
    side: Int,
    lighting: TokyoLightingState,
    phase: Float,
    blend: Float,
    seed: Int,
) {
    if (z <= NEAR_CLIP_Z) return
    val xInner = if (side < 0) xWall + 0.5f else xWall - 0.5f
    val xTip = if (side < 0) xInner + protrude else xInner - protrude
    val ok = cam.projectPoint(xInner, yBot, z, 0, scratch) &&
        cam.projectPoint(xTip, yBot, z, 1, scratch) &&
        cam.projectPoint(xTip, yTop, z, 2, scratch) &&
        cam.projectPoint(xInner, yTop, z, 3, scratch)
    if (!ok) return

    val ink = lighting.inkOutlineColor.copy(alpha = 0.90f * blend)
    val ow = (28f / scratch.sz[0].coerceAtLeast(12f)).coerceIn(0.9f, 1.65f)

    // Twin steel mounting brackets connecting sign panel to building wall
    for (frac in listOf(0.22f, 0.78f)) {
        val by = lerpF(yBot, yTop, frac)
        if (cam.projectPoint(xWall, by, z, 4, scratch) &&
            cam.projectPoint(xInner, by, z, 5, scratch)
        ) {
            scope.drawLine(ink, Offset(scratch.sx[4], scratch.sy[4]), Offset(scratch.sx[5], scratch.sy[5]), ow * 1.1f)
        }
    }

    val panelBg = when (seed % 4) {
        0 -> lighting.billboardAccentA
        1 -> lighting.billboardAccentB
        2 -> Color(0xFFFFCA68)
        else -> Color(0xFFF6F8FC)
    }
    val c = (scratch.sx[0] + scratch.sx[1]) * 0.5f
    val w = abs(scratch.sx[0] - scratch.sx[1])
    val top = scratch.sy[3]
    val bottom = scratch.sy[0]
    val center = Offset(c, (top + bottom) * 0.5f)
    val pulse = 0.94f + 0.06f * sin(phase * 1.4f + seed)
    val lit = lerp(panelBg, Color.White, 0.48f)
    val neon = seed % 2 == 0
    val body = if (neon) lerp(lighting.inkOutlineColor, panelBg, 0.10f) else panelBg
    val line = if (neon) lit else lighting.inkOutlineColor
    scope.drawLine(panelBg.copy(alpha = 0.12f * lighting.cityLights), Offset(c, top), Offset(c, bottom), w * 1.55f, StrokeCap.Round)
    fillQuad(scope, scratch, 0, 1, 2, 3, Brush.verticalGradient(
        listOf(lerp(body, lit, 0.24f), body, lerp(body, ink, 0.20f)), startY = top, endY = bottom,
    ))
    val stroke = maxOf(0.6f, w * 0.04f)
    strokeQuad(scope, scratch, 0, 1, 2, 3, panelBg.copy(alpha = pulse), stroke)
    val glyph = line.copy(alpha = pulse * 0.87f)
    // Graphic shop marks, scaled with the sign rather than the pixel density.
    for (g in -1..1) {
        val y = center.y + g * (bottom - top) * 0.26f
        val radius = w * 0.26f
        when ((seed + g + 1) % 3) {
            0 -> scope.drawCircle(glyph, radius, Offset(c, y), style = Stroke(stroke * 1.6f))
            1 -> for (i in -1..1) {
                scope.drawLine(glyph, Offset(c + i * w * 0.17f, y - radius), Offset(c + i * w * 0.17f, y + radius), stroke * 1.8f)
            }
            else -> {
                scope.drawRect(glyph, Offset(c - radius, y - radius), Size(radius * 2f, radius * 2f), style = Stroke(stroke))
                scope.drawLine(glyph, Offset(c - radius, y), Offset(c + radius, y), stroke)
            }
        }
    }
}

internal fun drawCatenaryWireSpan(
    scope: DrawScope,
    cam: Camera3D,
    scratch: TokyoRenderScratch,
    x0: Float,
    y0: Float,
    z0: Float,
    x1: Float,
    y1: Float,
    z1: Float,
    sagMeters: Float,
    color: Color,
    strokeW: Float,
) {
    val segs = 7
    val path = scratch.strokePath
    path.reset()
    var started = false
    for (s in 0..segs) {
        val u = s / segs.toFloat()
        val wx = lerpF(x0, x1, u)
        val wz = lerpF(z0, z1, u)
        val sag = 4f * u * (1f - u) * sagMeters
        val wy = lerpF(y0, y1, u) - sag
        if (!cam.projectPoint(wx, wy, wz, 0, scratch)) continue
        if (!started) {
            path.moveTo(scratch.sx[0], scratch.sy[0])
            started = true
        } else {
            path.lineTo(scratch.sx[0], scratch.sy[0])
        }
    }
    if (started) {
        scope.drawPath(path, color = color, style = Stroke(width = strokeW, cap = StrokeCap.Round))
    }
}

internal fun drawUtilityPole3D(
    scope: DrawScope,
    cam: Camera3D,
    scratch: TokyoRenderScratch,
    x: Float,
    z: Float,
    height: Float,
    lighting: TokyoLightingState,
    blend: Float,
) {
    if (z <= NEAR_CLIP_Z) return
    val ok = cam.projectPoint(x, 0f, z, 0, scratch) &&
        cam.projectPoint(x, height, z, 1, scratch)
    if (!ok) return
    val ink = lighting.inkOutlineColor.copy(alpha = 0.86f * blend)
    val ow = (26f / scratch.sz[0].coerceAtLeast(12f)).coerceIn(1.0f, 2.2f)
    val poleFill = lerp(lighting.facadeSideDay, lighting.inkOutlineColor, 0.35f).copy(alpha = 0.94f * blend)
    scope.drawLine(poleFill, Offset(scratch.sx[0], scratch.sy[0]), Offset(scratch.sx[1], scratch.sy[1]), ow * 1.55f)
    val armDir = if (x < 0f) 1f else -1f
    if (cam.projectPoint(x - armDir * 0.4f, height * 0.92f, z, 2, scratch) &&
        cam.projectPoint(x + armDir * 2.2f, height * 0.92f, z, 3, scratch)
    ) {
        scope.drawLine(ink, Offset(scratch.sx[2], scratch.sy[2]), Offset(scratch.sx[3], scratch.sy[3]), ow)
    }
    if (cam.projectPoint(x + armDir * 0.6f, height * 0.72f, z, 4, scratch) &&
        cam.projectPoint(x + armDir * 0.6f, height * 0.81f, z, 5, scratch)
    ) {
        scope.drawLine(ink, Offset(scratch.sx[4], scratch.sy[4]), Offset(scratch.sx[5], scratch.sy[5]), ow * 2.5f, StrokeCap.Butt)
    }
}

internal fun drawChochinLantern3D(
    scope: DrawScope,
    cam: Camera3D,
    scratch: TokyoRenderScratch,
    wx: Float,
    wy: Float,
    wz: Float,
    lighting: TokyoLightingState,
    blend: Float,
    scaleMul: Float = 1f,
) {
    if (wz <= NEAR_CLIP_Z || !cam.projectPoint(wx, wy, wz, 0, scratch)) return
    val c = Offset(scratch.sx[0], scratch.sy[0])
    val scale = cam.focal * scaleMul / scratch.sz[0].coerceAtLeast(10f)
    val rx = scale * 0.78f
    val ry = scale * 1.15f
    val ink = lighting.inkOutlineColor.copy(alpha = 0.88f * blend)

    // Soft warm glow aura around lantern
    scope.drawCircle(
        brush = Brush.radialGradient(
            listOf(Color(0xFFFFA558).copy(alpha = (0.30f + 0.40f * lighting.cityLights) * blend), Color.Transparent),
            center = c,
            radius = ry * 2.3f,
        ),
        radius = ry * 2.3f,
        center = c,
    )

    val bodyPath = scratch.quadPath
    bodyPath.reset()
    val ovalSteps = 16
    for (k in 0 until ovalSteps) {
        val ang = (k / ovalSteps.toFloat()) * 2f * PI.toFloat()
        val px = c.x + cos(ang) * rx
        val py = c.y + sin(ang) * ry
        if (k == 0) bodyPath.moveTo(px, py) else bodyPath.lineTo(px, py)
    }
    bodyPath.close()
    scope.drawPath(
        path = bodyPath,
        brush = Brush.linearGradient(
            listOf(Color(0xFFFF724A).copy(alpha = 0.96f * blend), Color(0xFFBA241E).copy(alpha = 0.96f * blend)),
            start = Offset(c.x - rx, c.y - ry * 0.5f),
            end = Offset(c.x + rx, c.y + ry * 0.8f),
        ),
    )
    for (rOff in listOf(-0.48f, 0f, 0.48f)) {
        val yy = c.y + ry * rOff
        val hw = rx * sqrt((1f - rOff * rOff).coerceAtLeast(0f))
        scope.drawLine(ink.copy(alpha = 0.46f * blend), Offset(c.x - hw, yy), Offset(c.x + hw, yy), 0.85f)
    }
    scope.drawPath(bodyPath, ink, style = Stroke(width = 1.25f))
    val capW = rx * 0.56f
    val capH = ry * 0.16f
    scope.drawRect(Color(0xFF1F1824).copy(alpha = 0.95f * blend), Offset(c.x - capW, c.y - ry - capH * 0.5f), Size(capW * 2f, capH))
    scope.drawRect(Color(0xFF1F1824).copy(alpha = 0.95f * blend), Offset(c.x - capW, c.y + ry - capH * 0.5f), Size(capW * 2f, capH))
}

internal fun drawKawaraArchGate3D(
    scope: DrawScope,
    cam: Camera3D,
    scratch: TokyoRenderScratch,
    z: Float,
    halfSpan: Float,
    pillarHeight: Float,
    lighting: TokyoLightingState,
    swayOffset: Float,
    blend: Float,
    isMainKaminarimon: Boolean = false,
) {
    if (z <= NEAR_CLIP_Z) return
    val distRef = (z - cam.z).coerceAtLeast(14f)
    val ow = (30f / distRef).coerceIn(1.0f, 2.2f)
    val ink = lighting.inkOutlineColor.copy(alpha = 0.90f * blend)
    val vermilionLit = lerp(Color(0xFFD63B2D), Color(0xFFF45C48), lighting.daylight * 0.6f).copy(alpha = 0.97f * blend)
    val vermilionShade = Color(0xFF8A2220).copy(alpha = 0.97f * blend)
    val tileLit = lerp(Color(0xFF39415D), Color(0xFF556082), lighting.daylight * 0.5f).copy(alpha = 0.97f * blend)
    val plasterCol = lerp(Color(0xFFE6DED4), Color(0xFFF6F1E9), lighting.daylight * 0.65f).copy(alpha = 0.95f * blend)

    // Twin 3D vermilion pillars with thickness & depth
    for (side in listOf(-1f, 1f)) {
        val xMid = side * halfSpan
        val col = if (side < 0f == (lighting.sunDirX < 0f)) vermilionLit else vermilionShade
        drawCelBox3D(scope, cam, scratch, lighting, xMid - 0.72f, xMid + 0.72f, 0f, pillarHeight, z - 0.7f, z + 0.7f, col, 0.08f, ow, blend)
    }

    // Cast stone beam & white plastered frieze lintel
    drawCelBox3D(
        scope, cam, scratch, lighting,
        -halfSpan - 1.4f, halfSpan + 1.4f,
        pillarHeight - 1.3f, pillarHeight + 0.7f,
        z - 0.75f, z + 0.75f,
        plasterCol,
        0.08f,
        ow,
        blend,
    )

    // Sweeping upturned *sori* Kawara ceramic tiled roof
    val eaveSpan = halfSpan + (if (isMainKaminarimon) 4.6f else 3.6f)
    val ridgeSpan = halfSpan + 1.4f
    val roofBaseY = pillarHeight + 0.7f
    val ridgeY = pillarHeight + (if (isMainKaminarimon) 5.2f else 3.9f)
    val copper = lerp(lighting.windowWarmColor, tileLit, 0.28f)
    val rib = (cam.focal * 0.07f / (z - cam.z)).coerceAtLeast(0.55f)
    val shade = lerp(tileLit, lighting.inkOutlineColor, 0.52f)
    for (i in -16 until 16) {
        val u = i / 16f
        val v = (i + 1) / 16f
        val y0 = roofBaseY + 1.85f * u * u * u * u
        val y1 = roofBaseY + 1.85f * v * v * v * v
        drawClippedQuad3D(scope, cam, scratch,
            eaveSpan * u, y0, z - 1.1f, eaveSpan * v, y1, z - 1.1f,
            ridgeSpan * v, ridgeY, z + 0.7f, ridgeSpan * u, ridgeY, z + 0.7f,
            if (i % 2 == 0) tileLit else shade)
        if (cam.projectPoint(eaveSpan * u, y0, z - 1.1f, 0, scratch) &&
            cam.projectPoint(eaveSpan * v, y1, z - 1.1f, 1, scratch) &&
            cam.projectPoint(ridgeSpan * u, ridgeY, z + 0.7f, 2, scratch)) {
            val eave = Offset(scratch.sx[0], scratch.sy[0])
            scope.drawLine(ink, eave, Offset(scratch.sx[2], scratch.sy[2]), rib)
            scope.drawLine(copper, eave, Offset(scratch.sx[1], scratch.sy[1]), rib * 2f)
        }
    }
    for (i in -6..6) {
        val x = i * halfSpan / 6f
        drawCelBox3D(scope, cam, scratch, lighting, x - 0.23f, x + 0.23f,
            pillarHeight - 1.8f, pillarHeight + 0.5f, z - 1.1f, z - 0.76f, vermilionLit, 0.04f, rib, blend)
    }
    if (isMainKaminarimon) {
        for (side in listOf(-1f, 1f)) {
            val x = side * halfSpan * 0.68f
            drawCelBox3D(scope, cam, scratch, lighting, x - 0.52f, x + 0.52f, 0f, pillarHeight - 1f,
                z - 0.55f, z + 0.55f, vermilionShade, 0.08f, rib, blend)
            drawChochinLantern3D(scope, cam, scratch, x * 0.72f, pillarHeight - 3.2f, z, lighting, blend, 1.22f)
        }
    }

    // Hanging Chochin lantern (extra grand on Kaminarimon!)
    drawChochinLantern3D(
        scope, cam, scratch, swayOffset, pillarHeight - (if (isMainKaminarimon) 5.5f else 2.5f), z,
        lighting, blend, scaleMul = if (isMainKaminarimon) 3.5f else 1.0f,
    )
}

internal fun drawSpokedFerrisWheel3D(
    scope: DrawScope,
    cam: Camera3D,
    scratch: TokyoRenderScratch,
    wx: Float,
    wy: Float,
    wz: Float,
    radiusWorld: Float,
    phase: Float,
    lighting: TokyoLightingState,
    blend: Float,
) {
    if (wz <= NEAR_CLIP_Z ||
        !cam.projectPoint(wx, wy, wz, 0, scratch) ||
        !cam.projectPoint(wx + radiusWorld, wy, wz, 1, scratch)
    ) return

    val center = Offset(scratch.sx[0], scratch.sy[0])
    val rPx = abs(scratch.sx[1] - scratch.sx[0])
    val wheelRim = lerp(Color(0xFFFF7DB8), lighting.billboardAccentA, 0.5f + 0.5f * sin(phase * 0.4f))
        .copy(alpha = lerpF(0.68f, 0.94f, lighting.cityLights) * blend)
    val ink = lighting.inkOutlineColor.copy(alpha = 0.84f * blend)

    if (cam.projectPoint(wx - radiusWorld * 0.48f, 0f, wz, 2, scratch) &&
        cam.projectPoint(wx + radiusWorld * 0.48f, 0f, wz, 3, scratch)
    ) {
        scope.drawLine(ink, center, Offset(scratch.sx[2], scratch.sy[2]), 1.7f)
        scope.drawLine(ink, center, Offset(scratch.sx[3], scratch.sy[3]), 1.7f)
    }

    scope.drawCircle(wheelRim, rPx, center, style = Stroke(width = 2.1f))
    scope.drawCircle(lighting.billboardAccentA.copy(alpha = wheelRim.alpha * 0.78f), rPx * 0.74f, center, style = Stroke(width = 1.25f))
    val spokeCount = 16
    val rotOffset = phase * 0.16f
    for (s in 0 until spokeCount) {
        val ang = rotOffset + (s / spokeCount.toFloat()) * 2f * PI.toFloat()
        val gx = center.x + cos(ang) * rPx
        val gy = center.y + sin(ang) * rPx
        scope.drawLine(Color.White.copy(alpha = 0.30f * blend), center, Offset(gx, gy), 0.9f)
        scope.drawRect(
            color = wheelRim,
            topLeft = Offset(gx - 1.9f, gy),
            size = Size(3.8f, 4.4f),
        )
    }
}

internal fun drawElevatedTrainViaduct(
    scope: DrawScope,
    cam: Camera3D,
    scratch: TokyoRenderScratch,
    lighting: TokyoLightingState,
    zBridge: Float,
    deckY: Float,
    phase: Float,
    blend: Float,
) {
    if (zBridge <= NEAR_CLIP_Z) return
    val ink = lighting.inkOutlineColor.copy(alpha = 0.86f * blend)
    val girderCol = lerp(lighting.facadeSideDay, lighting.horizonColor, 0.32f).copy(alpha = 0.95f * blend)

    // Cast viaduct shadow stripe onto Shibuya avenue asphalt below
    drawClippedQuad3D(
        scope, cam, scratch,
        -110f, 0.06f, zBridge - 2.2f,
        110f, 0.06f, zBridge - 2.2f,
        110f, 0.06f, zBridge + 5.5f,
        -110f, 0.06f, zBridge + 5.5f,
        lighting.celShadowColor.copy(alpha = 0.30f * blend),
    )

    // Concrete box piers
    for (px in listOf(-72f, -24f, 24f, 72f)) {
        drawCelBox3D(scope, cam, scratch, lighting, px - 1.5f, px + 1.5f, 0f, deckY, zBridge - 1.2f, zBridge + 1.2f, girderCol, 0.18f, 1.05f, blend)
    }

    // 3D viaduct girder with dark underside soffit
    drawCelBox3D(scope, cam, scratch, lighting, -165f, 165f, deckY, deckY + 3.4f, zBridge - 1.8f, zBridge + 1.8f, girderCol, 0.18f, 1.15f, blend)

    // Gliding Yamanote-style commuter train
    val travel = (phase / 12f + 0.30f) % 1f
    val trainStartX = lerpF(-188f, 136f, travel)
    val carCount = 4
    val carLen = 13.5f
    val carGap = 1.0f
    val bodyCol = lerp(Color(0xFFE0E8F2), Color(0xFF8192AF), lighting.nightness * 0.52f).copy(alpha = 0.97f * blend)
    val stripeCol = Color(0xFF7AD645).copy(alpha = 0.94f * blend)
    val winGlow = lerp(Color(0xFF426E9C), lighting.windowWarmColor, 0.25f + 0.75f * lighting.cityLights)
        .copy(alpha = 0.94f * blend)

    for (c in 0 until carCount) {
        val x0 = trainStartX + c * (carLen + carGap)
        val x1 = x0 + carLen
        drawCelBox3D(scope, cam, scratch, lighting, x0, x1, deckY + 3.4f, deckY + 7.2f, zBridge - 1.2f, zBridge + 0.8f, bodyCol, 0.16f, 1.0f, blend)
        if (cam.projectPoint(x0, deckY + 4.3f, zBridge - 1.22f, 8, scratch) &&
            cam.projectPoint(x1, deckY + 4.3f, zBridge - 1.22f, 9, scratch)
        ) {
            scope.drawLine(stripeCol, Offset(scratch.sx[8], scratch.sy[8]), Offset(scratch.sx[9], scratch.sy[9]), 2.1f)
            for (wIdx in 0..3) {
                val u0 = 0.14f + wIdx * 0.21f
                val u1 = u0 + 0.14f
                val wx0 = lerpF(scratch.sx[8], scratch.sx[9], u0)
                val wx1 = lerpF(scratch.sx[8], scratch.sx[9], u1)
                if (cam.projectPoint(lerpF(x0, x1, u0), deckY + 5.7f, zBridge - 1.22f, 10, scratch) &&
                    cam.projectPoint(lerpF(x0, x1, u1), deckY + 5.7f, zBridge - 1.22f, 11, scratch)
                ) {
                    scope.drawLine(winGlow, Offset(wx0, scratch.sy[10]), Offset(wx1, scratch.sy[11]), 2.9f)
                }
            }
        }
    }
    @Suppress("UNUSED_VARIABLE")
    val _inkRef = ink
}
