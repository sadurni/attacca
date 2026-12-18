/*
 * Attacca World on the TV: the computer (or the phone) works the world out and sends what the Wii's
 * graphics need (TvWorld.kt in Attacca's core says how): each piece of land and each figure's part
 * once, then for each frame the camera, the light, the sky and where each part is. The Wii keeps
 * the pieces and parts and draws them in 3D: the land in its own (already lit) colours, the figures
 * lit by the sun and the sky, all in the haze; the sky behind as a gradient with its sun.
 *
 * It comes over a TCP connection (port 4792) to the one that sends what plays, opened while the
 * World shows. This side says it reads version 2: the land and figures come deflated, a little with
 * each frame (in slices when large), and the frames, smaller, a little apart; they are kept a moment
 * and the World is drawn between the two around a time a little behind the newest, so that it moves
 * smoothly whatever the network does. The land and figures are drawn from display lists made once.
 *
 * The same connection brings Art-tacca's painting, as a picture in pieces (art.c), while it shows:
 * the line the Wii says ("ATVW <world width> <height> 2 <what shows: W, A or WA> <picture width>
 * <height>") is said again whenever what shows, or where, changes.
 *
 * Attacca'em'up links this in to play in the World ("WH"): its state comes after each frame
 * (worldHunt), its shots go back on the same connection (worldSay).
 */
#include "atv.h"
#include "inflate.h"
#include <network.h>
#include <ogc/lwp.h>
#include <ogc/mutex.h>
#include <ogc/lwp_watchdog.h>
#include <malloc.h>
#include <math.h>
#include <string.h>
#include <stdio.h>
#include <unistd.h>

#define WORLD_PORT 4792
#define MESHES 1024

enum { LAND = 1, FIGURE = 2, DROP = 3, FRAME = 4, PACKED = 5, SLICE = 6, FRAME2 = 7, ART = 8, SKY = 10, HUNT = 11, SWELL = 12 };

/* How far behind the newest frame the World is drawn (ms), and how many frames are kept. */
#define BEHIND_MS 120
#define KEPT 8

typedef struct {
    u32 id;
    int kind;          /* LAND or FIGURE */
    int points;        /* points (land) or corners (figure) */
    s16 *pos;          /* x, y, z each */
    u8 *colour;        /* r, g, b, a each */
    s8 *normal;        /* x, y, z each (figures) */
    u16 *index;        /* land: triangles' points; figure: lit corners then glowing ones (until made into lists) */
    int indices;       /* land: all; figure: lit ones */
    int glowing;       /* figure: glowing corners after the lit ones */
    float z0;          /* land: z of its start */
    float xFrom, xTo, zFrom, zTo;  /* land: the box its points span */
    s16 *baseY;        /* land: its heights as they came, while the beat lifts it (else NULL) */
    u8 *baseColour;    /* land: its colours as they came (the ring's front shines a little) */
    u16 *cellPoint;    /* land: its points by cells of CELL × CELL units (for the rings), */
    u16 *cellStart;    /*   where each cell's start in cellPoint (cells + 1), */
    u8 *cellLifted;    /*   and whether each was drawn lifted */
    int cellsX, cellsZ;
    int lifted;        /* land: drawn lifted last time */
    float reach;       /* figure: its size */
    u8 *list[2];       /* display lists: the land, or a figure's lit and glowing triangles */
    u32 listSize[2];
} WorldMesh;

/* A part placed in a frame: its mesh, how opaque, its place (3 × 4, by rows). */
typedef struct { u32 id; float alpha; float place[12]; } Placed;

/* A frame, read: when it was made (the sender's ms, or when it came), when it came, the camera, light
   and sky (36 numbers: see worldPaint), the land pieces and the parts. */
typedef struct {
    double t;
    u64 came;
    float f[36];
    int pieces;
    u32 *pieceId;
    int parts;
    Placed *part;
} Frame;

/* The rings a strong beat sends over the land (SWELL): where each started, when (the sender's ms), how strong. */
#define RINGS 4
static float ringX[RINGS], ringZ[RINGS], ringS[RINGS];
static double ringT[RINGS];

static WorldMesh *meshes[MESHES];
static WorldMesh *dropped[MESHES];
static int droppedCount = 0;
static mutex_t worldLock;
static Frame *kept[KEPT];
static int keptCount = 0;
/* How much later than the sender's clock frames come here, the least lately. */
static double clockGap = 0;
static int clockKnown = 0;
static volatile int wanted = 0;      /* the World shows: keep the connection */
static volatile s32 conn = -1;
static volatile u32 worldIp = 0;
/* What this side says it wants (the line), and whether it changed since it was said. */
static char wantLine[64] = "";
static volatile int lineChanged = 0;
/* Letters added to what shows ("H": the game in the World), and lines to say on the connection. */
static char alsoWant[8] = "";
static char sayQueue[8][64];
static volatile int sayCount = 0;
/* The moment shown last (the sender's ms), for the game's shots. */
static double shownAt = -1;
static mutex_t lineLock;
static lwp_t worldThread;
/* For the figures on the screen: what came and what was drawn lately. */
static volatile u32 bytesIn = 0, framesIn = 0;
static u32 drawnCount = 0, shownBytes = 0, shownFrames = 0, shownDrawn = 0;
static u64 countFrom = 0;
static float drawMs = 0;
static int slow = 0;

extern float W;

static u32 be32(const u8 *p) { return ((u32)p[0] << 24) | ((u32)p[1] << 16) | ((u32)p[2] << 8) | p[3]; }
static u16 be16(const u8 *p) { return (u16)(((u16)p[0] << 8) | p[1]); }
static float bef(const u8 *p) { u32 v = be32(p); float f; memcpy(&f, &v, 4); return f; }

static int slotOf(u32 id) { return (int)(id * 2654435761u >> 22) & (MESHES - 1); }

static WorldMesh *find(u32 id) {
    for (int i = 0, s = slotOf(id); i < MESHES; i++, s = (s + 1) & (MESHES - 1)) {
        if (!meshes[s]) return NULL;
        if (meshes[s]->id == id) return meshes[s];
    }
    return NULL;
}

/* (Only with the lock held.) */
static void put(WorldMesh *m) {
    for (int i = 0, s = slotOf(m->id); i < MESHES; i++, s = (s + 1) & (MESHES - 1)) {
        if (!meshes[s] || meshes[s]->id == m->id) {
            if (meshes[s] && droppedCount < MESHES) dropped[droppedCount++] = meshes[s];
            meshes[s] = m;
            return;
        }
    }
    if (droppedCount < MESHES) dropped[droppedCount++] = m;
}

/* Taken out of the table (open addressing: the ones after it put back in place). */
static void removeId(u32 id) {
    int s = slotOf(id), i;
    for (i = 0; i < MESHES && meshes[s] && meshes[s]->id != id; i++) s = (s + 1) & (MESHES - 1);
    if (i == MESHES || !meshes[s]) return;
    if (droppedCount < MESHES) dropped[droppedCount++] = meshes[s];
    meshes[s] = NULL;
    for (int t = (s + 1) & (MESHES - 1); meshes[t]; t = (t + 1) & (MESHES - 1)) {
        WorldMesh *m = meshes[t];
        meshes[t] = NULL;
        for (int u = slotOf(m->id);; u = (u + 1) & (MESHES - 1)) if (!meshes[u]) { meshes[u] = m; break; }
    }
}

