/*
 * Attacca'em'up's play: each song a level, played in time with it. The camera goes along the way at
 * the song's pace (slowing almost to a stop while monsters are near); the monsters of the song's plan
 * come when their moment comes, walk, run or leap at the players and strike on the beat; the boss
 * comes at the song's loudest. Two players, a Wii Remote each (in a gun, if they have one): B (or the
 * Nunchuk's Z, a gun's trigger) shoots, A (or C), or a shot off the screen, reloads. Five lives each;
 * a fallen player comes back with A while the other holds on; when both fall, Attacca is asked for
 * the song again and the level starts over. A shake of the remote reloads too. + pauses: Attacca's
 * music stops, and the game with it (as with Attacca's own pause).
 *
 * Along the way stand crates and barrels to shoot: some hold a life or points, a red barrel goes up
 * and takes the monsters near it; lamps, torches and lit windows break.
 *
 * Or by bases (- on a remote): the players stay at a base until its monsters are down, however long it
 * takes; they come on the beat, sooner and more at once where the song is loud. While a base holds
 * out and its song nears its end, Attacca is asked to go back to a like moment of it, on the beat.
 * Once it is cleared, arrows show the ways on, each a song coming in Attacca's list (the next, a
 * calmer one, a livelier one): the one shot plays next, blending in, and the players walk on to the
 * next base, that song's. When both fall there, the base starts again, the music going on.
 */
#include "game.h"
#include "fx.h"
#include "link.h"
#include "monsters.h"
#include "scene.h"
#include "sound.h"
#include <wiiuse/wpad.h>
#include <malloc.h>
#include <math.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#define PLAYERS 2
#define LIVES 5
#define ROUNDS 6
#define MONSTERS 22
#define KITS 4
#define SPARKS 24

typedef struct {
    int on, down, hp, ammo, score, levelStart, combo, shots, hits, kills, continues;
    float ax, ay, kick;
    int aimOk;
    u64 hurtAt, downAt, reloadUntil, rumbleUntil, shotAt, shookAt;
    float botX, botY;
    u64 botNext;
} Player;

typedef struct { int alive; float x, y, z; } Kit;
/* A crate, a barrel, a red barrel; what is inside. */
enum { CRATE, BARREL, RED_BARREL };
enum { EMPTY_INSIDE, LIFE_INSIDE, POINTS_INSIDE, BOOM_INSIDE };
#define PROPS 14
typedef struct { int alive, kind, inside; float x, y, z, size, turn; } Prop;
typedef struct { float x, y, z, life; Rgba c; } Spark;

static Player players[PLAYERS];
static Monster mon[MONSTERS];
static Kit kits[KITS];
static Spark sparks[SPARKS];
static Prop props[PROPS];
static int propsUpTo = 0;
static u64 checkAt = 0;
static int paused = 0;
static Plan *plan = NULL, *waitingPlan = NULL;
static u64 waitingSince = 0;
static int evAt = 0;
static float songT = -1;          /* ms from the song's start, smoothed */
static float camX = 0, camZ = 0, walk = 0, flash = 0, muzzle = 0, pace = 0;
static int failed = 0, restartTries = 0;
static u64 failedAt = 0;
static float failedSongT = 0;
static int lastBeat = -1;
static float pulse = 0;
static int autoplay = 0, fastWalk = 0;
static int bossAlive = -1;

/* What is said in the middle a moment: its words, until when, its colour. */
static char banner[80] = "", bannerSmall[96] = "";
static u64 bannerUntil = 0;
static Rgba bannerColour;

/* The last level's figures, shown a moment as the next starts. */
static char summary[3][64];
static u64 summaryUntil = 0;
static int levels = 0;

/* ---------- By bases ---------- */
enum { FIGHT = 0, CLEAR = 1, MOVING = 2, ARRIVED = 3 };
#define POOL 32
static int bases = 0, phase = FIGHT, poolN = 0, poolAt = 0, lastSpawnBeat = -1000, baseNo = 0, freshPlan = 0;
static Ev pool[POOL];
static float baseZ = 0, moveT = 0, moveDir = 0, dark = 0;
static u64 arrivedAt = 0, heldAt = 0;
typedef struct { Way way; float x; } Arrow;
static Arrow arrows[3];
static int arrowN = 0;
static void startBase(void);
static void beginMove(float dir);

static const Rgba P_COLOUR[PLAYERS] = { { 235, 60, 60, 255 }, { 70, 150, 255, 255 } };

static void say2(const char *big, const char *small, Rgba c, int ms) {
    snprintf(banner, sizeof banner, "%s", big);
    snprintf(bannerSmall, sizeof bannerSmall, "%s", small ? small : "");
    bannerColour = c;
    bannerUntil = nowMs() + ms;
}

static float frand(void) { return (rand() % 10000) / 10000.0f; }

static float loudNow(void) {
    if (!plan || plan->loudN == 0 || songT < 0) return 0.4f;
    /* Between its quarter-second steps, so that what follows it does not jump four times a second. */
    float at = songT / 250.0f;
    int i = (int)at;
    if (i < 0) return plan->loud[0] / 255.0f;
    if (i >= plan->loudN - 1) return plan->loud[plan->loudN - 1] / 255.0f;
    float k = at - i;
    return (plan->loud[i] + (plan->loud[i + 1] - plan->loud[i]) * k) / 255.0f;
}

static float beatMs(void) { return plan && plan->bpm > 40 && plan->bpm < 240 ? 60000.0f / plan->bpm : 600.0f; }

/* ---------- The level ---------- */

static void clearMonsters(void) {
    memset(mon, 0, sizeof mon);
    memset(kits, 0, sizeof kits);
    gibsClear();
    fxClear();
    bossAlive = -1;
}

/* From [t] on: the monsters before it are gone, and those after it to come. */
static void seekTo(float t) {
    clearMonsters();
    evAt = 0;
    if (plan) while (evAt < plan->evN && plan->ev[evAt].at < t) evAt++;
}

static void startLevel(int fresh) {
    clearMonsters();
    memset(props, 0, sizeof props);
    propsUpTo = 0;
    camZ = 0;
    pace = 0.7f;
    camX = 0;
    failed = 0;
    restartTries = 0;
    for (int i = 0; i < PLAYERS; i++) {
        Player *p = &players[i];
        if (fresh) p->levelStart = p->score; else p->score = p->levelStart;
        p->hp = LIVES;
        p->down = 0;
        p->ammo = ROUNDS;
        p->combo = 0;
        if (fresh) { p->shots = p->hits = p->kills = 0; }
    }
    evAt = 0;
    if (plan) seekTo(songT > 0 ? songT : 0);
}

static void adopt(Plan *p) {
    if (plan && levels > 0) {
        /* The level just played, in figures. */
        int shots = 0, hits = 0, kills = 0;
        for (int i = 0; i < PLAYERS; i++) { shots += players[i].shots; hits += players[i].hits; kills += players[i].kills; }
        snprintf(summary[0], sizeof summary[0], say("Level done: %s", "Nivel superado: %s"), plan->title);
        snprintf(summary[1], sizeof summary[1], say("Monsters: %d   Aim: %d%%", "Monstruos: %d   Punter\xa1" "a: %d%%"), kills, shots ? hits * 100 / shots : 0);
        snprintf(summary[2], sizeof summary[2], "1P %d   2P %d", players[0].score, players[1].score);
        summaryUntil = nowMs() + 5500;
    }
    int same = plan && strcmp(plan->title, p->title) == 0;
    planFree(plan);
    plan = p;
    levels++;
    sceneBuild(plan);
    monstersColours(plan);
    if (bases) {
        freshPlan = 1;
        dark = 1;
        if (baseNo == 0) startBase();
        /* (The same song's level again, its sound now known: the base goes on.) */
        else if (same && (phase == FIGHT || phase == CLEAR)) { freshPlan = 0; dark = 0; summaryUntil = 0; }
        else if (phase == FIGHT || phase == CLEAR) beginMove(0);
        else if (phase == ARRIVED) startBase();
    } else {
        startLevel(1);
    }
    char where[64];
    snprintf(where, sizeof where, "%s", plan->place == CRYPT ? say("The crypt", "La cripta") : say("The street at night", "La calle de noche"));
    if (plan->show) say2(say("Happy New Year!", "­Feliz A¤o Nuevo!"), plan->title, rgba(1, 0.85f, 0.35f, 1), 4500);
    else say2(plan->title, where, rgba(1, 1, 1, 1), 3500);
}

