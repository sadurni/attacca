# Attacca TV for the Wii

What Attacca Desktop plays, shown on the TV by a Wii, in a scene that follows the song: a soft sky
whose colour comes from the song's mood (calm and dark: cool blues; bright and happy: warm), rolling
hills that move faster the livelier it is, a sun that beats with its tempo and bubbles rising with
its energy. Below, the title, artist and album, the time line, the mood and the place in the list.

Or **Attacca O'rama**, the song's moving landscape: Attacca draws each frame at the TV's size, with
the sound it plays, and sends its shapes; the Wii only paints them (the song's words show over it a
moment when the song changes or a button is pressed). From Attacca Desktop, or from the phone:
there Attacca draws a landscape of its own for the TV (whatever the phone shows meanwhile) and
hands it to the Attacca TV app, which passes it on (Attacca itself still has no network access).

Or **Attacca World**, in 3D: Attacca works the world out (the land, the traveller and the animals,
the camera, the light, the sky) and sends the Wii each piece of land and each figure once, then
only where the camera and the figures are; the Wii draws it with its own graphics, the land in its
colours, the figures lit by the sun and the sky, all in the haze. From Attacca Desktop or the
phone, as O'rama; rain and snow fall as the song's weather says. Strong beats send rings running
out over the land, lifting it and catching the sun as they pass, as on the computer. The land and figures come packed and a little at a time, so that the camera's frames never
wait behind them; the Wii shows the World a moment behind the newest frame, moving smoothly between
frames, and when it cannot draw every picture it draws every other one, steadily.

Or **Art-tacca**, the song painting a picture as it plays: Attacca paints one of its own for the TV
(in the style chosen in Art-tacca) and sends it as a picture, in squares, only the ones that
changed, ten times a second, so that it moves as smoothly as on the computer.

Or two of them side by side, or all three (Art-tacca on the left, World above O'rama on the
right): button 1 opens a menu, each line with a small picture of how the screen is shared.

Beside it, **Attacca'em'up** (`emup/`): a shooting game for one or two players in which each song
Attacca plays is a level, its monsters coming with the music; or played by bases, at the players'
pace, where the arrow shot at each cleared base chooses the next song. It is played in the song's own
Attacca World, through the traveller's eyes, World's creatures coming with the music and each
traveller with its own weapon; or in a street at night or a crypt (button 2). See its own README.

The Wii Remote controls the player:

| Wii Remote | GameCube controller | |
|---|---|---|
| A | A | play / pause |
| Right / Left | Right / Left | next / previous |
| + / − | R / L | volume |
| B | Y | favourite |
| 1 | Z | the menu of what shows: the scene, O'rama, World, Art-tacca, two of them or all three (Up / Down, then A or 1; B closes it; kept for next time) |
| Down | Down | the World's figures: pictures drawn a second, how long one takes, frames and bytes coming a second (kept for next time) |
| 2 | X | the screen's shape, in turn 4:3, 3:2, 14:9, 5:3, 16:9: the one where the sun is round (kept for next time) |
| HOME | START | back to the Homebrew Channel |

A prototype. What plays comes from Attacca Desktop, or from the phone through the small
**Attacca TV** app (`android/tv`): Attacca itself keeps no network access; that app reads what it
plays on the phone (its media session) and is the only part that talks to the home network, only
to private addresses.

## Using it

1. The Wii needs the Homebrew Channel and its connection set up (Wii Settings → Internet). Its
   network must be 2.4 GHz with WPA2 (the Wii does not see 5 GHz or WPA3-only networks).
2. Copy `apps/attacca-tv` (from `make package`, or the delivered zip) to the root of the Wii's SD
   card or USB stick, and open **Attacca TV** in the Homebrew Channel. It shows the Wii's address.
3. In Attacca Desktop: Settings → Playback → **Show what plays on the TV with a Wii**. On the phone:
   install the Attacca TV app and turn on **Show on the TV**. Either finds the Wii by itself on the
   home network; if not, write the address the Wii shows.

Nothing leaves your network: plain UDP datagrams between the computer and the Wii (ports 4790 and
4791; the computer's firewall may ask once).

## Building

Needs devkitPro with devkitPPC and libogc (`wii-dev`):

```
make            # boot.dol
make package    # apps/attacca-tv: boot.dol, meta.xml, icon.png
```

To try it on the computer, Dolphin runs `boot.dol` (its emulated Wii reaches the computer's
network; Attacca Desktop also sends to this computer itself).

## How they talk

Attacca Desktop sends its state a few times a second to port 4790 (broadcast on the home network,
to this computer, and to the Wii once known): `ATV1` then `key=value` lines (t title, a artist,
l album, p position ms, d duration ms, s playing, e energy, v positivity, b tempo, m mood,
f favourite, o volume, n place). The Wii answers on port 4791 with `ATV1 HELLO` (while it waits)
and `ATV1 CMD toggle|next|prev|volup|voldown|fav <number>` (each sent straight and to the whole
network, numbered so it is done once). See `TvLink.kt` in Attacca Desktop.

While it shows O'rama the Wii asks every half second `ATV1 WANT orama <width> <height>`, and for
two seconds after each ask the computer sends it alone ~25 frames a second: each frame a few
datagrams to port 4790, `ATVD`, the frame's number and its datagrams' place, then the shapes
(polygons, rectangles, gradients, circles, rings, lines, words). See `TvDraw.kt` in Attacca's
core; `source/orama.c` paints them (polygons cut into triangles).

While it shows World the Wii connects to port 4792 (TCP) of the one sending what plays and says
`ATVW <width> <height> 2 <what> <picture width> <height>` (version 2; what: `W` the World, `A`
Art-tacca's picture, `WA` both, with `S` when the Wii lifts the land with the beat's rings itself;
said again whenever that or a size changes); what comes back are messages (length, type, contents): a
piece of land (its points, already lit, and triangles), a figure's part (its triangles with colours
and normals), one to let go, and each frame (when it was made, the camera, the light, the haze, the
sky, and the land pieces and parts to draw with where each is), and, asked for with `S`, the
beat's rings (where each started, when, and how strong). Pieces and parts come deflated
(`source/inflate.c` unpacks them), large ones in slices between frames. See `TvWorld.kt` in
Attacca's core; `source/world.c` draws them, from display lists made once. Art-tacca's picture
comes over the same connection: squares of 32 × 32 pixels (RGB565), deflated as the land; see
`TvArt.kt`; `source/art.c` puts them into a copy of the picture as they come, and at the start of
each frame only the squares that changed go into the texture the graphics read (nothing waits for
the graphics, so the other views beside it keep their pace). O'rama's shapes get soft edges, about
a pixel wide across their outline, so that they do not look stepped at the Wii's resolution.

Note: libogc, the library Wii homebrew is built with, has had questions raised in 2025 about code
of others in it; Attacca TV's own code is MIT, like the rest of Attacca.