static void freeMesh(WorldMesh *m) {
    free(m->pos); free(m->colour); free(m->normal); free(m->index); free(m->list[0]); free(m->list[1]); free(m->baseY); free(m->baseColour); free(m->cellPoint); free(m->cellStart); free(m->cellLifted); free(m);
}

static void freeFrame(Frame *f) {
    if (!f) return;
    free(f->pieceId); free(f->part); free(f);
}

static void *grab(size_t n) { void *p = memalign(32, (n + 31) & ~31); return p; }

/* A display list of [n] indexed corners (whole triangles), each corner's number [attrs] times (its
   position, normal, colour…), in vertex format [format]. */
static u8 *listOf(const u16 *index, int n, int attrs, int format, u32 *size) {
    n -= n % 3;
    *size = 0;
    if (n <= 0) return NULL;
    const int most = 65535;   /* corners in one draw (a multiple of 3) */
    int draws = (n + most - 1) / most;
    u32 bytes = draws * 3 + (u32)n * attrs * 2;
    u32 padded = (bytes + 31) & ~31;
    u8 *l = memalign(32, padded);
    if (!l) return NULL;
    u8 *p = l;
    for (int at = 0; at < n; at += most) {
        int c = n - at > most ? most : n - at;
        *p++ = GX_TRIANGLES | (format & 7);
        *p++ = (u8)(c >> 8);
        *p++ = (u8)c;
        for (int i = at; i < at + c; i++) {
            u16 v = index[i];
            for (int a = 0; a < attrs; a++) { *p++ = (u8)(v >> 8); *p++ = (u8)v; }
        }
    }
    memset(p, 0, l + padded - p);   /* (no-ops to the end) */
    DCFlushRange(l, padded);
    *size = padded;
    return l;
}

static WorldMesh *landOf(const u8 *p, const u8 *end) {
    if (p + 10 > end) return NULL;
    WorldMesh *m = calloc(1, sizeof *m);
    m->id = be32(p); m->kind = LAND; m->z0 = bef(p + 4);
    int n = be16(p + 8);
    p += 10;
    if (p + n * 10 + 2 > end) { free(m); return NULL; }
    m->points = n;
    m->pos = grab(n * 6); m->colour = grab(n * 4);
    for (int i = 0; i < n; i++, p += 10) {
        m->pos[i * 3] = (s16)be16(p); m->pos[i * 3 + 1] = (s16)be16(p + 2); m->pos[i * 3 + 2] = (s16)be16(p + 4);
        m->colour[i * 4] = p[6]; m->colour[i * 4 + 1] = p[7]; m->colour[i * 4 + 2] = p[8]; m->colour[i * 4 + 3] = 255;
    }
    m->zFrom = m->zTo = m->z0;
    for (int i = 0; i < n; i++) {
        float x = m->pos[i * 3] * 0.01f, z = m->z0 + m->pos[i * 3 + 2] * 0.01f;
        if (i == 0 || x < m->xFrom) m->xFrom = x;
        if (i == 0 || x > m->xTo) m->xTo = x;
        if (i == 0 || z < m->zFrom) m->zFrom = z;
        if (i == 0 || z > m->zTo) m->zTo = z;
    }
    int t = be16(p);
    p += 2;
    if (p + t * 6 > end) t = (end - p) / 6;
    m->indices = t * 3;
    m->index = grab(m->indices * 2);
    for (int i = 0; i < m->indices; i++) { u16 v = be16(p + i * 2); m->index[i] = v < n ? v : 0; }
    DCFlushRange(m->pos, n * 6);
    DCFlushRange(m->colour, n * 4);
    m->list[0] = listOf(m->index, m->indices, 2, GX_VTXFMT2, &m->listSize[0]);
    if (m->list[0]) { free(m->index); m->index = NULL; }
    return m;
}

static WorldMesh *figureOf(const u8 *p, const u8 *end) {
    if (p + 12 > end) return NULL;
    WorldMesh *m = calloc(1, sizeof *m);
    m->id = be32(p); m->kind = FIGURE; m->reach = bef(p + 4);
    int n = (int)be32(p + 8);
    p += 12;
    if (n > 65535 * 3 || p + n * 14 > end) { free(m); return NULL; }
    if (n > 65535) n = 65535 / 3 * 3;
    m->points = n;
    m->pos = grab(n * 6); m->colour = grab(n * 4); m->normal = grab(n * 3);
    m->index = grab(n * 2);
    int lit = 0, glow = 0;
    /* Lit triangles first, glowing ones after (each drawn its own way). */
    for (int i = 0; i < n; i++) if (!p[i * 14 + 9]) lit++;
    for (int i = 0; i < n; i++, p += 14) {
        m->pos[i * 3] = (s16)be16(p); m->pos[i * 3 + 1] = (s16)be16(p + 2); m->pos[i * 3 + 2] = (s16)be16(p + 4);
        m->colour[i * 4] = p[6]; m->colour[i * 4 + 1] = p[7]; m->colour[i * 4 + 2] = p[8]; m->colour[i * 4 + 3] = 255;
        /* (The Wii's normals have 6 fraction bits: half of what came.) */
        m->normal[i * 3] = ((s8)p[10]) / 2; m->normal[i * 3 + 1] = ((s8)p[11]) / 2; m->normal[i * 3 + 2] = ((s8)p[12]) / 2;
        if (p[9]) m->index[lit + glow++] = i; else m->index[i - glow] = i;
    }
    m->indices = lit;
    m->glowing = glow;
    DCFlushRange(m->pos, n * 6);
    DCFlushRange(m->colour, n * 4);
    DCFlushRange(m->normal, n * 3);
    m->list[0] = listOf(m->index, lit, 3, GX_VTXFMT3, &m->listSize[0]);
    m->list[1] = listOf(m->index + lit, glow, 3, GX_VTXFMT3, &m->listSize[1]);
    if ((m->list[0] || lit < 3) && (m->list[1] || glow < 3)) { free(m->index); m->index = NULL; }
    return m;
}

static int readAll(s32 s, u8 *buf, int n) {
    int got = 0;
    while (got < n) {
        s32 r = net_recv(s, buf + got, n - got, 0);
        if (r <= 0) return 0;
        got += r;
    }
    return 1;
}

/* A frame read (version 1: as floats; version 2: smaller, see TvWorld.kt), or NULL. */
static Frame *readFrame(const u8 *msg, int length) {
    int v2 = msg[0] == FRAME2;
    const u8 *p = msg + 1, *end = msg + length;
    Frame *f = calloc(1, sizeof *f);
    if (!f) return NULL;
    f->came = nowMs();
    f->t = (double)f->came;
    if (v2) {
        if (p + 4 > end) goto bad;
        f->t = (double)be32(p);
        p += 4;
    }
    if (p + 36 * 4 + 2 > end) goto bad;
    for (int i = 0; i < 36; i++) f->f[i] = bef(p + i * 4);
    p += 36 * 4;
    int pieces = be16(p);
    p += 2;
    if (p + pieces * 8 + 2 > end) goto bad;
    f->pieceId = malloc(sizeof(u32) * (pieces + 1));
    if (!f->pieceId) goto bad;
    for (int i = 0; i < pieces; i++, p += 8) f->pieceId[i] = be32(p);
    f->pieces = pieces;
    int parts = be16(p);
    p += 2;
    float most = 1;
    if (v2) {
        if (p + 4 > end) goto bad;
        most = bef(p) / 32767.0f;
        p += 4;
    }
    int each = v2 ? 29 : 56;
    if (p + parts * each > end) parts = (end - p) / each;
    f->part = malloc(sizeof(Placed) * (parts + 1));
    if (!f->part) goto bad;
    for (int i = 0; i < parts; i++, p += each) {
        Placed *q = &f->part[i];
        q->id = be32(p);
        if (v2) {
            q->alpha = p[4] / 255.0f;
            for (int r = 0; r < 3; r++) {
                for (int c = 0; c < 3; c++) q->place[r * 4 + c] = (s16)be16(p + 5 + (r * 3 + c) * 2) * most;
                q->place[r * 4 + 3] = f->f[r] + (s16)be16(p + 23 + r * 2) / 100.0f;
            }
        } else {
            q->alpha = bef(p + 4);
            for (int k = 0; k < 12; k++) q->place[k] = bef(p + 8 + k * 4);
        }
    }
    f->parts = parts;
    return f;
bad:
    freeFrame(f);
    return NULL;
}

