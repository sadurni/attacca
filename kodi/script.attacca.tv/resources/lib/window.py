# -*- coding: utf-8 -*-
"""
Attacca TV's remote window in Kodi: the remote's buttons control what Attacca plays (as the Wii
Remote does with Attacca TV for the Wii), a word for each, and the song's words a moment after.
While the buttons rest, Attacca O'rama comes back (Attacca TV's screensaver, when it is Kodi's).
"""
from __future__ import absolute_import, division, unicode_literals

import json
import threading
import time

import xbmc
import xbmcaddon
import xbmcgui

from resources.lib import remote

ADDON = xbmcaddon.Addon()
SCREENSAVER = "screensaver.attacca.tv"
# How long after a button O'rama comes back, and how long the song's words and the word show.
IDLE_S = 6
PANEL_S = 4
NEW_SONG_S = 7
TOAST_S = 1.2

# Controls of resources/skins/default/720p/script-attacca-tv.xml
PANEL, TITLE, LINE, TIMES, INFO, BAR, FILL = 100, 101, 102, 103, 104, 105, 106
TOAST, TOAST_TEXT = 200, 201
HEADER, HINT, STATUS = 300, 301, 302
BAR_W = 1124


def rpc(method, **params):
    answer = xbmc.executeJSONRPC(json.dumps({"jsonrpc": "2.0", "id": 1, "method": method, "params": params}))
    try:
        return json.loads(answer).get("result")
    except ValueError:
        return None


def clock(ms):
    s = max(0, int(ms // 1000))
    return "%d:%02d" % (s // 60, s % 60)


class RemoteWindow(xbmcgui.WindowXML):
    def __init__(self, *args, **kwargs):
        self.spanish = xbmc.getLanguage(xbmc.ISO_639_1) == "es"
        self.link = remote.Remote(listening=lambda: not xbmc.getCondVisibility("System.ScreenSaverActive"))
        self.panel_until = 0.0
        self.toast_until = 0.0
        self.last_button = time.time()
        self.shown_title = None
        self.closing = False
        self.volume = (rpc("Application.GetProperties", properties=["volume"]) or {}).get("volume")

    def say(self, en, es):
        return es if self.spanish else en

    def onInit(self):
        self.getControl(HEADER).setLabel(self.say("Attacca TV - remote", "Attacca TV - mando"))
        self.getControl(HINT).setLabel(self.say(
            "OK play / pause    Left / Right previous / next    Up / Down volume    Info favourite    Back close",
            "OK reproducir / pausa    Izquierda / Derecha anterior / siguiente    Arriba / Abajo volumen    Info favorita    Atras cerrar"))
        self.link.start()
        threading.Thread(target=self.loop).start()

    def onAction(self, action):
        a = action.getId()
        what = remote.what_for(a)
        if what is None:
            return
        if what == remote.CLOSE:
            self.closing = True
            self.close()
            return
        self.link.send(what)
        now = time.time()
        self.last_button = now
        self.panel_until = now + PANEL_S
        self.toast_until = now + TOAST_S
        en, es = remote.SAID[what]
        self.getControl(TOAST_TEXT).setLabel(self.say(en, es))
        # The volume keys are Attacca's here: Kodi's own volume stays as it was.
        if a in (remote.ACTION_VOLUME_UP, remote.ACTION_VOLUME_DOWN) and self.volume is not None:
            threading.Thread(target=self.keep_volume).start()

    def keep_volume(self):
        xbmc.sleep(150)
        rpc("Application.SetVolume", volume=self.volume)

    def loop(self):
        monitor = xbmc.Monitor()
        while not self.closing and not monitor.abortRequested():
            self.update()
            if monitor.waitForAbort(0.25):
                break
        self.link.stop()

    def update(self):
        now = time.time()
        s, pos = self.link.now_playing()
        if s is not None and s["title"] != self.shown_title:
            self.shown_title = s["title"]
            self.panel_until = max(self.panel_until, now + NEW_SONG_S)
        self.getControl(TOAST).setVisible(now < self.toast_until)
        if s is None:
            self.getControl(PANEL).setVisible(False)
            self.getControl(STATUS).setLabel(self.say("Waiting for Attacca on this network...", "Esperando a Attacca en esta red..."))
            return
        self.getControl(STATUS).setLabel("%s - %s" % (s["title"], s["artist"]) if s["artist"] else s["title"])
        shown = now < self.panel_until
        self.getControl(PANEL).setVisible(shown)
        if shown:
            self.getControl(TITLE).setLabel(("* " if s["favourite"] else "") + s["title"])
            parts = [p for p in (s["artist"], s["album"]) if p]
            self.getControl(LINE).setLabel(" - ".join(parts))
            self.getControl(TIMES).setLabel("%s / %s" % (clock(pos), clock(s["duration"])))
            info = ("" if s["playing"] else self.say("Paused  ", "En pausa  ")) + "  ".join(p for p in (s["mood"], s["place"]) if p)
            self.getControl(INFO).setLabel(info)
            f = min(1.0, pos / s["duration"]) if s["duration"] > 0 else 0.0
            self.getControl(FILL).setWidth(max(1, int(BAR_W * f)))
        # The buttons resting: O'rama again, when Attacca TV's screensaver is Kodi's.
        if now - self.last_button > IDLE_S and not xbmc.getCondVisibility("System.ScreenSaverActive"):
            mode = (rpc("Settings.GetSettingValue", setting="screensaver.mode") or {}).get("value")
            if mode == SCREENSAVER:
                xbmc.executebuiltin("ActivateScreensaver")
            self.last_button = now


def run():
    w = RemoteWindow("script-attacca-tv.xml", ADDON.getAddonInfo("path"), "default", "720p")
    w.doModal()
    w.closing = True
    del w
