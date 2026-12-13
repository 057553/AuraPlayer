package btm.m.auraplayer.ui.player

import android.graphics.RuntimeShader
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.*
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Constraints
import btm.m.auraplayer.playback.DayPart
import btm.m.auraplayer.playback.WeatherSettings
import btm.m.auraplayer.playback.WeatherStyle
import kotlin.math.roundToInt

// Soft atmospheric structure has a lower spatial frequency than the foreground precipitation.
@Composable
internal fun WeatherSky(
    settings: WeatherSettings,
    part: DayPart,
    dark: Boolean,
    surface: Color,
    time: () -> Float,
    drift: () -> Float,
    foreground: Boolean,
    reveal: Float,
    coverTop: Float,
    coverHeight: Float,
) {
    val shader = remember { runCatching { RuntimeShader(WEATHER_SKY) }.getOrNull() }
    val brush = remember(shader) { shader?.let { ShaderBrush(it) } }
    val kind = when (settings.style) {
        WeatherStyle.SUN -> 0f
        WeatherStyle.CLOUD -> 1f
        WeatherStyle.MIST -> 2f
        WeatherStyle.STARS -> 3f
        WeatherStyle.DRIZZLE -> 4f
        WeatherStyle.RAIN -> 5f
        WeatherStyle.STORM -> 6f
        WeatherStyle.SNOW -> 7f
        WeatherStyle.SLEET -> 8f
        WeatherStyle.OFF -> return
    }
    Canvas(Modifier.layout { measurable, constraints ->
        val w = constraints.maxWidth
        val h = constraints.maxHeight
        val maxEdge = if (foreground) 320f else 640f
        val ratio = minOf(1f, maxEdge / maxOf(w, h).coerceAtLeast(1))
        val layer = measurable.measure(Constraints.fixed((w * ratio).roundToInt().coerceAtLeast(1), (h * ratio).roundToInt().coerceAtLeast(1)))
        layout(w, h) {
            layer.placeWithLayer(0, 0) {
                transformOrigin = TransformOrigin(0f, 0f)
                scaleX = w.toFloat() / layer.width
                scaleY = h.toFloat() / layer.height
                compositingStrategy = CompositingStrategy.Offscreen
            }
        }
    }) {
        if (shader == null || brush == null || !drawContext.canvas.nativeCanvas.isHardwareAccelerated) {
            if (foreground) return@Canvas
            val tint = when (settings.style) {
                WeatherStyle.SUN -> Color(0xFFFFCB86)
                WeatherStyle.STARS, WeatherStyle.STORM -> Color(0xFF122647)
                else -> Color(0xFFB6D4EA)
            }
            drawRect(Brush.verticalGradient(listOf(lerp(tint, surface, .25f), Color.Transparent)), alpha = settings.opacity * .0015f)
            return@Canvas
        }
        shader.setFloatUniform("res", size.width, size.height)
        shader.setFloatUniform("surfaceTint", surface.red, surface.green, surface.blue)
        shader.setFloatUniform("front", if (foreground) reveal else 0f)
        shader.setFloatUniform("cover", coverTop, coverHeight)
        shader.setFloatUniform("motion", time(), drift())
        shader.setFloatUniform("style", kind, part.ordinal.toFloat(), if (dark) 1f else 0f)
        shader.setFloatUniform("tuning", settings.density / 100f, settings.size / 100f, settings.opacity / 100f)
        drawRect(brush)
    }
}

