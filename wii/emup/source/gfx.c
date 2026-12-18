/* Attacca'em'up's drawing: the screen, flat shapes and words in 2D, the scenery and monsters in 3D. */
#include "emup.h"
#include "tex.h"
#include <stdlib.h>
#include <malloc.h>
#include <math.h>
#include <stdio.h>
#include <string.h>

#define FIFO_SIZE (512 * 1024)

/* The console's own font (code page 437, 8 x 16), from libogc. */
extern u8 console_font_8x16[];

static GXRModeObj *rmode;
static void *xfb[2];
static int fb = 0;
float W = 640.0f;
Mtx view3D;
static float focal = 400.0f;

/* ---------- The way's bends ---------- */

static BendFn bendFn = NULL;
static float camWay[3] = { 0, 0, 0 }, camHeading = 0;

void gfxBend(BendFn f) { bendFn = f; }

void bendPoint(float *x, float *y, float *z) {
    (void)y;
    if (!bendFn) return;
    float cx, cz, h;
    bendFn(*z, &cx, &cz, &h);
    float lx = *x;
    *x = cx + cosf(h) * lx;
    *z = cz - sinf(h) * lx;
}

/* [m] (a thing on the way) placed in the world: turned with the way where it stands. */
static void bendMtx(Mtx m, Mtx out) {
    if (!bendFn) { guMtxCopy(m, out); return; }
    float pz = m[2][3], cx, cz, h;
    bendFn(pz, &cx, &cz, &h);
    Mtx b, r;
    guMtxTrans(b, 0, 0, -pz);
    guMtxRotRad(r, 'y', h);
    guMtxConcat(r, b, b);
    guMtxTrans(r, cx, 0, cz);
    guMtxConcat(r, b, b);
    guMtxConcat(b, m, out);
}

void gfxCameraOnWay(float x, float y, float z, float heading) {
    camWay[0] = x; camWay[1] = y; camWay[2] = z;
    camHeading = heading;
}

static u32 sumOf(const u8 *p, u32 n) {
    DCFlushRange((void *)p, n);
    u32 h = 2166136261u;
    for (u32 i = 0; i < n; i++) h = (h ^ p[i]) * 16777619u;
    return h;
}

/* ---------- Colours ---------- */

static float clamp01(float v) { return v < 0 ? 0 : v > 1 ? 1 : v; }

Rgba rgba(float r, float g, float b, float a) {
    Rgba c = { (u8)(clamp01(r) * 255), (u8)(clamp01(g) * 255), (u8)(clamp01(b) * 255), (u8)(clamp01(a) * 255) };
    return c;
}

Rgba mixc(Rgba a, Rgba b, float t) {
    t = clamp01(t);
    Rgba c = { (u8)(a.r + (b.r - a.r) * t), (u8)(a.g + (b.g - a.g) * t), (u8)(a.b + (b.b - a.b) * t), (u8)(a.a + (b.a - a.a) * t) };
    return c;
}

Rgba shade(Rgba c, float k) {
    float r = c.r * k, g = c.g * k, b = c.b * k;
    Rgba o = { (u8)(r > 255 ? 255 : r), (u8)(g > 255 ? 255 : g), (u8)(b > 255 ? 255 : b), c.a };
    return o;
}

Rgba alpha(Rgba c, float a) { c.a = (u8)(clamp01(a) * 255); return c; }

static GXColor gxc(Rgba c) { GXColor g = { c.r, c.g, c.b, c.a }; return g; }

/* ---------- The screen ---------- */

static const float WIDE = 640.0f * (16.0f / 9.0f) / (4.0f / 3.0f);

/* The vertex formats this side draws with (set again after the World, which sets its own). */
/* The boxes' drawing state, kept over a run of boxes (lit or glowing, their texture). Whatever sets
   other vertex attributes forgets it: a box drawn with another drawing's attributes would have its
   corners read wrongly, and the rest of its list read as commands, garbling all drawn after. */
static int boxMode = -1, boxTex = -1;
/* Whether the flat drawing's attributes (a position and a colour) are the ones set. */
static int flatOn = 0;
static void boxForget(void) { boxMode = -1; boxTex = -1; flatOn = 0; }

void gfxFormats(void) {
    boxForget();
    GX_SetVtxAttrFmt(GX_VTXFMT0, GX_VA_POS, GX_POS_XY, GX_F32, 0);
    GX_SetVtxAttrFmt(GX_VTXFMT0, GX_VA_CLR0, GX_CLR_RGBA, GX_RGBA8, 0);
    GX_SetVtxAttrFmt(GX_VTXFMT1, GX_VA_POS, GX_POS_XY, GX_F32, 0);
    GX_SetVtxAttrFmt(GX_VTXFMT1, GX_VA_CLR0, GX_CLR_RGBA, GX_RGBA8, 0);
    GX_SetVtxAttrFmt(GX_VTXFMT1, GX_VA_TEX0, GX_TEX_ST, GX_F32, 0);
    GX_SetVtxAttrFmt(GX_VTXFMT2, GX_VA_POS, GX_POS_XYZ, GX_F32, 0);
    GX_SetVtxAttrFmt(GX_VTXFMT2, GX_VA_CLR0, GX_CLR_RGBA, GX_RGBA8, 0);
    GX_SetVtxAttrFmt(GX_VTXFMT3, GX_VA_POS, GX_POS_XYZ, GX_F32, 0);
    GX_SetVtxAttrFmt(GX_VTXFMT3, GX_VA_NRM, GX_NRM_XYZ, GX_F32, 0);
    /* The scenery: place, normal (in 64ths), colour, texture. */
    GX_SetVtxAttrFmt(GX_VTXFMT4, GX_VA_POS, GX_POS_XYZ, GX_F32, 0);
    GX_SetVtxAttrFmt(GX_VTXFMT4, GX_VA_NRM, GX_NRM_XYZ, GX_S8, 6);
    GX_SetVtxAttrFmt(GX_VTXFMT4, GX_VA_CLR0, GX_CLR_RGBA, GX_RGBA8, 0);
    GX_SetVtxAttrFmt(GX_VTXFMT4, GX_VA_TEX0, GX_TEX_ST, GX_F32, 0);
    /* Soft quads: place, colour, texture. */
    GX_SetVtxAttrFmt(GX_VTXFMT5, GX_VA_POS, GX_POS_XYZ, GX_F32, 0);
    GX_SetVtxAttrFmt(GX_VTXFMT5, GX_VA_CLR0, GX_CLR_RGBA, GX_RGBA8, 0);
    GX_SetVtxAttrFmt(GX_VTXFMT5, GX_VA_TEX0, GX_TEX_ST, GX_F32, 0);
    /* The monsters' cube: place, normal, texture. */
    GX_SetVtxAttrFmt(GX_VTXFMT6, GX_VA_POS, GX_POS_XYZ, GX_F32, 0);
    GX_SetVtxAttrFmt(GX_VTXFMT6, GX_VA_NRM, GX_NRM_XYZ, GX_F32, 0);
    GX_SetVtxAttrFmt(GX_VTXFMT6, GX_VA_TEX0, GX_TEX_ST, GX_F32, 0);
}

