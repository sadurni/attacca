# -*- coding: utf-8 -*-
"""
Attacca TV's remote in Kodi, without Kodi: what plays (heard on UDP 4790, as Attacca sends it to
any TV) and the buttons sent back as the Wii sends them: "ATV1 CMD <what> <number>" to port 4791
of the one whose state comes, to the home network's broadcast and to 255.255.255.255, each
numbered so Attacca acts on it once. Python 2.7 (Kodi 18) and 3.
"""
from __future__ import absolute_import, division, unicode_literals

import socket
import struct
import threading
import time

STATE_PORT = 4790
COMMAND_PORT = 4791
COMMANDS = ("toggle", "next", "prev", "volup", "voldown", "fav")

# Kodi's action ids (xbmc/input/actions/ActionIDs.h, Kodi 18).
ACTION_MOVE_LEFT = 1
ACTION_MOVE_RIGHT = 2
ACTION_MOVE_UP = 3
ACTION_MOVE_DOWN = 4
ACTION_SELECT_ITEM = 7
ACTION_PREVIOUS_MENU = 10
ACTION_SHOW_INFO = 11
ACTION_PAUSE = 12
ACTION_STOP = 13
ACTION_NEXT_ITEM = 14
ACTION_PREV_ITEM = 15
ACTION_PLAYER_FORWARD = 77
ACTION_PLAYER_REWIND = 78
ACTION_PLAYER_PLAY = 79
ACTION_VOLUME_UP = 88
ACTION_VOLUME_DOWN = 89
ACTION_NAV_BACK = 92
ACTION_CONTEXT_MENU = 117
ACTION_TELETEXT_RED = 215
ACTION_TELETEXT_GREEN = 216
ACTION_TELETEXT_YELLOW = 217
ACTION_TELETEXT_BLUE = 218
ACTION_PLAYER_PLAYPAUSE = 229

CLOSE = "close"

# Each of the remote's buttons: what it asks of Attacca (or to close the window).
BUTTONS = {
    ACTION_SELECT_ITEM: "toggle",
    ACTION_PAUSE: "toggle",
    ACTION_PLAYER_PLAY: "toggle",
    ACTION_PLAYER_PLAYPAUSE: "toggle",
    ACTION_MOVE_RIGHT: "next",
    ACTION_NEXT_ITEM: "next",
    ACTION_PLAYER_FORWARD: "next",
    ACTION_MOVE_LEFT: "prev",
    ACTION_PREV_ITEM: "prev",
    ACTION_PLAYER_REWIND: "prev",
    ACTION_MOVE_UP: "volup",
    ACTION_VOLUME_UP: "volup",
    ACTION_MOVE_DOWN: "voldown",
    ACTION_VOLUME_DOWN: "voldown",
    ACTION_SHOW_INFO: "fav",
    ACTION_CONTEXT_MENU: "fav",
    ACTION_TELETEXT_RED: "fav",
    ACTION_TELETEXT_GREEN: "fav",
    ACTION_TELETEXT_YELLOW: "fav",
    ACTION_TELETEXT_BLUE: "fav",
    ACTION_PREVIOUS_MENU: CLOSE,
    ACTION_NAV_BACK: CLOSE,
    ACTION_STOP: CLOSE,
}

# What a button did, shown a moment (as on the Wii).
SAID = {
    "toggle": ("Play / pause", "Reproducir / pausa"),
    "next": ("Next", "Siguiente"),
    "prev": ("Previous", "Anterior"),
    "volup": ("Volume +", "Volumen +"),
    "voldown": ("Volume -", "Volumen -"),
    "fav": ("Favourite", "Favorita"),
}


def what_for(action_id):
    """The command for one of the remote's actions, CLOSE, or None (left to Kodi)."""
    return BUTTONS.get(action_id)


def parse_state(text):
    """What plays, from an "ATV1\\n" datagram's text after its first line."""
    s = {"title": "", "artist": "", "album": "", "mood": "", "place": "", "position": 0, "duration": 0,
         "playing": False, "favourite": False}
    for line in text.split("\n"):
        if len(line) < 2 or line[1] != "=":
            continue
        k, v = line[0], line[2:]
        try:
            if k == "t":
                s["title"] = v
            elif k == "a":
                s["artist"] = v
            elif k == "l":
                s["album"] = v
            elif k == "m":
                s["mood"] = v
            elif k == "n":
                s["place"] = v
            elif k == "p":
                s["position"] = int(v)
            elif k == "d":
                s["duration"] = int(v)
            elif k == "s":
                s["playing"] = v.strip() == "1"
            elif k == "f":
                s["favourite"] = v.strip() == "1"
        except ValueError:
            pass
    return s


