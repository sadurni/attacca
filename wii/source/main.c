/*
 * Attacca TV for the Wii: what Attacca plays, shown on the TV in a scene of its own (a soft sky,
 * rolling hills, a sun that beats with the song, bubbles rising with its energy), the song's words
 * and place below; or Attacca O'rama, drawn by the computer and painted here (orama.c); Attacca
 * World, worked out by the computer and drawn here in 3D (world.c); Art-tacca's painting, sent as a
 * picture (art.c); or two or three of them side by side (chosen in a menu, button 1). The Wii Remote
 * (or a GameCube controller) controls the player.
 *
 * Attacca (Desktop) sends its state a few times a second as UDP datagrams to port 4790 on the
 * home network (broadcast, and to this Wii once known); the buttons go back as "ATV1 CMD x" to its
 * port 4791. See TvLink.kt in Attacca Desktop for the format.
 *
 * MIT licence, as the rest of Attacca.
 */
#include <gccore.h>
#include <wiiuse/wpad.h>
#include <network.h>
#include <ogc/lwp.h>
#include <ogc/mutex.h>
#include <ogc/lwp_watchdog.h>
#include <malloc.h>
#include <math.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <fat.h>
#include "atv.h"

#define STATE_PORT 4790
#define COMMAND_PORT 4791
#define FIFO_SIZE (256 * 1024)
#define STALE_MS 3000

/* The console's own font (code page 437, 8 x 16), from libogc. */
extern u8 console_font_8x16[];

static GXRModeObj *rmode;
static void *xfb[2];
static int fb = 0;
float W = 640.0f; /* layout width (wider on a 16:9 TV), height 480 */
static const float H = 480.0f;
static int spanish = 0;
static volatile int quit = 0;

/* ---------- What plays (from the network thread) ---------- */

typedef struct {
    char title[80], artist[80], album[80], mood[32], place[16];
    long positionMs, durationMs;
    int playing, favourite, volume;
    float energy, positivity, bpm;
} State;

static State st;
static u64 stAtMs = 0;       /* when [st] arrived */
static int haveState = 0;
static u32 senderIp = 0;     /* network order */
static mutex_t lock;
static char myIp[16] = "";
static volatile int netStatus = 0; /* 0 starting, 1 ready, -1 failed */
static s32 sendSock = -1;

u64 nowMs(void) { return ticks_to_millisecs(gettime()); }

static void parseState(char *text, State *out) {
    State s;
    memset(&s, 0, sizeof s);
    s.energy = -1;
    s.positivity = -1;
    char *line = strtok(text, "\n");
    while (line) {
        if (line[0] && line[1] == '=') {
            const char *v = line + 2;
            switch (line[0]) {
            case 't': snprintf(s.title, sizeof s.title, "%s", v); break;
            case 'a': snprintf(s.artist, sizeof s.artist, "%s", v); break;
            case 'l': snprintf(s.album, sizeof s.album, "%s", v); break;
            case 'm': snprintf(s.mood, sizeof s.mood, "%s", v); break;
            case 'n': snprintf(s.place, sizeof s.place, "%s", v); break;
            case 'p': s.positionMs = atol(v); break;
            case 'd': s.durationMs = atol(v); break;
            case 's': s.playing = atoi(v); break;
            case 'f': s.favourite = atoi(v); break;
            case 'o': s.volume = atoi(v); break;
            case 'e': s.energy = atof(v); break;
            case 'v': s.positivity = atof(v); break;
            case 'b': s.bpm = atof(v); break;
            }
        }
        line = strtok(NULL, "\n");
    }
    *out = s;
}

/* This network's own broadcast address (network order), once connected. */
static u32 homeBroadcast = 0;
/* Each command's number: sent more than once (see command), acted on once. */
static u32 commandNumber = 0;

static void *netThread(void *arg) {
    char mask[16], gw[16];
    if (if_config(myIp, mask, gw, TRUE, 20) < 0) {
        netStatus = -1;
        return NULL;
    }
    s32 s = net_socket(AF_INET, SOCK_DGRAM, IPPROTO_IP);
    struct sockaddr_in a;
    memset(&a, 0, sizeof a);
    a.sin_family = AF_INET;
    a.sin_port = htons(STATE_PORT);
    a.sin_addr.s_addr = INADDR_ANY;
    if (s < 0 || net_bind(s, (struct sockaddr *)&a, sizeof a) < 0) {
        netStatus = -1;
        return NULL;
    }
    homeBroadcast = inet_addr(myIp) | ~inet_addr(mask);
    sendSock = net_socket(AF_INET, SOCK_DGRAM, IPPROTO_IP);
    int one = 1;
    if (sendSock >= 0) {
        net_setsockopt(sendSock, SOL_SOCKET, SO_BROADCAST, &one, sizeof one);
        struct sockaddr_in mine;
        memset(&mine, 0, sizeof mine);
        mine.sin_len = 8;
        mine.sin_family = AF_INET;
        mine.sin_port = htons(COMMAND_PORT + 2);
        mine.sin_addr.s_addr = INADDR_ANY;
        net_bind(sendSock, (struct sockaddr *)&mine, 8);
    }
    netStatus = 1;
    static char buf[17 * 1024];
    while (!quit) {
        struct sockaddr_in from;
        memset(&from, 0, sizeof from);
        from.sin_len = 8;
        socklen_t fromLen = sizeof from;
        s32 n = net_recvfrom(s, buf, sizeof buf - 1, 0, (struct sockaddr *)&from, &fromLen);
        if (n <= 5) continue;
        if (memcmp(buf, "ATVD", 4) == 0) {
            oramaReceive((const u8 *)buf, n);
            continue;
        }
        buf[n] = 0;
        if (strncmp(buf, "ATV1\n", 5) != 0) continue;
        State fresh;
        parseState(buf + 5, &fresh);
        LWP_MutexLock(lock);
        st = fresh;
        stAtMs = nowMs();
        haveState = 1;
        if (from.sin_addr.s_addr != 0 && from.sin_addr.s_addr != 0xFFFFFFFF) senderIp = from.sin_addr.s_addr;
        LWP_MutexUnlock(lock);
    }
    return NULL;
}

