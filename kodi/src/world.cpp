#include "world.h"

#include "link.h"

extern "C" {
#include "inflate.h"
}

#include <GLES2/gl2.h>
#include <algorithm>
#include <initializer_list>
#include <arpa/inet.h>
#include <cerrno>
#include <cmath>
#include <cstdio>
#include <cstring>
#include <cxxabi.h>
#include <exception>
#include <fcntl.h>
#include <netinet/in.h>
#include <netinet/tcp.h>
#include <sys/select.h>
#include <sys/socket.h>
#include <unistd.h>

namespace atv {

static constexpr int WORLD_PORT = 4792;
enum { LAND = 1, FIGURE = 2, DROP = 3, FRAME = 4, PACKED = 5, SLICE = 6, FRAME2 = 7, ART = 8, SKY = 10, HUNT = 11 };
// How far behind the newest frame the World is drawn (ms), and how many frames are kept.
static constexpr double BEHIND_MS = 120;
static constexpr size_t KEPT = 8;
// The World's own picture is at most this high (pixels): enough for a TV, light for a Pi 1.
static constexpr int WORLD_PIXELS_HIGH = 360;
static constexpr int PIECE = 32;

struct World::Mesh {
    uint32_t id = 0;
    int kind = 0;
    float z0 = 0, reach = 0;
    int points = 0;
    std::vector<uint8_t> vertices;  // as the GL buffer wants them (see upload)
    std::vector<uint16_t> index;    // land: its triangles; figure: lit corners, then glowing ones
    int lit = 0, glowing = 0;
    unsigned vbo = 0, ibo = 0;
    bool uploaded = false;
};

static uint32_t be32(const uint8_t *p) { return (uint32_t(p[0]) << 24) | (uint32_t(p[1]) << 16) | (uint32_t(p[2]) << 8) | p[3]; }
static uint16_t be16(const uint8_t *p) { return uint16_t((uint16_t(p[0]) << 8) | p[1]); }
static float bef(const uint8_t *p) {
    uint32_t v = be32(p);
    float f;
    memcpy(&f, &v, 4);
    return f;
}

// ---------- The network ----------

void World::start() {
    if (running_) return;
    quit_ = false;
    begun_ = nowMs();
    int e = pthread_create(&thread_, nullptr, [](void *self) -> void * {
        static_cast<World *>(self)->run();
        return nullptr;
    }, this);
    if (e != 0) {
        report("World: no thread");
        return;
    }
    running_ = true;
}

void World::stop() {
    quit_ = true;
    wanted_ = false;
    int c = conn_;
    if (c >= 0) shutdown(c, SHUT_RDWR);
    if (running_) pthread_join(thread_, nullptr);
    running_ = false;
}

void World::report(const char *what) {
    if (onError) onError(what);
}

void World::want(bool world, bool art, uint32_t ip, int worldW, int worldH, int artW, int artH) {
    bool on = (world || art) && ip != 0;
    char line[96];
    snprintf(line, sizeof line, "ATVW %d %d 2 %s %d %d\n", world ? worldW : 854, world ? worldH : 480,
             world && art ? "WA" : world ? "W" : "A", art ? artW : 0, art ? artH : 0);
    {
        std::lock_guard<std::mutex> g(lineLock_);
        if (line_ != line) {
            line_ = line;
            lineChanged_ = true;
        }
    }
    uint32_t was = ip_;
    ip_ = ip;
    wanted_ = on;
    int c = conn_;
    if (c >= 0 && (!on || was != ip)) shutdown(c, SHUT_RDWR);
}

void World::run() {
    // Nothing here may end Kodi: whatever goes wrong is told, and the link tries again.
    int errors = 0;
    while (!quit_) {
        try {
            uint32_t ip = ip_;
            if (!wanted_ || !ip) {
                usleep(200 * 1000);
                continue;
            }
            connectAndRead(ip);
        } catch (abi::__forced_unwind &) {
            throw;
        } catch (const std::exception &e) {
            if (errors++ < 20) {
                std::string w = std::string("World: ") + e.what();
                report(w.c_str());
            }
            usleep(1000 * 1000);
        } catch (...) {
            if (errors++ < 20) report("World: unknown error");
            usleep(1000 * 1000);
        }
    }
}

void World::sayWhatShows(int s) {
    std::string line;
    {
        std::lock_guard<std::mutex> g(lineLock_);
        line = line_;
        lineChanged_ = false;
    }
    send(s, line.data(), line.size(), MSG_NOSIGNAL);
}

bool World::readAll(int s, uint8_t *buf, int n) {
    int got = 0;
    while (got < n) {
        ssize_t r = recv(s, buf + got, size_t(n - got), 0);
        if (r > 0) {
            got += int(r);
            continue;
        }
        if (r == 0) return false;
        if (errno == EAGAIN || errno == EWOULDBLOCK || errno == EINTR) {
            if (!wanted_ || quit_) return false;
            if (lineChanged_) sayWhatShows(s);
            continue;
        }
        return false;
    }
    return true;
}

void World::connectAndRead(uint32_t ip) {
    int s = socket(AF_INET, SOCK_STREAM, 0);
    if (s < 0) {
        usleep(1000 * 1000);
        return;
    }
    sockaddr_in to{};
    to.sin_family = AF_INET;
    to.sin_port = htons(WORLD_PORT);
    to.sin_addr.s_addr = ip;
    // (A connection that does not come in a moment and a half is tried again later.)
    int flags = fcntl(s, F_GETFL, 0);
    fcntl(s, F_SETFL, flags | O_NONBLOCK);
    bool ok = connect(s, (sockaddr *)&to, sizeof to) == 0;
    if (!ok && errno == EINPROGRESS) {
        fd_set w;
        FD_ZERO(&w);
        FD_SET(s, &w);
        timeval tv{1, 500000};
        if (select(s + 1, nullptr, &w, nullptr, &tv) == 1) {
            int err = 0;
            socklen_t len = sizeof err;
            getsockopt(s, SOL_SOCKET, SO_ERROR, &err, &len);
            ok = err == 0;
        }
    }
    if (!ok) {
        close(s);
        usleep(1500 * 1000);
        return;
    }
    fcntl(s, F_SETFL, flags);
    timeval tv{0, 300000};
    setsockopt(s, SOL_SOCKET, SO_RCVTIMEO, &tv, sizeof tv);
    int one = 1;
    setsockopt(s, IPPROTO_TCP, TCP_NODELAY, &one, sizeof one);
    forgetAll();
    conn_ = s;
    sayWhatShows(s);
    std::vector<uint8_t> buf;
    uint8_t head[4];
    while (wanted_ && !quit_ && ip_ == ip) {
        if (lineChanged_) sayWhatShows(s);
        if (!readAll(s, head, 4)) break;
        int n = int(be32(head));
        if (n <= 0 || n > 8 * 1024 * 1024) break;
        if (int(buf.size()) < n) buf.resize(size_t(n) + 4096);
        if (!readAll(s, buf.data(), n)) break;
        messages_++;
        handle(buf.data(), n);
    }
    conn_ = -1;
    close(s);
    forgetAll();
}

void World::forgetAll() {
    {
        std::lock_guard<std::mutex> g(lock_);
        for (auto &m : meshes_) dropped_.push_back(m.second);
        meshes_.clear();
        kept_.clear();
        clockKnown_ = false;
    }
    joined_.clear();
    joinedLength_ = 0;
    std::lock_guard<std::mutex> g(artLock_);
    art_.clear();
    artW_ = artH_ = artPieces_ = 0;
}

void World::handle(const uint8_t *msg, int length) {
    if (length < 1) return;
    int type = msg[0];
    const uint8_t *p = msg + 1, *end = msg + length;
    if (type == PACKED && length > 5) {
        int whole = int(be32(p));
        if (whole <= 0 || whole > 16 * 1024 * 1024) return;
        std::vector<uint8_t> out((size_t(whole)));
        if (inflateRaw(p + 4, length - 5, out.data(), whole) == whole) handle(out.data(), whole);
    } else if (type == SLICE && length > 9) {
        int whole = int(be32(p)), at = int(be32(p + 4)), n = length - 9;
        if (whole <= 0 || whole > 16 * 1024 * 1024 || at < 0 || at + n > whole) return;
        if (at == 0) {
            joined_.assign(size_t(whole), 0);
            joinedLength_ = whole;
        }
        if (joinedLength_ != whole || int(joined_.size()) != whole) return;
        memcpy(joined_.data() + at, p + 8, size_t(n));
        if (at + n == whole) {
            std::vector<uint8_t> done;
            done.swap(joined_);
            joinedLength_ = 0;
            handle(done.data(), whole);
        }
    } else if (type == FRAME || type == FRAME2) {
        readFrame(msg, length);
    } else if (type == LAND) {
        readLand(p, end);
    } else if (type == FIGURE) {
        readFigure(p, end);
    } else if (type == SKY && length >= 19) {
        std::lock_guard<std::mutex> g(lock_);
        rain_ = bef(p);
        snow_ = bef(p + 4);
        starX_ = bef(p + 8);
        starY_ = bef(p + 12);
        show_ = p[16];
        skyCame_ = nowMs();
    } else if (type == ART) {
        readArt(p, end);
    } else if (type == DROP && length >= 5) {
        std::lock_guard<std::mutex> g(lock_);
        auto it = meshes_.find(be32(p));
        if (it != meshes_.end()) {
            dropped_.push_back(it->second);
            meshes_.erase(it);
        }
    }
    // (HUNT: Attacca'em'up's, not played here.)
}

// Land: points (x, y, z s16 in hundredths, r, g, b, 1 spare), then triangles. Into the GL buffer:
// x, y, z, 0 (s16), r, g, b, 255: 12 bytes a point.
void World::readLand(const uint8_t *p, const uint8_t *end) {
    if (p + 10 > end) return;
    auto m = std::make_shared<Mesh>();
    m->id = be32(p);
    m->kind = LAND;
    m->z0 = bef(p + 4);
    int n = be16(p + 8);
    p += 10;
    if (p + n * 10 + 2 > end) return;
    m->points = n;
    m->vertices.resize(size_t(n) * 12);
    uint8_t *v = m->vertices.data();
    for (int i = 0; i < n; i++, p += 10, v += 12) {
        int16_t xyz[4] = {int16_t(be16(p)), int16_t(be16(p + 2)), int16_t(be16(p + 4)), 0};
        memcpy(v, xyz, 8);
        v[8] = p[6];
        v[9] = p[7];
        v[10] = p[8];
        v[11] = 255;
    }
    int t = be16(p);
    p += 2;
    if (p + t * 6 > end) t = int((end - p) / 6);
    m->index.resize(size_t(t) * 3);
    for (int i = 0; i < t * 3; i++) {
        uint16_t k = be16(p + i * 2);
        m->index[size_t(i)] = k < n ? k : 0;
    }
    std::lock_guard<std::mutex> g(lock_);
    auto it = meshes_.find(m->id);
    if (it != meshes_.end()) dropped_.push_back(it->second);
    meshes_[m->id] = m;
}

// A figure's part: its corners, three to a triangle (x, y, z s16 of its size, r, g, b, glows, normal
// x, y, z s8, 1 spare). Into the GL buffer: x, y, z, 0 (s16), nx, ny, nz, 0 (s8), r, g, b, 255:
// 16 bytes a corner; the lit corners first in the index, the glowing ones after.
void World::readFigure(const uint8_t *p, const uint8_t *end) {
    if (p + 12 > end) return;
    auto m = std::make_shared<Mesh>();
    m->id = be32(p);
    m->kind = FIGURE;
    m->reach = bef(p + 4);
    int n = int(be32(p + 8));
    p += 12;
    if (n < 0 || n > 65535 * 3 || p + size_t(n) * 14 > end) return;
    if (n > 65535) n = 65535 / 3 * 3;
    m->points = n;
    m->vertices.resize(size_t(n) * 16);
    m->index.resize(size_t(n));
    int lit = 0, glow = 0;
    for (int i = 0; i < n; i++)
        if (!p[i * 14 + 9]) lit++;
    uint8_t *v = m->vertices.data();
    for (int i = 0; i < n; i++, p += 14, v += 16) {
        int16_t xyz[4] = {int16_t(be16(p)), int16_t(be16(p + 2)), int16_t(be16(p + 4)), 0};
        memcpy(v, xyz, 8);
        v[8] = p[10];
        v[9] = p[11];
        v[10] = p[12];
        v[11] = 0;
        v[12] = p[6];
        v[13] = p[7];
        v[14] = p[8];
        v[15] = 255;
        if (p[9]) m->index[size_t(lit + glow++)] = uint16_t(i);
        else m->index[size_t(i - glow)] = uint16_t(i);
    }
    m->lit = lit - lit % 3;
    m->glowing = glow - glow % 3;
    std::lock_guard<std::mutex> g(lock_);
    auto it = meshes_.find(m->id);
    if (it != meshes_.end()) dropped_.push_back(it->second);
    meshes_[m->id] = m;
}

// A frame (version 1: as floats; version 2: smaller, see TvWorld.kt), kept in the order made.
void World::readFrame(const uint8_t *msg, int length) {
    bool v2 = msg[0] == FRAME2;
    const uint8_t *p = msg + 1, *end = msg + length;
    std::unique_ptr<Frame> f(new Frame());
    f->came = nowMs();
    f->t = double(f->came);
    if (v2) {
        if (p + 4 > end) return;
        f->t = double(be32(p));
        p += 4;
    }
    if (p + 36 * 4 + 2 > end) return;
    for (int i = 0; i < 36; i++) f->f[i] = bef(p + i * 4);
    p += 36 * 4;
    int pieces = be16(p);
    p += 2;
    if (p + pieces * 8 + 2 > end) return;
    f->pieces.resize(size_t(pieces));
    for (int i = 0; i < pieces; i++, p += 8) f->pieces[size_t(i)] = be32(p);
    int parts = be16(p);
    p += 2;
    float most = 1;
    if (v2) {
        if (p + 4 > end) return;
        most = bef(p) / 32767.0f;
        p += 4;
    }
    int each = v2 ? 29 : 56;
    if (p + parts * each > end) parts = int((end - p) / each);
    f->parts.resize(size_t(parts));
    for (int i = 0; i < parts; i++, p += each) {
        Placed &q = f->parts[size_t(i)];
        q.id = be32(p);
        if (v2) {
            q.alpha = p[4] / 255.0f;
            for (int r = 0; r < 3; r++) {
                for (int c = 0; c < 3; c++) q.place[r * 4 + c] = int16_t(be16(p + 5 + (r * 3 + c) * 2)) * most;
                q.place[r * 4 + 3] = f->f[r] + int16_t(be16(p + 23 + r * 2)) / 100.0f;
            }
        } else {
            q.alpha = bef(p + 4);
            for (int k = 0; k < 12; k++) q.place[k] = bef(p + 8 + k * 4);
        }
    }
    std::lock_guard<std::mutex> g(lock_);
    if (!kept_.empty() && f->t < kept_.back()->t) {
        // The sender started again: its clock too.
        kept_.clear();
        clockKnown_ = false;
    }
    if (kept_.size() == KEPT) kept_.erase(kept_.begin());
    double gap = double(f->came) - f->t;
    if (!clockKnown_ || gap < clockGap_) {
        clockGap_ = gap;
        clockKnown_ = true;
    } else {
        clockGap_ += (gap - clockGap_) * 0.01;
    }
    kept_.push_back(std::move(f));
}

void World::readArt(const uint8_t *p, const uint8_t *end) {
    if (p + 6 > end) return;
    int w = be16(p), h = be16(p + 2), n = be16(p + 4);
    p += 6;
    if (w <= 0 || h <= 0 || w > 2048 || h > 2048 || w % PIECE || h % PIECE) return;
    std::lock_guard<std::mutex> g(artLock_);
    if (w != artW_ || h != artH_) {
        artW_ = w;
        artH_ = h;
        // Paper coloured until its pieces come.
        uint16_t paper = uint16_t(((0xEE >> 3) << 11) | ((0xE8 >> 2) << 5) | (0xDC >> 3));
        art_.assign(size_t(w) * h, paper);
        artPieces_ = 0;
    }
    for (int k = 0; k < n && p + 4 + PIECE * PIECE * 2 <= end; k++) {
        int tx = be16(p), ty = be16(p + 2);
        p += 4;
        if ((tx + 1) * PIECE > w || (ty + 1) * PIECE > h) {
            p += PIECE * PIECE * 2;
            continue;
        }
        for (int y = 0; y < PIECE; y++) {
            uint16_t *row = &art_[size_t(ty * PIECE + y) * w + tx * PIECE];
            for (int x = 0; x < PIECE; x++, p += 2) row[x] = be16(p);
        }
        artPieces_++;
    }
    artFresh_ = true;
    artCame_ = nowMs();
}

std::string World::stats() {
    std::lock_guard<std::mutex> g(lock_);
    char t[160];
    int art;
    {
        std::lock_guard<std::mutex> a(artLock_);
        art = artPieces_;
    }
    snprintf(t, sizeof t, "messages %u, meshes %zu, frames kept %zu, art pieces %d", messages_.load(), meshes_.size(), kept_.size(), art);
    return t;
}

// ---------- Drawing ----------

namespace {

const char *LAND_VS = R"(
attribute vec3 a_pos;
attribute vec4 a_col;
uniform mat4 u_mv;
uniform mat4 u_proj;
varying vec4 v_col;
varying float v_depth;
void main() {
    vec4 e = u_mv * vec4(a_pos, 1.0);
    v_col = a_col;
    v_depth = -e.z;
    gl_Position = u_proj * e;
}
)";

// The figures: lit by the sun and the sky (what glows not), as the Wii's lights do.
const char *FIGURE_VS = R"(
attribute vec3 a_pos;
attribute vec3 a_nrm;
attribute vec4 a_col;
uniform mat4 u_mv;
uniform mat4 u_proj;
uniform mat3 u_nmat;
uniform vec3 u_light;
uniform vec3 u_sun;
uniform vec3 u_amb;
uniform float u_lit;
varying vec4 v_col;
varying float v_depth;
void main() {
    vec4 e = u_mv * vec4(a_pos, 1.0);
    v_depth = -e.z;
    vec3 n = normalize(u_nmat * a_nrm + vec3(0.0, 0.0, 0.0001));
    vec3 l = min(u_amb + u_sun * max(dot(n, u_light), 0.0), vec3(1.0));
    v_col = vec4(a_col.rgb * mix(vec3(1.0), l, u_lit), 1.0);
    gl_Position = u_proj * e;
}
)";

