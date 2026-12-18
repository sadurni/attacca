/* Attacca'em'up's sounds (sound.c). */
#ifndef SOUND_H
#define SOUND_H

enum { SHOT, EMPTY, RELOAD, HIT, KILL, GROAN1, GROAN2, GROAN3, ROAR, HURT, KIT, BELL, GLASS, SMASH, COIN, LASER, TORPEDO, TWANG, THROW, SOUNDS };

void soundInit(void);
/* [pan] 0 left … 1 right, [volume] 0 … 1. */
void play(int id, float pan, float volume);

#endif
