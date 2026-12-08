#pragma once
#include <algorithm>
#include <cmath>
#include <cstdint>

// Distorsi kaca pada piksel RGBA. src harus opak; dst berformat premultiplied.
// Pergeseran = 0 di tengah DAN di tepi luar, sehingga tidak muncul garis tepi.
inline void glassRemap(const uint8_t* src, int srcStride, uint8_t* dst, int dstStride,
                       int w, int h, float radius, float bezel, float strength, float line) {
    const float hx = w * 0.5f, hy = h * 0.5f;
    radius = std::min(radius, std::min(hx, hy));
    bezel = std::max(1.0f, std::min(bezel, radius));
    for (int y = 0; y < h; ++y) {
        uint8_t* out = dst + y * dstStride;
        for (int x = 0; x < w; ++x, out += 4) {
            const float px = x + 0.5f - hx, py = y + 0.5f - hy;
            const float qx = std::fabs(px) - hx + radius, qy = std::fabs(py) - hy + radius;
            const float ax = std::max(qx, 0.0f), ay = std::max(qy, 0.0f);
            const float len = std::sqrt(ax * ax + ay * ay);
            const float d = len + std::min(std::max(qx, qy), 0.0f) - radius;
            const float alpha = std::min(std::max(-d, 0.0f), 1.0f);

            float sx = x, sy = y;
            const float t = 1.0f + d / bezel;
            if (t > 0.0f && t < 1.0f) {
                float nx, ny;
                if (len > 0.0f) { nx = ax / len; ny = ay / len; }
                else { nx = qx > qy ? 1.0f : 0.0f; ny = 1.0f - nx; }
                const float shift = 6.75f * t * t * (1.0f - t) * strength;
                sx -= (px < 0 ? -nx : nx) * shift;
                sy -= (py < 0 ? -ny : ny) * shift;
            }
            sx = std::min(std::max(sx, 0.0f), w - 1.0f);
            sy = std::min(std::max(sy, 0.0f), h - 1.0f);

            // Sampling bilinear
            const int x0 = (int) sx, y0 = (int) sy;
            const int x1 = std::min(x0 + 1, w - 1), y1 = std::min(y0 + 1, h - 1);
            const float fx = sx - x0, fy = sy - y0;
            const uint8_t* a = src + y0 * srcStride + x0 * 4;
            const uint8_t* b = src + y0 * srcStride + x1 * 4;
            const uint8_t* c = src + y1 * srcStride + x0 * 4;
            const uint8_t* e = src + y1 * srcStride + x1 * 4;
            const bool onLine = line > 0.0f && d > -line;
            for (int k = 0; k < 3; ++k) {
                const float top = a[k] + (b[k] - a[k]) * fx;
                const float bottom = c[k] + (e[k] - c[k]) * fx;
                float v = top + (bottom - top) * fy;
                if (onLine) v += (128.0f - v) * 0.35f;
                out[k] = (uint8_t) (v * alpha + 0.5f);
            }
            out[3] = (uint8_t) (255.0f * alpha + 0.5f);
        }
    }
}
