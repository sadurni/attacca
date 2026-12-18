/*
 * Attacca O'rama on the TV: the computer draws each frame (TvDraw.kt in Attacca's core says how it
 * comes) and this only paints it, with the Wii's own graphics: filled polygons (cut into
 * triangles), circles, rings, lines with round ends, rectangles, gradients, covers (a square of
 * their colour) and words in the console font.
 *
 * A frame comes in a few datagrams; it is painted once all of them are in, and the last whole one
 * is painted meanwhile.
 */
#include "atv.h"
#include <ogc/mutex.h>
#include <malloc.h>
#include <math.h>
#include <string.h>

#define PARTS 64
#define PART_BYTES (16 * 1024 + 64)

enum { POLYGON = 0, RECT = 1, CIRCLE = 2, LINE = 3, RING = 4, GRADIENT = 5, COVER = 6, TEXT = 7 };

typedef struct {
    u32 number;
    int count, have;
    u8 got[PARTS];
    int length[PARTS];
    u8 *part[PARTS];
} Frame;

/* Three frames: one coming in, the newest whole one, the one being painted. */
static Frame frames[3];
static Frame *building = &frames[0], *ready = &frames[1], *painting = &frames[2];
static int readyFresh = 0;
static u64 lastWhole = 0;
static mutex_t frameLock;


void oramaInit(void) {
    LWP_MutexInit(&frameLock, false);
    for (int f = 0; f < 3; f++) {
        memset(&frames[f], 0, sizeof frames[f]);
        for (int i = 0; i < PARTS; i++) frames[f].part[i] = memalign(32, PART_BYTES);
    }
}

static u32 be32(const u8 *p) { return ((u32)p[0] << 24) | ((u32)p[1] << 16) | ((u32)p[2] << 8) | p[3]; }
static s16 be16(const u8 *p) { return (s16)(((u16)p[0] << 8) | p[1]); }

void oramaReceive(const u8 *data, int length) {
    if (length < 12 || length > PART_BYTES) return;
    u32 number = be32(data + 4);
    int index = data[8], count = data[9];
    if (count <= 0 || count > PARTS || index >= count) return;
    LWP_MutexLock(frameLock);
    /* A newer frame starts (or the computer started counting again). */
    if (number != building->number) {
        if (number > building->number || building->number - number > 1000) {
            building->number = number;
            building->count = count;
            building->have = 0;
            memset(building->got, 0, sizeof building->got);
        } else {
            LWP_MutexUnlock(frameLock);
            return;
        }
    }
    if (!building->got[index]) {
        memcpy(building->part[index], data, length);
        building->length[index] = length;
        building->got[index] = 1;
        building->have++;
        if (building->have == building->count) {
            Frame *t = ready;
            ready = building;
            building = t;
            building->number = ready->number;
            building->have = 0;
            building->count = 0;
            memset(building->got, 0, sizeof building->got);
            readyFresh = 1;
            lastWhole = nowMs();
        }
    }
    LWP_MutexUnlock(frameLock);
}

static Rgba colour(u32 argb) {
    Rgba c = { (argb >> 16) & 0xFF, (argb >> 8) & 0xFF, argb & 0xFF, argb >> 24 };
    return c;
}

static int segmentsFor(float r) {
    int n = (int)(r * 0.8f) + 8;
    return n > 48 ? 48 : n;
}

/* The soft edge: about one screen pixel (in the frame's units, so through the camera's zoom) across the
 * outline, half inside and half outside, fading from the shape's colour to nothing, so that edges do
 * not look stepped at the Wii's size. The solid part stops where the edge starts: shapes that touch,
 * or see-through ones, do not get a brighter seam from being drawn twice there. */
static float feather = 1.0f;

static Rgba clear(Rgba c) { c.a = 0; return c; }

