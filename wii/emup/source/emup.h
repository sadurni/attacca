/* What the parts of Attacca'em'up share. */
#ifndef EMUP_H
#define EMUP_H

#include <gccore.h>
#include "gu_c.h"
#include "tex.h"

typedef struct { u8 r, g, b, a; } Rgba;

/* The layout: W wide (wider on a 16:9 TV), 480 high. */
extern float W;
#define H 480.0f
extern int spanish;

u64 nowMs(void);
const char *say(const char *en, const char *es);

/* ---------- Colours ---------- */
Rgba rgba(float r, float g, float b, float a);
Rgba mixc(Rgba a, Rgba b, float t);
/* Lighter (k > 1) or darker (k < 1), keeping its alpha. */
Rgba shade(Rgba c, float k);
Rgba alpha(Rgba c, float a);

/* ---------- Drawing (gfx.c) ---------- */
void gfxInit(void);
/* The vertex formats set again (after Attacca World, which sets its own). */
void gfxFormats(void);
/* Shows what was drawn, and waits for the next picture. */
void gfxShow(void);
void gfxClearColour(Rgba c);
/* Flat 2D in the layout's units (top left 0, 0). */
void begin2D(void);
void flat(void);
/* The flat attributes set again if other drawing changed them (before vtx() runs of one's own). */
void flatEnsure(void);
void vtx(float x, float y, Rgba c);
void rect(float x0, float y0, float x1, float y1, Rgba top, Rgba bottom);
void disc(float cx, float cy, float r, Rgba in, Rgba out);
void ring(float cx, float cy, float r, float width, Rgba c);
void box(float x0, float y0, float x1, float y1, float r, Rgba c);
float textWidth(const char *s, float scale);
void text(float x, float y, float scale, Rgba c, const char *s, float maxW);
void textCentred(float cx, float y, float scale, Rgba c, const char *s, float maxW);
/* Words with a dark edge, to read over anything. */
void textShadow(float x, float y, float scale, Rgba c, const char *s);
void textShadowCentred(float cx, float y, float scale, Rgba c, const char *s);

/* 3D: the camera at (x, y, z) looking along -z, turned by [yaw] (radians, + to the left) and tilted
   by [roll]; the field of view [fov] degrees; haze from [fogFrom] to [fogTo] in [fog]'s colour. */
void begin3D(float x, float y, float z, float yaw, float roll, float fov, float fogFrom, float fogTo, Rgba fog);
/* Where a point of the world is on the screen (layout units), and how far: 0 when behind the eye. */
int project(float x, float y, float z, float *sx, float *sy, float *depth);
/* The scale of the screen at that depth: layout units for one unit of the world. */
float pixelsAt(float depth);
/* The line from the eye through a point of the screen: where it starts, and its direction. */
void unproject(float sx, float sy, float *origin, float *dir);
extern Mtx view3D;
void unlit3D(void);
/* The texture times the colour (solid), or the colour with the texture as how much it covers (soft). */
void tevTextured(int soft);
/* Light added (1) or laid over (0). */
void blendAdd(int on);

/* Lights: the lamps and the shot (slots 1 to 7, a point each, fading over [reach] metres); the
   ambient light all gets. */
void lightAmbient(Rgba c);
void lightPoint(int slot, float x, float y, float z, Rgba c, float reach);
void lightOff(int slot);

/* The scenery: textured quads made once into lists, one for each texture (lit by the lamps, glowing,
   or soft); quads larger than a step are cut smaller for the light. */
#define DPARTS 28
typedef struct { u8 *list; u32 size; u32 sum; short tex, kind; } DPart;
typedef struct { DPart part[DPARTS]; int parts; } DList;
void meshBegin(int maxQuads);
/* The texture and kind of what follows. */
void meshTex(int t);
void meshGlow(int on);
/* A quad, its texture laid along it (metres); or fitted once over it (corners: bottom left, bottom
   right, top right, top left). */
void meshQuad(const float *a, const float *b, const float *c, const float *d, Rgba col);
void meshQuadFit(const float *a, const float *b, const float *c, const float *d, Rgba col);
/* A box from (x0, y0, z0) to (x1, y1, z1), its faces shaded as lit from above and the front. */
void meshBox(float x0, float y0, float z0, float x1, float y1, float z1, Rgba col);
/* What follows (to the end) bent along the way: [k] radians a metre (+ to the left), from z = 0. */
void meshBend(float k);
void meshEnd(DList *out);
void freeList(DList *d);
void drawList(const DList *d, float x, float y, float z);
/* Whether part [i] of a list is still as it was made (a check against memory gone wrong). */
int listPartOk(const DList *d, int i);
/* The same for the monsters' cube; made again (and 0) when it was not. */
int cubeOk(void);
/* The way's bends: where the middle of the way is at [z] (the way's own length along -z) in the
   world, and which way it heads there (radians, + to the left). Everything of the way's (scenery,
   monsters, marks, lights) is placed through it; NULL: straight. */
typedef void (*BendFn)(float z, float *cx, float *cz, float *heading);
void gfxBend(BendFn f);
/* A point of the way in the world. */
void bendPoint(float *x, float *y, float *z);
/* Where the camera is on the way (for shots: unproject gives a line on the way). */
void gfxCameraOnWay(float x, float y, float z, float heading);

/* Lit boxes (the monsters): a unit cube, placed by [m], in [col], textured (GX's light: a sun, the
   lamps, the sky). */
void litSetup(Rgba sun, Rgba sky, float dx, float dy, float dz);
void litBoxT(Mtx m, Rgba col, int tex);
void litBox(Mtx m, Rgba col);
/* The same, glowing (eyes, lamps): not lit. */
void glowBox(Mtx m, Rgba col);
/* After a run of boxes, before other drawing sets its own state. */
void boxesDone(void);
/* A flat quad facing the camera, at a point of the world (glows, kits, sparks), soft. */
void billboard(float x, float y, float z, float size, Rgba c);
void billboardT(float x, float y, float z, float size, Rgba c, int tex);
/* Many of them in one go (snow, dust): [n] given first, then each. */
void puffsBegin(int n, int tex);
void puff(float x, float y, float z, float size, Rgba c);
void puffsEnd(void);
/* A square lying on a wall (axis 0), the ground (1) or across the way (2). */
void decal(const float *at, int axis, float size, float turn, Rgba c, int tex);
void quad3D(const float *a, const float *b, const float *c, const float *d, Rgba col, int tex);
/* A line in the world (rain). */
void line3D(float x0, float y0, float z0, float x1, float y1, float z1, Rgba c);
/* 2D with a soft texture (clouds): soft2D, then the rects, then flat(). */
void soft2D(int tex);
void softRect(float x0, float y0, float x1, float y1, Rgba c);

#endif
