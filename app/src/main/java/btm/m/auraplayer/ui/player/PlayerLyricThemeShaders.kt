// SPDX-License-Identifier: AGPL-3.0-or-later
package btm.m.auraplayer.ui.player

import android.graphics.Paint
import android.graphics.RuntimeShader
import android.os.Build
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import btm.m.auraplayer.playback.LyricTheme

private const val AGSL_COMMON = """
float hash21(float2 p) {
    float3 p3 = fract(float3(p.xyx) * 0.1031);
    p3 += dot(p3, p3.yzx + 33.33);
    return fract((p3.x + p3.y) * p3.z);
}
float vnoise(float2 p) {
    float2 i = floor(p);
    float2 f = fract(p);
    float2 u = f * f * (3.0 - 2.0 * f);
    return mix(
        mix(hash21(i), hash21(i + float2(1.0, 0.0)), u.x),
        mix(hash21(i + float2(0.0, 1.0)), hash21(i + float2(1.0, 1.0)), u.x),
        u.y
    );
}
float fbm3(float2 p) {
    float v = 0.0;
    float a = 0.5;
    for (int i = 0; i < 3; i++) {
        v += a * vnoise(p);
        p = float2(p.x * 1.6 - p.y * 1.2, p.x * 1.2 + p.y * 1.6) + float2(13.7, 29.3);
        a *= 0.5;
    }
    return v;
}
float causticField(float2 p, float t) {
    float n1 = fbm3(p + float2(t * 0.18, -t * 0.14));
    float n2 = fbm3(p * 1.35 + float2(-t * 0.15, t * 0.21) + n1 * 1.2);
    float ridge = 1.0 - abs(n2 - 0.5) * 2.0;
    return pow(clamp(ridge, 0.0, 1.0), 3.0);
}
float filmDither(float2 fc) {
    return (fract(52.9829189 * fract(dot(fc, float2(0.06711056, 0.00583715)))) - 0.5) * 0.012;
}
"""

private const val SHADER_DEEP_STAR_SEA = AGSL_COMMON + """
uniform float2 uResolution;
uniform float uTime;
uniform float2 uTilt;
uniform float4 uTintA;
uniform float4 uTintB;

half4 main(float2 fragCoord) {
    float2 res = max(uResolution, float2(1.0));
    float2 uv = fragCoord / res;
    float aspect = res.x / res.y;
    float2 p = float2((uv.x - 0.5) * aspect, uv.y) + uTilt * 0.06;

    float3 abyss = float3(0.012, 0.036, 0.088);
    float3 midSea = float3(0.022, 0.125, 0.245);
    float3 upperWater = float3(0.048, 0.255, 0.395);
    float3 col = mix(upperWater, midSea, smoothstep(0.0, 0.58, uv.y));
    col = mix(col, abyss, smoothstep(0.45, 1.0, uv.y));

    float depthFade = smoothstep(0.92, 0.02, uv.y);
    float rayAngle = p.x - p.y * 0.22;
    float rayNoise = fbm3(float2(rayAngle * 3.8 + uTime * 0.06, p.y * 1.2 - uTime * 0.08));
    float rayNoise2 = fbm3(float2(rayAngle * 6.4 - uTime * 0.04, p.y * 0.9 + uTime * 0.05));
    float rays = smoothstep(0.38, 0.85, rayNoise) * smoothstep(0.30, 0.80, rayNoise2);
    rays *= exp(-uv.y * 1.85);
    col += mix(float3(0.16, 0.72, 0.92), uTintA.rgb, 0.22) * rays * 0.34;

    float c1 = causticField(p * 2.8 + uTilt * 0.12, uTime * 0.75);
    float c2 = causticField(p * 4.2 - float2(0.0, uTime * 0.10), -uTime * 0.55);
    float caustics = (c1 * 0.65 + c2 * 0.5) * depthFade;
    col += mix(float3(0.24, 0.86, 1.0), uTintB.rgb, 0.2) * caustics * 0.26;

    float bioMist = smoothstep(0.42, 0.86, fbm3(p * 2.1 + float2(uTime * 0.04, -uTime * 0.06)));
    col += float3(0.05, 0.42, 0.58) * bioMist * 0.16 * (1.0 - uv.y * 0.4);

    float vig = 1.0 - smoothstep(0.35, 1.05, length((uv - 0.5) * float2(1.1, 0.9)));
    col *= 0.66 + 0.34 * vig;
    col += filmDither(fragCoord);
    return half4(half3(clamp(col, 0.0, 1.0)), 1.0);
}
"""

