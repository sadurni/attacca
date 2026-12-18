/*
 * Attacca'em'up in Attacca World: the game played on the World's own land, through the traveller's
 * eyes as it goes on with the song. Attacca works it all out (TvHunt.kt in Attacca's core: the
 * creatures of each world coming out from behind the trees and the houses, up a bridge, out of the
 * water, down from the sky; the weapon the traveller carries) and sends it as the World, with the
 * game's state after each frame; the World is drawn here as Attacca TV draws it (../source/world.c),
 * and over it the sights, the lives, the rounds, the scores and the boss's strength.
 *
 * The remotes: B shoots (where the remote points, on the picture shown then), A or a shake reloads
 * (as does shooting off the screen), A brings a fallen player back while the other stands, - plays
 * by bases, + pauses Attacca, 2 goes to the street game.
 */
#include "emup.h"
#include "link.h"
#include "sound.h"
#include "hunt.h"
#include "game.h"
#include <wiiuse/wpad.h>
#include <ogc/mutex.h>
#include <math.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

/* (Attacca TV's Box and its World, ../source/world.c.) */
typedef struct { float x, y, w, h; } TvBox;
void worldInit(void);
void worldWant(int world, int art, u32 ip, TvBox worldBox, int artW, int artH);
int worldPaint(TvBox b);
void worldAlso(const char *letters);
void worldSay(const char *line);
double worldShownAt(void);

enum { E_SHOT = 1, E_EMPTY, E_RELOAD, E_HIT, E_KILL, E_HURT, E_KIT, E_BOOM, E_BREAK, E_BOSS_COME, E_BOSS_DOWN, E_LEVEL_DOWN, E_GROAN, E_WAY, E_HOLD };
enum { W_LASER, W_TORPEDO, W_REVOLVER, W_RIFLE, W_HARPOON, W_PISTOL, W_CROSSBOW, W_SNOWBALL };

/* The events are shown as the picture they belong to is (it is drawn a moment behind the newest). */
#define BEHIND_MS 120
#define EVENTS 64
#define POPS 16

typedef struct { int present, hp, maxHp, ammo, rounds, reloading; u32 score; float mx, my; } Gamer;
typedef struct { int kind, player; float x, y; s32 value; u64 came; } Event;
typedef struct { float x, y; char text[16]; Rgba c; u64 at; } Pop;

static mutex_t huntLock;
static Gamer gamers[2];
static int flags = 0, weapon = W_CROSSBOW, bossHp = 0;
static u64 stateAt = 0;
static Event events[EVENTS];
static int eventN = 0;

static int on = 0, bases = 0;
static Pop pops[POPS];
static float hurtFlash = 0, boomFlash = 0;
static u64 bannerUntil = 0;
static char banner[64] = "", banner2[96] = "";
static Rgba bannerColour;
static u64 rumbleUntil[2];
static u64 flashAt[2], aimSaidAt[2], basesSaidAt = 0;
static float aimX[2], aimY[2];
static int aimOk[2];
static int shotsSince[2];
static u64 shookAt[2];
/* A test: both players played by the game ("worldbots.txt" beside it), shooting about the middle. */
static int bots = 0;
static u64 botNext[2];

static u32 be32(const u8 *p) { return ((u32)p[0] << 24) | ((u32)p[1] << 16) | ((u32)p[2] << 8) | p[3]; }
static float bef(const u8 *p) { u32 v = be32(p); float f; memcpy(&f, &v, 4); return f; }

/* The game's state after a frame (the World's network thread). */
void worldHunt(const u8 *p, int n) {
    const u8 *end = p + n;
    if (n < 3 + 2 * 18 + 2) return;
    LWP_MutexLock(huntLock);
    flags = p[1];
    weapon = p[2];
    p += 3;
    for (int i = 0; i < 2; i++) {
        Gamer *g = &gamers[i];
        g->present = p[0]; g->hp = p[1]; g->maxHp = p[2]; g->ammo = p[3]; g->rounds = p[4]; g->reloading = p[5];
        g->score = be32(p + 6);
        g->mx = bef(p + 10); g->my = bef(p + 14);
        p += 18;
        shotsSince[i] = 0;
    }
    bossHp = p[0];
    int count = p[1];
    p += 2;
    u64 now = nowMs();
    for (int k = 0; k < count && p + 14 <= end; k++, p += 14) {
        if (eventN >= EVENTS) break;
        Event *e = &events[eventN++];
        e->kind = p[0]; e->player = p[1];
        e->x = bef(p + 2); e->y = bef(p + 6);
        e->value = (s32)be32(p + 10);
        e->came = now;
    }
    stateAt = now;
    LWP_MutexUnlock(huntLock);
}