/* A band around a circle from radius r outwards (or inwards when w < 0), fading out. */
static void softBand(float cx, float cy, float r, float w, Rgba c) {
    float r1 = r + w;
    if (r1 < 0) r1 = 0;
    int n = segmentsFor(r > r1 ? r : r1);
    GX_Begin(GX_TRIANGLESTRIP, GX_VTXFMT0, (n + 1) * 2);
    for (int i = 0; i <= n; i++) {
        float t = i * 2 * M_PI / n, cs = cosf(t), sn = sinf(t);
        vtx(cx + cs * r, cy + sn * r, c);
        vtx(cx + cs * r1, cy + sn * r1, clear(c));
    }
    GX_End();
}

static void fan(float cx, float cy, float r, Rgba c) {
    float h = feather / 2;
    if (r <= h) { softBand(cx, cy, 0, r + h, c); return; }
    r -= h;
    int n = segmentsFor(r);
    GX_Begin(GX_TRIANGLEFAN, GX_VTXFMT0, n + 2);
    vtx(cx, cy, c);
    for (int i = 0; i <= n; i++) {
        float t = i * 2 * M_PI / n;
        vtx(cx + cosf(t) * r, cy + sinf(t) * r, c);
    }
    GX_End();
    softBand(cx, cy, r, feather, c);
}

static void ring(float cx, float cy, float r, float w, Rgba c) {
    float f = feather;
    /* Thinner than the soft edge: only the edge, fainter. */
    if (w <= f) {
        c.a = (u8)(c.a * (w / f));
        softBand(cx, cy, r, f / 2, c);
        if (r > 0) softBand(cx, cy, r, -(r < f / 2 ? r : f / 2), c);
        return;
    }
    float r0 = r - w / 2 + f / 2, r1 = r + w / 2 - f / 2;
    if (r0 < 0) r0 = 0;
    int n = segmentsFor(r1);
    GX_Begin(GX_TRIANGLESTRIP, GX_VTXFMT0, (n + 1) * 2);
    for (int i = 0; i <= n; i++) {
        float t = i * 2 * M_PI / n, cs = cosf(t), sn = sinf(t);
        vtx(cx + cs * r0, cy + sn * r0, c);
        vtx(cx + cs * r1, cy + sn * r1, c);
    }
    GX_End();
    softBand(cx, cy, r1, f, c);
    if (r0 > 0) softBand(cx, cy, r0, -(r0 < f ? r0 : f), c);
}

static void quad(float x0, float y0, float x1, float y1, float x2, float y2, float x3, float y3, Rgba a, Rgba b) {
    GX_Begin(GX_QUADS, GX_VTXFMT0, 4);
    vtx(x0, y0, a);
    vtx(x1, y1, a);
    vtx(x2, y2, b);
    vtx(x3, y3, b);
    GX_End();
}

/* ---------- Polygons: cut into triangles (ear by ear) ---------- */

#define MOST_POINTS 4096
static float px[MOST_POINTS], py[MOST_POINTS];
static int next[MOST_POINTS], prev[MOST_POINTS];

/* Which way, and how far, corner i of the closed outline in px, py (turned the positive way) moves
 * for its sides to move one soft edge outwards; not spiking out at sharp corners. */
static void corner(int i, int n, float *ox, float *oy) {
    int a = (i + n - 1) % n, b = (i + 1) % n;
    /* Outward normals of the two sides meeting here (positive turn: outward is (dy, -dx)). */
    float ax = px[i] - px[a], ay = py[i] - py[a], bx = px[b] - px[i], by = py[b] - py[i];
    float la = sqrtf(ax * ax + ay * ay), lb = sqrtf(bx * bx + by * by);
    float nx = 0, ny = 0;
    if (la > 0.0001f) { nx += ay / la; ny -= ax / la; }
    if (lb > 0.0001f) { nx += by / lb; ny -= bx / lb; }
    float l = sqrtf(nx * nx + ny * ny);
    *ox = *oy = 0;
    if (l > 0.0001f) {
        float d = l / 2;
        if (d < 0.5f) d = 0.5f;
        *ox = nx / l * feather / d;
        *oy = ny / l * feather / d;
    }
}

