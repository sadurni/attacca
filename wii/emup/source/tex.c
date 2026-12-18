/*
 * The textures, made once from noise and a few rules (nothing is loaded): 64 × 64 greys that repeat
 * seamlessly, with their smaller copies for the distance. The colours come from the scenery and the
 * monsters; the textures only give them grain, joints and wear.
 */
#include "tex.h"
#include <malloc.h>
#include <stdlib.h>
#include <math.h>
#include <string.h>

#define N 64
#define LEVELS 4

static u8 *data[TEXTURES];
static GXTexObj obj[TEXTURES];
static int current = -1;
static u32 seed = 1;

static float clampf(float v, float a, float b) { return v < a ? a : v > b ? b : v; }

static u32 hash2(int x, int y, u32 s) {
    u32 h = (u32)(x & (N - 1)) * 374761393u + (u32)(y & (N - 1)) * 668265263u + s * 2246822519u;
    h = (h ^ (h >> 13)) * 1274126177u;
    return h ^ (h >> 16);
}

static float cell(int x, int y, u32 s) { return (hash2(x, y, s) & 0xFFFF) / 65535.0f; }

/* Smooth noise repeating every N texels, with features [size] texels apart. */
static float noise(float x, float y, int size, u32 s) {
    float fx = x / size, fy = y / size;
    int ix = (int)floorf(fx), iy = (int)floorf(fy);
    float tx = fx - ix, ty = fy - iy;
    tx = tx * tx * (3 - 2 * tx);
    ty = ty * ty * (3 - 2 * ty);
    int period = N / size;
    int x0 = ((ix % period) + period) % period, y0 = ((iy % period) + period) % period;
    int x1 = (x0 + 1) % period, y1 = (y0 + 1) % period;
    float a = cell(x0, y0, s), b = cell(x1, y0, s), c = cell(x0, y1, s), d = cell(x1, y1, s);
    return a + (b - a) * tx + (c - a) * ty + (a - b - c + d) * tx * ty;
}

/* Layers of noise: 0 … 1, around 0.5. */
static float fbm(float x, float y, u32 s) {
    return noise(x, y, 16, s) * 0.5f + noise(x, y, 8, s + 1) * 0.25f + noise(x, y, 4, s + 2) * 0.15f + noise(x, y, 2, s + 3) * 0.1f;
}

static float grain(int x, int y, u32 s) { return cell(x, y, s + 77); }

/* A crack: a thin dark line wandering along noise. */
static float crack(float x, float y, u32 s) {
    float v = fabsf(noise(x, y, 16, s) - 0.5f) + fabsf(noise(x, y, 8, s + 5) - 0.5f) * 0.4f;
    return v < 0.025f ? 1 - v / 0.025f : 0;
}

typedef float (*Pattern)(int x, int y);

/* (A half: solid textures are doubled.) */
static float pPlain(int x, int y) { (void)x; (void)y; return 0.5f; }

static float pAsphalt(int x, int y) {
    float v = 0.62f + (fbm(x, y, 11) - 0.5f) * 0.35f + (grain(x, y, 12) - 0.5f) * 0.32f;
    if (grain(x, y, 13) > 0.97f) v += 0.25f;
    v -= crack(x, y, 14) * 0.35f;
    return v;
}

static float pPave(int x, int y) {
    int gx = x % 32, gy = y % 32;
    int slab = (x / 32) + (y / 32) * 2;
    float v = 0.7f + (cell(slab, 0, 21) - 0.5f) * 0.18f + (fbm(x, y, 22) - 0.5f) * 0.25f + (grain(x, y, 23) - 0.5f) * 0.15f;
    if (gx < 1 || gy < 1) v *= 0.45f;
    else if (gx < 2 || gy < 2) v *= 0.8f;
    v -= crack(x, y, 24) * 0.3f;
    return v;
}

