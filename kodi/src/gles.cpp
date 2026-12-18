#include "gles.h"

#include "font.h"
#include "painter.h"

#include <GLES2/gl2.h>

#include <cstddef>

namespace atv {

static const char *VERTEX = R"(
attribute vec2 a_pos;
attribute vec2 a_uv;
attribute vec4 a_colour;
uniform vec2 u_scale;
varying vec2 v_uv;
varying vec4 v_colour;
void main() {
    // Layout units (top left 0, 0) to the viewport.
    gl_Position = vec4(a_pos.x * u_scale.x - 1.0, 1.0 - a_pos.y * u_scale.y, 0.0, 1.0);
    v_uv = a_uv;
    v_colour = a_colour;
}
)";

static const char *FRAGMENT = R"(
precision mediump float;
uniform sampler2D u_font;
uniform float u_text;
varying vec2 v_uv;
varying vec4 v_colour;
void main() {
    float a = u_text > 0.5 ? texture2D(u_font, v_uv).a : 1.0;
    gl_FragColor = vec4(v_colour.rgb, v_colour.a * a);
}
)";

static GLuint compile(GLenum type, const char *source) {
    GLuint s = glCreateShader(type);
    glShaderSource(s, 1, &source, nullptr);
    glCompileShader(s);
    GLint ok = 0;
    glGetShaderiv(s, GL_COMPILE_STATUS, &ok);
    if (!ok) {
        glDeleteShader(s);
        return 0;
    }
    return s;
}

bool Gles::init() {
    GLuint vs = compile(GL_VERTEX_SHADER, VERTEX), fs = compile(GL_FRAGMENT_SHADER, FRAGMENT);
    if (!vs || !fs) return false;
    program_ = glCreateProgram();
    glAttachShader(program_, vs);
    glAttachShader(program_, fs);
    glLinkProgram(program_);
    glDeleteShader(vs);
    glDeleteShader(fs);
    GLint ok = 0;
    glGetProgramiv(program_, GL_LINK_STATUS, &ok);
    if (!ok) return false;
    aPos_ = glGetAttribLocation(program_, "a_pos");
    aUv_ = glGetAttribLocation(program_, "a_uv");
    aColour_ = glGetAttribLocation(program_, "a_colour");
    uScale_ = glGetUniformLocation(program_, "u_scale");
    uText_ = glGetUniformLocation(program_, "u_text");
    uFont_ = glGetUniformLocation(program_, "u_font");

    GLint bound = 0;
    glGetIntegerv(GL_TEXTURE_BINDING_2D, &bound);
    glGenTextures(1, &font_);
    glBindTexture(GL_TEXTURE_2D, font_);
    glPixelStorei(GL_UNPACK_ALIGNMENT, 1);
    glTexImage2D(GL_TEXTURE_2D, 0, GL_ALPHA, FONT_W, FONT_H, 0, GL_ALPHA, GL_UNSIGNED_BYTE, FONT_ALPHA);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
    glBindTexture(GL_TEXTURE_2D, GLuint(bound));
    return true;
}

void Gles::release() {
    if (font_) glDeleteTextures(1, &font_);
    if (program_) glDeleteProgram(program_);
    font_ = program_ = 0;
}

void Gles::draw(const Batch &batch, float width, float height) {
    if (!program_ || batch.vertices.empty()) return;
    // What Kodi had, to leave it so.
    GLint oldProgram = 0, oldBuffer = 0, oldTexture = 0, oldActive = 0, oldSrc = 0, oldDst = 0;
    glGetIntegerv(GL_CURRENT_PROGRAM, &oldProgram);
    glGetIntegerv(GL_ARRAY_BUFFER_BINDING, &oldBuffer);
    glGetIntegerv(GL_ACTIVE_TEXTURE, &oldActive);
    glActiveTexture(GL_TEXTURE0);
    glGetIntegerv(GL_TEXTURE_BINDING_2D, &oldTexture);
    glGetIntegerv(GL_BLEND_SRC_RGB, &oldSrc);
    glGetIntegerv(GL_BLEND_DST_RGB, &oldDst);
    GLboolean blend = glIsEnabled(GL_BLEND), depth = glIsEnabled(GL_DEPTH_TEST), cull = glIsEnabled(GL_CULL_FACE);

    glUseProgram(program_);
    glBindBuffer(GL_ARRAY_BUFFER, 0);
    glBindTexture(GL_TEXTURE_2D, font_);
    glEnable(GL_BLEND);
    glBlendFunc(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA);
    glDisable(GL_DEPTH_TEST);
    glDisable(GL_CULL_FACE);
    glUniform2f(uScale_, 2.0f / width, 2.0f / height);
    glUniform1i(uFont_, 0);
    const Vertex *v = batch.vertices.data();
    glEnableVertexAttribArray(GLuint(aPos_));
    glEnableVertexAttribArray(GLuint(aUv_));
    glEnableVertexAttribArray(GLuint(aColour_));
    glVertexAttribPointer(GLuint(aPos_), 2, GL_FLOAT, GL_FALSE, sizeof(Vertex), (const char *)v + offsetof(Vertex, x));
    glVertexAttribPointer(GLuint(aUv_), 2, GL_FLOAT, GL_FALSE, sizeof(Vertex), (const char *)v + offsetof(Vertex, u));
    glVertexAttribPointer(GLuint(aColour_), 4, GL_UNSIGNED_BYTE, GL_TRUE, sizeof(Vertex), (const char *)v + offsetof(Vertex, c));
    for (const Run &r : batch.runs) {
        if (!r.count) continue;
        glUniform1f(uText_, r.text ? 1.0f : 0.0f);
        // (In pieces: some GLES drivers want at most 65535 vertices a draw.)
        for (size_t at = 0; at < r.count; at += 65535 - 65535 % 3) {
            size_t n = r.count - at < 65535 - 65535 % 3 ? r.count - at : 65535 - 65535 % 3;
            glDrawArrays(GL_TRIANGLES, GLint(r.first + at), GLsizei(n));
        }
    }
    glDisableVertexAttribArray(GLuint(aPos_));
    glDisableVertexAttribArray(GLuint(aUv_));
    glDisableVertexAttribArray(GLuint(aColour_));

    glBindTexture(GL_TEXTURE_2D, GLuint(oldTexture));
    glActiveTexture(GLenum(oldActive));
    glBindBuffer(GL_ARRAY_BUFFER, GLuint(oldBuffer));
    glUseProgram(GLuint(oldProgram));
    glBlendFunc(GLenum(oldSrc), GLenum(oldDst));
    if (!blend) glDisable(GL_BLEND);
    if (depth) glEnable(GL_DEPTH_TEST);
    if (cull) glEnable(GL_CULL_FACE);
}

}  // namespace atv
