/* Textures made when the game starts (tex.c): grey patterns the colours are laid over. */
#ifndef TEX_H
#define TEX_H

#include <gccore.h>

enum {
    T_PLAIN, T_ASPHALT, T_PAVE, T_BRICK, T_PLASTER, T_WINDOW, T_DOOR, T_STONE, T_FLAGS, T_WOOD,
    T_METAL, T_SKIN, T_CLOTH, T_BOARDS, T_SHUTTER,
    /* Soft shapes, their brightness also how much they cover: */
    T_GLOW, T_SPLAT, T_HOLE, T_FOG, T_WEB,
    TEXTURES
};

void texInit(void);
/* Puts texture [t] on the graphics' first map. */
void texUse(int t);
/* How many metres one repeat of [t] covers on a surface (laid along it). */
float texMetres(int t);

#endif