/* (Only with the lock held.) A frame kept, in the order they were made. */
static void keep(Frame *f) {
    if (keptCount > 0 && f->t < kept[keptCount - 1]->t) {
        /* The sender started again: its clock too. */
        for (int i = 0; i < keptCount; i++) freeFrame(kept[i]);
        keptCount = 0;
        clockKnown = 0;
    }
    if (keptCount == KEPT) {
        freeFrame(kept[0]);
        memmove(kept, kept + 1, sizeof(Frame *) * (KEPT - 1));
        keptCount--;
    }
    kept[keptCount++] = f;
    double gap = (double)f->came - f->t;
    if (!clockKnown || gap < clockGap) { clockGap = gap; clockKnown = 1; }
    else clockGap += (gap - clockGap) * 0.01;
    framesIn++;
}

/* A large message coming in slices (one after the other), put together. */
static u8 *joined = NULL;
static int joinedLength = 0;

/* The sky's weather and the festive days' (from SKY): rain, snow, the star (screen fractions, -1 none), the new year's show. */
static volatile float skyRain = 0, skySnow = 0, skyStarX = -1, skyStarY = -1;
static volatile int skyShow = 0, skyFestive = 0;
static volatile u64 skyCame = 0;

static Rgba rgbaf(float r, float g, float b, float a);
static u32 hashU(u32 x) { x ^= x >> 16; x *= 0x7feb352d; x ^= x >> 15; x *= 0x846ca68b; x ^= x >> 16; return x; }
static float hashF(u32 x) { return (hashU(x) & 0xFFFFFF) / 16777216.0f; }

static void quad(float cx, float cy, float r, Rgba c) {
    vtx(cx - r, cy - r, c); vtx(cx + r, cy - r, c); vtx(cx + r, cy + r, c); vtx(cx - r, cy + r, c);
}

static void glowAt(float cx, float cy, float r, Rgba c) {
    Rgba clear = c; clear.a = 0;
    const int n = 20;
    GX_Begin(GX_TRIANGLEFAN, GX_VTXFMT0, n + 2);
    vtx(cx, cy, c);
    for (int i = 0; i <= n; i++) { float t = i * 2 * M_PI / n; vtx(cx + cosf(t) * r, cy + sinf(t) * r, clear); }
    GX_End();
}

/* The Three Kings' star: a glow, four long rays and four short ones, twinkling. */
static void kingsStar(Box b, float t) {
    if (skyStarX < 0 || nowMs() - skyCame > 2000) return;
    float cx = b.x + skyStarX * b.w, cy = b.y + skyStarY * b.h, s = b.h * (0.9f + 0.1f * sinf(t * 3));
    Rgba warm = rgbaf(1.0f, 0.95f, 0.75f, 0.55f), white = rgbaf(1, 1, 0.95f, 1);
    glowAt(cx, cy, s * 0.07f, warm);
    for (int k = 0; k < 8; k++) {
        float a = k * M_PI / 4, len = s * (k & 1 ? 0.035f : 0.09f), w = s * 0.004f;
        float dx = cosf(a), dy = sinf(a);
        Rgba tip = white; tip.a = 0;
        GX_Begin(GX_TRIANGLES, GX_VTXFMT0, 6);
        vtx(cx - dy * w, cy + dx * w, white); vtx(cx + dx * len, cy + dy * len, tip); vtx(cx + dy * w, cy - dx * w, white);
        vtx(cx - dy * w, cy + dx * w, white); vtx(cx - dx * len, cy - dy * len, tip); vtx(cx + dy * w, cy - dx * w, white);
        GX_End();
    }
    glowAt(cx, cy, s * 0.012f, white);
}

/* The new year's fireworks: a rocket climbs, bursts into sparks that fall and fade, one after another. */
static void fireworks(Box b, float t) {
    if (!skyShow || nowMs() - skyCame > 2000) return;
    static const float hue[6][3] = { {1, 0.35f, 0.3f}, {1, 0.85f, 0.3f}, {0.4f, 0.8f, 1}, {0.6f, 1, 0.5f}, {1, 0.5f, 0.95f}, {1, 1, 1} };
    const float every = 0.55f, life = 2.0f;
    int last = (int)(t / every);
    for (int n = last - 3; n <= last; n++) {
        float age = t - n * every;
        if (n < 0 || age < 0 || age > life) continue;
        float bx = b.x + b.w * (0.12f + 0.76f * hashF(n * 7 + 1)), by = b.y + b.h * (0.08f + 0.2f * hashF(n * 7 + 2));
        const float *c = hue[hashU(n * 7 + 3) % 6];
        if (age < 0.4f) {
            float k = age / 0.4f, y = b.y + b.h * 0.6f + (by - b.y - b.h * 0.6f) * (1 - (1 - k) * (1 - k));
            GX_Begin(GX_QUADS, GX_VTXFMT0, 4);
            quad(bx, y, 1.5f, rgbaf(1, 0.9f, 0.7f, 1));
            GX_End();
            continue;
        }
        float k = (age - 0.4f) / (life - 0.4f), fade = 1 - k;
        if (k < 0.15f) glowAt(bx, by, b.h * 0.12f * (1 - k / 0.15f), rgbaf(c[0], c[1], c[2], 0.5f));
        int sparks = 34;
        float reach = b.h * (0.1f + 0.06f * hashF(n * 7 + 4));
        GX_Begin(GX_QUADS, GX_VTXFMT0, sparks * 4 * 2);
        for (int i = 0; i < sparks; i++) {
            float a = i * 2 * M_PI / sparks + hashF(n * 97 + i) * 0.2f, sp = 0.75f + 0.25f * hashF(n * 31 + i);
            float d = reach * sp * (1 - (1 - k) * (1 - k) * (1 - k));
            float x = bx + cosf(a) * d, y = by + sinf(a) * d + b.h * 0.08f * k * k;
            float tw = 0.6f + 0.4f * hashF(n * 13 + i + (int)(t * 20));
            quad(x, y, 2.0f, rgbaf(c[0], c[1], c[2], fade * tw));
            float d2 = d * 0.8f, x2 = bx + cosf(a) * d2, y2 = by + sinf(a) * d2 + b.h * 0.07f * k * k;
            quad(x2, y2, 1.3f, rgbaf(c[0], c[1], c[2], fade * 0.6f));
        }
        GX_End();
    }
}