def home_broadcasts():
    """This device's networks' own broadcast addresses (Linux), as dotted strings."""
    found = []
    try:
        import fcntl
        with open("/proc/net/dev") as f:
            names = [line.split(":")[0].strip() for line in f.readlines()[2:]]
        s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
        for name in names:
            if name == "lo":
                continue
            packed = struct.pack(str("256s"), name[:15].encode("ascii"))
            try:
                ip = struct.unpack(str("!I"), fcntl.ioctl(s.fileno(), 0x8915, packed)[20:24])[0]  # SIOCGIFADDR
                mask = struct.unpack(str("!I"), fcntl.ioctl(s.fileno(), 0x891b, packed)[20:24])[0]  # SIOCGIFNETMASK
            except IOError:
                continue
            found.append(socket.inet_ntoa(struct.pack(str("!I"), (ip | ~mask) & 0xFFFFFFFF)))
        s.close()
    except Exception:
        pass
    return found


def is_home(ip):
    """Private, link-local or loopback IPv4 (never an address out on the internet)."""
    try:
        b = [int(x) for x in ip.split(".")]
    except ValueError:
        return False
    return (b[0] == 10 or b[0] == 127 or (b[0] == 172 and 16 <= b[1] <= 31) or (b[0] == 192 and b[1] == 168)
            or (b[0] == 169 and b[1] == 254) or b == [255, 255, 255, 255])


class Remote(object):
    """Hears what plays and sends the buttons. [listening] says when to hold the port (not while
    Attacca TV's screensaver has it)."""

    def __init__(self, listening=lambda: True, port=STATE_PORT, command_port=COMMAND_PORT):
        self.port = port
        self.command_port = command_port
        self.listening = listening
        self.state = None
        self.state_at = 0.0
        self.sender = None
        self.number = int(time.time() * 1000) % 100000 + 1
        self.lock = threading.Lock()
        self.quit = False
        self.send_sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
        self.send_sock.setsockopt(socket.SOL_SOCKET, socket.SO_BROADCAST, 1)
        self.thread = threading.Thread(target=self._listen)
        self.thread.daemon = True

    def start(self):
        self.thread.start()

    def stop(self):
        self.quit = True
        self.thread.join(2)
        self.send_sock.close()

    def _listen(self):
        sock = None
        while not self.quit:
            if not self.listening():
                if sock:
                    sock.close()
                    sock = None
                time.sleep(0.3)
                continue
            if sock is None:
                try:
                    sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
                    sock.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
                    sock.bind(("", self.port))
                    sock.settimeout(0.3)
                except socket.error:
                    sock = None
                    time.sleep(1)
                    continue
            try:
                data, addr = sock.recvfrom(65536)
            except socket.timeout:
                continue
            except socket.error:
                continue
            if data[:5] != b"ATV1\n" or not is_home(addr[0]):
                continue
            state = parse_state(data[5:].decode("utf-8", "replace"))
            with self.lock:
                self.state = state
                self.state_at = time.time()
                self.sender = addr[0]
        if sock:
            sock.close()

    def now_playing(self):
        """What plays (None if nothing came lately) and where it is now (ms)."""
        with self.lock:
            s, at = self.state, self.state_at
        if s is None or time.time() - at > 3:
            return None, 0
        pos = s["position"] + (int((time.time() - at) * 1000) if s["playing"] else 0)
        if s["duration"] > 0:
            pos = min(pos, s["duration"])
        return s, pos

    def send(self, what):
        """A command to Attacca: to the sender, the home network's broadcast and everyone. Its number."""
        if what not in COMMANDS:
            return None
        n = self.number
        self.number += 1
        text = ("ATV1 CMD %s %d" % (what, n)).encode("ascii")
        with self.lock:
            sender = self.sender
        targets = []
        for t in ([sender] if sender else []) + home_broadcasts() + ["255.255.255.255"]:
            if t and t not in targets and is_home(t):
                targets.append(t)
        for t in targets:
            try:
                self.send_sock.sendto(text, (t, self.command_port))
            except socket.error:
                pass
        return n
