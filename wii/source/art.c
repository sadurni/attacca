/*
 * Art-tacca on the TV: the computer (or the phone) paints the song as Art-tacca does and sends the
 * picture, in squares of 32 × 32 pixels, only the ones that changed (TvArt.kt in Attacca's core says
 * how); here they are put into a texture, which is painted into its part of the screen.
 */
#include "atv.h"
#include <ogc/mutex.h>
#include <malloc.h>
#include <string.h>

#define PIECE 32
#define MOST_PIECES ((1024 / PIECE) * (1024 / PIECE))

/* Two copies of the picture, both RGB565 in the graphics' 4 x 4 blocks: [pixels], where the network
 * puts the squares as they come (without holding anything up), and [shown], the texture the graphics
 * read, brought up to date at the start of a frame with only the squares that changed. The graphics
 * have finished the frame before by then, so nothing waits for them here. */
static mutex_t artLock;
static u16 *pixels = NULL, *shown = NULL;
static int picW = 0, picH = 0;
static GXTexObj texture;
static u8 dirty[MOST_PIECES];  /* squares changed in [pixels] since [shown] took them */
static int anyDirty = 0, wholeDirty = 0;
static u16 *retired = NULL;    /* a texture let go, freed once the graphics are done with it */
static u64 lastCame = 0;
static int pieces = 0;         /* pieces in, since the picture began */

static u16 be16(const u8 *p) { return (u16)(((u16)p[0] << 8) | p[1]); }

void artInit(void) {
    LWP_MutexInit(&artLock, false);
}

/* (Only with the lock held.) A picture of [w] x [h], paper coloured until its pieces come. */
static void retire(void) {
    free(retired);
    retired = shown;
    shown = NULL;
}

static void begin(int w, int h) {
    free(pixels);
    retire();
    picW = w;
    picH = h;
    pixels = memalign(32, w * h * 2);
    shown = memalign(32, w * h * 2);
    if (!pixels || !shown) { free(pixels); retire(); pixels = NULL; picW = picH = 0; return; }
    u16 paper = ((0xEE >> 3) << 11) | ((0xE8 >> 2) << 5) | (0xDC >> 3);
    for (int i = 0; i < w * h; i++) pixels[i] = paper;
    memset(dirty, 0, sizeof dirty);
    anyDirty = 0;
    wholeDirty = 1;
    pieces = 0;
}

/* Where square (tx, ty) starts in the blocks' layout: its 8 rows of blocks are each 8 blocks (256
 * bytes) in one run, a whole picture's row of blocks apart. */
static int pieceAt(int tx, int ty) { return ((ty * PIECE / 4) * (picW / 4) + tx * PIECE / 4) * 16; }

void artPieces(const u8 *p, const u8 *end) {
    if (p + 6 > end) return;
    int w = be16(p), h = be16(p + 2), n = be16(p + 4);
    p += 6;
    if (w <= 0 || h <= 0 || w > 1024 || h > 1024 || w % PIECE || h % PIECE) return;
    /* (Only this thread changes the size or lets the picture go: the squares go in unlocked.) */
    if (w != picW || h != picH || !pixels) {
        LWP_MutexLock(artLock);
        begin(w, h);
        LWP_MutexUnlock(artLock);
    }
    if (!pixels) return;
    int across = w / PIECE, rowStep = (w / 4) * 16;
    for (int k = 0; k < n && p + 4 + PIECE * PIECE * 2 <= end; k++) {
        int tx = be16(p), ty = be16(p + 2);
        p += 4;
        if ((tx + 1) * PIECE > w || (ty + 1) * PIECE > h) { p += PIECE * PIECE * 2; continue; }
        /* Row after row of the square into its 4 x 4 blocks. */
        u16 *base = pixels + pieceAt(tx, ty);
        for (int y = 0; y < PIECE; y++, p += PIECE * 2) {
            u16 *row = base + (y >> 2) * rowStep + (y & 3) * 4;
            for (int bx = 0; bx < PIECE / 4; bx++) {
                const u8 *q = p + bx * 8;
                u16 *o = row + bx * 16;
                o[0] = be16(q); o[1] = be16(q + 2); o[2] = be16(q + 4); o[3] = be16(q + 6);
            }
        }
        /* (Marked only once all its pixels are in.) */
        __asm__ volatile("" ::: "memory");
        dirty[ty * across + tx] = 1;
        pieces++;
    }
    LWP_MutexLock(artLock);
    anyDirty = 1;
    lastCame = nowMs();
    LWP_MutexUnlock(artLock);
}

void artForget(void) {
    LWP_MutexLock(artLock);
    free(pixels);
    retire();
    pixels = NULL;
    picW = picH = 0;
    pieces = 0;
    LWP_MutexUnlock(artLock);
}

int artPaint(Box b) {
    LWP_MutexLock(artLock);
    /* (The frame before has been drawn whole by now.) */
    free(retired);
    retired = NULL;
    if (!pixels || pieces == 0 || nowMs() - lastCame > 5000) { LWP_MutexUnlock(artLock); return 0; }
    if (wholeDirty || anyDirty) {
        int rowStep = (picW / 4) * 16, across = picW / PIECE, count = across * (picH / PIECE);
        if (wholeDirty) {
            memcpy(shown, pixels, picW * picH * 2);
            DCFlushRange(shown, picW * picH * 2);
            memset(dirty, 0, sizeof dirty);
            GX_InitTexObj(&texture, shown, picW, picH, GX_TF_RGB565, GX_CLAMP, GX_CLAMP, GX_FALSE);
            GX_InitTexObjLOD(&texture, GX_LINEAR, GX_LINEAR, 0, 0, 0, GX_FALSE, GX_FALSE, GX_ANISO_1);
        } else {
            for (int i = 0; i < count; i++) {
                if (!dirty[i]) continue;
                dirty[i] = 0;
                int at = pieceAt(i % across, i / across);
                for (int r = 0; r < PIECE / 4; r++) {
                    int o = at + r * rowStep;
                    memcpy(shown + o, pixels + o, PIECE * 4 * 2);
                    DCFlushRange(shown + o, PIECE * 4 * 2);
                }
            }
        }
        GX_InvalidateTexAll();
        wholeDirty = anyDirty = 0;
    }
    LWP_MutexUnlock(artLock);
    textMode();
    GX_LoadTexObj(&texture, GX_TEXMAP0);
    GX_Begin(GX_QUADS, GX_VTXFMT1, 4);
    float xs[4] = { b.x, b.x + b.w, b.x + b.w, b.x }, ys[4] = { b.y, b.y, b.y + b.h, b.y + b.h };
    float us[4] = { 0, 1, 1, 0 }, vs[4] = { 0, 0, 1, 1 };
    for (int i = 0; i < 4; i++) {
        GX_Position2f32(xs[i], ys[i]);
        GX_Color4u8(255, 255, 255, 255);
        GX_TexCoord2f32(us[i], vs[i]);
    }
    GX_End();
    flat();
    return 1;
}
