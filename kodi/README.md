# Attacca TV for Kodi

What Attacca plays, on a TV through Kodi, as Attacca TV for the Wii shows it: as **Attacca
O'rama**, the song's moving landscape; as **Attacca World** in 3D; as **Art-tacca**'s painting; or
two or all three of them side by side. Attacca (Attacca Desktop, or the phone through the small
Attacca TV app) does the work and sends it over the home network; this Kodi add-on only paints it,
with OpenGL ES 2.0. When the song changes, its title, artist, album, time line, mood and place show
over the picture for a while. While nothing comes, a waiting screen shows this device's address.

It is a **screensaver** add-on for **Kodi 18 "Leia"** on a **Raspberry Pi 1** (LibreELEC 9.2.x,
the last LibreELEC with images for the Pi 1 and Pi Zero; build it with another toolchain for other
devices running Kodi 18). A prototype, like Attacca TV for the Wii (`../wii`), and the same words
on the network.

## Using it

1. Copy `AttaccaTV-kodi.zip` to the Pi (a USB stick, or a network share).
2. In Kodi: Settings → Add-ons → **Install from zip file** (allow "Unknown sources" first if
   Kodi asks) → the zip. It installs as *Attacca TV* among the screensavers.
3. Settings → Interface → Screensaver → **Screensaver mode: Attacca TV**; **Preview** shows it
   at once. Kodi starts it by itself after the time set there.
   **Settings** (beside the screensaver's name) → **What shows**: O'rama (the default), World,
   Art-tacca, two of them side by side, or all three (Art-tacca in the left third, the World above
   O'rama on the right). On a Raspberry Pi 1, O'rama is the lightest; the World is drawn smaller
   than the screen (at most 360 lines) and stretched, so that it keeps up.
4. In Attacca Desktop: Settings → Playback → Show what plays on the TV. On the phone: the
   Attacca TV app, **Show on the TV**. Either finds the Pi by itself on the home network.

Any key on Kodi's remote ends the screensaver, as with any other. Nothing leaves your network:
plain UDP datagrams between Attacca and the Pi (ports 4790 and 4791), and, while the World or
Art-tacca shows, one TCP connection from the Pi to Attacca (port 4792).

## The remote: Attacca TV remote

Kodi 18 gives a screensaver no keys (any key closes it), and has no kind of compiled add-on that
can be opened from its menus; so the remote's buttons go to a second, small add-on, **Attacca TV
remote** (`script.attacca.tv`, Python, `AttaccaTV-kodi-remote.zip`), installed the same way. Open
it from Add-ons → Program add-ons. While it is open, the remote controls what Attacca plays, as the
Wii Remote does with Attacca TV for the Wii; each button shows a word for a moment, and the song's
words show a few seconds after it (and when the song changes):

| Kodi's remote | |
|---|---|
| OK, Play / Pause | play / pause |
| Right, Next, Fast forward | next |
| Left, Previous, Rewind | previous |
| Up, Volume + | volume up (Attacca's; Kodi's own stays as it was) |
| Down, Volume − | volume down |
| Info, Menu, a coloured key | favourite |
| Back, Stop | close |

With the Attacca TV screensaver chosen in Kodi, O'rama comes back 6 seconds after the last button;
the first button pressed while O'rama shows only brings the remote's window back (Kodi keeps that
key for waking from the screensaver), the next ones act. Each button goes, as from the Wii, as
`ATV1 CMD <what> <number>` to port 4791 of the one whose state comes, to the home network's
broadcast and to 255.255.255.255, numbered so that Attacca acts on it once. While the screensaver
shows, the window lets port 4790 go to it.

## How they talk

The same as with the Wii (see `../wii/README.md`): what plays comes to UDP port 4790 a few times
a second (`ATV1` then `key=value` lines); every half second this asks
`ATV1 WANT orama <width> <height>` on the sender's port 4791 (480 high, as wide as the screen's
shape), and for two seconds after each ask Attacca sends it alone about 25 frames a second, each a
few `ATVD` datagrams (see `TvDraw.kt` in Attacca's core). `src/painter.cpp` makes them triangles
(polygons cut ear by ear, as `../wii/source/orama.c`), `src/gles.cpp` paints them.

The World and Art-tacca come as they come to the Wii (`src/world.cpp`): one TCP connection to the
sender's port 4792, where this says what it wants
(`ATVW <world width> <height> 2 <W, A or WA> <picture width> <height>`, again whenever it changes).
The World's land and figures come once (packed with deflate, unpacked by the Wii's own
`../wii/source/inflate.c`), then each frame's camera, light, sky and where each part is; it is
shown 120 ms behind the newest frame, moved smoothly between frames. The painting comes as squares
of 32 × 32 pixels (RGB565), only those that changed, at most 1024 × 576.

## Building

In Linux (WSL is fine), with Kodi Leia's add-on headers and an ARMv6 hard-float toolchain (see the
top of `build.sh` for where it looks for them):

```
git clone --depth 1 --branch 18.9-Leia --filter=blob:none --sparse https://github.com/xbmc/xbmc.git
(cd xbmc && git sparse-checkout set xbmc/addons/kodi-addon-dev-kit/include)
git clone --depth 1 --filter=blob:none --sparse https://github.com/raspberrypi/tools.git rpitools
(cd rpitools && git sparse-checkout set arm-bcm2708/arm-rpi-4.9.3-linux-gnueabihf)

./build.sh pi      # build/AttaccaTV-kodi.zip (the screensaver) and build/AttaccaTV-kodi-remote.zip
./build.sh host    # build/host/host_test: the painting and the link on this computer (EGL, GLES2)
python3 tests/test_remote.py   # the remote's window without Kodi: buttons, commands sent, words shown
```

The add-on uses the system's own C++ library, the one Kodi uses (a second copy inside it ended
Kodi on the Pi), and leaves the OpenGL ES functions to Kodi's process; whatever goes wrong in it is
written to Kodi's log. `host_test <file.atvd> <frame> <folder>` replays frames recorded by Attacca
Desktop (`gradlew tvOramaFrames`) to the link over UDP, as Attacca sends them, and writes what it
shows; `host_test live <seconds> <folder>`, with Attacca Desktop's `gradlew tvOramaLive` running on
the same computer, shows each view in turn a while and writes a picture of each.

The words' font is made by `tools/make_font.py` from DejaVu Sans Mono Bold (Bitstream Vera
licence). MIT licence, as the rest of Attacca.
