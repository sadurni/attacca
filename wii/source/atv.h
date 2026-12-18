/* What the parts of Attacca TV share. */
#ifndef ATV_H
#define ATV_H

#include <gccore.h>
#include "gu_c.h"

typedef struct { u8 r, g, b, a; } Rgba;

/* A part of the screen, in the layout's units (W wide, 480 high). */
typedef struct { float x, y, w, h; } Box;

/* Drawing (main.c): plain coloured shapes, and the console font as a texture for words. */
void vtx(float x, float y, Rgba c);
void flat(void);
void textMode(void);
/* Drawing only inside [b] (2D), or with the 3D view fitted to it; back to the whole screen. */
void clipTo(Box b);
void viewTo(Box b);
void viewAll(void);
/* A box's size in the screen's own pixels (rounded up to a multiple of [step]). */
int pixelsWide(float w, int step);
int pixelsHigh(float h, int step);

u64 nowMs(void);

/* Attacca O'rama, drawn by the computer and painted here (orama.c). */
void oramaInit(void);
/* A datagram of a frame ("ATVD"), from the network thread. */
void oramaReceive(const u8 *data, int length);
/* Paints the newest whole frame (drawn at [b]'s size) into [b]; 0 when none came lately. */
int oramaPaint(Box b);

/* Attacca World, worked out by the computer and drawn here in 3D (world.c), and over the same
   connection Art-tacca's painting as a picture (art.c). */
void worldInit(void);
/* What shows: the World (at [world]'s size) and Art-tacca (a picture of [artW] × [artH] pixels), and
   who sends what plays (network order): the connection follows, told when what shows changes. */
void worldWant(int world, int art, u32 ip, Box worldBox, int artW, int artH);
/* Letters added to what shows of the World ("H": Attacca'em'up in it), lines said to the sender on
   the World's connection (its shots), and the sender's moment shown last (ms). */
void worldAlso(const char *letters);
void worldSay(const char *line);
double worldShownAt(void);
/* Draws the World as it is a moment behind the newest frame, into [b]; 0 when none came lately. */
int worldPaint(Box b);
/* Whether drawing the World takes too long for every picture (then it is drawn every other one). */
int worldSlow(void);
/* A line of figures: pictures drawn a second, how long one takes, frames and bytes come a second. */
void worldStats(char *out, int size);

/* Art-tacca's picture (art.c): pieces of it as they come (from the network thread), and painted into [b]. */
void artInit(void);
void artPieces(const u8 *p, const u8 *end);
void artForget(void);
int artPaint(Box b);

#endif
