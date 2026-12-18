/*
 * The scenery of a level, made once into display lists (eight pieces of each place, each its own,
 * drawn one after the other along the way): a street at night (road with its cracks and puddles,
 * kerbs and paving, houses of brick or plaster each its own height, floors and windows, lit, dark,
 * boarded or shuttered, sills, cornices, pipes, doors; lamps, wrecks, bins, barrels, crates) or a
 * crypt (worn flagstones, walls of blocks with niches of skulls, ribbed vaults, pillars, chains and
 * webs, coffins and candles, bones and rubble). All of it textured, its colours from the song's
 * (darkened: a night of monsters), no two pieces quite alike; lit by the nearest lamps or torches,
 * which flicker; in the air, rain, snow, dust, papers and low fog. On the festive days, their touches.
 *
 * The way bends now and then (a quarter turn, in four pieces bent alike) and crosses side streets;
 * the lamps, torches and lit windows break when shot (each piece along the way its own); lamps shine
 * down in cones of light that the wet road gives back, signs buzz, manholes steam.
 */
#include "scene.h"
#include <math.h>
#include <stdlib.h>
#include <string.h>

#define KINDS 11
#define PLAIN_KINDS 8
enum { CURVE_L = 8, CURVE_R = 9, CROSSING = 10 };
/* A bent piece turns by this much (four make a quarter turn). */
#define CURVE (M_PI / 8)
#define PATHN 1500
#define PANES 24
#define BROKEN 64
#define AHEAD 12
#define LIGHTS 4
#define GLOWS 48
#define WALLS 6
#define STARS 90

typedef struct { float x, y, z; int dead, flicker; } Spot;
typedef struct { float x, y, z, size; Rgba c; int how; } Glow;   /* how: 0 steady, 1 twinkling, 2 a flame */
typedef struct { float z0, z1, x, h; } Wall;
typedef struct { float x, z0, z1, y0, y1; int side; } Pane;
typedef struct { int piece, what, idx; } Broke;

static DList pieces[KINDS];
static Spot lamps[KINDS][LIGHTS];
static int lampCount[KINDS];
static Glow glows[KINDS][GLOWS];
static int glowCount[KINDS];
static Wall walls[KINDS][2][WALLS];
static int wallCount[KINDS][2];
static int place = STREET, festive = 0, kings = 0, show = 0;
static Rgba skyTop, skyLow, fogColour, lampColour, lightColour, ambientColour;
static float fogFrom = 8, fogTo = 42, rain = 0, night = 1;
static u32 rs = 1;
static float starX[STARS], starY[STARS], starB[STARS];
static Pane panes[KINDS][PANES];
static int paneCount[KINDS];
static float steamX[KINDS], steamZ[KINDS];
static int steamOn[KINDS];
static Broke broke[BROKEN];
static int brokeAt = 0;
/* The way: each piece's kind, and where it starts in the world and which way it heads there. */
static u8 pathKind[PATHN];
static float pathX[PATHN + 1], pathZ[PATHN + 1], pathH[PATHN + 1];
static float headingNow = 0;
static int buildKind = 0;   /* (the kind being made: a bent one has no alleys) */

static float rnd(void) {
    rs = rs * 1103515245u + 12345u;
    return ((rs >> 8) & 0xFFFF) / 65535.0f;
}

static float between(float a, float b) { return a + (b - a) * rnd(); }

static Rgba grey(float v) { return rgba(v, v, v, 1); }

/* A colour of the song's, made a colour of the night: darker, a little greyer and bluer. */
static Rgba nightly(Rgba c, float k) {
    Rgba cold = rgba(0.2f, 0.24f, 0.32f, 1);
    return shade(mixc(c, cold, 0.4f), k);
}

/* A colour a little off, each time (no two quite alike). */
static Rgba vary(Rgba c, float amount) {
    float k = 1 + (rnd() - 0.5f) * amount;
    Rgba o = shade(c, k);
    o.r = (u8)fminf(255, o.r * (1 + (rnd() - 0.5f) * amount * 0.4f));
    o.b = (u8)fminf(255, o.b * (1 + (rnd() - 0.5f) * amount * 0.4f));
    return o;
}

static int christmas(void) { return festive == FEST_CHRISTMAS || festive == FEST_ORTHODOX; }

static void addGlow(int kind, float x, float y, float z, float size, Rgba c, int how) {
    if (glowCount[kind] >= GLOWS) return;
    glows[kind][glowCount[kind]++] = (Glow){ x, y, z, size, c, how };
}

static void quadXY(float x0, float y0, float x1, float y1, float z, Rgba c) {
    float q[4][3] = { { x0, y0, z }, { x1, y0, z }, { x1, y1, z }, { x0, y1, z } };
    meshQuad(q[0], q[1], q[2], q[3], c);
}

/* A quad on a wall facing the way, at x = fx, from z0 to z1 (z0 > z1), y0 to y1. */
static void wallQuad(float fx, float z0, float z1, float y0, float y1, Rgba c, int fit) {
    float q[4][3] = { { fx, y0, z0 }, { fx, y0, z1 }, { fx, y1, z1 }, { fx, y1, z0 } };
    if (fit) meshQuadFit(q[0], q[1], q[2], q[3], c); else meshQuad(q[0], q[1], q[2], q[3], c);
}

static void groundQuad(float x0, float z0, float x1, float z1, float y, Rgba c) {
    float q[4][3] = { { x0, y, z0 }, { x1, y, z0 }, { x1, y, z1 }, { x0, y, z1 } };
    meshQuad(q[0], q[1], q[2], q[3], c);
}

static const Rgba XMAS[4] = { { 255, 60, 50, 255 }, { 70, 230, 90, 255 }, { 255, 200, 60, 255 }, { 80, 140, 255, 255 } };

/* ---------- Festive touches ---------- */

static void diya(int kind, float x, float y, float z) {
    meshTex(T_PLAIN);
    meshBox(x - 0.07f, y, z - 0.07f, x + 0.07f, y + 0.05f, z + 0.07f, rgba(0.55f, 0.28f, 0.12f, 1));
    addGlow(kind, x, y + 0.11f, z, 0.32f, rgba(1, 0.65f, 0.2f, 1), 2);
}

static void lantern(int kind, float x, float y, float z, Rgba c) {
    meshTex(T_PLAIN);
    meshGlow(1);
    meshBox(x - 0.18f, y - 0.22f, z - 0.18f, x + 0.18f, y + 0.22f, z + 0.18f, c);
    meshGlow(0);
    meshBox(x - 0.12f, y + 0.22f, z - 0.12f, x + 0.12f, y + 0.28f, z + 0.12f, rgba(0.85f, 0.65f, 0.2f, 1));
    meshBox(x - 0.12f, y - 0.28f, z - 0.12f, x + 0.12f, y - 0.22f, z + 0.12f, rgba(0.85f, 0.65f, 0.2f, 1));
    meshBox(x - 0.015f, y + 0.28f, z - 0.015f, x + 0.015f, y + 0.6f, z + 0.015f, grey(0.1f));
    addGlow(kind, x, y, z, 1.1f, c, 0);
}

static void kadomatsu(float x, float z) {
    meshTex(T_PLAIN);
    Rgba bamboo = rgba(0.3f, 0.55f, 0.25f, 1), straw = rgba(0.6f, 0.5f, 0.3f, 1);
    meshBox(x - 0.22f, 0, z - 0.22f, x + 0.22f, 0.45f, z + 0.22f, straw);
    meshBox(x - 0.06f, 0.4f, z - 0.05f, x + 0.04f, 1.35f, z + 0.05f, bamboo);
    meshBox(x - 0.16f, 0.4f, z - 0.12f, x - 0.06f, 1.1f, z - 0.02f, shade(bamboo, 0.9f));
    meshBox(x + 0.04f, 0.4f, z + 0.02f, x + 0.14f, 0.95f, z + 0.12f, shade(bamboo, 1.1f));
    meshBox(x - 0.25f, 0.45f, z - 0.25f, x + 0.25f, 0.7f, z + 0.25f, rgba(0.12f, 0.3f, 0.15f, 1));
}

/* ---------- The street ---------- */

static void window(int kind, float fx, int side, float z, float y, float w, float h, Rgba wall, const Rgba *col, int style) {
    float r = rnd();
    Rgba lit = mixc(col[6], rgba(1, 0.8f, 0.45f, 1), 0.5f);
    float out = -side * 0.02f;
    /* The frame's sill, under it (snowy on Christmas). */
    meshTex(T_STONE);
    float x0 = fx, x1 = fx - side * 0.14f;
    meshBox(fminf(x0, x1), y - 0.1f, z - w - 0.05f, fmaxf(x0, x1), y, z + 0.05f, shade(wall, 1.25f));
    if (christmas()) { meshTex(T_PLAIN); meshBox(fminf(x0, x1), y, z - w - 0.04f, fmaxf(x0, x1), y + 0.03f, z + 0.04f, rgba(0.92f, 0.94f, 1, 1)); }
    if (festive == FEST_DIWALI && rnd() < 0.5f) diya(kind, fx - side * 0.08f, y, z - w / 2);
    if (r < 0.16f + 0.06f * style) {
        /* Lit: warm, now and then a curtain's colour. */
        meshTex(T_WINDOW);
        meshGlow(1);
        Rgba c = rnd() < 0.3f ? mixc(lit, col[5], 0.35f) : vary(lit, 0.25f);
        wallQuad(fx + out, z, z - w, y, y + h, c, 1);
        meshGlow(0);
        if (paneCount[kind] < PANES) panes[kind][paneCount[kind]++] = (Pane){ fx + out, z, z - w, y, y + h, side };
    } else if (r < 0.3f) {
        meshTex(T_BOARDS);
        wallQuad(fx + out, z, z - w, y, y + h, vary(rgba(0.35f, 0.25f, 0.16f, 1), 0.3f), 1);
    } else if (r < 0.42f) {
        meshTex(T_SHUTTER);
        wallQuad(fx + out, z, z - w, y, y + h, nightly(vary(col[5], 0.4f), 0.6f), 1);
    } else if (r < 0.48f) {
        /* Broken: a dark hole. */
        meshTex(T_PLAIN);
        wallQuad(fx + out, z, z - w, y, y + h, grey(0.03f), 1);
    } else {
        meshTex(T_WINDOW);
        wallQuad(fx + out, z, z - w, y, y + h, vary(shade(nightly(col[0], 0.7f), 0.6f), 0.3f), 1);
    }
}

