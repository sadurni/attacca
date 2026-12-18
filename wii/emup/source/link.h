/* Attacca'em'up's link with Attacca on the home network (link.c). */
#ifndef LINK_H
#define LINK_H

#include "emup.h"

/* What plays, as Attacca sends it a few times a second (as to Attacca TV). */
typedef struct {
    char title[80], artist[80];
    long positionMs, durationMs;
    int playing;
    float energy, positivity, bpm;
} State;

/* One monster (or first-aid kit) of a level: when (ms from the song's start), what, where, how fierce, how many. */
enum { WALKER = 1, RUNNER = 2, LEAPER = 3, BOSS = 4, HEALTH = 5 };
typedef struct { u32 at; u8 kind, lane, strength, count; } Ev;

enum { STREET = 0, CRYPT = 1 };

/* One way on: the song [offset] ahead in Attacca's list, which way, how lively (0 ... 1), its title. */
enum { ONWARD = 0, CALMER = 1, FIERCER = 2 };
typedef struct { int offset, kind; float energy; char title[64]; } Way;

/* A song's level, as Attacca worked it out (TvGame.kt in Attacca's core). */
typedef struct {
    char title[72];
    s32 zero;          /* the state's position at the song's start */
    u32 length;
    int place, world;
    Rgba col[7];       /* sky top, sky bottom, far, middle, near, accent, light */
    float night, storm, rain, bpm, energy;
    s32 peak, bossAt;
    int loudN;
    u8 *loud;          /* every 250 ms */
    int evN;
    Ev *ev;
    int festive, kings, show;   /* the festive days: FEST_* (0 none), the Three Kings, a new year's night */
    int wayN;                   /* the ways on from a base (the game by bases): songs coming in Attacca's list */
    Way way[3];
} Plan;

enum { FEST_CHRISTMAS = 1, FEST_ORTHODOX = 2, FEST_DIWALI = 3, FEST_EID = 4, FEST_LUNAR = 5, FEST_SHOGATSU = 6 };

void linkInit(void);
/* 0 starting, 1 ready, -1 no network. */
int linkStatus(void);
const char *linkAddress(void);
/* What plays now, and whether it is known (came lately). */
int linkState(State *out, u64 *atMs);
/* Whether the connection that brings the levels is open. */
int linkConnected(void);
/* A level newly come (now the caller's), or NULL. */
Plan *linkTakePlan(void);
void planFree(Plan *p);
/* The song again from its start (both players fell). */
void linkRestart(void);
/* Attacca's play / pause (the music stopping stops the game). */
void linkToggle(void);
/* By bases: the song [offset] ahead in Attacca's list next, now (a way on chosen). */
void linkGo(int offset);
/* By bases: back to [ms] of the song (its base holds out and the song is nearly over). */
void linkHold(long ms);

/* Whether the levels come (the street game) or not (the game in the World brings its own). */
void linkWantPlans(int on);
/* Who sends what plays (network order), 0 none yet. */
u32 linkSender(void);

#endif
