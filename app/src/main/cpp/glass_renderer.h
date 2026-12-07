#pragma once
#include <GLES3/gl3.h>

struct GlassParams {
    float centerX = 0, centerY = 0;
    float halfW = 300, halfH = 180;
    float radius = 120, bezel = 90;
    float strength = 70, chroma = 0.08f;
    float tint = 0, dim = 0;
};

// Semua method harus dipanggil di GL thread.
class GlassRenderer {
public:
    bool init();
    void resize(int width, int height);
    void setBackground(const void* rgba, int width, int height, int strideBytes);
    void draw(const GlassParams& params);

private:
    GLuint program_ = 0, vao_ = 0, texture_ = 0;
    int width_ = 1, height_ = 1, imageW_ = 1, imageH_ = 1;
    GLint uResolution_ = -1, uImageSize_ = -1, uCenter_ = -1, uHalfSize_ = -1;
    GLint uRadius_ = -1, uBezel_ = -1, uStrength_ = -1, uChroma_ = -1;
    GLint uTint_ = -1, uDim_ = -1;
};