static void house(int kind, int side, float at, float len, const Rgba *col) {
    float h = between(4.5f, 12.5f);
    float back = rnd() < 0.3f ? between(0.1f, 0.45f) : 0;
    int brick = rnd() < 0.55f;
    Rgba wall = vary(nightly(mixc(col[2], col[3], rnd()), between(0.42f, 0.62f)), 0.25f);
    if (brick) wall = mixc(wall, rgba(0.42f, 0.22f, 0.16f, 1), 0.35f);
    float xin = side * (WAY + 1.8f + back), xout = side * (WAY + 7.0f);
    meshTex(brick ? T_BRICK : T_PLASTER);
    meshBox(fminf(xin, xout), 0, at - len, fmaxf(xin, xout), h, at, wall);
    if (wallCount[kind][side > 0] < WALLS) walls[kind][side > 0][wallCount[kind][side > 0]++] = (Wall){ at, at - len, xin, h };
    float fx = xin - side * 0.01f;
    /* A plinth along the bottom. */
    meshTex(T_STONE);
    float px = xin - side * 0.06f;
    meshBox(fminf(px, xin), 0.15f, at - len, fmaxf(px, xin), 0.75f, at, shade(wall, 0.7f));
    /* A cornice at the top, and now and then a band at each floor. */
    float cx = xin - side * 0.28f;
    meshBox(fminf(cx, xin), h - 0.35f, at - len, fmaxf(cx, xin), h, at, shade(wall, 1.2f));
    if (christmas()) { meshTex(T_PLAIN); meshBox(fminf(cx, xin), h, at - len, fmaxf(cx, xin), h + 0.08f, at, rgba(0.9f, 0.92f, 1, 1)); }
    float floorH = between(2.6f, 3.1f);
    int bands = rnd() < 0.4f;
    int style = (int)(rnd() * 3);
    float ww = between(0.6f, 0.95f), wh = between(0.9f, 1.4f), gap = between(1.3f, 1.9f);
    for (float y = floorH * 0.45f + 0.5f; y + wh < h - 0.6f; y += floorH) {
        if (bands && y > 1.5f) { meshTex(T_STONE); float bx = xin - side * 0.08f; meshBox(fminf(bx, xin), y - 0.5f, at - len, fmaxf(bx, xin), y - 0.38f, at, shade(wall, 1.1f)); }
        for (float z = at - between(0.4f, 0.8f); z - ww > at - len + 0.3f; z -= gap)
            window(kind, fx, side, z, y, ww, wh, wall, col, style);
    }
    /* A door, its step, and a lamp over some. */
    if (rnd() < 0.65f) {
        float z = at - between(0.6f, len - 1.4f);
        meshTex(T_DOOR);
        wallQuad(fx - side * 0.01f, z, z - 1.0f, 0.15f, 2.3f, vary(nightly(col[5], 0.5f), 0.4f), 1);
        meshTex(T_STONE);
        float sx = xin - side * 0.35f;
        meshBox(fminf(sx, xin), 0.15f, z - 1.15f, fmaxf(sx, xin), 0.3f, z + 0.15f, shade(wall, 0.9f));
        if (rnd() < 0.4f) {
            meshTex(T_PLAIN);
            meshGlow(1);
            float lx = xin - side * 0.12f;
            meshBox(fminf(lx, xin), 2.5f, z - 0.62f, fmaxf(lx, xin), 2.72f, z - 0.38f, lampColour);
            meshGlow(0);
            addGlow(kind, lx, 2.6f, z - 0.5f, 0.9f, lampColour, 0);
        }
        if (festive == FEST_SHOGATSU) {
            kadomatsu(xin - side * 0.35f, z + 0.35f);
            kadomatsu(xin - side * 0.35f, z - 1.35f);
            meshTex(T_PLAIN);
            float rx = xin - side * 0.1f;
            meshBox(fminf(rx, xin), 2.35f, z - 1.1f, fmaxf(rx, xin), 2.45f, z + 0.1f, rgba(0.75f, 0.65f, 0.4f, 1));
            for (int k = 0; k < 3; k++) wallQuad(fx - side * 0.12f, z - 0.2f - k * 0.3f, z - 0.32f - k * 0.3f, 2.05f, 2.35f, rgba(0.95f, 0.95f, 0.92f, 1), 0);
        }
        if (festive == FEST_EID) lantern(kind, xin - side * 0.5f, 2.4f, z + 0.3f, rgba(1, 0.8f, 0.35f, 1));
        if (rnd() < 0.3f) {
            /* A sign over it, buzzing in its colour. */
            static const Rgba NEON[4] = { { 255, 60, 120, 255 }, { 60, 220, 255, 255 }, { 255, 120, 40, 255 }, { 140, 255, 90, 255 } };
            Rgba nc = NEON[(int)(rnd() * 4) % 4];
            float sz = z - 0.5f, sw = between(0.5f, 0.9f), sy = between(2.9f, 3.4f), sx = xin - side * 0.08f;
            meshTex(T_METAL);
            meshBox(fminf(sx, xin), sy - 0.05f, sz - sw - 0.05f, fmaxf(sx, xin), sy + 0.45f, sz + sw + 0.05f, grey(0.08f));
            meshTex(T_PLAIN);
            meshGlow(1);
            float gx = sx - side * 0.012f;
            wallQuad(gx, sz + sw - 0.08f, sz - sw + 0.08f, sy + 0.08f, sy + 0.14f, nc, 0);
            wallQuad(gx, sz + sw - 0.08f, sz - sw + 0.08f, sy + 0.27f, sy + 0.33f, nc, 0);
            wallQuad(gx, sz + sw - 0.08f, sz + sw - 0.14f, sy + 0.08f, sy + 0.33f, nc, 0);
            meshGlow(0);
            addGlow(kind, gx - side * 0.1f, sy + 0.2f, sz, 1.6f, alpha(nc, 0.6f), 3);
        }
    }
    /* A pipe down a corner. */
    if (rnd() < 0.5f) {
        meshTex(T_METAL);
        float pz = at - 0.08f, px2 = xin - side * 0.12f;
        meshBox(fminf(px2, xin - side * 0.02f), 0, pz - 0.1f, fmaxf(px2, xin - side * 0.02f), h - 0.3f, pz, grey(0.2f));
    }
    /* Scrawls low on the wall. */
    if (rnd() < 0.35f) {
        meshTex(T_PLAIN);
        Rgba paint = nightly(vary(col[5], 0.6f), 0.9f);
        float z = at - between(0.3f, len - 1.5f);
        for (int k = 0; k < 3; k++) {
            float y0 = between(0.9f, 1.6f), zz = z - k * 0.35f;
            wallQuad(fx - side * 0.012f, zz, zz - between(0.2f, 0.6f), y0, y0 + between(0.08f, 0.25f), paint, 0);
        }
    }
    /* Christmas: a string of coloured lights under the cornice. */
    if (christmas() || festive == FEST_DIWALI || festive == FEST_EID) {
        int n = 0;
        for (float z = at - 0.25f; z > at - len; z -= 0.5f, n++) {
            Rgba c = festive == FEST_DIWALI ? rgba(1, 0.6f, 0.15f, 1) : festive == FEST_EID ? rgba(1, 0.92f, 0.65f, 1) : XMAS[n % 4];
            addGlow(kind, xin - side * 0.32f, h - 0.45f - 0.08f * sinf(n * 1.3f), z, 0.45f, c, 1);
        }
    }
}

static void lampPost(int kind, float s, float z, const Rgba *col) {
    float x = s * (WAY + 0.45f);
    Rgba metal = vary(grey(0.2f), 0.3f);
    float hgt = between(4.0f, 4.5f), arm = between(0.9f, 1.3f);
    meshTex(T_METAL);
    meshBox(x - 0.12f, 0.15f, z - 0.12f, x + 0.12f, 0.6f, z + 0.12f, metal);
    meshBox(x - 0.06f, 0.15f, z - 0.06f, x + 0.06f, hgt, z + 0.06f, metal);
    meshBox(fminf(x, x - s * arm), hgt - 0.1f, z - 0.05f, fmaxf(x, x - s * arm), hgt, z + 0.05f, metal);
    meshBox(x - s * arm - 0.22f, hgt - 0.28f, z - 0.16f, x - s * arm + 0.22f, hgt - 0.08f, z + 0.16f, shade(metal, 1.3f));
    int dead = rnd() < 0.15f;
    meshTex(T_PLAIN);
    meshGlow(!dead);
    meshBox(x - s * arm - 0.16f, hgt - 0.34f, z - 0.11f, x - s * arm + 0.16f, hgt - 0.28f, z + 0.11f, dead ? grey(0.15f) : lampColour);
    meshGlow(0);
    if (lampCount[kind] < LIGHTS) lamps[kind][lampCount[kind]++] = (Spot){ x - s * arm, hgt - 0.4f, z, dead, rnd() < 0.25f };
    if (festive == FEST_LUNAR) lantern(kind, x - s * arm * 0.5f, hgt - 0.75f, z, rgba(1, 0.15f, 0.1f, 1));
    (void)col;
}

static void wreck(float x, float z, const Rgba *col) {
    Rgba body = vary(nightly(col[5], 0.5f), 0.4f);
    float len = between(3.6f, 4.4f), w = 0.85f;
    meshTex(T_METAL);
    meshBox(x - w, 0.3f, z - len, x + w, 0.95f, z, body);
    meshBox(x - w + 0.1f, 0.95f, z - len * 0.72f, x + w - 0.1f, 1.5f, z - len * 0.22f, shade(body, 0.85f));
    meshTex(T_PLAIN);
    Rgba glass = grey(0.06f);
    /* Its windows, dark (one broken out). */
    wallQuad(x + w - 0.09f, z - len * 0.25f, z - len * 0.7f, 1.0f, 1.45f, glass, 0);
    wallQuad(x - w + 0.09f, z - len * 0.25f, z - len * 0.7f, 1.0f, 1.45f, glass, 0);
    quadXY(x - w + 0.15f, 1.0f, x + w - 0.15f, 1.45f, z - len * 0.22f + 0.01f, glass);
    /* Wheels (one gone: it leans on its rim). */
    Rgba tyre = grey(0.05f);
    for (int k = 0; k < 4; k++) {
        float wx = k % 2 ? x + w - 0.15f : x - w - 0.05f, wz = k < 2 ? z - 0.6f : z - len + 0.9f;
        if (k == 3 && rnd() < 0.5f) continue;
        meshBox(wx, 0, wz - 0.32f, wx + 0.2f, 0.62f, wz + 0.32f, tyre);
    }
    /* Lights at the front: dead. */
    meshBox(x - w + 0.1f, 0.6f, z - 0.02f, x - w + 0.4f, 0.75f, z + 0.01f, grey(0.5f));
    meshBox(x + w - 0.4f, 0.6f, z - 0.02f, x + w - 0.1f, 0.75f, z + 0.01f, grey(0.5f));
}

