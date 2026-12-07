#pragma once

// Satu segitiga besar yang menutupi layar, tanpa vertex buffer.
static const char* kVertexShader = R"GLSL(#version 300 es
out vec2 vUv;
void main() {
    vec2 p = vec2((gl_VertexID << 1) & 2, gl_VertexID & 2);
    vUv = vec2(p.x, 1.0 - p.y);              // origin kiri-atas
    gl_Position = vec4(p * 2.0 - 1.0, 0.0, 1.0);
}
)GLSL";

static const char* kFragmentShader = R"GLSL(#version 300 es
precision highp float;

in vec2 vUv;
out vec4 fragColor;

uniform sampler2D uBackground;
uniform vec2  uResolution;   // px
uniform vec2  uImageSize;    // px
uniform vec2  uCenter;       // px, origin kiri-atas
uniform vec2  uHalfSize;     // px
uniform float uRadius;       // radius sudut
uniform float uBezel;        // lebar zona distorsi dari tepi
uniform float uStrength;     // kekuatan pembiasan (px)
uniform float uChroma;       // pemisahan warna 0..1
uniform float uTint;         // putih di tengah kaca 0..1 (tanpa blur)
uniform float uDim;          // penggelapan di luar kaca 0..1

float sdRoundBox(vec2 p, vec2 b, float r) {
    vec2 q = abs(p) - b + r;
    return length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - r;
}

// Arah keluar (tegak lurus tepi).
vec2 sdNormal(vec2 p, vec2 b, float r) {
    vec2 q = abs(p) - b + r;
    vec2 s = vec2(p.x < 0.0 ? -1.0 : 1.0, p.y < 0.0 ? -1.0 : 1.0);
    if (max(q.x, q.y) > 0.0) return s * normalize(max(q, 0.0));
    return s * (q.x > q.y ? vec2(1.0, 0.0) : vec2(0.0, 1.0));
}

// Gambar latar dengan mode center-crop.
vec3 background(vec2 px) {
    float scale = max(uResolution.x / uImageSize.x, uResolution.y / uImageSize.y);
    vec2 uv = (px - 0.5 * uResolution) / (uImageSize * scale) + 0.5;
    return texture(uBackground, uv).rgb;
}

void main() {
    vec2 px = vUv * uResolution;
    vec2 p  = px - uCenter;
    float radius = min(uRadius, min(uHalfSize.x, uHalfSize.y));
    float bezel  = clamp(uBezel, 1.0, max(radius, 1.0));  // <= radius agar tanpa garis patah
    float d = sdRoundBox(p, uHalfSize, radius);

    // Di luar kaca: latar asli + bayangan lembut
    float sd = sdRoundBox(p - vec2(0.0, 12.0), uHalfSize, radius);
    float shadow = 0.22 * (1.0 - smoothstep(-8.0, 40.0, sd));
    vec3 outside = background(px) * (1.0 - shadow) * (1.0 - uDim);

    // t = 1 di tepi, 0 mulai dari batas dalam bezel (tengah = tajam, tidak bergeser)
    float t = clamp(1.0 + d / bezel, 0.0, 1.0);
    float bend = t * t;
    vec2 n = sdNormal(p, uHalfSize, radius);
    vec2 offset = -n * bend * uStrength;

    // Pembiasan tiap kanal warna sedikit berbeda
    vec3 glass;
    glass.r = background(px + offset * (1.0 + uChroma)).r;
    glass.g = background(px + offset).g;
    glass.b = background(px + offset * (1.0 - uChroma)).b;

    // Lapisan putih supaya teks menu terbaca; memudar ke arah tepi
    glass = mix(glass, vec3(1.0), uTint * (1.0 - bend));

    // Pantulan cahaya di bibir kaca (kiri-atas dan kanan-bawah)
    float rim = 1.0 - smoothstep(0.0, 4.0, -d);
    float light = abs(dot(n, normalize(vec2(-0.6, -0.8))));
    glass += rim * (0.12 + 0.55 * light * light * light);
    glass += 0.04 * bend;

    float inside = 1.0 - smoothstep(-0.75, 0.75, d);      // anti-alias
    fragColor = vec4(mix(outside, glass, inside), 1.0);
}
)GLSL";