static float pBrick(int x, int y) {
    int row = y / 8, off = (row % 2) * 8;
    int bx = ((x + off) % 64) / 16, gx = (x + off) % 16, gy = y % 8;
    float v = 0.68f + (cell(bx, row, 31) - 0.5f) * 0.35f + (fbm(x, y, 32) - 0.5f) * 0.2f + (grain(x, y, 33) - 0.5f) * 0.18f;
    if (gx < 1 || gy < 1) v = 0.42f + grain(x, y, 34) * 0.1f;
    if (cell(bx, row, 35) > 0.93f && gy > 1 && gx > 1) v *= 0.75f;   /* a broken brick */
    return v;
}

static float pPlaster(int x, int y) {
    float v = 0.72f + (fbm(x, y, 41) - 0.5f) * 0.3f + (grain(x, y, 42) - 0.5f) * 0.1f;
    float stain = noise(x, y, 32, 43);
    if (stain > 0.62f) v -= (stain - 0.62f) * 0.9f;
    /* Plaster fallen off: the bricks behind. */
    if (noise(x, y, 16, 44) > 0.74f) v = pBrick(x, y) * 0.85f;
    v -= crack(x, y, 45) * 0.4f;
    return v;
}

static float pWindow(int x, int y) {
    /* A frame, a cross bar, four panes (bright, a little uneven). */
    int fx = x < 5 || x > 58, fy = y < 5 || y > 58;
    int bar = abs(x - 32) < 3 || abs(y - 30) < 3;
    if (fx || fy) return 0.35f + grain(x, y, 51) * 0.1f;
    if (bar) return 0.3f;
    float pane = 0.8f + (noise(x, y, 16, 52) - 0.5f) * 0.3f;
    if (y < 30) pane += 0.06f;
    return pane;
}

static float pDoor(int x, int y) {
    float v = 0.55f + (noise(x / 3.0f, y * 2.0f, 8, 61) - 0.5f) * 0.25f;
    int px = x % 32, py = y % 32;
    if (px < 3 || py < 3 || px > 29 || py > 29) v *= 0.6f;
    if (abs(x - 50) < 3 && abs(y - 32) < 3) v = 0.95f;  /* the knob */
    return v;
}

static float pStone(int x, int y) {
    /* Large blocks in courses of 16, each course its own widths. */
    int row = y / 16, gy = y % 16;
    int w = 16 + (int)(cell(row, 0, 71) * 3) * 8;
    int off = (int)(cell(row, 1, 72) * 64);
    int gx = (x + off) % w, block = (x + off) / w;
    float v = 0.62f + (cell(block, row, 73) - 0.5f) * 0.3f + (fbm(x, y, 74) - 0.5f) * 0.3f + (grain(x, y, 75) - 0.5f) * 0.12f;
    if (gx < 2 || gy < 2) v *= 0.5f;
    v -= crack(x, y, 76) * 0.3f;
    return v;
}

static float pFlags(int x, int y) {
    int row = y / 21, off = (row % 2) * 13;
    int gx = (x + off) % 32, gy = y % 21;
    int flag = (x + off) / 32 + row * 3;
    float v = 0.6f + (cell(flag, 0, 81) - 0.5f) * 0.3f + (fbm(x, y, 82) - 0.5f) * 0.35f;
    if (gx < 2 || gy < 2) v *= 0.4f;
    if (noise(x, y, 8, 83) > 0.7f) v *= 0.85f;   /* worn hollows */
    return v;
}

static float pWood(int x, int y) {
    int plank = y / 16, gy = y % 16;
    float ring = sinf((x + cell(plank, 0, 91) * 64) * 0.35f + noise(x, y, 8, 92) * 6) * 0.5f + 0.5f;
    float v = 0.55f + (cell(plank, 1, 93) - 0.5f) * 0.25f + ring * 0.18f + (grain(x, y, 94) - 0.5f) * 0.08f;
    if (gy < 1) v *= 0.4f;
    return v;
}

