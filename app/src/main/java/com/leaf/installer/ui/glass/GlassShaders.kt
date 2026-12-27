package com.leaf.installer.ui.glass

/**
 * Shaders AGSL (Android 13+, API 33) del sistema Liquid Glass.
 * En Android 12 (API 31/32) se usa solo blur + capas de Canvas; en Android 11, el vidrio clásico.
 */
object GlassShaders {

    /** Fondo de agua translúcida: ondas, reflejos cáusticos y destellos teñidos con el tema. */
    const val BACKDROP = """
uniform float2 res;
uniform float time;
uniform float3 base;
uniform float baseAlpha;
uniform float3 c0;
uniform float3 c1;
uniform float3 c2;
uniform float2 tilt;

float2 warp(float2 p, float t) {
    p += 0.38 * float2(sin(p.y * 1.7 + t * 0.9), cos(p.x * 1.5 - t * 0.7));
    p += 0.20 * float2(sin(p.y * 3.1 - t * 1.1), cos(p.x * 2.8 + t * 0.8));
    return p;
}

float height(float2 p, float t) {
    float2 q = warp(p, t);
    return (sin(q.x * 2.2 + t) + sin(q.y * 2.0 - t * 0.8) + sin((q.x + q.y) * 1.4 + t * 0.5)) / 3.0;
}

half4 main(float2 fc) {
    float2 uv = fc / res;
    float2 p = fc / res.x * 4.2 + tilt * 0.35;
    float t = time * 0.9;

    float h = height(p, t);
    float hx = height(p + float2(0.04, 0.0), t) - h;
    float hy = height(p + float2(0.0, 0.04), t) - h;
    float3 n = normalize(float3(-hx * 9.0, -hy * 9.0, 1.0));

    float lines = pow(1.0 - clamp(abs(h) * 1.6, 0.0, 1.0), 5.0);
    float fine = pow(1.0 - clamp(abs(height(p * 1.9 + 3.7, t * 1.3)) * 1.8, 0.0, 1.0), 7.0);
    float3 L = normalize(float3(-0.45 + tilt.x * 0.4, -0.65 + tilt.y * 0.4, 0.6));
    float glint = pow(max(dot(n, L), 0.0), 22.0);

    float3 water = mix(c0, c1, clamp(uv.y + 0.22 * h, 0.0, 1.0));
    water = mix(water, c2, 0.35 + 0.35 * sin(uv.x * 2.4 + t * 0.21 + h));

    float body = 0.16 + 0.10 * uv.y + 0.07 * h;
    float a = clamp(baseAlpha * 0.35 + body, 0.0, 0.68);
    float3 col = mix(base, water * 0.72, 0.62) * a;

    float light = lines * 0.20 + fine * 0.09 + glint * 0.34;
    col += mix(water, float3(1.0), 0.65) * light;
    a = clamp(a + light * 0.8, 0.0, 0.92);

    col = clamp(col, 0.0, a);
    return half4(half3(col), half(a));
}
"""