/* Snow and rain over the world, falling as the eye goes (nearer flakes bigger and quicker). */
static void weather(Box b, float t) {
    if (nowMs() - skyCame > 2000) return;
    int flakes = (int)(skySnow * 220), drops = (int)(skyRain * 160);
    if (flakes > 0) {
        GX_Begin(GX_QUADS, GX_VTXFMT0, flakes * 4);
        for (int i = 0; i < flakes; i++) {
            float near = hashF(i * 5 + 1), speed = 0.05f + 0.12f * near;
            float y = fmodf(hashF(i * 5 + 2) + t * speed, 1.0f);
            float x = fmodf(hashF(i * 5 + 3) + 0.02f * sinf(t * (0.6f + near) + i) + 1.0f, 1.0f);
            quad(b.x + x * b.w, b.y + y * b.h, 0.7f + 1.8f * near, rgbaf(1, 1, 1, 0.55f + 0.4f * near));
        }
        GX_End();
    }
    if (drops > 0) {
        GX_Begin(GX_QUADS, GX_VTXFMT0, drops * 4);
        for (int i = 0; i < drops; i++) {
            float near = hashF(i * 3 + 11), speed = 0.9f + 0.8f * near, len = b.h * (0.025f + 0.04f * near);
            float y = b.y + fmodf(hashF(i * 3 + 12) + t * speed, 1.0f) * b.h, x = b.x + hashF(i * 3 + 13) * b.w;
            Rgba c = rgbaf(0.75f, 0.8f, 0.9f, 0.3f + 0.3f * near), c0 = c; c0.a = 0;
            vtx(x, y - len, c0); vtx(x + 0.8f, y - len, c0); vtx(x + 0.8f - len * 0.12f, y, c); vtx(x - len * 0.12f, y, c);
        }
        GX_End();
    }
}

/* The game in the World's state after each frame (Attacca'em'up, when it is linked in). */
void worldHunt(const u8 *p, int length) __attribute__((weak));

static void handle(u8 *msg, int length) {
    int type = msg[0];
    const u8 *p = msg + 1, *end = msg + length;
    if (type == PACKED && length > 5) {
        int whole = (int)be32(p);
        if (whole <= 0 || whole > 16 * 1024 * 1024) return;
        u8 *out = malloc(whole);
        if (!out) return;
        if (inflateRaw(p + 4, length - 5, out, whole) == whole) handle(out, whole);
        free(out);
    } else if (type == SLICE && length > 9) {
        int whole = (int)be32(p), at = (int)be32(p + 4), n = length - 9;
        if (whole <= 0 || whole > 16 * 1024 * 1024 || at < 0 || at + n > whole) return;
        if (at == 0) {
            free(joined);
            joined = malloc(whole);
            joinedLength = whole;
        }
        if (!joined || joinedLength != whole) return;
        memcpy(joined + at, p + 8, n);
        if (at + n == whole) {
            u8 *done = joined;
            joined = NULL;
            handle(done, whole);
            free(done);
        }
    } else if (type == FRAME || type == FRAME2) {
        Frame *f = readFrame(msg, length);
        if (!f) return;
        LWP_MutexLock(worldLock);
        keep(f);
        LWP_MutexUnlock(worldLock);
    } else if (type == LAND || type == FIGURE) {
        WorldMesh *m = type == LAND ? landOf(p, end) : figureOf(p, end);
        if (!m) return;
        LWP_MutexLock(worldLock);
        put(m);
        LWP_MutexUnlock(worldLock);
    } else if (type == SKY && length >= 19) {
        skyRain = bef(p); skySnow = bef(p + 4);
        skyStarX = bef(p + 8); skyStarY = bef(p + 12);
        skyShow = p[16]; skyFestive = p[17];
        skyCame = nowMs();
    } else if (type == SWELL && length >= 13 + 16 * RINGS) {
        LWP_MutexLock(worldLock);
        for (int k = 0; k < RINGS; k++) {
            const u8 *q = p + 12 + k * 16;
            ringX[k] = bef(q); ringZ[k] = bef(q + 4); ringT[k] = (double)be32(q + 8); ringS[k] = bef(q + 12);
        }
        LWP_MutexUnlock(worldLock);
    } else if (type == HUNT) {
        if (worldHunt) worldHunt(p, (int)(end - p));
    } else if (type == ART) {
        artPieces(p, end);
    } else if (type == DROP && length >= 5) {
        LWP_MutexLock(worldLock);
        removeId(be32(p));
        LWP_MutexUnlock(worldLock);
    }
}

static void forgetAll(void) {
    LWP_MutexLock(worldLock);
    for (int i = 0; i < MESHES; i++) if (meshes[i]) { if (droppedCount < MESHES) dropped[droppedCount++] = meshes[i]; meshes[i] = NULL; }
    for (int i = 0; i < keptCount; i++) freeFrame(kept[i]);
    keptCount = 0;
    clockKnown = 0;
    LWP_MutexUnlock(worldLock);
    free(joined);
    joined = NULL;
    artForget();
}

/* The line saying what this side wants, sent when it changed. */
static void sayWhatShows(s32 s) {
    char line[64];
    LWP_MutexLock(lineLock);
    strcpy(line, wantLine);
    lineChanged = 0;
    LWP_MutexUnlock(lineLock);
    net_send(s, line, strlen(line), 0);
}

/* The lines waiting to be said (the game's shots), said now. */
static void sayWaiting(s32 s) {
    char lines[8][64];
    LWP_MutexLock(lineLock);
    int n = sayCount;
    memcpy(lines, sayQueue, sizeof lines);
    sayCount = 0;
    LWP_MutexUnlock(lineLock);
    for (int i = 0; i < n; i++) net_send(s, lines[i], strlen(lines[i]), 0);
}

void worldSay(const char *line) {
    LWP_MutexLock(lineLock);
    if (conn >= 0 && sayCount < 8) {
        snprintf(sayQueue[sayCount], 64, "%s\n", line);
        sayCount++;
    }
    LWP_MutexUnlock(lineLock);
}

void worldAlso(const char *letters) {
    LWP_MutexLock(lineLock);
    snprintf(alsoWant, sizeof alsoWant, "%s", letters);
    LWP_MutexUnlock(lineLock);
}

double worldShownAt(void) { return shownAt; }

/* While the World shows: connected to the sender, reading what comes. */
static void *worldLoop(void *arg) {
    static u8 head[4];
    u8 *buf = NULL;
    int room = 0;
    for (;;) {
        if (!wanted || !worldIp) { usleep(200 * 1000); continue; }
        s32 s = net_socket(AF_INET, SOCK_STREAM, IPPROTO_IP);
        if (s < 0) { usleep(1000 * 1000); continue; }
        struct sockaddr_in to;
        memset(&to, 0, sizeof to);
        to.sin_len = 8;
        to.sin_family = AF_INET;
        to.sin_port = htons(WORLD_PORT);
        to.sin_addr.s_addr = worldIp;
        if (net_connect(s, (struct sockaddr *)&to, 8) < 0) {
            net_close(s);
            usleep(1500 * 1000);
            continue;
        }
        forgetAll();
        conn = s;
        sayWhatShows(s);
        while (wanted) {
            if (lineChanged) sayWhatShows(s);
            if (sayCount) sayWaiting(s);
            if (!readAll(s, head, 4)) break;
            int n = (int)be32(head);
            if (n <= 0 || n > 8 * 1024 * 1024) break;
            if (n > room) {
                free(buf);
                room = n + 4096;
                buf = malloc(room);
                if (!buf) { room = 0; break; }
            }
            if (!readAll(s, buf, n)) break;
            bytesIn += n + 4;
            handle(buf, n);
        }
        conn = -1;
        net_close(s);
        forgetAll();
    }
    return NULL;
}