static void spawn(const Ev *e) {
    if (e->kind == HEALTH) {
        for (int k = 0; k < KITS; k++) if (!kits[k].alive) {
            kits[k] = (Kit){ 1, -WAY + 0.6f + e->lane / 255.0f * (2 * WAY - 1.2f), 1.1f, camZ - 14 };
            break;
        }
        return;
    }
    int n = e->kind == BOSS ? 1 : e->count < 1 ? 1 : e->count > 3 ? 3 : e->count;
    for (int j = 0; j < n; j++) {
        int slot = -1;
        for (int i = 0; i < MONSTERS; i++) if (!mon[i].alive) { slot = i; break; }
        if (slot < 0) return;
        Monster *m = &mon[slot];
        memset(m, 0, sizeof *m);
        m->alive = 1;
        m->kind = e->kind;
        m->fierce = e->strength / 255.0f;
        float lane = -WAY + 0.5f + (e->lane / 255.0f) * (2 * WAY - 1.0f) + (j - (n - 1) / 2.0f) * 1.1f;
        m->x = fmaxf(-WAY + 0.4f, fminf(WAY - 0.4f, lane));
        m->targetX = m->x * 0.45f;
        m->walk = frand() * 6;
        m->scale = 1;
        m->seed = (u32)rand();
        switch (e->kind) {
        case RUNNER: m->hp = 2; m->speed = 3.6f + 2.0f * m->fierce; m->z = camZ - 30 - j * 1.5f; m->scale = 0.95f; break;
        case LEAPER: m->hp = 2; m->speed = 2.6f; m->z = camZ - 13 - j; m->x = (e->lane < 128 ? -1 : 1) * (WAY - 0.5f); m->targetX = m->x * 0.3f; m->scale = 0.9f; break;
        case BOSS:
            m->hp = e->count < 10 ? 30 : e->count;
            m->speed = 0.8f;
            m->z = camZ - 28;
            m->x = 0;
            m->targetX = 0;
            m->scale = 2.3f;
            bossAlive = slot;
            play(ROAR, 0.5f, 1);
            say2(say("BOSS!", "\xadJEFE!"), NULL, rgba(1, 0.3f, 0.2f, 1), 2200);
            break;
        default: m->hp = 3; m->speed = 1.0f + 0.9f * m->fierce; m->z = camZ - 24 - j * 1.2f; break;
        }
        m->maxHp = m->hp;
        m->cooldown = 0.5f;
    }
}

/* ---------- By bases ---------- */

/* A base of the song: its monsters from the song's plan (as many as it is lively, of its kinds, from
   its sides), a first-aid kit half way after the first base, the boss at every third. */
static void startBase(void) {
    clearMonsters();
    failed = 0;
    poolN = poolAt = 0;
    int n = (int)(10 + 14 * plan->energy);
    if (n < 8) n = 8;
    if (n > 24) n = 24;
    /* (Counted, then picked evenly: nothing big on the stack, which is small here.) */
    int fn = 0;
    for (int i = 0; i < plan->evN; i++) { int k = plan->ev[i].kind; if (k == WALKER || k == RUNNER || k == LEAPER) fn++; }
    for (int i = 0; i < n; i++) {
        if (fn == 0) { pool[poolN++] = (Ev){ 0, WALKER, (u8)(rand() % 256), 110, 1 }; continue; }
        int want = i * fn / n, seen = 0;
        for (int e = 0; e < plan->evN; e++) {
            int k = plan->ev[e].kind;
            if (k != WALKER && k != RUNNER && k != LEAPER) continue;
            if (seen++ == want) { pool[poolN++] = plan->ev[e]; break; }
        }
    }
    if (baseNo > 0) {
        int at = poolN / 2;
        memmove(&pool[at + 1], &pool[at], sizeof(Ev) * (poolN - at));
        pool[at] = (Ev){ 0, HEALTH, (u8)(40 + rand() % 176), 0, 1 };
        poolN++;
    }
    baseNo++;
    if (baseNo % 3 == 0) for (int i = 0; i < plan->evN; i++) if (plan->ev[i].kind == BOSS) { pool[poolN++] = plan->ev[i]; break; }
    phase = FIGHT;
    arrowN = 0;
    baseZ = camZ;
    lastSpawnBeat = -1000;
    heldAt = 0;
    for (int i = 0; i < PLAYERS; i++) {
        Player *p = &players[i];
        p->levelStart = p->score;
        p->hp = LIVES;
        p->down = 0;
        p->ammo = ROUNDS;
        p->combo = 0;
    }
}

/* Walks on to the next base ([dir]: which way, -1 left ... 1 right); its song's level comes meanwhile. */
static void beginMove(float dir) {
    phase = MOVING;
    moveT = 0;
    moveDir = dir;
    baseZ = camZ;
    arrowN = 0;
    clearMonsters();
    freshPlan = 0;
    bannerUntil = 0;
}

/* The ways on: the calmer to the left, the next ahead, the livelier to the right (the next alone when there are no others). */
static void makeArrows(void) {
    arrowN = 0;
    if (plan->wayN == 0) {
        arrows[0].way = (Way){ 1, ONWARD, -1, "" };
        arrows[0].x = 0;
        arrowN = 1;
        return;
    }
    for (int i = 0; i < plan->wayN; i++) {
        arrows[arrowN].way = plan->way[i];
        arrows[arrowN].x = plan->way[i].kind == CALMER ? -2.1f : plan->way[i].kind == FIERCER ? 2.1f : 0;
        arrowN++;
    }
}

/* Where to go back to: as loud as now, whole sixteen beats back (so the beat goes on), well before the end. */
static long holdTarget(void) {
    float bar = beatMs() * 16, here = loudNow(), best = plan->length / 3.0f, bestScore = 9;
    for (float t = songT - bar; t > 12000; t -= bar) {
        if (t >= plan->length - 30000.0f) continue;
        int i = (int)(t / 250);
        if (i >= plan->loudN) i = plan->loudN - 1;
        float v = plan->loudN > 0 && i >= 0 ? plan->loud[i] / 255.0f : here;
        float score = fabsf(v - here) + (t > plan->length * 0.8f ? 0.3f : 0);
        if (score < bestScore) { bestScore = score; best = t; }
    }
    return best > 0 ? (long)best : 0;
}

/* Monsters on the beat: sooner and more at once where the song is loud; the boss alone, last. */
static void stepBase(int beat, int beatNo, float dt) {
    switch (phase) {
    case FIGHT: {
        camZ += (baseZ - camZ) * fminf(1, dt * 3);
        int alive = 0;
        for (int i = 0; i < MONSTERS; i++) alive += mon[i].alive;
        /* (The song went back, held: its beats count again from there.) */
        if (beatNo < lastSpawnBeat) lastSpawnBeat = beatNo - 8;
        if (beat && poolAt < poolN) {
            float loud = loudNow();
            int every = loud > 0.6f ? 2 : loud > 0.3f ? 4 : 8;
            const Ev *next = &pool[poolAt];
            int ok = next->kind == BOSS ? alive == 0 : alive < 2 + (int)(loud * 4);
            if (ok && beatNo - lastSpawnBeat >= every) { spawn(next); poolAt++; lastSpawnBeat = beatNo; }
        }
        if (poolAt >= poolN && alive == 0) {
            phase = CLEAR;
            makeArrows();
            play(BELL, 0.5f, 0.8f);
            say2(say("Base cleared!", "\xad" "Base despejada!"), say("Shoot an arrow: each way plays another song", "Dispara a una flecha: cada camino pone otra canci\xa2n"), rgba(0.5f, 1, 0.6f, 1), 3000);
            break;
        }
        /* The base holds out and the song nears its end: back to a like moment of it, on the beat. */
        u64 now = nowMs();
        if (plan->length > 40000 && songT > plan->length - 9000.0f && now - heldAt > 8000) {
            heldAt = now;
            linkHold(holdTarget());
        }
        break;
    }
    case MOVING: {
        moveT += dt / 2.6f;
        float k = fminf(1, moveT), e = k * k * (3 - 2 * k);
        camZ = baseZ - 16 * e;
        camX = moveDir * 1.1f * sinf(k * M_PI);
        walk += dt * 4.4f;
        if (k >= 1) {
            camX = 0;
            if (freshPlan) startBase(); else { phase = ARRIVED; arrivedAt = nowMs(); }
        }
        break;
    }
    /* At the next base before its song: a moment's wait; none coming (the list's end), another base of this one. */
    case ARRIVED: if (nowMs() - arrivedAt > 4000) startBase(); break;
    }
}