private const val SHADER_AFTERGLOW_SHORE = AGSL_COMMON + """
uniform float2 uResolution;
uniform float uTime;
uniform float2 uTilt;
uniform float4 uTintA;
uniform float4 uTintB;

half4 main(float2 fragCoord) {
    float2 res = max(uResolution, float2(1.0));
    float2 uv = fragCoord / res;
    float hy = 0.67 + uTilt.y * 0.025;
    float sunX = 0.5 + sin(uTime * 0.16) * 0.045 - uTilt.x * 0.05;
    float2 sunPos = float2(sunX, hy - 0.065);

    float3 skyTop = float3(0.085, 0.048, 0.145);
    float3 skyMid = float3(0.44, 0.145, 0.265);
    float3 skyLow = float3(0.86, 0.42, 0.24);
    float skyT = clamp(uv.y / max(hy, 0.1), 0.0, 1.0);
    float3 skyCol = mix(skyTop, skyMid, smoothstep(0.05, 0.65, skyT));
    skyCol = mix(skyCol, skyLow, smoothstep(0.58, 1.0, skyT));

    float2 aspectUv = float2((uv.x - sunPos.x) * (res.x / res.y), uv.y - sunPos.y);
    float sunDist = length(aspectUv);
    float sunHalo = exp(-sunDist * 3.8) * 0.55 + exp(-sunDist * 14.0) * 0.45;
    skyCol += float3(1.0, 0.72, 0.42) * sunHalo * smoothstep(hy + 0.08, hy - 0.04, uv.y);

    float cloudWarp = fbm3(float2(uv.x * 2.4 + uTime * 0.022, uv.y * 5.2));
    float cloudBand = fbm3(float2(uv.x * 3.8 - uTime * 0.016, uv.y * 8.5) + cloudWarp * 0.85);
    float cloudMask = smoothstep(0.42, 0.78, cloudBand) * smoothstep(0.05, 0.35, uv.y) * smoothstep(hy, hy - 0.18, uv.y);
    float3 cloudLit = mix(float3(0.28, 0.14, 0.24), float3(1.0, 0.58, 0.38), exp(-abs(uv.x - sunX) * 2.8) * 0.85);
    skyCol = mix(skyCol, cloudLit, cloudMask * 0.52);

    float seaDepth = clamp((uv.y - hy) / max(1.0 - hy, 0.1), 0.0, 1.0);
    float3 seaDeep = mix(float3(0.18, 0.09, 0.17), float3(0.045, 0.032, 0.082), smoothstep(0.0, 0.85, seaDepth));
    float perspY = 1.0 / (seaDepth + 0.055);
    float2 waveCoord = float2((uv.x - sunX) * 4.5 + sin(perspY * 0.4 + uTime * 0.5) * 0.2, perspY * 0.55 - uTime * 0.28);
    float wNoise = vnoise(waveCoord * float2(2.2, 4.0));
    float ripple = smoothstep(0.56, 0.92, wNoise);
    float glitterWidth = mix(0.06, 0.28, seaDepth);
    float sunColumn = exp(-pow((uv.x - sunX) / glitterWidth, 2.0));
    float3 seaCol = seaDeep + float3(1.0, 0.76, 0.46) * ripple * sunColumn * mix(0.75, 0.22, seaDepth);
    seaCol += float3(0.95, 0.45, 0.36) * exp(-seaDepth * 5.5) * 0.22;

    float horizonBlend = smoothstep(hy - 0.012, hy + 0.014, uv.y);
    float3 col = mix(skyCol, seaCol, horizonBlend);
    col += mix(float3(1.0, 0.62, 0.42), uTintA.rgb, 0.18) * exp(-abs(uv.y - hy) * 18.0) * 0.18;

    float vig = 1.0 - smoothstep(0.35, 1.08, length((uv - 0.5) * float2(1.05, 0.92)));
    col *= 0.68 + 0.32 * vig;
    col += filmDither(fragCoord);
    return half4(half3(clamp(col, 0.0, 1.0)), 1.0);
}
"""