void worldInit(void) {
    LWP_MutexInit(&worldLock, false);
    LWP_MutexInit(&lineLock, false);
    artInit();
    LWP_CreateThread(&worldThread, worldLoop, NULL, NULL, 64 * 1024, 40);
}

void worldWant(int world, int art, u32 ip, Box worldBox, int artW, int artH) {
    int on = world || art;
    char line[64];
    int ww = (int)(worldBox.w + 0.5f), wh = (int)(worldBox.h + 0.5f);
    if (!world) { ww = (int)(W + 0.5f); wh = 480; }
    LWP_MutexLock(lineLock);
    /* (S: this side lifts its land with the beat's rings, SWELL.) */
    snprintf(line, sizeof line, "ATVW %d %d 2 %s%s%s %d %d\n", ww, wh, world && art ? "WA" : world ? "W" : "A", world ? alsoWant : "", world ? "S" : "", art ? artW : 0, art ? artH : 0);
    if (strcmp(line, wantLine) != 0) {
        strcpy(wantLine, line);
        lineChanged = 1;
    }
    LWP_MutexUnlock(lineLock);
    worldIp = ip;
    wanted = on;
    if (!on && conn >= 0) net_shutdown(conn, 2);
}

int worldSlow(void) { return slow; }

void worldStats(char *out, int size) {
    snprintf(out, size, "%u fps  %.1f ms  in %u/s  %u KB/s", shownDrawn, drawMs, shownFrames, shownBytes / 1024);
}

/* ---------- Drawing ---------- */

static Rgba rgbaf(float r, float g, float b, float a) {
    Rgba c = { (u8)(fminf(fmaxf(r, 0), 1) * 255), (u8)(fminf(fmaxf(g, 0), 1) * 255), (u8)(fminf(fmaxf(b, 0), 1) * 255), (u8)(fminf(fmaxf(a, 0), 1) * 255) };
    return c;
}

static GXColor gx(Rgba c) { GXColor g = { c.r, c.g, c.b, c.a }; return g; }

/* The TEV: what the light gives (the raster colour) times the frame's brightness, its alpha the part's. */
static void shading(Rgba brightness) {
    GX_SetNumTevStages(1);
    GX_SetNumTexGens(0);
    GX_SetTevOrder(GX_TEVSTAGE0, GX_TEXCOORDNULL, GX_TEXMAP_NULL, GX_COLOR0A0);
    GX_SetTevKColor(GX_KCOLOR0, gx(brightness));
    GX_SetTevKColorSel(GX_TEVSTAGE0, GX_TEV_KCSEL_K0);
    GX_SetTevKAlphaSel(GX_TEVSTAGE0, GX_TEV_KASEL_K0_A);
    GX_SetTevColorIn(GX_TEVSTAGE0, GX_CC_ZERO, GX_CC_RASC, GX_CC_KONST, GX_CC_ZERO);
    GX_SetTevColorOp(GX_TEVSTAGE0, GX_TEV_ADD, GX_TB_ZERO, GX_CS_SCALE_1, GX_TRUE, GX_TEVPREV);
    GX_SetTevAlphaIn(GX_TEVSTAGE0, GX_CA_ZERO, GX_CA_ZERO, GX_CA_ZERO, GX_CA_KONST);
    GX_SetTevAlphaOp(GX_TEVSTAGE0, GX_TEV_ADD, GX_TB_ZERO, GX_CS_SCALE_1, GX_TRUE, GX_TEVPREV);
}

static void drawLand(WorldMesh *m, Mtx view, float dz) {
    Mtx model, mv;
    guMtxScale(model, 0.01f, 0.01f, 0.01f);
    guMtxTransApply(model, model, 0, 0, m->z0 + dz);
    guMtxConcat(view, model, mv);
    GX_LoadPosMtxImm(mv, GX_PNMTX0);
    GX_SetArray(GX_VA_POS, m->pos, 6);
    GX_SetArray(GX_VA_CLR0, m->colour, 4);
    /* (Another mesh's points may be in the graphics' cache.) */
    GX_InvVtxCache();
    if (m->list[0]) { GX_CallDispList(m->list[0], m->listSize[0]); return; }
    if (!m->index) return;
    for (int at = 0; at < m->indices; at += 65535) {
        int n = m->indices - at > 65535 ? 65535 : m->indices - at;
        GX_Begin(GX_TRIANGLES, GX_VTXFMT2, n);
        for (int i = at; i < at + n; i++) {
            u16 v = m->index[i];
            GX_Position1x16(v);
            GX_Color1x16(v);
        }
        GX_End();
    }
}

static void drawFigure(WorldMesh *m, Mtx view, const float *place, int glowing) {
    Mtx model, mv, scaled;
    for (int r = 0; r < 3; r++) for (int c = 0; c < 4; c++) model[r][c] = place[r * 4 + c];
    guMtxConcat(view, model, mv);
    float k = m->reach / 32767.0f;
    guMtxScale(scaled, k, k, k);
    guMtxConcat(mv, scaled, scaled);
    GX_LoadPosMtxImm(scaled, GX_PNMTX0);
    /* Normals: turned as the part is (not shrunk with its points' scale). */
    GX_LoadNrmMtxImm(mv, GX_PNMTX0);
    GX_SetArray(GX_VA_POS, m->pos, 6);
    GX_SetArray(GX_VA_NRM, m->normal, 3);
    GX_SetArray(GX_VA_CLR0, m->colour, 4);
    GX_InvVtxCache();
    if (m->list[glowing ? 1 : 0]) { GX_CallDispList(m->list[glowing ? 1 : 0], m->listSize[glowing ? 1 : 0]); return; }
    if (!m->index) return;
    int from = glowing ? m->indices : 0, n = glowing ? m->glowing : m->indices;
    if (n < 3) return;
    n -= n % 3;
    if (n > 65535) n = 65535;
    GX_Begin(GX_TRIANGLES, GX_VTXFMT3, n);
    for (int i = from; i < from + n; i++) {
        u16 v = m->index[i];
        GX_Position1x16(v);
        GX_Normal1x16(v);
        GX_Color1x16(v);
    }
    GX_End();
}