static void pop(float x, float y, const char *text, Rgba c) {
    int best = 0;
    for (int i = 1; i < POPS; i++) if (pops[i].at < pops[best].at) best = i;
    pops[best].x = x; pops[best].y = y; pops[best].c = c; pops[best].at = nowMs();
    snprintf(pops[best].text, sizeof pops[best].text, "%s", text);
}

static void say2(const char *big, const char *small, Rgba c, int ms) {
    snprintf(banner, sizeof banner, "%s", big ? big : "");
    snprintf(banner2, sizeof banner2, "%s", small ? small : "");
    bannerColour = c;
    bannerUntil = nowMs() + ms;
}

static int shotSound(void) {
    switch (weapon) {
    case W_LASER: return LASER;
    case W_TORPEDO: return TORPEDO;
    case W_HARPOON: case W_CROSSBOW: return TWANG;
    case W_SNOWBALL: return THROW;
    default: return SHOT;
    }
}

static void tell(const char *line) { worldSay(line); }

void huntInit(void) {
    LWP_MutexInit(&huntLock, false);
    worldInit();
    worldAlso("H");
    FILE *f = fopen(gameFile("bases.txt"), "r");
    if (f) { bases = 1; fclose(f); }
    f = fopen(gameFile("worldbots.txt"), "r");
    if (f) { bots = 1; fclose(f); }
    for (int i = 0; i < 2; i++) { aimX[i] = W / 2; aimY[i] = H / 2; }
}

void huntStart(int start) {
    on = start;
    TvBox all = { 0, 0, W, H };
    linkWantPlans(!start);
    worldWant(start, 0, start ? linkSender() : 0, all, 0, 0);
    if (start) say2("Attacca World", say("Shoot what comes at you!", "\xad" "Dispara a lo que viene!"), rgba(1, 0.85f, 0.4f, 1), 2500);
}

/* What happened, as the picture it belongs to shows. */
static void showEvents(void) {
    u64 now = nowMs();
    Event due[EVENTS];
    int n = 0;
    LWP_MutexLock(huntLock);
    int keep = 0;
    for (int i = 0; i < eventN; i++) {
        if (now - events[i].came >= BEHIND_MS) due[n++] = events[i];
        else events[keep++] = events[i];
    }
    eventN = keep;
    LWP_MutexUnlock(huntLock);
    for (int i = 0; i < n; i++) {
        Event *e = &due[i];
        float pan = e->x >= 0 ? e->x : 0.5f;
        float sx = e->x * W, sy = e->y * H;
        char t[16];
        switch (e->kind) {
        case E_EMPTY: break; /* (clicked here already) */
        case E_RELOAD: play(RELOAD, pan, 0.8f); break;
        case E_HIT: play(HIT, pan, 0.7f); break;
        case E_KILL:
            play(KILL, pan, 0.9f);
            snprintf(t, sizeof t, "+%d", (int)e->value);
            if (e->x >= 0) pop(sx, sy, t, e->player == 1 ? rgba(0.5f, 0.8f, 1, 1) : rgba(1, 0.85f, 0.4f, 1));
            break;
        case E_HURT:
            play(HURT, e->player == 1 ? 0.7f : 0.3f, 1);
            hurtFlash = 1;
            if (e->player < 2) rumbleUntil[e->player] = now + 250;
            break;
        case E_KIT:
            play(KIT, pan, 1);
            if (e->x >= 0) pop(sx, sy, e->value > 1 ? "+2" : "+1", rgba(1, 0.35f, 0.35f, 1));
            break;
        case E_BOOM: play(SMASH, pan, 1); boomFlash = 1; for (int k = 0; k < 2; k++) rumbleUntil[k] = now + 300; break;
        case E_BREAK: play(SMASH, pan, 0.8f); break;
        case E_BOSS_COME:
            play(ROAR, pan, 1);
            say2(say("The boss!", "\xad" "El jefe!"), NULL, rgba(1, 0.4f, 0.3f, 1), 2200);
            break;
        case E_BOSS_DOWN:
            play(BELL, 0.5f, 1);
            say2(say("Boss down!", "\xad" "Jefe abatido!"), NULL, rgba(0.5f, 1, 0.6f, 1), 2500);
            break;
        case E_LEVEL_DOWN:
            play(ROAR, 0.5f, 0.6f);
            say2(say("Fallen!", "\xad" "Ca\xa1" "dos!"), say("The song again from its start", "La canci\xa2n otra vez desde el principio"), rgba(1, 0.35f, 0.3f, 1), 2600);
            linkRestart();
            break;
        case E_GROAN: play(GROAN1 + (e->value % 3), pan, 0.7f); break;
        case E_WAY:
            play(BELL, 0.5f, 1);
            say2(say("On to another song", "A otra canci\xa2n"), NULL, rgba(0.5f, 1, 0.6f, 1), 2000);
            linkGo(e->value);
            break;
        case E_HOLD:
            say2(say("Hold on!", "\xad" "Aguanta!"), say("The base holds: the song goes back", "La base resiste: la canci\xa2n vuelve atr\xa0s"), rgba(1, 0.85f, 0.4f, 1), 2200);
            linkHold(e->value);
            break;
        }
    }
}