/* A shot at an arrow (once the base is cleared): that way on. */
/* Where an arrow is on the screen: below the words, the calmer to the left, the livelier to the right. */
static float arrowX(const Arrow *a) { return W / 2 + a->x / 2.1f * W * 0.27f; }
#define ARROW_Y (H * 0.66f)
#define ARROW_R 42.0f

static int arrowShot(float ax, float ay) {
    if (!bases || phase != CLEAR) return 0;
    for (int i = 0; i < arrowN; i++) {
        float sx = arrowX(&arrows[i]), sy = ARROW_Y, r = ARROW_R * 1.4f + 10;
        if ((sx - ax) * (sx - ax) + (sy - ay) * (sy - ay) < r * r) {
            play(KIT, ax / W, 0.9f);
            linkGo(arrows[i].way.offset);
            beginMove(arrows[i].x / 2.1f);
            return 1;
        }
    }
    return 0;
}

static void switchMode(void) {
    bases = !bases;
    if (bases) { FILE *f = fopen(gameFile("bases.txt"), "w"); if (f) fclose(f); }
    else remove(gameFile("bases.txt"));
    play(RELOAD, 0.5f, 0.7f);
    say2(bases ? say("Play: by bases", "Juego: por bases") : say("Play: by song", "Juego: por canci\xa2n"), NULL, bases ? rgba(0.5f, 1, 0.6f, 1) : rgba(1, 0.85f, 0.4f, 1), 1800);
    if (!plan) return;
    if (bases) { baseNo = 0; startBase(); } else { arrowN = 0; phase = FIGHT; startLevel(1); }
}

/* The ways on, pulsing over the way ahead: an arrow each, which way and the song it plays. */
static void drawArrows(void) {
    if (!bases || phase != CLEAR) return;
    float pul = 0.75f + 0.25f * sinf(nowMs() / 180.0f);
    for (int i = 0; i < arrowN; i++) {
        float x = arrowX(&arrows[i]), y = ARROW_Y, r = ARROW_R * pul;
        disc(x, y, r * 1.35f, rgba(0, 0, 0, 0.45f), rgba(0, 0, 0, 0));
        int kind = arrows[i].way.kind;
        Rgba c = kind == CALMER ? rgba(0.45f, 0.75f, 1, 1) : kind == FIERCER ? rgba(1, 0.4f, 0.25f, 1) : rgba(0.5f, 1, 0.6f, 1);
        Rgba edge = shade(c, 0.5f);
        float lean = arrows[i].x / 2.1f * r * 0.5f;
        flatEnsure();
        GX_Begin(GX_TRIANGLES, GX_VTXFMT0, 3);
        vtx(x + lean, y - r, c);
        vtx(x + r * 0.8f, y + r * 0.1f, edge);
        vtx(x - r * 0.8f, y + r * 0.1f, edge);
        GX_End();
        rect(x - r * 0.32f, y + r * 0.1f, x + r * 0.32f, y + r * 0.9f, edge, shade(c, 0.3f));
        textShadowCentred(x, y + r + 6, 1.0f, c, kind == CALMER ? say("Calmer", "M\xa0s tranquila") : kind == FIERCER ? say("Livelier", "M\xa0s movida") : say("Onward", "Adelante"));
        if (arrows[i].way.title[0]) textCentred(x, y + r + 28, 0.85f, rgba(1, 1, 1, 0.9f), arrows[i].way.title, 230);
    }
}

/* A player struck: a life less, the screen red, the remote shaking. */
static void strike(int damage) {
    int alive[PLAYERS], n = 0;
    for (int i = 0; i < PLAYERS; i++) if (players[i].on && !players[i].down) alive[n++] = i;
    if (n == 0 || failed) return;
    Player *p = &players[alive[rand() % n]];
    p->hp -= damage;
    p->hurtAt = nowMs();
    p->rumbleUntil = nowMs() + 260;
    p->combo = 0;
    play(HURT, p == &players[0] ? 0.3f : 0.7f, 1);
    if (p->hp <= 0) {
        p->hp = 0;
        p->down = 1;
        p->downAt = nowMs();
    }
}

static void stepMonsters(float dt, int beat) {
    for (int i = 0; i < MONSTERS; i++) {
        Monster *m = &mon[i];
        if (!m->alive) continue;
        float reach = monsterReach(m);
        float rel = m->z - camZ;  /* below 0: ahead */
        m->cooldown -= dt;
        if (!m->groaned && rel > -18 && m->kind != BOSS) {
            m->groaned = 1;
            if (frand() < 0.6f) play(GROAN1 + rand() % 3, 0.5f + m->x / (2 * WAY), 0.5f);
        }
        switch (m->state) {
        case APPROACH:
            m->x += (m->targetX - m->x) * fminf(1, dt * 0.6f);
            if (m->kind == LEAPER && rel > -7.5f) {
                m->state = LEAP;
                m->stateT = 0;
                m->leapFromZ = rel;
                play(GROAN2, 0.5f + m->x / (2 * WAY), 0.8f);
                break;
            }
            if (rel < -reach) {
                m->z += m->speed * dt;
                m->walk += dt * m->speed * (m->kind == RUNNER ? 4.5f : 3.0f);
                if (m->z - camZ > -reach) m->z = camZ - reach;
            } else {
                m->z = camZ - reach;
                m->walk += dt * 1.5f;
                /* On the beat, when ready: the arms go up. */
                if (beat && m->cooldown <= 0) { m->state = WINDUP; m->stateT = 0; }
            }
            break;
        case LEAP: {
            m->stateT += dt / 0.7f;
            float k = fminf(1, m->stateT);
            m->z = camZ + m->leapFromZ + (-reach - m->leapFromZ) * k;
            m->y = sinf(k * M_PI) * 1.6f;
            m->x += (0 - m->x) * dt * 1.5f;
            if (k >= 1) { m->y = 0; m->state = WINDUP; m->stateT = 0.5f; }
            break;
        }
        case WINDUP: {
            m->z = camZ - reach;
            float windup = m->kind == BOSS ? 0.9f : 0.75f - 0.3f * m->fierce;
            m->stateT += dt / windup;
            if (m->stateT >= 1) {
                strike(1);
                m->state = APPROACH;
                m->stateT = 0;
                m->cooldown = m->kind == BOSS ? 2.4f - 0.6f * m->fierce : 1.5f - 0.7f * m->fierce;
            }
            break;
        }
        case STAGGER:
            m->stateT += dt / 0.45f;
            m->z -= dt * 1.6f;
            if (m->stateT >= 1) { m->state = APPROACH; m->cooldown = 0.4f; }
            break;
        }
        /* Left behind (the camera went on past it). */
        if (m->z > camZ + 2) m->alive = 0;
    }
}

/* ---------- Crates and barrels ---------- */

static u32 hashU(u32 x) { x ^= x >> 16; x *= 0x7feb352d; x ^= x >> 15; x *= 0x846ca68b; x ^= x >> 16; return x; }
static float hashF(u32 x) { return (hashU(x) & 0xFFFFFF) / 16777216.0f; }