static float sx[MOST_POINTS], sy[MOST_POINTS];

/* The outline half a soft edge in, where the solid part stops (the outline itself kept in sx, sy). */
static void shrink(int n) {
    for (int i = 0; i < n; i++) corner(i, n, &sx[i], &sy[i]);
    for (int i = 0; i < n; i++) {
        float ox = sx[i], oy = sy[i];
        sx[i] = px[i];
        sy[i] = py[i];
        px[i] -= ox / 2;
        py[i] -= oy / 2;
    }
}

/* The soft edge from the shrunk outline (px, py) to half a soft edge outside the real one (sx, sy),
 * each corner with its own colour (cols[i], or c for all when cols is NULL). */
static void softOutline(int n, Rgba c, const Rgba *cols) {
    if (n < 3) return;
    GX_Begin(GX_TRIANGLESTRIP, GX_VTXFMT0, (n + 1) * 2);
    for (int k = 0; k <= n; k++) {
        int i = k % n;
        Rgba ci = cols ? cols[i] : c;
        vtx(px[i], py[i], ci);
        vtx(2 * sx[i] - px[i], 2 * sy[i] - py[i], clear(ci));
    }
    GX_End();
}

/* A four-cornered shape with its soft edge (corners a, a, b, b as quad() takes them). */
static void softQuad(float x0, float y0, float x1, float y1, float x2, float y2, float x3, float y3, Rgba a, Rgba b) {
    float xs[4] = { x0, x1, x2, x3 }, ys[4] = { y0, y1, y2, y3 };
    Rgba cs[4] = { a, a, b, b }, co[4];
    float area = 0;
    for (int i = 0; i < 4; i++) area += xs[i] * ys[(i + 1) % 4] - xs[(i + 1) % 4] * ys[i];
    for (int i = 0; i < 4; i++) {
        int j = area < 0 ? 3 - i : i;
        px[i] = xs[j];
        py[i] = ys[j];
        co[i] = cs[j];
    }
    shrink(4);
    GX_Begin(GX_QUADS, GX_VTXFMT0, 4);
    for (int i = 0; i < 4; i++) vtx(px[i], py[i], co[i]);
    GX_End();
    softOutline(4, a, co);
}

static float cross(int a, int b, int c) {
    return (px[b] - px[a]) * (py[c] - py[a]) - (py[b] - py[a]) * (px[c] - px[a]);
}

static int inside(int a, int b, int c, int p) {
    return cross(a, b, p) >= 0 && cross(b, c, p) >= 0 && cross(c, a, p) >= 0;
}

static void polygon(int n, Rgba c) {
    if (n < 3) return;
    /* Turned the same way always (counter-clockwise in these axes: positive area). */
    float area = 0;
    for (int i = 0; i < n; i++) {
        int j = (i + 1) % n;
        area += px[i] * py[j] - px[j] * py[i];
    }
    if (area < 0) {
        for (int i = 0, j = n - 1; i < j; i++, j--) {
            float t = px[i]; px[i] = px[j]; px[j] = t;
            t = py[i]; py[i] = py[j]; py[j] = t;
        }
    }
    shrink(n);
    /* Convex (no corner turning the other way): one fan. */
    int convex = 1;
    for (int i = 0; i < n && convex; i++) if (cross(i, (i + 1) % n, (i + 2) % n) < -0.01f) convex = 0;
    if (convex) {
        GX_Begin(GX_TRIANGLEFAN, GX_VTXFMT0, n);
        for (int i = 0; i < n; i++) vtx(px[i], py[i], c);
        GX_End();
        softOutline(n, c, NULL);
        return;
    }
    for (int i = 0; i < n; i++) { next[i] = (i + 1) % n; prev[i] = (i + n - 1) % n; }
    int left = n, at = 0, tries = 0;
    GX_Begin(GX_TRIANGLES, GX_VTXFMT0, (n - 2) * 3);
    int drawn = 0;
    while (left > 3 && drawn < n - 2) {
        int a = prev[at], b = at, d = next[at];
        int ear = cross(a, b, d) > 0;
        if (ear) {
            for (int p = next[d]; p != a; p = next[p]) {
                if (inside(a, b, d, p)) { ear = 0; break; }
            }
        }
        /* Gone round once finding none (the polygon crosses itself): take this corner anyway. */
        if (ear || tries > left) {
            vtx(px[a], py[a], c); vtx(px[b], py[b], c); vtx(px[d], py[d], c);
            drawn++;
            next[a] = d;
            prev[d] = a;
            left--;
            at = d;
            tries = 0;
        } else {
            at = d;
            tries++;
        }
    }
    if (drawn < n - 2) {
        int a = prev[at], b = at, d = next[at];
        vtx(px[a], py[a], c); vtx(px[b], py[b], c); vtx(px[d], py[d], c);
        drawn++;
    }
    /* (GX wants as many vertices as announced.) */
    while (drawn < n - 2) {
        vtx(px[0], py[0], c); vtx(px[0], py[0], c); vtx(px[0], py[0], c);
        drawn++;
    }
    GX_End();
    /* (The ear cutting moved next/prev only: px, py are still the whole outline.) */
    softOutline(n, c, NULL);
}