// The same for both: the colour times the frame's brightness, in the haze (from its start to its end).
const char *SHADE_FS = R"(
precision mediump float;
varying vec4 v_col;
varying float v_depth;
uniform vec4 u_bright;
uniform vec3 u_haze;
uniform vec2 u_fog;
void main() {
    float f = clamp((v_depth - u_fog.x) / max(u_fog.y - u_fog.x, 0.001), 0.0, 1.0);
    gl_FragColor = vec4(mix(v_col.rgb * u_bright.rgb, u_haze, f), u_bright.a);
}
)";

// Flat shapes in the World's own picture, from its top left (0 … 1 across and down).
const char *FLAT_VS = R"(
attribute vec2 a_pos;
attribute vec4 a_col;
varying vec4 v_col;
void main() {
    v_col = a_col;
    gl_Position = vec4(a_pos.x * 2.0 - 1.0, 1.0 - a_pos.y * 2.0, 0.0, 1.0);
}
)";

const char *FLAT_FS = R"(
precision mediump float;
varying vec4 v_col;
void main() { gl_FragColor = v_col; }
)";

const char *IMAGE_VS = R"(
attribute vec2 a_pos;
attribute vec2 a_uv;
varying vec2 v_uv;
void main() {
    v_uv = a_uv;
    gl_Position = vec4(a_pos, 0.0, 1.0);
}
)";