static void sky(Box b, Rgba top, Rgba bottom, float sunX, float sunY, Rgba sun, float night) {
    const float horizon = b.y + b.h * 0.55f;
    float x0 = b.x, x1 = b.x + b.w, y0 = b.y, y1 = b.y + b.h;
    GX_Begin(GX_QUADS, GX_VTXFMT0, 8);
    vtx(x0, y0, top); vtx(x1, y0, top); vtx(x1, horizon, bottom); vtx(x0, horizon, bottom);
    vtx(x0, horizon, bottom); vtx(x1, horizon, bottom); vtx(x1, y1, bottom); vtx(x0, y1, bottom);
    GX_End();
    if (sunX < 0) return;
    float cx = b.x + sunX * b.w, cy = b.y + sunY * b.h, r = b.h * 0.06f;
    Rgba glow = sun; glow.a = 70;
    Rgba clear = sun; clear.a = 0;
    const int n = 36;
    GX_Begin(GX_TRIANGLEFAN, GX_VTXFMT0, n + 2);
    vtx(cx, cy, glow);
    for (int i = 0; i <= n; i++) { float t = i * 2 * M_PI / n; vtx(cx + cosf(t) * r * 2.4f, cy + sinf(t) * r * 2.4f, clear); }
    GX_End();
    Rgba disc = night > 0.5f ? rgbaf(0.92f, 0.94f, 1.0f, 1) : rgbaf(1.0f, 0.95f, 0.82f, 1);
    GX_Begin(GX_TRIANGLEFAN, GX_VTXFMT0, n + 2);
    vtx(cx, cy, disc);
    for (int i = 0; i <= n; i++) { float t = i * 2 * M_PI / n; vtx(cx + cosf(t) * r, cy + sinf(t) * r, disc); }
    GX_End();
}

/* The same part in the older frame [from] as part [j] of [to] (the same mesh, as many times before it). */
static const Placed *partner(const Frame *from, const Frame *to, int j) {
    u32 id = to->part[j].id;
    if (j < from->parts && from->part[j].id == id) {
        int same = 1;
        for (int i = 0; i < j && same; i++) if ((to->part[i].id == id) != (from->part[i].id == id)) same = 0;
        if (same) return &from->part[j];
    }
    int k = 0;
    for (int i = 0; i < j; i++) if (to->part[i].id == id) k++;
    for (int i = 0; i < from->parts; i++) if (from->part[i].id == id && k-- == 0) return &from->part[i];
    return NULL;
}

/* The figures on the screen, counted each second. */
static void count(u64 now) {
    drawnCount++;
    if (now - countFrom >= 1000) {
        float k = 1000.0f / (now - countFrom);
        shownDrawn = (u32)(drawnCount * k + 0.5f);
        shownFrames = (u32)(framesIn * k + 0.5f);
        shownBytes = (u32)(bytesIn * k);
        drawnCount = 0;
        framesIn = 0;
        bytesIn = 0;
        countFrom = now;
    }
}

/*
 * (Only with the lock held.) The beat lifting the land, as the computer's World draws it (Swell.kt in
 * Attacca's core): each ring a strong beat sends running out over it (22 units a second, fading in
 * about two seconds). Only the pieces a ring is crossing are worked out, and in them only the points
 * on its front (their heights kept as they came); a piece is put back once the rings have passed.
 * The graphics read the heights from memory, so the land's lists stay as they were made.
 */
/* The ring's height across its front (0 … 8 units from it, in eighths): exp(-front² / 6). */
static float frontLift[66];

/* A distance from its square, quickly (the processor's estimate and one step: no library call). */
static inline float quickRoot(float d2) {
    if (d2 <= 1e-6f) return 0;
    double y;
    __asm__("frsqrte %0,%1" : "=f"(y) : "f"((double)d2));
    float r = (float)y;
    r = r * (1.5f - 0.5f * d2 * r * r);
    return d2 * r;
}

#define CELL 8.0f

/* Whether a ring's front (8 units each side) crosses the box. */
static int crosses(float x0, float x1, float z0, float z1, float rx, float rz, float rr) {
    float cx = fminf(fmaxf(rx, x0), x1) - rx, cz = fminf(fmaxf(rz, z0), z1) - rz;
    float hi = rr + 8, lo = rr - 8;
    if (cx * cx + cz * cz > hi * hi) return 0;
    float fx = fmaxf(fabsf(rx - x0), fabsf(rx - x1)), fz = fmaxf(fabsf(rz - z0), fabsf(rz - z1));
    return lo <= 0 || fx * fx + fz * fz >= lo * lo;
}

/* (Once a piece is first reached.) Its heights and colours kept, and its points sorted by cells. */
static int swellReady(WorldMesh *m) {
    if (m->baseY) return 1;
    if (m->points <= 0) return 0;
    int cx = (int)ceilf((m->xTo - m->xFrom) / CELL) + 1, cz = (int)ceilf((m->zTo - m->zFrom) / CELL) + 1, cells = cx * cz;
    if (cells <= 0 || cells > 8192) return 0;
    m->baseY = malloc(m->points * sizeof(s16));
    m->baseColour = malloc(m->points * 4);
    m->cellPoint = malloc(m->points * sizeof(u16));
    m->cellStart = calloc(cells + 1, sizeof(u16));
    m->cellLifted = calloc(cells, 1);
    u16 *at = malloc(cells * sizeof(u16));
    if (!m->baseY || !m->baseColour || !m->cellPoint || !m->cellStart || !m->cellLifted || !at) {
        free(m->baseY); free(m->baseColour); free(m->cellPoint); free(m->cellStart); free(m->cellLifted); free(at);
        m->baseY = NULL; m->baseColour = NULL; m->cellPoint = NULL; m->cellStart = NULL; m->cellLifted = NULL;
        return 0;
    }
    m->cellsX = cx; m->cellsZ = cz;
    for (int j = 0; j < m->points; j++) m->baseY[j] = m->pos[j * 3 + 1];
    memcpy(m->baseColour, m->colour, m->points * 4);
    #define CELL_OF(j) ((int)((m->pos[(j) * 3] * 0.01f - m->xFrom) / CELL) + cx * (int)((m->pos[(j) * 3 + 2] * 0.01f + m->z0 - m->zFrom) / CELL))
    for (int j = 0; j < m->points; j++) m->cellStart[CELL_OF(j) + 1]++;
    for (int c = 0; c < cells; c++) m->cellStart[c + 1] += m->cellStart[c];
    for (int c = 0; c < cells; c++) at[c] = m->cellStart[c];
    for (int j = 0; j < m->points; j++) m->cellPoint[at[CELL_OF(j)]++] = j;
    #undef CELL_OF
    free(at);
    return 1;
}