/* Those of the pieces coming into sight, now and then one; gone once left behind. */
static void stepProps(void) {
    int ahead = (int)floorf(-camZ / SEG) + 9;
    u32 seed = plan ? plan->length : 1;
    for (int i = propsUpTo + 1; i <= ahead; i++) {
        propsUpTo = i;
        if (i < 3 || hashF(seed + i * 977u) > 0.42f) continue;
        int slot = -1;
        for (int k = 0; k < PROPS; k++) if (!props[k].alive) { slot = k; break; }
        if (slot < 0) break;
        Prop *pr = &props[slot];
        float side = hashF(seed + i * 31u) < 0.5f ? -1 : 1, r = hashF(seed + i * 53u);
        pr->alive = 1;
        pr->kind = r < 0.5f ? CRATE : r < 0.85f ? BARREL : RED_BARREL;
        float in = hashF(seed + i * 71u);
        pr->inside = pr->kind == RED_BARREL ? BOOM_INSIDE : in < 0.22f ? LIFE_INSIDE : in < 0.55f ? POINTS_INSIDE : EMPTY_INSIDE;
        int onPavement = hashF(seed + i * 89u) < 0.7f;
        pr->x = onPavement ? side * (WAY + 0.6f + hashF(seed + i * 97u) * 0.9f) : side * (WAY - 0.5f);
        pr->y = onPavement && scenePlace() == STREET ? 0.15f : 0;
        pr->z = -i * SEG - hashF(seed + i * 101u) * SEG;
        pr->size = pr->kind == CRATE ? 0.5f + 0.25f * hashF(seed + i * 7u) : 0.55f;
        pr->turn = hashF(seed + i * 13u) * 0.8f - 0.4f;
    }
    for (int k = 0; k < PROPS; k++) if (props[k].alive && props[k].z > camZ + 2) props[k].alive = 0;
}

static void drawProps(float t) {
    for (int k = 0; k < PROPS; k++) {
        Prop *pr = &props[k];
        if (!pr->alive) continue;
        Mtx m, r, sc, b;
        float h = pr->kind == CRATE ? pr->size : 0.9f, w = pr->size;
        guMtxTrans(m, pr->x, pr->y + h / 2, pr->z);
        guMtxRotRad(r, 'y', pr->turn);
        guMtxConcat(m, r, m);
        if (pr->kind == CRATE) {
            guMtxScale(sc, w, h, w);
            guMtxConcat(m, sc, b);
            litBoxT(b, rgba(0.5f, 0.36f, 0.2f, 1), T_WOOD);
            /* Its slats. */
            for (int j = -1; j <= 1; j += 2) {
                guMtxTrans(sc, 0, j * h * 0.36f, 0);
                guMtxConcat(m, sc, b);
                guMtxScale(sc, w * 1.04f, h * 0.1f, w * 1.04f);
                guMtxConcat(b, sc, b);
                litBoxT(b, rgba(0.36f, 0.25f, 0.14f, 1), T_WOOD);
            }
        } else {
            Rgba c = pr->kind == RED_BARREL ? rgba(0.75f, 0.12f, 0.08f, 1) : rgba(0.22f, 0.32f, 0.4f, 1);
            guMtxScale(sc, w * 0.8f, h, w * 0.8f);
            guMtxConcat(m, sc, b);
            litBoxT(b, c, T_METAL);
            guMtxRotRad(r, 'y', M_PI / 4);
            guMtxConcat(b, r, b);
            litBoxT(b, c, T_METAL);
            for (int j = -1; j <= 1; j++) {
                guMtxTrans(sc, 0, j * h * 0.33f, 0);
                guMtxConcat(m, sc, b);
                guMtxScale(sc, w * 0.86f, 0.05f, w * 0.86f);
                guMtxConcat(b, sc, b);
                litBoxT(b, shade(c, 0.6f), T_METAL);
            }
            if (pr->kind == RED_BARREL) {
                guMtxTrans(sc, 0, 0, w * 0.41f);
                guMtxConcat(m, sc, b);
                guMtxScale(sc, w * 0.35f, h * 0.25f, 0.02f);
                guMtxConcat(b, sc, b);
                glowBox(b, rgba(1, 0.85f, 0.1f, 1));
            }
        }
    }
    boxesDone();
    /* Now and then a glint on one that holds something. */
    GX_SetZMode(GX_TRUE, GX_LEQUAL, GX_FALSE);
    blendAdd(1);
    for (int k = 0; k < PROPS; k++) {
        Prop *pr = &props[k];
        if (!pr->alive || (pr->inside != LIFE_INSIDE && pr->inside != POINTS_INSIDE)) continue;
        float g = fmodf(t * 0.5f + k * 0.37f, 3.0f);
        if (g < 0.25f) billboard(pr->x + 0.2f, pr->y + (pr->kind == CRATE ? pr->size : 0.9f), pr->z, 0.5f * sinf(g / 0.25f * M_PI), rgba(1, 0.95f, 0.7f, 0.9f));
    }
    blendAdd(0);
    GX_SetZMode(GX_TRUE, GX_LEQUAL, GX_TRUE);
}

static void sparkAt(float x, float y, float z, Rgba c);

/* A crate or barrel shot: in pieces, and what it held to the one who shot it. */
static void breakProp(Prop *pr, int who) {
    Player *p = &players[who];
    float h = pr->kind == CRATE ? pr->size : 0.9f, cy = pr->y + h / 2;
    pr->alive = 0;
    p->score += 50;
    if (pr->kind == CRATE) gibsBurstAt(pr->x, cy, pr->z, rgba(0.5f, 0.36f, 0.2f, 1), rgba(0.36f, 0.25f, 0.14f, 1), T_WOOD, 14, 0.1f, 1);
    else gibsBurstAt(pr->x, cy, pr->z, pr->kind == RED_BARREL ? rgba(0.75f, 0.12f, 0.08f, 1) : rgba(0.22f, 0.32f, 0.4f, 1), rgba(0.15f, 0.15f, 0.15f, 1), T_METAL, 12, 0.11f, 1.2f);
    play(SMASH, 0.5f + pr->x / (2 * WAY), 0.9f);
    if (pr->inside == LIFE_INSIDE) {
        p->hp = p->hp + 1 > LIVES ? LIVES : p->hp + 1;
        play(KIT, 0.5f, 1);
        say2(say("+1 life", "+1 vida"), NULL, P_COLOUR[who], 1200);
        for (int k = 0; k < 6; k++) sparkAt(pr->x + (frand() - 0.5f) * 0.6f, cy + frand() * 0.6f, pr->z, rgba(1, 0.3f, 0.3f, 1));
    } else if (pr->inside == POINTS_INSIDE) {
        p->score += 500;
        play(COIN, 0.5f, 1);
        say2("+500", NULL, rgba(1, 0.85f, 0.3f, 1), 1000);
        for (int k = 0; k < 8; k++) sparkAt(pr->x + (frand() - 0.5f) * 0.7f, cy + frand() * 0.7f, pr->z + (frand() - 0.5f) * 0.4f, rgba(1, 0.85f, 0.3f, 1));
    } else if (pr->inside == BOOM_INSIDE) {
        /* It goes up: a flash, fire, and the monsters near it struck down. */
        flash = fmaxf(flash, 0.6f);
        muzzle = 1;
        play(KILL, 0.5f + pr->x / (2 * WAY), 1);
        play(SHOT, 0.5f, 1);
        gibsBurstAt(pr->x, cy, pr->z, rgba(1, 0.6f, 0.1f, 1), rgba(0.2f, 0.2f, 0.2f, 1), T_PLAIN, 18, 0.12f, 2);
        for (int k = 0; k < 10; k++) sparkAt(pr->x + (frand() - 0.5f) * 1.6f, cy + frand() * 1.4f, pr->z + (frand() - 0.5f) * 1.2f, rgba(1, 0.55f + frand() * 0.4f, 0.1f, 1));
        for (int i = 0; i < MONSTERS; i++) {
            Monster *m = &mon[i];
            if (!m->alive) continue;
            float dx = m->x - pr->x, dz = m->z - pr->z;
            if (dx * dx + dz * dz > 3.2f * 3.2f) continue;
            m->hp -= m->kind == BOSS ? 6 : 99;
            m->flashUntil = nowMs() + 120;
            if (m->hp > 0) { m->state = STAGGER; m->stateT = 0; continue; }
            p->score += m->kind == BOSS ? 3000 : 150;
            p->kills++;
            gibsBurst(m);
            fxSplat(m->x, m->z, 1.2f * m->scale);
            if (m->kind == BOSS) bossAlive = -1;
            m->alive = 0;
        }
        fxSplat(pr->x, pr->z, 1.6f);
    }
}

/* ---------- Shooting ---------- */

static void sparkAt(float x, float y, float z, Rgba c) {
    for (int i = 0; i < SPARKS; i++) if (sparks[i].life <= 0) { sparks[i] = (Spark){ x, y, z, 0.18f, c }; return; }
}

