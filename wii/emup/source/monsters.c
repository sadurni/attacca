/*
 * The monsters, of jointed boxes, lit by the lamps or torches (and the shots): a shambling ghoul
 * (arms reaching out, its jaw working), a thin runner leaning forward, a crawler on four legs with a
 * segmented back and a tail, which leaps, and the boss, a brute three times as big with horns, chains
 * and a glowing heart that beats with the song. No two alike: each its own build, hunch, skin and
 * rags, some with hair, ribs showing, an arm gone. Their skin and rags take the song's colours and
 * their textures; their eyes glow; they flash white when hit, and fall apart in pieces.
 */
#include "monsters.h"
#include <math.h>
#include <stdlib.h>
#include <string.h>

static Rgba skin, rags, crawler, bossSkin, eyes, glow;
static int hats = 0;

void monstersColours(const Plan *p) {
    Rgba near = p ? p->col[4] : rgba(0.3f, 0.35f, 0.3f, 1), mid = p ? p->col[3] : rgba(0.3f, 0.3f, 0.4f, 1), accent = p ? p->col[5] : rgba(0.9f, 0.3f, 0.2f, 1);
    skin = mixc(rgba(0.52f, 0.58f, 0.46f, 1), near, 0.2f);
    rags = shade(mixc(mid, rgba(0.25f, 0.22f, 0.2f, 1), 0.5f), 0.7f);
    crawler = mixc(rgba(0.42f, 0.2f, 0.17f, 1), near, 0.15f);
    bossSkin = mixc(rgba(0.38f, 0.33f, 0.4f, 1), mid, 0.3f);
    eyes = rgba(1, 0.85f, 0.2f, 1);
    glow = mixc(accent, rgba(1, 0.3f, 0.1f, 1), 0.4f);
    hats = p && (p->festive == FEST_CHRISTMAS || p->festive == FEST_ORTHODOX);
}

float monsterReach(const Monster *m) { return m->kind == BOSS ? 5.6f : m->kind == LEAPER ? 2.0f : 2.3f; }

/* ---------- Each its own ---------- */

typedef struct {
    float tall, wide, hunch, tilt, jaw;
    Rgba skin, cloth, eye;
    int hair, oneArm, ribs, strips;
} Looks;

static u32 lr;
static float lrnd(void) { lr = lr * 1103515245u + 12345u; return ((lr >> 8) & 0xFFFF) / 65535.0f; }

static Looks looksOf(const Monster *m, Rgba sk, Rgba cl) {
    Looks k;
    lr = m->seed * 2654435761u + 17;
    lrnd();
    k.tall = 0.9f + 0.22f * lrnd();
    k.wide = 0.88f + 0.28f * lrnd();
    k.hunch = 0.2f * lrnd();
    k.tilt = (lrnd() - 0.5f) * 0.5f;
    k.jaw = 0.6f + 0.6f * lrnd();
    float tint = lrnd();
    k.skin = tint < 0.33f ? mixc(sk, rgba(0.62f, 0.62f, 0.55f, 1), 0.35f) : tint < 0.66f ? mixc(sk, rgba(0.35f, 0.5f, 0.3f, 1), 0.3f) : shade(sk, 0.85f + 0.3f * lrnd());
    float rag = lrnd();
    k.cloth = rag < 0.3f ? shade(cl, 0.7f + 0.5f * lrnd()) : rag < 0.6f ? mixc(cl, rgba(0.3f, 0.26f, 0.2f, 1), 0.5f) : mixc(cl, rgba(0.2f, 0.24f, 0.32f, 1), 0.45f);
    float e = lrnd();
    k.eye = e < 0.6f ? eyes : e < 0.85f ? rgba(1, 0.25f, 0.15f, 1) : rgba(0.6f, 0.9f, 1, 1);
    k.hair = lrnd() < 0.4f;
    k.oneArm = lrnd() < 0.08f;
    k.ribs = lrnd() < 0.3f;
    k.strips = 1 + (int)(lrnd() * 3);
    return k;
}

/* ---------- Drawing ---------- */

static Mtx base;
static int white = 0;

#define HALOS 64
static float halo[HALOS][3];
static Rgba haloC[HALOS];
static float haloS[HALOS];
static int halos = 0;