/* The last sending's outcome: below 0, what the network said (shown on the screen, to tell why nothing gets through). */
static volatile s32 sendError = 0;

static void sendTo(u32 ip, const char *text) {
    if (sendSock < 0) return;
    struct sockaddr_in to;
    memset(&to, 0, sizeof to);
    /* The Wii's own network stack (IOS) takes addresses of 8 bytes: their length, family, port and
       address (libogc's are 16 long, and only its connect and bind set this by themselves). */
    to.sin_len = 8;
    to.sin_family = AF_INET;
    to.sin_port = htons(COMMAND_PORT);
    to.sin_addr.s_addr = ip;
    s32 r = net_sendto(sendSock, text, strlen(text), 0, (struct sockaddr *)&to, 8);
    if (r < 0 || sendError < 0) sendError = r;
}

/*
 * A button: straight to the one that sends what plays, and to the whole home network too (in case
 * that way does not get through); numbered, so it is acted on once.
 */
static void command(const char *what) {
    char text[48];
    if (commandNumber == 0) commandNumber = (u32)(gettime() % 100000) + 1;
    snprintf(text, sizeof text, "ATV1 CMD %s %u", what, (unsigned)commandNumber++);
    LWP_MutexLock(lock);
    u32 ip = senderIp;
    LWP_MutexUnlock(lock);
    if (ip) sendTo(ip, text);
    if (homeBroadcast) sendTo(homeBroadcast, text);
    sendTo(0xFFFFFFFF, text);
}

/* ---------- Drawing ---------- */

static Rgba rgba(float r, float g, float b, float a) {
    Rgba c = { (u8)(fminf(fmaxf(r, 0), 1) * 255), (u8)(fminf(fmaxf(g, 0), 1) * 255), (u8)(fminf(fmaxf(b, 0), 1) * 255), (u8)(fminf(fmaxf(a, 0), 1) * 255) };
    return c;
}

static Rgba hsv(float h, float s, float v, float a) {
    h = h - floorf(h);
    float i = floorf(h * 6), f = h * 6 - i;
    float p = v * (1 - s), q = v * (1 - f * s), t = v * (1 - (1 - f) * s);
    switch ((int)i % 6) {
    case 0: return rgba(v, t, p, a);
    case 1: return rgba(q, v, p, a);
    case 2: return rgba(p, v, t, a);
    case 3: return rgba(p, q, v, a);
    case 4: return rgba(t, p, v, a);
    default: return rgba(v, p, q, a);
    }
}

static float mixf(float a, float b, float t) { return a + (b - a) * t; }

/* Between [a] and [b] (r, g, b), then toward its own grey by [grey]. */
static Rgba blend(const float *a, const float *b, float t, float grey, float alpha) {
    float r = mixf(a[0], b[0], t), g = mixf(a[1], b[1], t), bl = mixf(a[2], b[2], t);
    float m = (r + g + bl) / 3;
    return rgba(mixf(r, m, grey), mixf(g, m, grey), mixf(bl, m, grey), alpha);
}

void vtx(float x, float y, Rgba c) {
    GX_Position2f32(x, y);
    GX_Color4u8(c.r, c.g, c.b, c.a);
}

void flat(void) {
    GX_ClearVtxDesc();
    GX_SetVtxDesc(GX_VA_POS, GX_DIRECT);
    GX_SetVtxDesc(GX_VA_CLR0, GX_DIRECT);
    GX_SetNumTexGens(0);
    GX_SetTevOrder(GX_TEVSTAGE0, GX_TEXCOORDNULL, GX_TEXMAP_NULL, GX_COLOR0A0);
    GX_SetTevOp(GX_TEVSTAGE0, GX_PASSCLR);
}

static void rect(float x0, float y0, float x1, float y1, Rgba top, Rgba bottom) {
    GX_Begin(GX_QUADS, GX_VTXFMT0, 4);
    vtx(x0, y0, top);
    vtx(x1, y0, top);
    vtx(x1, y1, bottom);
    vtx(x0, y1, bottom);
    GX_End();
}

static void disc(float cx, float cy, float r, Rgba in, Rgba out) {
    const int n = 40;
    GX_Begin(GX_TRIANGLEFAN, GX_VTXFMT0, n + 2);
    vtx(cx, cy, in);
    for (int i = 0; i <= n; i++) {
        float t = i * 2 * M_PI / n;
        vtx(cx + cosf(t) * r, cy + sinf(t) * r, out);
    }
    GX_End();
}

/* A rounded box: its middle and four corners. */
static void box(float x0, float y0, float x1, float y1, float r, Rgba c) {
    rect(x0 + r, y0, x1 - r, y1, c, c);
    rect(x0, y0 + r, x0 + r, y1 - r, c, c);
    rect(x1 - r, y0 + r, x1, y1 - r, c, c);
    const float cx[4] = { x0 + r, x1 - r, x1 - r, x0 + r }, cy[4] = { y0 + r, y0 + r, y1 - r, y1 - r };
    for (int k = 0; k < 4; k++) {
        GX_Begin(GX_TRIANGLEFAN, GX_VTXFMT0, 10);
        vtx(cx[k], cy[k], c);
        for (int i = 0; i <= 8; i++) {
            float t = (k * 90 + 180 + i * 90.0f / 8) * M_PI / 180;
            vtx(cx[k] + cosf(t) * r, cy[k] + sinf(t) * r, c);
        }
        GX_End();
    }
}

/* ---------- Text (the console font as a texture) ---------- */

static u8 *fontTex;
static GXTexObj fontObj;

