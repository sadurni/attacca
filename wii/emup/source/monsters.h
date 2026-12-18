/* The monsters (monsters.c): how each kind looks, moves and where it can be hit. */
#ifndef MONSTERS_H
#define MONSTERS_H

#include "link.h"

typedef enum { APPROACH, WINDUP, LEAP, STAGGER } MState;

typedef struct {
    int alive, kind;
    float x, y, z, scale;
    float targetX, speed, fierce;
    int hp, maxHp;
    MState state;
    float stateT, walk, cooldown;
    float leapFromZ;
    u64 flashUntil;
    int groaned;
    float spin;     /* the boss's chest glow, the beat's pulse */
    u32 seed;       /* its own looks: build, colours, what it wears and lacks */
} Monster;

/* The colours of a level's monsters, from its song's (and its festive day's touches). */
void monstersColours(const Plan *p);
void monsterDraw(const Monster *m, float camX, float camZ, float t, float pulse);
/* Its shadow on the ground (before the monsters). */
void monsterShadow(const Monster *m);
/* The glow round the eyes of those drawn since the last call (after all the rest, light added). */
void monsterHalos(void);
/* Where it can be hit: its head and body (centre and radius in the world). */
void monsterHead(const Monster *m, float *x, float *y, float *z, float *r);
void monsterBody(const Monster *m, float *x, float *y, float *z, float *r);
/* How close it comes before it strikes (from the camera, along the way). */
float monsterReach(const Monster *m);

/* Pieces flying when one falls. */
void gibsBurst(const Monster *m);
/* Pieces of anything: [n] of about [size], in two colours, flung with [force] (1 about a crate's). */
void gibsBurstAt(float x, float y, float z, Rgba c, Rgba c2, int tex, int n, float size, float force);
void gibsStep(float dt, float camZ);
void gibsDraw(void);
void gibsClear(void);

#endif