static float pMetal(int x, int y) {
    float v = 0.6f + (noise(x, y * 8.0f, 16, 101) - 0.5f) * 0.15f + (grain(x, y, 102) - 0.5f) * 0.1f;
    v -= (noise(x, y, 16, 103) > 0.68f) * 0.25f;   /* rust */
    int rx = x % 32, ry = y % 32;
    if ((rx - 4) * (rx - 4) + (ry - 4) * (ry - 4) < 5) v = 0.95f;  /* rivets */
    return v;
}

static float pSkin(int x, int y) {
    float v = 0.7f + (fbm(x, y, 111) - 0.5f) * 0.45f + (grain(x, y, 112) - 0.5f) * 0.12f;
    float vein = fabsf(noise(x, y, 16, 113) - 0.5f);
    if (vein < 0.03f) v -= 0.2f;
    if (noise(x, y, 8, 114) > 0.75f) v -= 0.25f;   /* sores */
    return v;
}

static float pCloth(int x, int y) {
    float weave = ((x + y) % 4 < 2 ? 0.08f : -0.08f) + ((x - y + 64) % 4 < 2 ? 0.04f : -0.04f);
    float v = 0.66f + weave + (fbm(x, y, 121) - 0.5f) * 0.4f;
    if (noise(x, y, 16, 122) > 0.72f) v *= 0.55f;   /* filth */
    if (noise(x, y, 8, 123) > 0.8f) v = 0.12f;      /* holes */
    return v;
}

static float pBoards(int x, int y) {
    /* Planks nailed across a window. */
    int plank = x / 16, gx = x % 16;
    float v = pWood(y, x) * 0.95f;
    if (gx < 2) v = 0.15f;
    if (abs(y - 8) < 2 && abs(gx - 8) < 2) v = 0.9f;
    if (abs(y - 55) < 2 && abs(gx - 8) < 2) v = 0.9f;
    (void)plank;
    return v;
}

static float pShutter(int x, int y) {
    float v = 0.6f + ((y % 6) < 1 ? -0.3f : (y % 6) < 2 ? 0.15f : 0) + (fbm(x, y, 131) - 0.5f) * 0.25f;
    v -= (noise(x, y, 16, 132) > 0.7f) * 0.2f;
    return v;
}

static float radial(int x, int y) {
    float dx = (x - 31.5f) / 31.5f, dy = (y - 31.5f) / 31.5f;
    return sqrtf(dx * dx + dy * dy);
}

static float pGlow(int x, int y) {
    float r = radial(x, y);
    float v = 1 - r;
    return clampf(v * v * (0.6f + 0.4f * v), 0, 1);
}

static float pSplat(int x, int y) {
    float dx = (x - 31.5f), dy = (y - 31.5f);
    float a = atan2f(dy, dx), r = sqrtf(dx * dx + dy * dy) / 31.5f;
    float edge = 0.45f + 0.25f * sinf(a * 5 + 1) * sinf(a * 3 + 2) + (noise(cosf(a) * 20 + 32, sinf(a) * 20 + 32, 8, 141) - 0.5f) * 0.3f;
    float v = r < edge ? 0.95f : 0;
    /* Droplets around it. */
    for (int i = 0; i < 9; i++) {
        float da = cell(i, 0, 142) * 6.283f, dr = 0.6f + cell(i, 1, 142) * 0.32f, rr = 2 + cell(i, 2, 142) * 3;
        float px = 31.5f + cosf(da) * dr * 31.5f, py = 31.5f + sinf(da) * dr * 31.5f;
        if ((x - px) * (x - px) + (y - py) * (y - py) < rr * rr) v = 0.9f;
    }
    return v;
}

static float pHole(int x, int y) {
    float r = radial(x, y);
    float a = atan2f(y - 31.5f, x - 31.5f);
    if (r < 0.16f) return 1;
    float rays = powf(fabsf(sinf(a * 3.5f + 0.7f)), 12) * (r < 0.7f ? 1 : 0) * (1 - r);
    float ring = r < 0.42f ? 0.55f * (1 - r / 0.42f) : 0;
    return clampf(ring + rays * 0.8f, 0, 1);
}