static float bendOf(int kind) { return kind == CURVE_L ? CURVE / SEG : kind == CURVE_R ? -CURVE / SEG : 0; }

static void street(int kind, const Rgba *col) {
    Rgba asphalt = vary(mixc(grey(0.2f), nightly(col[4], 0.5f), 0.3f), 0.15f);
    Rgba pave = vary(mixc(grey(0.34f), nightly(col[4], 0.8f), 0.3f), 0.15f);
    if (christmas()) { asphalt = mixc(asphalt, rgba(0.75f, 0.78f, 0.85f, 1), 0.25f); pave = mixc(pave, rgba(0.9f, 0.92f, 1, 1), 0.55f); }
    meshBegin(2400);
    meshBend(bendOf(kind));
    float z0 = 0, z1 = -SEG;
    /* The road; its cracks, patches and a manhole; puddles. */
    meshTex(T_ASPHALT);
    groundQuad(-WAY - 0.1f, z0, WAY + 0.1f, z1, 0, asphalt);
    int patches = (int)(rnd() * 3);
    for (int k = 0; k < patches; k++) {
        float x = between(-WAY + 0.5f, WAY - 1.5f), z = between(-0.5f, -4.5f);
        groundQuad(x, z, x + between(0.6f, 1.6f), z - between(0.5f, 1.4f), 0.004f, shade(asphalt, between(0.7f, 1.2f)));
    }
    steamOn[kind] = 0;
    if (rnd() < 0.3f) {
        meshTex(T_METAL);
        float x = between(-1.5f, 1.5f), z = between(-1, -4);
        groundQuad(x - 0.4f, z + 0.4f, x + 0.4f, z - 0.4f, 0.006f, grey(0.22f));
        /* (Some steam.) */
        if (rnd() < 0.6f) { steamOn[kind] = 1; steamX[kind] = x; steamZ[kind] = z; }
    }
    if (rain > 0.2f || rnd() < 0.35f) {
        meshTex(T_PLAIN);
        int n = 1 + (int)(rnd() * 2);
        for (int k = 0; k < n; k++) {
            float x = between(-WAY + 0.3f, WAY - 1.6f), z = between(-0.4f, -4.6f), w = between(0.5f, 1.4f), l = between(0.4f, 1.0f);
            groundQuad(x, z, x + w, z - l, 0.008f, mixc(skyLow, grey(0.05f), 0.5f));
        }
    }
    /* Its markings, faded, some gone. */
    meshTex(T_PLAIN);
    for (int k = 0; k < 2; k++) {
        if (rnd() < 0.2f) continue;
        float a = -k * 3.0f - 0.3f, b = a - 1.4f;
        groundQuad(-0.07f, a, 0.07f, b, 0.01f, vary(grey(0.48f), 0.3f));
    }
    /* Kerbs and paving. */
    for (int s = -1; s <= 1; s += 2) {
        meshTex(T_STONE);
        float k0 = s * WAY, k1 = s * (WAY + 0.2f);
        meshBox(fminf(k0, k1), 0, z1, fmaxf(k0, k1), 0.17f, z0, vary(grey(0.4f), 0.15f));
        meshTex(T_PAVE);
        float p0 = s * (WAY + 0.2f), p1 = s * (WAY + 1.9f);
        meshBox(fminf(p0, p1), 0, z1, fmaxf(p0, p1), 0.15f, z0, pave);
        if (festive == FEST_DIWALI)
            for (float z = -0.5f; z > z1; z -= 1.0f) diya(kind, s * (WAY + 0.32f), 0.17f, z);
    }
    /* Houses on both sides: one or two to a piece, an alley between now and then. */
    wallCount[kind][0] = wallCount[kind][1] = 0;
    for (int side = -1; side <= 1; side += 2) {
        float at = z0;
        while (at > z1 + 0.5f) {
            float len = rnd() < 0.5f ? SEG : rnd() < 0.5f ? SEG / 2 : SEG / 3;
            if (at - len < z1) len = at - z1;
            if (rnd() < 0.12f && len < SEG && buildKind < PLAIN_KINDS) {
                /* An alley: its far wall dark and deep. */
                meshTex(T_BRICK);
                meshBox(fminf(side * (WAY + 9), side * (WAY + 10)), 0, at - len, fmaxf(side * (WAY + 9), side * (WAY + 10)), 9, at, nightly(col[2], 0.25f));
                meshTex(T_ASPHALT);
                groundQuad(side * (WAY + 1.9f), at, side * (WAY + 9), at - len, 0.02f, shade(asphalt, 0.6f));
                at -= len;
                continue;
            }
            house(kind, side, at, len, col);
            at -= len;
        }
    }
    lampCount[kind] = 0;
    /* A street lamp on every other piece, left or right. */
    if (kind % 2 == 0 || kind == CURVE_R) lampPost(kind, (kind / 2) % 2 ? 1 : -1, -SEG / 2 + between(-0.8f, 0.8f), col);
    /* Lanterns on a wire across the street. */
    if (festive == FEST_LUNAR && kind % 2 == 1) {
        float z = -SEG / 2;
        meshTex(T_PLAIN);
        meshBox(-WAY - 1.8f, 5.6f, z - 0.01f, WAY + 1.8f, 5.62f, z + 0.01f, grey(0.08f));
        for (int k = 0; k < 4; k++) lantern(kind, -WAY + 0.6f + k * (2 * WAY - 1.2f) / 3, 5.1f - 0.15f * sinf(k * 1.1f), z, rgba(1, 0.15f, 0.1f, 1));
    }
    /* What lies about: a wreck, barrels, crates, bins, bags, tyres. */
    float r = rnd();
    if (r < 0.3f) wreck((rnd() < 0.5f ? -1 : 1) * (WAY - 1.0f), -0.8f - rnd() * 1.2f, col);
    int things = 1 + (int)(rnd() * 4);
    for (int i = 0; i < things; i++) {
        float s = rnd() < 0.5f ? -1 : 1, x = s * (WAY + 0.4f + rnd() * 1.1f), z = -rnd() * SEG;
        float what = rnd();
        if (what < 0.25f) {
            meshTex(T_METAL);
            Rgba c = rnd() < 0.5f ? vary(nightly(col[5], 0.55f), 0.3f) : rgba(0.3f, 0.2f, 0.12f, 1);
            meshBox(x - 0.28f, 0.15f, z - 0.28f, x + 0.28f, 1.05f, z + 0.28f, c);
            meshBox(x - 0.3f, 0.45f, z - 0.3f, x + 0.3f, 0.5f, z + 0.3f, shade(c, 0.7f));
            meshBox(x - 0.3f, 0.75f, z - 0.3f, x + 0.3f, 0.8f, z + 0.3f, shade(c, 0.7f));
        } else if (what < 0.45f) {
            meshTex(T_WOOD);
            float sz = between(0.35f, 0.55f);
            Rgba c = vary(rgba(0.36f, 0.26f, 0.15f, 1), 0.3f);
            meshBox(x - sz, 0.15f, z - sz, x + sz, 0.15f + sz * 1.6f, z + sz, c);
            if (rnd() < 0.5f) meshBox(x - sz * 0.7f, 0.15f + sz * 1.6f, z - sz * 0.7f, x + sz * 0.6f, 0.15f + sz * 2.6f, z + sz * 0.6f, shade(c, 1.1f));
        } else if (what < 0.65f) {
            meshTex(T_METAL);
            Rgba c = vary(rgba(0.2f, 0.28f, 0.22f, 1), 0.3f);
            meshBox(x - 0.35f, 0.15f, z - 0.3f, x + 0.35f, 1.05f, z + 0.3f, c);
            meshBox(x - 0.38f, 1.05f, z - 0.33f, x + 0.38f, 1.12f, z + 0.33f, shade(c, 1.2f));
        } else if (what < 0.82f) {
            meshTex(T_CLOTH);
            for (int k = 0; k < 3; k++) {
                float bx = x + between(-0.4f, 0.4f), bz = z + between(-0.4f, 0.4f), bs = between(0.18f, 0.3f);
                meshBox(bx - bs, 0.15f, bz - bs, bx + bs, 0.15f + bs * 1.3f, bz + bs, vary(grey(0.08f), 0.5f));
            }
        } else {
            meshTex(T_PLAIN);
            for (int k = 0; k < 2; k++) meshBox(x - 0.32f, 0.15f + k * 0.2f, z - 0.32f, x + 0.32f, 0.33f + k * 0.2f, z + 0.32f, grey(0.05f));
        }
    }
    meshEnd(&pieces[kind]);
}

/* ---------- A crossing: a side street both ways ---------- */

#define SIDE 18.0f

static void sideWindows(int kind, float x0, float x1, float z, int facing, float h, Rgba wall, const Rgba *col) {
    /* Windows on a wall across the way (facing +z: 1, -z: -1), lit or dark. */
    Rgba lit = mixc(col[6], rgba(1, 0.8f, 0.45f, 1), 0.5f);
    for (float y = 1.6f; y + 1.2f < h - 0.5f; y += 2.8f)
        for (float x = x0 + 1.0f; x + 0.8f < x1 - 0.6f; x += 1.7f) {
            float r = rnd();
            float zz = z + facing * 0.02f;
            if (r < 0.22f) { meshTex(T_WINDOW); meshGlow(1); quadXY(x, y, x + 0.8f, y + 1.2f, zz, vary(lit, 0.25f)); meshGlow(0); }
            else if (r < 0.6f) { meshTex(T_WINDOW); quadXY(x, y, x + 0.8f, y + 1.2f, zz, grey(0.12f)); }
        }
    (void)kind; (void)wall;
}