static void shootAt(int i, float x, float y, Gamer *g) {
    char line[64];
    u64 now = nowMs();
    int ammo = g->ammo - shotsSince[i];
    if (!g->present || (g->hp > 0 && !g->reloading && ammo > 0)) {
        play(shotSound(), x / W, 1);
        flashAt[i] = now;
        shotsSince[i]++;
        rumbleUntil[i] = now + 60;
    } else if (g->hp > 0) play(EMPTY, x / W, 1);
    snprintf(line, sizeof line, "ATVH shot %d %.4f %.4f %ld", i, x / W, y / H, (long)worldShownAt());
    tell(line);
}

static void readRemotes(void) {
    WPAD_ScanPads();
    u64 now = nowMs();
    Gamer g[2];
    LWP_MutexLock(huntLock);
    memcpy(g, gamers, sizeof g);
    LWP_MutexUnlock(huntLock);
    char line[64];
    for (int i = 0; i < 2; i++) {
        WPADData *d = WPAD_Data(i);
        u32 down = WPAD_ButtonsDown(i);
        aimOk[i] = d && d->ir.valid;
        if (aimOk[i]) { aimX[i] = d->ir.x; aimY[i] = d->ir.y; }
        if (bots) {
            d = NULL;
            down = 0;
            aimOk[i] = 1;
            if (now > botNext[i]) {
                botNext[i] = now + 300 + rand() % 400;
                aimX[i] = W * (0.3f + 0.4f * (rand() % 1000) / 1000.0f);
                aimY[i] = H * (0.35f + 0.3f * (rand() % 1000) / 1000.0f);
                down = (g[i].present && g[i].ammo - shotsSince[i] <= 0) ? WPAD_BUTTON_A : WPAD_BUTTON_B;
                if (g[i].present && g[i].hp == 0) down = WPAD_BUTTON_A;
            }
        }
        if (down & WPAD_BUTTON_MINUS) {
            bases = !bases;
            if (bases) { FILE *f = fopen(gameFile("bases.txt"), "w"); if (f) fclose(f); }
            else remove(gameFile("bases.txt"));
            say2(bases ? say("Play: by bases", "Juego: por bases") : say("Play: by song", "Juego: por canci\xa2n"), NULL, bases ? rgba(0.5f, 1, 0.6f, 1) : rgba(1, 0.85f, 0.4f, 1), 1800);
            basesSaidAt = 0;
        }
        if (down & WPAD_BUTTON_PLUS) linkToggle();
        int fire = (down & (WPAD_BUTTON_B | WPAD_NUNCHUK_BUTTON_Z)) != 0;
        int reload = (down & (WPAD_BUTTON_A | WPAD_NUNCHUK_BUTTON_C)) != 0;
        if (d) {
            float gf = sqrtf(d->gforce.x * d->gforce.x + d->gforce.y * d->gforce.y + d->gforce.z * d->gforce.z);
            if (gf > 2.4f && now - shookAt[i] > 500) { shookAt[i] = now; reload = 1; }
        }
        /* A fallen player back with A while the other stands. */
        if (g[i].present && g[i].hp == 0 && reload) {
            snprintf(line, sizeof line, "ATVH join %d", i);
            tell(line);
            continue;
        }
        if (fire) {
            if (aimOk[i]) shootAt(i, aimX[i], aimY[i], &g[i]);
            else reload = 1; /* (off the screen: reload, as a gun does) */
        }
        if (reload && g[i].present) {
            snprintf(line, sizeof line, "ATVH reload %d", i);
            tell(line);
        }
        /* Where it points, now and then (the weapon follows). */
        if (aimOk[i] && g[i].present && now - aimSaidAt[i] > 120) {
            aimSaidAt[i] = now;
            snprintf(line, sizeof line, "ATVH aim %d %.3f %.3f", i, aimX[i] / W, aimY[i] / H);
            tell(line);
        }
    }
    if (now - basesSaidAt > 3000) {
        basesSaidAt = now;
        tell(bases ? "ATVH bases 1" : "ATVH bases 0");
    }
    for (int i = 0; i < 2; i++) WPAD_Rumble(i, now < rumbleUntil[i]);
}

