/* Attacca'em'up in Attacca World (hunt.c). */
#ifndef HUNT_H
#define HUNT_H

void huntInit(void);
/* Into the World (1) or out of it, to the street game (0). */
void huntStart(int on);
/* One picture: the remotes read, the World drawn with the game over it. */
void huntFrame(void);

#endif