void gfxInit(void) {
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
    GXColor clear = { 10, 10, 14, 255 };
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

    gfxFormats();
    GX_SetNumChans(1);
    GX_SetNumTevStages(1);
    GX_SetBlendMode(GX_BM_BLEND, GX_BL_SRCALPHA, GX_BL_INVSRCALPHA, GX_LO_CLEAR);
    GX_SetAlphaUpdate(GX_TRUE);
    GX_SetColorUpdate(GX_TRUE);
    texInit();
    begin2D();
}

void gfxClearColour(Rgba c) { GX_SetCopyClear(gxc(c), 0x00ffffff); }

void gfxShow(void) {
    GX_DrawDone();
    boxForget();
    fb ^= 1;
    GX_SetZMode(GX_TRUE, GX_LEQUAL, GX_TRUE);
    GX_CopyDisp(xfb[fb], GX_TRUE);
    VIDEO_SetNextFramebuffer(xfb[fb]);
    VIDEO_Flush();
    VIDEO_WaitVSync();
}

/* ---------- 2D ---------- */

void flat(void) {
    boxForget();
    GX_ClearVtxDesc();
    GX_SetVtxDesc(GX_VA_POS, GX_DIRECT);
    GX_SetVtxDesc(GX_VA_CLR0, GX_DIRECT);
    GX_SetNumTexGens(0);
    GX_SetChanCtrl(GX_COLOR0A0, GX_DISABLE, GX_SRC_REG, GX_SRC_VTX, GX_LIGHTNULL, GX_DF_NONE, GX_AF_NONE);
    GX_SetTevOrder(GX_TEVSTAGE0, GX_TEXCOORDNULL, GX_TEXMAP_NULL, GX_COLOR0A0);
    GX_SetTevOp(GX_TEVSTAGE0, GX_PASSCLR);
    flatOn = 1;
}

void flatEnsure(void) { if (!flatOn) flat(); }

void begin2D(void) {
    Mtx44 proj;
    guOrtho(proj, 0, H, 0, W, 0, 100);
    GX_LoadProjectionMtx(proj, GX_ORTHOGRAPHIC);
    Mtx m;
    guMtxIdentity(m);
    guMtxTransApply(m, m, 0, 0, -10);
    GX_LoadPosMtxImm(m, GX_PNMTX0);
    GX_SetFog(GX_FOG_NONE, 0, 1, 0.1f, 1, (GXColor){ 0, 0, 0, 255 });
    GX_SetZMode(GX_FALSE, GX_ALWAYS, GX_FALSE);
    flat();
}

void vtx(float x, float y, Rgba c) {
    GX_Position2f32(x, y);
    GX_Color4u8(c.r, c.g, c.b, c.a);
}

void rect(float x0, float y0, float x1, float y1, Rgba top, Rgba bottom) {
    flatEnsure();
    GX_Begin(GX_QUADS, GX_VTXFMT0, 4);
    vtx(x0, y0, top);
    vtx(x1, y0, top);
    vtx(x1, y1, bottom);
    vtx(x0, y1, bottom);
    GX_End();
}

void disc(float cx, float cy, float r, Rgba in, Rgba out) {
    flatEnsure();
    const int n = 28;
    GX_Begin(GX_TRIANGLEFAN, GX_VTXFMT0, n + 2);
    vtx(cx, cy, in);
    for (int i = 0; i <= n; i++) {
        float t = i * 2 * M_PI / n;
        vtx(cx + cosf(t) * r, cy + sinf(t) * r, out);
    }
    GX_End();
}

void ring(float cx, float cy, float r, float width, Rgba c) {
    flatEnsure();
    const int n = 28;
    GX_Begin(GX_TRIANGLESTRIP, GX_VTXFMT0, (n + 1) * 2);
    for (int i = 0; i <= n; i++) {
        float t = i * 2 * M_PI / n, cs = cosf(t), sn = sinf(t);
        vtx(cx + cs * (r + width / 2), cy + sn * (r + width / 2), c);
        vtx(cx + cs * (r - width / 2), cy + sn * (r - width / 2), c);
    }
    GX_End();
}

