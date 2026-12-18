/* Marks left on the scenery: bullet holes where stray shots struck (walls, ground, the vault), and
   blood where monsters were hit or fell; the oldest go as new ones come. */
#include "emup.h"
#include "fx.h"
#include <math.h>
#include <stdlib.h>

#define HOLES 48
#define SPLATS 40

typedef struct { float p[3]; int axis, on; float size, turn; Rgba c; } Mark;
static Mark holes[HOLES], splats[SPLATS];
static int holeAt = 0, splatAt = 0;

static float frand(void) { return (rand() % 1000) / 1000.0f; }

void fxHole(const float *at, int axis) {
    Mark *m = &holes[holeAt];
    holeAt = (holeAt + 1) % HOLES;
    for (int i = 0; i < 3; i++) m->p[i] = at[i];
    m->axis = axis;
    m->on = 1;
    m->size = 0.14f + frand() * 0.08f;
    m->turn = frand() * 6.28f;
    m->c = rgba(0.04f, 0.035f, 0.03f, 0.92f);
}

void fxSplat(float x, float z, float size) {
    Mark *m = &splats[splatAt];
    splatAt = (splatAt + 1) % SPLATS;
    m->p[0] = x; m->p[1] = 0.025f + frand() * 0.01f; m->p[2] = z;
    m->axis = 1;
    m->on = 1;
    m->size = size * (0.8f + frand() * 0.4f);
    m->turn = frand() * 6.28f;
    m->c = rgba(0.3f + frand() * 0.12f, 0.02f, 0.02f, 0.85f);
}

void fxDraw(float camZ) {
    GX_SetZMode(GX_TRUE, GX_LEQUAL, GX_FALSE);
    for (int i = 0; i < SPLATS; i++) {
        Mark *m = &splats[i];
        if (!m->on) continue;
        if (m->p[2] > camZ + 3) { m->on = 0; continue; }
        decal(m->p, 1, m->size, m->turn, m->c, T_SPLAT);
    }
    for (int i = 0; i < HOLES; i++) {
        Mark *m = &holes[i];
        if (!m->on) continue;
        if (m->p[2] > camZ + 3) { m->on = 0; continue; }
        decal(m->p, m->axis, m->size, m->turn, m->c, T_HOLE);
    }
    GX_SetZMode(GX_TRUE, GX_LEQUAL, GX_TRUE);
}

void fxClear(void) {
    for (int i = 0; i < HOLES; i++) holes[i].on = 0;
    for (int i = 0; i < SPLATS; i++) splats[i].on = 0;
}