static void crossing(int kind, const Rgba *col) {
    Rgba asphalt = vary(mixc(grey(0.2f), nightly(col[4], 0.5f), 0.3f), 0.15f);
    Rgba pave = vary(mixc(grey(0.34f), nightly(col[4], 0.8f), 0.3f), 0.15f);
    if (christmas()) { asphalt = mixc(asphalt, rgba(0.75f, 0.78f, 0.85f, 1), 0.25f); pave = mixc(pave, rgba(0.9f, 0.92f, 1, 1), 0.55f); }
    meshBegin(2400);
    float z0 = 0, z1 = -SEG, a = -0.6f, b = -SEG + 0.6f;
    wallCount[kind][0] = wallCount[kind][1] = 0;
    lampCount[kind] = 0;
    steamOn[kind] = 0;
    /* The road, and the side street's across it. */
    meshTex(T_ASPHALT);
    groundQuad(-WAY - 0.1f, z0, WAY + 0.1f, z1, 0, asphalt);
    for (int s = -1; s <= 1; s += 2) {
        groundQuad(fminf(s * WAY, s * (WAY + SIDE)), a, fmaxf(s * WAY, s * (WAY + SIDE)), b, 0.002f, shade(asphalt, 0.9f));
        /* Kerbs and paving at the corners; along the side street. */
        meshTex(T_STONE);
        float k0 = s * WAY, k1 = s * (WAY + 0.2f);
        meshBox(fminf(k0, k1), 0, a, fmaxf(k0, k1), 0.17f, z0, vary(grey(0.4f), 0.15f));
        meshBox(fminf(k0, k1), 0, z1, fmaxf(k0, k1), 0.17f, b, vary(grey(0.4f), 0.15f));
        meshTex(T_PAVE);
        float p0 = s * (WAY + 0.2f), p1 = s * (WAY + SIDE);
        meshBox(fminf(p0, p1), 0, a - 0.0f, fmaxf(p0, p1), 0.15f, a + 1.7f, pave);
        meshBox(fminf(p0, p1), 0, b - 1.7f, fmaxf(p0, p1), 0.15f, b, pave);
        /* The houses on its corners, their sides along the side street. */
        for (int c = 0; c < 2; c++) {
            float h = between(6, 13);
            Rgba wall = vary(nightly(mixc(col[2], col[3], rnd()), between(0.42f, 0.62f)), 0.25f);
            int brick = rnd() < 0.5f;
            if (brick) wall = mixc(wall, rgba(0.42f, 0.22f, 0.16f, 1), 0.35f);
            float x0 = fminf(s * (WAY + 1.9f), s * (WAY + SIDE)), x1 = fmaxf(s * (WAY + 1.9f), s * (WAY + SIDE));
            float zf = c == 0 ? a + 1.7f : b - 1.7f, zb = c == 0 ? zf + 6 : zf - 6;
            meshTex(brick ? T_BRICK : T_PLASTER);
            meshBox(x0, 0, fminf(zf, zb), x1, h, fmaxf(zf, zb), wall);
            sideWindows(kind, x0, x1, zf, c == 0 ? -1 : 1, h, wall, col);
            meshTex(T_STONE);
            meshBox(x0, h - 0.3f, fminf(zf, zb), x1, h, fmaxf(zf, zb), shade(wall, 1.2f));
        }
        /* The side street's end, far off. */
        meshTex(T_BRICK);
        float ex = s * (WAY + SIDE);
        meshBox(fminf(ex, ex + s), 0, b - 2, fmaxf(ex, ex + s), 11, a + 2, nightly(col[2], 0.3f));
    }
    /* A lamp at a corner, and a sign buzzing on the far one. */
    lampPost(kind, rnd() < 0.5f ? 1 : -1, -0.3f, col);
    {
        static const Rgba NEON[3] = { { 255, 60, 120, 255 }, { 60, 220, 255, 255 }, { 255, 140, 40, 255 } };
        Rgba nc = NEON[(int)(rnd() * 3) % 3];
        float s = rnd() < 0.5f ? 1 : -1, cx = s * (WAY + 4.5f), y = 3.4f, zz = b - 1.7f + 0.03f;
        meshTex(T_METAL);
        meshBox(cx - 1.3f, y - 0.1f, zz - 0.06f, cx + 1.3f, y + 0.75f, zz, grey(0.07f));
        meshTex(T_PLAIN);
        meshGlow(1);
        quadXY(cx - 1.15f, y + 0.05f, cx + 1.15f, y + 0.13f, zz + 0.01f, nc);
        quadXY(cx - 1.15f, y + 0.52f, cx + 1.15f, y + 0.6f, zz + 0.01f, nc);
        for (int k = 0; k < 5; k++) quadXY(cx - 1.0f + k * 0.48f, y + 0.13f, cx - 0.93f + k * 0.48f, y + 0.52f, zz + 0.01f, nc);
        meshGlow(0);
        addGlow(kind, cx, y + 0.33f, zz + 0.3f, 3.2f, alpha(nc, 0.55f), 3);
    }
    meshEnd(&pieces[kind]);
}

/* ---------- The crypt ---------- */

static void skull(float x, float y, float z, float s, Rgba bone, int side) {
    meshTex(T_STONE);
    meshBox(x - s, y, z - s, x + s, y + s * 1.6f, z + s, bone);
    meshBox(x - s * 0.7f, y - s * 0.5f, z - s * 0.7f, x + s * 0.7f, y, z + s * 0.7f, shade(bone, 0.85f));
    meshTex(T_PLAIN);
    float fx = x - side * (s + 0.005f);
    wallQuad(fx, z + s * 0.6f, z + s * 0.1f, y + s * 0.5f, y + s * 1.0f, grey(0.02f), 0);
    wallQuad(fx, z - s * 0.1f, z - s * 0.6f, y + s * 0.5f, y + s * 1.0f, grey(0.02f), 0);
}