private const val SHADER_STREAMING_SHADOWS = AGSL_COMMON + """
uniform float2 uResolution;
uniform float uTime;
uniform float2 uTilt;
uniform float4 uTintA;
uniform float4 uTintB;

float ribbonIntensity(float2 p, float t, float freq, float offset) {
    float warp = fbm3(p * 1.45 + float2(t * 0.11, -t * 0.08) + offset);
    float wave = sin(p.x * freq + p.y * 1.6 + warp * 4.2 + t * 0.35 + offset);
    return pow(clamp(0.5 + 0.5 * wave, 0.0, 1.0), 3.6);
}

half4 main(float2 fragCoord) {
    float2 res = max(uResolution, float2(1.0));
    float2 uv = fragCoord / res;
    float aspect = res.x / res.y;
    float2 centered = (uv - 0.5) * float2(aspect, 1.0) + uTilt * 0.07;

    float c = 0.866;
    float s = -0.5;
    float2 p = float2(centered.x * c - centered.y * s, centered.x * s + centered.y * c);

    float3 colA = mix(float3(0.32, 0.78, 1.0), uTintA.rgb, 0.45);
    float3 colB = mix(float3(0.76, 0.46, 1.0), uTintB.rgb, 0.45);

    float rCh = ribbonIntensity(p + float2(0.022, 0.0), uTime, 3.8, 0.0);
    float gCh = ribbonIntensity(p, uTime, 3.8, 0.0);
    float bCh = ribbonIntensity(p - float2(0.022, 0.0), uTime, 3.8, 0.0);
    float3 prism = float3(rCh, gCh, bCh) * mix(colA, colB, clamp(uv.y * 0.8 + 0.1, 0.0, 1.0));

    float silk2 = ribbonIntensity(p * 1.25, -uTime * 0.8, 2.7, 2.4);
    float veil = smoothstep(0.35, 0.85, fbm3(p * 1.9 + float2(-uTime * 0.07, uTime * 0.05)));

    float3 base = mix(float3(0.028, 0.032, 0.068), float3(0.055, 0.045, 0.105), veil);
    float3 col = base + prism * 0.40 + mix(colB, colA, veil) * silk2 * 0.24;
    col += colA * exp(-abs(centered.y - 0.08 * sin(uTime * 0.3 + centered.x)) * 5.2) * 0.12;

    float vig = 1.0 - smoothstep(0.35, 1.02, length((uv - 0.5) * float2(1.08, 0.92)));
    col *= 0.66 + 0.34 * vig;
    col += filmDither(fragCoord);
    return half4(half3(clamp(col, 0.0, 1.0)), 1.0);
}
"""

private const val SHADER_LIGHT_YEAR_DRIFT = AGSL_COMMON + """
uniform float2 uResolution;
uniform float uTime;
uniform float2 uTilt;
uniform float4 uTintA;
uniform float4 uTintB;

half4 main(float2 fragCoord) {
    float2 res = max(uResolution, float2(1.0));
    float2 uv = fragCoord / res;
    float aspect = res.x / res.y;
    float2 center = float2(0.5, 0.43) + uTilt * 0.05;
    float2 d = (uv - center) * float2(aspect, 1.0);
    float dist = max(length(d), 0.001);
    float angle = atan(d.y, d.x);

    float logR = log(dist + 0.12) * 1.6 - uTime * 0.16;
    float2 polar = float2(cos(angle) * 1.8 + logR * 0.35, sin(angle) * 1.8 - logR * 0.35);
    float neb1 = fbm3(polar + float2(uTime * 0.03, -uTime * 0.02));
    float neb2 = fbm3(polar * 1.9 - float2(uTime * 0.04, 1.7) + neb1 * 0.9);
    float rift = smoothstep(0.35, 0.68, fbm3(polar * 2.4 + 4.1));

    float3 deepVoid = float3(0.012, 0.016, 0.048);
    float3 sapphireGas = mix(float3(0.15, 0.30, 0.72), uTintA.rgb, 0.25);
    float3 violetGas = mix(float3(0.45, 0.24, 0.72), uTintB.rgb, 0.25);
    float nebMask = smoothstep(0.32, 0.84, neb1 * 0.6 + neb2 * 0.4) * (1.0 - rift * 0.55);

    float3 col = deepVoid + mix(sapphireGas, violetGas, neb2) * nebMask * 0.42;
    col += float3(0.55, 0.72, 1.0) * exp(-dist * 3.8) * 0.26;
    col *= 0.75 + 0.25 * (1.0 - smoothstep(0.2, 1.0, dist));

    float starSeed = vnoise(fragCoord * 0.16);
    float microStar = pow(smoothstep(0.84, 0.99, starSeed), 3.0) * (0.5 + 0.5 * sin(uTime * 2.4 + starSeed * 31.0));
    col += float3(0.82, 0.90, 1.0) * microStar * 0.35;
    col += filmDither(fragCoord);
    return half4(half3(clamp(col, 0.0, 1.0)), 1.0);
}
"""

