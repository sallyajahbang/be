#pragma once
#include <algorithm>
#include <cstddef>
#include <cstdint>
#include <vector>

namespace sallyglass {

// Satu lintasan box blur pada banyak garis (baris atau kolom). Jarak dalam satuan piksel.
inline void blurLines(const uint32_t* src, uint32_t* dst, int lines, int length,
                      std::ptrdiff_t srcLine, std::ptrdiff_t srcStep,
                      std::ptrdiff_t dstLine, std::ptrdiff_t dstStep, int radius) {
    const uint32_t window = static_cast<uint32_t>(radius) * 2u + 1u;
    // Pembagian diganti perkalian fixed-point.
    const uint32_t mul = ((1u << 24) + window - 1u) / window;
    const int last = length - 1;

    for (int line = 0; line < lines; ++line) {
        const uint32_t* in = src + line * srcLine;
        uint32_t* out = dst + line * dstLine;
        uint32_t sum[4] = {0, 0, 0, 0};

        // Piksel di luar tepi diisi dengan piksel tepi (clamp).
        for (int i = -radius; i <= radius; ++i) {
            const uint32_t p = in[std::clamp(i, 0, last) * srcStep];
            for (int c = 0; c < 4; ++c) sum[c] += (p >> (c * 8)) & 0xFFu;
        }
        for (int i = 0; i < length; ++i) {
            uint32_t result = 0;
            for (int c = 0; c < 4; ++c) {
                result |= static_cast<uint32_t>((static_cast<uint64_t>(sum[c]) * mul) >> 24) << (c * 8);
            }
            out[i * dstStep] = result;

            const uint32_t add = in[std::min(i + radius + 1, last) * srcStep];
            const uint32_t remove = in[std::max(i - radius, 0) * srcStep];
            for (int c = 0; c < 4; ++c) {
                sum[c] += (add >> (c * 8)) & 0xFFu;
                sum[c] -= (remove >> (c * 8)) & 0xFFu;
            }
        }
    }
}

// Box blur 3 kali (mendekati gaussian). stride = jumlah piksel per baris di memori.
inline void boxBlur(uint32_t* pixels, int width, int height, int stride, int radius) {
    if (pixels == nullptr || width < 1 || height < 1 || stride < width || radius < 1) return;
    radius = std::min(radius, 100);
    std::vector<uint32_t> temp(static_cast<size_t>(width) * static_cast<size_t>(height));
    for (int pass = 0; pass < 3; ++pass) {
        blurLines(pixels, temp.data(), height, width, stride, 1, width, 1, radius);
        blurLines(temp.data(), pixels, width, height, 1, width, 1, stride, radius);
    }
}

}  // namespace sallyglass