static void shoot(int who) {
    Player *p = &players[who];
    float pan = p->ax / W;
    if (!p->aimOk) {
        /* Off the screen: reloading. */
        if (p->ammo < ROUNDS) { p->ammo = ROUNDS; p->reloadUntil = nowMs() + 350; play(RELOAD, pan, 0.8f); }
        return;
    }
    if (nowMs() < p->reloadUntil) return;
    if (p->ammo <= 0) { play(EMPTY, pan, 0.8f); return; }
    p->ammo--;
    p->shots++;
    p->kick = 1;
    p->shotAt = nowMs();
    p->rumbleUntil = nowMs() + 60;
    muzzle = 1;
    play(SHOT, pan, 0.9f);
    if (arrowShot(p->ax, p->ay)) return;
    /* What is under the sight, nearest first: a kit, or a monster's head or body. */
    float best = 1e9f;
    int hitMon = -1, head = 0, hitKit = -1;
    float hx = 0, hy = 0, hz = 0;
    for (int k = 0; k < KITS; k++) {
        if (!kits[k].alive) continue;
        float sx, sy, d;
        if (!project(kits[k].x, kits[k].y, kits[k].z, &sx, &sy, &d)) continue;
        float r = 0.4f * pixelsAt(d);
        if ((sx - p->ax) * (sx - p->ax) + (sy - p->ay) * (sy - p->ay) < r * r && d < best) { best = d; hitKit = k; hitMon = -1; }
    }
    for (int i = 0; i < MONSTERS; i++) {
        Monster *m = &mon[i];
        if (!m->alive) continue;
        for (int part = 0; part < 2; part++) {
            float x, y, z, r, sx, sy, d;
            if (part == 0) monsterHead(m, &x, &y, &z, &r); else monsterBody(m, &x, &y, &z, &r);
            if (!project(x, y, z, &sx, &sy, &d)) continue;
            float pr = r * pixelsAt(d);
            if ((sx - p->ax) * (sx - p->ax) + (sy - p->ay) * (sy - p->ay) < pr * pr && d < best - (part == 0 ? 0.3f : 0)) {
                best = d;
                hitMon = i;
                hitKit = -1;
                head = part == 0;
                hx = x; hy = y; hz = z;
            }
        }
    }
    /* A crate or barrel nearer. */
    int hitProp = -1;
    for (int k = 0; k < PROPS; k++) {
        Prop *pr = &props[k];
        if (!pr->alive) continue;
        float sx, sy, d, h = pr->kind == CRATE ? pr->size : 0.9f;
        if (!project(pr->x, pr->y + h / 2, pr->z, &sx, &sy, &d)) continue;
        float r = (pr->kind == CRATE ? pr->size * 0.7f : 0.5f) * pixelsAt(d);
        if ((sx - p->ax) * (sx - p->ax) + (sy - p->ay) * (sy - p->ay) < r * r && d < best) { best = d; hitProp = k; hitMon = -1; hitKit = -1; }
    }
    /* A lamp, a torch or a lit window, nearer still. */
    {
        float d;
        int what, piece, idx;
        if (sceneTarget(camZ, p->ax, p->ay, best > 60 ? 60 : best, &d, &what, &piece, &idx)) {
            float at[3];
            sceneBreak(what, piece, idx, at);
            p->score += 25;
            p->combo = 0;
            play(GLASS, p->ax / W, 0.9f);
            if (what == 1) gibsBurstAt(at[0], at[1], at[2], rgba(0.7f, 0.8f, 0.9f, 1), rgba(1, 0.9f, 0.6f, 1), T_PLAIN, 14, 0.05f, 0.8f);
            else gibsBurstAt(at[0], at[1], at[2], rgba(0.85f, 0.9f, 1, 1), rgba(0.3f, 0.3f, 0.3f, 1), T_PLAIN, 10, 0.04f, 0.6f);
            sparkAt(at[0], at[1], at[2], rgba(1, 0.95f, 0.8f, 1));
            return;
        }
    }
    if (hitProp >= 0) { breakProp(&props[hitProp], who); return; }
    if (hitKit >= 0) {
        kits[hitKit].alive = 0;
        p->hp = p->hp + 2 > LIVES ? LIVES : p->hp + 2;
        p->score += 50;
        p->hits++;
        play(KIT, pan, 1);
        say2(say("+2 lives", "+2 vidas"), NULL, P_COLOUR[who], 1200);
        return;
    }
    if (hitMon < 0) {
        p->combo = 0;
        /* A stray shot: a hole where it strikes, a puff of dust. */
        float o[3], d[3], at[3];
        int axis;
        unproject(p->ax, p->ay, o, d);
        if (sceneHit(o, d, at, &axis)) {
            fxHole(at, axis);
            sparkAt(at[0], at[1], at[2], rgba(0.7f, 0.65f, 0.55f, 1));
        }
        return;
    }
    Monster *m = &mon[hitMon];
    p->hits++;
    p->combo++;
    m->hp -= m->kind == BOSS ? (head ? 2 : 1) : head ? 3 : 1;
    m->flashUntil = nowMs() + 90;
    sparkAt(hx, hy, hz, head ? rgba(1, 0.9f, 0.4f, 1) : rgba(0.8f, 0.1f, 0.05f, 1));
    fxSplat(m->x + (frand() - 0.5f) * 0.8f, m->z + 0.2f + frand() * 0.6f, 0.5f + 0.3f * m->scale);
    play(HIT, 0.5f + m->x / (2 * WAY), 0.7f);
    if (m->hp > 0) {
        if (m->kind != BOSS && (m->state == WINDUP || head)) { m->state = STAGGER; m->stateT = 0; }
        return;
    }
    /* Down it goes. */
    int worth = m->kind == BOSS ? 3000 : m->kind == LEAPER ? 200 : m->kind == RUNNER ? 150 : 100;
    if (head) worth *= 2;
    int mult = 1 + (p->combo > 20 ? 20 : p->combo) / 5;
    p->score += worth * mult;
    p->kills++;
    gibsBurst(m);
    fxSplat(m->x, m->z, 1.2f * m->scale);
    play(KILL, 0.5f + m->x / (2 * WAY), 0.9f);
    if (m->kind == BOSS) {
        bossAlive = -1;
        play(BELL, 0.5f, 1);
        say2(say("BOSS DOWN!", "\xadJEFE ABATIDO!"), NULL, rgba(1, 0.85f, 0.3f, 1), 2500);
    }
    m->alive = 0;
}

/* ---------- The players' remotes ---------- */

static void botAim(Player *p, int who) {
    /* (A test: the nearest monster's head, not quite steadily.) */
    float bx = W / 2 + (who ? 80 : -80), by = H / 2, bestD = 1e9f;
    int ok = 0;
    for (int i = 0; i < MONSTERS; i++) {
        if (!mon[i].alive) continue;
        float x, y, z, r, sx, sy, d;
        monsterHead(&mon[i], &x, &y, &z, &r);
        if (!project(x, y, z, &sx, &sy, &d) || sx < 0 || sx > W || sy < 0 || sy > H) continue;
        if (((i + who) % 2 == 0 ? d : d + 6) < bestD) { bestD = (i + who) % 2 == 0 ? d : d + 6; bx = sx; by = sy; ok = 1; }
    }
    for (int k = 0; k < KITS; k++) {
        float sx, sy, d;
        if (kits[k].alive && project(kits[k].x, kits[k].y, kits[k].z, &sx, &sy, &d) && d < 12) { bx = sx; by = sy; ok = 1; }
    }
    /* (By bases, a cleared base: an arrow, each time another.) */
    if (bases && phase == CLEAR && arrowN > 0) {
        bx = arrowX(&arrows[baseNo % arrowN]);
        by = ARROW_Y;
        ok = 1;
    }
    p->botX += (bx + (frand() - 0.5f) * 70 - p->botX) * 0.08f;
    p->botY += (by + (frand() - 0.5f) * 70 - p->botY) * 0.08f;
    p->ax = p->botX;
    p->ay = p->botY;
    p->aimOk = 1;
    if (!p->on && levels > 0) { p->on = 1; p->hp = LIVES; p->ammo = ROUNDS; }
    if (p->down && nowMs() - p->downAt > 3000 && !players[1 - who].down) { p->down = 0; p->hp = LIVES; p->continues++; }
    if (nowMs() > p->botNext) {
        p->botNext = nowMs() + 380 + rand() % 420;
        if (p->ammo == 0) { p->aimOk = 0; shoot(who); }
        else if (ok && fabsf(bx - p->ax) < 30 && fabsf(by - p->ay) < 30) shoot(who);
    }
}

