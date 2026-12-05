// Inti bokeh & konversi YUV. Tanpa dependensi Android/JNI supaya bisa diuji di host.
//
//  - yuvToRgbaUpright : YUV_420_888 -> RGBA, sekaligus diputar agar tegak (0/90/180/270,
//                       sama seperti InputImage.rotationDegrees di ML Kit).
//  - applyBokeh       : blur latar in-place dengan alpha subjek yang LEMBUT.
//                       alpha 255 = subjek, tetap tajam; 0 = latar, di-blur.
//                       Tepi subjek dicampur (bukan potong keras), dan kotak objek
//                       dipudarkan dengan smoothstep, jadi tidak ada tangga piksel
//                       maupun garis potong di tepi kotak.

#pragma once

#include <algorithm>
#include <cmath>
#include <cstddef>
#include <cstdint>
#include <vector>

namespace bokeh {

inline float smoothstep01(float e0, float e1, float x) {
    const float t = std::clamp((x - e0) / (e1 - e0), 0.0f, 1.0f);
    return t * t * (3.0f - 2.0f * t);
}

// Bobot "tetap tajam" di koordinat ternormalisasi (0..1) untuk kotak objek terpilih.
// Kotak diperlebar sedikit (padding), lalu tepinya memudar selebar kFeather.
inline float rectWeight(float x, float y, const float rect[4]) {
    constexpr float kPad = 0.03f;
    constexpr float kFeather = 0.04f;
    const float l = rect[0] - kPad, t = rect[1] - kPad;
    const float r = rect[2] + kPad, b = rect[3] + kPad;
    const float wx = smoothstep01(l - kFeather, l + kFeather, x) *
                     (1.0f - smoothstep01(r - kFeather, r + kFeather, x));
    const float wy = smoothstep01(t - kFeather, t + kFeather, y) *
                     (1.0f - smoothstep01(b - kFeather, b + kFeather, y));
    return wx * wy;
}

// Box blur horizontal/vertikal, C kanal, tepi di-clamp. in/out: w*h*C float.
template <int C>
void boxBlurH(const float *in, float *out, int w, int h, int r) {
    const float inv = 1.0f / static_cast<float>(2 * r + 1);
    for (int y = 0; y < h; ++y) {
        const float *row = in + static_cast<size_t>(y) * w * C;
        float *orow = out + static_cast<size_t>(y) * w * C;
        float s[C] = {};
        for (int k = -r; k <= r; ++k) {
            const int x = std::clamp(k, 0, w - 1);
            for (int c = 0; c < C; ++c) s[c] += row[x * C + c];
        }
        for (int x = 0; x < w; ++x) {
            for (int c = 0; c < C; ++c) orow[x * C + c] = s[c] * inv;
            const int add = std::min(x + r + 1, w - 1);
            const int rem = std::max(x - r, 0);
            for (int c = 0; c < C; ++c) s[c] += row[add * C + c] - row[rem * C + c];
        }
    }
}

template <int C>
void boxBlurV(const float *in, float *out, int w, int h, int r) {
    const float inv = 1.0f / static_cast<float>(2 * r + 1);
    for (int x = 0; x < w; ++x) {
        auto at = [w, x](int y) { return (static_cast<size_t>(y) * w + x) * C; };
        float s[C] = {};
        for (int k = -r; k <= r; ++k) {
            const int y = std::clamp(k, 0, h - 1);
            for (int c = 0; c < C; ++c) s[c] += in[at(y) + c];
        }
        for (int y = 0; y < h; ++y) {
            for (int c = 0; c < C; ++c) out[at(y) + c] = s[c] * inv;
            const int add = std::min(y + r + 1, h - 1);
            const int rem = std::max(y - r, 0);
            for (int c = 0; c < C; ++c) s[c] += in[at(add) + c] - in[at(rem) + c];
        }
    }
}

inline float bilerp(float p00, float p10, float p01, float p11, float tx, float ty) {
    const float top = p00 + (p10 - p00) * tx;
    const float bot = p01 + (p11 - p01) * tx;
    return top + (bot - top) * ty;
}

// Blur latar + komposit lembut, in-place pada RGBA_8888.
//   px     : piksel RGBA, stride dalam byte
//   alpha  : w*h, 0..255 (keyakinan subjek per piksel)
//   rect   : kotak objek terpilih, ternormalisasi (l, t, r, b)
//   radius : radius blur dalam piksel resolusi penuh
// Pipeline:
//  1) Turunkan ke resolusi kecil (blok D×D). Tiap blok punya bobot subjek fg dan latar bg = 1 - fg.
//  2) Blur NORMALIZED: warna latar dikali bg sebelum di-blur, dibagi hasil blur bobot bg.
//     Dengan begitu warna subjek tidak "bocor" ke latar di sekitar tepinya (tidak ada halo).
//  3) Blur 4 pass box ≈ Gaussian dengan sigma ~ 0,75×radius (bentuk bokeh lebih lembut,
//     tidak kotak-kotak).
//  4) Upsample bilinear dan komposit dengan alpha yang sudah di-feather:
//       out = sharp * a + blurred * (1 - a)
// radius: sigma blur dalam piksel resolusi penuh kira-kira 0,75×radius. Makin besar makin kuat.
inline void applyBokeh(uint8_t *px, size_t stride, int w, int h,
                       const uint8_t *alpha, const float rect[4], int radius) {
    if (w <= 0 || h <= 0 || radius < 1) return;
    const int D = std::clamp(radius / 6, 2, 6);
    const int sw = (w + D - 1) / D;
    const int sh = (h + D - 1) / D;
    const size_t n = static_cast<size_t>(sw) * sh;

    // col: (bg*R, bg*G, bg*B, bg) -> di-blur; rgbBlock: warna asli per blok (fallback).
    std::vector<float> col(n * 4), tmp(n * 4), m(n), mtmp(n), rgbBlock(n * 3);

    // 1) downsample: warna rata-rata per blok, bobot subjek dari alpha × kotak objek
    for (int sy = 0; sy < sh; ++sy) {
        const int y0 = sy * D, y1 = std::min(y0 + D, h);
        for (int sx = 0; sx < sw; ++sx) {
            const int x0 = sx * D, x1 = std::min(x0 + D, w);
            float acc[3] = {0.0f, 0.0f, 0.0f};
            float aAcc = 0.0f;
            int cnt = 0;
            for (int y = y0; y < y1; ++y) {
                const uint8_t *row = px + static_cast<size_t>(y) * stride;
                for (int x = x0; x < x1; ++x, ++cnt) {
                    for (int c = 0; c < 3; ++c) acc[c] += row[x * 4 + c];
                    aAcc += alpha[static_cast<size_t>(y) * w + x];
                }
            }
            const float inv = 1.0f / static_cast<float>(cnt);
            const size_t i = static_cast<size_t>(sy) * sw + sx;
            const float fg = aAcc * inv / 255.0f * rectWeight(0.5f * (x0 + x1) / w, 0.5f * (y0 + y1) / h, rect);
            const float bg = 1.0f - fg;
            for (int c = 0; c < 3; ++c) {
                rgbBlock[i * 3 + c] = acc[c] * inv;
                col[i * 4 + c] = acc[c] * inv * bg;
            }
            col[i * 4 + 3] = bg;
            m[i] = fg;
        }
    }

    // 2) feather mask sedikit (tepi subjek jadi lembut, bukan tangga)
    boxBlurH<1>(m.data(), mtmp.data(), sw, sh, 1);
    boxBlurV<1>(mtmp.data(), m.data(), sw, sh, 1);

    // 3) blur: 4 pass box, radius per pass dari target sigma (varians total = sigma²)
    const float sigmaLow = 0.75f * static_cast<float>(radius) / D;
    const float perPassVar = sigmaLow * sigmaLow / 4.0f;
    const int r = std::max(1, static_cast<int>(std::lround((std::sqrt(12.0f * perPassVar + 1.0f) - 1.0f) * 0.5f)));
    for (int it = 0; it < 4; ++it) {
        boxBlurH<4>(col.data(), tmp.data(), sw, sh, r);
        boxBlurV<4>(tmp.data(), col.data(), sw, sh, r);
    }

    // 4) upsample bilinear + komposit
    auto at = [sw](int xx, int yy) { return static_cast<size_t>(yy) * sw + xx; };
    for (int y = 0; y < h; ++y) {
        uint8_t *row = px + static_cast<size_t>(y) * stride;
        const float fy = std::clamp((y + 0.5f) / D - 0.5f, 0.0f, static_cast<float>(sh - 1));
        const int ya = static_cast<int>(fy), yb = std::min(ya + 1, sh - 1);
        const float ty = fy - ya;
        for (int x = 0; x < w; ++x) {
            const float fx = std::clamp((x + 0.5f) / D - 0.5f, 0.0f, static_cast<float>(sw - 1));
            const int xa = static_cast<int>(fx), xb = std::min(xa + 1, sw - 1);
            const float tx = fx - xa;

            const float a = std::clamp(
                bilerp(m[at(xa, ya)], m[at(xb, ya)], m[at(xa, yb)], m[at(xb, yb)], tx, ty), 0.0f, 1.0f);
            if (a >= 0.999f) continue;   // subjek penuh: biarkan tajam

            // normalized convolution: warna blur = (Σ bg·warna) / (Σ bg), fallback warna blok
            const float wsum = bilerp(col[at(xa, ya) * 4 + 3], col[at(xb, ya) * 4 + 3],
                                      col[at(xa, yb) * 4 + 3], col[at(xb, yb) * 4 + 3], tx, ty);
            for (int c = 0; c < 3; ++c) {
                float blur;
                if (wsum > 1e-3f) {
                    blur = bilerp(col[at(xa, ya) * 4 + c], col[at(xb, ya) * 4 + c],
                                  col[at(xa, yb) * 4 + c], col[at(xb, yb) * 4 + c], tx, ty) / wsum;
                } else {
                    blur = bilerp(rgbBlock[at(xa, ya) * 3 + c], rgbBlock[at(xb, ya) * 3 + c],
                                  rgbBlock[at(xa, yb) * 3 + c], rgbBlock[at(xb, yb) * 3 + c], tx, ty);
                }
                const float sharp = row[x * 4 + c];
                const float v = sharp * a + blur * (1.0f - a) + 0.5f;
                row[x * 4 + c] = static_cast<uint8_t>(std::clamp(v, 0.0f, 255.0f));
            }
        }
    }
}

// Sumber YUV_420_888 (pixel stride Y biasanya 1; chroma bisa semi-planar).
struct YuvView {
    const uint8_t *y;  size_t yCap;  int yRowStride;  int yPixStride;
    const uint8_t *u;  size_t uCap;  const uint8_t *v;  size_t vCap;
    int cRowStride;    int cPixStride;
    int w, h;          // ukuran sumber (sebelum diputar)
};

// YUV -> RGBA tegak. rot = derajat searah jarum jam agar gambar tegak.
// Untuk 90/270 dimensi keluaran ditukar. px/stride: buffer keluaran RGBA_8888.
// Return false bila buffer sumber lebih pendek dari yang diklaim.
inline bool yuvToRgbaUpright(const YuvView &s, int rot, uint8_t *px, size_t stride) {
    const int W = s.w, H = s.h;
    if (W <= 0 || H <= 0) return false;
    const size_t yLast = static_cast<size_t>(H - 1) * s.yRowStride + static_cast<size_t>(W - 1) * s.yPixStride;
    const size_t cLast = static_cast<size_t>((H - 1) / 2) * s.cRowStride + static_cast<size_t>((W - 1) / 2) * s.cPixStride;
    if (yLast >= s.yCap || cLast >= s.uCap || cLast >= s.vCap) return false;

    const bool swap = (rot == 90 || rot == 270);
    const int ow = swap ? H : W;
    const int oh = swap ? W : H;

    for (int oy = 0; oy < oh; ++oy) {
        uint8_t *orow = px + static_cast<size_t>(oy) * stride;
        for (int ox = 0; ox < ow; ++ox) {
            int sx, sy;
            switch (rot) {
                case 90:  sx = oy;         sy = H - 1 - ox; break;
                case 180: sx = W - 1 - ox; sy = H - 1 - oy; break;
                case 270: sx = W - 1 - oy; sy = ox;         break;
                default:  sx = ox;         sy = oy;         break;
            }
            const int Y = s.y[static_cast<size_t>(sy) * s.yRowStride + static_cast<size_t>(sx) * s.yPixStride];
            const size_t ci = static_cast<size_t>(sy / 2) * s.cRowStride + static_cast<size_t>(sx / 2) * s.cPixStride;
            const int U = s.u[ci] - 128;
            const int V = s.v[ci] - 128;
            // BT.601 full range, fixed point (x65536)
            const int r = Y + ((91881 * V + 32768) >> 16);
            const int g = Y - ((22554 * U + 46802 * V + 32768) >> 16);
            const int b = Y + ((116130 * U + 32768) >> 16);
            uint8_t *o = orow + static_cast<size_t>(ox) * 4;
            o[0] = static_cast<uint8_t>(std::clamp(r, 0, 255));
            o[1] = static_cast<uint8_t>(std::clamp(g, 0, 255));
            o[2] = static_cast<uint8_t>(std::clamp(b, 0, 255));
            o[3] = 255;
        }
    }
    return true;
}

}  // namespace bokeh