    /**
     * Vidrio: refracción en el borde (lente convexa), aberración cromática, saturación,
     * borde especular que sigue la luz y resplandor bajo el dedo.
     * `content` es el fondo ya desenfocado, en píxeles locales de la tarjeta.
     */
    const val GLASS = """
uniform shader content;
uniform float2 size;
uniform float radius;
uniform float bevel;
uniform float2 light;
uniform float press;
uniform float2 touch;
uniform float opacity;
uniform float drop;      // 0..1 opacidad de la gota de líquido
uniform float2 dropPos;  // centro, píxeles locales
uniform float dropR;     // radio, píxeles
uniform float2 dropStretch; // dirección y cuánto se estira al moverse
uniform float dropTime;
uniform float wobble;    // cuánto tiembla la gota
uniform float ripple;    // 0..1 avance de la onda; 1 = sin onda
uniform float3 dropTint;

float sdBox(float2 p, float2 b, float r) {
    float2 q = abs(p) - b + float2(r);
    return min(max(q.x, q.y), 0.0) + length(max(q, 0.0)) - r;
}

half4 sampleAt(float2 c) {
    float2 cc = clamp(c, float2(1.0), size - float2(1.0));
    return content.eval(cc);
}

half4 main(float2 fc) {
    float2 half_ = size * 0.5;
    float2 p = fc - half_;
    float r = min(radius, min(half_.x, half_.y));
    float d = sdBox(p, half_, r);

    float2 e = float2(1.0, 0.0);
    float2 g = float2(sdBox(p + e.xy, half_, r) - sdBox(p - e.xy, half_, r),
                      sdBox(p + e.yx, half_, r) - sdBox(p - e.yx, half_, r));
    float2 n = g / (length(g) + 0.0001);

    float depth = clamp(-d / bevel, 0.0, 1.0);
    float lens = pow(1.0 - depth, 2.4);
    float k = bevel * lens * (0.9 + 0.7 * press);

    float2 o = n * k;
    half4 s1 = sampleAt(fc + o * 1.00);
    half4 s2 = sampleAt(fc + o * 1.06);
    half4 s3 = sampleAt(fc + o * 1.12);
    half3 col = half3(s1.r, s2.g, s3.b);
    float ca = s2.a;

    float l = dot(col, half3(0.299, 0.587, 0.114));
    col = mix(half3(l), col, 1.45);
    col += half3(0.035 + 0.05 * press) * half(ca);

    float2 L = normalize(light);
    float facing = dot(n, L);
    float ring = exp(-pow(max(-d, 0.0) / (bevel * 0.16), 2.0));
    float spec = ring * (0.95 * pow(max(facing, 0.0), 2.0) + 0.38 * pow(max(-facing, 0.0), 2.0));
    float halo = exp(-pow(max(-d, 0.0) / (bevel * 0.9), 1.6)) * 0.07;
    float add = spec + halo;

    if (touch.x >= 0.0) {
        float tg = exp(-length(fc - touch) / (bevel * 3.2));
        add += press * tg * 0.20;
    }

    if (drop > 0.001) {
        float2 dv = fc - dropPos;
        float s = length(dropStretch);
        float2 q = dv;
        if (s > 0.001) {
            float2 axis = dropStretch / s;
            float along = dot(dv, axis);
            q = axis * (along / (1.0 + s)) + (dv - axis * along) * (1.0 + s * 0.6);
        }
        float dl = length(q);
        float ang = atan(q.y, q.x + 0.0001);
        float rad = dropR * (1.0 + wobble * (0.10 * sin(3.0 * ang + dropTime * 9.0)
                  + 0.06 * sin(5.0 * ang - dropTime * 13.0)) + 0.025 * sin(2.0 * ang + dropTime * 4.0));
        float dd = dl - rad;
        if (dd < 1.5) {
            float2 nd = dv / (length(dv) + 0.0001);
            float body = clamp(0.5 - dd, 0.0, 1.0);
            float rim = exp(-pow(max(-dd, 0.0) / (rad * 0.12), 2.0));
            float kk = clamp(dl / rad, 0.0, 1.0);
            float2 so = dropPos + dv * (0.55 + 0.45 * kk * kk);
            float2 ro = nd * rim * rad * 0.36;
            half4 d1 = sampleAt(so + ro);
            half4 d2 = sampleAt(so + ro * 1.18);
            half4 d3 = sampleAt(so + ro * 1.36);
            half3 dc = half3(d1.r, d2.g, d3.b);
            float da = d2.a;
            float f = dot(nd, L);
            float dspec = rim * (1.05 * pow(max(f, 0.0), 2.0) + 0.55 * pow(max(-f, 0.0), 2.0));
            float2 hv = fc - (dropPos + L * rad * 0.45);
            float hs = exp(-dot(hv, hv) / (rad * rad * 0.018));
            float2 hv2 = fc - (dropPos - L * rad * 0.55);
            float hs2 = exp(-dot(hv2, hv2) / (rad * rad * 0.006));
            float swirl = 0.05 * sin(kk * 11.0 - dropTime * 7.0) * (1.0 - kk);
            float m = body * drop;
            col = mix(col, dc, half(m * 0.9));
            col = mix(col, half3(dropTint), half(m * (0.10 + 0.14 * kk)));
            ca = mix(ca, da, m * 0.9);
            add += m * (dspec + hs * 0.65 + hs2 * 0.35 + 0.09 + 0.09 * (1.0 - kk) + swirl);
        }
        // Gotitas que orbitan la gota
        for (int i = 0; i < 3; i++) {
            float an = dropTime * 2.1 + float(i) * 2.0944;
            float2 c = dropPos + float2(cos(an), sin(an)) * dropR * (1.22 + 0.10 * sin(dropTime * 5.0 + float(i)));
            float br = dropR * (0.07 + 0.02 * float(i));
            add += clamp(br - length(fc - c) + 0.5, 0.0, 1.0) * drop * 0.45;
        }
    }

    if (ripple < 1.0) {
        float rr = dropR * (0.4 + 2.6 * ripple);
        float wave = exp(-pow((length(fc - dropPos) - rr) / (2.0 + dropR * 0.07), 2.0));
        add += wave * (1.0 - ripple) * 0.5;
    }

    col += half3(add);
    ca = clamp(ca + add, 0.0, 1.0);
    col = min(col, half3(half(ca)));

    float aa = clamp(0.5 - d, 0.0, 1.0);
    float m = aa * opacity;
    return half4(col * half(m), half(ca * m));
}
"""
}
