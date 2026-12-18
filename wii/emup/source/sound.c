/*
 * Attacca'em'up's sounds, made here at the start (no recordings): shots, an empty click, reloading,
 * hits, monsters groaning and falling, the boss's roar, a player hurt, a first-aid kit, glass
 * breaking, a crate smashed, a prize; and for the game in the World, the other weapons' shots (a
 * laser, a torpedo, a bow's string, a snowball thrown). The music
 * comes from Attacca (the computer or the phone); these come from the TV.
 */
#include "sound.h"
#include <gccore.h>
#include <asndlib.h>
#include <malloc.h>
#include <math.h>
#include <stdlib.h>
#include <string.h>

#define RATE 32000

typedef struct { s16 *pcm; int bytes; } Sound;
static Sound sounds[SOUNDS];
static u32 seed = 12345;

static float noise(void) {
    seed = seed * 1664525u + 1013904223u;
    return ((seed >> 9) & 0x7FFF) / 16384.0f - 1.0f;
}

static s16 *make(Sound *s, float seconds) {
    int n = (int)(RATE * seconds);
    s->bytes = (n * 2 + 31) & ~31;
    s->pcm = memalign(32, s->bytes);
    memset(s->pcm, 0, s->bytes);
    return s->pcm;
}

static s16 clip(float v) {
    if (v > 1) v = 1;
    if (v < -1) v = -1;
    return (s16)(v * 30000);
}

static void done(Sound *s) { DCFlushRange(s->pcm, s->bytes); }

static float saw(float phase) { return 2 * (phase - floorf(phase)) - 1; }

static void shot(void) {
    s16 *o = make(&sounds[SHOT], 0.32f);
    float low = 0, ph = 0;
    for (int i = 0; i < RATE * 0.32f; i++) {
        float t = (float)i / RATE;
        low += (noise() - low) * 0.35f;
        ph += (90 - 40 * t) / RATE;
        float v = low * expf(-t * 22) * 1.3f + sinf(ph * 2 * M_PI) * expf(-t * 14) * 0.9f + noise() * expf(-t * 90) * 0.5f;
        o[i] = clip(v);
    }
    done(&sounds[SHOT]);
}

static void click(Sound *s, float seconds, float at2) {
    s16 *o = make(s, seconds);
    for (int i = 0; i < RATE * seconds; i++) {
        float t = (float)i / RATE;
        float v = noise() * expf(-t * 300) * 0.8f + sinf(t * 2 * M_PI * 2400) * expf(-t * 120) * 0.3f;
        if (at2 > 0 && t >= at2) {
            float u = t - at2;
            v += noise() * expf(-u * 250) * 0.7f + sinf(u * 2 * M_PI * 1700) * expf(-u * 30) * 0.35f;
        }
        o[i] = clip(v);
    }
    done(s);
}

static void thud(void) {
    s16 *o = make(&sounds[HIT], 0.16f);
    float low = 0;
    for (int i = 0; i < RATE * 0.16f; i++) {
        float t = (float)i / RATE;
        low += (noise() - low) * 0.2f;
        o[i] = clip(sinf(t * 2 * M_PI * (140 - 300 * t)) * expf(-t * 30) * 0.8f + low * expf(-t * 25) * 1.2f);
    }
    done(&sounds[HIT]);
}

static void splat(void) {
    s16 *o = make(&sounds[KILL], 0.55f);
    float low = 0, ph = 0;
    for (int i = 0; i < RATE * 0.55f; i++) {
        float t = (float)i / RATE;
        low += (noise() - low) * 0.12f;
        ph += (260 * expf(-t * 4) + 60) / RATE;
        o[i] = clip(saw(ph) * expf(-t * 6) * 0.45f + low * expf(-t * 9) * 1.4f);
    }
    done(&sounds[KILL]);
}

/* A resonance of the throat (a two-pole band-pass at [f] Hz, [bw] Hz wide). */
typedef struct { float a1, a2, g, y1, y2; } Reso;

static void resoSet(Reso *r, float f, float bw) {
    float rr = expf(-M_PI * bw / RATE), th = 2 * M_PI * f / RATE;
    r->a1 = 2 * rr * cosf(th);
    r->a2 = -rr * rr;
    r->g = 1 - rr;
}

static float resoRun(Reso *r, float x) {
    float y = r->g * x + r->a1 * r->y1 + r->a2 * r->y2;
    r->y2 = r->y1;
    r->y1 = y;
    return y;
}

/* A groan: a voice from deep in a rotten throat. Pulses of breath (a little uneven, rattling),
   shaped by the mouth from "oo" opening to "aa" and closing again, with air hissing through. */