/* An open line through the points, [w] wide, round at its ends and corners. */
static void line(int n, float w, Rgba c) {
    float f = feather, h = w / 2;
    /* Solid up to half a soft edge from its sides; thinner than the soft edge: only the edge, fainter. */
    float hb = h - f / 2, ho = h + f / 2;
    if (w < f) { c.a = (u8)(c.a * (w / f)); hb = 0; ho = f / 2; }
    for (int i = 0; i + 1 < n; i++) {
        float dx = px[i + 1] - px[i], dy = py[i + 1] - py[i];
        float len = sqrtf(dx * dx + dy * dy);
        if (len < 0.001f) continue;
        float ux = -dy / len, uy = dx / len, nx = ux * hb, ny = uy * hb, ox = ux * ho, oy = uy * ho;
        float ax = px[i], ay = py[i], bx = px[i + 1], by = py[i + 1];
        Rgba o = clear(c);
        GX_Begin(GX_TRIANGLESTRIP, GX_VTXFMT0, 8);
        vtx(ax + ox, ay + oy, o); vtx(bx + ox, by + oy, o);
        vtx(ax + nx, ay + ny, c); vtx(bx + nx, by + ny, c);
        vtx(ax - nx, ay - ny, c); vtx(bx - nx, by - ny, c);
        vtx(ax - ox, ay - oy, o); vtx(bx - ox, by - oy, o);
        GX_End();
    }
    if (w >= 2.5f) for (int i = 0; i < n; i++) fan(px[i], py[i], h, c);
}

/* Words centred on (x, y), [height] high, turned by [angle] (clockwise). */
static void words(const char *s, int length, float x, float y, float height, float angle, Rgba c) {
    if (length <= 0) return;
    float scale = height / 16.0f, cw = 8 * scale;
    float cs = cosf(angle), sn = sinf(angle);
    float x0 = -length * cw / 2, y0 = -height / 2;
    textMode();
    GX_Begin(GX_QUADS, GX_VTXFMT1, length * 4);
    for (int i = 0; i < length; i++) {
        u8 ch = (u8)s[i];
        float u0 = (ch % 16) / 16.0f, v0 = (ch / 16) / 16.0f, u1 = u0 + 1 / 16.0f, v1 = v0 + 1 / 16.0f;
        float lx[4] = { x0 + i * cw, x0 + (i + 1) * cw, x0 + (i + 1) * cw, x0 + i * cw };
        float ly[4] = { y0, y0, y0 + height, y0 + height };
        float tu[4] = { u0, u1, u1, u0 }, tv[4] = { v0, v0, v1, v1 };
        for (int k = 0; k < 4; k++) {
            GX_Position2f32(x + lx[k] * cs - ly[k] * sn, y + lx[k] * sn + ly[k] * cs);
            GX_Color4u8(c.r, c.g, c.b, c.a);
            GX_TexCoord2f32(tu[k], tv[k]);
        }
    }
    GX_End();
    flat();
}