/* [out] = [parent] moved by (x, y, z) and turned (x first, then z, then y). */
static void joint(Mtx parent, Mtx out, float x, float y, float z, float rx, float ry, float rz) {
    Mtx m, r;
    guMtxTrans(m, x, y, z);
    if (rx != 0) { guMtxRotRad(r, 'x', rx); guMtxConcat(m, r, m); }
    if (rz != 0) { guMtxRotRad(r, 'z', rz); guMtxConcat(m, r, m); }
    if (ry != 0) { guMtxRotRad(r, 'y', ry); guMtxConcat(m, r, m); }
    guMtxConcat(parent, m, out);
}

/* A box of [sx] × [sy] × [sz] centred at (x, y, z) of [parent]. */
static void boxAt(Mtx parent, float x, float y, float z, float sx, float sy, float sz, Rgba c, int tex, int lit) {
    Mtx m, s;
    guMtxTrans(m, x, y, z);
    guMtxScale(s, sx, sy, sz);
    guMtxConcat(m, s, m);
    guMtxConcat(parent, m, m);
    if (white) { c = rgba(1, 1, 1, 1); lit = 0; }
    if (lit) litBoxT(m, c, tex); else glowBox(m, c);
}

static void eyeGlow(Mtx parent, float x, float y, float z, float size, Rgba c) {
    boxAt(parent, x, y, z, size, size * 0.7f, 0.03f, c, T_PLAIN, 0);
    if (halos >= HALOS || white) return;
    guVector p = { x, y, z + 0.02f };
    guVecMultiply(parent, &p, &p);
    halo[halos][0] = p.x; halo[halos][1] = p.y; halo[halos][2] = p.z;
    haloC[halos] = c;
    haloS[halos++] = size * 4;
}

static void hat(Mtx head, float top) {
    Rgba red = rgba(0.8f, 0.08f, 0.08f, 1), fur = rgba(0.95f, 0.95f, 0.92f, 1);
    boxAt(head, 0, top + 0.02f, 0, 0.36f, 0.07f, 0.36f, fur, T_CLOTH, 1);
    boxAt(head, 0, top + 0.1f, 0, 0.3f, 0.12f, 0.3f, red, T_CLOTH, 1);
    Mtx tip;
    joint(head, tip, 0, top + 0.16f, -0.02f, -0.5f, 0, 0.15f);
    boxAt(tip, 0, 0.08f, 0, 0.2f, 0.16f, 0.2f, red, T_CLOTH, 1);
    boxAt(tip, 0, 0.2f, 0, 0.12f, 0.12f, 0.12f, red, T_CLOTH, 1);
    boxAt(tip, 0, 0.3f, 0, 0.1f, 0.1f, 0.1f, fur, T_CLOTH, 1);
}