static void groan(Sound *s, float pitch, float seconds, float rough) {
    s16 *o = make(s, seconds);
    float ph = 0, jit = 0, prev = 0;
    Reso f1 = { 0 }, f2 = { 0 }, f3 = { 0 };
    for (int i = 0; i < RATE * seconds; i++) {
        float t = (float)i / RATE, k = t / seconds;
        float env = fminf(t / 0.18f, 1) * fminf((seconds - t) / 0.35f, 1);
        env *= 0.75f + 0.25f * sinf(k * M_PI);
        /* The pitch: sagging, wavering, now and then catching. */
        if (i % 160 == 0) jit = noise() * 0.06f * (0.5f + rough);
        float f0 = pitch * (1.08f - 0.22f * k) * (1 + 0.05f * sinf(t * 2 * M_PI * 4.7f) + jit);
        ph += f0 / RATE;
        if (ph >= 1) ph -= 1;
        /* A breath pulse: quick to open, quicker to shut. */
        float pulse = ph < 0.4f ? sinf(ph / 0.4f * M_PI * 0.5f) : ph < 0.55f ? cosf((ph - 0.4f) / 0.15f * M_PI * 0.5f) : 0;
        float src = (pulse - prev) * 8;
        prev = pulse;
        /* The rattle: the voice breaking up some 30 times a second. */
        float rattle = 1 - rough * 0.7f * (0.5f + 0.5f * sinf(t * 2 * M_PI * (27 + 6 * sinf(t * 3))));
        src = src * rattle + noise() * (0.08f + 0.25f * rough) * (0.4f + pulse);
        /* The mouth: oo, opening to aa, back to oh. */
        float open = sinf(fminf(1, k * 1.4f) * M_PI) * 0.9f + 0.1f;
        resoSet(&f1, 300 + 420 * open, 90);
        resoSet(&f2, 750 + 450 * open, 130);
        resoSet(&f3, 2400, 220);
        float v = resoRun(&f1, src) * 1.0f + resoRun(&f2, src) * 0.55f + resoRun(&f3, src) * 0.18f;
        o[i] = clip(v * env * 2.2f);
    }
    done(s);
}

static void hurt(void) {
    s16 *o = make(&sounds[HURT], 0.4f);
    float low = 0;
    for (int i = 0; i < RATE * 0.4f; i++) {
        float t = (float)i / RATE;
        low += (noise() - low) * 0.25f;
        o[i] = clip(low * expf(-t * 10) * 1.2f + sinf(t * 2 * M_PI * (220 - 200 * t)) * expf(-t * 7) * 0.6f);
    }
    done(&sounds[HURT]);
}

static void kit(void) {
    s16 *o = make(&sounds[KIT], 0.5f);
    const float notes[3] = { 660, 880, 1320 };
    for (int i = 0; i < RATE * 0.5f; i++) {
        float t = (float)i / RATE, v = 0;
        for (int k = 0; k < 3; k++) {
            float u = t - k * 0.09f;
            if (u > 0) v += sinf(u * 2 * M_PI * notes[k]) * expf(-u * 9) * 0.35f;
        }
        o[i] = clip(v);
    }
    done(&sounds[KIT]);
}

static void bell(void) {
    s16 *o = make(&sounds[BELL], 1.2f);
    for (int i = 0; i < RATE * 1.2f; i++) {
        float t = (float)i / RATE;
        o[i] = clip((sinf(t * 2 * M_PI * 110) + 0.5f * sinf(t * 2 * M_PI * 277) + 0.3f * sinf(t * 2 * M_PI * 413)) * expf(-t * 3) * 0.45f);
    }
    done(&sounds[BELL]);
}

/* Glass breaking: a crack, then bright bits tinkling down. */
static void glass(void) {
    s16 *o = make(&sounds[GLASS], 0.9f);
    float hi = 0;
    for (int i = 0; i < RATE * 0.9f; i++) {
        float t = (float)i / RATE;
        float n = noise();
        hi += (n - hi) * 0.9f;
        float v = (n - hi) * expf(-t * 30) * 1.1f;
        for (int k = 0; k < 7; k++) {
            float at = 0.03f + k * 0.09f + (k % 3) * 0.02f, u = t - at;
            if (u > 0) v += sinf(u * 2 * M_PI * (2600 + k * 530)) * expf(-u * 45) * 0.25f;
        }
        o[i] = clip(v);
    }
    done(&sounds[GLASS]);
}