static float pFog(int x, int y) {
    float r = radial(x, y);
    float v = (1 - r) * (0.55f + fbm(x, y, 151) * 0.9f);
    return clampf(v, 0, 1);
}

static float pWeb(int x, int y) {
    /* A corner web: threads from the corner and rings across them. */
    float dx = x, dy = y, r = sqrtf(dx * dx + dy * dy), a = atan2f(dy, dx);
    float spoke = fabsf(sinf(a * 7)) < 0.06f ? 1 : 0;
    float ringV = fabsf(sinf(r * 0.55f)) < 0.08f ? 0.8f : 0;
    float v = (spoke + ringV) * clampf(1 - r / 64, 0, 1);
    return clampf(v, 0, 1);
}

static const Pattern PATTERNS[TEXTURES] = {
    pPlain, pAsphalt, pPave, pBrick, pPlaster, pWindow, pDoor, pStone, pFlags, pWood,
    pMetal, pSkin, pCloth, pBoards, pShutter,
    pGlow, pSplat, pHole, pFog, pWeb,
};

/* Metres of surface each repeat covers. */
static const float METRES[TEXTURES] = {
    1, 2.2f, 1.6f, 1.3f, 2.6f, 1, 1, 2.4f, 1.8f, 1.2f,
    1.0f, 0.6f, 0.7f, 1, 1,
    1, 1, 1, 1, 1,
};

/* Texel (x, y) of a w-wide I8 picture: in tiles of 8 × 4. */
static int at(int x, int y, int w) { return ((y / 4) * (w / 8) + x / 8) * 32 + (y % 4) * 8 + (x % 8); }

static void make(int t) {
    int total = 0;
    for (int l = 0, s = N; l < LEVELS; l++, s /= 2) total += s * s;
    u8 *d = memalign(32, total);
    float *full = malloc(sizeof(float) * N * N);
    for (int y = 0; y < N; y++)
        for (int x = 0; x < N; x++) full[y * N + x] = clampf(PATTERNS[t](x, y), 0, 1);
    /* Each level the one before at half the size. */
    float *lv = full;
    int off = 0;
    for (int l = 0, s = N; l < LEVELS; l++, s /= 2) {
        for (int y = 0; y < s; y++)
            for (int x = 0; x < s; x++) d[off + at(x, y, s)] = (u8)(lv[y * s + x] * 255 + 0.5f);
        off += s * s;
        if (l + 1 < LEVELS) {
            int h = s / 2;
            float *next = malloc(sizeof(float) * h * h);
            for (int y = 0; y < h; y++)
                for (int x = 0; x < h; x++)
                    next[y * h + x] = (lv[(2 * y) * s + 2 * x] + lv[(2 * y) * s + 2 * x + 1] + lv[(2 * y + 1) * s + 2 * x] + lv[(2 * y + 1) * s + 2 * x + 1]) / 4;
            if (lv != full) free(lv);
            lv = next;
        }
    }
    if (lv != full) free(lv);
    free(full);
    DCFlushRange(d, total);
    data[t] = d;
    int soft = t >= T_GLOW;
    GX_InitTexObj(&obj[t], d, N, N, GX_TF_I8, soft ? GX_CLAMP : GX_REPEAT, soft ? GX_CLAMP : GX_REPEAT, GX_TRUE);
    GX_InitTexObjLOD(&obj[t], GX_LIN_MIP_LIN, GX_LINEAR, 0, LEVELS - 1, 0, GX_FALSE, GX_FALSE, GX_ANISO_1);
}

void texInit(void) {
    (void)seed;
    for (int t = 0; t < TEXTURES; t++) make(t);
}

void texUse(int t) {
    if (t < 0 || t >= TEXTURES) t = T_PLAIN;
    GX_LoadTexObj(&obj[t], GX_TEXMAP0);
    current = t;
}

float texMetres(int t) { return t >= 0 && t < TEXTURES ? METRES[t] : 1; }