void box(float x0, float y0, float x1, float y1, float r, Rgba c) {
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

/* ---------- Words (the console font as a texture) ---------- */

static u8 *fontTex;
static GXTexObj fontObj;

static void makeFont(void) {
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

float textWidth(const char *s, float scale) { return strlen(s) * 8 * scale; }

void text(float x, float y, float scale, Rgba c, const char *s, float maxW) {
    boxForget();
    static int fontMade = 0;
    if (!fontMade) { makeFont(); fontMade = 1; }
    char cut[128];
    snprintf(cut, sizeof cut, "%s", s);
    if (maxW > 0 && textWidth(cut, scale) > maxW) {
        int keep = (int)(maxW / (8 * scale)) - 3;
        if (keep < 0) keep = 0;
        if (keep < (int)sizeof cut - 4) strcpy(cut + keep, "...");
    }
    int n = strlen(cut);
    if (n == 0) return;
    GX_ClearVtxDesc();
    GX_SetVtxDesc(GX_VA_POS, GX_DIRECT);
    GX_SetVtxDesc(GX_VA_CLR0, GX_DIRECT);
    GX_SetVtxDesc(GX_VA_TEX0, GX_DIRECT);
    GX_LoadTexObj(&fontObj, GX_TEXMAP0);
    GX_SetNumTexGens(1);
    GX_SetTexCoordGen(GX_TEXCOORD0, GX_TG_MTX2x4, GX_TG_TEX0, GX_IDENTITY);
    GX_SetTevOrder(GX_TEVSTAGE0, GX_TEXCOORD0, GX_TEXMAP0, GX_COLOR0A0);
    GX_SetTevOp(GX_TEVSTAGE0, GX_MODULATE);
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

void textCentred(float cx, float y, float scale, Rgba c, const char *s, float maxW) {
    float w = textWidth(s, scale);
    if (maxW > 0 && w > maxW) w = maxW;
    text(cx - w / 2, y, scale, c, s, maxW);
}

void textShadow(float x, float y, float scale, Rgba c, const char *s) {
    Rgba dark = { 0, 0, 0, (u8)(c.a * 0.8f) };
    float o = scale > 1.5f ? 2 : 1;
    text(x + o, y + o, scale, dark, s, 0);
    text(x, y, scale, c, s, 0);
}

void textShadowCentred(float cx, float y, float scale, Rgba c, const char *s) {
    textShadow(cx - textWidth(s, scale) / 2, y, scale, c, s);
}

/* ---------- 3D ---------- */

/* (Not nearer: on the console itself, what comes much nearer the eye is drawn stretched.) */
#define NEAR 0.3f

static guVector eyeAt;

void begin3D(float x, float y, float z, float yaw, float roll, float fov, float fogFrom, float fogTo, Rgba fog) {
    Mtx44 proj;
    guPerspective(proj, fov, W / H, NEAR, 220.0f);
    GX_LoadProjectionMtx(proj, GX_PERSPECTIVE);
    focal = (H / 2) / tanf(fov * M_PI / 360.0f);
    guVector eye = { x, y, z }, look = { x - sinf(yaw), y, z - cosf(yaw) }, up = { sinf(roll), cosf(roll), 0 };
    guLookAt(view3D, &eye, &up, &look);
    eyeAt = eye;
    GX_SetZMode(GX_TRUE, GX_LEQUAL, GX_TRUE);
    GX_SetFog(GX_FOG_PERSP_LIN, fogFrom, fogTo, NEAR, 220.0f, gxc(fog));
}

int project(float x, float y, float z, float *sx, float *sy, float *depth) {
    bendPoint(&x, &y, &z);
    guVector p = { x, y, z };
    guVecMultiply(view3D, &p, &p);
    if (p.z > -0.05f) return 0;
    float d = -p.z;
    *sx = W / 2 + p.x / d * focal;
    *sy = H / 2 - p.y / d * focal;
    *depth = d;
    return 1;
}

float pixelsAt(float depth) { return depth > 0.05f ? focal / depth : focal / 0.05f; }

void unproject(float sx, float sy, float *o, float *d) {
    Mtx inv;
    guMtxInverse(view3D, inv);
    guVector p = { (sx - W / 2) / focal, -(sy - H / 2) / focal, -1 };
    /* Only the turn: a direction. */
    guVector r = { inv[0][0] * p.x + inv[0][1] * p.y + inv[0][2] * p.z, inv[1][0] * p.x + inv[1][1] * p.y + inv[1][2] * p.z, inv[2][0] * p.x + inv[2][1] * p.y + inv[2][2] * p.z };
    float l = sqrtf(r.x * r.x + r.y * r.y + r.z * r.z);
    /* On the way: from where the camera is on it, turned back by its heading. */
    o[0] = camWay[0]; o[1] = camWay[1]; o[2] = camWay[2];
    float c = cosf(camHeading), sn = sinf(camHeading);
    d[0] = (c * r.x - sn * r.z) / l; d[1] = r.y / l; d[2] = (sn * r.x + c * r.z) / l;
    (void)eyeAt;
}

/* The colour stage: the texture times the colour (solid: the colour's own alpha), or the colour
   with the texture as how much it covers (soft). */
void tevTextured(int soft) {
    GX_SetNumTexGens(1);
    GX_SetTexCoordGen(GX_TEXCOORD0, GX_TG_MTX2x4, GX_TG_TEX0, GX_IDENTITY);
    GX_SetTevOrder(GX_TEVSTAGE0, GX_TEXCOORD0, GX_TEXMAP0, GX_COLOR0A0);
    if (soft) {
        GX_SetTevColorIn(GX_TEVSTAGE0, GX_CC_ZERO, GX_CC_ZERO, GX_CC_ZERO, GX_CC_RASC);
        GX_SetTevAlphaIn(GX_TEVSTAGE0, GX_CA_ZERO, GX_CA_TEXA, GX_CA_RASA, GX_CA_ZERO);
    } else {
        GX_SetTevColorIn(GX_TEVSTAGE0, GX_CC_ZERO, GX_CC_TEXC, GX_CC_RASC, GX_CC_ZERO);
        GX_SetTevAlphaIn(GX_TEVSTAGE0, GX_CA_ZERO, GX_CA_ZERO, GX_CA_ZERO, GX_CA_RASA);
    }
    /* (Solid: twice, the textures' greys being about a half.) */
    GX_SetTevColorOp(GX_TEVSTAGE0, GX_TEV_ADD, GX_TB_ZERO, soft ? GX_CS_SCALE_1 : GX_CS_SCALE_2, GX_TRUE, GX_TEVPREV);
    GX_SetTevAlphaOp(GX_TEVSTAGE0, GX_TEV_ADD, GX_TB_ZERO, GX_CS_SCALE_1, GX_TRUE, GX_TEVPREV);
}

void blendAdd(int on) {
    GX_SetBlendMode(GX_BM_BLEND, GX_BL_SRCALPHA, on ? GX_BL_ONE : GX_BL_INVSRCALPHA, GX_LO_CLEAR);
}

void unlit3D(void) {
    boxForget();
    GX_ClearVtxDesc();
    GX_SetVtxDesc(GX_VA_POS, GX_DIRECT);
    GX_SetVtxDesc(GX_VA_CLR0, GX_DIRECT);
    GX_SetNumTexGens(0);
    GX_SetChanCtrl(GX_COLOR0A0, GX_DISABLE, GX_SRC_REG, GX_SRC_VTX, GX_LIGHTNULL, GX_DF_NONE, GX_AF_NONE);
    GX_SetTevOrder(GX_TEVSTAGE0, GX_TEXCOORDNULL, GX_TEXMAP_NULL, GX_COLOR0A0);
    GX_SetTevOp(GX_TEVSTAGE0, GX_PASSCLR);
}

/* ---------- Lights: a sun (light 0, for the monsters) and the lamps and the shot (lights 1 to 7) ---------- */

static GXLightObj lightObj[8];
static Rgba ambientNow = { 60, 60, 70, 255 };

void lightAmbient(Rgba c) { ambientNow = c; }

void lightPoint(int slot, float x, float y, float z, Rgba c, float reach) {
    if (slot < 1 || slot > 7) return;
    bendPoint(&x, &y, &z);
    guVector p = { x, y, z };
    guVecMultiply(view3D, &p, &p);
    GXLightObj *l = &lightObj[slot];
    GX_InitLightPos(l, p.x, p.y, p.z);
    GX_InitLightDir(l, 0, -1, 0);
    GX_InitLightColor(l, gxc(c));
    GX_InitLightSpot(l, 0, GX_SP_OFF);
    GX_InitLightDistAttn(l, reach, 0.3f, GX_DA_MEDIUM);
    GX_LoadLightObj(l, GX_LIGHT0 << slot);
}

void lightOff(int slot) {
    if (slot < 1 || slot > 7) return;
    GXLightObj *l = &lightObj[slot];
    GX_InitLightPos(l, 0, 10000, 0);
    GX_InitLightColor(l, (GXColor){ 0, 0, 0, 255 });
    GX_InitLightSpot(l, 0, GX_SP_OFF);
    GX_InitLightDistAttn(l, 1, 0.5f, GX_DA_OFF);
    GX_LoadLightObj(l, GX_LIGHT0 << slot);
}

#define LAMPS_MASK (GX_LIGHT1 | GX_LIGHT2 | GX_LIGHT3 | GX_LIGHT4 | GX_LIGHT5 | GX_LIGHT6 | GX_LIGHT7)

/* Lit by the lamps (the colour from the vertices, or the register); the alpha as it is. */
static void litChannel(int fromVertex, int withSun) {
    GX_SetNumChans(1);
    GX_SetChanCtrl(GX_COLOR0, GX_ENABLE, GX_SRC_REG, fromVertex ? GX_SRC_VTX : GX_SRC_REG, LAMPS_MASK | (withSun ? GX_LIGHT0 : 0), GX_DF_CLAMP, GX_AF_SPOT);
    GX_SetChanCtrl(GX_ALPHA0, GX_DISABLE, GX_SRC_REG, fromVertex ? GX_SRC_VTX : GX_SRC_REG, GX_LIGHTNULL, GX_DF_NONE, GX_AF_NONE);
    GX_SetChanAmbColor(GX_COLOR0, gxc(ambientNow));
}

static void unlitChannel(int fromVertex) {
    GX_SetNumChans(1);
    GX_SetChanCtrl(GX_COLOR0A0, GX_DISABLE, GX_SRC_REG, fromVertex ? GX_SRC_VTX : GX_SRC_REG, GX_LIGHTNULL, GX_DF_NONE, GX_AF_NONE);
}

/* ---------- The scenery: textured quads, made once into lists (one for each texture) ---------- */

typedef struct { float p[12]; Rgba c; short tex, glow, fit; float du, dv; } MQuad;
static MQuad *mq;
static int meshQuads, meshMost, meshTexNow = T_PLAIN, meshGlowNow = 0;
static float meshK = 0;

void meshBend(float k) { meshK = k; }

/* A point of a bent piece: along its arc, z = 0 heading straight on (the same as the way's bends). */
static void bentAt(float *p, float *n) {
    if (meshK == 0) return;
    float s = -p[2], a = meshK * s, c = cosf(a), sn = sinf(a);
    float cx = (c - 1) / meshK, cz = -sn / meshK;
    float x = p[0];
    p[0] = cx + c * x;
    p[2] = cz - sn * x;
    if (n) {
        float nx = n[0], nz = n[2];
        n[0] = c * nx + sn * nz;
        n[2] = -sn * nx + c * nz;
    }
}
static u32 meshRs = 7;

void meshBegin(int maxQuads) {
    meshMost = maxQuads;
    meshQuads = 0;
    mq = malloc(sizeof(MQuad) * maxQuads);
    meshTexNow = T_PLAIN;
    meshGlowNow = 0;
    meshK = 0;
}

void meshTex(int t) { meshTexNow = t; }
void meshGlow(int on) { meshGlowNow = on; }

static float meshRnd(void) { meshRs = meshRs * 1103515245u + 12345u; return ((meshRs >> 8) & 0xFFFF) / 65535.0f; }

static void addQuad(const float *a, const float *b, const float *c, const float *d, Rgba col, int fit) {
    if (!mq || meshQuads >= meshMost) return;
    MQuad *q = &mq[meshQuads++];
    memcpy(q->p, a, 12); memcpy(q->p + 3, b, 12); memcpy(q->p + 6, c, 12); memcpy(q->p + 9, d, 12);
    q->c = col;
    q->tex = meshTexNow;
    q->glow = meshGlowNow;
    q->fit = fit;
    q->du = fit ? 0 : meshRnd();
    q->dv = fit ? 0 : meshRnd();
}

void meshQuad(const float *a, const float *b, const float *c, const float *d, Rgba col) { addQuad(a, b, c, d, col, 0); }
void meshQuadFit(const float *a, const float *b, const float *c, const float *d, Rgba col) { addQuad(a, b, c, d, col, 1); }

void meshBox(float x0, float y0, float z0, float x1, float y1, float z1, Rgba col) {
    float a[3] = { x0, y0, z1 }, b[3] = { x1, y0, z1 }, c[3] = { x1, y1, z1 }, d[3] = { x0, y1, z1 };
    float e[3] = { x0, y0, z0 }, f[3] = { x1, y0, z0 }, g[3] = { x1, y1, z0 }, h[3] = { x0, y1, z0 };
    meshQuad(d, c, b, a, shade(col, 0.86f));  /* front (toward the camera's start) */
    meshQuad(h, g, c, d, shade(col, 1.0f));   /* top */
    meshQuad(e, f, g, h, shade(col, 0.55f));  /* back */
    if (y0 > 0.01f) meshQuad(a, b, f, e, shade(col, 0.4f));  /* bottom (when off the ground) */
    meshQuad(h, d, a, e, shade(col, 0.72f));  /* left */
    meshQuad(c, g, f, b, shade(col, 0.66f));  /* right */
}

#define CELL 1.9f
/* The most quads in one run (65535 corners at most). */
#define RUN 16383
/* The most quads of one texture in a list made (the test's log). */
int meshLargest = 0;

static void lerp3(const float *a, const float *b, float t, float *o) { for (int i = 0; i < 3; i++) o[i] = a[i] + (b[i] - a[i]) * t; }

/* A point of the quad at (u, v): corners a (0, 0), b (1, 0), c (1, 1), d (0, 1). */
static void at2(const MQuad *q, float u, float v, float *o) {
    float ab[3], dc[3];
    lerp3(q->p, q->p + 3, u, ab);
    lerp3(q->p + 9, q->p + 6, u, dc);
    lerp3(ab, dc, v, o);
}

static float dist3(const float *a, const float *b) {
    float x = a[0] - b[0], y = a[1] - b[1], z = a[2] - b[2];
    return sqrtf(x * x + y * y + z * z);
}

/* The quad's normal, turned toward where it is seen from (the way, the camera's height). */
static void normalOf(const MQuad *q, float *n) {
    const float *a = q->p, *b = q->p + 3, *d = q->p + 9;
    float u[3] = { b[0] - a[0], b[1] - a[1], b[2] - a[2] }, v[3] = { d[0] - a[0], d[1] - a[1], d[2] - a[2] };
    n[0] = u[1] * v[2] - u[2] * v[1];
    n[1] = u[2] * v[0] - u[0] * v[2];
    n[2] = u[0] * v[1] - u[1] * v[0];
    float l = sqrtf(n[0] * n[0] + n[1] * n[1] + n[2] * n[2]);
    if (l < 1e-6f) { n[0] = 0; n[1] = 1; n[2] = 0; return; }
    n[0] /= l; n[1] /= l; n[2] /= l;
    float cx = (q->p[0] + q->p[6]) / 2, cy = (q->p[1] + q->p[7]) / 2;
    float ax = fabsf(n[0]), ay = fabsf(n[1]), az = fabsf(n[2]);
    float want;
    if (ay >= ax && ay >= az) want = (1.6f - cy) * n[1];
    else if (ax >= az) want = -cx * n[0];
    else want = n[2];
    if (want < 0) { n[0] = -n[0]; n[1] = -n[1]; n[2] = -n[2]; }
}

static void uvOf(const MQuad *q, const float *n, const float *p, float u, float v, float *s, float *t) {
    if (q->fit) { *s = u; *t = 1 - v; return; }
    float m = texMetres(q->tex);
    float ax = fabsf(n[0]), ay = fabsf(n[1]), az = fabsf(n[2]);
    if (ay >= ax && ay >= az) { *s = p[0] / m; *t = p[2] / m; }
    else if (ax >= az) { *s = p[2] / m; *t = -p[1] / m; }
    else { *s = p[0] / m; *t = -p[1] / m; }
    *s += q->du;
    *t += q->dv;
}

static int cellsOf(const MQuad *q, int *nu, int *nv) {
    if (q->fit || q->glow || q->tex >= T_GLOW) { *nu = *nv = 1; return 1; }
    float lu = fmaxf(dist3(q->p, q->p + 3), dist3(q->p + 9, q->p + 6)), lv = fmaxf(dist3(q->p, q->p + 9), dist3(q->p + 3, q->p + 6));
    *nu = (int)ceilf(lu / CELL);
    *nv = (int)ceilf(lv / CELL);
    if (*nu < 1) *nu = 1;
    if (*nv < 1) *nv = 1;
    if (*nu > 8) *nu = 8;
    if (*nv > 8) *nv = 8;
    return *nu * *nv;
}

static void vertex(const float *p, const float *n, Rgba c, float s, float t) {
    GX_Position3f32(p[0], p[1], p[2]);
    GX_Normal3s8((s8)(n[0] * 63), (s8)(n[1] * 63), (s8)(n[2] * 63));
    GX_Color4u8(c.r, c.g, c.b, c.a);
    GX_TexCoord2f32(s, t);
}

static void sceneDesc(void) {
    boxForget();
    GX_ClearVtxDesc();
    GX_SetVtxDesc(GX_VA_POS, GX_DIRECT);
    GX_SetVtxDesc(GX_VA_NRM, GX_DIRECT);
    GX_SetVtxDesc(GX_VA_CLR0, GX_DIRECT);
    GX_SetVtxDesc(GX_VA_TEX0, GX_DIRECT);
}

void meshEnd(DList *out) {
    memset(out, 0, sizeof *out);
    if (!mq || meshQuads == 0) { free(mq); mq = NULL; return; }
    /* One list for each texture and kind (lit, glowing, soft), soft ones last. */
    for (int pass = 0; pass < 3; pass++)
        for (int tex = 0; tex < TEXTURES; tex++) {
            int soft = tex >= T_GLOW;
            int count = 0;
            for (int i = 0; i < meshQuads; i++) {
                MQuad *q = &mq[i];
                if (q->tex != tex) continue;
                int kind = soft ? 2 : q->glow ? 1 : 0;
                if (kind != pass) continue;
                int nu, nv;
                count += cellsOf(q, &nu, &nv);
            }
            if (!count || out->parts >= DPARTS) continue;
            /* (A run of quads holds at most 65535 corners: more are cut into runs. A count that went
               round would leave the rest of the corners read as commands, garbling all after.) */
            if (count > meshLargest) meshLargest = count;
            int runs = (count + RUN - 1) / RUN;
            u32 room = ((u32)count * 4 * 28 + (u32)runs * 8 + 64 + 31) & ~31;
            u8 *buf = memalign(32, room);
            if (!buf) continue;
            DCInvalidateRange(buf, room);
            sceneDesc();
            GX_BeginDispList(buf, room);
            int left = count, run = left < RUN ? left : RUN;
            GX_Begin(GX_QUADS, GX_VTXFMT4, run * 4);
            for (int i = 0; i < meshQuads; i++) {
                MQuad *q = &mq[i];
                if (q->tex != tex) continue;
                int kind = soft ? 2 : q->glow ? 1 : 0;
                if (kind != pass) continue;
                int nu, nv;
                cellsOf(q, &nu, &nv);
                float n[3];
                normalOf(q, n);
                for (int j = 0; j < nv; j++)
                    for (int k = 0; k < nu; k++) {
                        float u0 = (float)k / nu, u1 = (float)(k + 1) / nu, v0 = (float)j / nv, v1 = (float)(j + 1) / nv;
                        float cu[4] = { u0, u1, u1, u0 }, cv[4] = { v0, v0, v1, v1 };
                        for (int c = 0; c < 4; c++) {
                            float p[3], s, t;
                            at2(q, cu[c], cv[c], p);
                            uvOf(q, n, p, cu[c], cv[c], &s, &t);
                            float bn[3] = { n[0], n[1], n[2] };
                            bentAt(p, bn);
                            vertex(p, bn, q->c, s, t);
                        }
                        left--;
                        if (--run == 0 && left > 0) {
                            GX_End();
                            run = left < RUN ? left : RUN;
                            GX_Begin(GX_QUADS, GX_VTXFMT4, run * 4);
                        }
                    }
            }
            GX_End();
            u32 size = GX_EndDispList();
            if (!size) { free(buf); continue; }
            DPart *dp = &out->part[out->parts++];
            dp->list = buf;
            dp->size = size;
            dp->sum = sumOf(buf, size);
            dp->tex = tex;
            dp->kind = pass;
        }
    free(mq);
    mq = NULL;
}

void freeList(DList *d) {
    for (int i = 0; i < d->parts; i++) free(d->part[i].list);
    memset(d, 0, sizeof *d);
}

int listPartOk(const DList *d, int i) {
    if (i < 0 || i >= d->parts) return 1;
    return sumOf(d->part[i].list, d->part[i].size) == d->part[i].sum;
}

void drawList(const DList *d, float x, float y, float z) {
    if (!d->parts) return;
    Mtx m, mv;
    guMtxTrans(m, x, y, z);
    bendMtx(m, m);
    guMtxConcat(view3D, m, mv);
    GX_LoadPosMtxImm(mv, GX_PNMTX0);
    GX_LoadNrmMtxImm(mv, GX_PNMTX0);
    sceneDesc();
    int kindNow = -1;
    for (int i = 0; i < d->parts; i++) {
        const DPart *p = &d->part[i];
        if (p->kind != kindNow) {
            kindNow = p->kind;
            if (kindNow == 0) litChannel(1, 0); else unlitChannel(1);
            tevTextured(kindNow == 2);
            if (kindNow == 2) GX_SetZMode(GX_TRUE, GX_LEQUAL, GX_FALSE);
        }
        texUse(p->tex);
        GX_CallDispList(p->list, p->size);
    }
    if (kindNow == 2) GX_SetZMode(GX_TRUE, GX_LEQUAL, GX_TRUE);
}

/* ---------- Lit boxes (the monsters) ---------- */

static u8 *cubeList;
static u32 cubeSize, cubeSum;

static void makeCube(void) {
    boxForget();
    static const float n[6][3] = { { 0, 0, 1 }, { 0, 0, -1 }, { 0, 1, 0 }, { 0, -1, 0 }, { 1, 0, 0 }, { -1, 0, 0 } };
    static const float v[6][4][3] = {
        { { -.5f, -.5f, .5f }, { .5f, -.5f, .5f }, { .5f, .5f, .5f }, { -.5f, .5f, .5f } },
        { { .5f, -.5f, -.5f }, { -.5f, -.5f, -.5f }, { -.5f, .5f, -.5f }, { .5f, .5f, -.5f } },
        { { -.5f, .5f, .5f }, { .5f, .5f, .5f }, { .5f, .5f, -.5f }, { -.5f, .5f, -.5f } },
        { { -.5f, -.5f, -.5f }, { .5f, -.5f, -.5f }, { .5f, -.5f, .5f }, { -.5f, -.5f, .5f } },
        { { .5f, -.5f, .5f }, { .5f, -.5f, -.5f }, { .5f, .5f, -.5f }, { .5f, .5f, .5f } },
        { { -.5f, -.5f, -.5f }, { -.5f, -.5f, .5f }, { -.5f, .5f, .5f }, { -.5f, .5f, -.5f } },
    };
    static const float uv[4][2] = { { 0, 1 }, { 1, 1 }, { 1, 0 }, { 0, 0 } };
    u32 room = 2048;
    cubeList = memalign(32, room);
    DCInvalidateRange(cubeList, room);
    GX_ClearVtxDesc();
    GX_SetVtxDesc(GX_VA_POS, GX_DIRECT);
    GX_SetVtxDesc(GX_VA_NRM, GX_DIRECT);
    GX_SetVtxDesc(GX_VA_TEX0, GX_DIRECT);
    GX_BeginDispList(cubeList, room);
    GX_Begin(GX_QUADS, GX_VTXFMT6, 24);
    for (int f = 0; f < 6; f++)
        for (int k = 0; k < 4; k++) {
            GX_Position3f32(v[f][k][0], v[f][k][1], v[f][k][2]);
            GX_Normal3f32(n[f][0], n[f][1], n[f][2]);
            GX_TexCoord2f32(uv[k][0] * 0.5f + f * 0.17f, uv[k][1] * 0.5f + f * 0.29f);
        }
    GX_End();
    cubeSize = GX_EndDispList();
    cubeSum = sumOf(cubeList, cubeSize);
}

int cubeOk(void) {
    if (!cubeList || sumOf(cubeList, cubeSize) == cubeSum) return 1;
    free(cubeList);
    cubeList = NULL;
    return 0;
}

void litSetup(Rgba sun, Rgba sky, float dx, float dy, float dz) {
    if (!cubeList) makeCube();
    guVector dir = { dx * 100000.0f, dy * 100000.0f, dz * 100000.0f };
    /* Only the turn of the view (a direction). */
    Mtx turn;
    guMtxCopy(view3D, turn);
    turn[0][3] = turn[1][3] = turn[2][3] = 0;
    guVecMultiply(turn, &dir, &dir);
    GXLightObj *l = &lightObj[0];
    GX_InitLightPos(l, dir.x, dir.y, dir.z);
    GX_InitLightColor(l, gxc(sun));
    GX_InitLightSpot(l, 0, GX_SP_OFF);
    GX_InitLightDistAttn(l, 0, 0, GX_DA_OFF);
    GX_LoadLightObj(l, GX_LIGHT0);
    ambientNow = sky;
    boxMode = -1;
}

static void placeCube(Mtx m) {
    Mtx mv, inv, nrm, w;
    bendMtx(m, w);
    guMtxConcat(view3D, w, mv);
    GX_LoadPosMtxImm(mv, GX_PNMTX0);
    if (guMtxInverse(mv, inv)) {
        guMtxTranspose(inv, nrm);
        GX_LoadNrmMtxImm(nrm, GX_PNMTX0);
    } else {
        GX_LoadNrmMtxImm(mv, GX_PNMTX0);
    }
}

/* Boxes from here on: lit (1) or glowing (0), the state set once for a run of them. */
static void boxState(int lit) {
    if (!cubeList) makeCube();
    if (boxMode == lit) return;
    if (boxMode < 0) {
        GX_ClearVtxDesc();
        GX_SetVtxDesc(GX_VA_POS, GX_DIRECT);
        GX_SetVtxDesc(GX_VA_NRM, GX_DIRECT);
        GX_SetVtxDesc(GX_VA_TEX0, GX_DIRECT);
        tevTextured(0);
        boxTex = -1;
    }
    if (lit) litChannel(0, 1); else unlitChannel(0);
    boxMode = lit;
}

void boxesDone(void) { boxForget(); }

void litBoxT(Mtx m, Rgba col, int tex) {
    boxState(1);
    placeCube(m);
    GX_SetChanMatColor(GX_COLOR0A0, gxc(col));
    if (tex != boxTex) { texUse(tex); boxTex = tex; }
    GX_CallDispList(cubeList, cubeSize);
}

void litBox(Mtx m, Rgba col) { litBoxT(m, col, T_PLAIN); }

void glowBox(Mtx m, Rgba col) {
    boxState(0);
    placeCube(m);
    GX_SetChanMatColor(GX_COLOR0A0, gxc(col));
    if (boxTex != T_PLAIN) { texUse(T_PLAIN); boxTex = T_PLAIN; }
    GX_CallDispList(cubeList, cubeSize);
}

/* ---------- Soft quads: glows, decals, particles ---------- */

static void softState(int tex) {
    GX_ClearVtxDesc();
    GX_SetVtxDesc(GX_VA_POS, GX_DIRECT);
    GX_SetVtxDesc(GX_VA_CLR0, GX_DIRECT);
    GX_SetVtxDesc(GX_VA_TEX0, GX_DIRECT);
    unlitChannel(1);
    tevTextured(tex >= T_GLOW);
    texUse(tex);
    boxMode = -1;
}

static void softVtx(float x, float y, float z, Rgba c, float s, float t) {
    GX_Position3f32(x, y, z);
    GX_Color4u8(c.r, c.g, c.b, c.a);
    GX_TexCoord2f32(s, t);
}

void billboardT(float x, float y, float z, float size, Rgba c, int tex) {
    bendPoint(&x, &y, &z);
    guVector p = { x, y, z };
    guVecMultiply(view3D, &p, &p);
    Mtx id;
    guMtxIdentity(id);
    GX_LoadPosMtxImm(id, GX_PNMTX0);
    softState(tex);
    float s = size / 2;
    GX_Begin(GX_QUADS, GX_VTXFMT5, 4);
    softVtx(p.x - s, p.y - s, p.z, c, 0, 1);
    softVtx(p.x + s, p.y - s, p.z, c, 1, 1);
    softVtx(p.x + s, p.y + s, p.z, c, 1, 0);
    softVtx(p.x - s, p.y + s, p.z, c, 0, 0);
    GX_End();
}

void billboard(float x, float y, float z, float size, Rgba c) { billboardT(x, y, z, size, c, T_GLOW); }

/* Many small ones at once (snow, dust): begin, then each, then end. */
static int puffsLeft = 0, puffsOpen = 0;

void puffsBegin(int n, int tex) {
    Mtx id;
    guMtxIdentity(id);
    GX_LoadPosMtxImm(id, GX_PNMTX0);
    softState(tex);
    if (n > 16383) n = 16383;
    puffsLeft = n;
    puffsOpen = n > 0;
    if (puffsOpen) GX_Begin(GX_QUADS, GX_VTXFMT5, n * 4);
}

void puff(float x, float y, float z, float size, Rgba c) {
    if (puffsLeft <= 0) return;
    puffsLeft--;
    bendPoint(&x, &y, &z);
    guVector p = { x, y, z };
    guVecMultiply(view3D, &p, &p);
    float s = size / 2;
    softVtx(p.x - s, p.y - s, p.z, c, 0, 1);
    softVtx(p.x + s, p.y - s, p.z, c, 1, 1);
    softVtx(p.x + s, p.y + s, p.z, c, 1, 0);
    softVtx(p.x - s, p.y + s, p.z, c, 0, 0);
}

void puffsEnd(void) {
    /* What was not drawn: out of sight (the count was given at the start). */
    while (puffsLeft > 0) { puffsLeft--; for (int k = 0; k < 4; k++) softVtx(0, 0, 1, (Rgba){ 0, 0, 0, 0 }, 0, 0); }
    if (puffsOpen) GX_End();
    puffsOpen = 0;
}

void decal(const float *at, int axis, float size, float turn, Rgba c, int tex) {
    /* A square lying on a plane across [axis] (0: x, a wall; 1: y, the ground; 2: z), turned by [turn]. */
    GX_LoadPosMtxImm(view3D, GX_PNMTX0);
    softState(tex);
    float s = size / 2, cs = cosf(turn) * s, sn = sinf(turn) * s;
    float du[2] = { cs, sn }, dv[2] = { -sn, cs };
    float q[4][3];
    const float k[4][2] = { { -1, -1 }, { 1, -1 }, { 1, 1 }, { -1, 1 } };
    for (int i = 0; i < 4; i++) {
        float a = k[i][0] * du[0] + k[i][1] * dv[0], b = k[i][0] * du[1] + k[i][1] * dv[1];
        q[i][0] = at[0]; q[i][1] = at[1]; q[i][2] = at[2];
        if (axis == 0) { q[i][2] += a; q[i][1] += b; }
        else if (axis == 1) { q[i][0] += a; q[i][2] += b; }
        else { q[i][0] += a; q[i][1] += b; }
        bendPoint(&q[i][0], &q[i][1], &q[i][2]);
    }
    GX_Begin(GX_QUADS, GX_VTXFMT5, 4);
    softVtx(q[0][0], q[0][1], q[0][2], c, 0, 1);
    softVtx(q[1][0], q[1][1], q[1][2], c, 1, 1);
    softVtx(q[2][0], q[2][1], q[2][2], c, 1, 0);
    softVtx(q[3][0], q[3][1], q[3][2], c, 0, 0);
    GX_End();
}

void quad3D(const float *a, const float *b, const float *c, const float *d, Rgba col, int tex) {
    GX_LoadPosMtxImm(view3D, GX_PNMTX0);
    softState(tex);
    float q[4][3] = { { a[0], a[1], a[2] }, { b[0], b[1], b[2] }, { c[0], c[1], c[2] }, { d[0], d[1], d[2] } };
    for (int i = 0; i < 4; i++) bendPoint(&q[i][0], &q[i][1], &q[i][2]);
    GX_Begin(GX_QUADS, GX_VTXFMT5, 4);
    softVtx(q[0][0], q[0][1], q[0][2], col, 0, 1);
    softVtx(q[1][0], q[1][1], q[1][2], col, 1, 1);
    softVtx(q[2][0], q[2][1], q[2][2], col, 1, 0);
    softVtx(q[3][0], q[3][1], q[3][2], col, 0, 0);
    GX_End();
}

void line3D(float x0, float y0, float z0, float x1, float y1, float z1, Rgba c) {
    bendPoint(&x0, &y0, &z0);
    bendPoint(&x1, &y1, &z1);
    GX_LoadPosMtxImm(view3D, GX_PNMTX0);
    unlit3D();
    boxMode = -1;
    GX_Begin(GX_LINES, GX_VTXFMT2, 2);
    GX_Position3f32(x0, y0, z0); GX_Color4u8(c.r, c.g, c.b, c.a);
    GX_Position3f32(x1, y1, z1); GX_Color4u8(c.r, c.g, c.b, c.a);
    GX_End();
}

/* 2D with a soft texture (clouds): quads in the layout's units. */
void soft2D(int tex) {
    boxForget();
    GX_ClearVtxDesc();
    GX_SetVtxDesc(GX_VA_POS, GX_DIRECT);
    GX_SetVtxDesc(GX_VA_CLR0, GX_DIRECT);
    GX_SetVtxDesc(GX_VA_TEX0, GX_DIRECT);
    unlitChannel(1);
    tevTextured(1);
    texUse(tex);
}

void softRect(float x0, float y0, float x1, float y1, Rgba c) {
    GX_Begin(GX_QUADS, GX_VTXFMT1, 4);
    GX_Position2f32(x0, y0); GX_Color4u8(c.r, c.g, c.b, c.a); GX_TexCoord2f32(0, 0);
    GX_Position2f32(x1, y0); GX_Color4u8(c.r, c.g, c.b, c.a); GX_TexCoord2f32(1, 0);
    GX_Position2f32(x1, y1); GX_Color4u8(c.r, c.g, c.b, c.a); GX_TexCoord2f32(1, 1);
    GX_Position2f32(x0, y1); GX_Color4u8(c.r, c.g, c.b, c.a); GX_TexCoord2f32(0, 1);
    GX_End();
}

/* ---------- For Attacca World (../source/world.c, the game in the World) ---------- */

/* (As Attacca TV's Box: a part of the screen in the layout's units.) */
typedef struct { float x, y, w, h; } TvBox;

static float pixelsX(void) { return rmode->fbWidth / W; }
static float pixelsY(void) { return rmode->efbHeight / H; }

void clipTo(TvBox b) {
    int x = (int)(b.x * pixelsX() + 0.5f), y = (int)(b.y * pixelsY() + 0.5f);
    int r = (int)((b.x + b.w) * pixelsX() + 0.5f), d = (int)((b.y + b.h) * pixelsY() + 0.5f);
    if (x < 0) x = 0;
    if (y < 0) y = 0;
    if (r > rmode->fbWidth) r = rmode->fbWidth;
    if (d > rmode->efbHeight) d = rmode->efbHeight;
    if (r <= x || d <= y) { r = x + 1; d = y + 1; }
    GX_SetScissor(x, y, r - x, d - y);
}

void viewTo(TvBox b) {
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

void textMode(void) { flat(); }

/* (Art-tacca's picture does not show in the game.) */
void artInit(void) {}
void artPieces(const u8 *p, const u8 *end) {}
void artForget(void) {}
int artPaint(TvBox b) { return 0; }