static void humanoid(const Monster *m, float t, float pulse, Rgba sk, Rgba cl, int boss, int runner) {
    Looks k = looksOf(m, sk, cl);
    if (boss) { k.tall = 1; k.wide = 1.35f; k.oneArm = 0; k.hair = 0; k.ribs = 0; }
    if (runner) k.wide *= 0.8f;
    float w = m->walk, swing = sinf(w) * (runner ? 0.8f : 0.45f);
    float lean = (runner ? 0.55f : 0.22f) + k.hunch, wide = k.wide, tall = k.tall;
    float armX = runner ? -0.5f + swing : 1.35f + sinf(w * 0.5f) * 0.15f, elbow = runner ? 0.9f : 0.25f + 0.15f * sinf(w * 0.7f);
    if (m->state == WINDUP) {
        float q = m->stateT;
        armX = q < 0.8f ? 1.35f + q / 0.8f * 1.5f : 2.85f - (q - 0.8f) / 0.2f * 2.0f;
        elbow = q < 0.8f ? 0.6f : 0.1f;
    }
    if (m->state == STAGGER) { armX = 0.4f; lean = -0.35f; elbow = 0.5f; }
    float jaw = (0.12f + 0.25f * fmaxf(0, sinf(t * (2.5f + k.jaw) + m->seed))) * k.jaw;
    if (m->state == WINDUP) jaw = 0.5f;
    float thigh = 0.44f * tall, shin = 0.44f * tall, hip = thigh + shin + 0.06f;
    /* Legs: thigh, shin (the knee bending as it steps), foot. */
    for (int s = -1; s <= 1; s += 2) {
        float sw = s < 0 ? swing : -swing;
        float bend = fmaxf(0, sinf(w + (s < 0 ? 0 : M_PI) + 1.2f)) * (runner ? 1.1f : 0.6f) + 0.1f;
        Mtx hipJ, knee, ankle;
        joint(base, hipJ, s * 0.13f * wide, hip, 0, -sw, 0, s * 0.04f);
        boxAt(hipJ, 0, -thigh / 2, 0, 0.17f * wide, thigh, 0.19f, k.cloth, T_CLOTH, 1);
        joint(hipJ, knee, 0, -thigh, 0, bend, 0, 0);
        boxAt(knee, 0, -shin / 2, 0, 0.14f * wide, shin, 0.15f, runner ? k.skin : shade(k.cloth, 0.9f), runner ? T_SKIN : T_CLOTH, 1);
        joint(knee, ankle, 0, -shin, 0, -bend * 0.6f, 0, 0);
        boxAt(ankle, 0, -0.03f, 0.05f, 0.13f, 0.07f, 0.26f, shade(k.skin, 0.7f), T_SKIN, 1);
    }
    /* Hips; the body leaning forward, its rags hanging. */
    boxAt(base, 0, hip, 0, 0.36f * wide, 0.18f, 0.22f * wide, shade(k.cloth, 0.85f), T_CLOTH, 1);
    Mtx torso;
    joint(base, torso, 0, hip + 0.04f, 0, lean, 0, sinf(w) * 0.06f);
    float chest = 0.62f * tall;
    boxAt(torso, 0, chest / 2, 0, 0.52f * wide, chest, 0.28f * wide, k.cloth, T_CLOTH, 1);
    if (k.ribs) {
        boxAt(torso, 0.06f, chest * 0.55f, 0.14f * wide, 0.22f * wide, chest * 0.4f, 0.02f, k.skin, T_SKIN, 1);
        for (int r = 0; r < 3; r++) boxAt(torso, 0.06f, chest * (0.42f + r * 0.11f), 0.155f * wide, 0.2f * wide, 0.025f, 0.02f, rgba(0.75f, 0.72f, 0.62f, 1), T_PLAIN, 1);
    }
    for (int i = 0; i < k.strips; i++) {
        Mtx strip;
        float x = (-0.18f + 0.36f * (i + 0.5f) / k.strips) * wide;
        joint(torso, strip, x, 0.02f, 0.13f * wide, sinf(t * 3 + i * 2 + m->seed) * 0.2f - swing * 0.3f - lean * 0.6f, 0, 0);
        float len = 0.2f + 0.12f * ((m->seed >> (i * 3)) & 3) / 3.0f;
        boxAt(strip, 0, -len / 2, 0, 0.08f, len, 0.02f, shade(k.cloth, 0.8f), T_CLOTH, 1);
    }
    if (boss) {
        /* Plates on its belly, spikes on its shoulders, its heart beating with the song. */
        boxAt(torso, 0, chest * 0.25f, 0.15f * wide, 0.4f * wide, 0.14f, 0.04f, rgba(0.35f, 0.35f, 0.38f, 1), T_METAL, 1);
        boxAt(torso, -0.5f, chest, 0, 0.12f, 0.3f, 0.12f, glow, T_PLAIN, 0);
        boxAt(torso, 0.5f, chest, 0, 0.12f, 0.3f, 0.12f, glow, T_PLAIN, 0);
        float h = 0.16f + 0.06f * pulse;
        boxAt(torso, 0, chest * 0.52f, 0.15f * wide + 0.02f, h, h, 0.05f, mixc(glow, rgba(1, 1, 0.8f, 1), pulse * 0.6f), T_PLAIN, 0);
        if (halos < HALOS && !white) {
            guVector p = { 0, chest * 0.52f, 0.2f * wide };
            guVecMultiply(torso, &p, &p);
            halo[halos][0] = p.x; halo[halos][1] = p.y; halo[halos][2] = p.z;
            haloC[halos] = glow;
            haloS[halos++] = 0.5f + 0.4f * pulse;
        }
    }
    /* Arms: upper, forearm, hand (the boss's with claws, and a broken chain). */
    float upper = 0.36f * tall, fore = 0.34f * tall;
    for (int s = -1; s <= 1; s += 2) {
        if (k.oneArm && s > 0) {
            boxAt(torso, s * 0.33f * wide, chest - 0.1f, 0, 0.14f, 0.12f, 0.15f, shade(k.skin, 0.6f), T_SKIN, 1);
            continue;
        }
        Mtx sh, el, hand;
        joint(torso, sh, s * 0.34f * wide, chest - 0.06f, 0, -(armX + s * swing * 0.3f) + lean * 0.5f, 0, s * 0.12f);
        boxAt(sh, 0, -upper / 2, 0, 0.15f * wide, upper, 0.15f * wide, runner ? k.cloth : k.skin, runner ? T_CLOTH : T_SKIN, 1);
        joint(sh, el, 0, -upper, 0, -elbow, 0, 0);
        boxAt(el, 0, -fore / 2, 0, 0.12f * wide, fore, 0.12f * wide, k.skin, T_SKIN, 1);
        joint(el, hand, 0, -fore, 0, -0.3f, 0, 0);
        boxAt(hand, 0, -0.06f, 0, 0.13f * wide, 0.12f, 0.08f * wide, shade(k.skin, 0.9f), T_SKIN, 1);
        for (int f = -1; f <= 1; f++) boxAt(hand, f * 0.04f * wide, boss ? -0.18f : -0.14f, 0.02f, 0.025f, boss ? 0.14f : 0.07f, 0.025f, boss ? rgba(0.8f, 0.78f, 0.68f, 1) : shade(k.skin, 0.75f), T_PLAIN, 1);
        if (boss) {
            boxAt(el, 0, -fore * 0.7f, 0, 0.16f * wide, 0.06f, 0.16f * wide, rgba(0.3f, 0.3f, 0.32f, 1), T_METAL, 1);
            Mtx chain;
            joint(el, chain, 0.08f * s, -fore * 0.7f, 0, armX * 0.8f + sinf(t * 4 + s) * 0.3f, 0, 0);
            for (int c = 0; c < 4; c++) boxAt(chain, 0, -0.06f - c * 0.1f, 0, c % 2 ? 0.02f : 0.07f, 0.1f, c % 2 ? 0.07f : 0.02f, rgba(0.32f, 0.3f, 0.3f, 1), T_METAL, 1);
        }
    }
    /* Neck and head, lolling: eye sockets, glowing eyes, a jaw that works, teeth; hair, horns, a hat. */
    Mtx neck, head, jawJ;
    boxAt(torso, 0, chest + 0.05f, 0.02f, 0.13f, 0.12f, 0.13f, shade(k.skin, 0.85f), T_SKIN, 1);
    joint(torso, neck, 0, chest + 0.1f, 0.03f, -lean * 0.4f, 0, sinf(t * 1.7f + m->x) * 0.18f + k.tilt);
    joint(neck, head, 0, 0, 0, 0, 0, 0);
    boxAt(head, 0, 0.17f, 0, 0.3f, 0.3f, 0.31f, k.skin, T_SKIN, 1);
    boxAt(head, -0.075f, 0.2f, 0.152f, 0.1f, 0.075f, 0.02f, rgba(0.04f, 0.03f, 0.03f, 1), T_PLAIN, 0);
    boxAt(head, 0.075f, 0.2f, 0.152f, 0.1f, 0.075f, 0.02f, rgba(0.04f, 0.03f, 0.03f, 1), T_PLAIN, 0);
    eyeGlow(head, -0.075f, 0.2f, 0.165f, 0.05f, k.eye);
    eyeGlow(head, 0.075f, 0.2f, 0.165f, 0.05f, k.eye);
    boxAt(head, 0, 0.1f, 0.156f, 0.18f, 0.025f, 0.015f, rgba(0.8f, 0.78f, 0.62f, 1), T_PLAIN, 1);   /* upper teeth */
    joint(head, jawJ, 0, 0.07f, 0.0f, jaw, 0, 0);
    boxAt(jawJ, 0, -0.04f, 0.07f, 0.25f, 0.07f, 0.17f, shade(k.skin, 0.9f), T_SKIN, 1);
    boxAt(jawJ, 0, 0.0f, 0.145f, 0.17f, 0.025f, 0.015f, rgba(0.8f, 0.78f, 0.62f, 1), T_PLAIN, 1);  /* lower teeth */
    if (k.hair) boxAt(head, 0, 0.3f, -0.03f, 0.32f, 0.07f, 0.3f, rgba(0.1f, 0.08f, 0.06f, 1), T_CLOTH, 1);
    if (boss) {
        Mtx horn;
        for (int s = -1; s <= 1; s += 2) {
            joint(head, horn, s * 0.13f, 0.32f, 0, -0.3f, 0, -s * 0.45f);
            boxAt(horn, 0, 0.1f, 0, 0.08f, 0.2f, 0.08f, rgba(0.85f, 0.82f, 0.7f, 1), T_PLAIN, 1);
            boxAt(horn, 0, 0.24f, -0.02f, 0.05f, 0.12f, 0.05f, rgba(0.9f, 0.88f, 0.78f, 1), T_PLAIN, 1);
        }
    }
    if (hats) hat(head, 0.32f + (k.hair ? 0.04f : 0));
}