static void crypt(int kind, const Rgba *col) {
    Rgba stone = vary(mixc(grey(0.46f), nightly(col[3], 0.85f), 0.3f), 0.2f);
    Rgba bone = rgba(0.66f, 0.62f, 0.52f, 1);
    meshBegin(2400);
    meshBend(bendOf(kind));
    float z0 = 0, z1 = -SEG;
    /* The floor, in flags, worn uneven. */
    meshTex(T_FLAGS);
    for (int i = 0; i < 4; i++)
        for (int j = 0; j < 3; j++) {
            float x0 = -WAY - 0.1f + j * (2 * WAY + 0.2f) / 3, x1 = x0 + (2 * WAY + 0.2f) / 3, a = z0 - i * 1.5f, b = a - 1.5f;
            groundQuad(x0, a, x1, b, rnd() * 0.025f, vary(shade(stone, 0.62f), 0.25f));
        }
    if (rnd() < 0.6f) {
        /* Rubble. */
        meshTex(T_STONE);
        float s = rnd() < 0.5f ? -1 : 1, x = s * (WAY - 0.5f), z = between(-1, -5);
        for (int k = 0; k < 5; k++) {
            float bx = x + between(-0.5f, 0.5f), bz = z + between(-0.5f, 0.5f), bs = between(0.06f, 0.18f);
            meshBox(bx - bs, 0, bz - bs, bx + bs, bs * 1.4f, bz + bs, vary(stone, 0.3f));
        }
    }
    float top = between(4.4f, 4.9f);
    /* Walls of blocks, their niches of skulls. */
    wallCount[kind][0] = wallCount[kind][1] = 0;
    for (int s = -1; s <= 1; s += 2) {
        meshTex(T_STONE);
        float w0 = s * (WAY + 0.1f), w1 = s * (WAY + 0.9f);
        meshBox(fminf(w0, w1), 0, z1, fmaxf(w0, w1), top, z0, shade(stone, 0.8f));
        walls[kind][s > 0][wallCount[kind][s > 0]++] = (Wall){ z0, z1, w0, top };
        meshBox(fminf(w0, s * (WAY - 0.05f)), 0, z1, fmaxf(w0, s * (WAY - 0.05f)), 0.35f, z0, shade(stone, 0.65f));
        int niches = (int)(rnd() * 3);
        for (int k = 0; k < niches; k++) {
            float z = -1.2f - k * 1.8f - rnd() * 0.4f, y = between(1.0f, 1.5f);
            meshTex(T_PLAIN);
            wallQuad(w0 - s * 0.005f, z, z - 1.1f, y, y + 0.8f, grey(0.03f), 0);
            meshTex(T_STONE);
            meshBox(fminf(w0, w0 - s * 0.12f), y - 0.12f, z - 1.2f, fmaxf(w0, w0 - s * 0.12f), y, z + 0.1f, shade(stone, 1.1f));
            meshBox(fminf(w0, w0 - s * 0.08f), y + 0.8f, z - 1.2f, fmaxf(w0, w0 - s * 0.08f), y + 0.92f, z + 0.1f, shade(stone, 1.05f));
            int sk = 1 + (int)(rnd() * 3);
            for (int q = 0; q < sk; q++) skull(w0 + s * 0.12f, y, z - 0.25f - q * 0.32f, 0.11f, vary(bone, 0.2f), s);
            if (festive == FEST_DIWALI) diya(kind, w0 - s * 0.06f, y, z - 0.95f);
        }
    }
    /* The vault, ribbed. */
    meshTex(T_STONE);
    float ceil[4][3] = { { -WAY - 0.9f, top, z0 }, { WAY + 0.9f, top, z0 }, { WAY + 0.9f, top, z1 }, { -WAY - 0.9f, top, z1 } };
    meshQuad(ceil[0], ceil[1], ceil[2], ceil[3], shade(stone, 0.3f));
    meshBox(-WAY - 0.1f, top - 0.2f, -3.15f, WAY + 0.1f, top, -2.85f, shade(stone, 0.5f));
    /* Pillars at the piece's start (one broken now and then), an arch over them. */
    int broken = rnd() < 0.15f ? (rnd() < 0.5f ? -1 : 1) : 0;
    for (int s = -1; s <= 1; s += 2) {
        float a = s * (WAY + 0.1f), b = s * (WAY - 0.5f);
        float ph = s == broken ? between(1.5f, 2.6f) : top;
        meshTex(T_STONE);
        meshBox(fminf(a, b) - 0.08f, 0, -0.58f, fmaxf(a, b) + 0.08f, 0.4f, 0.08f, shade(stone, 0.9f));
        meshBox(fminf(a, b), 0, -0.5f, fmaxf(a, b), ph, 0, vary(stone, 0.15f));
        if (s != broken) meshBox(fminf(a, b) - 0.06f, top - 0.95f, -0.56f, fmaxf(a, b) + 0.06f, top - 0.8f, 0.06f, shade(stone, 1.15f));
        else for (int k = 0; k < 4; k++) { float bx = b - s * between(0.2f, 1.2f), bz = between(-1.5f, 0.3f), bs = between(0.15f, 0.3f); meshBox(bx - bs, 0, bz - bs, bx + bs, bs * 1.5f, bz + bs, vary(stone, 0.2f)); }
    }
    meshTex(T_STONE);
    meshBox(-WAY - 0.1f, top - 0.55f, -0.45f, WAY + 0.1f, top, -0.05f, shade(stone, 0.85f));
    meshBox(-WAY + 0.5f, top - 0.9f, -0.4f, -WAY + 1.0f, top - 0.55f, -0.1f, shade(stone, 0.8f));
    meshBox(WAY - 1.0f, top - 0.9f, -0.4f, WAY - 0.5f, top - 0.55f, -0.1f, shade(stone, 0.8f));
    meshBox(-0.25f, top - 0.75f, -0.42f, 0.25f, top - 0.5f, -0.08f, shade(stone, 1.1f));   /* the keystone */
    if (christmas()) {
        for (int k = 0; k < 13; k++) {
            float x = -WAY + 0.3f + k * (2 * WAY - 0.6f) / 12;
            addGlow(kind, x, top - 0.65f - 0.25f * sinf(k * M_PI / 12), -0.5f, 0.4f, XMAS[k % 4], 1);
        }
    }
    if (festive == FEST_LUNAR || festive == FEST_EID) lantern(kind, between(-1.2f, 1.2f), top - 1.6f, -0.25f, festive == FEST_LUNAR ? rgba(1, 0.15f, 0.1f, 1) : rgba(1, 0.8f, 0.35f, 1));
    if (festive == FEST_SHOGATSU && kind % 2 == 0) { kadomatsu(-WAY + 0.9f, -0.9f); kadomatsu(WAY - 0.9f, -0.9f); }
    lampCount[kind] = 0;
    /* Torches on the pillars. */
    {
        for (int s = -1; s <= 1; s += 2) {
            if (s == broken) continue;
            float x = s * (WAY - 0.6f);
            meshTex(T_METAL);
            meshBox(x - 0.04f, 1.75f, -0.62f, x + 0.04f, 1.95f, -0.5f, grey(0.15f));
            meshTex(T_WOOD);
            meshBox(x - 0.06f, 1.9f, -0.64f, x + 0.06f, 2.42f, -0.52f, rgba(0.25f, 0.15f, 0.08f, 1));
            if (lampCount[kind] < LIGHTS) lamps[kind][lampCount[kind]++] = (Spot){ x, 2.6f, -0.6f, 0, 1 };
        }
    }
    /* Chains from the vault, webs in its corners. */
    if (rnd() < 0.55f) {
        meshTex(T_METAL);
        float x = between(-WAY + 0.6f, WAY - 0.6f), z = between(-1.2f, -4.8f), len = between(0.8f, 2.2f);
        for (float y = top; y > top - len; y -= 0.16f) {
            int turn = ((int)((top - y) / 0.16f)) % 2;
            if (turn) meshBox(x - 0.015f, y - 0.16f, z - 0.05f, x + 0.015f, y, z + 0.05f, grey(0.22f));
            else meshBox(x - 0.05f, y - 0.16f, z - 0.015f, x + 0.05f, y, z + 0.015f, grey(0.22f));
        }
        if (rnd() < 0.4f) meshBox(x - 0.09f, top - len - 0.12f, z - 0.03f, x + 0.09f, top - len, z + 0.03f, grey(0.18f));
    }
    for (int s = -1; s <= 1; s += 2) {
        if (rnd() < 0.5f) continue;
        meshTex(T_WEB);
        float wx = s * (WAY + 0.08f), z = between(-0.7f, -5), sz = between(0.7f, 1.3f);
        float q[4][3] = { { wx, top - sz, z }, { wx - s * sz, top, z }, { wx - s * sz * 0.2f, top, z - sz }, { wx, top - sz * 0.3f, z - sz } };
        meshQuad(q[0], q[1], q[2], q[3], rgba(0.85f, 0.85f, 0.8f, 0.55f));
    }
    /* Coffins along a wall (a lid ajar, candles on some), or a stone tomb; bones in a corner. */
    if (rnd() < 0.65f) {
        float s = rnd() < 0.5f ? -1 : 1, x = s * (WAY - 0.6f), z = -1.8f - rnd() * 2;
        if (rnd() < 0.6f) {
            Rgba wood = vary(rgba(0.24f, 0.14f, 0.08f, 1), 0.3f);
            meshTex(T_WOOD);
            meshBox(x - 0.42f, 0, z - 1.9f, x + 0.42f, 0.55f, z, wood);
            float off = rnd() < 0.4f ? between(0.1f, 0.35f) : 0;
            meshBox(x - 0.45f - s * off, 0.55f, z - 1.95f + off, x + 0.45f - s * off, 0.66f, z + 0.05f + off * 0.3f, shade(wood, 1.3f));
            if (off > 0) { meshTex(T_PLAIN); groundQuad(x - 0.38f, z - 0.05f, x + 0.38f, z - 0.4f, 0.552f, grey(0.02f)); }
        } else {
            meshTex(T_STONE);
            meshBox(x - 0.5f, 0, z - 2.1f, x + 0.5f, 0.8f, z, shade(stone, 1.1f));
            meshBox(x - 0.55f, 0.8f, z - 2.15f, x + 0.55f, 0.92f, z + 0.05f, shade(stone, 1.25f));
        }
        if (rnd() < 0.5f) {
            int c = 1 + (int)(rnd() * 3);
            for (int k = 0; k < c; k++) {
                float cx = x + between(-0.25f, 0.25f), cz = z - between(0.2f, 1.7f), ch = between(0.08f, 0.22f), base = 0.66f;
                meshTex(T_PLAIN);
                meshBox(cx - 0.025f, base, cz - 0.025f, cx + 0.025f, base + ch, cz + 0.025f, rgba(0.85f, 0.82f, 0.7f, 1));
                addGlow(kind, cx, base + ch + 0.05f, cz, 0.28f, rgba(1, 0.75f, 0.35f, 1), 2);
            }
        }
    }
    if (rnd() < 0.55f) {
        float s = rnd() < 0.5f ? -1 : 1, x = s * (WAY - 0.45f), z = -rnd() * SEG;
        meshTex(T_STONE);
        for (int i = 0; i < 8; i++) {
            float bx = x + (rnd() - 0.5f) * 0.7f, bz = z + (rnd() - 0.5f) * 0.7f, by = (i / 4) * 0.08f;
            if (rnd() < 0.5f) meshBox(bx - 0.18f, by, bz - 0.03f, bx + 0.18f, by + 0.05f, bz + 0.03f, vary(bone, 0.3f));
            else meshBox(bx - 0.03f, by, bz - 0.18f, bx + 0.03f, by + 0.05f, bz + 0.18f, vary(bone, 0.3f));
        }
        if (rnd() < 0.6f) skull(x, 0.02f, z, 0.1f, bone, s);
    }
    if (rnd() < 0.3f) {
        /* An urn. */
        meshTex(T_STONE);
        float s = rnd() < 0.5f ? -1 : 1, x = s * (WAY - 0.35f), z = between(-1, -5);
        meshBox(x - 0.16f, 0, z - 0.16f, x + 0.16f, 0.1f, z + 0.16f, shade(stone, 1.2f));
        meshBox(x - 0.22f, 0.1f, z - 0.22f, x + 0.22f, 0.5f, z + 0.22f, vary(rgba(0.4f, 0.32f, 0.22f, 1), 0.2f));
        meshBox(x - 0.14f, 0.5f, z - 0.14f, x + 0.14f, 0.62f, z + 0.14f, vary(rgba(0.4f, 0.32f, 0.22f, 1), 0.2f));
    }
    meshEnd(&pieces[kind]);
}

/* ---------- The way: straight, bent, crossing ---------- */

static u32 hashU(u32 x) { x ^= x >> 16; x *= 0x7feb352d; x ^= x >> 15; x *= 0x846ca68b; x ^= x >> 16; return x; }
static float hashF(u32 x) { return (hashU(x) & 0xFFFFFF) / 16777216.0f; }

/* Where the middle of the way is at [z], and its heading (the bends of gfx.c). */
static void wayAt(float z, float *cx, float *cz, float *h) {
    float s = -z;
    int i = (int)floorf(s / SEG);
    if (i < 0) i = 0;
    if (i > PATHN - 1) i = PATHN - 1;
    float u = s - i * SEG, k = 0;
    if (u >= 0 && u <= SEG) k = pathKind[i] == CURVE_L ? CURVE / SEG : pathKind[i] == CURVE_R ? -CURVE / SEG : 0;
    float lx, lz, a = 0;
    if (k != 0) { a = k * u; lx = (cosf(a) - 1) / k; lz = -sinf(a) / k; }
    else { lx = 0; lz = -u; }
    float c = cosf(pathH[i]), sn = sinf(pathH[i]);
    *cx = pathX[i] + c * lx + sn * lz;
    *cz = pathZ[i] - sn * lx + c * lz;
    *h = pathH[i] + a;
}

/* The way of a level: straight a while, then a quarter turn (left or right, never turning back) or
   a crossing; the same each time for the same song. */
static void makeWay(const Plan *p) {
    u32 seed = p ? (u32)(p->length * 13u + p->world * 7u + 3u) : 5u;
    int q = 0, straight = 0, turning = 0, dir = 0;
    for (int i = 0; i < PATHN; i++) {
        int k;
        if (turning > 0) {
            k = dir > 0 ? CURVE_L : CURVE_R;
            if (--turning == 0) { q += dir; straight = 0; }
        } else if (i >= 6 && straight >= 5 && hashF(seed + i * 31u) < 0.15f) {
            if (place != CRYPT && hashF(seed + i * 17u + 5u) < 0.4f) { k = CROSSING; straight = 0; }
            else {
                dir = q != 0 ? -q : (hashF(seed + i * 7u + 9u) < 0.5f ? 1 : -1);
                turning = 3;
                k = dir > 0 ? CURVE_L : CURVE_R;
            }
        } else {
            u32 h = (u32)i * 2654435761u;
            k = (h >> 13) % PLAIN_KINDS;
            straight++;
        }
        pathKind[i] = (u8)k;
    }
    pathX[0] = pathZ[0] = pathH[0] = 0;
    for (int i = 0; i < PATHN; i++) {
        float k = pathKind[i] == CURVE_L ? CURVE / SEG : pathKind[i] == CURVE_R ? -CURVE / SEG : 0;
        float lx, lz, a = 0;
        if (k != 0) { a = k * SEG; lx = (cosf(a) - 1) / k; lz = -sinf(a) / k; }
        else { lx = 0; lz = -SEG; }
        float c = cosf(pathH[i]), sn = sinf(pathH[i]);
        pathX[i + 1] = pathX[i] + c * lx + sn * lz;
        pathZ[i + 1] = pathZ[i] - sn * lx + c * lz;
        pathH[i + 1] = pathH[i] + a;
    }
    gfxBend(wayAt);
}

static int isBroken(int piece, int what, int idx) {
    for (int b = 0; b < BROKEN; b++)
        if (broke[b].piece == piece && broke[b].what == what && broke[b].idx == idx && broke[b].piece > 0) return 1;
    return 0;
}

