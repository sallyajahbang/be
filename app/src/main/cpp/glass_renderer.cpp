#include "glass_renderer.h"
#include "shaders.h"
#include <android/log.h>

#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, "LiquidGlass", __VA_ARGS__)

namespace {
GLuint compile(GLenum type, const char* source) {
    GLuint shader = glCreateShader(type);
    glShaderSource(shader, 1, &source, nullptr);
    glCompileShader(shader);
    GLint ok = 0;
    glGetShaderiv(shader, GL_COMPILE_STATUS, &ok);
    if (!ok) {
        char log[1024];
        glGetShaderInfoLog(shader, sizeof(log), nullptr, log);
        LOGE("shader: %s", log);
        glDeleteShader(shader);
        return 0;
    }
    return shader;
}
}  // namespace

bool GlassRenderer::init() {
    GLuint vs = compile(GL_VERTEX_SHADER, kVertexShader);
    GLuint fs = compile(GL_FRAGMENT_SHADER, kFragmentShader);
    if (!vs || !fs) return false;

    program_ = glCreateProgram();
    glAttachShader(program_, vs);
    glAttachShader(program_, fs);
    glLinkProgram(program_);
    glDeleteShader(vs);
    glDeleteShader(fs);

    GLint ok = 0;
    glGetProgramiv(program_, GL_LINK_STATUS, &ok);
    if (!ok) {
        char log[1024];
        glGetProgramInfoLog(program_, sizeof(log), nullptr, log);
        LOGE("link: %s", log);
        return false;
    }

    auto loc = [this](const char* name) { return glGetUniformLocation(program_, name); };
    uResolution_ = loc("uResolution");
    uImageSize_ = loc("uImageSize");
    uCenter_ = loc("uCenter");
    uHalfSize_ = loc("uHalfSize");
    uRadius_ = loc("uRadius");
    uBezel_ = loc("uBezel");
    uStrength_ = loc("uStrength");
    uChroma_ = loc("uChroma");
    uTint_ = loc("uTint");
    uDim_ = loc("uDim");

    glUseProgram(program_);
    glUniform1i(loc("uBackground"), 0);
    glGenVertexArrays(1, &vao_);
    return true;
}

void GlassRenderer::resize(int width, int height) {
    width_ = width;
    height_ = height;
    glViewport(0, 0, width, height);
}

void GlassRenderer::setBackground(const void* rgba, int width, int height, int strideBytes) {
    if (!texture_) glGenTextures(1, &texture_);
    glActiveTexture(GL_TEXTURE0);
    glBindTexture(GL_TEXTURE_2D, texture_);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_MIRRORED_REPEAT);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_MIRRORED_REPEAT);
    glPixelStorei(GL_UNPACK_ROW_LENGTH, strideBytes / 4);
    glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, width, height, 0, GL_RGBA, GL_UNSIGNED_BYTE, rgba);
    glPixelStorei(GL_UNPACK_ROW_LENGTH, 0);
    imageW_ = width;
    imageH_ = height;
}

void GlassRenderer::draw(const GlassParams& g) {
    glClearColor(0, 0, 0, 1);
    glClear(GL_COLOR_BUFFER_BIT);
    if (!program_ || !texture_) return;

    glUseProgram(program_);
    glBindVertexArray(vao_);
    glActiveTexture(GL_TEXTURE0);
    glBindTexture(GL_TEXTURE_2D, texture_);
    glUniform2f(uResolution_, (float) width_, (float) height_);
    glUniform2f(uImageSize_, (float) imageW_, (float) imageH_);
    glUniform2f(uCenter_, g.centerX, g.centerY);
    glUniform2f(uHalfSize_, g.halfW, g.halfH);
    glUniform1f(uRadius_, g.radius);
    glUniform1f(uBezel_, g.bezel);
    glUniform1f(uStrength_, g.strength);
    glUniform1f(uChroma_, g.chroma);
    glUniform1f(uTint_, g.tint);
    glUniform1f(uDim_, g.dim);
    glDrawArrays(GL_TRIANGLES, 0, 3);
}
