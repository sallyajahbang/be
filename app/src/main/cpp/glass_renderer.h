#pragma once
#include <GLES3/gl3.h>

// Semua method harus dipanggil di GL thread.
class GlassRenderer {
public:
    bool init();
    void resize(int width, int height);
    void setBackground(const void* rgba, int width, int height, int strideBytes);
    void draw(float radius, float bezel, float strength);

private:
    GLuint program_ = 0, vao_ = 0, texture_ = 0;
    int width_ = 1, height_ = 1;
    GLint uResolution_ = -1, uRadius_ = -1, uBezel_ = -1, uStrength_ = -1;
};