// Two independently advected cloud fields. A second sample toward the light estimates self-shadow.
private const val WEATHER_SKY = """
uniform float2 res;
uniform float2 motion;
uniform float3 style;
uniform float3 tuning;
uniform float3 surfaceTint;
uniform float front;
uniform float2 cover;

float hash21(float2 p) {
    float3 q = fract(float3(p.xyx) * float3(.1031, .1030, .0973));
    q += dot(q, q.yzx + 33.33);
    return fract((q.x + q.y) * q.z);
}
float noise2(float2 p) {
    float2 i = floor(p), f = fract(p);
    f = f*f*(3.0-2.0*f);
    return mix(mix(hash21(i),hash21(i+float2(1,0)),f.x),
               mix(hash21(i+float2(0,1)),hash21(i+float2(1,1)),f.x),f.y);
}
float2 octave(float2 p) { return float2(1.65*p.x + 1.21*p.y, 1.65*p.y - 1.21*p.x) + 11.73; }
float vapour(float2 p) {
    float v = .51*noise2(p);
    p = octave(p); v += .255*noise2(p);
    p = octave(p); v += .13*noise2(p);
    p = octave(p); v += .067*noise2(p);
    return v + .038*noise2(octave(p));
}
half4 main(float2 xy) {
    float2 uv = xy / res;
    float2 aspect = res / min(res.x,res.y);
    float2 p = (uv-.5)*aspect;
    float k = style.x, hour = style.y, dark = style.z;
    float time = motion.x, wind = motion.y;
    float amount = tuning.x, zoom = tuning.y;
    float dusk = hour == 2.0 ? 1.0 : 0.0;
    float early = hour == 0.0 ? 1.0 : 0.0;
    float night = k == 3.0 || (hour == 3.0 && k != 0.0) ? 1.0 : 0.0;
    float wet = k >= 4.0 ? 1.0 : 0.0;
    float storm = k == 6.0 ? 1.0 : 0.0;
    float snow = k >= 7.0 ? 1.0 : 0.0;
    float2 sun = float2(.73 - .46*early, .23 + .23*(early+dusk));
    float2 s = (uv-sun)*aspect;
    float dist = length(s);
    float3 zenith = mix(float3(.095,.39,.74),float3(.32,.29,.57),dusk+early);
    float3 horizon = mix(float3(.81,.92,.98),float3(1.,.53,.30),dusk);
    horizon = mix(horizon,float3(1.,.775,.65),early);
    zenith = mix(zenith,float3(.022,.045,.16),night);
    horizon = mix(horizon,float3(.19,.34,.57),night);
    zenith = mix(zenith,mix(float3(.16,.29,.425),float3(.52,.66,.79),snow),wet*.83);
    horizon = mix(horizon,mix(float3(.57,.69,.76),float3(.91,.95,1.),snow),wet*.86);
    float3 col = mix(zenith,horizon,smoothstep(-.12,.98,uv.y));
    float2 q = p / sqrt(zoom);
    float flow = .044*time + wind*.25;
    if (front > 0. && wet > .5) {
        float y = (uv.y-cover.x)/max(.01,cover.y);
        if (y < .33 || y > 1.17) return half4(0.);
        float2 bank = float2(q.x*2.1-flow*1.9, y*3.2+.024*time);
        float billow = vapour(bank);
        float wisp = vapour(bank*float2(1.8,2.6) + float2(-flow,1.7*billow));
        float crest = y + .54*(billow-.5) + .22*(wisp-.5);
        float mask = smoothstep(.33,.57,y)*smoothstep(.44,.79,crest)*(1.-smoothstep(.87,1.17,y));
        float3 fog = mix(float3(.16,.20,.28),float3(.35,.40,.48),wisp);
        fog = mix(fog,float3(.78,.84,.91),(.36*snow+.64*(1.-night)));
        float opacity = front*tuning.z*mask*(.08+.35*smoothstep(.27,.78,billow));
        return half4(mix(fog,surfaceTint,.18)*opacity,opacity);
    }
    if (front > 0.) {
        float band = vapour(q*float2(2.2,5.4) + float2(-flow*2.6, .06*time));
        float3 tint = mix(float3(.92,.96,1.),surfaceTint,.16);
        float haze = smoothstep(.42,.81,band)*(.18+.14*uv.y);
        if (k == 0.) {
            float ray = (s.x + (early-.5)*.65*s.y) / (.35+abs(s.y));
            haze = (.07+.31*smoothstep(.36,.88,noise2(float2(ray*9.+flow*2.,band))))
                * smoothstep(-.13,.13,s.y) * exp(-1.8*abs(ray));
            tint = mix(float3(1.,.96,.8),float3(1.,.71,.43),early+dusk);
        } else if (k == 1.) {
            haze *= .67;
        }
        float opacity = front*tuning.z*haze*(1.-smoothstep(.46,.84,uv.y));
        return half4(tint*opacity,opacity);
    }
    // Only local details should interrupt the artwork. Keep the sky itself translucent.
    float coverage = 0.;
    if (k == 3.0) {
        float band = q.x + q.y*.78 - .018*wind;
        float dust = vapour(q*3.6 + float2(.008*time,24.));
        float veil = exp(-5.0*abs(band+.45*dust-.18))*dust;
        col += float3(.32,.27,.52)*veil*amount + float3(.035,.09,.12)*dust;
        float r = .055 * sqrt(zoom);
        float crescent = (1.-smoothstep(r-.003,r+.003,dist))*smoothstep(r-.002,r+.002,length(s+float2(.45,.34)*r));
        col += float3(.26,.31,.42)*exp(-dist*11.0);
        col = mix(col,float3(.965,.96,.91),crescent);
        coverage = .075 + .22*veil + .52*crescent + .13*exp(-dist*11.);
    } else if (k == 2.0) {
        float mist = vapour(q*float2(1.8,6.3)+float2(-flow,3.4));
        float nearFog = vapour(q*float2(2.6,9.)+float2(.37-1.8*flow,1.3*mist));
        float fog = smoothstep(.25,.86,.55*mist+.45*nearFog+.22*uv.y);
        col = mix(col*.74,float3(.84,.90,.94),fog);
        coverage = .24*fog*sqrt(amount)*(1.-.6*nearFog);
    } else {
        float2 a = q * float2(2.1,3.65) + float2(8.7-flow,3.1+.012*time);
        float high = vapour(a*.70+float2(.66*flow,17.2));
        float2 b = a + float2(high,.37*high);
        float n = vapour(b);
        float away = vapour(b + .085*normalize(-s+float2(.001,-.21)));
        float fill = .16*(1.-smoothstep(.0,.65,uv.y)) + .08*(amount-1.0);
        float edge = (k == 0.0 ? .755 : .545) - .14*wet - .07*storm;
        float cloud = smoothstep(edge-.105,edge+.09,n+fill);
        float glow = exp(-dist*3.7);
        float rim = clamp(.58+3.1*(n-away)-1.55*(n+fill-edge)+.29*glow,0.,1.);
        float3 shade = mix(float3(.39,.53,.70),float3(.21,.31,.42),wet);
        float3 light = mix(float3(1.,.995,.955),float3(1.,.715,.51),dusk+.47*early);
        shade *= 1.-.65*night;
        light = mix(light,float3(.55,.67,.84),night);
        float3 clouds = mix(shade,light,rim);
        col = mix(col,light,.45*smoothstep(.48,.76,high));
        float sunPower = (1.-wet)*(1.-night);
        float transmission = 1.-smoothstep(.35,.95,cloud);
        float silver = 4.*cloud*(1.-cloud)*rim;
        clouds += light*silver*(.12+.56*glow)*sunPower;
        float ray = (s.x+.33*s.y) / (.60+abs(s.y));
        float shafts = noise2(float2(ray*16.+flow*.8,7.))*.68 + noise2(float2(ray*47.+flow,1.))*.32;
        float beams = shafts*smoothstep(-.08,.32,s.y)*(1.-.65*uv.y);
        col += light*sunPower*(.68*glow + .23*beams*transmission);
        col = mix(col,clouds,cloud*.96);
        if (k == 0.0) {
            float disc = 1.-smoothstep(.062*sqrt(zoom),.069*sqrt(zoom),dist);
            col = mix(col,float3(1.,.99,.88),disc*transmission);
            col += float3(.7,.48,.24)*exp(-dist*12.)*transmission;
            coverage = .025 + .28*glow + .48*disc*transmission + .15*cloud + .14*beams;
        } else {
            coverage = .02 + (.19-.13*wet)*cloud + .12*silver + .04*high;
        }
        if (wet > .5) {
            float curtain = noise2(float2(uv.x*32.+flow+uv.y*storm*9.,.4*time));
            col = mix(col,horizon,.18*curtain+.14*uv.y);
            col *= (.88+.12*snow-.36*storm)*(1.-night*.46);
            float3 slate = mix(float3(.102,.129,.188),float3(.141,.184,.267),uv.y);
            float3 bank = mix(slate,float3(.35,.40,.48),rim*cloud*(1.-smoothstep(.24,.73,uv.y)));
            col = mix(col,bank,night*(1.-.55*snow));
            coverage += .045*storm*curtain;
        }
    }
    float lower = smoothstep(.32,.98,uv.y);
    col = mix(col, surfaceTint, .13 + .07*dark + .19*lower);
    float alpha = min(coverage,.48)*tuning.z*(1.-.72*lower);
    return half4(clamp(col,0.,1.)*alpha,alpha);
}
"""
