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

// Hanya distorsi: tanpa cahaya, warna tambahan, atau bayangan.
static const char* kFragmentShader = R"GLSL(#version 300 es
precision highp float;

in vec2 vUv;
out vec4 fragColor;

uniform sampler2D uBackground;   // isi halaman tepat di belakang panel
uniform vec2  uResolution;       // ukuran panel (px)
uniform float uRadius;           // radius sudut
uniform float uBezel;            // lebar zona distorsi dari tepi
uniform float uStrength;         // kekuatan pembiasan (px)

float sdRoundBox(vec2 p, vec2 b, float r) {
    vec2 q = abs(p) - b + r;
    return length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - r;
}

vec2 sdNormal(vec2 p, vec2 b, float r) {
    vec2 q = abs(p) - b + r;
    vec2 s = vec2(p.x < 0.0 ? -1.0 : 1.0, p.y < 0.0 ? -1.0 : 1.0);
    if (max(q.x, q.y) > 0.0) return s * normalize(max(q, 0.0));
    return s * (q.x > q.y ? vec2(1.0, 0.0) : vec2(0.0, 1.0));
}

void main() {
    vec2 px = vUv * uResolution;
    vec2 halfSize = 0.5 * uResolution;
    vec2 p = px - halfSize;
    float radius = min(uRadius, min(halfSize.x, halfSize.y));
    float bezel  = clamp(uBezel, 1.0, max(radius, 1.0));
    float d = sdRoundBox(p, halfSize, radius);

    float t = clamp(1.0 + d / bezel, 0.0, 1.0);          // 0 = tengah, 1 = tepi
    float bend = mix(t * t * t, 1.0 - sqrt(max(1.0 - t * t, 0.0)), 0.5);
    vec2 offset = -sdNormal(p, halfSize, radius) * bend * uStrength;

    vec3 color = texture(uBackground, (px + offset) / uResolution).rgb;
    float alpha = 1.0 - smoothstep(-1.5, 0.0, d);        // di luar bentuk = transparan
    fragColor = vec4(color * alpha, alpha);
}
)GLSL";
