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
    for (int i = 0; i < 5; i++) {
        v += a * noise(p);
        p *= 2.03;
        a *= 0.5;
    }
    return v;
}

half4 main(float2 coord) {
    // Burn order: distance from the origin, roughened by noise so the front is one ragged line.
    // Coarse noise bends the front; a little fine noise frays its edge.
    float n = fbm(coord / 160.0) * 0.7 + fbm(coord / 36.0) * 0.3;
    float field = distance(coord, origin) / length(size) * 0.82 + n * 0.2;
    float front = progress * 1.06 - 0.03;
    float edge = field - front;
    if (edge < 0.0) {
        return half4(0.0);
    }

    float4 c = float4(content.eval(coord));
    const float band = 0.022;
    float glow = 1.0 - smoothstep(0.0, band, edge);          // 1 right at the fire front
    float scorch = 1.0 - smoothstep(band, band * 3.0, edge);  // charring just ahead of it

    float3 charred = float3(0.22, 0.11, 0.04) * c.a;
    float3 rgb = mix(c.rgb, charred, scorch * 0.85);
    float3 fire = mix(float3(0.95, 0.30, 0.02), float3(1.0, 0.86, 0.38), glow * glow);
    rgb = mix(rgb, fire, glow);
    return half4(half3(rgb), half(max(c.a, glow)));
}
"""
