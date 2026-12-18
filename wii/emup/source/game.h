/* Attacca'em'up's play (game.c). */
#ifndef GAME_H
#define GAME_H

/* [bots]: both players played by the game itself (a test). */
void gameInit(int bots);
/* One picture: the remotes read, the level moved on, all drawn. */
void gameFrame(void);
/* A file of the game's beside it (on the SD card, or the USB drive). */
const char *gameFile(const char *name);

#endif
