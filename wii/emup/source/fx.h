/* Marks left on the scenery (fx.c): where stray shots struck, and blood on the ground. */
#ifndef FX_H
#define FX_H

void fxHole(const float *at, int axis);
void fxSplat(float x, float z, float size);
void fxDraw(float camZ);
void fxClear(void);

#endif