void sceneBuild(const Plan *p) {
    for (int k = 0; k < KINDS; k++) { freeList(&pieces[k]); glowCount[k] = 0; lampCount[k] = 0; }
    Rgba def[7] = { { 30, 40, 70, 255 }, { 70, 70, 100, 255 }, { 70, 80, 110, 255 }, { 90, 90, 110, 255 }, { 80, 85, 90, 255 }, { 200, 60, 50, 255 }, { 255, 220, 160, 255 } };
    const Rgba *col = p ? p->col : def;
    place = p ? p->place : STREET;
    rain = p ? p->rain : 0;
    night = p ? p->night : 1;
    festive = p ? p->festive : 0;
    kings = p ? p->kings : 0;
    show = p ? p->show : 0;
    rs = p ? (u32)(p->length * 7 + p->world * 131 + 1) : 1;
    /* The light first (the scenery takes its colours). */
    if (place == CRYPT) {
        skyTop = skyLow = rgba(0.02f, 0.02f, 0.03f, 1);
        fogColour = shade(mixc(col[5], rgba(0.12f, 0.06f, 0.03f, 1), 0.8f), 0.22f);
        fogFrom = 3;
        fogTo = 28;
        lampColour = rgba(1.0f, 0.62f, 0.25f, 1);
        lightColour = rgba(0.95f, 0.7f, 0.45f, 1);
        ambientColour = rgba(0.22f, 0.18f, 0.18f, 1);
    } else {
        skyTop = nightly(col[0], 0.22f + 0.2f * (1 - night));
        skyLow = nightly(col[1], 0.32f + 0.25f * (1 - night));
        fogColour = mixc(skyLow, rgba(0.08f, 0.09f, 0.12f, 1), 0.4f);
        fogFrom = 6;
        fogTo = 40;
        lampColour = mixc(col[6], rgba(1, 0.85f, 0.55f, 1), 0.6f);
        lightColour = rgba(0.8f, 0.78f, 0.75f, 1);
        ambientColour = rgba(0.24f, 0.25f, 0.32f, 1);
    }
    for (int k = 0; k < KINDS; k++) {
        buildKind = k;
        paneCount[k] = 0;
        steamOn[k] = 0;
        /* (Bent ones are made straight and bent as they go into lists.) */
        if (k == CROSSING && place != CRYPT) crossing(k, col);
        else if (place == CRYPT) crypt(k, col);
        else street(k, col);
    }
    makeWay(p);
    brokeAt = 0;
    memset(broke, 0, sizeof broke);
    for (int i = 0; i < STARS; i++) { starX[i] = rnd(); starY[i] = rnd() * rnd() * 0.55f; starB[i] = 0.3f + rnd() * 0.7f; }
    gfxClearColour(fogColour);
}

int scenePlace(void) { return place; }
Rgba sceneLight(void) { return lightColour; }
Rgba sceneAmbient(void) { return ambientColour; }

/* ---------- The sky ---------- */


static void fireworks(float t) {
    static const float hue[6][3] = { { 1, 0.35f, 0.3f }, { 1, 0.85f, 0.3f }, { 0.4f, 0.8f, 1 }, { 0.6f, 1, 0.5f }, { 1, 0.5f, 0.95f }, { 1, 1, 1 } };
    const float every = 0.5f, life = 1.8f;
    int last = (int)(t / every);
    blendAdd(1);
    for (int n = last - 3; n <= last; n++) {
        float age = t - n * every;
        if (n < 0 || age < 0 || age > life) continue;
        /* (Down the street, where the sky shows between the houses.) */
        float bx = W * (0.36f + 0.28f * hashF(n * 7 + 1)), by = H * (0.05f + 0.17f * hashF(n * 7 + 2));
        const float *c = hue[hashU(n * 7 + 3) % 6];
        if (age < 0.4f) {
            float k = age / 0.4f, y = H * 0.5f + (by - H * 0.5f) * (1 - (1 - k) * (1 - k));
            disc(bx, y, 2, rgba(1, 0.9f, 0.7f, 1), rgba(1, 0.9f, 0.7f, 0));
            continue;
        }
        float k = (age - 0.4f) / (life - 0.4f), fade = 1 - k;
        if (k < 0.15f) disc(bx, by, H * 0.12f * (1 - k / 0.15f), rgba(c[0], c[1], c[2], 0.45f), rgba(c[0], c[1], c[2], 0));
        int sparks = 36;
        float reach = H * (0.07f + 0.04f * hashF(n * 7 + 4));
        flatEnsure();
        GX_Begin(GX_QUADS, GX_VTXFMT0, sparks * 4);
        for (int i = 0; i < sparks; i++) {
            float a = i * 2 * M_PI / sparks + hashF(n * 97 + i) * 0.2f, sp = 0.75f + 0.25f * hashF(n * 31 + i);
            float d = reach * sp * (1 - (1 - k) * (1 - k) * (1 - k));
            float x = bx + cosf(a) * d, y = by + sinf(a) * d + H * 0.08f * k * k;
            float tw = 0.6f + 0.4f * hashF(n * 13 + i + (int)(t * 20));
            Rgba cc = rgba(c[0], c[1], c[2], fade * tw);
            vtx(x - 2, y - 2, cc); vtx(x + 2, y - 2, cc); vtx(x + 2, y + 2, cc); vtx(x - 2, y + 2, cc);
        }
        GX_End();
    }
    blendAdd(0);
}

void sceneSky(float t, float flash) {
    Rgba top = mixc(skyTop, rgba(0.8f, 0.85f, 1, 1), flash * 0.7f), low = mixc(skyLow, rgba(0.8f, 0.85f, 1, 1), flash * 0.7f);
    rect(0, 0, W, H * 0.6f, top, low);
    rect(0, H * 0.6f, W, H, low, fogColour);
    if (place != STREET) return;
    /* Stars, twinkling. */
    if (night > 0.3f) {
        flatEnsure();
        GX_Begin(GX_QUADS, GX_VTXFMT0, STARS * 4);
        for (int i = 0; i < STARS; i++) {
            float x = fmodf(starX[i] * W + headingNow * 400 + 4000 * W, W), y = starY[i] * H, b = starB[i] * (0.7f + 0.3f * sinf(t * (1.3f + i % 5) + i)) * night;
            float s = starB[i] > 0.85f ? 1.5f : 1.0f;
            Rgba c = rgba(0.9f, 0.92f, 1, b);
            vtx(x - s, y - s, c); vtx(x + s, y - s, c); vtx(x + s, y + s, c); vtx(x - s, y + s, c);
        }
        GX_End();
    }
    /* The moon (on Eid a crescent, a star beside it). */
    float mx = W * 0.8f + headingNow * 400, my = H * 0.16f;
    if (night > 0.3f) {
        disc(mx, my, 48, rgba(0.9f, 0.9f, 0.8f, 0.16f), rgba(0.9f, 0.9f, 0.8f, 0));
        disc(mx, my, 20, rgba(0.95f, 0.95f, 0.88f, 0.95f), rgba(0.85f, 0.85f, 0.78f, 0.95f));
        if (festive == FEST_EID) {
            Rgba sky = mixc(top, low, my / (H * 0.6f));
            disc(mx + 8, my - 4, 18, sky, sky);
            disc(mx + 34, my - 14, 3, rgba(1, 0.97f, 0.85f, 1), rgba(1, 0.97f, 0.85f, 0.4f));
        } else {
            disc(mx - 6, my - 4, 4, rgba(0.75f, 0.75f, 0.7f, 0.5f), rgba(0.75f, 0.75f, 0.7f, 0));
            disc(mx + 7, my + 5, 3, rgba(0.75f, 0.75f, 0.7f, 0.5f), rgba(0.75f, 0.75f, 0.7f, 0));
        }
    }
    /* Clouds drifting across. */
    soft2D(T_FOG);
    for (int i = 0; i < 6; i++) {
        float w = W * (0.25f + 0.2f * hashF(i * 3 + 1)), h = H * (0.07f + 0.05f * hashF(i * 3 + 2));
        float x = fmodf(hashF(i * 3 + 3) * (W + w) + t * (4 + 3 * hashF(i * 3 + 4)) + headingNow * 400 + 40 * (W + w), W + w) - w;
        float y = H * (0.04f + 0.4f * hashF(i * 3 + 5));
        softRect(x, y, x + w, y + h, mixc(low, rgba(0.05f, 0.05f, 0.08f, 1), 0.5f + 0.2f * hashF(i)));
    }
    flat();
    /* The Three Kings' star. */
    if (kings) {
        float sx = W * 0.56f, sy = H * 0.09f, tw = 0.85f + 0.15f * sinf(t * 3);
        blendAdd(1);
        disc(sx, sy, 34, rgba(1, 0.95f, 0.75f, 0.35f), rgba(1, 0.95f, 0.75f, 0));
        for (int k = 0; k < 8; k++) {
            float a = k * M_PI / 4, len = (k & 1 ? 14 : 34) * tw, w = 1.4f, dx = cosf(a), dy = sinf(a);
            Rgba c = rgba(1, 1, 0.92f, 1), tip = rgba(1, 1, 0.92f, 0);
            flatEnsure();
            GX_Begin(GX_TRIANGLES, GX_VTXFMT0, 3);
            vtx(sx - dy * w, sy + dx * w, c); vtx(sx + dx * len, sy + dy * len, tip); vtx(sx + dy * w, sy - dx * w, c);
            GX_End();
        }
        disc(sx, sy, 4, rgba(1, 1, 1, 1), rgba(1, 1, 0.9f, 0.5f));
        blendAdd(0);
    }
    if (show) fireworks(t);
}

void sceneCamera(float x, float y, float z, float yaw, float roll, float flash) {
    float cx, cz, h;
    wayAt(z, &cx, &cz, &h);
    float wx = x, wy = y, wz = z;
    bendPoint(&wx, &wy, &wz);
    gfxCameraOnWay(x, y, z, h);
    headingNow = h;
    begin3D(wx, wy, wz, yaw + h, roll, 62, fogFrom, fogTo + flash * 20, mixc(fogColour, rgba(0.6f, 0.65f, 0.8f, 1), flash * 0.5f));
}

static int kindOf(int i) {
    if (i >= 0 && i < PATHN) return pathKind[i];
    u32 h = (u32)i * 2654435761u;
    return (h >> 13) % PLAIN_KINDS;
}