/* ---------- Drawing ---------- */

static void heart(float x, float y, float r, Rgba c) {
    disc(x - r * 0.5f, y, r * 0.6f, c, c);
    disc(x + r * 0.5f, y, r * 0.6f, c, c);
    flatEnsure();
    GX_Begin(GX_TRIANGLES, GX_VTXFMT0, 3);
    vtx(x - r * 1.05f, y + r * 0.2f, c);
    vtx(x + r * 1.05f, y + r * 0.2f, c);
    vtx(x, y + r * 1.3f, c);
    GX_End();
}

static void sight(float x, float y, Rgba c, float kick) {
    float r = 16 + kick * 8;
    ring(x, y, r, 3, c);
    rect(x - r - 8, y - 1.5f, x - r + 6, y + 1.5f, c, c);
    rect(x + r - 6, y - 1.5f, x + r + 8, y + 1.5f, c, c);
    rect(x - 1.5f, y - r - 8, x + 1.5f, y - r + 6, c, c);
    rect(x - 1.5f, y + r - 6, x + 1.5f, y + r + 8, c, c);
    disc(x, y, 2.5f, c, c);
}

static void drawHud(const State *s, int known) {
    u64 now = nowMs();
    Gamer g[2];
    int bh, fl;
    LWP_MutexLock(huntLock);
    memcpy(g, gamers, sizeof g);
    bh = bossHp; fl = flags;
    LWP_MutexUnlock(huntLock);
    begin2D();
    /* A hit taken: red at the edges; a barrel going up: a flash. */
    if (hurtFlash > 0.01f) {
        Rgba red = rgba(0.9f, 0, 0, 0.45f * hurtFlash), none = rgba(0.9f, 0, 0, 0);
        rect(0, 0, W, 60, red, none);
        rect(0, H - 60, W, H, none, red);
        hurtFlash *= 0.9f;
    }
    if (boomFlash > 0.01f) { rect(0, 0, W, H, rgba(1, 0.8f, 0.4f, 0.5f * boomFlash), rgba(1, 0.6f, 0.2f, 0.4f * boomFlash)); boomFlash *= 0.88f; }
    /* The muzzles' flash, where Attacca says they are. */
    for (int i = 0; i < 2; i++) {
        float k = 1 - (now - flashAt[i]) / 90.0f;
        if (k > 0 && g[i].mx >= 0) {
            Rgba c = weapon == W_LASER ? rgba(0.3f, 0.95f, 1, k) : rgba(1, 0.85f, 0.45f, k);
            disc(g[i].mx * W, g[i].my * H, 26 * k + 6, c, alpha(c, 0));
        }
    }
    /* The boss's strength. */
    if ((fl & 2) && bh > 0) {
        float w = W * 0.5f, x0 = (W - w) / 2;
        box(x0 - 4, 22, x0 + w + 4, 40, 6, rgba(0, 0, 0, 0.55f));
        rect(x0, 26, x0 + w * bh / 255.0f, 36, rgba(1, 0.35f, 0.25f, 1), rgba(0.7f, 0.1f, 0.1f, 1));
        textShadowCentred(W / 2, 44, 1, rgba(1, 0.8f, 0.7f, 1), say("BOSS", "JEFE"));
    }
    /* Each player: lives, rounds, score (the first on the left, the second on the right). */
    for (int i = 0; i < 2; i++) {
        Rgba pc = i ? rgba(0.45f, 0.75f, 1, 1) : rgba(1, 0.8f, 0.35f, 1);
        float x0 = i ? W - 230 : 20, y0 = H - 66;
        if (!g[i].present) {
            textShadow(x0, y0 + 20, 1, alpha(pc, 0.6f + 0.3f * sinf(now / 300.0f)), i ? say("2P: press B", "2J: pulsa B") : say("1P: press B", "1J: pulsa B"));
            continue;
        }
        box(x0 - 8, y0 - 8, x0 + 218, y0 + 56, 10, rgba(0, 0, 0, 0.45f));
        char t[32];
        snprintf(t, sizeof t, "%s %u", i ? "2P" : "1P", (unsigned)g[i].score);
        textShadow(x0, y0, 1.25f, pc, t);
        for (int h = 0; h < g[i].maxHp && h < 10; h++) heart(x0 + 10 + h * 22, y0 + 30, 8, h < g[i].hp ? rgba(1, 0.2f, 0.25f, 1) : rgba(0.3f, 0.3f, 0.3f, 0.8f));
        int ammo = g[i].ammo - shotsSince[i];
        if (ammo < 0) ammo = 0;
        for (int a = 0; a < g[i].rounds && a < 14; a++) {
            float ax = x0 + 130 + a * 6;
            rect(ax, y0 + 22, ax + 4, y0 + 42, a < ammo ? rgba(1, 0.85f, 0.4f, 1) : rgba(0.3f, 0.3f, 0.3f, 0.7f), a < ammo ? rgba(0.7f, 0.5f, 0.2f, 1) : rgba(0.2f, 0.2f, 0.2f, 0.7f));
        }
        if (g[i].hp == 0) textShadow(x0, y0 - 26, 1, rgba(1, 0.4f, 0.4f, 1), say("Down: A to come back", "Ca\xa1" "do: A para volver"));
        else if (g[i].reloading) textShadow(x0, y0 - 26, 1, pc, say("Reloading...", "Recargando..."));
        else if (ammo == 0) textShadow(x0, y0 - 26, 1, rgba(1, 0.5f, 0.4f, 0.6f + 0.4f * sinf(now / 120.0f)), say("Reload! (A or shake)", "\xadRecarga! (A o agita)"));
    }
    /* The sights. */
    for (int i = 0; i < 2; i++) if (aimOk[i]) {
        float kick = fmaxf(0, 1 - (now - flashAt[i]) / 150.0f);
        sight(aimX[i], aimY[i], i ? rgba(0.45f, 0.75f, 1, 0.9f) : rgba(1, 0.8f, 0.35f, 0.9f), kick);
    }
    /* Points and lives rising where they were won. */
    for (int k = 0; k < POPS; k++) {
        if (!pops[k].at) continue;
        float t = (now - pops[k].at) / 900.0f;
        if (t >= 1) continue;
        textShadowCentred(pops[k].x, pops[k].y - 40 * t, 1.3f, alpha(pops[k].c, 1 - t * t), pops[k].text);
    }
    if (now < bannerUntil) {
        float a = fminf(1, (bannerUntil - now) / 400.0f);
        textShadowCentred(W / 2, 150, 2.4f, alpha(bannerColour, a), banner);
        if (banner2[0]) textShadowCentred(W / 2, 200, 1.1f, alpha(rgba(1, 1, 1, 1), a), banner2);
    }
    if (known && !s->playing) textShadowCentred(W / 2, H / 2 - 10, 2, rgba(1, 1, 1, 0.85f), say("Paused (+)", "En pausa (+)"));
    if (bases) textShadow(20, 16, 0.9f, rgba(0.5f, 1, 0.6f, 0.8f), say("By bases (-)", "Por bases (-)"));
}