static void makeFont(void) {
    /* 16 x 16 glyphs of 8 x 16: 128 x 256, IA4 (alpha in the high nibble), in 8 x 4 tiles. */
    const int w = 128, h = 256;
    fontTex = memalign(32, w * h);
    memset(fontTex, 0, w * h);
    for (int ch = 0; ch < 256; ch++) {
        int gx = (ch % 16) * 8, gy = (ch / 16) * 16;
        for (int row = 0; row < 16; row++) {
            u8 bits = console_font_8x16[ch * 16 + row];
            for (int col = 0; col < 8; col++) {
                int x = gx + col, y = gy + row;
                int on = (bits >> (7 - col)) & 1;
                int offset = ((y / 4) * (w / 8) + x / 8) * 32 + (y % 4) * 8 + (x % 8);
                fontTex[offset] = on ? 0xFF : 0x0F;
            }
        }
    }
    DCFlushRange(fontTex, w * h);
    GX_InitTexObj(&fontObj, fontTex, w, h, GX_TF_IA4, GX_CLAMP, GX_CLAMP, GX_FALSE);
    GX_InitTexObjLOD(&fontObj, GX_LINEAR, GX_LINEAR, 0, 0, 0, GX_FALSE, GX_FALSE, GX_ANISO_1);
}

void textMode(void) {
    GX_ClearVtxDesc();
    GX_SetVtxDesc(GX_VA_POS, GX_DIRECT);
    GX_SetVtxDesc(GX_VA_CLR0, GX_DIRECT);
    GX_SetVtxDesc(GX_VA_TEX0, GX_DIRECT);
    GX_LoadTexObj(&fontObj, GX_TEXMAP0);
    GX_SetNumTexGens(1);
    GX_SetTexCoordGen(GX_TEXCOORD0, GX_TG_MTX2x4, GX_TG_TEX0, GX_IDENTITY);
    GX_SetTevOrder(GX_TEVSTAGE0, GX_TEXCOORD0, GX_TEXMAP0, GX_COLOR0A0);
    GX_SetTevOp(GX_TEVSTAGE0, GX_MODULATE);
}

static float textWidth(const char *s, float scale) { return strlen(s) * 8 * scale; }

/* [s] at (x, y) (top left), [scale] times the font, cut to [maxW] with dots when longer (0: no limit). */
static void text(float x, float y, float scale, Rgba c, const char *s, float maxW) {
    char cut[128];
    snprintf(cut, sizeof cut, "%s", s);
    if (maxW > 0 && textWidth(cut, scale) > maxW) {
        int keep = (int)(maxW / (8 * scale)) - 3;
        if (keep < 0) keep = 0;
        if (keep < (int)sizeof cut - 4) strcpy(cut + keep, "...");
    }
    int n = strlen(cut);
    if (n == 0) return;
    textMode();
    GX_Begin(GX_QUADS, GX_VTXFMT1, n * 4);
    for (int i = 0; i < n; i++) {
        u8 ch = (u8)cut[i];
        float u0 = (ch % 16) / 16.0f, v0 = (ch / 16) / 16.0f, u1 = u0 + 1 / 16.0f, v1 = v0 + 1 / 16.0f;
        float x0 = x + i * 8 * scale, x1 = x0 + 8 * scale, y1 = y + 16 * scale;
        GX_Position2f32(x0, y); GX_Color4u8(c.r, c.g, c.b, c.a); GX_TexCoord2f32(u0, v0);
        GX_Position2f32(x1, y); GX_Color4u8(c.r, c.g, c.b, c.a); GX_TexCoord2f32(u1, v0);
        GX_Position2f32(x1, y1); GX_Color4u8(c.r, c.g, c.b, c.a); GX_TexCoord2f32(u1, v1);
        GX_Position2f32(x0, y1); GX_Color4u8(c.r, c.g, c.b, c.a); GX_TexCoord2f32(u0, v1);
    }
    GX_End();
    flat();
}

static void textCentred(float cx, float y, float scale, Rgba c, const char *s, float maxW) {
    float w = textWidth(s, scale);
    if (maxW > 0 && w > maxW) w = maxW;
    text(cx - w / 2, y, scale, c, s, maxW);
}

/* ---------- The scene ---------- */

typedef struct { float x, y, r, speed, phase; } Bubble;
#define BUBBLES 28
static Bubble bubbles[BUBBLES];

static float hill(float x, float seed, float t) {
    return sinf(x * 0.006f + seed + t * 0.05f) * 0.55f + sinf(x * 0.017f + seed * 2.1f + t * 0.09f) * 0.3f + sinf(x * 0.041f + seed * 3.7f) * 0.15f;
}

static void scene(const State *s, float t, float pulse, int known) {
    float e = known && s->energy >= 0 ? s->energy : 0.45f;
    float v = known && s->positivity >= 0 ? s->positivity : 0.6f;
    /* Dark songs: a grey-blue dusk with a lavender horizon; bright ones: a clear blue with a warm
       one; the calmer, the softer the colours. */
    static const float darkTop[3] = { 0.42f, 0.50f, 0.68f }, brightTop[3] = { 0.36f, 0.68f, 0.96f };
    static const float darkLow[3] = { 0.78f, 0.76f, 0.88f }, brightLow[3] = { 1.00f, 0.90f, 0.74f };
    float grey = 0.35f * (1 - e);
    Rgba skyTop = blend(darkTop, brightTop, v, grey, 1), skyLow = blend(darkLow, brightLow, v, grey, 1);
    float hue = 0.62f - 0.12f * v; /* for the bubbles: bluish */
    rect(0, 0, W, H * 0.62f, skyTop, skyLow);
    rect(0, H * 0.62f, W, H, skyLow, skyLow);
    /* The sun, beating. */
    float sunR = 46 * (1 + 0.10f * pulse);
    disc(W * 0.78f, H * 0.2f, sunR * 1.9f, hsv(0.12f, 0.25f, 1, 0.35f), hsv(0.12f, 0.2f, 1, 0));
    disc(W * 0.78f, H * 0.2f, sunR, hsv(0.13f - 0.05f * v, 0.25f + 0.3f * v, 1, 1), hsv(0.11f, 0.45f, 1, 1));
    /* Rolling hills, nearer ones faster (with the song's energy). */
    for (int layer = 0; layer < 3; layer++) {
        float base = H * (0.55f + layer * 0.08f);
        float amp = 34 + layer * 10;
        float speed = (6 + 30 * e) * (layer + 1);
        float shift = t * speed;
        /* Greens, a little bluer far away and on dark songs. */
        float green = 0.30f + 0.05f * (2 - layer) * (1 - v) * 0.5f + 0.03f * (2 - layer);
        Rgba top = hsv(green, 0.32f + layer * 0.1f + 0.15f * e, 0.80f + 0.08f * v - layer * 0.1f, 1);
        Rgba bottom = hsv(green, 0.4f + layer * 0.1f, 0.62f + 0.08f * v - layer * 0.1f, 1);
        const int n = 48;
        GX_Begin(GX_TRIANGLESTRIP, GX_VTXFMT0, (n + 1) * 2);
        for (int i = 0; i <= n; i++) {
            float x = W * i / n;
            float y = base - amp * hill(x + shift, layer * 1.7f, t);
            vtx(x, y, top);
            vtx(x, H, bottom);
        }
        GX_End();
    }
    /* Bubbles rising, as many as the energy asks, swelling on the beat. */
    int count = known ? 6 + (int)(e * (BUBBLES - 6)) : 8;
    for (int i = 0; i < count; i++) {
        Bubble *b = &bubbles[i];
        float y = fmodf(b->y - t * b->speed * (0.5f + e), H + 60);
        if (y < -30) y += H + 60;
        float x = b->x * W + sinf(t * 0.7f + b->phase) * 18;
        float r = b->r * (1 + 0.18f * pulse);
        disc(x, y, r, hsv(hue + b->phase * 0.05f, 0.15f, 1, 0.55f), hsv(hue, 0.3f, 1, 0.12f));
    }
}