/* How bright a lamp or torch is now: torches flicker, some lamps stutter. */
static float flickerOf(const Spot *s, int i, int l, float t) {
    if (s->dead || isBroken(i, 0, l)) return 0;
    if (place == CRYPT) return 0.78f + 0.22f * sinf(t * 13 + i * 3.1f + l) * sinf(t * 7.3f + l);
    if (s->flicker) return ((i * 7 + (int)(t * 9)) % 11) < 2 ? 0.25f : 0.9f + 0.1f * sinf(t * 40 + i);
    return 1;
}

/* ---------- Lights ---------- */

void sceneLights(float camX, float camZ, float t, float muzzle) {
    int first = (int)floorf(-camZ / SEG) - 1;
    float bestD[6];
    int bestI[6], bestL[6], n = 0;
    for (int i = first; i <= first + AHEAD; i++) {
        if (i < 0) continue;
        int k = kindOf(i);
        for (int l = 0; l < lampCount[k]; l++) {
            if (lamps[k][l].dead) continue;
            float z = lamps[k][l].z - i * SEG;
            float d = fabsf(z - (camZ - 5));
            if (z > camZ + 4) continue;
            int at = n < 6 ? n++ : -1;
            if (at < 0) {
                int worst = 0;
                for (int j = 1; j < 6; j++) if (bestD[j] > bestD[worst]) worst = j;
                if (d >= bestD[worst]) continue;
                at = worst;
            }
            bestD[at] = d; bestI[at] = i; bestL[at] = l;
        }
    }
    for (int j = 0; j < 6; j++) {
        if (j >= n) { lightOff(j + 1); continue; }
        const Spot *s = &lamps[kindOf(bestI[j])][bestL[j]];
        float fl = flickerOf(s, bestI[j], bestL[j], t);
        lightPoint(j + 1, s->x, s->y, s->z - bestI[j] * SEG, shade(lampColour, fl * 1.5f), place == CRYPT ? 6.5f : 9.0f);
    }
    if (muzzle > 0.05f) lightPoint(7, camX, 1.5f, camZ - 1.2f, rgba(muzzle, muzzle * 0.85f, muzzle * 0.6f, 1), 6.0f);
    else lightOff(7);
    lightAmbient(place == CRYPT ? rgba(0.3f, 0.27f, 0.26f, 1) : rgba(0.36f + 0.2f * (1 - night), 0.38f + 0.2f * (1 - night), 0.46f + 0.15f * (1 - night), 1));
}

/* ---------- Drawing ---------- */

void sceneDraw(float camZ, float t) {
    int first = (int)floorf(-camZ / SEG) - 1;
    for (int i = first + AHEAD; i >= first; i--) {
        if (i < 0) continue;
        drawList(&pieces[kindOf(i)], 0, 0, -i * SEG);
    }
    /* The pools of light under the lamps and torches. */
    GX_SetZMode(GX_TRUE, GX_LEQUAL, GX_FALSE);
    blendAdd(1);
    for (int i = first + AHEAD; i >= first; i--) {
        if (i < 0) continue;
        int k = kindOf(i);
        for (int l = 0; l < lampCount[k]; l++) {
            Spot s = lamps[k][l];
            float fl = flickerOf(&s, i, l, t);
            if (fl <= 0) continue;
            float at[3] = { place == CRYPT ? s.x * 0.6f : s.x, 0.03f, s.z - i * SEG };
            decal(at, 1, place == CRYPT ? 3.2f : 5.0f, 0, alpha(lampColour, 0.22f * fl), T_GLOW);
            /* The wet road giving the lamp back, in a streak toward the eye. */
            if (place == STREET) {
                float wet = rain > 0.2f ? 1 : 0.55f;
                for (int j = 1; j <= 4; j++) {
                    float r[3] = { s.x * (1 - 0.1f * j), 0.035f, s.z - i * SEG + 0.9f * j };
                    decal(r, 1, 1.1f - 0.15f * j, 0, alpha(lampColour, (0.2f - 0.04f * j) * fl * wet), T_GLOW);
                }
            }
        }
    }
    blendAdd(0);
    GX_SetZMode(GX_TRUE, GX_LEQUAL, GX_TRUE);
    /* What was shot out: windows dark, lamps dead. */
    for (int b = 0; b < BROKEN; b++) {
        const Broke *e = &broke[b];
        if (e->piece <= 0 || e->piece < first || e->piece > first + AHEAD) continue;
        int k = kindOf(e->piece);
        float dz = -e->piece * SEG;
        if (e->what == 1 && e->idx < paneCount[k]) {
            const Pane *pn = &panes[k][e->idx];
            float x = pn->x - pn->side * 0.012f;
            float a[3] = { x, pn->y0, pn->z0 + dz }, b2[3] = { x, pn->y0, pn->z1 + dz }, c[3] = { x, pn->y1, pn->z1 + dz }, d[3] = { x, pn->y1, pn->z0 + dz };
            quad3D(a, b2, c, d, rgba(0.03f, 0.03f, 0.04f, 1), T_PLAIN);
            /* Bits of glass left in the frame. */
            float h = pn->y1 - pn->y0, x2 = x - pn->side * 0.004f;
            float e1[3] = { x2, pn->y0, pn->z0 + dz }, e2[3] = { x2, pn->y0, pn->z1 + dz }, e3[3] = { x2, pn->y0 + h * 0.22f, pn->z1 + dz + 0.1f }, e4[3] = { x2, pn->y0 + h * 0.12f, pn->z0 + dz };
            quad3D(e1, e2, e3, e4, rgba(0.55f, 0.6f, 0.65f, 0.55f), T_PLAIN);
            float f1[3] = { x2, pn->y1, pn->z0 + dz }, f2[3] = { x2, pn->y1 - h * 0.3f, pn->z0 + dz }, f3[3] = { x2, pn->y1 - h * 0.05f, pn->z0 + dz - 0.2f }, f4[3] = { x2, pn->y1, pn->z0 + dz - 0.12f };
            quad3D(f1, f2, f3, f4, rgba(0.55f, 0.6f, 0.65f, 0.5f), T_PLAIN);
        } else if (e->what == 0 && e->idx < lampCount[k] && place == STREET) {
            const Spot *sp = &lamps[k][e->idx];
            Mtx m, sc;
            guMtxTrans(m, sp->x, sp->y + 0.09f, sp->z + dz);
            guMtxScale(sc, 0.36f, 0.1f, 0.26f);
            guMtxConcat(m, sc, m);
            glowBox(m, rgba(0.1f, 0.1f, 0.11f, 1));
            boxesDone();
        }
    }
}

void sceneGlows(float camZ, float t) {
    int first = (int)floorf(-camZ / SEG) - 1;
    GX_SetZMode(GX_TRUE, GX_LEQUAL, GX_FALSE);
    blendAdd(1);
    for (int i = first + AHEAD; i >= first; i--) {
        if (i < 0) continue;
        int k = kindOf(i);
        float dz = -i * SEG;
        for (int l = 0; l < lampCount[k]; l++) {
            Spot s = lamps[k][l];
            float fl = flickerOf(&s, i, l, t);
            if (fl <= 0) continue;
            billboardT(s.x, s.y, s.z + dz, place == CRYPT ? 2.4f : 2.6f, alpha(lampColour, 0.45f * fl), T_GLOW);
            billboardT(s.x, s.y, s.z + dz, place == CRYPT ? 0.7f : 0.75f, alpha(mixc(lampColour, rgba(1, 1, 1, 1), 0.5f), 0.95f * fl), T_GLOW);
            if (place == STREET) {
                /* Its cone of light down to the road (seen in the damp air), and dust drifting in it. */
                float x = s.x, z = s.z + dz, top = s.y - 0.05f, r0 = 0.2f, r1 = 1.7f;
                Rgba cc = alpha(lampColour, 0.11f * fl * (0.6f + 0.6f * rain + 0.2f));
                float a[3] = { x - r1, 0.05f, z }, b[3] = { x + r1, 0.05f, z }, c[3] = { x + r0, top, z }, d[3] = { x - r0, top, z };
                quad3D(a, b, c, d, cc, T_GLOW);
                float a2[3] = { x, 0.05f, z + r1 }, b2[3] = { x, 0.05f, z - r1 }, c2[3] = { x, top, z - r0 }, d2[3] = { x, top, z + r0 };
                quad3D(a2, b2, c2, d2, cc, T_GLOW);
                puffsBegin(10, T_GLOW);
                for (int m = 0; m < 10; m++) {
                    float u = hashF(i * 131 + l * 17 + m), v = hashF(i * 71 + l * 5 + m * 3);
                    float yy = 0.4f + fmodf(v * 3.5f + t * 0.08f * (u - 0.3f) + 7, 3.5f);
                    float spread = 0.3f + (top - yy) / top * 1.2f;
                    puff(x + (u - 0.5f) * spread + sinf(t * 0.4f + m) * 0.1f, yy, z + (v - 0.5f) * spread, 0.035f, alpha(lampColour, 0.5f * fl * (0.6f + 0.4f * sinf(t * 2 + m))));
                }
                puffsEnd();
            }
            if (place == CRYPT) {
                /* The flame itself, licking up. */
                float h = 0.18f + 0.06f * sinf(t * 17 + i + l);
                billboardT(s.x, s.y - 0.05f + h * 0.4f, s.z + dz, 0.22f + h, rgba(1, 0.8f, 0.4f, 0.9f * fl), T_FOG);
            }
        }
        if (!glowCount[k]) continue;
        puffsBegin(glowCount[k], T_GLOW);
        for (int g = 0; g < glowCount[k]; g++) {
            Glow *w = &glows[k][g];
            float b = 1;
            if (w->how == 1) b = 0.55f + 0.45f * sinf(t * 2.3f + g * 1.7f + i);
            if (w->how == 2) b = 0.75f + 0.25f * sinf(t * 15 + g * 2.1f) * sinf(t * 6.7f + g);
            if (w->how == 3) b = ((int)(t * 11 + g * 7 + i * 3) % 23) == 0 ? 0.15f : 0.85f + 0.15f * sinf(t * 47 + g);
            puff(w->x, w->y, w->z + dz, w->size * (0.85f + 0.15f * b), alpha(w->c, 0.8f * b));
        }
        puffsEnd();
    }
    blendAdd(0);
    GX_SetZMode(GX_TRUE, GX_LEQUAL, GX_TRUE);
}