static void readRemotes(void) {
    WPAD_ScanPads();
    for (int i = 0; i < PLAYERS; i++) {
        Player *p = &players[i];
        if (autoplay) { if (!p->down || nowMs() - p->downAt > 3000) botAim(p, i); continue; }
        WPADData *d = WPAD_Data(i);
        u32 down = WPAD_ButtonsDown(i);
        p->aimOk = d && d->ir.valid;
        if (p->aimOk) { p->ax = d->ir.x; p->ay = d->ir.y; }
        if (down & WPAD_BUTTON_MINUS) switchMode();
        if (down & WPAD_BUTTON_PLUS) linkToggle();
        int fire = (down & (WPAD_BUTTON_B | WPAD_NUNCHUK_BUTTON_Z)) != 0;
        int reload = (down & (WPAD_BUTTON_A | WPAD_NUNCHUK_BUTTON_C)) != 0;
        if (!p->on) {
            if (fire || reload) { p->on = 1; p->hp = LIVES; p->ammo = ROUNDS; p->levelStart = p->score; play(RELOAD, i ? 0.7f : 0.3f, 1); }
            continue;
        }
        if (p->down) {
            /* Back in with A, while the other holds on. */
            int otherUp = players[1 - i].on && !players[1 - i].down;
            if (reload && otherUp && nowMs() - p->downAt > 2000) { p->down = 0; p->hp = LIVES; p->ammo = ROUNDS; p->continues++; play(KIT, 0.5f, 1); }
            continue;
        }
        if (fire && !failed) shoot(i);
        /* A shake of the remote (a gun pumped) reloads as well. */
        if (d) {
            float g = sqrtf(d->gforce.x * d->gforce.x + d->gforce.y * d->gforce.y + d->gforce.z * d->gforce.z);
            if (g > 2.4f && nowMs() - p->shookAt > 500) { p->shookAt = nowMs(); reload = 1; }
        }
        if (reload && p->ammo < ROUNDS) { p->ammo = ROUNDS; p->reloadUntil = nowMs() + 350; play(RELOAD, p->ax / W, 0.8f); }
    }
    for (int i = 0; i < PLAYERS; i++) WPAD_Rumble(i, nowMs() < players[i].rumbleUntil);
}

/* ---------- Drawing ---------- */

static void drawWorld(float t) {
    float speed = fminf(1, loudNow() * 1.5f + 0.3f);
    float bob = sinf(walk) * 0.05f * speed;
    begin2D();
    sceneSky(t, flash);
    sceneCamera(camX, 1.62f + bob, camZ, sinf(t * 0.37f) * 0.04f, sinf(walk * 0.5f) * 0.012f * speed, flash);
    sceneLights(camX, camZ, t, muzzle);
    sceneDraw(camZ, t);
    fxDraw(camZ);
    for (int i = 0; i < MONSTERS; i++) if (mon[i].alive) monsterShadow(&mon[i]);
    Rgba light = mixc(sceneLight(), rgba(1, 0.95f, 0.8f, 1), muzzle * 0.5f), amb = mixc(sceneAmbient(), rgba(0.5f, 0.45f, 0.4f, 1), muzzle * 0.4f + flash * 0.5f);
    litSetup(shade(light, 0.7f), amb, -0.3f, 0.8f, 0.6f);
    for (int i = MONSTERS - 1; i >= 0; i--) if (mon[i].alive) monsterDraw(&mon[i], camX, camZ, t, pulse);
    gibsDraw();
    drawProps(t);
    for (int k = 0; k < KITS; k++) {
        if (!kits[k].alive) continue;
        Kit *kt = &kits[k];
        Mtx m, s, r;
        guMtxTrans(m, kt->x, kt->y + sinf(t * 3 + k) * 0.08f, kt->z);
        guMtxRotRad(r, 'y', t * 1.5f);
        guMtxConcat(m, r, m);
        guMtxScale(s, 0.45f, 0.32f, 0.3f);
        guMtxConcat(m, s, s);
        litBoxT(s, rgba(0.95f, 0.95f, 0.92f, 1), T_METAL);
        guMtxScale(s, 0.12f, 0.24f, 0.32f);
        guMtxConcat(m, s, s);
        glowBox(s, rgba(0.9f, 0.1f, 0.1f, 1));
        guMtxScale(s, 0.3f, 0.09f, 0.32f);
        guMtxConcat(m, s, s);
        glowBox(s, rgba(0.9f, 0.1f, 0.1f, 1));
    }
    boxesDone();
    sceneGlows(camZ, t);
    monsterHalos();
    GX_SetZMode(GX_TRUE, GX_LEQUAL, GX_FALSE);
    blendAdd(1);
    for (int k = 0; k < KITS; k++) if (kits[k].alive) billboard(kits[k].x, kits[k].y, kits[k].z, 1.2f, rgba(1, 0.3f, 0.3f, 0.35f + 0.15f * sinf(t * 5)));
    for (int i = 0; i < SPARKS; i++) if (sparks[i].life > 0) billboard(sparks[i].x, sparks[i].y, sparks[i].z, 0.6f * sparks[i].life / 0.18f + 0.15f, alpha(sparks[i].c, 0.95f));
    blendAdd(0);
    GX_SetZMode(GX_TRUE, GX_LEQUAL, GX_TRUE);
    sceneAir(camX, camZ, t);
}

static void sight(const Player *p, Rgba c) {
    if (!p->aimOk) return;
    float k = 1 + p->kick * 0.6f, r = 15 * k;
    ring(p->ax, p->ay, r, 3, alpha(shade(c, 0.4f), 0.7f));
    ring(p->ax, p->ay, r, 2, c);
    rect(p->ax - r - 8, p->ay - 1, p->ax - r + 5, p->ay + 1, c, c);
    rect(p->ax + r - 5, p->ay - 1, p->ax + r + 8, p->ay + 1, c, c);
    rect(p->ax - 1, p->ay - r - 8, p->ax + 1, p->ay - r + 5, c, c);
    rect(p->ax - 1, p->ay + r - 5, p->ax + 1, p->ay + r + 8, c, c);
    disc(p->ax, p->ay, 2.5f, c, c);
    if (p->ammo == 0 && (nowMs() / 250) % 2) textShadowCentred(p->ax, p->ay + r + 10, 1.25f, c, say("RELOAD!", "\xadRECARGA!"));
}

static void playerPanel(int i) {
    Player *p = &players[i];
    Rgba c = P_COLOUR[i];
    float x = i == 0 ? 16 : W - 196;
    char line[48];
    if (!p->on) {
        if ((nowMs() / 500) % 2) textShadow(x, 14, 1.25f, c, i == 0 ? say("1P: press B", "1P: pulsa B") : say("2P: press B", "2P: pulsa B"));
        return;
    }
    snprintf(line, sizeof line, "%dP %07d", i + 1, p->score);
    textShadow(x, 12, 1.25f, c, line);
    for (int h = 0; h < LIVES; h++) {
        Rgba hc = h < p->hp ? rgba(0.9f, 0.12f, 0.15f, 1) : rgba(0.25f, 0.25f, 0.28f, 0.8f);
        disc(x + 9 + h * 20, 46, 7, hc, shade(hc, 0.7f));
    }
    for (int a = 0; a < ROUNDS; a++) {
        Rgba ac = a < p->ammo ? rgba(0.95f, 0.8f, 0.35f, 1) : rgba(0.3f, 0.3f, 0.3f, 0.7f);
        rect(x + 116 + a * 11, 38, x + 122 + a * 11, 54, ac, shade(ac, 0.7f));
    }
    if (p->combo >= 5) {
        snprintf(line, sizeof line, "x%d", 1 + (p->combo > 20 ? 20 : p->combo) / 5);
        textShadow(x, 60, 1.25f, rgba(1, 0.85f, 0.3f, 1), line);
    }
    if (p->down) {
        int otherUp = players[1 - i].on && !players[1 - i].down;
        textShadow(x, 60, 1.0f, c, otherUp && nowMs() - p->downAt > 2000 ? say("Down - A to go on", "Ca\xa1" "do - A para seguir") : say("Down", "Ca\xa1" "do"));
    }
}