private const val SHADER_NEON_CITY = AGSL_COMMON + """
uniform float2 uResolution;
uniform float uTime;
uniform float2 uTilt;
uniform float4 uTintA;
uniform float4 uTintB;

half4 main(float2 fragCoord) {
    float2 res = max(uResolution, float2(1.0));
    float2 uv = fragCoord / res;
    float hy = 0.56 + uTilt.y * 0.025;

    float3 zenith = float3(0.032, 0.016, 0.088);
    float3 smog = float3(0.14, 0.038, 0.24);
    float skyT = clamp(uv.y / max(hy, 0.1), 0.0, 1.0);
    float3 skyCol = mix(zenith, smog, smoothstep(0.1, 1.0, skyT));

    float fog = fbm3(float2(uv.x * 2.8 + uTime * 0.035 + uTilt.x * 0.08, uv.y * 3.6 - uTime * 0.02));
    float cyanZone = smoothstep(0.32, 0.80, vnoise(float2(uv.x * 3.5 + uTime * 0.04, 1.2)));
    float magentaZone = smoothstep(0.32, 0.80, vnoise(float2(uv.x * 3.1 - uTime * 0.03, 5.7)));
    float3 cyan = float3(0.0, 0.86, 1.0);
    float3 magenta = float3(1.0, 0.24, 0.78);
    float horizonGlow = exp(-abs(uv.y - hy) * 7.0);
    skyCol += (cyan * cyanZone + magenta * magentaZone) * horizonGlow * (0.28 + 0.24 * fog);

    float floorT = clamp((uv.y - hy) / max(1.0 - hy, 0.1), 0.0, 1.0);
    float rippleX = vnoise(float2(uv.x * 26.0, uv.y * 12.0 - uTime * 0.25)) - 0.5;
    float2 reflUv = float2(uv.x + rippleX * 0.035, hy - (uv.y - hy) * 0.65);
    float reflCyan = smoothstep(0.42, 0.88, vnoise(float2(reflUv.x * 5.5 + uTime * 0.05, 1.2)));
    float reflMag = smoothstep(0.42, 0.88, vnoise(float2(reflUv.x * 4.8 - uTime * 0.04, 5.7)));
    float wetGloss = smoothstep(0.25, 0.78, fbm3(float2(uv.x * 6.0, uv.y * 22.0)));
    float3 roadCol = float3(0.026, 0.018, 0.058);
    roadCol += (cyan * reflCyan * 0.85 + magenta * reflMag) * (0.14 + 0.28 * wetGloss) * (1.0 - floorT * 0.65);

    float3 col = mix(skyCol, roadCol, smoothstep(hy - 0.025, hy + 0.025, uv.y));
    float rainSheen = pow(smoothstep(0.55, 0.92, vnoise(float2(uv.x * 42.0 - uv.y * 18.0, uv.y * 16.0 - uTime * 1.4))), 2.0);
    col += mix(cyan, magenta, uv.x) * rainSheen * 0.07;

    float vig = 1.0 - smoothstep(0.35, 1.04, length((uv - 0.5) * float2(1.08, 0.9)));
    col *= 0.66 + 0.34 * vig;
    col += filmDither(fragCoord);
    return half4(half3(clamp(col, 0.0, 1.0)), 1.0);
}
"""

private const val SHADER_WIND_LETTER = AGSL_COMMON + """
uniform float2 uResolution;
uniform float uTime;
uniform float2 uTilt;
uniform float4 uTintA;
uniform float4 uTintB;

half4 main(float2 fragCoord) {
    float2 res = max(uResolution, float2(1.0));
    float2 uv = fragCoord / res;
    float aspect = res.x / res.y;

    float3 shadowPaper = float3(0.115, 0.078, 0.062);
    float3 warmPaper = float3(0.245, 0.172, 0.132);
    float2 lampPos = float2(0.80 + sin(uTime * 0.24) * 0.04 - uTilt.x * 0.06, 0.20 + uTilt.y * 0.05);
    float lampDist = length((uv - lampPos) * float2(aspect, 1.0));
    float lampPool = exp(-lampDist * 1.65) * (0.94 + 0.06 * sin(uTime * 2.1));

    float fiberFine = vnoise(fragCoord * 0.24);
    float fiberCoarse = fbm3(float2(uv.x * 7.0, uv.y * 11.0));
    float teaStain = fbm3(uv * 3.2 + float2(uTime * 0.015, -uTime * 0.01) + uTilt * 0.05);

    float3 col = mix(shadowPaper, warmPaper, clamp(lampPool * 0.78 + 0.22, 0.0, 1.0));
    col += float3(0.95, 0.74, 0.50) * exp(-lampDist * 3.2) * 0.16;
    col *= 0.88 + 0.14 * fiberCoarse + 0.08 * (fiberFine - 0.5);
    col = mix(col, float3(0.145, 0.095, 0.078), smoothstep(0.50, 0.88, teaStain) * 0.28);

    float vig = smoothstep(0.32, 0.98, length((uv - 0.5) * float2(1.06, 0.94)));
    col *= 1.0 - vig * 0.42;
    col += filmDither(fragCoord);
    return half4(half3(clamp(col, 0.0, 1.0)), 1.0);
}
"""