static void timeText(char *out, int size, long ms) {
    if (ms < 0) ms = 0;
    long s = ms / 1000;
    snprintf(out, size, "%ld:%02ld", s / 60, s % 60);
}

static const char *say(const char *en, const char *es) { return spanish ? es : en; }

/* A word shown a moment after a button (what it did). */
static char toast[32] = "";
static u64 toastAt = 0;

static void showToast(const char *w) {
    snprintf(toast, sizeof toast, "%s", w);
    toastAt = nowMs();
}

static void panel(const State *s, long pos) {
    const Rgba white = rgba(1, 1, 1, 0.86f), ink = rgba(0.16f, 0.18f, 0.22f, 1), soft = rgba(0.38f, 0.42f, 0.48f, 1);
    const Rgba blue = rgba(0.20f, 0.74f, 0.93f, 1);
    float x0 = 36, x1 = W - 36, y0 = H - 168, y1 = H - 28;
    box(x0, y0, x1, y1, 22, white);
    float inner = x1 - x0 - 48;
    text(x0 + 24, y0 + 16, 2.0f, ink, s->title, inner - (s->favourite ? 40 : 0));
    if (s->favourite) text(x1 - 50, y0 + 16, 2.0f, rgba(0.93f, 0.3f, 0.4f, 1), "\x03", 0);
    char line[180];
    snprintf(line, sizeof line, "%s%s%s", s->artist, s->artist[0] && s->album[0] ? " - " : "", s->album);
    text(x0 + 24, y0 + 54, 1.25f, soft, line, inner);
    /* The time line. */
    float bx0 = x0 + 24, bx1 = x1 - 24, by = y0 + 98;
    box(bx0, by, bx1, by + 10, 5, rgba(0.85f, 0.88f, 0.92f, 1));
    float f = s->durationMs > 0 ? (float)pos / s->durationMs : 0;
    if (f > 1) f = 1;
    if (f > 0.01f) box(bx0, by, bx0 + (bx1 - bx0) * f, by + 10, 5, blue);
    char a[16], b[16], info[96];
    timeText(a, sizeof a, pos);
    timeText(b, sizeof b, s->durationMs);
    snprintf(info, sizeof info, "%s / %s", a, b);
    text(bx0, by + 16, 1.0f, soft, info, 0);
    snprintf(info, sizeof info, "%s%s%s%s", s->playing ? "" : say("Paused  ", "En pausa  "), s->mood, s->mood[0] && s->place[0] ? "  " : "", s->place);
    float iw = textWidth(info, 1.0f);
    text(bx1 - iw, by + 16, 1.0f, soft, info, 0);
}

static void idle(float t) {
    const Rgba ink = rgba(0.16f, 0.18f, 0.22f, 1), soft = rgba(0.30f, 0.34f, 0.40f, 1);
    box(W / 2 - 280, 120, W / 2 + 280, 330, 26, rgba(1, 1, 1, 0.86f));
    textCentred(W / 2, 140, 3.0f, ink, "Attacca TV", 0);
    char line[96];
    if (netStatus == 0) {
        textCentred(W / 2, 210, 1.25f, soft, say("Connecting to the network...", "Conectando a la red..."), 520);
    } else if (netStatus < 0) {
        textCentred(W / 2, 200, 1.25f, soft, say("No network: set up the Wii's", "Sin red: configura la conexi\xa2n"), 520);
        textCentred(W / 2, 226, 1.25f, soft, say("connection in Wii Settings.", "en las Opciones de Wii."), 520);
    } else {
        textCentred(W / 2, 196, 1.25f, soft, say("Waiting for Attacca on this network.", "Esperando a Attacca en esta red."), 520);
        snprintf(line, sizeof line, say("This Wii: %s", "Esta Wii: %s"), myIp);
        textCentred(W / 2, 226, 1.25f, ink, line, 520);
        textCentred(W / 2, 262, 1.0f, soft, say("Attacca Desktop: Settings > Playback >", "Attacca Desktop: Ajustes > Reproducci\xa2n >"), 520);
        textCentred(W / 2, 282, 1.0f, soft, say("\"Show what plays on the TV with a Wii\"", "\"Mostrar lo que suena en la tele con una Wii\""), 520);
    }
    (void)t;
}

/* ---------- Main ---------- */

static void powerOff(void) { quit = 2; }
static void remotePower(s32 chan) { quit = 2; }

/* The layout as wide as the screen's shape: 4:3, or 16:9 (wider). */
static void project(void) {
    Mtx44 proj;
    guOrtho(proj, 0, H, 0, W, 0, 100);
    GX_LoadProjectionMtx(proj, GX_ORTHOGRAPHIC);
}

