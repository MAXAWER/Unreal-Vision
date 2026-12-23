package com.unrealvision.ui

import android.graphics.RuntimeShader
import android.os.Build
import androidx.annotation.RequiresApi
import kotlin.math.ln
import kotlin.math.min

/**
 * The two programs that make glass, compiled once and shared by every pane: what is set on them is
 * copied when they are drawn or made into an effect, so they can be set again for the next pane.
 *
 * Both know the pane's outline as a distance (negative inside) with its direction: a rectangle
 * whose corners are the quarter of a superellipse, so that the curve grows out of the sides.
 */
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
class GlassShaders {
    /** Bends and tones the blurred backdrop: the optics of the pane. */
    val lens = RuntimeShader(OUTLINE + LENS)

    /** The pane's own light: body, rim, glow, grain. */
    val skin = RuntimeShader(OUTLINE + SKIN)

    companion object {
        /** How far a corner of [radius] reaches along the sides of a pane [short] on its short side. */
        fun reach(radius: Float, short: Float): Float {
            val limit = short / 2
            val r = min(radius, limit)
            val long = min(r * REACH, limit)
            return if (long < r * 1.06f) r else long
        }

        /** The superellipse exponent that makes a corner reaching [reach] pass the diagonal where an arc of [radius] does. */
        fun exponent(radius: Float, short: Float, reach: Float): Float {
            val r = min(radius, short / 2)
            if (r <= 0f || reach <= r * 1.001f) return 2f
            return (-ln(2.0) / ln(1 - 0.29289 * r / reach)).toFloat()
        }

        private const val REACH = 1.4f

        private const val OUTLINE = """
uniform float2 size;
uniform float2 corner;

float3 outline(float2 p) {
    float2 q = abs(p) - (size * 0.5 - corner.x);
    float2 s = float2(p.x < 0.0 ? -1.0 : 1.0, p.y < 0.0 ? -1.0 : 1.0);
    if (q.x > 0.0 && q.y > 0.0) {
        float2 m = q / corner.x;
        float2 a = pow(m, float2(corner.y - 1.0));
        float sum = a.x * m.x + a.y * m.y;
        float far = pow(sum, 1.0 / corner.y);
        // Divided by the slope of the norm, so that a line along the edge is equally wide all round.
        float slope = length(a) * pow(sum, 1.0 / corner.y - 1.0);
        return float3(s * normalize(a), (far - 1.0) * corner.x / max(slope, 0.5));
    }
    // Along the sides the nearer side counts; towards the corners the two blend into each other.
    float2 n = q.x > q.y ? float2(1.0, 0.0) : float2(0.0, 1.0);
    return float3(s * n, max(q.x, q.y) - corner.x);
}
"""

        private const val LENS = """
uniform shader content;
uniform float sheet;
uniform float band;
uniform float bend;
uniform float3 tone;

// The upper half of the layer holds the blurred picture, the lower half the clear one.
float2 within(float2 p) {
    return clamp(p, float2(1.0), float2(size.x - 1.0, sheet - 1.0));
}

half4 main(float2 at) {
    float2 p = at - size * 0.5;
    float3 o = outline(p);
    float cover = clamp(0.5 - o.z, 0.0, 1.0);
    if (cover <= 0.0) return half4(0.0);
    float3 c = content.eval(within(at)).rgb;
    float t = clamp(1.0 + o.z / band, 0.0, 1.0);
    if (t > 0.0) {
        // The rim is ground round like a lens: the nearer to the edge, the farther in it looks and
        // the clearer it is; colours part a little.
        float2 inward = -o.xy * (1.0 - sqrt(max(1.0 - t * t, 0.0))) * bend;
        float2 down = float2(0.0, sheet);
        float3 soft = content.eval(within(at + inward)).rgb;
        float3 bent;
        bent.r = content.eval(within(at + inward * 0.86) + down).r;
        bent.g = content.eval(within(at + inward) + down).g;
        bent.b = content.eval(within(at + inward * 1.14) + down).b;
        c = mix(soft, bent, 0.6 * smoothstep(0.0, 0.7, t));
    }
    // Bright things are held back so that white text stays readable, dark ones keep their light.
    float top = max(c.r, max(c.g, c.b));
    float low = min(c.r, min(c.g, c.b));
    // What has no colour of its own, a white page above all, turns to ink instead of to mud.
    float pale = top > 0.001 ? low / top : 0.0;
    c *= mix(float3(1.0), float3(0.70, 0.80, 1.06), tone.z * pale * smoothstep(0.25, 0.9, top));
    float push = tone.x * top / tone.y;
    c *= tone.x / sqrt(1.0 + push * push);
    // Black is see-through on the glasses: where nothing is behind it the pane is no hole, it keeps
    // a little light of its own.
    c += tone.z * float3(0.060, 0.062, 0.072) * (1.0 - smoothstep(0.0, 0.30, top));
    // The very edge gathers light from all around.
    c *= 1.0 + tone.z * 0.7 * t * t * t;
    return half4(half3(c) * cover, cover);
}
"""

        private const val SKIN = """
uniform float2 light;
uniform float dp;
uniform float4 body;
uniform float shine;

float grain(float2 p) {
    float3 q = fract(float3(p.xyx) * 0.1031);
    q += dot(q, q.yzx + 33.33);
    return fract((q.x + q.y) * q.z) - 0.5;
}

half4 main(float2 at) {
    float2 p = at - size * 0.5;
    float3 o = outline(p);
    float cover = clamp(0.5 - o.z, 0.0, 1.0);
    if (cover <= 0.0) return half4(0.0);
    float deep = max(-o.z, 0.0) / dp;
    float2 way = light - p;
    float far = length(way);
    float face = dot(o.xy, way / far);
    float lit = pow(max(face, 0.0), 5.0);
    float back = pow(max(-face, 0.0), 6.0);

    // The body: a veil of light from above, and a broad sheen where the lamp stands.
    float down = at.y / size.y;
    float white = 0.055 * (1.0 - smoothstep(0.0, 0.75, down)) + 0.012;
    white += 0.07 * exp(-far * far / (dp * dp * 90000.0));

    // The ground edge catches light a few dp deep, brightest towards the lamp, once more opposite.
    white += exp(-deep / 7.0) * (0.025 + 0.13 * lit + 0.05 * back);

    // The rim itself: a fine bright line that never quite disappears.
    float line = exp(-deep * deep * 0.95);
    white += line * (0.15 + 0.80 * lit + 0.34 * back);
    // Just inside it the glass is a shade darker, which is what makes the line look like an edge.
    float dark = 0.16 * exp(-(deep - 2.6) * (deep - 2.6) * 0.45) * (1.0 - 0.7 * lit);

    white = clamp(white * shine + grain(at) * 0.016, 0.0, 1.0);
    float3 base = body.rgb;
    float a = clamp(body.a + dark, 0.0, 1.0);
    float3 c = base * a * (1.0 - dark);
    c = c * (1.0 - white) + white;
    a = a + white * (1.0 - a);
    return half4(half3(c), half(a)) * cover;
}
"""
    }
}