static void swellLand(const Frame *shown, double at, const float *sun) {
    float rx[RINGS], rz[RINGS], rr[RINGS], rk[RINGS];
    int n = 0;
    if (frontLift[0] == 0) for (int i = 0; i < 66; i++) frontLift[i] = expf(-(i / 8.0f) * (i / 8.0f) / 6.0f);
    for (int k = 0; k < RINGS; k++) {
        if (ringS[k] <= 0) continue;
        float t = (float)((at - ringT[k]) / 1000.0);
        if (t < 0 || t >= 3) continue;
        float amp = ringS[k] * expf(-t * 1.4f) * 0.55f;
        if (amp < 0.03f) continue;
        rx[n] = ringX[k]; rz[n] = ringZ[k]; rr[n] = t * 22.0f; rk[n] = amp; n++;
    }
    /* While rings run, worked out every other picture (a ring moves under half a unit a picture),
       which halves its cost; putting the land back is done at once. */
    static int turn;
    if (n && (turn++ & 1)) return;
    /* The sun's light added on the front, as the computer's World does (up to 0.22 of it). */
    float shine[3] = { sun[0] * 0.22f * 255 / 0.55f, sun[1] * 0.22f * 255 / 0.55f, sun[2] * 0.22f * 255 / 0.55f };
    for (int i = 0; i < shown->pieces; i++) {
        WorldMesh *m = find(shown->pieceId[i]);
        if (!m || m->kind != LAND || !m->points) continue;
        int any = 0;
        for (int r = 0; r < n && !any; r++) any = crosses(m->xFrom, m->xTo, m->zFrom, m->zTo, rx[r], rz[r], rr[r]);
        if (!any && !m->lifted) continue;
        if (!swellReady(m)) continue;
        s16 *pos = m->pos;
        u8 *colour = m->colour;
        int changed = 0, lifted = 0;
        for (int c = 0; c < m->cellsX * m->cellsZ; c++) {
            int from = m->cellStart[c], to = m->cellStart[c + 1];
            if (from == to) continue;
            float x0 = m->xFrom + (c % m->cellsX) * CELL, z0 = m->zFrom + (c / m->cellsX) * CELL;
            int on[RINGS], ons = 0;
            for (int r = 0; r < n; r++) if (crosses(x0, x0 + CELL, z0, z0 + CELL, rx[r], rz[r], rr[r])) on[ons++] = r;
            if (!ons) {
                if (!m->cellLifted[c]) continue;
                /* The rings have passed: as it came. */
                for (int q = from; q < to; q++) {
                    int j = m->cellPoint[q];
                    pos[j * 3 + 1] = m->baseY[j];
                    colour[j * 4] = m->baseColour[j * 4]; colour[j * 4 + 1] = m->baseColour[j * 4 + 1]; colour[j * 4 + 2] = m->baseColour[j * 4 + 2];
                }
                m->cellLifted[c] = 0;
                changed = 1;
                continue;
            }
            for (int q = from; q < to; q++) {
                int j = m->cellPoint[q];
                float x = pos[j * 3] * 0.01f, z = m->z0 + pos[j * 3 + 2] * 0.01f, up = 0;
                for (int o = 0; o < ons; o++) {
                    int r = on[o];
                    float dx = x - rx[r], dz = z - rz[r], d2 = dx * dx + dz * dz;
                    float hi = rr[r] + 8, lo = rr[r] - 8;
                    if (d2 > hi * hi || (lo > 0 && d2 < lo * lo)) continue;
                    float front = fabsf(quickRoot(d2) - rr[r]);
                    if (front < 8) up += rk[r] * frontLift[(int)(front * 8 + 0.5f)];
                }
                int y = m->baseY[j] + (int)(up * 100.0f);
                pos[j * 3 + 1] = (s16)(y > 32767 ? 32767 : y);
                const u8 *c0 = m->baseColour + j * 4;
                u8 *cc = colour + j * 4;
                if (up > 0.0055f) {
                    float b = fminf(up, 0.55f);
                    for (int e = 0; e < 3; e++) { int v = c0[e] + (int)(shine[e] * b); cc[e] = v > 255 ? 255 : v; }
                } else { cc[0] = c0[0]; cc[1] = c0[1]; cc[2] = c0[2]; }
            }
            m->cellLifted[c] = 1;
            changed = lifted = 1;
        }
        if (changed) {
            DCFlushRange(pos, m->points * 6);
            DCFlushRange(colour, m->points * 4);
        }
        m->lifted = lifted;
    }
}

