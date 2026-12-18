/*
 * Attacca'em'up and Attacca: what plays comes as UDP datagrams to port 4790 (as to Attacca TV); the
 * levels come over a TCP connection to the one that sends it (port 4792, the World's), this side
 * saying "ATVW <width> 480 2 G 0 0": each song's plan once, deflated (see TvGame.kt and TvWorld.kt
 * in Attacca's core). "ATV1 HELLO", "ATV1 CMD restart <n>" and, by bases, "ATV1 CMD go <n> <offset>"
 * and "ATV1 CMD hold <n> <ms>" go to port 4791.
 */
#include "link.h"
#include "inflate.h"
#include <network.h>
#include <ogc/lwp.h>
#include <ogc/mutex.h>
#include <ogc/lwp_watchdog.h>
#include <malloc.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>

#define STATE_PORT 4790
#define COMMAND_PORT 4791
#define WORLD_PORT 4792
#define STALE_MS 3000

enum { PACKED = 5, SLICE = 6, GAME = 9 };

static mutex_t lock;
static State st;
static u64 stAt = 0;
static int haveState = 0;
static u32 sender = 0;
/* Whether the levels' connection is wanted (not while the game plays in the World, which has its own). */
static volatile int plansWanted = 1;
static volatile s32 plansConn = -1;
static char myIp[16] = "";
static volatile int status = 0;
static volatile int connected = 0;
static s32 sendSock = -1;
static u32 broadcast = 0;
static u32 number = 0;
static Plan *fresh = NULL;

u64 nowMs(void) { return ticks_to_millisecs(gettime()); }

static void parseState(char *t, State *out) {
    State s;
    memset(&s, 0, sizeof s);
    s.energy = s.positivity = -1;
    char *line = strtok(t, "\n");
    while (line) {
        if (line[0] && line[1] == '=') {
            const char *v = line + 2;
            switch (line[0]) {
            case 't': snprintf(s.title, sizeof s.title, "%s", v); break;
            case 'a': snprintf(s.artist, sizeof s.artist, "%s", v); break;
            case 'p': s.positionMs = atol(v); break;
            case 'd': s.durationMs = atol(v); break;
            case 's': s.playing = atoi(v); break;
            case 'e': s.energy = atof(v); break;
            case 'v': s.positivity = atof(v); break;
            case 'b': s.bpm = atof(v); break;
            }
        }
        line = strtok(NULL, "\n");
    }
    *out = s;
}

static void sendTo(u32 ip, const char *text) {
    if (sendSock < 0) return;
    struct sockaddr_in to;
    memset(&to, 0, sizeof to);
    /* (The Wii's network takes addresses of 8 bytes.) */
    to.sin_len = 8;
    to.sin_family = AF_INET;
    to.sin_port = htons(COMMAND_PORT);
    to.sin_addr.s_addr = ip;
    net_sendto(sendSock, text, strlen(text), 0, (struct sockaddr *)&to, 8);
}

static void *stateLoop(void *arg) {
    char mask[16], gw[16];
    if (if_config(myIp, mask, gw, TRUE, 20) < 0) { status = -1; return NULL; }
    s32 s = net_socket(AF_INET, SOCK_DGRAM, IPPROTO_IP);
    struct sockaddr_in a;
    memset(&a, 0, sizeof a);
    a.sin_family = AF_INET;
    a.sin_port = htons(STATE_PORT);
    a.sin_addr.s_addr = INADDR_ANY;
    if (s < 0 || net_bind(s, (struct sockaddr *)&a, sizeof a) < 0) { status = -1; return NULL; }
    broadcast = inet_addr(myIp) | ~inet_addr(mask);
    sendSock = net_socket(AF_INET, SOCK_DGRAM, IPPROTO_IP);
    if (sendSock >= 0) {
        int one = 1;
        net_setsockopt(sendSock, SOL_SOCKET, SO_BROADCAST, &one, sizeof one);
        struct sockaddr_in mine;
        memset(&mine, 0, sizeof mine);
        mine.sin_len = 8;
        mine.sin_family = AF_INET;
        mine.sin_port = htons(COMMAND_PORT + 3);
        mine.sin_addr.s_addr = INADDR_ANY;
        net_bind(sendSock, (struct sockaddr *)&mine, 8);
    }
    status = 1;
    static char buf[17 * 1024];
    for (;;) {
        struct sockaddr_in from;
        memset(&from, 0, sizeof from);
        from.sin_len = 8;
        socklen_t fromLen = sizeof from;
        s32 n = net_recvfrom(s, buf, sizeof buf - 1, 0, (struct sockaddr *)&from, &fromLen);
        if (n <= 5) continue;
        buf[n] = 0;
        if (strncmp(buf, "ATV1\n", 5) != 0) continue;
        State f;
        parseState(buf + 5, &f);
        LWP_MutexLock(lock);
        st = f;
        stAt = nowMs();
        haveState = 1;
        if (from.sin_addr.s_addr != 0 && from.sin_addr.s_addr != 0xFFFFFFFF) sender = from.sin_addr.s_addr;
        LWP_MutexUnlock(lock);
    }
    return NULL;
}