static void crawlerShape(const Monster *m, float t) {
    Looks k = looksOf(m, crawler, crawler);
    float w = m->walk;
    Rgba c = mixc(crawler, k.skin, 0.25f);
    float up = m->state == LEAP ? -0.5f : 0;
    Mtx body;
    joint(base, body, 0, 0.42f, 0, up, 0, sinf(w) * 0.05f);
    /* A back in three segments, spines along it. */
    for (int i = 0; i < 3; i++) {
        float z = 0.38f - i * 0.36f, s = 1 - i * 0.12f;
        boxAt(body, 0, -0.02f * i, z, 0.5f * s, 0.32f * s, 0.36f, shade(c, 1 - i * 0.08f), T_SKIN, 1);
        boxAt(body, 0, 0.17f * s, z, 0.05f, 0.12f, 0.05f, rgba(0.75f, 0.7f, 0.6f, 1), T_PLAIN, 1);
    }
    /* Head forward, its jaws snapping. */
    Mtx head, jawJ;
    joint(body, head, 0, 0.06f, 0.62f, -up * 0.5f, sinf(t * 2 + m->seed) * 0.2f, 0);
    boxAt(head, 0, 0.02f, 0.1f, 0.3f, 0.2f, 0.28f, shade(c, 1.15f), T_SKIN, 1);
    eyeGlow(head, -0.07f, 0.08f, 0.245f, 0.05f, k.eye);
    eyeGlow(head, 0.07f, 0.08f, 0.245f, 0.05f, k.eye);
    if (hats) hat(head, 0.1f);
    joint(head, jawJ, 0, -0.06f, 0.0f, 0.15f + 0.35f * fmaxf(0, sinf(t * 7 + m->seed)), 0, 0);
    boxAt(jawJ, 0, -0.03f, 0.13f, 0.26f, 0.06f, 0.26f, shade(c, 0.9f), T_SKIN, 1);
    boxAt(jawJ, 0, 0.005f, 0.24f, 0.2f, 0.03f, 0.02f, rgba(0.85f, 0.82f, 0.7f, 1), T_PLAIN, 1);
    boxAt(head, 0, -0.08f, 0.235f, 0.2f, 0.03f, 0.02f, rgba(0.85f, 0.82f, 0.7f, 1), T_PLAIN, 1);
    /* Four legs, bent outward at the knee. */
    for (int i = 0; i < 4; i++) {
        float sx = i % 2 ? 1 : -1, sz = i < 2 ? 0.34f : -0.3f;
        float sw = sinf(w + (i == 0 || i == 3 ? 0 : M_PI)) * 0.7f;
        Mtx hipJ, knee;
        joint(body, hipJ, sx * 0.24f, 0.0f, sz, sw, 0, -sx * 1.0f);
        boxAt(hipJ, 0, -0.17f, 0, 0.11f, 0.34f, 0.11f, shade(c, 0.85f), T_SKIN, 1);
        joint(hipJ, knee, 0, -0.34f, 0, 0, 0, sx * 1.35f);
        boxAt(knee, 0, -0.17f, 0, 0.08f, 0.34f, 0.08f, shade(c, 0.75f), T_SKIN, 1);
        boxAt(knee, 0, -0.35f, 0.04f, 0.1f, 0.04f, 0.14f, rgba(0.7f, 0.66f, 0.56f, 1), T_PLAIN, 1);
    }
    /* A tail, swaying. */
    Mtx tail;
    joint(body, tail, 0, 0.0f, -0.55f, 0.25f, 0, 0);
    for (int i = 0; i < 5; i++) {
        Mtx next;
        joint(tail, next, 0, 0, -0.14f, 0.12f, sinf(t * 4 - i * 0.8f + m->seed) * 0.35f, 0);
        float s = 0.14f - i * 0.02f;
        boxAt(next, 0, 0, -0.07f, s, s, 0.16f, shade(c, 0.9f - i * 0.05f), T_SKIN, 1);
        memcpy(tail, next, sizeof(Mtx));
    }
}