/* A crate smashed: a woody crack and its splinters. */
static void smash(void) {
    s16 *o = make(&sounds[SMASH], 0.45f);
    float low = 0;
    for (int i = 0; i < RATE * 0.45f; i++) {
        float t = (float)i / RATE;
        low += (noise() - low) * 0.3f;
        float v = low * expf(-t * 14) * 1.3f + sinf(t * 2 * M_PI * (420 - 500 * t)) * expf(-t * 25) * 0.5f;
        if (t > 0.08f) v += noise() * expf(-(t - 0.08f) * 40) * 0.4f;
        o[i] = clip(v);
    }
    done(&sounds[SMASH]);
}

/* A prize: two bright notes. */
static void coin(void) {
    s16 *o = make(&sounds[COIN], 0.35f);
    for (int i = 0; i < RATE * 0.35f; i++) {
        float t = (float)i / RATE;
        float f = t < 0.07f ? 988 : 1319;
        o[i] = clip((sinf(t * 2 * M_PI * f) > 0 ? 0.3f : -0.3f) * expf(-t * 8));
    }
    done(&sounds[COIN]);
}

/* A laser: a bright tone falling fast, a little buzz. */
static void laser(void) {
    s16 *o = make(&sounds[LASER], 0.28f);
    float ph = 0;
    for (int i = 0; i < RATE * 0.28f; i++) {
        float t = (float)i / RATE;
        ph += (1800 * expf(-t * 9) + 220) / RATE;
        float v = (sinf(ph * 2 * M_PI) * 0.6f + saw(ph * 0.5f) * 0.25f) * expf(-t * 11);
        o[i] = clip(v);
    }
    done(&sounds[LASER]);
}

/* A torpedo: a low thump and a long bubbling hiss going away. */
static void torpedo(void) {
    s16 *o = make(&sounds[TORPEDO], 0.7f);
    float low = 0, ph = 0;
    for (int i = 0; i < RATE * 0.7f; i++) {
        float t = (float)i / RATE;
        low += (noise() - low) * 0.08f;
        ph += (70 - 30 * t) / RATE;
        float bubble = sinf(t * 2 * M_PI * (300 + 200 * sinf(t * 60))) * 0.15f;
        float v = sinf(ph * 2 * M_PI) * expf(-t * 10) * 1.1f + low * 2.5f * expf(-t * 3) + bubble * expf(-t * 4);
        o[i] = clip(v);
    }
    done(&sounds[TORPEDO]);
}

/* A bow's string (a crossbow, a harpoon): a short twang. */
static void twang(void) {
    s16 *o = make(&sounds[TWANG], 0.3f);
    for (int i = 0; i < RATE * 0.3f; i++) {
        float t = (float)i / RATE;
        float f = 160 + 40 * expf(-t * 30);
        float v = (saw(t * f) * 0.5f + sinf(t * 2 * M_PI * f * 2) * 0.3f) * expf(-t * 16) + noise() * expf(-t * 120) * 0.4f;
        o[i] = clip(v);
    }
    done(&sounds[TWANG]);
}

/* A snowball thrown: a soft whoosh. */
static void throwing(void) {
    s16 *o = make(&sounds[THROW], 0.25f);
    float low = 0;
    for (int i = 0; i < RATE * 0.25f; i++) {
        float t = (float)i / RATE;
        low += (noise() - low) * (0.05f + 0.3f * t);
        o[i] = clip(low * 2.2f * sinf(t / 0.25f * M_PI));
    }
    done(&sounds[THROW]);
}

void soundInit(void) {
    ASND_Init();
    ASND_Pause(0);
    shot();
    click(&sounds[EMPTY], 0.05f, 0);
    click(&sounds[RELOAD], 0.3f, 0.14f);
    thud();
    splat();
    groan(&sounds[GROAN1], 95, 0.9f, 0.25f);
    groan(&sounds[GROAN2], 130, 0.7f, 0.35f);
    groan(&sounds[GROAN3], 75, 1.1f, 0.2f);
    groan(&sounds[ROAR], 52, 1.8f, 0.6f);
    hurt();
    kit();
    bell();
    glass();
    smash();
    coin();
    laser();
    torpedo();
    twang();
    throwing();
}

void play(int id, float pan, float volume) {
    if (id < 0 || id >= SOUNDS || !sounds[id].pcm) return;
    s32 voice = ASND_GetFirstUnusedVoice();
    if (voice < 1) return;
    if (pan < 0) pan = 0;
    if (pan > 1) pan = 1;
    if (volume > 1) volume = 1;
    int l = (int)(255 * volume * fminf(1, 2 * (1 - pan))), r = (int)(255 * volume * fminf(1, 2 * pan));
    ASND_SetVoice(voice, VOICE_MONO_16BIT, RATE, 0, sounds[id].pcm, sounds[id].bytes, l, r, NULL);
}