/* ---------- The levels ---------- */

static u32 be32(const u8 *p) { return ((u32)p[0] << 24) | ((u32)p[1] << 16) | ((u32)p[2] << 8) | p[3]; }
static u16 be16(const u8 *p) { return (u16)((p[0] << 8) | p[1]); }
static float bef(const u8 *p) { u32 v = be32(p); float f; memcpy(&f, &v, 4); return f; }

void planFree(Plan *p) {
    if (!p) return;
    free(p->loud);
    free(p->ev);
    free(p);
}

static Plan *readPlan(const u8 *p, const u8 *end) {
    if (p + 10 > end || p[0] != 1) return NULL;
    Plan *pl = calloc(1, sizeof *pl);
    if (!pl) return NULL;
    p++;
    pl->zero = (s32)be32(p); p += 4;
    pl->length = be32(p); p += 4;
    int tn = *p++;
    if (p + tn + 2 + 21 + 20 + 8 + 2 > end) goto bad;
    if (tn > 71) tn = 71;
    memcpy(pl->title, p, tn);
    pl->title[tn] = 0;
    p += tn;
    pl->place = *p++;
    pl->world = *p++;
    for (int i = 0; i < 7; i++, p += 3) { Rgba c = { p[0], p[1], p[2], 255 }; pl->col[i] = c; }
    pl->night = bef(p); pl->storm = bef(p + 4); pl->rain = bef(p + 8); pl->bpm = bef(p + 12); pl->energy = bef(p + 16);
    p += 20;
    pl->peak = (s32)be32(p); pl->bossAt = (s32)be32(p + 4);
    p += 8;
    pl->loudN = be16(p); p += 2;
    if (p + pl->loudN + 2 > end) goto bad;
    pl->loud = malloc(pl->loudN + 1);
    if (!pl->loud) goto bad;
    memcpy(pl->loud, p, pl->loudN);
    p += pl->loudN;
    pl->evN = be16(p); p += 2;
    if (p + pl->evN * 8 > end) pl->evN = (end - p) / 8;
    pl->ev = malloc(sizeof(Ev) * (pl->evN + 1));
    if (!pl->ev) goto bad;
    for (int i = 0; i < pl->evN; i++, p += 8) {
        pl->ev[i].at = be32(p);
        pl->ev[i].kind = p[4];
        pl->ev[i].lane = p[5];
        pl->ev[i].strength = p[6];
        pl->ev[i].count = p[7];
    }
    if (p + 3 <= end) { pl->festive = p[0]; pl->kings = p[1]; pl->show = p[2]; p += 3; }
    /* The ways on. */
    if (p < end) {
        int n = *p++;
        for (int i = 0; i < n && p + 4 <= end; i++) {
            int tl = p[3];
            if (p + 4 + tl > end) break;
            if (pl->wayN < 3) {
                Way *w = &pl->way[pl->wayN++];
                w->offset = p[0];
                w->kind = p[1];
                w->energy = p[2] / 255.0f;
                int k = tl > 63 ? 63 : tl;
                memcpy(w->title, p + 4, k);
                w->title[k] = 0;
            }
            p += 4 + tl;
        }
    }
    return pl;
bad:
    planFree(pl);
    return NULL;
}

static u8 *joined = NULL;
static int joinedLength = 0;