void sceneAir(float camX, float camZ, float t) {
    GX_SetZMode(GX_TRUE, GX_LEQUAL, GX_FALSE);
    /* Low fog lying about, drifting (it stays where it is as the camera goes). */
    {
        int c0 = (int)floorf(-camZ / 3.0f);
        Rgba fc = mixc(fogColour, place == CRYPT ? rgba(0.5f, 0.4f, 0.35f, 1) : rgba(0.55f, 0.6f, 0.7f, 1), 0.5f);
        for (int c = c0 + 9; c >= c0 - 1; c--) {
            if (hashF(c * 5 + 1) < 0.45f) continue;
            float z = -c * 3.0f - hashF(c * 5 + 2) * 3;
            float x = (hashF(c * 5 + 3) - 0.5f) * 2 * WAY + sinf(t * 0.15f + c) * 0.8f;
            float at[3] = { x, 0.25f + hashF(c * 5 + 4) * 0.35f, z };
            decal(at, 1, 3.5f + hashF(c * 5 + 6) * 3, t * 0.05f + c, alpha(fc, 0.13f + 0.08f * hashF(c)), T_FOG);
        }
    }
    if (place == STREET) {
        /* Steam rising from the manholes. */
        int f0 = (int)floorf(-camZ / SEG) - 1;
        for (int i = f0 + AHEAD; i >= f0; i--) {
            if (i < 0) continue;
            int k = kindOf(i);
            if (!steamOn[k]) continue;
            puffsBegin(7, T_FOG);
            for (int j = 0; j < 7; j++) {
                float age = fmodf(t * 0.35f + j / 7.0f + hashF(i) , 1);
                float x = steamX[k] + sinf(t * 0.7f + j * 1.3f) * 0.25f * age, z = steamZ[k] - i * SEG + age * 0.4f;
                puff(x, 0.15f + age * 2.6f, z, 0.5f + age * 1.6f, alpha(mixc(fogColour, rgba(0.75f, 0.75f, 0.8f, 1), 0.6f), 0.22f * (1 - age) * fminf(1, age * 5)));
            }
            puffsEnd();
        }
        /* Papers blown along the street. */
        int c0 = (int)floorf(-camZ / 4.0f);
        for (int c = c0 + 6; c >= c0; c--) {
            if (hashF(c * 7 + 1) < 0.35f) continue;
            float z = -c * 4.0f - hashF(c * 7 + 2) * 4;
            float wind = t * (0.3f + 0.5f * hashF(c * 7 + 3)) + hashF(c * 7 + 4) * 20;
            float x = fmodf(wind, 2 * WAY + 3.0f) - WAY - 1.5f;
            float lift = fmaxf(0, sinf(wind * 1.7f)) * 0.5f, spin = wind * 2.5f, tilt = sinf(wind * 3) * 0.06f;
            float s = 0.16f, cs = cosf(spin) * s, sn = sinf(spin) * s;
            float y = 0.03f + lift;
            float a[3] = { x - cs, y - tilt, z - sn }, b[3] = { x + sn, y, z - cs }, cc[3] = { x + cs, y + tilt, z + sn }, d[3] = { x - sn, y, z + cs };
            quad3D(a, b, cc, d, rgba(0.62f, 0.6f, 0.55f, 0.9f), T_PLAIN);
        }
        /* Rain. */
        if (rain >= 0.2f) {
            int n = (int)(40 + 140 * rain);
            Rgba c = rgba(0.7f, 0.75f, 0.85f, 0.35f);
            GX_LoadPosMtxImm(view3D, GX_PNMTX0);
            unlit3D();
            GX_Begin(GX_LINES, GX_VTXFMT2, n * 2);
            for (int i = 0; i < n; i++) {
                u32 h = (u32)i * 2654435761u;
                float x = camX + ((h & 1023) / 1023.0f - 0.5f) * 12;
                float z = camZ - 1 - ((h >> 10) & 1023) / 1023.0f * 16;
                float y = 6 - fmodf(t * 9 + ((h >> 20) & 255) / 255.0f * 6, 6);
                float x2 = x - 0.03f, y2 = y - 0.5f, z2 = z;
                bendPoint(&x, &y, &z);
                bendPoint(&x2, &y2, &z2);
                GX_Position3f32(x, y, z); GX_Color4u8(c.r, c.g, c.b, c.a);
                GX_Position3f32(x2, y2, z2); GX_Color4u8(c.r, c.g, c.b, 0);
            }
            GX_End();
        }
        /* Snow, falling slowly. */
        if (christmas()) {
            const int n = 170;
            puffsBegin(n, T_GLOW);
            for (int i = 0; i < n; i++) {
                float near = hashF(i * 5 + 1);
                float x = camX + (hashF(i * 5 + 2) - 0.5f) * 14 + sinf(t * (0.5f + near) + i) * 0.3f;
                float z = camZ - 0.8f - hashF(i * 5 + 3) * 18;
                float y = 7 - fmodf(t * (0.6f + 0.6f * near) + hashF(i * 5 + 4) * 7, 7);
                puff(x, y, z, 0.07f + 0.06f * near, rgba(1, 1, 1, 0.85f));
            }
            puffsEnd();
        }
    } else {
        /* Dust hanging in the torchlight. */
        const int n = 70;
        blendAdd(1);
        puffsBegin(n, T_GLOW);
        for (int i = 0; i < n; i++) {
            float x = camX + (hashF(i * 3 + 1) - 0.5f) * 6 + sinf(t * 0.3f + i) * 0.3f;
            float z = camZ - 0.8f - hashF(i * 3 + 2) * 9;
            float y = 0.3f + fmodf(hashF(i * 3 + 3) * 3.8f + t * 0.05f * (hashF(i) - 0.4f) + 3.8f, 3.8f);
            puff(x, y, z, 0.03f + 0.03f * hashF(i * 3 + 4), rgba(1, 0.8f, 0.55f, 0.4f + 0.3f * sinf(t + i)));
        }
        puffsEnd();
        blendAdd(0);
    }
    GX_SetZMode(GX_TRUE, GX_LEQUAL, GX_TRUE);
}

/* ---------- Where a stray shot strikes ---------- */

int sceneHit(const float *o, const float *d, float *at, int *axis) {
    float best = 60;
    int found = 0;
    float ceilY = place == CRYPT ? 4.4f : 1e9f;
    /* The ground (the paving a little higher), the vault. */
    if (d[1] < -1e-4f) {
        float tg = -o[1] / d[1];
        float x = o[0] + d[0] * tg;
        if (place == STREET && fabsf(x) > WAY + 0.2f) tg = (0.15f - o[1]) / d[1];
        if (tg > 0 && tg < best) { best = tg; *axis = 1; found = 1; }
    } else if (d[1] > 1e-4f && ceilY < 100) {
        float tc = (ceilY - 0.02f - o[1]) / d[1];
        if (tc > 0 && tc < best) { best = tc; *axis = 1; found = 1; }
    }
    /* The walls on either side. */
    if (fabsf(d[0]) > 1e-4f) {
        int side = d[0] > 0 ? 1 : 0;
        float x0 = (side ? 1 : -1) * (place == CRYPT ? WAY + 0.1f : WAY + 1.8f);
        float tw = (x0 - o[0]) / d[0];
        if (tw > 0 && tw < best) {
            float z = o[2] + d[2] * tw, y = o[1] + d[1] * tw;
            int i = (int)floorf(-z / SEG);
            if (i >= 0) {
                int k = kindOf(i);
                float lz = z + i * SEG;
                for (int w = 0; w < wallCount[k][side]; w++) {
                    Wall *wl = &walls[k][side][w];
                    if (lz <= wl->z0 && lz >= wl->z1) {
                        float t2 = (wl->x - o[0]) / d[0];
                        float y2 = o[1] + d[1] * t2;
                        if (t2 > 0 && t2 < best && y2 < wl->h && y2 > 0) { best = t2; *axis = 0; found = 1; }
                        break;
                    }
                }
            }
            (void)y;
        }
    }
    if (!found) return 0;
    for (int i = 0; i < 3; i++) at[i] = o[i] + d[i] * (best - 0.02f);
    return 1;
}

/* ---------- What breaks when shot ---------- */

int sceneTarget(float camZ, float sx, float sy, float within, float *depth, int *what, int *piece, int *idx) {
    int first = (int)floorf(-camZ / SEG) - 1, found = 0;
    float best = within;
    for (int i = first; i <= first + AHEAD; i++) {
        if (i < 1) continue;
        int k = kindOf(i);
        float dz = -i * SEG;
        for (int l = 0; l < lampCount[k]; l++) {
            const Spot *sp = &lamps[k][l];
            if (sp->dead || isBroken(i, 0, l)) continue;
            float px, py, d;
            if (!project(sp->x, sp->y + 0.08f, sp->z + dz, &px, &py, &d)) continue;
            float r = 0.32f * pixelsAt(d) + 5;
            if ((px - sx) * (px - sx) + (py - sy) * (py - sy) < r * r && d < best) { best = d; *what = 0; *piece = i; *idx = l; found = 1; }
        }
        for (int w = 0; w < paneCount[k]; w++) {
            const Pane *pn = &panes[k][w];
            if (isBroken(i, 1, w)) continue;
            float ax, ay, ad, bx, by, bd;
            if (!project(pn->x, pn->y0, pn->z0 + dz, &ax, &ay, &ad) || !project(pn->x, pn->y1, pn->z1 + dz, &bx, &by, &bd)) continue;
            float x0 = fminf(ax, bx) - 2, x1 = fmaxf(ax, bx) + 2, y0 = fminf(ay, by) - 2, y1 = fmaxf(ay, by) + 2, d = (ad + bd) / 2;
            if (sx >= x0 && sx <= x1 && sy >= y0 && sy <= y1 && d < best) { best = d; *what = 1; *piece = i; *idx = w; found = 1; }
        }
    }
    if (found) *depth = best;
    return found;
}

void sceneBreak(int what, int piece, int idx, float *at) {
    broke[brokeAt] = (Broke){ piece, what, idx };
    brokeAt = (brokeAt + 1) % BROKEN;
    int k = kindOf(piece);
    float dz = -piece * SEG;
    if (what == 0) { const Spot *sp = &lamps[k][idx]; at[0] = sp->x; at[1] = sp->y + 0.08f; at[2] = sp->z + dz; }
    else { const Pane *pn = &panes[k][idx]; at[0] = pn->x; at[1] = (pn->y0 + pn->y1) / 2; at[2] = (pn->z0 + pn->z1) / 2 + dz; }
}

float sceneHeading(void) { return headingNow; }

/* One part of the scenery's lists a time: whether it is still as made (0), or which kind went
   wrong (1 + its kind). */
static int checkKind = 0, checkPart = 0;
int sceneCheckStep(void) {
    if (checkKind >= KINDS) checkKind = 0;
    const DList *d = &pieces[checkKind];
    if (checkPart >= d->parts) { checkPart = 0; checkKind = (checkKind + 1) % KINDS; return 0; }
    return listPartOk(d, checkPart++) ? 0 : 1 + checkKind;
}
