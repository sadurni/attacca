# Attacca'em'up

A shooting game for the Wii, for one or two players, in which every song Attacca plays is a level.

## In Attacca World

The first way to play: the players ride through the song's own Attacca World, seen through the
traveller's eyes, and creatures in World's rounded style come with the music, more and fiercer where
the song is loud: out from behind trees and houses, up from the water, down from the sky, over the
bridges and out of the tunnels, leaping up where it suddenly grows, the boss a little before its
loudest moment. Each traveller has its own weapon, held at the bottom of the picture: a laser on the
ship, torpedoes on the submarine, a revolver on a horse or a bicycle, a rifle on a camel or an
elephant, a harpoon in the canoe, a pistol in the car, a crossbow on foot, snowballs on the iceberg.
A laser hits at once; what flies takes its time, but it counts for where the creature was when it was
fired. Crates (some with a life), first-aid kits and red barrels come along the way. By bases (−)
works here too: the song held near its end while creatures are left, then signs to the songs coming,
the one shot playing next.

Attacca works the game out (core `tv/TvHunt.kt`) as it works World out, and tells the Wii what
happens in it; the Wii draws World with the game over it, aims, and sends each shot back with the
moment of the picture it was fired at.

## In the street

Button 2 switches between World and the street (kept on the SD card: `street.txt`).
The camera goes along a street at night or down a crypt, and the monsters come with the music:
more of them and fiercer where the song is loud, a breather (and maybe a first-aid kit) where it is
quiet, leaping ones where it suddenly grows, and a boss a little before its loudest moment. They
strike on the beat. Where the level happens and its colours come from the song's mood and family,
as in Attacca World.

The game goes with the song: + on a Wii Remote pauses Attacca's music, and the game with it (+ again
plays on); pausing the music in Attacca stops the game too. When both players fall, Attacca is asked
to start the song again, and the level starts over. Skipping a little on in the song keeps the
monsters there are; none of a song's monsters come once Attacca has gone on to the next.

The same song gives another level in another list, and a slightly different one when the same list
is played again.

**By bases** (− on a Wii Remote switches, and it is kept on the SD card): another way to play, at the
players' own pace. They stay at a base until its monsters are down, however long it takes; the
monsters come on the beat, sooner and more at once where the song is loud. If the song nears its
end first, Attacca goes back to a like moment of it, on the beat. Once the base is cleared, arrows
show the ways on, each a song coming in Attacca's list: the next one, a calmer one and a livelier
one, when there are such. The one shot plays next, blending in, and the players walk on to its
base. When both fall at a base, it starts again, the music going on. Each base after the first has a
first-aid kit half way through; every third has the boss.

It is all textured and lit: brick and plaster houses each their own height, their windows lit, dark,
boarded or shuttered; worn flagstones and walls of blocks with niches of skulls in the crypt; the
nearest street lamps or torches light what is around them (they flicker, a few are dead), and each
shot flashes. No two stretches are quite alike. The monsters have knees and elbows, jaws that work and
eyes that glow, and each has its own build, skin and rags. Missed shots leave holes in the walls, hits
leave blood on the ground; low fog drifts, dust hangs in the crypt and papers blow along the street.

The way turns: after a straight stretch it bends a quarter to the left or right (never back), or
passes a crossing with side streets lined with houses. Street lamps cast cones of light with dust
drifting in them, and the wet road gives them back; neon signs buzz over some doors, steam rises
from manholes. Crates and barrels stand along the way: shot, they break, and some hold a surprise (a
life, or points); a red barrel goes up, taking the monsters near it. Lit windows and lamps or torches
break when shot.

## Playing

Choose a list in Attacca and play it, with the Wii on the same home network:

- **Attacca Desktop**: Settings → Playback → "Show what plays on the TV with a Wii", and "Play
  Attacca'em'up on the Wii" (on by default).
- **The phone**: the Attacca TV app (`android/tv`), with "Show on the TV" and "Play Attacca'em'up on
  the Wii" on.

Then open Attacca'em'up from the Homebrew Channel. It finds Attacca by itself.

Without a Wii, the game is also on the phone itself, for one player: the small Attacca'em'up app
(`android/emup`), a port of this game that gets its levels from Attacca on the phone, with no
network access.

| Wii Remote (and Nunchuk) | |
|---|---|
| point at the screen | aim (each player has a sight of their own colour, red and blue) |
| B, a gun's trigger, or the Nunchuk's Z | shoot (the head is worth more) |
| A or C, shoot off the screen, or shake the Wii Remote | reload (six shots) |
| B or A on a second Wii Remote | the second player joins |
| A, after falling | back in, while the other player holds on |
| − | play by song, or by bases |
| 2 | Attacca World, or the street |
| + | pause the music and the game, or play on |
| HOME | back to the Homebrew Channel |

Each player has five lives; a first-aid kit (shoot it) gives two back, a crate with a life in it one. The score grows with a combo of
hits in a row, the boss is worth the most, and at the end of each level a summary shows the monsters
shot and the aim. The Wii Remote shakes when its player is struck.

The sounds (shots, monsters, the boss) are the Wii's own, made by the game; the music comes from
Attacca, on the computer or the phone.

## Where it goes

It is small (well under a megabyte, no data files): `apps/attacca-emup` on the SD card, or on a USB
drive, and the Homebrew Channel lists it.

## Building

Needs devkitPro with devkitPPC and libogc (`wii-dev`), and Attacca TV's sources beside it (it shares
`../source/inflate.c`):

```
make            # boot.dol
make package    # apps/attacca-emup: boot.dol, meta.xml, icon.png
```

The textures are made by the game when it starts (`source/tex.c`), from noise: nothing is loaded.
`tools/make_icon.py` makes the icon. Dolphin runs `boot.dol` on the computer. With a file
`autoplay.txt` beside it, the game plays itself (both players), writing what happens to `log.txt`
every five seconds: a test. Now and then the game checks that what it draws from is as it was made;
if not, it makes it again and notes it in `check.txt`.

## How it is made

In World, the Wii asks for World and the game (`ATVW <w> 480 2 WH 0 0` on TCP 4792), and gets
World as Attacca TV does, plus what happens in the game with each picture (the players' lives,
rounds and score, the boss, shots, hits and falls); its aim and shots go back on the same connection
(`ATVH shot <player> <x> <y> <moment>`, `ATVH reload <player>`, `ATVH bases 0|1`).

In the street:

Attacca works each level out from the song (core `tv/TvGame.kt`): from its loudness, every quarter
of a second, its beat, its energy and its loudest moment, when each monster comes, which kind, from
which side, how fierce, and when the boss comes and how strong it is. Each level is sent once, over
the same connection as Attacca World (TCP 4792, the Wii saying `ATVW <w> 480 2 G 0 0`), packed; then
the game follows the song's position from the state Attacca sends a few times a second (UDP 4790).
When both players fall, the Wii sends `ATV1 CMD restart <number>` (UDP 4791), and Attacca starts the
song again.

The game draws with the Wii's own graphics (GX): the place built from pieces in display lists, fog,
a light, the monsters made of lit boxes.