const char *IMAGE_FS = R"(
precision mediump float;
uniform sampler2D u_tex;
varying vec2 v_uv;
void main() { gl_FragColor = vec4(texture2D(u_tex, v_uv).rgb, 1.0); }
)";

GLuint shader(GLenum type, const char *src) {
    GLuint s = glCreateShader(type);
    glShaderSource(s, 1, &src, nullptr);
    glCompileShader(s);
    GLint ok = 0;
    glGetShaderiv(s, GL_COMPILE_STATUS, &ok);
    if (!ok) {
        glDeleteShader(s);
        return 0;
    }
    return s;
}

// A program, its attributes bound in the order given (0, 1, 2…).
GLuint program(const char *vs, const char *fs, std::initializer_list<const char *> attributes) {
    GLuint v = shader(GL_VERTEX_SHADER, vs), f = shader(GL_FRAGMENT_SHADER, fs);
    if (!v || !f) {
        if (v) glDeleteShader(v);
        if (f) glDeleteShader(f);
        return 0;
    }
    GLuint p = glCreateProgram();
    glAttachShader(p, v);
    glAttachShader(p, f);
    GLuint i = 0;
    for (const char *a : attributes) glBindAttribLocation(p, i++, a);
    glLinkProgram(p);
    glDeleteShader(v);
    glDeleteShader(f);
    GLint ok = 0;
    glGetProgramiv(p, GL_LINK_STATUS, &ok);
    if (!ok) {
        glDeleteProgram(p);
        return 0;
    }
    return p;
}