static void drawWaiting(const State *s, int known) {
    begin2D();
    rect(0, 0, W, H, rgba(0.05f, 0.06f, 0.12f, 1), rgba(0.12f, 0.06f, 0.08f, 1));
    textShadowCentred(W / 2, 120, 2.6f, rgba(1, 0.8f, 0.35f, 1), "Attacca'em'up");
    const char *what;
    if (linkStatus() < 0) what = say("No network", "Sin red");
    else if (!known) what = say("Waiting for Attacca to play...", "Esperando a que Attacca suene...");
    else what = say("Attacca World is coming...", "Llega Attacca World...");
    textShadowCentred(W / 2, 220, 1.2f, rgba(1, 1, 1, 0.9f), what);
    char t[64];
    snprintf(t, sizeof t, "%s %s", say("This Wii:", "Esta Wii:"), linkAddress());
    textShadowCentred(W / 2, 270, 1, rgba(1, 1, 1, 0.6f), t);
    textShadowCentred(W / 2, 330, 1, rgba(1, 1, 1, 0.6f), say("2: the street game", "2: el juego de la calle"));
}

void huntFrame(void) {
    State s;
    u64 at;
    int known = linkState(&s, &at);
    /* (The sender may change: the World follows it.) */
    TvBox all = { 0, 0, W, H };
    worldWant(1, 0, linkSender(), all, 0, 0);
    readRemotes();
    showEvents();
    gfxClearColour(rgba(0, 0, 0, 1));
    int drawn = worldPaint(all);
    gfxFormats();
    GX_SetNumChans(1);
    GX_SetNumTevStages(1);
    GX_SetBlendMode(GX_BM_BLEND, GX_BL_SRCALPHA, GX_BL_INVSRCALPHA, GX_LO_CLEAR);
    if (drawn) drawHud(&s, known);
    else drawWaiting(&s, known);
}