static void handle(u8 *msg, int length) {
    int type = msg[0];
    const u8 *p = msg + 1, *end = msg + length;
    if (type == PACKED && length > 5) {
        int whole = (int)be32(p);
        if (whole <= 0 || whole > 4 * 1024 * 1024) return;
        u8 *out = malloc(whole);
        if (!out) return;
        if (inflateRaw(p + 4, length - 5, out, whole) == whole) handle(out, whole);
        free(out);
    } else if (type == SLICE && length > 9) {
        int whole = (int)be32(p), at = (int)be32(p + 4), n = length - 9;
        if (whole <= 0 || whole > 4 * 1024 * 1024 || at < 0 || at + n > whole) return;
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
    } else if (type == GAME) {
        Plan *pl = readPlan(p, end);
        if (!pl) return;
        LWP_MutexLock(lock);
        planFree(fresh);
        fresh = pl;
        LWP_MutexUnlock(lock);
    }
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

static void *planLoop(void *arg) {
    u8 head[4];
    u8 *buf = NULL;
    int room = 0;
    for (;;) {
        LWP_MutexLock(lock);
        u32 ip = sender;
        LWP_MutexUnlock(lock);
        if (status != 1 || !ip || !plansWanted) { usleep(300 * 1000); continue; }
        s32 s = net_socket(AF_INET, SOCK_STREAM, IPPROTO_IP);
        if (s < 0) { usleep(1000 * 1000); continue; }
        struct sockaddr_in to;
        memset(&to, 0, sizeof to);
        to.sin_len = 8;
        to.sin_family = AF_INET;
        to.sin_port = htons(WORLD_PORT);
        to.sin_addr.s_addr = ip;
        if (net_connect(s, (struct sockaddr *)&to, 8) < 0) {
            net_close(s);
            usleep(1500 * 1000);
            continue;
        }
        char line[64];
        snprintf(line, sizeof line, "ATVW %d 480 2 G 0 0\n", (int)(W + 0.5f));
        net_send(s, line, strlen(line), 0);
        connected = 1;
        plansConn = s;
        for (;;) {
            if (!readAll(s, head, 4)) break;
            int n = (int)be32(head);
            if (n <= 0 || n > 4 * 1024 * 1024) break;
            if (n > room) {
                free(buf);
                room = n + 4096;
                buf = malloc(room);
                if (!buf) { room = 0; break; }
            }
            if (!readAll(s, buf, n)) break;
            handle(buf, n);
        }
        connected = 0;
        plansConn = -1;
        net_close(s);
        free(joined);
        joined = NULL;
        usleep(500 * 1000);
    }
    return NULL;
}

/* While nobody sends: "here I am", now and then (from the state thread's socket). */
static void *helloLoop(void *arg) {
    for (;;) {
        usleep(2000 * 1000);
        if (status != 1) continue;
        LWP_MutexLock(lock);
        int known = haveState && nowMs() - stAt < STALE_MS;
        LWP_MutexUnlock(lock);
        if (!known) sendTo(0xFFFFFFFF, "ATV1 HELLO");
    }
    return NULL;
}

void linkWantPlans(int on) {
    plansWanted = on;
    s32 c = plansConn;
    if (!on && c >= 0) net_shutdown(c, 2);
}

u32 linkSender(void) {
    LWP_MutexLock(lock);
    u32 ip = sender;
    LWP_MutexUnlock(lock);
    return ip;
}

void linkInit(void) {
    LWP_MutexInit(&lock, false);
    lwp_t a, b, c;
    LWP_CreateThread(&a, stateLoop, NULL, NULL, 32 * 1024, 50);
    LWP_CreateThread(&b, planLoop, NULL, NULL, 32 * 1024, 45);
    LWP_CreateThread(&c, helloLoop, NULL, NULL, 16 * 1024, 30);
}

int linkStatus(void) { return status; }
const char *linkAddress(void) { return myIp; }
int linkConnected(void) { return connected; }

int linkState(State *out, u64 *atMs) {
    LWP_MutexLock(lock);
    *out = st;
    *atMs = stAt;
    int known = haveState && nowMs() - stAt < STALE_MS;
    LWP_MutexUnlock(lock);
    return known;
}

Plan *linkTakePlan(void) {
    LWP_MutexLock(lock);
    Plan *p = fresh;
    fresh = NULL;
    LWP_MutexUnlock(lock);
    return p;
}

static void command(const char *what, long arg, int withArg) {
    char t[64];
    if (number == 0) number = (u32)(gettime() % 100000) + 1;
    if (withArg) snprintf(t, sizeof t, "ATV1 CMD %s %u %ld", what, (unsigned)number++, arg);
    else snprintf(t, sizeof t, "ATV1 CMD %s %u", what, (unsigned)number++);
    LWP_MutexLock(lock);
    u32 ip = sender;
    LWP_MutexUnlock(lock);
    /* Straight, and to the whole home network (in case that way does not get through). */
    if (ip) sendTo(ip, t);
    if (broadcast) sendTo(broadcast, t);
    sendTo(0xFFFFFFFF, t);
}

void linkRestart(void) { command("restart", 0, 0); }
void linkToggle(void) { command("toggle", 0, 0); }
void linkGo(int offset) { command("go", offset, 1); }
void linkHold(long ms) { command("hold", ms < 0 ? 0 : ms, 1); }