// 4 × 4 matrices, column after column (as GL takes them).
struct M4 {
    float m[16];
};

M4 identity() {
    M4 r{};
    r.m[0] = r.m[5] = r.m[10] = r.m[15] = 1;
    return r;
}

M4 mul(const M4 &a, const M4 &b) {
    M4 r{};
    for (int c = 0; c < 4; c++)
        for (int row = 0; row < 4; row++) {
            float s = 0;
            for (int k = 0; k < 4; k++) s += a.m[k * 4 + row] * b.m[c * 4 + k];
            r.m[c * 4 + row] = s;
        }
    return r;
}

M4 perspective(float fovyDeg, float aspect, float n, float f) {
    M4 r{};
    float t = 1.0f / tanf(fovyDeg * float(M_PI) / 360.0f);
    r.m[0] = t / aspect;
    r.m[5] = t;
    r.m[10] = (f + n) / (n - f);
    r.m[11] = -1;
    r.m[14] = 2 * f * n / (n - f);
    return r;
}

M4 lookAt(const float *e, const float *at) {
    float f[3] = {at[0] - e[0], at[1] - e[1], at[2] - e[2]};
    float l = sqrtf(f[0] * f[0] + f[1] * f[1] + f[2] * f[2]);
    if (l < 1e-6f) l = 1;
    for (float &v : f) v /= l;
    // side = f × up (up = y)
    float s[3] = {-f[2], 0, f[0]};
    l = sqrtf(s[0] * s[0] + s[2] * s[2]);
    if (l < 1e-6f) {
        s[0] = 1;
        s[2] = 0;
        l = 1;
    }
    s[0] /= l;
    s[2] /= l;
    float u[3] = {s[1] * f[2] - s[2] * f[1], s[2] * f[0] - s[0] * f[2], s[0] * f[1] - s[1] * f[0]};
    M4 r = identity();
    r.m[0] = s[0]; r.m[4] = s[1]; r.m[8] = s[2];
    r.m[1] = u[0]; r.m[5] = u[1]; r.m[9] = u[2];
    r.m[2] = -f[0]; r.m[6] = -f[1]; r.m[10] = -f[2];
    r.m[12] = -(s[0] * e[0] + s[1] * e[1] + s[2] * e[2]);
    r.m[13] = -(u[0] * e[0] + u[1] * e[1] + u[2] * e[2]);
    r.m[14] = f[0] * e[0] + f[1] * e[1] + f[2] * e[2];
    return r;
}

// A part's place (3 × 4, row after row) as a matrix.
M4 placeOf(const float *place) {
    M4 r = identity();
    for (int row = 0; row < 3; row++)
        for (int c = 0; c < 4; c++) r.m[c * 4 + row] = place[row * 4 + c];
    return r;
}

uint32_t hashU(uint32_t x) {
    x ^= x >> 16;
    x *= 0x7feb352d;
    x ^= x >> 15;
    x *= 0x846ca68b;
    x ^= x >> 16;
    return x;
}
float hashF(uint32_t x) { return (hashU(x) & 0xFFFFFF) / 16777216.0f; }

// Flat shapes for the World's picture: x, y (0 … 1 from its top left), r, g, b, a; sizes in fractions of its height.
struct Flat {
    std::vector<float> v;
    float aspect = 1;  // width over height
    void corner(float x, float y, const float *c) {
        v.insert(v.end(), {x, y, c[0], c[1], c[2], c[3]});
    }
    void tri(float x0, float y0, const float *c0, float x1, float y1, const float *c1, float x2, float y2, const float *c2) {
        corner(x0, y0, c0);
        corner(x1, y1, c1);
        corner(x2, y2, c2);
    }
    void rect(float x0, float y0, float x1, float y1, const float *top, const float *bottom) {
        tri(x0, y0, top, x1, y0, top, x1, y1, bottom);
        tri(x0, y0, top, x1, y1, bottom, x0, y1, bottom);
    }
    // A square of half side [r] (of the height) about (cx, cy).
    void square(float cx, float cy, float r, const float *c) {
        float rx = r / aspect;
        rect(cx - rx, cy - r, cx + rx, cy + r, c, c);
    }
    // A disc from [inner] at the middle to [outer] at its edge.
    void fan(float cx, float cy, float r, const float *inner, const float *outer, int n) {
        for (int i = 0; i < n; i++) {
            float t0 = i * 2 * float(M_PI) / n, t1 = (i + 1) * 2 * float(M_PI) / n;
            tri(cx, cy, inner, cx + cosf(t0) * r / aspect, cy + sinf(t0) * r, outer, cx + cosf(t1) * r / aspect, cy + sinf(t1) * r, outer);
        }
    }
};

