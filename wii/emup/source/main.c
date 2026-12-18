/*
 * Attacca'em'up for the Wii: a shooting game for two (a Wii Remote each, in a gun if you have one)
 * in which every song Attacca plays is a level, its monsters coming with the music: more and fiercer
 * where it is loud, a breather where it is quiet, the boss at its loudest. Attacca (Desktop, or the
 * phone through the Attacca TV app) plays the list and works each level out (TvGame.kt in Attacca's
 * core); this plays it in time with the song. Two places to play: Attacca World itself, its land and
 * its creatures, seen through the traveller's eyes (hunt.c, the first), or the street at night and
 * the crypt (game.c); 2 goes from one to the other. Opened from the Homebrew Channel (SD card or USB).
 *
 * MIT licence, as the rest of Attacca.
 */
#include "emup.h"
#include "game.h"
#include "hunt.h"
#include "link.h"
#include "sound.h"
#include <wiiuse/wpad.h>
#include <fat.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

int spanish = 0;
static volatile int quit = 0;

const char *say(const char *en, const char *es) { return spanish ? es : en; }

/* Where the game's own files are: beside it on the SD card, or on the USB drive. */
static char home[48] = "sd:/apps/attacca-emup";

const char *gameFile(const char *name) {
    static char path[96];
    snprintf(path, sizeof path, "%s/%s", home, name);
    return path;
}

static int exists(const char *path) {
    FILE *f = fopen(path, "r");
    if (!f) return 0;
    fclose(f);
    return 1;
}

static void powerOff(void) { quit = 2; }
static void remotePower(s32 chan) { quit = 2; }

int worldSlow(void);

int main(int argc, char **argv) {
    fatInitDefault();
    /* Opened from the USB drive: its files there. */
    if (argc > 0 && argv[0] && strncmp(argv[0], "usb:", 4) == 0) snprintf(home, sizeof home, "usb:/apps/attacca-emup");
    else if (!exists("sd:/apps/attacca-emup/boot.dol") && exists("usb:/apps/attacca-emup/boot.dol")) snprintf(home, sizeof home, "usb:/apps/attacca-emup");
    gfxInit();
    CONF_Init();
    spanish = CONF_GetLanguage() == CONF_LANG_SPANISH;
    WPAD_Init();
    for (int i = 0; i < 2; i++) {
        WPAD_SetDataFormat(i, WPAD_FMT_BTNS_ACC_IR);
        WPAD_SetVRes(i, (u32)(W + 0.5f), (u32)H);
    }
    SYS_SetPowerCallback(powerOff);
    WPAD_SetPowerButtonCallback(remotePower);
    soundInit();
    linkInit();
    srand(nowMs());
    int bots = exists(gameFile("autoplay.txt"));
    gameInit(bots);
    huntInit();
    /* In the World unless the street was chosen last (or the game plays itself, a test of the street). */
    int inWorld = !bots && !exists(gameFile("street.txt"));
    if (inWorld) huntStart(1);
    while (!quit) {
        if (inWorld) huntFrame(); else gameFrame();
        u32 down = WPAD_ButtonsDown(0) | WPAD_ButtonsDown(1);
        if (down & WPAD_BUTTON_HOME) quit = 1;
        if (down & WPAD_BUTTON_2) {
            inWorld = !inWorld;
            huntStart(inWorld);
            if (inWorld) remove(gameFile("street.txt"));
            else { FILE *f = fopen(gameFile("street.txt"), "w"); if (f) fclose(f); }
        }
        gfxShow();
        /* The World too much to draw every picture: every other one, steadily (as Attacca TV). */
        if (inWorld && worldSlow()) VIDEO_WaitVSync();
    }
    for (int i = 0; i < 2; i++) WPAD_Rumble(i, 0);
    if (quit == 2) SYS_ResetSystem(SYS_POWEROFF, 0, 0);
    return 0;
}