static void hud(const State *s, int known) {
    begin2D();
    /* The corners a little darker: the eye drawn to the middle. */
    {
        Rgba dk = rgba(0, 0, 0, 0.42f), cl = rgba(0, 0, 0, 0);
        flatEnsure();
        GX_Begin(GX_QUADS, GX_VTXFMT0, 8);
        vtx(0, 0, dk); vtx(W * 0.14f, 0, cl); vtx(W * 0.14f, H, cl); vtx(0, H, dk);
        vtx(W * 0.86f, 0, cl); vtx(W, 0, dk); vtx(W, H, dk); vtx(W * 0.86f, H, cl);
        GX_End();
        rect(0, H * 0.82f, W, H, cl, rgba(0, 0, 0, 0.35f));
    }
    /* Hurt: the edges red a moment. */
    for (int i = 0; i < PLAYERS; i++) {
        u64 since = nowMs() - players[i].hurtAt;
        if (players[i].hurtAt && since < 400) {
            float a = 0.45f * (1 - since / 400.0f);
            Rgba red = rgba(0.8f, 0, 0, a), none = rgba(0.8f, 0, 0, 0);
            rect(0, 0, W, 70, red, none);
            rect(0, H - 70, W, H, none, red);
        }
    }
    if (muzzle > 0.6f) rect(0, 0, W, H, rgba(1, 0.95f, 0.8f, 0.06f), rgba(1, 0.95f, 0.8f, 0.06f));
    playerPanel(0);
    playerPanel(1);
    /* The song: its title and how far it has gone. */
    if (plan) {
        textShadowCentred(W / 2, 10, 1.0f, rgba(1, 1, 1, 0.85f), plan->title);
        if (bases) {
            int left = poolN - poolAt;
            for (int i = 0; i < MONSTERS; i++) left += mon[i].alive;
            char line[48];
            snprintf(line, sizeof line, say("Base %d - %d to go", "Base %d - faltan %d"), baseNo, left);
            textShadowCentred(W / 2, 30, 1.0f, rgba(1, 0.85f, 0.3f, 0.95f), line);
            drawArrows();
        } else {
            float f = plan->length ? fminf(1, fmaxf(0, songT / plan->length)) : 0;
            rect(W / 2 - 120, 30, W / 2 + 120, 34, rgba(1, 1, 1, 0.25f), rgba(1, 1, 1, 0.25f));
            rect(W / 2 - 120, 30, W / 2 - 120 + 240 * f, 34, rgba(1, 0.85f, 0.3f, 0.9f), rgba(1, 0.85f, 0.3f, 0.9f));
        }
    }
    if (bossAlive >= 0 && mon[bossAlive].alive) {
        Monster *b = &mon[bossAlive];
        float f = (float)b->hp / b->maxHp;
        box(W / 2 - 160, H - 40, W / 2 + 160, H - 24, 6, rgba(0, 0, 0, 0.6f));
        rect(W / 2 - 156, H - 36, W / 2 - 156 + 312 * f, H - 28, rgba(1, 0.3f, 0.2f, 1), rgba(0.7f, 0.1f, 0.1f, 1));
    }
    for (int i = 0; i < PLAYERS; i++) if (players[i].on && !players[i].down) sight(&players[i], P_COLOUR[i]);
    u64 now = nowMs();
    if (now < bannerUntil) {
        textShadowCentred(W / 2, H * 0.36f, 3.0f, bannerColour, banner);
        if (bannerSmall[0]) textShadowCentred(W / 2, H * 0.36f + 56, 1.5f, rgba(1, 1, 1, 0.9f), bannerSmall);
    }
    if (now < summaryUntil) {
        box(W / 2 - 230, H * 0.62f, W / 2 + 230, H * 0.62f + 92, 12, rgba(0, 0, 0, 0.55f));
        for (int i = 0; i < 3; i++) textCentred(W / 2, H * 0.62f + 10 + i * 26, 1.25f, rgba(1, 1, 1, 0.95f), summary[i], 440);
    }
    if (dark > 0.01f) rect(0, 0, W, H, rgba(0, 0, 0, dark), rgba(0, 0, 0, dark));
    if (failed) {
        box(W / 2 - 250, H / 2 - 50, W / 2 + 250, H / 2 + 50, 14, rgba(0.3f, 0, 0, 0.75f));
        textCentred(W / 2, H / 2 - 34, 2.0f, rgba(1, 1, 1, 1), say("You both fell!", "\xadHab\x82" "is ca\xa1" "do!"), 480);
        textCentred(W / 2, H / 2 + 8, 1.25f, rgba(1, 1, 1, 0.9f), say("The song starts again...", "La canci\xa2n vuelve a empezar..."), 480);
    } else if (known && !s->playing && plan) {
        box(W / 2 - 200, H / 2 - 30, W / 2 + 200, H / 2 + 30, 14, rgba(0, 0, 0, 0.6f));
        textCentred(W / 2, H / 2 - 12, 1.5f, rgba(1, 1, 1, 1), say("Paused in Attacca", "En pausa en Attacca"), 380);
    }
}

/* Before a level: waiting for Attacca, or for its levels. */
static void waitScreen(const State *s, int known, float t) {
    begin2D();
    box(W / 2 - 290, 110, W / 2 + 290, 350, 22, rgba(0, 0, 0, 0.62f));
    textCentred(W / 2, 128, 3.0f, rgba(0.95f, 0.25f, 0.2f, 1), "Attacca'em'up", 0);
    char line[96];
    Rgba soft = rgba(1, 1, 1, 0.85f);
    if (linkStatus() == 0) textCentred(W / 2, 200, 1.25f, soft, say("Connecting to the network...", "Conectando a la red..."), 540);
    else if (linkStatus() < 0) {
        textCentred(W / 2, 196, 1.25f, soft, say("No network: set up the Wii's", "Sin red: configura la conexi\xa2n"), 540);
        textCentred(W / 2, 222, 1.25f, soft, say("connection in Wii Settings.", "en las Opciones de Wii."), 540);
    } else if (!known) {
        textCentred(W / 2, 192, 1.25f, soft, say("Waiting for Attacca on this network.", "Esperando a Attacca en esta red."), 540);
        snprintf(line, sizeof line, say("This Wii: %s", "Esta Wii: %s"), linkAddress());
        textCentred(W / 2, 220, 1.25f, rgba(1, 0.85f, 0.4f, 1), line, 540);
        textCentred(W / 2, 256, 1.0f, soft, say("Choose a list in Attacca and play it:", "Elige una lista en Attacca y ponla:"), 540);
        textCentred(W / 2, 276, 1.0f, soft, say("each song is a level.", "cada canci\xa2n es un nivel."), 540);
        textCentred(W / 2, 306, 1.0f, rgba(1, 1, 1, 0.6f), say("Two players: a Wii Remote each. B shoots, A reloads.", "Dos jugadores: un mando cada uno. B dispara, A recarga."), 560);
        textCentred(W / 2, 326, 1.0f, rgba(1, 1, 1, 0.6f), bases ? say("- : back to playing by song", "- : volver a jugar por canci\xa2n") : say("- : play by bases, the ways choosing the songs", "- : jugar por bases, los caminos eligen las canciones"), 560);
    } else {
        textCentred(W / 2, 192, 1.25f, soft, say("Attacca plays:", "Attacca toca:"), 540);
        textCentred(W / 2, 218, 1.25f, rgba(1, 0.85f, 0.4f, 1), s->title, 540);
        if (!linkConnected()) textCentred(W / 2, 256, 1.0f, soft, say("Connecting to Attacca...", "Conectando con Attacca..."), 540);
        else {
            textCentred(W / 2, 256, 1.0f, soft, say("Its level does not come: turn on Attacca'em'up", "Su nivel no llega: activa Attacca'em'up"), 560);
            textCentred(W / 2, 276, 1.0f, soft, say("in Attacca (Settings > Playback, or the Attacca TV app).", "en Attacca (Ajustes > Reproducci\xa2n, o la app Attacca TV)."), 560);
        }
    }
    (void)t;
}

/* ---------- Each picture ---------- */

static u64 lastFrame = 0, logAt = 0;
static int frames = 0, fps = 0;
static u64 fpsAt = 0;