private const val SHADER_STAR_MOON = AGSL_COMMON + """
uniform float2 uResolution;
uniform float uTime;
uniform float2 uTilt;
uniform float4 uTintA;
uniform float4 uTintB;

half4 main(float2 fragCoord) {
    float2 res = max(uResolution, float2(1.0));
    float2 uv = fragCoord / res;
    float aspect = res.x / res.y;
    float2 p = float2(uv.x * aspect, uv.y) + uTilt * 0.04;

    float3 skyTop = float3(0.025, 0.036, 0.115);
    float3 skyMid = float3(0.065, 0.092, 0.225);
    float3 skyBot = float3(0.028, 0.038, 0.110);
    float3 col = mix(skyTop, skyMid, smoothstep(0.0, 0.55, uv.y));
    col = mix(col, skyBot, smoothstep(0.55, 1.0, uv.y));

    float bandCoord = (uv.x * 0.65 + uv.y * 0.75) - 0.72;
    float milkyCore = exp(-bandCoord * bandCoord * 16.0);
    float dust = fbm3(p * 3.1 + float2(uTime * 0.012, -uTime * 0.01));
    float darkLane = smoothstep(0.42, 0.72, fbm3(p * 5.2 + 2.3));
    float3 milkyCol = mix(float3(0.34, 0.45, 0.82), float3(0.95, 0.82, 0.58), dust);
    col += milkyCol * milkyCore * dust * (1.0 - darkLane * 0.55) * 0.34;

    float2 moonCenter = float2(0.80, 0.19) - uTilt * 0.035;
    float moonDist = length((uv - moonCenter) * float2(aspect, 1.0));
    float cloudWisp = fbm3(p * 4.0 + float2(uTime * 0.02, 0.0));
    col += float3(1.0, 0.90, 0.66) * exp(-moonDist * 4.2) * (0.18 + 0.12 * cloudWisp);
    col += float3(0.45, 0.58, 0.92) * exp(-moonDist * 2.0) * 0.14;

    float vig = 1.0 - smoothstep(0.35, 1.06, length((uv - 0.5) * float2(1.06, 0.92)));
    col *= 0.72 + 0.28 * vig;
    col += filmDither(fragCoord);
    return half4(half3(clamp(col, 0.0, 1.0)), 1.0);
}
"""

private const val SHADER_LIME_SODA = AGSL_COMMON + """
uniform float2 uResolution;
uniform float uTime;
uniform float2 uTilt;
uniform float4 uTintA;
uniform float4 uTintB;

half4 main(float2 fragCoord) {
    float2 res = max(uResolution, float2(1.0));
    float2 uv = fragCoord / res;
    float aspect = res.x / res.y;
    float2 p = float2(uv.x * aspect, uv.y) + uTilt * 0.06;

    float3 deepMint = float3(0.024, 0.135, 0.098);
    float3 emerald = float3(0.055, 0.275, 0.175);
    float3 sunLime = float3(0.42, 0.82, 0.22);

    float sunSweep = exp(-length((uv - float2(0.28 + sin(uTime * 0.22) * 0.08, 0.22)) * float2(aspect, 1.0)) * 1.8);
    float3 col = mix(deepMint, emerald, smoothstep(0.95, 0.15, uv.y) * 0.75 + 0.25 * sunSweep);

    float c1 = causticField(p * 3.1 + float2(0.0, uTime * 0.08), uTime * 0.9);
    float c2 = causticField(p * 4.6 - float2(uTime * 0.05, 0.0), -uTime * 0.65);
    float liquidGlow = smoothstep(0.30, 0.86, fbm3(p * 2.4 + float2(uTime * 0.05, -uTime * 0.09)));

    col += sunLime * (c1 * 0.26 + c2 * 0.18) * (0.45 + 0.55 * sunSweep);
    col += float3(0.14, 0.72, 0.52) * liquidGlow * 0.16;

    float vig = 1.0 - smoothstep(0.35, 1.05, length((uv - 0.5) * float2(1.08, 0.92)));
    col *= 0.68 + 0.32 * vig;
    col += filmDither(fragCoord);
    return half4(half3(clamp(col, 0.0, 1.0)), 1.0);
}
"""