// What Kodi had in GL, put back as it was.
struct Saved {
    GLint fbo, viewport[4], program, arrayBuffer, elementBuffer, activeTexture, texture, scissorBox[4];
    GLint blendSrcRgb, blendDstRgb, blendSrcAlpha, blendDstAlpha, depthFunc;
    GLboolean blend, depth, cull, scissor, depthMask;
    GLfloat clear[4];
    void take() {
        glGetIntegerv(GL_FRAMEBUFFER_BINDING, &fbo);
        glGetIntegerv(GL_VIEWPORT, viewport);
        glGetIntegerv(GL_CURRENT_PROGRAM, &program);
        glGetIntegerv(GL_ARRAY_BUFFER_BINDING, &arrayBuffer);
        glGetIntegerv(GL_ELEMENT_ARRAY_BUFFER_BINDING, &elementBuffer);
        glGetIntegerv(GL_ACTIVE_TEXTURE, &activeTexture);
        glActiveTexture(GL_TEXTURE0);
        glGetIntegerv(GL_TEXTURE_BINDING_2D, &texture);
        glGetIntegerv(GL_SCISSOR_BOX, scissorBox);
        glGetIntegerv(GL_BLEND_SRC_RGB, &blendSrcRgb);
        glGetIntegerv(GL_BLEND_DST_RGB, &blendDstRgb);
        glGetIntegerv(GL_BLEND_SRC_ALPHA, &blendSrcAlpha);
        glGetIntegerv(GL_BLEND_DST_ALPHA, &blendDstAlpha);
        glGetIntegerv(GL_DEPTH_FUNC, &depthFunc);
        glGetBooleanv(GL_DEPTH_WRITEMASK, &depthMask);
        glGetFloatv(GL_COLOR_CLEAR_VALUE, clear);
        blend = glIsEnabled(GL_BLEND);
        depth = glIsEnabled(GL_DEPTH_TEST);
        cull = glIsEnabled(GL_CULL_FACE);
        scissor = glIsEnabled(GL_SCISSOR_TEST);
    }
    void put() {
        glBindFramebuffer(GL_FRAMEBUFFER, GLuint(fbo));
        glViewport(viewport[0], viewport[1], viewport[2], viewport[3]);
        glUseProgram(GLuint(program));
        glBindBuffer(GL_ARRAY_BUFFER, GLuint(arrayBuffer));
        glBindBuffer(GL_ELEMENT_ARRAY_BUFFER, GLuint(elementBuffer));
        glBindTexture(GL_TEXTURE_2D, GLuint(texture));
        glActiveTexture(GLenum(activeTexture));
        glScissor(scissorBox[0], scissorBox[1], scissorBox[2], scissorBox[3]);
        glBlendFuncSeparate(GLenum(blendSrcRgb), GLenum(blendDstRgb), GLenum(blendSrcAlpha), GLenum(blendDstAlpha));
        glDepthFunc(GLenum(depthFunc));
        glDepthMask(depthMask);
        glClearColor(clear[0], clear[1], clear[2], clear[3]);
        (blend ? glEnable : glDisable)(GL_BLEND);
        (depth ? glEnable : glDisable)(GL_DEPTH_TEST);
        (cull ? glEnable : glDisable)(GL_CULL_FACE);
        (scissor ? glEnable : glDisable)(GL_SCISSOR_TEST);
        for (GLuint i = 0; i < 3; i++) glDisableVertexAttribArray(i);
    }
};

// The textured square [tex] into [box] of the viewport [vp], scissored to it.
void blit(GLuint imageProgram, GLuint tex, const PixelBox &box, const GLint *vp, bool topRowFirst) {
    float x0 = float(box.x - vp[0]) / vp[2] * 2 - 1, x1 = float(box.x + box.w - vp[0]) / vp[2] * 2 - 1;
    float y0 = float(box.y - vp[1]) / vp[3] * 2 - 1, y1 = float(box.y + box.h - vp[1]) / vp[3] * 2 - 1;
    float vb = topRowFirst ? 1.0f : 0.0f, vt = topRowFirst ? 0.0f : 1.0f;
    const float q[] = {x0, y0, 0, vb, x1, y0, 1, vb, x1, y1, 1, vt, x0, y0, 0, vb, x1, y1, 1, vt, x0, y1, 0, vt};
    glViewport(vp[0], vp[1], vp[2], vp[3]);
    glEnable(GL_SCISSOR_TEST);
    glScissor(box.x, box.y, box.w, box.h);
    glDisable(GL_BLEND);
    glDisable(GL_DEPTH_TEST);
    glDisable(GL_CULL_FACE);
    glUseProgram(imageProgram);
    glActiveTexture(GL_TEXTURE0);
    glBindTexture(GL_TEXTURE_2D, tex);
    glUniform1i(glGetUniformLocation(imageProgram, "u_tex"), 0);
    glBindBuffer(GL_ARRAY_BUFFER, 0);
    glEnableVertexAttribArray(0);
    glEnableVertexAttribArray(1);
    glVertexAttribPointer(0, 2, GL_FLOAT, GL_FALSE, 16, q);
    glVertexAttribPointer(1, 2, GL_FLOAT, GL_FALSE, 16, q + 2);
    glDrawArrays(GL_TRIANGLES, 0, 6);
    glDisableVertexAttribArray(0);
    glDisableVertexAttribArray(1);
}

}  // namespace

bool World::ensureGl() {
    if (glReady_) return true;
    if (glBroken_) return false;
    landProgram_ = program(LAND_VS, SHADE_FS, {"a_pos", "a_col"});
    figureProgram_ = program(FIGURE_VS, SHADE_FS, {"a_pos", "a_nrm", "a_col"});
    flatProgram_ = program(FLAT_VS, FLAT_FS, {"a_pos", "a_col"});
    imageProgram_ = program(IMAGE_VS, IMAGE_FS, {"a_pos", "a_uv"});
    if (!landProgram_ || !figureProgram_ || !flatProgram_ || !imageProgram_) {
        report("World: the OpenGL ES programs were not made");
        glBroken_ = true;
        return false;
    }
    glReady_ = true;
    return true;
}

void World::upload(Mesh &m) {
    if (m.uploaded) return;
    m.uploaded = true;
    if (m.vertices.empty() || m.index.empty()) return;
    glGenBuffers(1, &m.vbo);
    glGenBuffers(1, &m.ibo);
    glBindBuffer(GL_ARRAY_BUFFER, m.vbo);
    glBufferData(GL_ARRAY_BUFFER, GLsizeiptr(m.vertices.size()), m.vertices.data(), GL_STATIC_DRAW);
    glBindBuffer(GL_ELEMENT_ARRAY_BUFFER, m.ibo);
    glBufferData(GL_ELEMENT_ARRAY_BUFFER, GLsizeiptr(m.index.size() * 2), m.index.data(), GL_STATIC_DRAW);
    // (The graphics keep them now.)
    std::vector<uint8_t>().swap(m.vertices);
    std::vector<uint16_t>().swap(m.index);
}

void World::freeGl(Mesh &m) {
    if (m.vbo) glDeleteBuffers(1, &m.vbo);
    if (m.ibo) glDeleteBuffers(1, &m.ibo);
    m.vbo = m.ibo = 0;
}

void World::drawFlat(const std::vector<float> &v, unsigned mode) {
    if (v.empty()) return;
    glUseProgram(flatProgram_);
    glBindBuffer(GL_ARRAY_BUFFER, 0);
    glEnableVertexAttribArray(0);
    glEnableVertexAttribArray(1);
    glVertexAttribPointer(0, 2, GL_FLOAT, GL_FALSE, 24, v.data());
    glVertexAttribPointer(1, 4, GL_FLOAT, GL_FALSE, 24, v.data() + 2);
    glDrawArrays(mode, 0, GLsizei(v.size() / 6));
    glDisableVertexAttribArray(0);
    glDisableVertexAttribArray(1);
}