void gameInit(int bots) {
    autoplay = bots;
    /* (A test, with the bots: on along the way quickly, to see it all.) */
    FILE *fw = fopen(gameFile("walk.txt"), "r");
    if (fw) { fastWalk = bots; fclose(fw); }
    FILE *f = fopen(gameFile("bases.txt"), "r");
    if (f) { bases = 1; fclose(f); }
    sceneBuild(NULL);
    monstersColours(NULL);
    for (int i = 0; i < PLAYERS; i++) { players[i].ax = W / 2; players[i].ay = H / 2; players[i].botX = W / 2; players[i].botY = H / 2; }
}

extern int meshLargest;

static void writeLog(const State *s, int known) {
    FILE *f = fopen(gameFile("log.txt"), "a");
    if (!f) return;
    int alive = 0;
    for (int i = 0; i < MONSTERS; i++) alive += mon[i].alive;
    struct mallinfo mi = mallinfo();
    fprintf(f, "t=%.1f known=%d song=%.1f plan=%s ev=%d/%d monsters=%d boss=%d fps=%d 1P hp=%d score=%d kills=%d shots=%d hits=%d 2P hp=%d score=%d kills=%d failed=%d levels=%d bases=%d phase=%d base=%d pool=%d/%d ways=%d camZ=%.0f heading=%.2f heap=%d free=%d mem1=%d mem2=%d largest=%d\n",
            nowMs() / 1000.0f, known, songT / 1000.0f, plan ? plan->title : "-", evAt, plan ? plan->evN : 0, alive, bossAlive >= 0, fps,
            players[0].hp, players[0].score, players[0].kills, players[0].shots, players[0].hits, players[1].hp, players[1].score, players[1].kills, failed, levels, bases, phase, baseNo, poolAt, poolN, plan ? plan->wayN : 0, camZ, sceneHeading(), mi.arena, mi.fordblks, (int)((u32)SYS_GetArena1Hi() - (u32)SYS_GetArena1Lo()), (int)((u32)SYS_GetArena2Hi() - (u32)SYS_GetArena2Lo()), meshLargest);
    fclose(f);
}

void gameFrame(void) {
    u64 now = nowMs();
    float frameDt = lastFrame ? (now - lastFrame) / 1000.0f : 1 / 60.0f;
    if (frameDt > 0.1f) frameDt = 0.1f;
    lastFrame = now;
    frames++;
    if (now - fpsAt >= 1000) { fps = frames; frames = 0; fpsAt = now; }
    /* (Seconds within a few hours: a float keeps its fractions.) */
    float t = (float)((now % 10000000ULL) / 1000.0);

    State s;
    u64 at;
    int known = linkState(&s, &at);
    Plan *np = linkTakePlan();
    if (np) { planFree(waitingPlan); waitingPlan = np; waitingSince = now; }
    /* A level that came waits for its song to be the one playing (or a moment). */
    if (waitingPlan && known && (strcmp(waitingPlan->title, s.title) == 0 || now - waitingSince > 3000 || !plan)) {
        Plan *p = waitingPlan;
        waitingPlan = NULL;
        float reported = s.positionMs - p->zero + (s.playing ? (float)(now - at) : 0);
        songT = reported;
        adopt(p);
    }

    /* The song's moment: followed smoothly, at once when it jumps (a restart, a seek). */
    float dt = 0;
    /* (Attacca already on another song, its level not come yet: none of this one's monsters meanwhile.) */
    int otherSong = known && plan && s.title[0] && strcmp(s.title, plan->title) != 0;
    if (known && plan) {
        float reported = s.positionMs - plan->zero + (s.playing ? (float)(now - at) : 0);
        if (songT < 0 || fabsf(reported - songT) > 1500) {
            float before = songT;
            songT = reported;
            if (failed && reported < failedSongT - 1000) { startLevel(0); say2(say("Again!", "\xadOtra vez!"), NULL, rgba(1, 1, 1, 1), 1800); }
            else if (before >= 0 && !bases && !otherSong) {
                /* A little on (a hiccup of the network, a part skipped): the monsters stay. */
                if (reported > before && reported - before < 8000) { while (evAt < plan->evN && plan->ev[evAt].at < songT) evAt++; }
                else seekTo(songT);
            }
        } else if (s.playing) {
            dt = frameDt;
            songT += frameDt * 1000;
            songT += (reported - songT) * 0.05f;
        }
    }

    readRemotes();
    paused = known && plan && !s.playing && !failed;
    /* Now and then: are the lists the console draws from still as they were made? */
    if (now - checkAt > 250) {
        checkAt = now;
        int bad = sceneCheckStep();
        int cube = cubeOk();
        if (bad || !cube) {
            FILE *f = fopen(gameFile("check.txt"), "a");
            if (f) { fprintf(f, "t=%.1f song=%.1f scenery=%d cube=%d\n", now / 1000.0f, songT / 1000.0f, bad, !cube); fclose(f); }
            if (bad) sceneBuild(plan);
        }
    }

    if (plan && dt > 0 && !failed) {
        float loud = loudNow();
        int beatNo = (int)(songT / beatMs());
        int beat = beatNo != lastBeat;
        lastBeat = beatNo;
        stepProps();
        if (bases) stepBase(beat, beatNo, dt);
        else {
            /* The monsters whose moment came. */
            while (!otherSong && evAt < plan->evN && plan->ev[evAt].at <= songT) spawn(&plan->ev[evAt++]);
            int near = 0;
            for (int i = 0; i < MONSTERS; i++) if (mon[i].alive && mon[i].z - camZ > -11) near = 1;
            /* The pace follows the song's loudness smoothly (eased over about a second), not each beat. */
            float want = (0.7f + 2.4f * loud) * (near ? 0.12f : 1);
            pace += (want - pace) * fminf(1, dt * (want < pace ? 2.5f : 1.2f));
            float speed = fastWalk ? 9 : pace;
            camZ -= speed * dt;
            walk += speed * dt * 2.2f;
            camX += (0 - camX) * dt;
        }
        pulse = expf(-fmodf(songT, beatMs()) / beatMs() * 5);
        stepMonsters(dt, beat);
        for (int k = 0; k < KITS; k++) if (kits[k].alive && kits[k].z > camZ - 1) kits[k].alive = 0;
        /* Lightning, in a stormy song's loudest. */
        if (plan->storm > 0.3f && loud > 0.8f && frand() < 0.004f) flash = 1;
        int up = 0, on = 0;
        for (int i = 0; i < PLAYERS; i++) if (players[i].on) { on++; if (!players[i].down) up++; }
        if (on > 0 && up == 0 && bases) {
            /* By bases: the base again, the music going on. */
            for (int i = 0; i < PLAYERS; i++) players[i].score = players[i].levelStart;
            baseNo--;
            startBase();
            say2(say("Again!", "\xadOtra vez!"), NULL, rgba(1, 1, 1, 1), 1800);
        } else if (on > 0 && up == 0) {
            failed = 1;
            failedAt = now;
            failedSongT = songT;
            restartTries = 1;
            linkRestart();
        }
    }
    if (failed && now - failedAt > 5000 * restartTries) {
        if (restartTries < 3) { restartTries++; linkRestart(); }
        else {
            /* Attacca does not start it again (the game is turned off there): play on. */
            failed = 0;
            for (int i = 0; i < PLAYERS; i++) if (players[i].on) { players[i].down = 0; players[i].hp = LIVES; }
        }
    }
    gibsStep(dt > 0 ? dt : 0, camZ);
    for (int i = 0; i < SPARKS; i++) sparks[i].life -= frameDt;
    for (int i = 0; i < PLAYERS; i++) players[i].kick *= 0.82f;
    flash *= 0.88f;
    muzzle *= 0.75f;
    dark = fmaxf(0, dark - frameDt * 1.6f);
    if (!plan) { camZ -= frameDt * 0.8f; walk += frameDt * 1.6f; }

    drawWorld(t);
    if (plan) hud(&s, known); else waitScreen(&s, known, t);
    if (plan && paused) {
        rect(0, 0, W, H, rgba(0, 0, 0, 0.45f), rgba(0, 0, 0, 0.45f));
        textShadowCentred(W / 2, H / 2 - 30, 3, rgba(1, 1, 1, 1), say("Paused", "En pausa"));
        textShadowCentred(W / 2, H / 2 + 22, 1.2f, rgba(0.85f, 0.85f, 0.85f, 1), say("+ to play on", "+ para seguir"));
    }
    if (autoplay && now - logAt > 5000) { logAt = now; writeLog(&s, known); }
}
