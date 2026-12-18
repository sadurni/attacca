#!/usr/bin/env python3
"""
Development: Attacca TV's remote window without Kodi (stand-ins for xbmc, xbmcgui, xbmcaddon).
Plays Attacca: sends what plays to UDP 4790 and listens on 4791 for the commands, then presses
the remote's buttons and checks what goes out (numbered, once per target), the words shown,
Kodi's volume kept, O'rama asked back when the buttons rest, and Back closing the window.
Run on Linux (WSL is fine) with ports 4790 and 4791 free:  python3 tests/test_remote.py
"""
import json
import os
import socket
import sys
import threading
import time
import types

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, os.path.join(HERE, "..", "script.attacca.tv"))

# ---------- Stand-ins for Kodi's modules ----------
calls = []
cond = {"System.ScreenSaverActive": False}
settings = {"screensaver.mode": "screensaver.attacca.tv"}
volume = {"value": 60}

xbmc = types.ModuleType("xbmc")
xbmc.ISO_639_1 = 0
xbmc.getLanguage = lambda fmt=0: "es"
xbmc.getCondVisibility = lambda c: cond.get(c, False)
xbmc.sleep = lambda ms: time.sleep(ms / 1000.0)


def executeJSONRPC(text):
    q = json.loads(text)
    calls.append(("rpc", q["method"], q["params"]))
    if q["method"] == "Application.GetProperties":
        return json.dumps({"result": {"volume": volume["value"]}})
    if q["method"] == "Settings.GetSettingValue":
        return json.dumps({"result": {"value": settings[q["params"]["setting"]]}})
    if q["method"] == "Application.SetVolume":
        volume["value"] = q["params"]["volume"]
    return json.dumps({"result": "OK"})


xbmc.executeJSONRPC = executeJSONRPC
xbmc.executebuiltin = lambda b: calls.append(("builtin", b))


class Monitor(object):
    def abortRequested(self):
        return False

    def waitForAbort(self, s):
        time.sleep(s)
        return False


xbmc.Monitor = Monitor


class Control(object):
    def __init__(self):
        self.label, self.visible, self.width = "", True, 0

    def setLabel(self, t):
        self.label = t

    def setVisible(self, v):
        self.visible = v

    def setWidth(self, w):
        self.width = w


class WindowXML(object):
    def __init__(self, *a, **k):
        pass

    def getControl(self, i):
        return self.__dict__.setdefault("_controls", {}).setdefault(i, Control())

    def close(self):
        self.__dict__["closed"] = True


xbmcgui = types.ModuleType("xbmcgui")
xbmcgui.WindowXML = WindowXML
xbmcaddon = types.ModuleType("xbmcaddon")


class Addon(object):
    def getAddonInfo(self, k):
        return "."


xbmcaddon.Addon = Addon
sys.modules.update({"xbmc": xbmc, "xbmcgui": xbmcgui, "xbmcaddon": xbmcaddon})

from resources.lib import remote, window  # noqa: E402

window.IDLE_S = 1.5


class Action(object):
    def __init__(self, i):
        self.i = i

    def getId(self):
        return self.i


failures = []


def check(ok, what):
    print(("ok   " if ok else "FAIL ") + what)
    if not ok:
        failures.append(what)


# ---------- The map ----------
expect = {7: "toggle", 229: "toggle", 12: "toggle", 79: "toggle", 2: "next", 14: "next", 1: "prev", 15: "prev",
          3: "volup", 88: "volup", 4: "voldown", 89: "voldown", 11: "fav", 117: "fav", 215: "fav",
          10: remote.CLOSE, 92: remote.CLOSE, 13: remote.CLOSE, 999: None}
check(all(remote.what_for(a) == w for a, w in expect.items()), "each button's command")

# ---------- Attacca: what plays, and an ear for the commands ----------
heard = []
ear = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
ear.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
ear.bind(("", remote.COMMAND_PORT))
ear.settimeout(0.3)
stop = threading.Event()


def listen():
    while not stop.is_set():
        try:
            d, a = ear.recvfrom(512)
            heard.append((d.decode(), a[0]))
        except socket.timeout:
            pass


threading.Thread(target=listen, daemon=True).start()
attacca = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)


def plays():
    while not stop.is_set():
        attacca.sendto(b"ATV1\nt=Teardrop\na=Massive Attack\nl=Mezzanine\np=61000\nd=328000\ns=1\nm=Melancholic\nn=2/12\nf=0\n", ("127.0.0.1", remote.STATE_PORT))
        time.sleep(0.25)


threading.Thread(target=plays, daemon=True).start()

# ---------- The window ----------
w = window.RemoteWindow("script-attacca-tv.xml", ".", "default", "720p")
w.onInit()
time.sleep(1.0)
s, pos = w.link.now_playing()
check(s is not None and s["title"] == "Teardrop" and w.link.sender == "127.0.0.1", "what plays heard, its sender known")
check("Teardrop" in w.getControl(window.STATUS).label, "the song shown at the top")

for a in (2, 2, 1, 7, 3, 89, 11):
    w.onAction(Action(a))
    time.sleep(0.15)
time.sleep(0.6)
cmds = [h for h in heard if h[0].startswith("ATV1 CMD")]
numbers = {}
for text, addr in cmds:
    _, _, what, n = text.split(" ")
    numbers.setdefault(int(n), set()).add(what)
order = [list(numbers[n])[0] for n in sorted(numbers)]
check(order == ["next", "next", "prev", "toggle", "volup", "voldown", "fav"], "commands in order, each numbered: %s" % order)
check(all(len(v) == 1 for v in numbers.values()) and sorted(numbers) == list(range(min(numbers), min(numbers) + 7)), "numbers one apart, one command each")
copies = len(cmds) / max(1, len(numbers))
check(copies >= 2, "each sent to more than one target (sender + broadcasts): %.1f copies" % copies)
check(w.getControl(window.TOAST_TEXT).label == "Favorita", "the word for the last button (Spanish): %r" % w.getControl(window.TOAST_TEXT).label)
check(w.getControl(window.PANEL).visible and w.getControl(window.TITLE).label == "Teardrop", "the song's words shown after a button")
check(w.getControl(window.FILL).width > 0, "the time line filled: %d" % w.getControl(window.FILL).width)
check(any(c[1] == "Application.SetVolume" and c[2] == {"volume": 60} for c in calls if c[0] == "rpc"), "Kodi's volume kept after the volume keys")

calls.clear()
time.sleep(2.2)
check(("builtin", "ActivateScreensaver") in calls, "O'rama asked back when the buttons rest")
check(not w.getControl(window.TOAST).visible, "the word gone after a moment")

# While the screensaver has the port, the window lets it go (and takes it back after).
cond["System.ScreenSaverActive"] = True
time.sleep(0.8)
probe = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
try:
    probe.bind(("", remote.STATE_PORT))
    free = True
except OSError:
    free = False
probe.close()
check(free, "port 4790 let go while the screensaver shows")
cond["System.ScreenSaverActive"] = False

w.onAction(Action(10))
check(w.__dict__.get("closed") and w.closing, "Back closes the window")
time.sleep(0.6)
stop.set()
print("\n%d failed" % len(failures))
sys.exit(1 if failures else 0)
