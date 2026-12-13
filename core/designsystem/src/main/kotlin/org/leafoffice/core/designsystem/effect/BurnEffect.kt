package org.leafoffice.core.designsystem.effect

import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.os.Build
import android.provider.Settings
import androidx.annotation.RequiresApi
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext

/**
 * Burns the content away, starting at [origin] and spreading outwards along a noisy front with a
 * glowing ember edge and a scorched band ahead of it. Burnt areas become transparent, revealing
 * whatever is underneath.
 *
 * Runs entirely on the GPU as an AGSL shader (Android 13+). The animated [progress] is read inside
 * `graphicsLayer`, so each frame only updates the layer; nothing recomposes. Older Android versions
 * get a fade-and-shrink fallback.
 *
 * @param progress 0 = untouched, 1 = fully burnt.
 * @param origin where the fire starts, in this element's coordinates; defaults to the top-right corner.
 */
@Composable
fun Modifier.burnAway(
    progress: () -> Float,
    origin: () -> Offset = { Offset.Unspecified },
): Modifier =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        this.then(shaderBurn(progress, origin))
    } else {
        this.graphicsLayer {
            val p = progress().coerceIn(0f, 1f)
            alpha = 1f - p
            val s = 1f - 0.06f * p
            scaleX = s
            scaleY = s
        }
    }

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
@Composable
private fun shaderBurn(progress: () -> Float, origin: () -> Offset): Modifier {
    val shader = remember { RuntimeShader(BURN_SHADER) }
    return Modifier.graphicsLayer {
        val p = progress()
        if (p <= 0f) {
            renderEffect = null
            return@graphicsLayer
        }
        val o = origin().takeIf { it.isSpecified } ?: Offset(size.width, 0f)
        shader.setFloatUniform("size", size.width, size.height)
        shader.setFloatUniform("origin", o.x, o.y)
        shader.setFloatUniform("progress", p)
        renderEffect = RenderEffect.createRuntimeShaderEffect(shader, "content").asComposeRenderEffect()
    }
}

/** True when the user turned animations off in system settings; skip decorative motion then. */
@Composable
fun rememberReducedMotion(): Boolean {
    val context = LocalContext.current
    return remember(context) {
        Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
    }
}

private const val BURN_SHADER = """
uniform shader content;
uniform float2 size;
uniform float2 origin;
uniform float progress;

float hash(float2 p) {
    return fract(sin(dot(p, float2(127.1, 311.7))) * 43758.5453);
}

float noise(float2 p) {
    float2 i = floor(p);
    float2 f = fract(p);
    float2 u = f * f * (3.0 - 2.0 * f);
    return mix(mix(hash(i), hash(i + float2(1.0, 0.0)), u.x),
               mix(hash(i + float2(0.0, 1.0)), hash(i + float2(1.0, 1.0)), u.x), u.y);
}

float fbm(float2 p) {
    float v = 0.0;
    float a = 0.5;
    for (int i = 0; i < 4; i++) {
        v += a * noise(p);
        p *= 2.04;
        a *= 0.5;
    }
    return v;
}

// Compiz/KDE-inspired window burn: upward-licking flame tongues sweep from the bottom edge
// (biased slightly by origin), with heat-wave shimmer ahead of the front and rising embers.
half4 main(float2 coord) {
    float2 uv = coord / max(size, float2(1.0));
    float2 origUv = origin / max(size, float2(1.0));

    // Upward-scrolling multi-scale flame tongues.
    float flameScroll = progress * 4.5;
    float tongues = fbm(float2(coord.x / 95.0, coord.y / 140.0 + flameScroll)) * 0.65
                  + fbm(float2(coord.x / 28.0, coord.y / 48.0 + flameScroll * 1.8)) * 0.35;

    // Bottom-up sweep (1.0 at bottom -> 0.0 at top) with subtle horizontal bias from close button.
    float bottomSweep = 1.0 - uv.y;
    float horizBias = 1.0 - abs(uv.x - origUv.x) * 0.18;
    float field = bottomSweep * 0.72 * horizBias + tongues * 0.34;

    float front = progress * 1.18 - 0.06;
    float edge = field - front;

    // Rising ember sparks in the already-burnt region.
    if (edge < 0.0) {
        float2 sparkGrid = float2(coord.x / 26.0, (coord.y + progress * 420.0) / 26.0);
        float2 cell = floor(sparkGrid);
        float2 cellUv = fract(sparkGrid) - 0.5;
        float rnd = hash(cell);
        float spark = 0.0;
        if (rnd > 0.78) {
            float2 jitter = float2(hash(cell + 13.7) - 0.5, hash(cell + 29.3) - 0.5) * 0.55;
            float d = length(cellUv - jitter);
            float life = smoothstep(-0.28, -0.01, edge);
            spark = smoothstep(0.18, 0.02, d) * life;
        }
        float3 emberCol = mix(float3(1.0, 0.28, 0.02), float3(1.0, 0.85, 0.35), rnd);
        return half4(half3(emberCol * spark), half(spark * 0.9));
    }

    // Heat-wave distortion just ahead of the flame front.
    float heatZone = 1.0 - smoothstep(0.0, 0.14, edge);
    float2 shimmer = float2(
        sin(coord.y * 0.08 + progress * 24.0) * 6.0 * heatZone,
        -cos(coord.x * 0.06 + progress * 18.0) * 3.0 * heatZone
    );
    float4 c = float4(content.eval(clamp(coord + shimmer, float2(0.0), size - 1.0)));

    // Blackbody fire ramp + charred soot band ahead of the flame.
    float flameWidth = 0.055;
    float flame = 1.0 - smoothstep(0.0, flameWidth, edge);
    float scorch = 1.0 - smoothstep(flameWidth, flameWidth * 2.6, edge);

    float3 soot = float3(0.08, 0.04, 0.02) * c.a;
    float3 rgb = mix(c.rgb, soot, scorch * 0.9);

    float3 redOrange = float3(0.96, 0.22, 0.02);
    float3 amberYellow = float3(1.0, 0.68, 0.12);
    float3 whiteHot = float3(1.0, 0.96, 0.72);
    float3 fire = mix(redOrange, amberYellow, smoothstep(0.15, 0.65, flame));
    fire = mix(fire, whiteHot, smoothstep(0.65, 1.0, flame));

    rgb = mix(rgb, fire, flame);
    return half4(half3(rgb), half(max(c.a, flame)));
}
"""