/*
 * What the TV shows, chosen in a menu (button 1): Attacca TV's own scene, or any of O'rama, World and
 * Art-tacca, alone or together (the bits below); kept for next time (a digit; once a letter).
 */
#define VIEW_FILE "sd:/apps/attacca-tv/view.txt"
enum { ORAMA = 1, WORLD = 2, ART = 4 };
static int view = 0;
#define CHOICES 8
static const int CHOICE[CHOICES] = { 0, ORAMA, WORLD, ART, ORAMA | WORLD, WORLD | ART, ORAMA | ART, ORAMA | WORLD | ART };

static void loadView(void) {
    FILE *f = fopen(VIEW_FILE, "r");
    if (!f) return;
    int c = fgetc(f);
    fclose(f);
    if (c >= '0' && c <= '7') view = c - '0';
    else if (c == 'O') view = ORAMA;
    else if (c == 'W') view = WORLD;
}

static const char *viewName(int v) {
    switch (v) {
    case ORAMA: return "O'rama";
    case WORLD: return "World";
    case ART: return "Art-tacca";
    case ORAMA | WORLD: return "O'rama + World";
    case WORLD | ART: return "World + Art-tacca";
    case ORAMA | ART: return "O'rama + Art-tacca";
    case ORAMA | WORLD | ART: return say("All three", "Las tres");
    default: return "Attacca TV";
    }
}

/*
 * Where each part goes in [all]: one alone fills it; two side by side (Art-tacca on the left when it
 * shows, else the World); three: Art-tacca in the left third, the World above O'rama on the right.
 */
static void layout(int v, Box all, Box *o, Box *w, Box *a) {
    Box none = { 0, 0, 0, 0 };
    *o = *w = *a = none;
    int n = !!(v & ORAMA) + !!(v & WORLD) + !!(v & ART);
    if (n == 1) {
        if (v & ORAMA) *o = all;
        if (v & WORLD) *w = all;
        if (v & ART) *a = all;
    } else if (n == 2) {
        Box left = { all.x, all.y, all.w / 2, all.h }, right = { all.x + all.w / 2, all.y, all.w / 2, all.h };
        if (v & ART) { *a = left; if (v & WORLD) *w = right; else *o = right; }
        else { *w = left; *o = right; }
    } else if (n == 3) {
        Box left = { all.x, all.y, all.w / 3, all.h };
        Box top = { all.x + all.w / 3, all.y, all.w * 2 / 3, all.h / 2 };
        Box bottom = { all.x + all.w / 3, all.y + all.h / 2, all.w * 2 / 3, all.h / 2 };
        *a = left;
        *w = top;
        *o = bottom;
    }
}

/* The screen's own pixels for the layout's units. */
static float pixelsX(void) { return rmode->fbWidth / W; }
static float pixelsY(void) { return rmode->efbHeight / H; }

void clipTo(Box b) {
    int x = (int)(b.x * pixelsX() + 0.5f), y = (int)(b.y * pixelsY() + 0.5f);
    int r = (int)((b.x + b.w) * pixelsX() + 0.5f), d = (int)((b.y + b.h) * pixelsY() + 0.5f);
    if (x < 0) x = 0;
    if (y < 0) y = 0;
    if (r > rmode->fbWidth) r = rmode->fbWidth;
    if (d > rmode->efbHeight) d = rmode->efbHeight;
    if (r <= x || d <= y) { r = x + 1; d = y + 1; }
    GX_SetScissor(x, y, r - x, d - y);
}

void viewTo(Box b) {
    GX_SetViewport(b.x * pixelsX(), b.y * pixelsY(), b.w * pixelsX(), b.h * pixelsY(), 0, 1);
    clipTo(b);
}

void viewAll(void) {
    GX_SetViewport(0, 0, rmode->fbWidth, rmode->efbHeight, 0, 1);
    GX_SetScissor(0, 0, rmode->fbWidth, rmode->efbHeight);
}

int pixelsWide(float w, int step) {
    int n = (int)ceilf(w * pixelsX() / step) * step;
    return n < step ? step : n;
}

int pixelsHigh(float h, int step) {
    int n = (int)ceilf(h * pixelsY() / step) * step;
    return n < step ? step : n;
}

/* Whether the World's figures show (kept, as the view is). */
#define FIGURES_FILE "sd:/apps/attacca-tv/figures.txt"
static int showStats = 0;

static void loadFigures(void) {
    FILE *f = fopen(FIGURES_FILE, "r");
    if (!f) return;
    showStats = fgetc(f) == '1';
    fclose(f);
}

static void switchFigures(void) {
    showStats = !showStats;
    FILE *f = fopen(FIGURES_FILE, "w");
    if (f) { fputc(showStats ? '1' : '0', f); fclose(f); }
}

static void chooseView(int v) {
    view = v;
    FILE *f = fopen(VIEW_FILE, "w");
    if (f) { fputc('0' + view, f); fclose(f); }
}

/* The menu of what shows (button 1): open or not, and the line the pointer is on. */
static int menuOpen = 0, menuAt = 0;

static const Rgba ORAMA_COLOUR = { 240, 150, 60, 255 }, WORLD_COLOUR = { 80, 180, 100, 255 }, ART_COLOUR = { 150, 100, 200, 255 };

/* A small picture of how the screen is shared: the parts in their colours. */
static void layoutIcon(int v, Box at) {
    rect(at.x, at.y, at.x + at.w, at.y + at.h, rgba(0.2f, 0.24f, 0.3f, 1), rgba(0.2f, 0.24f, 0.3f, 1));
    if (v == 0) {
        Rgba sky = rgba(0.75f, 0.87f, 0.96f, 1), hill = rgba(0.55f, 0.78f, 0.55f, 1);
        rect(at.x + 2, at.y + 2, at.x + at.w - 2, at.y + at.h - 2, sky, hill);
        return;
    }
    Box o, w, a;
    layout(v, at, &o, &w, &a);
    Box parts[3] = { o, w, a };
    Rgba colours[3] = { ORAMA_COLOUR, WORLD_COLOUR, ART_COLOUR };
    for (int i = 0; i < 3; i++) {
        if (parts[i].w <= 0) continue;
        rect(parts[i].x + 1.5f, parts[i].y + 1.5f, parts[i].x + parts[i].w - 1.5f, parts[i].y + parts[i].h - 1.5f, colours[i], colours[i]);
    }
}