void monsterDraw(const Monster *m, float camX, float camZ, float t, float pulse) {
    Mtx tr, ry, sc;
    float face = atan2f(camX - m->x, camZ - m->z);
    guMtxTrans(tr, m->x, m->y, m->z);
    guMtxRotRad(ry, 'y', face);
    guMtxConcat(tr, ry, base);
    guMtxScale(sc, m->scale, m->scale, m->scale);
    guMtxConcat(base, sc, base);
    white = nowMs() < m->flashUntil;
    switch (m->kind) {
    case RUNNER: humanoid(m, t, pulse, shade(skin, 1.1f), shade(rags, 0.8f), 0, 1); break;
    case LEAPER: crawlerShape(m, t); break;
    case BOSS: humanoid(m, t, pulse, bossSkin, shade(bossSkin, 0.6f), 1, 0); break;
    default: humanoid(m, t, pulse, skin, rags, 0, 0); break;
    }
    white = 0;
}

void monsterShadow(const Monster *m) {
    float at[3] = { m->x, 0.03f, m->z };
    float s = (m->kind == BOSS ? 2.6f : m->kind == LEAPER ? 1.5f : 1.1f) * m->scale * (1 - fminf(0.5f, m->y * 0.3f));
    decal(at, 1, s, 0, rgba(0, 0, 0, 0.5f), T_GLOW);
}