private const val SHADER_MONET_GARDEN = AGSL_COMMON + """
uniform float2 uResolution;
uniform float uTime;
uniform float2 uTilt;
uniform float4 uTintA;
uniform float4 uTintB;

half4 main(float2 fragCoord) {
    float2 res = max(uResolution, float2(1.0));
    float2 uv = fragCoord / res;
    float aspect = res.x / res.y;
    float2 p = float2(uv.x * aspect, uv.y) + uTilt * 0.055;

    float ripple = fbm3(float2(p.x * 2.2 + uTime * 0.04, p.y * 5.2 - uTime * 0.03));
    float2 brushUv = float2(p.x * 16.0 + ripple * 3.4, p.y * 34.0 + ripple * 1.8);
    float dab = vnoise(brushUv) * 0.65 + vnoise(brushUv * 2.1 + 7.4) * 0.35;

    float3 pondNavy = float3(0.068, 0.098, 0.175);
    float3 lilySage = float3(0.16, 0.34, 0.28);
    float3 wisteria = float3(0.29, 0.24, 0.45);
    float3 waterRose = mix(float3(0.46, 0.25, 0.36), uTintA.rgb * 0.58, 0.45);

    float w1 = smoothstep(0.32, 0.78, fbm3(p * 1.9 + float2(0.0, uTime * 0.025)));
    float w2 = smoothstep(0.35, 0.80, fbm3(p * 2.5 + float2(3.1, -uTime * 0.02)));
    float3 col = mix(pondNavy, lilySage, w1 * 0.68);
    col = mix(col, wisteria, w2 * 0.56);
    float rosePool = exp(-length((uv - float2(0.55 + sin(uTime * 0.18) * 0.06, 0.42)) * float2(aspect, 1.0)) * 2.3);
    col += waterRose * rosePool * 0.42;

    float impasto = smoothstep(0.38, 0.86, dab);
    col *= 0.82 + 0.32 * impasto;
    col += mix(float3(0.56, 0.84, 0.72), uTintB.rgb * 0.7, 0.35) * pow(impasto, 2.5) * 0.14;

    float vig = 1.0 - smoothstep(0.35, 1.05, length((uv - 0.5) * float2(1.06, 0.92)));
    col *= 0.68 + 0.32 * vig;
    col += filmDither(fragCoord);
    return half4(half3(clamp(col, 0.0, 1.0)), 1.0);
}
"""

private const val SHADER_FADED_FILM = AGSL_COMMON + """
uniform float2 uResolution;
uniform float uTime;
uniform float2 uTilt;
uniform float4 uTintA;
uniform float4 uTintB;

half4 main(float2 fragCoord) {
    float2 res = max(uResolution, float2(1.0));
    float2 uv = fragCoord / res;
    float aspect = res.x / res.y;

    float cadenceTime = floor(uTime * 18.0) * 0.055;
    float flicker = 0.95 + 0.05 * sin(uTime * 9.5 + vnoise(float2(cadenceTime, 1.0)) * 6.28);

    float3 darkStock = float3(0.075, 0.062, 0.048);
    float3 warmMid = float3(0.168, 0.132, 0.095);
    float cloud = fbm3(float2(uv.x * 2.2 * aspect, uv.y * 2.2) + float2(uTime * 0.015, 0.0) + uTilt * 0.04);
    float3 col = mix(darkStock, warmMid, clamp(cloud * 0.85 + 0.15, 0.0, 1.0)) * flicker;

    float2 leakPos = float2(0.08 + 0.06 * sin(uTime * 0.25), 0.32 + 0.18 * cos(uTime * 0.19));
    float leakDist = length((uv - leakPos) * float2(aspect * 0.8, 1.0));
    float leak = exp(-leakDist * 2.4) * (0.55 + 0.45 * sin(uTime * 0.42));
    col += float3(0.95, 0.48, 0.18) * leak * 0.26;

    float2 leakPos2 = float2(0.94, 0.72 + 0.12 * sin(uTime * 0.21));
    float leak2 = exp(-length((uv - leakPos2) * float2(aspect, 1.0)) * 3.0);
    col += float3(0.98, 0.74, 0.36) * leak2 * 0.18;

    float emulsionGrain = hash21(fragCoord * 0.75 + float2(cadenceTime * 47.0, cadenceTime * 23.0)) - 0.5;
    col += emulsionGrain * 0.042;

    float vig = 1.0 - smoothstep(0.32, 0.98, length((uv - 0.5) * float2(1.06, 0.92)));
    col *= 0.58 + 0.42 * vig;
    return half4(half3(clamp(col, 0.0, 1.0)), 1.0);
}
"""