static void menu(void) {
    const float rowH = 44, w = 380, h = CHOICES * rowH + 56;
    float x0 = W / 2 - w / 2, y0 = H / 2 - h / 2;
    box(x0, y0, x0 + w, y0 + h, 16, rgba(0.08f, 0.1f, 0.14f, 0.92f));
    textCentred(W / 2, y0 + 12, 1.25f, rgba(1, 1, 1, 0.95f), say("What shows", "Qué se ve"), 0);
    for (int i = 0; i < CHOICES; i++) {
        float y = y0 + 44 + i * rowH;
        if (i == menuAt) box(x0 + 10, y, x0 + w - 10, y + rowH - 4, 8, rgba(0.2f, 0.74f, 0.93f, 0.85f));
        Box icon = { x0 + 22, y + 5, 44, 30 };
        layoutIcon(CHOICE[i], icon);
        text(x0 + 82, y + 10, 1.25f, rgba(1, 1, 1, CHOICE[i] == view ? 1.0f : 0.85f), viewName(CHOICE[i]), w - 100);
    }
}

/* While O'rama shows, now and then: "draw it for me, this size" (the computer stops when these stop). */
static void askForOrama(Box b) {
    char text[64];
    snprintf(text, sizeof text, "ATV1 WANT orama %d %d", (int)(b.w + 0.5f), (int)(b.h + 0.5f));
    LWP_MutexLock(lock);
    u32 ip = senderIp;
    LWP_MutexUnlock(lock);
    if (ip) sendTo(ip, text); else sendTo(0xFFFFFFFF, text);
}

/* Where the screen's shape chosen with the remote is kept (beside the program on the SD card). */
#define SHAPE_FILE "sd:/apps/attacca-tv/shape.txt"
static const float WIDE = 640.0f * (16.0f / 9.0f) / (4.0f / 3.0f);

/*
 * The shape the Wii's settings say may not be the one the TV shows (round things come out tall or
 * flat; some TVs show it between the two): button 2 goes through these, and the one chosen is kept.
 */
#define SHAPES 5
static const float SHAPE_WIDTH[SHAPES] = { 640.0f, 720.0f, 746.7f, 800.0f, 853.3f };
static const char *SHAPE_NAME[SHAPES] = { "4:3", "3:2", "14:9", "5:3", "16:9" };

static int shapeNow(void) {
    int best = 0;
    for (int i = 1; i < SHAPES; i++) if (fabsf(SHAPE_WIDTH[i] - W) < fabsf(SHAPE_WIDTH[best] - W)) best = i;
    return best;
}

static void loadShape(void) {
    FILE *f = fopen(SHAPE_FILE, "r");
    if (!f) return;
    char line[16] = "";
    if (!fgets(line, sizeof line, f)) line[0] = 0;
    fclose(f);
    if (line[0] == 'W') W = WIDE;
    else if (line[0] == 'N') W = 640.0f;
    else {
        float w = atof(line);
        if (w >= 600 && w <= 900) W = w;
    }
}

static void switchShape(void) {
    W = SHAPE_WIDTH[(shapeNow() + 1) % SHAPES];
    project();
    FILE *f = fopen(SHAPE_FILE, "w");
    if (f) { fprintf(f, "%.1f", W); fclose(f); }
}

static void initVideo(void) {
    VIDEO_Init();
    rmode = VIDEO_GetPreferredMode(NULL);
    if (CONF_GetAspectRatio() == CONF_ASPECT_16_9) {
        rmode->viWidth = 678;
        rmode->viXOrigin = (VI_MAX_WIDTH_NTSC - 678) / 2;
        W = WIDE;
    }
    xfb[0] = MEM_K0_TO_K1(SYS_AllocateFramebuffer(rmode));
    xfb[1] = MEM_K0_TO_K1(SYS_AllocateFramebuffer(rmode));
    VIDEO_Configure(rmode);
    VIDEO_SetNextFramebuffer(xfb[fb]);
    VIDEO_SetBlack(FALSE);
    VIDEO_Flush();
    VIDEO_WaitVSync();
    if (rmode->viTVMode & VI_NON_INTERLACE) VIDEO_WaitVSync();

    void *fifo = memalign(32, FIFO_SIZE);
    memset(fifo, 0, FIFO_SIZE);
    GX_Init(fifo, FIFO_SIZE);
    GXColor clear = { 230, 240, 248, 255 };
    GX_SetCopyClear(clear, 0x00ffffff);
    GX_SetViewport(0, 0, rmode->fbWidth, rmode->efbHeight, 0, 1);
    f32 yscale = GX_GetYScaleFactor(rmode->efbHeight, rmode->xfbHeight);
    u32 xfbHeight = GX_SetDispCopyYScale(yscale);
    GX_SetScissor(0, 0, rmode->fbWidth, rmode->efbHeight);
    GX_SetDispCopySrc(0, 0, rmode->fbWidth, rmode->efbHeight);
    GX_SetDispCopyDst(rmode->fbWidth, xfbHeight);
    GX_SetCopyFilter(rmode->aa, rmode->sample_pattern, GX_TRUE, rmode->vfilter);
    GX_SetFieldMode(rmode->field_rendering, ((rmode->viHeight == 2 * rmode->xfbHeight) ? GX_ENABLE : GX_DISABLE));
    GX_SetPixelFmt(rmode->aa ? GX_PF_RGB565_Z16 : GX_PF_RGB8_Z24, GX_ZC_LINEAR);
    GX_SetCullMode(GX_CULL_NONE);
    GX_CopyDisp(xfb[fb], GX_TRUE);
    GX_SetDispCopyGamma(GX_GM_1_0);

    GX_SetVtxAttrFmt(GX_VTXFMT0, GX_VA_POS, GX_POS_XY, GX_F32, 0);
    GX_SetVtxAttrFmt(GX_VTXFMT0, GX_VA_CLR0, GX_CLR_RGBA, GX_RGBA8, 0);
    GX_SetVtxAttrFmt(GX_VTXFMT1, GX_VA_POS, GX_POS_XY, GX_F32, 0);
    GX_SetVtxAttrFmt(GX_VTXFMT1, GX_VA_CLR0, GX_CLR_RGBA, GX_RGBA8, 0);
    GX_SetVtxAttrFmt(GX_VTXFMT1, GX_VA_TEX0, GX_TEX_ST, GX_F32, 0);
    GX_SetNumChans(1);
    GX_SetChanCtrl(GX_COLOR0A0, GX_DISABLE, GX_SRC_REG, GX_SRC_VTX, GX_LIGHTNULL, GX_DF_NONE, GX_AF_NONE);
    GX_SetNumTevStages(1);
    GX_SetZMode(GX_FALSE, GX_ALWAYS, GX_FALSE);
    GX_SetBlendMode(GX_BM_BLEND, GX_BL_SRCALPHA, GX_BL_INVSRCALPHA, GX_LO_CLEAR);
    GX_SetAlphaUpdate(GX_TRUE);
    GX_SetColorUpdate(GX_TRUE);

    project();
    Mtx view;
    guMtxIdentity(view);
    guMtxTransApply(view, view, 0, 0, -10);
    GX_LoadPosMtxImm(view, GX_PNMTX0);
}

