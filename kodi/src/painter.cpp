#include "painter.h"

#include <cmath>
#include <cstring>
#include <vector>

namespace atv {

enum { POLYGON = 0, RECT = 1, CIRCLE = 2, LINE = 3, RING = 4, GRADIENT = 5, COVER = 6, TEXT = 7 };

static uint32_t be32(const uint8_t *p) { return (uint32_t(p[0]) << 24) | (uint32_t(p[1]) << 16) | (uint32_t(p[2]) << 8) | p[3]; }
static int16_t be16(const uint8_t *p) { return int16_t((uint16_t(p[0]) << 8) | p[1]); }
static float q(const uint8_t *p) { return be16(p) / 4.0f; }
static float bef(const uint8_t *p) {
    uint32_t v = be32(p);
    float f;
    memcpy(&f, &v, 4);
    return f;
}

static Rgba colour(uint32_t argb) { return Rgba{uint8_t(argb >> 16), uint8_t(argb >> 8), uint8_t(argb), uint8_t(argb >> 24)}; }

Vertex Painter::at(float x, float y, Rgba c) const {
    return Vertex{originX_ + x * zoom_ + pivotX_ - pivotX_ * zoom_ + shiftX_, originY_ + y * zoom_ + pivotY_ - pivotY_ * zoom_ + shiftY_, 0, 0, c};
}

static int segmentsFor(float r) {
    int n = int(r * 0.8f) + 8;
    return n > 48 ? 48 : n;
}

void Painter::fan(float cx, float cy, float r, Rgba c) {
    int n = segmentsFor(r);
    Vertex m = at(cx, cy, c);
    Vertex prev = at(cx + r, cy, c);
    for (int i = 1; i <= n; i++) {
        float t = i * 2 * float(M_PI) / n;
        Vertex v = at(cx + cosf(t) * r, cy + sinf(t) * r, c);
        out_.tri(m, prev, v);
        prev = v;
    }
}

void Painter::ring(float cx, float cy, float r, float w, Rgba c) {
    int n = segmentsFor(r + w);
    float r0 = r - w / 2, r1 = r + w / 2;
    if (r0 < 0) r0 = 0;
    Vertex a0 = at(cx + r0, cy, c), a1 = at(cx + r1, cy, c);
    for (int i = 1; i <= n; i++) {
        float t = i * 2 * float(M_PI) / n, cs = cosf(t), sn = sinf(t);
        Vertex b0 = at(cx + cs * r0, cy + sn * r0, c), b1 = at(cx + cs * r1, cy + sn * r1, c);
        out_.tri(a0, a1, b1);
        out_.tri(a0, b1, b0);
        a0 = b0;
        a1 = b1;
    }
}

void Painter::quad(float x0, float y0, float x1, float y1, float x2, float y2, float x3, float y3, Rgba a, Rgba b) {
    Vertex v0 = at(x0, y0, a), v1 = at(x1, y1, a), v2 = at(x2, y2, b), v3 = at(x3, y3, b);
    out_.tri(v0, v1, v2);
    out_.tri(v0, v2, v3);
}

// ---------- Polygons: cut into triangles, ear by ear ----------

static std::vector<float> px, py;
static std::vector<int> nextOf, prevOf;

static float cross(int a, int b, int c) { return (px[b] - px[a]) * (py[c] - py[a]) - (py[b] - py[a]) * (px[c] - px[a]); }
static bool inside(int a, int b, int c, int p) { return cross(a, b, p) >= 0 && cross(b, c, p) >= 0 && cross(c, a, p) >= 0; }

void Painter::polygon(int n, Rgba c) {
    if (n < 3) return;
    // Turned the same way always (positive area in these axes).
    float area = 0;
    for (int i = 0; i < n; i++) {
        int j = (i + 1) % n;
        area += px[i] * py[j] - px[j] * py[i];
    }
    if (area < 0) {
        for (int i = 0, j = n - 1; i < j; i++, j--) {
            std::swap(px[i], px[j]);
            std::swap(py[i], py[j]);
        }
    }
    // Convex (no corner turning the other way): one fan.
    bool convex = true;
    for (int i = 0; i < n && convex; i++)
        if (cross(i, (i + 1) % n, (i + 2) % n) < -0.01f) convex = false;
    if (convex) {
        Vertex a = at(px[0], py[0], c);
        for (int i = 1; i + 1 < n; i++) out_.tri(a, at(px[i], py[i], c), at(px[i + 1], py[i + 1], c));
        return;
    }
    nextOf.resize(n);
    prevOf.resize(n);
    for (int i = 0; i < n; i++) {
        nextOf[i] = (i + 1) % n;
        prevOf[i] = (i + n - 1) % n;
    }
    int left = n, cur = 0, tries = 0;
    while (left > 3) {
        int a = prevOf[cur], b = cur, d = nextOf[cur];
        bool ear = cross(a, b, d) > 0;
        if (ear) {
            for (int p = nextOf[d]; p != a; p = nextOf[p]) {
                if (inside(a, b, d, p)) {
                    ear = false;
                    break;
                }
            }
        }
        // Gone round once finding none (the polygon crosses itself): this corner anyway.
        if (ear || tries > left) {
            out_.tri(at(px[a], py[a], c), at(px[b], py[b], c), at(px[d], py[d], c));
            nextOf[a] = d;
            prevOf[d] = a;
            left--;
            cur = d;
            tries = 0;
        } else {
            cur = d;
            tries++;
        }
    }
    int a = prevOf[cur], b = cur, d = nextOf[cur];
    out_.tri(at(px[a], py[a], c), at(px[b], py[b], c), at(px[d], py[d], c));
}

// An open line through the points, [w] wide, round at its ends and corners.
void Painter::line(int n, float w, Rgba c) {
    float h = w / 2;
    for (int i = 0; i + 1 < n; i++) {
        float dx = px[i + 1] - px[i], dy = py[i + 1] - py[i];
        float len = sqrtf(dx * dx + dy * dy);
        if (len < 0.001f) continue;
        float nx = -dy / len * h, ny = dx / len * h;
        quad(px[i] + nx, py[i] + ny, px[i + 1] + nx, py[i + 1] + ny, px[i + 1] - nx, py[i + 1] - ny, px[i] - nx, py[i] - ny, c, c);
    }
    if (w >= 2.5f)
        for (int i = 0; i < n; i++) fan(px[i], py[i], h, c);
}

// Words centred on (x, y), [height] high, turned by [angle] (clockwise), through the camera.
void Painter::words(const char *s, int n, float x, float y, float height, float angle, Rgba c) {
    float cw = height / 2, cs = cosf(angle), sn = sinf(angle);
    float x0 = -n * cw / 2, y0 = -height / 2;
    for (int i = 0; i < n; i++) {
        unsigned ch = (unsigned char)s[i];
        if (ch < 32 || ch > 126) ch = '?';
        if (ch == ' ') continue;
        int g = ch - 32;
        float u0 = float((g % FONT_COLUMNS) * CELL_W) / FONT_W, v0 = float((g / FONT_COLUMNS) * CELL_H) / FONT_H;
        float u1 = u0 + float(CELL_W) / FONT_W, v1 = v0 + float(CELL_H) / FONT_H;
        float lx[4] = {x0 + i * cw, x0 + (i + 1) * cw, x0 + (i + 1) * cw, x0 + i * cw};
        float ly[4] = {y0, y0, y0 + height, y0 + height};
        float tu[4] = {u0, u1, u1, u0}, tv[4] = {v0, v0, v1, v1};
        Vertex v[4];
        for (int k = 0; k < 4; k++) {
            v[k] = at(x + lx[k] * cs - ly[k] * sn, y + lx[k] * sn + ly[k] * cs, c);
            v[k].u = tu[k];
            v[k].v = tv[k];
        }
        out_.textTri(v[0], v[1], v[2]);
        out_.textTri(v[0], v[2], v[3]);
    }
}

// ---------- A frame ----------

void Painter::shapes(const uint8_t *p, const uint8_t *end) {
    while (p + 5 <= end) {
        int kind = p[0];
        Rgba c = colour(be32(p + 1));
        p += 5;
        switch (kind) {
        case POLYGON:
        case LINE: {
            float w = 0;
            if (kind == LINE) {
                if (p + 2 > end) return;
                w = q(p);
                p += 2;
            }
            if (p + 2 > end) return;
            int n = uint16_t(be16(p));
            p += 2;
            if (p + n * 4 > end) return;
            px.resize(n);
            py.resize(n);
            for (int i = 0; i < n; i++) {
                px[i] = q(p + i * 4);
                py[i] = q(p + i * 4 + 2);
            }
            p += n * 4;
            if (kind == POLYGON) polygon(n, c);
            else line(n, w, c);
            break;
        }
        case RECT:
            if (p + 8 > end) return;
            quad(q(p), q(p + 2), q(p + 4), q(p + 2), q(p + 4), q(p + 6), q(p), q(p + 6), c, c);
            p += 8;
            break;
        case GRADIENT: {
            if (p + 12 > end) return;
            Rgba b = colour(be32(p));
            p += 4;
            quad(q(p), q(p + 2), q(p + 4), q(p + 2), q(p + 4), q(p + 6), q(p), q(p + 6), c, b);
            p += 8;
            break;
        }
        case CIRCLE:
            if (p + 6 > end) return;
            fan(q(p), q(p + 2), q(p + 4), c);
            p += 6;
            break;
        case RING:
            if (p + 8 > end) return;
            ring(q(p + 2), q(p + 4), q(p + 6), q(p), c);
            p += 8;
            break;
        case COVER: {
            if (p + 8 > end) return;
            // No picture here: a square of its colour.
            float x = q(p), y = q(p + 2), h = q(p + 4) / 2, a = be16(p + 6) / 1000.0f;
            float cs = cosf(a) * h, sn = sinf(a) * h;
            quad(x - cs + sn, y - sn - cs, x + cs + sn, y + sn - cs, x + cs - sn, y + sn + cs, x - cs - sn, y - sn + cs, c, c);
            p += 8;
            break;
        }
        case TEXT: {
            if (p + 9 > end) return;
            int n = p[8];
            if (p + 9 + n > end) return;
            words((const char *)p + 9, n, q(p), q(p + 2), q(p + 4), be16(p + 6) / 1000.0f, c);
            p += 9 + n;
            break;
        }
        default:
            return;
        }
    }
}

void Painter::frame(const Frame &f, float x, float y) {
    originX_ = x;
    originY_ = y;
    for (int i = 0; i < f.count && i < int(f.parts.size()); i++) {
        const std::vector<uint8_t> &d = f.parts[i];
        if (d.size() < 12) continue;
        const uint8_t *p = d.data() + 12;
        if (i == 0) {
            if (d.size() < 32) continue;
            zoom_ = bef(p);
            pivotX_ = bef(p + 4);
            pivotY_ = bef(p + 8);
            shiftX_ = bef(p + 12);
            shiftY_ = bef(p + 16);
            p += 20;
        }
        shapes(p, d.data() + d.size());
    }
    zoom_ = 1;
    pivotX_ = pivotY_ = shiftX_ = shiftY_ = 0;
    originX_ = originY_ = 0;
}

// ---------- Attacca TV's own screens ----------

void Painter::rect(float x0, float y0, float x1, float y1, Rgba top, Rgba bottom) { quad(x0, y0, x1, y0, x1, y1, x0, y1, top, bottom); }

void Painter::disc(float cx, float cy, float r, Rgba c) { fan(cx, cy, r, c); }

void Painter::box(float x0, float y0, float x1, float y1, float r, Rgba c) {
    rect(x0 + r, y0, x1 - r, y1, c, c);
    rect(x0, y0 + r, x0 + r, y1 - r, c, c);
    rect(x1 - r, y0 + r, x1, y1 - r, c, c);
    const float cx[4] = {x0 + r, x1 - r, x1 - r, x0 + r}, cy[4] = {y0 + r, y0 + r, y1 - r, y1 - r};
    for (int k = 0; k < 4; k++) {
        for (int i = 0; i < 8; i++) {
            float t0 = (k * 90 + 180 + i * 90.0f / 8) * float(M_PI) / 180, t1 = (k * 90 + 180 + (i + 1) * 90.0f / 8) * float(M_PI) / 180;
            out_.tri(at(cx[k], cy[k], c), at(cx[k] + cosf(t0) * r, cy[k] + sinf(t0) * r, c), at(cx[k] + cosf(t1) * r, cy[k] + sinf(t1) * r, c));
        }
    }
}

void Painter::text(float x, float y, float height, Rgba c, const std::string &s, float maxW) {
    std::string cut = s;
    if (maxW > 0 && textWidth(cut, height) > maxW) {
        int keep = int(maxW / (height / 2)) - 3;
        cut = cut.substr(0, keep < 0 ? 0 : size_t(keep)) + "...";
    }
    if (cut.empty()) return;
    words(cut.c_str(), int(cut.size()), x + textWidth(cut, height) / 2, y + height / 2, height, 0, c);
}

void Painter::textCentred(float cx, float y, float height, Rgba c, const std::string &s, float maxW) {
    float w = textWidth(s, height);
    if (maxW > 0 && w > maxW) w = maxW;
    text(cx - w / 2, y, height, c, s, maxW);
}

}  // namespace atv