private const val SHADER_TOKYO_SKY = AGSL_COMMON + """
uniform float2 uResolution;
uniform float uTime;
uniform float2 uTilt;
uniform float4 uTintA;
uniform float4 uTintB;

// A continuous strip of distant offices. Sample the same skyline below the
// horizon with a broken vertical stretch for reflections on asphalt and water.
float3 city(float3 sky, float2 p, float seed, float depth) {
    float x = p.x * (16.0 + depth * 7.0) + seed;
    float id = floor(x);
    float u = fract(x);
    float h = hash21(float2(id,seed));
    float high = (0.028 + 0.155 * h*h) * (1.0 - 0.32 * depth);
    float top = high + step(0.26, u) * step(u, 0.71) * 0.011 * step(0.56,h);
    float mask = (1.0 - smoothstep(top, top+0.0015,p.y)) * step(0.035,u);
    float3 wall = mix(uTintA.rgb * 0.31, uTintB.rgb, 0.22 + 0.38*depth + 0.08*h);
    wall *= 0.82 + 0.18 * step(0.24,u);
    float2 win = float2(u*7.0, p.y*142.0);
    float lit = hash21(floor(win) + float2(id*17.0,seed));
    float lights = step(0.69,lit) * step(0.38,fract(win.x)) * step(0.64,fract(win.y));
    wall += mix(float3(0.5,0.8,0.93), float3(1.0,0.64,0.36),step(0.87,lit)) * lights * (0.11+0.55*uTintB.a);
    return mix(sky,wall,mask);
}

half4 main(float2 fragCoord) {
    float2 res = max(uResolution,float2(1.0));
    float2 uv = fragCoord/res;
    float aspect = res.x/res.y;
    float wide = smoothstep(0.72,1.6,aspect);
    float horizon = mix(0.625,0.595,wide) + uTilt.y*0.018;
    float2 p = float2((uv.x-0.5)*aspect + uTilt.x*0.014, horizon-uv.y);
    float day = uTintA.a;
    float night = uTintB.a;
    float dusk = (1.0-smoothstep(0.28,0.86,day))*(1.0-smoothstep(0.45,1.0,night));
    float2 sun = float2((0.18-0.31*wide)*aspect,0.123+0.18*day+0.235*night*night);
    float3 light = mix(float3(1.0,0.72,0.45),float3(1.0,0.98,0.85),day);
    light = mix(light,float3(0.76,0.91,1.0),night*night);
    float3 col;
    if (p.y >= 0.0) {
        float vertical = smoothstep(0.0,0.60,p.y);
        float3 middle = mix(uTintB.rgb,uTintA.rgb,0.51) + float3(0.09,0.015,0.095)*dusk;
        col = mix(uTintB.rgb,middle,smoothstep(0.0,0.245,p.y));
        col = mix(col,uTintA.rgb,smoothstep(0.19,0.62,p.y));
        float dist = length(p-sun);
        col += light * (0.36*exp(-dist*6.0)+0.31*exp(-dist*28.0)) * (1.0-0.62*night);
        float disc = (0.025+0.007*dusk)*min(1.0,aspect*1.8);
        col = mix(col,light+0.11,1.0-smoothstep(disc,disc+1.4/res.y,dist));
        // Wind shears the cloud banks into long, sunlit edges.
        float2 q = float2(p.x*2.7+0.009*uTime, p.y*13.0+p.x*0.65);
        float vapor = fbm3(q) + 0.15*vnoise(q*float2(2.0,5.0));
        float cloud = smoothstep(0.42,0.76,vapor)*(1.0-vertical*0.8);
        float3 shade = mix(uTintA.rgb,uTintB.rgb,0.25+0.23*day);
        float rim = 1.0 - smoothstep(0.0,0.17,abs(vapor-0.56));
        col = mix(col, mix(shade,light,rim*(0.2+0.66*exp(-dist*4.0))), cloud*0.53);
        float2 grid = p*62.0;
        float star = hash21(floor(grid));
        float r = length(fract(grid)-float2(0.22+0.52*star,0.32+0.39*fract(star*83.0)));
        col += smoothstep(0.977,1.0,star)*(1.0-smoothstep(0.0,0.095,r))*night*night*vertical;
        float dx = abs(p.x + 0.11*aspect);
        float ridge = 0.065 + 0.041*fbm3(float2(p.x*8.0,1.0));
        float peak = 0.168 - 0.44*max(0.0,dx-0.012) + 0.003*vnoise(p*120.0);
        float3 mountain = mix(uTintA.rgb,uTintB.rgb,0.53);
        mountain += light*smoothstep(0.134,0.166,p.y+0.014*vnoise(p*90.0))*0.27*(1.0-night);
        col = mix(col,mountain,0.66*(1.0-smoothstep(max(peak,ridge),max(peak,ridge)+0.003,p.y)));
    } else {
        float t = -p.y;
        float ripple = vnoise(float2(p.x*28.0,t*280.0+uTime*0.59))-0.5;
        p.x += ripple*(0.018+0.18*t);
        float streak = vnoise(float2(p.x*68.0,t*3.0));
        p.y = t*(0.18+0.52*streak) + 0.008*ripple;
        col = mix(uTintB.rgb,uTintA.rgb,0.66);
        col = city(col,p,29.0,1.0);
        col = city(col,p,7.0,0.0);
        col += light*exp(-abs(p.x-sun.x)*22.0)*(0.28+ripple*0.35);
        col = mix(float3(0.032,0.053,0.086),col,(0.66+0.24*ripple)*(1.0-smoothstep(0.0,0.54,t)));
        return half4(half3(col+filmDither(fragCoord)),1.0);
    }
    col = city(col,p,29.0,1.0);
    col = city(col,p,7.0,0.0);
    col = mix(col,uTintB.rgb,0.36*exp(-p.y*14.0));
    return half4(half3(clamp(col+filmDither(fragCoord),0.0,1.0)),1.0);
}
"""

