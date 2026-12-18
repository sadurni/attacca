/* Where a level is (scene.c): a street at night or a crypt, in the song's colours, along the way
   (its own length along -z, bending now and then in the world). */
#ifndef SCENE_H
#define SCENE_H

#include "link.h"

/* Width of the way (x from -WAY to +WAY), and the length of one piece of scenery. */
#define WAY 3.4f
#define SEG 6.0f

/* Made for a level (NULL: a dark street of no song in particular). */
void sceneBuild(const Plan *p);
/* The sky (2D, before the 3D): [flash] 0 … 1 for lightning. */
void sceneSky(float t, float flash);
/* Begins the 3D view from the camera, with the scene's haze. */
void sceneCamera(float x, float y, float z, float yaw, float roll, float flash);
/* The lamps or torches nearest the camera as lights (and the shot's, [muzzle] 0 … 1). */
void sceneLights(float camX, float camZ, float t, float muzzle);
/* The scenery from [camZ] on. */
void sceneDraw(float camZ, float t);
/* What glows (lamps, torches, candles, the festive lights), over the rest, light added. */
void sceneGlows(float camZ, float t);
/* What is in the air around the camera: rain, snow, dust, papers, low fog. */
void sceneAir(float camX, float camZ, float t);
/* Where a shot that hit nothing strikes: a wall (axis 0), the ground or the ceiling (axis 1). */
int sceneHit(const float *origin, const float *dir, float *at, int *axis);
int scenePlace(void);
/* What can be broken under the sight at (sx, sy), nearer than [within]: a lamp or torch ([what] 0) or
   a lit window (1), of piece [piece], its [idx]. */
int sceneTarget(float camZ, float sx, float sy, float within, float *depth, int *what, int *piece, int *idx);
/* Breaks it; [at]: where it was (for the pieces flying). */
void sceneBreak(int what, int piece, int idx, float *at);
/* Which way the way heads where the camera is (radians, + to the left). */
float sceneHeading(void);
/* Checks one part of the scenery's lists against memory gone wrong: 0 fine, or 1 + the kind that was not. */
int sceneCheckStep(void);
/* The light the monsters get: a sun (from the lamps or torches) and the sky. */
Rgba sceneLight(void);
Rgba sceneAmbient(void);

#endif