/* ---------- A frame ---------- */

/* Where the frame goes on the screen (its top left corner). */
static float atX = 0, atY = 0;

static void camera(float zoom, float pivotX, float pivotY, float shiftX, float shiftY) {
    Mtx m;
    guMtxIdentity(m);
    guMtxScaleApply(m, m, zoom, zoom, 1);
    feather = zoom > 0.05f ? 1.0f / zoom : 20.0f;
    guMtxTransApply(m, m, pivotX - pivotX * zoom + shiftX + atX, pivotY - pivotY * zoom + shiftY + atY, -10);
    GX_LoadPosMtxImm(m, GX_PNMTX0);
}

static void plain(float x, float y) {
    Mtx m;
    guMtxIdentity(m);
    guMtxTransApply(m, m, x, y, -10);
    GX_LoadPosMtxImm(m, GX_PNMTX0);
}

static float q(const u8 *p) { return be16(p) / 4.0f; }

/* The shapes in one datagram's bytes [p, end). */
static void shapes(const u8 *p, const u8 *end) {
    while (p + 5 <= end) {
        int kind = p[0];
        Rgba c = colour(be32(p + 1));
        p += 5;
        switch (kind) {
        case POLYGON:
        case LINE: {
            float w = 0;
            if (kind == LINE) { if (p + 2 > end) return; w = q(p); p += 2; }
            if (p + 2 > end) return;
            int n = (u16)be16(p);
            p += 2;
            if (p + n * 4 > end || n > MOST_POINTS) return;
            for (int i = 0; i < n; i++) { px[i] = q(p + i * 4); py[i] = q(p + i * 4 + 2); }
            p += n * 4;
            if (kind == POLYGON) polygon(n, c); else line(n, w, c);
            break;
        }
        case RECT:
            if (p + 8 > end) return;
            softQuad(q(p), q(p + 2), q(p + 4), q(p + 2), q(p + 4), q(p + 6), q(p), q(p + 6), c, c);
            p += 8;
            break;
        case GRADIENT: {
            if (p + 12 > end) return;
            Rgba b = colour(be32(p));
            p += 4;
            softQuad(q(p), q(p + 2), q(p + 4), q(p + 2), q(p + 4), q(p + 6), q(p), q(p + 6), c, b);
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
            /* No picture here: a square of its colour. */
            float x = q(p), y = q(p + 2), h = q(p + 4) / 2, a = be16(p + 6) / 1000.0f;
            float cs = cosf(a) * h, sn = sinf(a) * h;
            softQuad(x - cs + sn, y - sn - cs, x + cs + sn, y + sn - cs, x + cs - sn, y + sn + cs, x - cs - sn, y - sn + cs, c, c);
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

int oramaPaint(Box b) {
    LWP_MutexLock(frameLock);
    if (readyFresh) {
        Frame *t = painting;
        painting = ready;
        ready = t;
        readyFresh = 0;
    }
    u64 at = lastWhole;
    LWP_MutexUnlock(frameLock);
    if (painting->count == 0 || nowMs() - at > 1500) return 0;
    flat();
    atX = b.x;
    atY = b.y;
    plain(atX, atY);
    clipTo(b);
    for (int i = 0; i < painting->count; i++) {
        const u8 *d = painting->part[i];
        const u8 *p = d + 12;
        if (i == 0) {
            float cam[5];
            memcpy(cam, p, sizeof cam);
            camera(cam[0], cam[1], cam[2], cam[3], cam[4]);
            p += 20;
        }
        shapes(p, d + painting->length[i]);
    }
    plain(0, 0);
    viewAll();
    return 1;
}