void World::releaseGl() {
    {
        std::lock_guard<std::mutex> g(lock_);
        for (auto &m : meshes_) {
            freeGl(*m.second);
            m.second->uploaded = false;
        }
        for (auto &m : dropped_) freeGl(*m);
        dropped_.clear();
        // (Their points went to the graphics: those still kept must come again.)
        for (auto it = meshes_.begin(); it != meshes_.end();)
            if (it->second->vertices.empty()) it = meshes_.erase(it);
            else ++it;
    }
    for (GLuint p : {landProgram_, figureProgram_, flatProgram_, imageProgram_})
        if (p) glDeleteProgram(p);
    landProgram_ = figureProgram_ = flatProgram_ = imageProgram_ = 0;
    if (fbo_) glDeleteFramebuffers(1, &fbo_);
    if (fboTexture_) glDeleteTextures(1, &fboTexture_);
    if (fboDepth_) glDeleteRenderbuffers(1, &fboDepth_);
    if (artTexture_) glDeleteTextures(1, &artTexture_);
    fbo_ = fboTexture_ = fboDepth_ = artTexture_ = 0;
    fboW_ = fboH_ = artTexW_ = artTexH_ = 0;
    glReady_ = false;
}

bool World::paintArt(const PixelBox &box) {
    if (box.w <= 0 || box.h <= 0) return false;
    std::lock_guard<std::mutex> g(artLock_);
    if (art_.empty() || artPieces_ == 0 || nowMs() - artCame_ > 5000) return false;
    if (!ensureGl()) return false;
    Saved saved;
    saved.take();
    if (!artTexture_) {
        glGenTextures(1, &artTexture_);
        artFresh_ = true;
    }
    glBindTexture(GL_TEXTURE_2D, artTexture_);
    if (artFresh_) {
        glPixelStorei(GL_UNPACK_ALIGNMENT, 2);
        if (artTexW_ != artW_ || artTexH_ != artH_) {
            glTexImage2D(GL_TEXTURE_2D, 0, GL_RGB, artW_, artH_, 0, GL_RGB, GL_UNSIGNED_SHORT_5_6_5, art_.data());
            artTexW_ = artW_;
            artTexH_ = artH_;
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
        } else {
            glTexSubImage2D(GL_TEXTURE_2D, 0, 0, 0, artW_, artH_, GL_RGB, GL_UNSIGNED_SHORT_5_6_5, art_.data());
        }
        artFresh_ = false;
    }
    blit(imageProgram_, artTexture_, box, saved.viewport, true);
    saved.put();
    return true;
}