int main(int argc, char **argv) {
    fatInitDefault();
    initVideo();
    loadShape();
    loadView();
    loadFigures();
    project();
    oramaInit();
    worldInit();
    CONF_Init();
    spanish = CONF_GetLanguage() == CONF_LANG_SPANISH;
    WPAD_Init();
    PAD_Init();
    SYS_SetPowerCallback(powerOff);
    WPAD_SetPowerButtonCallback(remotePower);
    makeFont();
    flat();
    srand(12345);
    for (int i = 0; i < BUBBLES; i++) {
        bubbles[i].x = (rand() % 1000) / 1000.0f;
        bubbles[i].y = (rand() % 1000) / 1000.0f * (H + 60);
        bubbles[i].r = 6 + rand() % 14;
        bubbles[i].speed = 14 + rand() % 26;
        bubbles[i].phase = (rand() % 1000) / 160.0f;
    }

    LWP_MutexInit(&lock, false);
    lwp_t net;
    LWP_CreateThread(&net, netThread, NULL, NULL, 32 * 1024, 50);

    u64 start = nowMs(), lastHello = 0, lastWant = 0, panelUntil = 0;
    char shownTitle[80] = "";
    int shownParts = 0;
    while (!quit) {
        WPAD_ScanPads();
        PAD_ScanPads();
        u32 down = WPAD_ButtonsDown(0);
        u32 pad = PAD_ButtonsDown(0);
        if ((down & WPAD_BUTTON_HOME) || (pad & PAD_BUTTON_START)) { quit = 1; break; }
        /* The menu, while open, takes the buttons: up and down, A (or 1) to choose, B to close. */
        if (menuOpen) {
            if ((down & WPAD_BUTTON_UP) || (pad & PAD_BUTTON_UP)) menuAt = (menuAt + CHOICES - 1) % CHOICES;
            if ((down & WPAD_BUTTON_DOWN) || (pad & PAD_BUTTON_DOWN)) menuAt = (menuAt + 1) % CHOICES;
            if ((down & (WPAD_BUTTON_A | WPAD_BUTTON_1)) || (pad & (PAD_BUTTON_A | PAD_TRIGGER_Z))) {
                chooseView(CHOICE[menuAt]);
                menuOpen = 0;
                showToast(viewName(view));
            } else if ((down & WPAD_BUTTON_B) || (pad & PAD_BUTTON_B)) {
                menuOpen = 0;
            }
            down = pad = 0;
        }
        if ((down & WPAD_BUTTON_A) || (pad & PAD_BUTTON_A)) { command("toggle"); showToast(say("Play / pause", "Reproducir / pausa")); }
        if ((down & WPAD_BUTTON_RIGHT) || (pad & PAD_BUTTON_RIGHT)) { command("next"); showToast(say("Next", "Siguiente")); }
        if ((down & WPAD_BUTTON_LEFT) || (pad & PAD_BUTTON_LEFT)) { command("prev"); showToast(say("Previous", "Anterior")); }
        if ((down & WPAD_BUTTON_PLUS) || (pad & PAD_TRIGGER_R)) { command("volup"); showToast(say("Volume +", "Volumen +")); }
        if ((down & WPAD_BUTTON_MINUS) || (pad & PAD_TRIGGER_L)) { command("voldown"); showToast(say("Volume -", "Volumen -")); }
        if ((down & WPAD_BUTTON_B) || (pad & PAD_BUTTON_Y)) { command("fav"); showToast(say("Favourite", "Favorita")); }
        if ((down & WPAD_BUTTON_1) || (pad & PAD_TRIGGER_Z)) {
            menuOpen = 1;
            menuAt = 0;
            for (int i = 0; i < CHOICES; i++) if (CHOICE[i] == view) menuAt = i;
        }
        /* Down: the World's figures (how fast it draws, what comes) shown or not. */
        if ((down & WPAD_BUTTON_DOWN) || (pad & PAD_BUTTON_DOWN)) {
            switchFigures();
            showToast(showStats ? say("Figures shown", "Cifras visibles") : say("Figures hidden", "Cifras ocultas"));
        }
        if ((down & WPAD_BUTTON_2) || (pad & PAD_BUTTON_X)) {
            switchShape();
            char shape[32];
            snprintf(shape, sizeof shape, say("Screen %s", "Pantalla %s"), SHAPE_NAME[shapeNow()]);
            showToast(shape);
        }

        u64 now = nowMs();
        State s;
        LWP_MutexLock(lock);
        s = st;
        u64 at = stAtMs;
        int known = haveState && now - at < STALE_MS;
        LWP_MutexUnlock(lock);
        /* Here I am, now and then, while nobody sends. */
        if (netStatus == 1 && !known && now - lastHello > 2000) {
            lastHello = now;
            sendTo(0xFFFFFFFF, "ATV1 HELLO");
        }
        long pos = s.positionMs + (s.playing ? (long)(now - at) : 0);
        if (s.durationMs > 0 && pos > s.durationMs) pos = s.durationMs;
        float t = (now - start) / 1000.0f;
        float pulse = 0;
        if (known && s.playing && s.bpm > 30) {
            float beat = pos / 1000.0f * s.bpm / 60.0f;
            pulse = expf(-(beat - floorf(beat)) * 6.0f);
        }

        Box all = { 0, 0, W, H }, ro, rw, ra;
        layout(view, all, &ro, &rw, &ra);
        /* O'rama: asked for while it shows (at its part's size); over it, the song's words a moment when it changes or a button is pressed. */
        if ((view & ORAMA) && netStatus == 1 && now - lastWant > 500) {
            lastWant = now;
            askForOrama(ro);
        }
        /* The World and Art-tacca: a connection to the one sending what plays, while either shows. */
        LWP_MutexLock(lock);
        u32 sender = senderIp;
        LWP_MutexUnlock(lock);
        worldWant((view & WORLD) && netStatus == 1, (view & ART) && netStatus == 1, sender, rw, pixelsWide(ra.w, 32), pixelsHigh(ra.h, 32));
        if (known && strcmp(shownTitle, s.title) != 0) {
            snprintf(shownTitle, sizeof shownTitle, "%s", s.title);
            panelUntil = now + 7000;
        }
        if (down || pad) panelUntil = now + 4000;
        /* Each part that shows into its place; while none has come yet, the scene (saying what is awaited). */
        int painted = 0;
        if (view && known) {
            if (!shownParts) {
                scene(&s, t, pulse, known);
                panel(&s, pos);
            }
            Box parts[3] = { ra, rw, ro };
            const char *names[3] = { "Art-tacca", "World", "O'rama" };
            for (int i = 0; i < 3; i++) {
                if (parts[i].w <= 0) continue;
                int ok = i == 0 ? artPaint(parts[i]) : i == 1 ? worldPaint(parts[i]) : oramaPaint(parts[i]);
                painted |= ok;
                if (!ok && shownParts) {
                    Box b = parts[i];
                    Rgba dark = rgba(0.12f, 0.14f, 0.18f, 1);
                    rect(b.x, b.y, b.x + b.w, b.y + b.h, dark, dark);
                    char wait[64];
                    snprintf(wait, sizeof wait, say("%s: waiting...", "%s: esperando..."), names[i]);
                    textCentred(b.x + b.w / 2, b.y + b.h / 2 - 8, 1.0f, rgba(1, 1, 1, 0.6f), wait, b.w - 16);
                }
            }
            /* A thin line between the parts. */
            if (painted && (view & (view - 1))) {
                Rgba edge = rgba(0.05f, 0.06f, 0.08f, 1);
                for (int i = 0; i < 3; i++) {
                    Box b = parts[i];
                    if (b.w <= 0) continue;
                    if (b.x > 0.5f) rect(b.x - 1, b.y, b.x + 1, b.y + b.h, edge, edge);
                    if (b.y > 0.5f) rect(b.x, b.y - 1, b.x + b.w, b.y + 1, edge, edge);
                }
            }
            if (!shownParts) {
                text(16, 12, 1.0f, rgba(0.2f, 0.25f, 0.3f, 0.7f), "Attacca TV", 0);
                char wait[80];
                snprintf(wait, sizeof wait, say("%s: waiting for Attacca...", "%s: esperando a Attacca..."), viewName(view));
                text(W - 16 - textWidth(wait, 1.0f), 12, 1.0f, rgba(0.2f, 0.25f, 0.3f, 0.7f), wait, 0);
            } else if (now < panelUntil) {
                panel(&s, pos);
            }
        } else {
            scene(&s, t, pulse, known);
            if (known) panel(&s, pos); else idle(t);
            text(16, 12, 1.0f, rgba(0.2f, 0.25f, 0.3f, 0.7f), "Attacca TV", 0);
        }
        shownParts = painted;
        if (menuOpen) menu();
        if (showStats && (view & WORLD)) {
            char line[96];
            worldStats(line, sizeof line);
            if (worldSlow()) strncat(line, say("  (every other picture)", "  (una imagen de cada dos)"), sizeof line - strlen(line) - 1);
            box(10, H - 52, 22 + textWidth(line, 1.0f), H - 28, 6, rgba(0, 0, 0, 0.55f));
            text(16, H - 48, 1.0f, rgba(1, 1, 1, 0.95f), line, 0);
        }
        /* Sending fails: said in a corner (so the reason can be told). */
        if (sendError < 0) {
            char why[64];
            snprintf(why, sizeof why, say("Cannot send to the network (%d)", "No se puede enviar a la red (%d)"), (int)sendError);
            text(W - 16 - textWidth(why, 1.0f), H - 22, 1.0f, rgba(0.9f, 0.2f, 0.2f, 0.9f), why, 0);
        }
        if (toast[0] && now - toastAt < 1200) {
            float w = textWidth(toast, 1.5f) + 40;
            box(W / 2 - w / 2, 40, W / 2 + w / 2, 84, 18, rgba(0.2f, 0.74f, 0.93f, 0.9f));
            textCentred(W / 2, 50, 1.5f, rgba(1, 1, 1, 1), toast, 0);
        }

        GX_DrawDone();
        fb ^= 1;
        GX_CopyDisp(xfb[fb], GX_TRUE);
        VIDEO_SetNextFramebuffer(xfb[fb]);
        VIDEO_Flush();
        VIDEO_WaitVSync();
        /* A World too heavy for every picture: every other one, steadily (it moves between frames anyway). */
        if ((view & WORLD) && worldSlow()) VIDEO_WaitVSync();
    }
    if (quit == 2) SYS_ResetSystem(SYS_POWEROFF, 0, 0);
    return 0;
}