int worldPaint(Box area) {
    u64 began = gettime();
    LWP_MutexLock(worldLock);
    /* What was let go since the last frame: freed now, the graphics done with it. */
    for (int i = 0; i < droppedCount; i++) freeMesh(dropped[i]);
    droppedCount = 0;
    u64 now = nowMs();
    if (!keptCount || now - kept[keptCount - 1]->came > 2000) { LWP_MutexUnlock(worldLock); return 0; }
    /* The moment shown: a little behind the newest, between the two frames around it. */
    double at = (double)now - clockGap - BEHIND_MS;
    const Frame *a = kept[0], *b = NULL;
    float k = 0;
    if (at >= kept[keptCount - 1]->t) a = kept[keptCount - 1];
    else for (int i = keptCount - 2; i >= 0; i--) {
        if (kept[i]->t <= at) {
            a = kept[i];
            b = kept[i + 1];
            k = (float)((at - a->t) / fmax(b->t - a->t, 1.0));
            break;
        }
    }
    const Frame *shown = b ? b : a;
    shownAt = at;
    float g[36];
    for (int i = 0; i < 36; i++) g[i] = b ? a->f[i] + (b->f[i] - a->f[i]) * k : a->f[i];
    if (b && (a->f[30] < 0 || b->f[30] < 0)) { g[30] = (k < 0.5f ? a : b)->f[30]; g[31] = (k < 0.5f ? a : b)->f[31]; }
    swellLand(shown, at, g + 12);
    /* g: eye 0-2, at 3-5, fov 6, near 7, far 8, sun dir 9-11, sun light 12-14, sky light 15-17, brightness 18,
       haze 19-21, haze from 22, to 23, sky top 24-26, bottom 27-29, sun x, y 30-31, sun colour 32-34, night 35. */
    Rgba top = rgbaf(g[24] * g[18] * 1.1f, g[25] * g[18] * 1.1f, g[26] * g[18] * 1.1f, 1);
    Rgba bottom = rgbaf(g[27], g[28], g[29], 1);
    Rgba haze = rgbaf(g[19], g[20], g[21], 1);
    Rgba sunC = rgbaf(g[32], g[33], g[34], 1);

    /* The sky, flat behind everything. */
    flat();
    clipTo(area);
    GX_SetZMode(GX_FALSE, GX_ALWAYS, GX_FALSE);
    sky(area, top, bottom, g[30], g[31], sunC, g[35]);
    float skyT = (float)(now % 3600000ULL) / 1000.0f;
    kingsStar(area, skyT);

    /* The world, in 3D, in its part of the screen. */
    viewTo(area);
    Mtx44 proj;
    guPerspective(proj, g[6], area.w / area.h, g[7], g[8]);
    GX_LoadProjectionMtx(proj, GX_PERSPECTIVE);
    Mtx view;
    guVector eye = { g[0], g[1], g[2] }, look = { g[3], g[4], g[5] }, up = { 0, 1, 0 };
    guLookAt(view, &eye, &up, &look);
    GX_SetZMode(GX_TRUE, GX_LEQUAL, GX_TRUE);
    GX_SetFog(GX_FOG_PERSP_LIN, g[22], g[23], g[7], g[8], gx(haze));
    Rgba bright = rgbaf(fminf(g[18], 1), fminf(g[18], 1), fminf(g[18], 1), 1);

    /* The depth made the farthest everywhere first (a plane at the far end, its colour not written). */
    GX_ClearVtxDesc();
    GX_SetVtxDesc(GX_VA_POS, GX_DIRECT);
    GX_SetVtxDesc(GX_VA_CLR0, GX_DIRECT);
    GX_SetVtxAttrFmt(GX_VTXFMT4, GX_VA_POS, GX_POS_XYZ, GX_F32, 0);
    GX_SetVtxAttrFmt(GX_VTXFMT4, GX_VA_CLR0, GX_CLR_RGBA, GX_RGBA8, 0);
    GX_SetNumChans(1);
    GX_SetChanCtrl(GX_COLOR0A0, GX_DISABLE, GX_SRC_REG, GX_SRC_VTX, GX_LIGHTNULL, GX_DF_NONE, GX_AF_NONE);
    shading(bright);
    {
        Mtx eyeSpace;
        guMtxIdentity(eyeSpace);
        GX_LoadPosMtxImm(eyeSpace, GX_PNMTX0);
        GX_SetZMode(GX_TRUE, GX_ALWAYS, GX_TRUE);
        GX_SetColorUpdate(GX_FALSE);
        GX_SetAlphaUpdate(GX_FALSE);
        float d = g[8] * 0.999f, e = d * 4;
        GX_Begin(GX_QUADS, GX_VTXFMT4, 4);
        GX_Position3f32(-e, -e, -d); GX_Color4u8(0, 0, 0, 255);
        GX_Position3f32(e, -e, -d); GX_Color4u8(0, 0, 0, 255);
        GX_Position3f32(e, e, -d); GX_Color4u8(0, 0, 0, 255);
        GX_Position3f32(-e, e, -d); GX_Color4u8(0, 0, 0, 255);
        GX_End();
        GX_SetColorUpdate(GX_TRUE);
        GX_SetAlphaUpdate(GX_TRUE);
        GX_SetZMode(GX_TRUE, GX_LEQUAL, GX_TRUE);
    }
    /* The land: its own colours (lit where it was made), times the brightness. */
    GX_ClearVtxDesc();
    GX_SetVtxDesc(GX_VA_POS, GX_INDEX16);
    GX_SetVtxDesc(GX_VA_CLR0, GX_INDEX16);
    GX_SetVtxAttrFmt(GX_VTXFMT2, GX_VA_POS, GX_POS_XYZ, GX_S16, 0);
    GX_SetVtxAttrFmt(GX_VTXFMT2, GX_VA_CLR0, GX_CLR_RGBA, GX_RGBA8, 0);
    GX_SetNumChans(1);
    GX_SetChanCtrl(GX_COLOR0A0, GX_DISABLE, GX_SRC_REG, GX_SRC_VTX, GX_LIGHTNULL, GX_DF_NONE, GX_AF_NONE);
    shading(bright);
    for (int i = 0; i < shown->pieces; i++) {
        WorldMesh *m = find(shown->pieceId[i]);
        if (m && m->kind == LAND) drawLand(m, view, 0);
    }

    /* The figures: lit by the sun and the sky (but what glows), then the see-through ones. */
    GX_ClearVtxDesc();
    GX_SetVtxDesc(GX_VA_POS, GX_INDEX16);
    GX_SetVtxDesc(GX_VA_NRM, GX_INDEX16);
    GX_SetVtxDesc(GX_VA_CLR0, GX_INDEX16);
    GX_SetVtxAttrFmt(GX_VTXFMT3, GX_VA_POS, GX_POS_XYZ, GX_S16, 0);
    GX_SetVtxAttrFmt(GX_VTXFMT3, GX_VA_NRM, GX_NRM_XYZ, GX_S8, 6);
    GX_SetVtxAttrFmt(GX_VTXFMT3, GX_VA_CLR0, GX_CLR_RGBA, GX_RGBA8, 0);
    GXLightObj sunLight;
    /* (A light far away along the sun's direction, in the eye's frame.) */
    guVector dir = { g[9] * 100000.0f, g[10] * 100000.0f, g[11] * 100000.0f };
    guVecMultiply(view, &dir, &dir);
    GX_InitLightPos(&sunLight, dir.x, dir.y, dir.z);
    GX_InitLightColor(&sunLight, gx(rgbaf(g[12], g[13], g[14], 1)));
    GX_InitLightSpot(&sunLight, 0, GX_SP_OFF);
    GX_InitLightDistAttn(&sunLight, 0, 0, GX_DA_OFF);
    GX_LoadLightObj(&sunLight, GX_LIGHT0);
    GX_SetChanAmbColor(GX_COLOR0, gx(rgbaf(g[15] * 0.47f, g[16] * 0.47f, g[17] * 0.47f, 1)));
    GX_SetChanMatColor(GX_COLOR0, gx(rgbaf(1, 1, 1, 1)));
    for (int pass = 0; pass < 3; pass++) {
        /* 0: lit, 1: glowing, 2: see-through. */
        if (pass == 0) GX_SetChanCtrl(GX_COLOR0, GX_ENABLE, GX_SRC_REG, GX_SRC_VTX, GX_LIGHT0, GX_DF_CLAMP, GX_AF_NONE);
        if (pass == 1) GX_SetChanCtrl(GX_COLOR0, GX_DISABLE, GX_SRC_REG, GX_SRC_VTX, GX_LIGHTNULL, GX_DF_NONE, GX_AF_NONE);
        if (pass == 2) {
            GX_SetChanCtrl(GX_COLOR0, GX_ENABLE, GX_SRC_REG, GX_SRC_VTX, GX_LIGHT0, GX_DF_CLAMP, GX_AF_NONE);
            GX_SetZMode(GX_TRUE, GX_LEQUAL, GX_FALSE);
        }
        for (int i = 0; i < shown->parts; i++) {
            const Placed *q = &shown->part[i];
            /* Where it is now: between the two frames (as it is in the newer when the older did not have it). */
            const Placed *was = b ? partner(a, b, i) : NULL;
            float alpha = was ? was->alpha + (q->alpha - was->alpha) * k : q->alpha;
            if ((pass == 2) != (alpha < 0.99f)) continue;
            WorldMesh *m = find(q->id);
            if (!m || m->kind != FIGURE) continue;
            float place[12];
            for (int c = 0; c < 12; c++) place[c] = was ? was->place[c] + (q->place[c] - was->place[c]) * k : q->place[c];
            Rgba bb = bright;
            bb.a = (u8)(fminf(fmaxf(alpha, 0), 1) * 255);
            shading(bb);
            drawFigure(m, view, place, pass == 1);
        }
    }

    GX_SetFog(GX_FOG_NONE, 0, 1, 0.1f, 1, gx(haze));
    GX_SetZMode(GX_FALSE, GX_ALWAYS, GX_FALSE);
    GX_SetChanCtrl(GX_COLOR0A0, GX_DISABLE, GX_SRC_REG, GX_SRC_VTX, GX_LIGHTNULL, GX_DF_NONE, GX_AF_NONE);
    GX_SetNumTevStages(1);
    GX_SetTevOp(GX_TEVSTAGE0, GX_PASSCLR);
    flat();
    viewAll();
    /* Back to the flat layout for what goes over it. */
    Mtx44 ortho;
    guOrtho(ortho, 0, 480, 0, W, 0, 100);
    GX_LoadProjectionMtx(ortho, GX_ORTHOGRAPHIC);
    Mtx id;
    guMtxIdentity(id);
    guMtxTransApply(id, id, 0, 0, -10);
    GX_LoadPosMtxImm(id, GX_PNMTX0);
    clipTo(area);
    weather(area, skyT);
    /* The fireworks over all, high up, their light added. */
    GX_SetBlendMode(GX_BM_BLEND, GX_BL_SRCALPHA, GX_BL_ONE, GX_LO_CLEAR);
    fireworks(area, skyT);
    GX_SetBlendMode(GX_BM_BLEND, GX_BL_SRCALPHA, GX_BL_INVSRCALPHA, GX_LO_CLEAR);
    viewAll();
    /* (The graphics finish with the meshes before the network may let any go.) */
    GX_DrawDone();
    LWP_MutexUnlock(worldLock);
    /* How long drawing takes: when it cannot keep up with every picture, every other one (steady). */
    float ms = ticks_to_microsecs(gettime() - began) / 1000.0f;
    drawMs += (ms - drawMs) * 0.1f;
    if (!slow && drawMs > 14.5f) slow = 1;
    else if (slow && drawMs < 11.0f) slow = 0;
    count(now);
    return 1;
}