internal fun agslShaderSourceForLyricTheme(theme: LyricTheme): String? = when (theme) {
    LyricTheme.BLUR -> null
    LyricTheme.DEEP_STAR_SEA -> SHADER_DEEP_STAR_SEA
    LyricTheme.AFTERGLOW_SHORE -> SHADER_AFTERGLOW_SHORE
    LyricTheme.STREAMING_SHADOWS -> SHADER_STREAMING_SHADOWS
    LyricTheme.LIGHT_YEAR_DRIFT -> SHADER_LIGHT_YEAR_DRIFT
    LyricTheme.NEON_CITY -> SHADER_NEON_CITY
    LyricTheme.WIND_LETTER -> SHADER_WIND_LETTER
    LyricTheme.STAR_MOON -> SHADER_STAR_MOON
    LyricTheme.LIME_SODA -> SHADER_LIME_SODA
    LyricTheme.MONET_GARDEN -> SHADER_MONET_GARDEN
    LyricTheme.FADED_FILM -> SHADER_FADED_FILM
    LyricTheme.TOKYO_CITYSCAPE -> SHADER_TOKYO_SKY
}

internal class LyricThemeShaderRenderer(source: String) {
    private val shader = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        runCatching { RuntimeShader(source) }.getOrNull()
    } else {
        null
    }
    private val paint = shader?.let {
        Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = it }
    }

    val isAvailable: Boolean get() = shader != null && paint != null

    fun draw(
        scope: DrawScope,
        time: Float,
        tilt: Offset,
        tintA: Color,
        tintB: Color,
    ): Boolean {
        val activeShader = shader ?: return false
        val activePaint = paint ?: return false
        activeShader.setFloatUniform("uResolution", scope.size.width.coerceAtLeast(1f), scope.size.height.coerceAtLeast(1f))
        activeShader.setFloatUniform("uTime", time)
        activeShader.setFloatUniform("uTilt", tilt.x, tilt.y)
        activeShader.setFloatUniform("uTintA", tintA.red, tintA.green, tintA.blue, tintA.alpha)
        activeShader.setFloatUniform("uTintB", tintB.red, tintB.green, tintB.blue, tintB.alpha)
        scope.drawIntoCanvas { canvas ->
            canvas.nativeCanvas.drawRect(0f, 0f, scope.size.width, scope.size.height, activePaint)
        }
        return true
    }
}