bool World::paintWorld(const PixelBox &box) {
    if (box.w <= 0 || box.h <= 0) return false;
    std::lock_guard<std::mutex> g(lock_);
    for (auto &m : dropped_) freeGl(*m);
    dropped_.clear();
    uint64_t now = nowMs();
    if (kept_.empty() || now - kept_.back()->came > 2000) return false;
    if (!ensureGl()) return false;

    // The moment shown: a little behind the newest, between the two frames around it.
    double at = double(now) - clockGap_ - BEHIND_MS;
    const Frame *a = kept_.front().get(), *b = nullptr;
    float k = 0;
    if (at >= kept_.back()->t) {
        a = kept_.back().get();
    } else {
        for (int i = int(kept_.size()) - 2; i >= 0; i--) {
            if (kept_[size_t(i)]->t <= at) {
                a = kept_[size_t(i)].get();
                b = kept_[size_t(i) + 1].get();
                k = float((at - a->t) / std::max(b->t - a->t, 1.0));
                break;
            }
        }
    }
    const Frame *shown = b ? b : a;
    float gv[36];
    for (int i = 0; i < 36; i++) gv[i] = b ? a->f[i] + (b->f[i] - a->f[i]) * k : a->f[i];
    if (b && (a->f[30] < 0 || b->f[30] < 0)) {
        gv[30] = (k < 0.5f ? a : b)->f[30];
        gv[31] = (k < 0.5f ? a : b)->f[31];
    }
    // gv: eye 0-2, at 3-5, fov 6, near 7, far 8, sun dir 9-11, sun light 12-14, sky light 15-17, brightness 18,
    // haze 19-21, haze from 22, to 23, sky top 24-26, bottom 27-29, sun x, y 30-31, sun colour 32-34, night 35.

    // Its own picture: as the box, at most WORLD_PIXELS_HIGH high.
    int fh = std::min(box.h, WORLD_PIXELS_HIGH);
    int fw = std::max(1, std::min(2048, int(lroundf(float(box.w) * fh / box.h))));
    Saved saved;
    saved.take();
    if (!fbo_ || fw != fboW_ || fh != fboH_) {
        if (!fbo_) glGenFramebuffers(1, &fbo_);
        if (!fboTexture_) glGenTextures(1, &fboTexture_);
        if (!fboDepth_) glGenRenderbuffers(1, &fboDepth_);
        glBindTexture(GL_TEXTURE_2D, fboTexture_);
        glTexImage2D(GL_TEXTURE_2D, 0, GL_RGB, fw, fh, 0, GL_RGB, GL_UNSIGNED_BYTE, nullptr);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
        glBindRenderbuffer(GL_RENDERBUFFER, fboDepth_);
        glRenderbufferStorage(GL_RENDERBUFFER, GL_DEPTH_COMPONENT16, fw, fh);
        glBindFramebuffer(GL_FRAMEBUFFER, fbo_);
        glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, fboTexture_, 0);
        glFramebufferRenderbuffer(GL_FRAMEBUFFER, GL_DEPTH_ATTACHMENT, GL_RENDERBUFFER, fboDepth_);
        if (glCheckFramebufferStatus(GL_FRAMEBUFFER) != GL_FRAMEBUFFER_COMPLETE) {
            report("World: no picture of its own (framebuffer)");
            saved.put();
            glBroken_ = true;
            return false;
        }
        fboW_ = fw;
        fboH_ = fh;
    }
    glBindFramebuffer(GL_FRAMEBUFFER, fbo_);
    glViewport(0, 0, fw, fh);
    glDisable(GL_SCISSOR_TEST);
    glDisable(GL_CULL_FACE);
    glDisable(GL_BLEND);
    glDisable(GL_DEPTH_TEST);

    // The sky, flat behind everything: a gradient to the horizon, the sun (or moon) and its glow.
    Flat sky;
    sky.aspect = float(fw) / fh;
    const float horizon = 0.55f;
    float top[4] = {std::min(gv[24] * gv[18] * 1.1f, 1.0f), std::min(gv[25] * gv[18] * 1.1f, 1.0f), std::min(gv[26] * gv[18] * 1.1f, 1.0f), 1};
    float bottom[4] = {gv[27], gv[28], gv[29], 1};
    sky.rect(0, 0, 1, horizon, top, bottom);
    sky.rect(0, horizon, 1, 1, bottom, bottom);
    drawFlat(sky.v, GL_TRIANGLES);
    sky.v.clear();
    glEnable(GL_BLEND);
    glBlendFunc(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA);
    if (gv[30] >= 0) {
        float glow[4] = {gv[32], gv[33], gv[34], 70 / 255.0f}, clear[4] = {gv[32], gv[33], gv[34], 0};
        sky.fan(gv[30], gv[31], 0.06f * 2.4f, glow, clear, 36);
        float disc[4] = {1.0f, 0.95f, 0.82f, 1};
        if (gv[35] > 0.5f) disc[0] = 0.92f, disc[1] = 0.94f, disc[2] = 1.0f;
        sky.fan(gv[30], gv[31], 0.06f, disc, disc, 36);
    }
    float skyT = float(now % 3600000ULL) / 1000.0f;
    // The Three Kings' star, on its day.
    if (starX_ >= 0 && now - skyCame_ < 2000) {
        float s = 0.9f + 0.1f * sinf(skyT * 3);
        float warm[4] = {1, 0.95f, 0.75f, 0.55f}, warm0[4] = {1, 0.95f, 0.75f, 0}, white[4] = {1, 1, 0.95f, 1}, white0[4] = {1, 1, 0.95f, 0};
        sky.fan(starX_, starY_, s * 0.07f, warm, warm0, 20);
        for (int j = 0; j < 8; j++) {
            float an = j * float(M_PI) / 4, len = s * (j & 1 ? 0.035f : 0.09f), w = s * 0.004f;
            float dx = cosf(an), dy = sinf(an), A = sky.aspect;
            sky.tri(starX_ - dy * w / A, starY_ + dx * w, white, starX_ + dx * len / A, starY_ + dy * len, white0, starX_ + dy * w / A, starY_ - dx * w, white);
            sky.tri(starX_ - dy * w / A, starY_ + dx * w, white, starX_ - dx * len / A, starY_ - dy * len, white0, starX_ + dy * w / A, starY_ - dx * w, white);
        }
        sky.fan(starX_, starY_, s * 0.012f, white, white0, 20);
    }
    drawFlat(sky.v, GL_TRIANGLES);

    // The world, in 3D.
    glDisable(GL_BLEND);
    glEnable(GL_DEPTH_TEST);
    glDepthFunc(GL_LEQUAL);
    glDepthMask(GL_TRUE);
    glClear(GL_DEPTH_BUFFER_BIT);
    M4 proj = perspective(gv[6], float(fw) / fh, gv[7], gv[8]);
    M4 view = lookAt(gv, gv + 3);
    float bright = std::min(gv[18], 1.0f);
    float haze[3] = {gv[19], gv[20], gv[21]};

    // The land: its own colours (lit where it was made), times the brightness.
    glUseProgram(landProgram_);
    glUniformMatrix4fv(glGetUniformLocation(landProgram_, "u_proj"), 1, GL_FALSE, proj.m);
    glUniform4f(glGetUniformLocation(landProgram_, "u_bright"), bright, bright, bright, 1);
    glUniform3fv(glGetUniformLocation(landProgram_, "u_haze"), 1, haze);
    glUniform2f(glGetUniformLocation(landProgram_, "u_fog"), gv[22], gv[23]);
    GLint landMv = glGetUniformLocation(landProgram_, "u_mv");
    glEnableVertexAttribArray(0);
    glEnableVertexAttribArray(1);
    for (uint32_t id : shown->pieces) {
        auto it = meshes_.find(id);
        if (it == meshes_.end() || it->second->kind != LAND) continue;
        Mesh &m = *it->second;
        upload(m);
        if (!m.vbo) continue;
        M4 model = identity();
        model.m[0] = model.m[5] = model.m[10] = 0.01f;
        model.m[14] = m.z0;
        M4 mv = mul(view, model);
        glUniformMatrix4fv(landMv, 1, GL_FALSE, mv.m);
        glBindBuffer(GL_ARRAY_BUFFER, m.vbo);
        glBindBuffer(GL_ELEMENT_ARRAY_BUFFER, m.ibo);
        glVertexAttribPointer(0, 3, GL_SHORT, GL_FALSE, 12, (const void *)0);
        glVertexAttribPointer(1, 4, GL_UNSIGNED_BYTE, GL_TRUE, 12, (const void *)8);
        GLint size = 0;
        glGetBufferParameteriv(GL_ELEMENT_ARRAY_BUFFER, GL_BUFFER_SIZE, &size);
        glDrawElements(GL_TRIANGLES, size / 2, GL_UNSIGNED_SHORT, (const void *)0);
    }

    // The figures: lit by the sun and the sky (but what glows), then the see-through ones.
    glUseProgram(figureProgram_);
    glUniformMatrix4fv(glGetUniformLocation(figureProgram_, "u_proj"), 1, GL_FALSE, proj.m);
    glUniform3fv(glGetUniformLocation(figureProgram_, "u_haze"), 1, haze);
    glUniform2f(glGetUniformLocation(figureProgram_, "u_fog"), gv[22], gv[23]);
    {
        // The sun's direction in the eye's frame.
        float d[3];
        for (int r = 0; r < 3; r++) d[r] = view.m[r] * gv[9] + view.m[4 + r] * gv[10] + view.m[8 + r] * gv[11];
        float l = sqrtf(d[0] * d[0] + d[1] * d[1] + d[2] * d[2]);
        if (l > 1e-6f)
            for (float &v : d) v /= l;
        glUniform3fv(glGetUniformLocation(figureProgram_, "u_light"), 1, d);
    }
    glUniform3f(glGetUniformLocation(figureProgram_, "u_sun"), gv[12], gv[13], gv[14]);
    glUniform3f(glGetUniformLocation(figureProgram_, "u_amb"), gv[15] * 0.47f, gv[16] * 0.47f, gv[17] * 0.47f);
    GLint figMv = glGetUniformLocation(figureProgram_, "u_mv"), figN = glGetUniformLocation(figureProgram_, "u_nmat");
    GLint figLit = glGetUniformLocation(figureProgram_, "u_lit"), figBright = glGetUniformLocation(figureProgram_, "u_bright");
    glEnableVertexAttribArray(2);
    for (int pass = 0; pass < 3; pass++) {
        // 0: lit, 1: glowing, 2: see-through.
        glUniform1f(figLit, pass == 1 ? 0.0f : 1.0f);
        if (pass == 2) {
            glEnable(GL_BLEND);
            glBlendFunc(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA);
            glDepthMask(GL_FALSE);
        }
        for (size_t i = 0; i < shown->parts.size(); i++) {
            const Placed &q = shown->parts[i];
            // Where it is now: between the two frames (as it is in the newer when the older did not have it).
            const Placed *was = nullptr;
            if (b) {
                uint32_t id = q.id;
                if (i < a->parts.size() && a->parts[i].id == id) {
                    bool same = true;
                    for (size_t j = 0; j < i && same; j++)
                        if ((b->parts[j].id == id) != (a->parts[j].id == id)) same = false;
                    if (same) was = &a->parts[i];
                }
                if (!was) {
                    int nth = 0;
                    for (size_t j = 0; j < i; j++)
                        if (b->parts[j].id == id) nth++;
                    for (const Placed &o : a->parts)
                        if (o.id == id && nth-- == 0) {
                            was = &o;
                            break;
                        }
                }
            }
            float alpha = was ? was->alpha + (q.alpha - was->alpha) * k : q.alpha;
            if ((pass == 2) != (alpha < 0.99f)) continue;
            auto it = meshes_.find(q.id);
            if (it == meshes_.end() || it->second->kind != FIGURE) continue;
            Mesh &m = *it->second;
            upload(m);
            if (!m.vbo) continue;
            int from = pass == 1 ? m.lit : 0, count = pass == 1 ? m.glowing : m.lit;
            if (count < 3) continue;
            float place[12];
            for (int c = 0; c < 12; c++) place[c] = was ? was->place[c] + (q.place[c] - was->place[c]) * k : q.place[c];
            M4 mv = mul(view, placeOf(place));
            float nm[9] = {mv.m[0], mv.m[1], mv.m[2], mv.m[4], mv.m[5], mv.m[6], mv.m[8], mv.m[9], mv.m[10]};
            float s = m.reach / 32767.0f;
            M4 scale = identity();
            scale.m[0] = scale.m[5] = scale.m[10] = s;
            M4 mvs = mul(mv, scale);
            glUniformMatrix4fv(figMv, 1, GL_FALSE, mvs.m);
            glUniformMatrix3fv(figN, 1, GL_FALSE, nm);
            glUniform4f(figBright, bright, bright, bright, std::min(std::max(alpha, 0.0f), 1.0f));
            glBindBuffer(GL_ARRAY_BUFFER, m.vbo);
            glBindBuffer(GL_ELEMENT_ARRAY_BUFFER, m.ibo);
            glVertexAttribPointer(0, 3, GL_SHORT, GL_FALSE, 16, (const void *)0);
            glVertexAttribPointer(1, 3, GL_BYTE, GL_TRUE, 16, (const void *)8);
            glVertexAttribPointer(2, 4, GL_UNSIGNED_BYTE, GL_TRUE, 16, (const void *)12);
            glDrawElements(GL_TRIANGLES, count, GL_UNSIGNED_SHORT, (const void *)(size_t(from) * 2));
        }
    }
    glDisableVertexAttribArray(2);
    glDisableVertexAttribArray(1);
    glDisableVertexAttribArray(0);
    glBindBuffer(GL_ELEMENT_ARRAY_BUFFER, 0);
    glDepthMask(GL_TRUE);
    glDisable(GL_DEPTH_TEST);

    // Snow and rain over the world (nearer flakes bigger and quicker), and the new year's fireworks.
    if (now - skyCame_ < 2000) {
        Flat w;
        w.aspect = float(fw) / fh;
        int flakes = int(snow_ * 220), drops = int(rain_ * 160);
        for (int i = 0; i < flakes; i++) {
            float near = hashF(uint32_t(i * 5 + 1)), speed = 0.05f + 0.12f * near;
            float y = fmodf(hashF(uint32_t(i * 5 + 2)) + skyT * speed, 1.0f);
            float x = fmodf(hashF(uint32_t(i * 5 + 3)) + 0.02f * sinf(skyT * (0.6f + near) + i) + 1.0f, 1.0f);
            float c[4] = {1, 1, 1, 0.55f + 0.4f * near};
            w.square(x, y, (0.7f + 1.8f * near) / 480.0f, c);
        }
        for (int i = 0; i < drops; i++) {
            float near = hashF(uint32_t(i * 3 + 11)), speed = 0.9f + 0.8f * near, len = 0.025f + 0.04f * near;
            float y = fmodf(hashF(uint32_t(i * 3 + 12)) + skyT * speed, 1.0f), x = hashF(uint32_t(i * 3 + 13));
            float c[4] = {0.75f, 0.8f, 0.9f, 0.3f + 0.3f * near}, c0[4] = {0.75f, 0.8f, 0.9f, 0};
            float dx = 0.8f / 480.0f / w.aspect, slant = len * 0.12f / w.aspect;
            w.tri(x, y - len, c0, x + dx, y - len, c0, x + dx - slant, y, c);
            w.tri(x, y - len, c0, x + dx - slant, y, c, x - slant, y, c);
        }
        glEnable(GL_BLEND);
        glBlendFunc(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA);
        drawFlat(w.v, GL_TRIANGLES);
        if (show_) {
            static const float hue[6][3] = {{1, 0.35f, 0.3f}, {1, 0.85f, 0.3f}, {0.4f, 0.8f, 1}, {0.6f, 1, 0.5f}, {1, 0.5f, 0.95f}, {1, 1, 1}};
            const float every = 0.55f, life = 2.0f;
            Flat fw2;
            fw2.aspect = w.aspect;
            int last = int(skyT / every);
            for (int n = last - 3; n <= last; n++) {
                float age = skyT - n * every;
                if (n < 0 || age < 0 || age > life) continue;
                float bx = 0.12f + 0.76f * hashF(uint32_t(n * 7 + 1)), by = 0.08f + 0.2f * hashF(uint32_t(n * 7 + 2));
                const float *c = hue[hashU(uint32_t(n * 7 + 3)) % 6];
                if (age < 0.4f) {
                    float kk = age / 0.4f, y = 0.6f + (by - 0.6f) * (1 - (1 - kk) * (1 - kk));
                    float rc[4] = {1, 0.9f, 0.7f, 1};
                    fw2.square(bx, y, 1.5f / 480.0f, rc);
                    continue;
                }
                float kk = (age - 0.4f) / (life - 0.4f), fade = 1 - kk;
                if (kk < 0.15f) {
                    float gc[4] = {c[0], c[1], c[2], 0.5f}, g0[4] = {c[0], c[1], c[2], 0};
                    fw2.fan(bx, by, 0.12f * (1 - kk / 0.15f), gc, g0, 20);
                }
                int sparks = 34;
                float reach = 0.1f + 0.06f * hashF(uint32_t(n * 7 + 4));
                for (int i = 0; i < sparks; i++) {
                    float an = i * 2 * float(M_PI) / sparks + hashF(uint32_t(n * 97 + i)) * 0.2f, sp = 0.75f + 0.25f * hashF(uint32_t(n * 31 + i));
                    float d = reach * sp * (1 - (1 - kk) * (1 - kk) * (1 - kk));
                    float x = bx + cosf(an) * d / w.aspect, y = by + sinf(an) * d + 0.08f * kk * kk;
                    float tw = 0.6f + 0.4f * hashF(uint32_t(n * 13 + i + int(skyT * 20)));
                    float sc[4] = {c[0], c[1], c[2], fade * tw}, sc2[4] = {c[0], c[1], c[2], fade * 0.6f};
                    fw2.square(x, y, 2.0f / 480.0f, sc);
                    float d2 = d * 0.8f;
                    fw2.square(bx + cosf(an) * d2 / w.aspect, by + sinf(an) * d2 + 0.07f * kk * kk, 1.3f / 480.0f, sc2);
                }
            }
            glBlendFunc(GL_SRC_ALPHA, GL_ONE);
            drawFlat(fw2.v, GL_TRIANGLES);
        }
    }

    // The World's picture into its place on the screen.
    glBindFramebuffer(GL_FRAMEBUFFER, GLuint(saved.fbo));
    blit(imageProgram_, fboTexture_, box, saved.viewport, false);
    saved.put();
    return true;
}

}  // namespace atv