void monsterHalos(void) {
    boxesDone();
    if (!halos) return;
    GX_SetZMode(GX_TRUE, GX_LEQUAL, GX_FALSE);
    blendAdd(1);
    puffsBegin(halos, T_GLOW);
    for (int i = 0; i < halos; i++) puff(halo[i][0], halo[i][1], halo[i][2], haloS[i], alpha(haloC[i], 0.55f));
    puffsEnd();
    blendAdd(0);
    GX_SetZMode(GX_TRUE, GX_LEQUAL, GX_TRUE);
    halos = 0;
}

void monsterHead(const Monster *m, float *x, float *y, float *z, float *r) {
    float s = m->scale;
    *x = m->x;
    if (m->kind == LEAPER) { *y = m->y + 0.5f * s; *z = m->z + 0.68f * s; *r = 0.22f * s; return; }
    Looks k = looksOf(m, skin, rags);
    float tall = m->kind == BOSS ? 1 : k.tall;
    float lean = (m->kind == RUNNER ? 0.55f : 0.22f) + (m->kind == BOSS ? k.hunch : k.hunch);
    *y = m->y + (0.94f * tall + 0.04f + (0.62f * tall + 0.1f) * cosf(lean) + 0.17f) * s;
    *z = m->z + ((0.62f * tall + 0.1f) * sinf(lean) + 0.03f) * s;
    *r = 0.24f * s;
}

void monsterBody(const Monster *m, float *x, float *y, float *z, float *r) {
    float s = m->scale;
    *x = m->x;
    if (m->kind == LEAPER) { *y = m->y + 0.4f * s; *z = m->z; *r = 0.5f * s; return; }
    *y = m->y + 1.1f * s;
    *z = m->z + 0.12f * s;
    *r = (m->kind == BOSS ? 0.62f : 0.46f) * s;
}

/* ---------- Pieces ---------- */

#define GIBS 220
typedef struct { float x, y, z, vx, vy, vz, size, spin, life; Rgba c; int tex; } Gib;
static Gib gibs[GIBS];
static int gibAt = 0;

static float frand(void) { return (rand() % 1000) / 1000.0f; }

void gibsBurst(const Monster *m) {
    float bx, by, bz, br;
    monsterBody(m, &bx, &by, &bz, &br);
    int n = m->kind == BOSS ? 40 : 16;
    Rgba a = m->kind == LEAPER ? crawler : m->kind == BOSS ? bossSkin : skin, b = m->kind == BOSS ? glow : rags;
    for (int i = 0; i < n; i++) {
        Gib *g = &gibs[gibAt];
        gibAt = (gibAt + 1) % GIBS;
        g->x = bx + (frand() - 0.5f) * br;
        g->y = by + (frand() - 0.5f) * br;
        g->z = bz + (frand() - 0.5f) * br;
        g->vx = (frand() - 0.5f) * 5 * m->scale;
        g->vy = 1.5f + frand() * 4;
        /* (Not much toward the eye: up close a piece fills the screen.) */
        g->vz = (frand() - 0.55f) * 3;
        g->size = (0.06f + frand() * 0.16f) * (m->kind == BOSS ? 1.8f : 1);
        g->spin = frand() * 6;
        g->life = 1.0f + frand() * 0.6f;
        int which = i % 4;
        g->c = which == 0 ? rgba(0.55f, 0.04f, 0.04f, 1) : which == 1 ? a : which == 2 ? b : rgba(0.75f, 0.72f, 0.62f, 1);
        g->tex = which == 1 ? T_SKIN : which == 2 ? T_CLOTH : T_PLAIN;
    }
}

void gibsBurstAt(float x, float y, float z, Rgba c, Rgba c2, int tex, int n, float size, float force) {
    for (int i = 0; i < n; i++) {
        Gib *g = &gibs[gibAt];
        gibAt = (gibAt + 1) % GIBS;
        g->x = x + (frand() - 0.5f) * size * 2;
        g->y = y + (frand() - 0.5f) * size * 2;
        g->z = z + (frand() - 0.5f) * size * 2;
        g->vx = (frand() - 0.5f) * 4 * force;
        g->vy = (0.5f + frand() * 3) * force;
        g->vz = (frand() - 0.6f) * 3 * force;
        g->size = size * (0.5f + frand());
        g->spin = frand() * 6;
        g->life = 0.9f + frand() * 0.7f;
        g->c = i % 2 ? c : c2;
        g->tex = tex;
    }
}

void gibsStep(float dt, float camZ) {
    for (int i = 0; i < GIBS; i++) {
        Gib *g = &gibs[i];
        if (g->life <= 0) continue;
        g->life -= dt;
        g->vy -= 12 * dt;
        g->x += g->vx * dt;
        g->y += g->vy * dt;
        g->z += g->vz * dt;
        if (g->y < g->size / 2) { g->y = g->size / 2; g->vy *= -0.3f; g->vx *= 0.6f; g->vz *= 0.6f; }
        /* (Not into the eye: a piece that close would fill the screen.) */
        if (g->z > camZ - 1.2f) { g->z = camZ - 1.2f; g->vz *= -0.3f; }
        g->spin += dt * 8;
    }
}

void gibsDraw(void) {
    for (int i = 0; i < GIBS; i++) {
        Gib *g = &gibs[i];
        if (g->life <= 0) continue;
        Mtx t, r, s;
        guMtxTrans(t, g->x, g->y, g->z);
        guMtxRotRad(r, 'y', g->spin);
        guMtxConcat(t, r, t);
        guMtxRotRad(r, 'x', g->spin * 0.7f);
        guMtxConcat(t, r, t);
        float k = g->size * (g->life < 0.3f ? g->life / 0.3f : 1);
        guMtxScale(s, k, k, k);
        guMtxConcat(t, s, t);
        litBoxT(t, g->c, g->tex);
    }
    boxesDone();
}

void gibsClear(void) { for (int i = 0; i < GIBS; i++) gibs[i].life = 0; }
