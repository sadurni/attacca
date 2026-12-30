# Changelog

What changed in each version, for every part. The app shows its own part in About → What's new;
the [releases](https://github.com/sadurni/attacca/releases) have the files.

## 1.12.0

### Attacca (Android)

- **On the road knows your routes**: keep your GPX files in My routes (Other lists) and it works out
  which one you are taking as you go, choosing for what comes on it; where several share the way, for
  all of them, those you take most counting more. For a trip, choose several ways to get there: the
  list follows the one you take, or another of your routes if you end up on it.
- **My routes**: every GPX file kept, with its drawing, length, times taken and the lists it is used
  in; add many at a time, rename or remove them.
- A list along a route can be gone on with later (it keeps its routes until the arrival).
- **Save the routes I take** (On the road; off until you ask for it): when it ends, the way you made is
  kept in My routes, on the phone only (nor in its cloud backup), also when Attacca is closed with the
  notification's X or ends without a word: the next start goes on with it. A trip that goes on after a long
  stop is one route.
- **Your routes in a folder of yours**: My routes keeps each one as a GPX file named as the route in
  Music/Attacca/Routes, or in the folder you choose, where they are taken. They are not in Attacca's
  backups; copied whole to another phone, the folder brings them all back with their times and lists.
- **Only the latest of equivalent routes**: a way made again, or a GPX file of a route you had, takes
  the older one's place with its name, times and lists; Find repeated routes does it with those kept.
- **Hundreds of GPX files at once**: read many times faster, with how many are done.
- **A recording begun late or ended early is the same route**: the fullest one stays. Every trip added
  as a GPX file counts once as a time taken, so the usual ways count more when working out yours.
- **My routes by date, times taken or name**, either way round (the latest first unless changed), with how many there are.
- **The way drawn over the views**: On the road, a small drawing with the way made in the accent colour
  and the routes that may come in grey; for a list made along a GPX file without the GPS, it moves on
  with the songs. Tap it to see it close about where you are, or whole;
  drag it anywhere, or hide it with the map button.
- **Attacca World's way like your route**: On the road along a known route, or playing a list made
  for a GPX file, a button in World's controls
  makes its way turn to the same side as the real one, about when you get there, and climb and go
  down with it under the music's own hills.
- **O'rama and World: trains come out of a tunnel and go into another**, a small hill at each end of
  the track, instead of the track and the train starting and ending all at once (Desktop and TV too).
- **On the road and skips by hand, joints without a louder moment**: over Bluetooth the end of a
  song could be heard twice for some tenths of a second, louder, just as the blend began. The delay
  of each output is now measured at every joint and the player gives way that much before.
- **The same joints with a compressor, a bass boost or an equalizer on**: the end of the song leaving
  keeps every effect to its last moment, where its last seconds took a fixed level instead, and the
  next one's soft entry is no longer brought up by the compressor. Both were heard as a rise.
- **No repeated bit in short joints of On the road**: the blend is asked for as early as the output
  in use needs, from the instant really heard, and the end of a song kept for it never holds the
  start of the next one.
- The end of a song keeps the level its sound effects give it all along the blend.
- **Joints of On the road blend with the curves chosen in the settings**, not with a skip's, whose next
  song comes up quickly: over an end still at full level the two were heard as a rise in volume.

### Attacca Desktop

- **O'rama and World: trains come out of a tunnel and go into another**, as on the phone.

### Attacca for Rockbox

- The plugin carries version 1.12.0 (nothing else changed).

## 1.11.1

### Attacca (Android)

- **On the road can start from a track**: from a track's menu (Create list from this track) or with
  a switch for the playing one when the drive starts. Every song is like it (mood, sound family,
  years, tempo, voice) and the road moves the music around it; the choice opens up little by little
  only when few such songs are left. The list keeps it, and the weather's menu sets or removes it on
  the way.
- **Attacca World no longer fills the memory** when it stays open for many songs: the figures of
  every song shown were kept, and after some thirty songs in a row Attacca closed by itself.
- **Art-tacca painting a cover** (watercolour, ink, ballpoint) no longer shows a band across the
  middle: the first layer drew a horizon the cover does not have.
- **Attacca World's train follows the land**: the track and the platform run in one piece up and
  down the slopes and round the bends, and each wagon leans and turns with the track under it
  (they went in steps).
- **The desert's peak pyramid stands on the ground** (it could float in the air), where the hills
  before it are lowest and with its shining tip in sight.
- **In O'rama everyone follows the slopes**: the animals and machines that cross the way, those
  that join the traveller, the dogs sitting by it and the herds on the hills behind stand and lean
  as the ground does.

### Attacca Desktop

- **Art-tacca painting a cover** (watercolour, ink, ballpoint) no longer shows a band across the
  middle: the first layer drew a horizon the cover does not have.
- **Attacca World's train follows the land**: the track and the platform run in one piece up and
  down the slopes and round the bends, and each wagon leans and turns with the track under it
  (they went in steps).
- **The desert's peak pyramid stands on the ground** (it could float in the air), where the hills
  before it are lowest and with its shining tip in sight.
- **In O'rama everyone follows the slopes**: the animals and machines that cross the way, those
  that join the traveller, the dogs sitting by it and the herds on the hills behind stand and lean
  as the ground does.

### Attacca for Rockbox

- The plugin carries version 1.11.1 (nothing else changed).

## 1.11.0

### Attacca (Android)

- **The views use less battery again**, looking just the same: O'rama leaves out what is clear or
  off the screen (often a third of its shapes), and Attacca World draws the land nearest first (what
  it hides is not drawn), leaves out the figures out of sight and no longer looks up the same
  things every frame (about 40% less of the processor's work a frame).
- **Now playing's strip melts its parts together** (O'rama, World and Art-tacca side by side), as
  the whole screen does, instead of a hard edge between them.
- **The song's title over the whole screen** stands out on any land: a deeper shadow round its
  letters (nothing drawn behind them).
- **Repaired tracks stay marked** (✚): they play without noise but may jump where damaged sound was
  left out. Settings → Library lists them with how much was left out, and a new switch leaves them
  out of the lists Attacca makes too. Tracks repaired before are found by the copy of the original
  kept beside them (`.bk`).
- **O'rama**: dogs lean with the slopes they walk on, as the traveller does; cows have horns; the
  pyramid at the song's peak has a twinkling shine on its tip; a station's train and tracks pass
  behind a tunnel, never through it.
- **Attacca World**: animals walking in herds move along as their legs step (some walked on the
  spot) and face where they go; the camera rises over the land ahead of it in sharp turns, without a
  jump; where a song starts early (skipped, or blended in) the way goes on from the last one's and
  moves over slowly, instead of a sharp jog sideways where the figures and the train jumped across;
  turns inside a song are gentler; the way no longer jogs sideways now and then along a song (its
  slow sway went on in steps, and the figures and the train jumped across with it); the beats send
  ripples over the water, like a stone thrown in; the land follows the song in time when it came in
  part way through (as a blend can take it), where its slopes came late against the music; the
  pyramid at the song's peak shines on its tip.
- **Choosing the festive theme in the gallery** on its days keeps the festive look on, with its
  touches in the views (it turned it off, as choosing any other theme does).
- **The sign with the next song stands on what fits the place** (O'rama and Attacca World): on the
  water it floats, on a buoy at sea (under the sea, held over the floor by its chain) and on a small
  raft of logs on a river (of black stone on the lava), instead of standing sunk in it; in space it
  is a glowing panel floating over the ground, and in the cities a street sign on two posts with a
  lamp over it. Its face matches: blue in the city, white with a red edge on the buoy, dark with a
  glowing edge in space.
- **Music to include: only the main mood** (Other lists, when moods are chosen): a song comes in
  only when its main mood is one of them (it came in too when that was its second mood, so a
  cheerful song with drive played in an Energetic list). On the road, when that leaves nothing, a
  second mood counts again before any mood does.
- **A road list's choices on the way**: the weather's menu in the list box also changes the music to
  include (moods, families, only the main mood) and whether Art-tacca draws the route; the list
  keeps them for the next times.
- "Not played in the last … days" (Settings → Chaining) now holds for every song On the road
  chooses as it goes and for what a list going on by itself adds (they only left out what was
  heard that day, so a new road list could bring back the songs of the days before); the songs
  heard come back only when nothing else is left. The setting says which lists it covers.

### Attacca Desktop

- **O'rama draws less**, looking the same: what is clear or off the screen is left out.
- **The sign with the next song stands on what fits the place** (O'rama and Attacca World), as
  on the phone: a buoy or a raft on the water, a glowing panel in space, a street sign in the cities.
- **Attacca World and O'rama**, as on the phone: herds that walk along, the camera smooth in sharp
  turns, the land in time with a song that came in part way through, dogs leaning with the slopes,
  horned cows, the peak's pyramid shining on its tip, a station's train behind a tunnel; the way
  going on smoothly where a song starts early, no sideways jogs along a song, gentler turns, and
  ripples over the water on the beats.

### Attacca for Rockbox

- The plugin carries version 1.11.0 (nothing else changed).

### Experimental: Attacca TV and Attacca'em'up

New in this version and still prototypes (tried in Dolphin, on one Wii and one Raspberry Pi):
what Attacca plays shown on the TV by a Wii (`wii/`) or by Kodi (`kodi/`), with O'rama, Attacca
World and Art-tacca, and Attacca'em'up, a shooting game of the songs, on the Wii and on the phone
(`android/emup`). On the phone they go through the small Attacca TV app (`android/tv`), the only
part with network access: Attacca itself still has none. Nothing of it runs unless it is turned
on.

#### With the phone

- **Attacca TV for the phone** (prototype, a separate small app, `android/tv`): shows what Attacca
  plays on the TV through Attacca TV for the Wii, the Wii Remote controlling the music. Attacca keeps
  no network access: the small app reads what plays from Attacca's media session on the phone and is
  the only part with network access, sending only to home network (private) addresses.
- **Attacca O'rama on the TV** through Attacca TV (button 1 on the Wii Remote): Attacca draws a
  landscape of its own for the TV, with the sound it plays, whatever the phone shows meanwhile, and
  hands it to the Attacca TV app on the phone, which passes it on to the Wii (Attacca still has no
  network access).
- **Attacca World on the TV** in 3D, the same way (button 1 again): Attacca works the world out and
  the Wii draws it with its own graphics, smoothly (packed, a little at a time, between frames).
- **Art-tacca on the TV**, and the views side by side (a menu on button 1): Attacca paints an
  Art-tacca of its own for the TV, off screen, in the style chosen, and hands the squares that
  changed to the Attacca TV app, ten times a second, so that it moves smoothly.
- **Attacca'em'up** (new, for the Wii, `wii/emup`): a shooting game for one or two players in which
  each song of the list is a level, its monsters coming with the music (more and fiercer where it is
  loud, the boss at its loudest), in a street or a crypt of the song's colours. Attacca works each
  level out and the Attacca TV app passes it on; when both players fall, the song starts again. On
  in the Attacca TV app ("Play Attacca'em'up on the Wii"). Textured and lit by its lamps and
  torches, its monsters jointed and each its own, no two stretches of street or crypt alike.
- **Attacca'em'up on the phone** (new small app, `android/emup`): the same game on the phone's own
  screen, for one player, while Attacca plays: a tap shoots where it falls; a tap with the gun empty,
  or a tap with two fingers, reloads. The levels come from Attacca on the phone itself (through its
  media session, as the Attacca TV app gets them); the game has no network access at all. When the
  five lives are gone, the song starts again. Its own sounds play over the music without pausing it.
- **Attacca'em'up by bases** (the button at the top right on the phone, − on the Wii): another way
  to play, at the players' pace. They stay at a base until its monsters are down, however long it
  takes; the monsters come on the beat, sooner and more at once where the song is loud. If the song
  nears its end first, Attacca goes back to a like moment of it, on the beat, behind a short dip.
  Once the base is cleared, arrows show the ways on, each a song coming in the list: the next one,
  a calmer one and a livelier one when there are such. The one shot plays next, blending in (the
  songs it passes stay after it in the list), and the players walk on to its base. Falling at a
  base starts it again, the music going on. A first-aid kit half way through each base after the
  first, the boss at every third.
- **Attacca'em'up: more to shoot, a way that turns** (on the Wii and the phone): crates and barrels
  along the way break when shot, some with a life or points inside, and a red barrel goes up, taking
  the monsters near it; lit windows and street lamps or torches break too. The way now turns corners
  and passes crossings, its side streets lined with houses. Lamps cast cones of light with dust in
  them, and the wet road gives them back; neon signs buzz over doors; steam rises from manholes. The
  monsters' groans are new, more of a voice. Reloading also by shaking the Wii Remote, the gun or the
  phone. Pausing from the game: + on the Wii Remote, or the button at the top right on the phone,
  pauses Attacca's music and the game with it (a tap or + again plays on). Skipping a stretch of the
  song no longer clears the monsters, and none of a song's monsters come once Attacca is already on
  the next. The view no longer stretches toward the player over time on the Wii (and, should what it
  draws from ever change, it is made again).
- **Attacca'em'up in Attacca World** (now the first way to play, on the Wii and the phone; the
  street and the crypt stay, button 2 on the Wii, "Street" on the phone): the players ride through
  the song's own World, seen through the traveller's eyes, and creatures in World's rounded style
  come with the music, out from behind trees and houses, up from the water, down from the sky, over
  bridges and out of tunnels; the boss a little before the song's loudest moment. Each traveller has
  its weapon, held at the bottom of the picture: a laser on the ship, torpedoes on the submarine, a
  revolver on a horse or a bicycle, a rifle on a camel or an elephant, a harpoon in the canoe, a
  pistol in the car, a crossbow on foot, snowballs on the iceberg. Crates, first-aid kits and red
  barrels along the way; by bases too, the signs on at the end pointing to the songs coming.
  Attacca works the game out and tells the Wii and the phone app what happens; a shot counts for what
  was on the screen when it was fired.
- O'rama and Attacca World on the TV no longer stutter with songs not yet analysed: their look is
  worked out once a song (and again only now and then until it is analysed), and World's loudest
  moment once a song, instead of with every picture.
- **Attacca World on the Wii feels the strong beats** (in Attacca TV and in Attacca'em'up): each sends
  a ring running out over the land, lifting it and catching the sun as it passes, as on the screen.
- Attacca'em'up on the Wii moves on smoothly: in the street its pace follows the song's loudness
  without steps, and in World the picture keeps an even pace when it cannot draw every one.
- Attacca'em'up on the Wii no longer goes wrong after a while: the scenery stretched into spikes,
  the background was lost or the view ended up inside a monster, and Attacca World after it too.
  The matrices that place everything now and then came out wrong while the network or the SD card
  was busy; they are worked out another way now, in Attacca TV as well.
- O'rama on the Wii has soft edges: its shapes no longer look stepped at the Wii's resolution.
- Art-tacca on the Wii moves smoothly and no longer slows the views beside it: the squares that
  changed come ten times a second, a few at a time, and go into the picture without the Wii
  waiting for its graphics.

#### With Attacca Desktop

- **Attacca TV** (prototype, new `wii/`): a Wii with the Homebrew Channel shows what Attacca Desktop
  plays on the TV, in a scene that follows the song (the sky's colour from its mood, hills moving
  with its energy, a sun beating with its tempo), with the title, the time line and the place in the
  list; the Wii Remote plays / pauses, skips, changes the volume and marks favourites. Settings →
  Playback → Show what plays on the TV with a Wii; everything stays on the home network.
  - **Attacca O'rama on the TV**: button 1 switches the Wii to O'rama, the song's moving landscape,
    which Attacca Desktop draws at the TV's size and sends, the Wii only painting it.
  - **Attacca World on the TV**, in 3D: Attacca Desktop works the world out and sends the Wii the land
    and figures once, then where the camera and figures are; the Wii draws it (button 1 again).
  - **Attacca TV for Kodi** (prototype, new `kodi/`): a screensaver for Kodi on LibreELEC (Raspberry
    Pi 1, Kodi 18) that shows O'rama from Attacca Desktop or the phone, as the Wii does. A small
    add-on beside it, Attacca TV remote, takes the TV's remote and controls the player as the Wii
    Remote does.
    Whatever goes wrong in the screensaver is written to Kodi's log and never takes Kodi down (it
    closed Kodi on a Raspberry Pi as it started). The screensaver's settings choose what shows, as
    on the Wii: O'rama, **Attacca World** in 3D, **Art-tacca**'s painting, two of them side by side
    or all three.
  - Button 2 goes through the screen's shapes (4:3, 3:2, 14:9, 5:3, 16:9) until round things are round.
  - **Attacca World on the Wii, smoother**: the land and figures go packed (about a third of what
    went) and a little with each frame, never holding the frames up; frames are smaller and fewer,
    the Wii moving between them a moment behind, drawing from lists made once, every other picture
    when it cannot keep up with all; the far land is coarser (in the haze). Down on the Wii Remote
    shows how fast it draws and what comes.
  - **Art-tacca on the TV, and the views side by side**: button 1 opens a menu (each line with a small
    picture of how the screen is shared) to show the scene, O'rama, World, Art-tacca, two of them
    side by side or all three. Attacca Desktop paints an Art-tacca of its own for the TV, in the
    style chosen, and sends only the squares that changed, ten times a second.
  - The Wii Remote's buttons reach the player on a real Wii (each sent straight and to the whole
    home network, done once).
  - **Attacca'em'up** (new `wii/emup`): a shooting game for the Wii, for one or two players (a Wii
    Remote each, in a gun if there is one), in which each song Attacca Desktop plays is a level: its
    monsters come with the music, more and fiercer where it is loud, a breather where it is quiet,
    the boss a little before its loudest moment, striking on the beat; a street at night or a crypt,
    in the song's colours. No pause: when both players fall, the song starts again. The same song
    makes another level in another list. Settings → Playback → Play Attacca'em'up on the Wii.
    Everything textured (brick, plaster, stone, flags, wood, skin, rags), lit by the nearest street
    lamps or torches, which flicker, and by each shot; houses each their own height, floors and
    windows (lit, dark, boarded, shuttered), crypts with niches of skulls, chains, webs, coffins and
    candles; monsters with knees, elbows, working jaws and glowing eyes, each its own build and
    colours; bullet holes where shots miss, blood where monsters fall, low fog, dust and papers.
  - **Attacca'em'up by bases** (− on a Wii Remote): the players stay at a base until its monsters
    are down, the song held meanwhile (back to a like moment of it, on the beat); then they shoot one
    of the arrows, each a song coming in the queue (the next, a calmer, a livelier), and that one
    plays next as they walk on to its base.
  - **More to shoot in Attacca'em'up, and a way that turns**: crates and barrels (some with a life
    or points inside; a red one goes up), windows and lamps that break; corners and crossings; light
    cones, wet reflections, neon, steam; new groans; reloading by shaking the Wii Remote; + pauses
    the music and the game; skipping in the song no longer clears the monsters.
  - **Attacca'em'up in Attacca World** (the first way to play now; button 2 for the street): the
    players ride through the song's World through the traveller's eyes, World's creatures coming
    with the music from behind trees and houses, out of the water and the sky, over bridges; each
    traveller its own weapon (laser on the ship, torpedoes on the submarine, revolver on a horse…),
    held at the bottom of the picture. Attacca Desktop plays the game and the Wii shows it and aims.
  - **Rain and snow in Attacca World on the Wii**, as the song's weather says.
  - **Attacca World on the Wii feels the strong beats**: rings run out over the land on each, lifting
    it and catching the sun, also in Attacca'em'up; and Attacca'em'up moves on smoothly.
  - Attacca'em'up on the Wii no longer goes wrong after a while (the scenery in spikes, the
    background lost, the view inside a monster): the matrices that place everything are worked out
    another way, in Attacca TV as well.
  - O'rama on the Wii has soft edges (no longer stepped at its resolution), and Art-tacca on the Wii
    moves smoothly without slowing the views beside it (its squares ten times a second).
- O'rama and Attacca World on the TV no longer stutter with songs not yet analysed (their look
  worked out once, not with every picture).

## 1.10.1

### Attacca (Android)

- **A list's length besides its tracks**: every list made with a number of tracks (from a track,
  a group, generated, quick, random, bridge and trip, energy curves, sampler, opposite, whole albums,
  drawn, for two, this hour, rediscover) can also be given a length in minutes, with its starting
  value in Settings → Chaining. With both, the list keeps that many tracks and takes longer or
  shorter ones to last about that long, as far as the music allows; with the length alone, as many
  tracks as it usually takes. A list for a set time, to fall asleep and to wake up keep their own
  minutes.
- Road lists' joints (and skips by hand) no longer jump back a moment in the song going out as the
  next comes in (over Bluetooth, in the car or with headphones): the song going out goes on on a
  track of its own that first starts in silence, learns from the output exactly when what it plays
  will be heard (over Bluetooth that changes by tens of milliseconds from one start to the next),
  and only then takes up the song from that very instant (what it plays is made beforehand, so it
  is never late). When it cannot, the blend is made inside the player instead of cutting, and a
  joint that comes late no longer skips the next song too. The log tells these joints from skips
  by hand, with how long the output took, or why its own track did not play.
- The views (Art-tacca, O'rama, World, alone or side by side) use far less battery, looking the
  same: all their parts draw on the same frames of the screen at a steady pace (Art-tacca's
  painting, O'rama, World and the player's time together, once per frame), and they tell the
  screen how often they change, so a screen that can refresh faster than 60 times a second stays
  at 60 while they show. Art-tacca fades its edges into the view beside it in its own drawing, the
  small O'rama of Now playing rests while a view covers the screen, and on Now playing a strip of
  the views keeps the same calm pace. With the logs kept, the exits log says what the screen
  offers and does.
- A road list goes on adding songs after a long stop on the way (the music stopped more than ten
  minutes ends the drive, but playing on now takes it up again, as only ending it by hand did not).

### Attacca Desktop

- **A list's length besides its tracks** (as on the phone): the lists' form has a Minutes field
  next to Tracks, and the command line takes `--total N` for every kind; with both, that many
  tracks lasting about that long. Also in Attacca Web (the list's minutes) and in Attacca for
  Rockbox (setting "List length (minutes)").

## 1.10.0

### Attacca (Android)

- **Art-tacca as the wallpaper, with the app closed**: it shows the painting of the last song
  played to its end, whole (painted at once from the song if it was not kept), never blank or
  half done; the next time the app plays, it paints on live.
- **Track n of N on car displays and other Bluetooth devices**: an album played in its order gives
  its place in the album, a shuffled or chained list its place in the order it plays (it was
  always 1/1). Typographic quotes, dashes and the ellipsis go to them plain (some car displays
  showed them as a dot); the app still shows the tags as they are.
- **Lists from a picture** (Other lists → From a picture): a **mosaic** cuts the picture into as
  many tiles as songs (a regular grid, the way from each tile to its neighbour), each song chosen
  for its tile by its light, warmth, colour and detail, and Art-tacca paints each tile in its song's
  style while it plays, the mosaic round it (the magnifier shows the tile close); songs played with
  Art-tacca closed get their tiles painted, whole, when it opens again. **Photos** (a trip, a day)
  share the songs out in the order they were taken, each photo painted over its songs from broad
  touches to fine ones, and a sheet of all of them at the end. Or **the picture as a score**, read
  from left to right. How closely the songs follow the picture is chosen. Finished mosaics and
  photos go to the drawer.
- A mosaic's pieces can **follow the picture**: each gathers an area of like colour, its edges
  straight, the songs going from each piece to a neighbour of like tone.
- Or the picture becomes a **stained-glass window**: pieces cut along its own lines (smaller where it
  has detail), each of one solid colour and leaded, so that together they make the picture; each song
  paints a few neighbouring pieces, and as its song ends a part is set as glass, its brushwork faint
  over its colours, with dark lead round it. The lead to come shows lightly from the start.
- A mosaic still to paint shows **the picture's main lines, faint**, as a pencil sketch, so the
  whole picture can be seen coming instead of blank paper.
- **The whole picture's style**: a mosaic or photos are painted all in one style, chosen when the
  list is made (Art-tacca's own by default), or each song in its own.
- A track added after the playing one while it plays (On the road, an endless list, one queued
  next) now gets the crossfade into it as any other joint, planned while the playing one goes on.
- A mosaic's tile or a photo no longer starts its painting again at every frame when Art-tacca
  paints freely (not the cover): smooth again, also beside O'rama and World.
- The tiles still to paint show **blank, as a soft tint of their colour, or with stained-glass lead**
  between them (Settings → Appearance; the lead stays in the finished mosaic).
- The **wallpaper paints the mosaic or photos too** while such a list plays, and shows the finished
  mosaic with the app closed.
- A photo painted over several songs no longer darkens with each one (its first layer once, lighter
  touches, the big gesture only in its last song).
- **On the road** (Other lists, or the car's screen): a list that builds itself as you drive.
  Shortly before each song ends, the next is chosen for the road as it is then, read on the phone
  from its own positions: speed and stops (town, jam, road, motorway), bends and climbs (winding
  road, mountain pass, with the barometer when there is one), the time of day and the sun (worked
  out on the phone), the weather you say (asked at the start, changed at any time from the list
  box) and how long you have been driving. **Accompany** follows the road; **Balance** calms jams and
  keeps you awake on long night drives. On foot, by bike or by car, as chosen; on foot or by bike
  the way has its own states (strolling, walking, a brisk pace; easy pedalling, cycling, fast;
  uphill, downhill). Each next song is still chosen shortly before it plays, and its joint
  (silences, crossfade) is planned meanwhile, as in any list (a route followed live picks it for
  where it will play). The list's name says how it goes ("On the road · On foot · 29 Nov"). The list is one of
  your lists from the start ("On the road · 29 Nov"), kept with its choices and growing as it goes:
  rename it as you like (one for walking, another for the car…) and play it again, from Lists, the
  recent lists or a device, and the drive goes on adding to it (another day too, after the app was
  closed or the last drive ended with End; the route drawn starts anew). When a drive ends (End, the
  notification, another list, or the music stopped for ten minutes) Art-tacca can draw the route
  in its drawer, each stretch in its song's colour. Your location never leaves
  the phone (Attacca still has no internet access); it is asked for only when On the road starts.
  The drive never runs out of music: when its last song ends before its next was chosen (a
  repaired track that plays less than its length says, or one that cannot be played) the next is
  chosen then and plays, and next on its last song chooses one too (it went back to the first).
- **For a route (GPX)**: a GPX file (a route planned in any route planner, or a trip recorded)
  makes the whole list before setting off, each song for the road where it will play.
- **Lists from a text** (Other lists → From a text, or share a text with Attacca from another app):
  the mood of a poem, a song, a diary page or a message is read on the phone, from its words (a
  small list of words with a mood in each of Attacca's languages, a "not" turning the next one
  round), its exclamations, questions, trailing dots, capitals and emoji. **Part by part**, each
  verse or sentence is a song, in order, and Art-tacca can paint the text on **one page**, all of
  it written faintly from the start, each part painted in its song's style while it plays (the
  magnifier looks at it closely), the whole page going to the drawer at the end; or the list follows **the whole text**
  from its beginning to its end. Art-tacca writes each part's words over its painting in the
  style's own line, so they can be read.
- **Open with Attacca**: a picture (or several, shared), a text file or a GPX route opened or
  shared from another app opens the dialog that makes a list from it.
- **Routes on foot or by bike**: a recorded trip shows how it was travelled by its speed; a planned
  route is timed for walking (climbs slow it down), cycling or driving, as chosen. On foot or by bike
  the music follows the pace, the climbs and the rests (Accompany), or pushes on the climbs and keeps
  a long outing going (Balance). The list always fills the route's time.
- **Music to include** (Other lists): moods and sound families that every list there keeps to,
  On the road and the lists from a picture, a text or a route too.
- **A route followed live** (For a route (GPX) → Follow it live with the GPS): the list is made
  as you go, On the road along the route: where you are on it, each next song for the stretch ahead
  (its bends and climbs) at your real pace, the last one as long as what is left, nothing after the
  arrival; the list box shows the km to go and about how long. Off the route it goes on as On the
  road until it is found again.
- **Whole albums from a list** (Other lists): the lists that follow a tone (energy curves, to fall
  asleep or wake up, On the road, a route, a picture or a text) can be made of whole albums from one
  of your lists, each played in its order, chosen by its mean tone and how its last track leads into
  the next album's first; artists stay apart as set, counted in albums (fewer when the list has too
  few artists, and it says so). On the road picks the next album as the last track of the one
  playing nears its end; a route's last album fits what is left. A picture's tile, photo or text part
  is painted over its album's tracks, one pass each.

- Over the whole screen (O'rama, Attacca World, Art-tacca), a **new song's name stays longer**: until
  5 seconds after the blend into it has ended, so it is still there when one looks up on hearing
  the song change. Asked for with a tap, it shows as before.
- Art-tacca with World and O'rama together: the three parts melt into each other on a narrow band
  where they meet, so World no longer reaches far into the painting and O'rama no longer covers the
  bottom of World (upright and on its side).
- Attacca World's submarine: the land before it is still the coast (no sea floor under a green sky
  before the dive); the sea floor comes as the submarine goes down, and the next world as it comes up.

### Attacca Desktop

- Over the whole screen, a **new song's name stays** until 5 seconds after the blend into it.
- **Lists from a picture** (Lists → Other kinds → From a picture), as on the phone: a mosaic (a
  grid, pieces following the picture, or a stained-glass window of solid colours, leaded, the
  picture's main lines faint until it is painted), photos, or the picture read as a score;
  Art-tacca paints each tile or photo while its song plays, all in one style (chosen) or each song
  in its own, and the finished mosaic goes to the drawer.
- **For a route (GPX)** (Lists → Other kinds): the whole list for a planned route or a recorded
  trip, each song for the road where it will play, with the weather expected and Accompany or
  Balance.
- **From a text** (Lists → Other kinds), as on the phone: typed, pasted or opened from a file;
  part by part (Art-tacca painting the text on one page, all of it written faintly from the
  start, each part while its song plays) or the whole text.
- Routes on foot or by bike, as on the phone (how the route is travelled: as the file shows, on
  foot, by bike or by car).
- **Whole albums from a list** for energy curves and the lists from a picture, a text or a route, as
  on the phone (the painting along it spread over each album's tracks).
- Art-tacca with World and O'rama together: the three parts melt into each other on a narrow band
  where they meet, so World no longer reaches far into the painting and O'rama no longer covers the
  bottom of World (upright and on its side).
- Attacca World's submarine: the land before it is still the coast (no sea floor under a green sky
  before the dive); the sea floor comes as the submarine goes down, and the next world as it comes up.

## 1.9.0

### Attacca (Android)

- **Art-tacca**: the song paints a picture as it plays (its button among Now playing's buttons, or
  from O'rama and Attacca World). The key gives the colours (major warmer and lighter, minor cooler
  and deeper), leaning towards the cover's own, and the paper takes a little of the cover's tone; the
  colours turn round the colour wheel as the chords heard move away from the key and back. The low
  beats burst into blots and splashes, the beat lays short strokes, the high sounds hatch fine
  lines, a sung song flows into a pen line, quiet stretches get pale washes and the peak the
  painting's big gesture; a seal ends it. Strokes and shapes vary freely (bent strokes, ragged or
  stretched blots, sizes far apart). Opened in the middle of a song, what would have been painted
  till then appears at once; the cover shows in its title.
- **Its styles** (the palette button): watercolour; impressionist oil (thick strokes whose ridges
  catch the light, swirls on the beats, dots of light, a swirling sun at the peak, on a canvas's
  weave); ink (dark calligraphy, grey washes and a single colour for the strong moments); ballpoint
  on a notebook's lined or squared page (scribbled loops, spirals and waves, hatching, a few things in
  coloured pencil, the lines trembling as they are drawn); or each song in its own style.
- Each song paints on **a new canvas or over the last painting**, faded under the new one.
- When a song ends its painting hangs small at the bottom left for a while, to **keep in the
  drawer**; the one being painted can be kept as it is too. The drawer shows the paintings kept, to
  look through or share; they are in **Pictures/Attacca** (like Music/Attacca), where the gallery
  sees them and where they stay if Attacca is uninstalled.
- **Beside O'rama, Attacca World or both** (its split button): beside one, the painting about
  square; all three, upright in three bands, or on its side the painting a third on the left, World
  above and O'rama below. The parts
  melt where they meet; over the whole screen, split, a thin progress line instead of the band.
  Sharing the screen with Art-tacca, World goes without its water mirror (lighter on the phone).
- Turned on its side, the painting turns wide too and is laid out again (the strokes keep their
  size), and it is kept wide.
- **Art-tacca as the wallpaper**: the playing song paints the home screen, only while it shows;
  with nothing playing, the last painting it showed stays there.
- Art-tacca, alone or split, can be what O'rama's button opens and what shows in Now playing's
  strip.
- **Settings → Appearance**: O'rama, World and Art-tacca have a page of their own: what shows (in
  the strip and on opening O'rama) as three switches, any of them together; Art-tacca's style;
  painting over; the wallpaper.
- The side buttons of O'rama, World and Art-tacca go into two columns when they do not fit (on its
  side), and the small player keeps clear of them.
- **Art-tacca can paint the album cover**: from a blank canvas, touch by touch as the song plays,
  the cover comes out in the chosen style, big touches first and finer ones to the end, the strokes
  following its edges, the music still deciding when and how each is laid; round it, loose strokes
  in its colours. A song without a cover paints a record. Painting over, each cover is painted
  over the last. The palette button or Settings → Appearance turn it on; how close it comes is set
  in Settings (all the way by default).
- **Each finished painting is signed**: the song's title and, under it, Art-tacca, written small
  beside the seal in the painting's own line. The kept picture also holds who made it, the song
  and the date in its file.
- **The drawer's paintings can be looked at closely**: pinch or double-tap, and move them about.
- Art-tacca's title shows the song's mood, as O'rama and World do, and its side buttons have the
  30/60 frames a second button (O'rama and World beside it follow).
- Wide and split, the small player lies in one low line along the bottom, under the side buttons
  when they leave room; in the wide triple, across O'rama's foot (alone, the corner block as before).
- Art-tacca's side buttons tuck half away like O'rama's and World's: a tap brings them out.
- Upright triple: O'rama's land rises over the small player.
- **A faint lead-in counts as silence**: a song that starts with a few seconds barely there (a
  far-off sound, the crowd's murmur) and then comes in at once is trimmed and blended from where
  the music comes in. A quiet intro that grows is left as it is.
- Split screen: O'rama's land goes down to the foot on the whole screen (more sky).
- Without the song's analysis yet, Art-tacca still knows how long it is (the seal and signature
  come at the end).

### Attacca Desktop

- **Art-tacca** on the desktop too (its own page, and a button in O'rama and World): the song paints
  a picture as it plays, in the same styles as on the phone (watercolour, impressionist oil, ink,
  ballpoint, or by the song), following the chords; a new canvas for each song or painting over the
  last; alone or beside O'rama, World or both, melting where they meet; the finished painting hangs a
  moment at the bottom left to keep, and the drawer (Pictures/Attacca, as on the phone) shows the
  paintings kept.
- **Art-tacca paints the album cover** too (in the palette button's menu, with its likeness slider).
- Paintings signed with the song's title and Art-tacca, the file saying who made it; the drawer's
  paintings zoom with the wheel, drag and double click; the song's mood under Art-tacca's title.
- A faint lead-in counts as silence when playing and blending (and in the players' lists).
- **Lists from a picture** (Lists → Other kinds → From a picture): a mosaic in a grid or as stained
  glass, photos, or the picture as a score, as on the phone; Art-tacca paints each tile, piece or
  photo while its song plays, the mosaic round it (the magnifier shows it close), the places whose
  songs played with the page closed painted whole when it opens; the tiles still to paint blank,
  softly tinted or leaded (the palette menu); finished mosaics and photos into the drawer.

### Attacca for Rockbox

- The plugin and the full Rockbox builds (Shanling Q1 zip, Android 2.3 APK) carry version 1.9.0.

## 1.8.0

### Attacca (Android)

- Attacca World in high quality: the ground has its own grain near the eye (grass in tufts, sand
  in ripples, rock in layers on the steep, snow that sparkles), made on the GPU without pictures.
- Attacca World in high and maximum quality: grass grows by the path, tufts of blades that sway
  in the wind (and a little more on the beat) and sink into the ground far off.
- Attacca World in high quality: paint and glass shine where the sun is mirrored (the car, the
  ship, the submarine's hull, the bike's frame), metal mirrors the sky with a bright tinted shine
  (chrome, brass, spokes), and the animals' coats catch the light at their edges.
- **Film tones in Attacca World** (Settings → Appearance, under high quality): the film's tones on
  their own, a matter of taste.
- **Attacca World's quality** (Settings → Appearance) is now Basic, High (as before, at first) or
  **Maximum**: all of high, and the hills, trees, rocks and houses mirrored in the water, stirred by
  its waves, with the traveller, the vehicle and the animals by the water.
- Attacca World measures how it runs on the phone while it shows (in each quality, at 30 or 60
  frames a second) and, once, may suggest a lighter quality when it falls well short, or Maximum
  when High keeps 60 frames a second with room to spare. What it measured shows under the quality
  in Settings → Appearance.
- In landscape, the side menu shows the version under the name (it was stacked letter by letter
  down the middle).

## 1.7.0

### Attacca (Android)

- Lists are made quickly again with a big library (two minutes with twenty thousand tracks): the
  copies of a song found on several albums are told in a moment, without looking at every album
  for being live; the music folder is not walked again after each scan; the library is prepared
  once, not twice at the same time after the app starts; the live tracks are told ahead when
  lists leave them out; and a list stopped while it was being made no longer holds up the next
  ones.
- "What you play at this hour" no longer takes long when a track heard at that time is not
  among the analysed tracks of the music folder (another copy of a song, a damaged track, one
  opened from elsewhere): such a track is left out instead of the whole library being prepared
  again around it.
- Attacca World is much lighter to draw (smooth at 60 frames a second on a mid-range phone): far
  off, the land has half its points, no small things and coarser rounded shapes; what is out of
  sight at the sides is left out (with a big forest or the reef, from millions of points a frame
  to a third or less); and the sky is worked out only where no land is in front of it.
- **Attacca World in high quality** (Settings → Appearance, on at first): smooth edges, a soft
  shade on the ground under the traveller and the animals, a glow about the sun and the lights,
  and a film's tones. Off, World is lighter for the phone.
- The land is a little darker in its hollows and at the foot of trees, houses and rocks, so they
  stand on the ground.
- The peak's rainbow stands opposite the sun, as a rainbow always does (the camera turns to it).
- Cows and bison have horns; no more houses half buried on steep slopes.

### Attacca Desktop

- Telling the copies of a song found on several albums takes a moment, also with a big library.
- Attacca World: the rainbow opposite the sun; things far off drawn with coarser shapes; the land
  darker in its hollows and at the foot of what stands on it; cows and bison with horns; no houses
  half buried on steep slopes.

### Attacca for Rockbox

- The plugin and the full Rockbox builds carry version 1.7.0.

## 1.6.0

### Attacca (Android)

- Pausing in the middle of a crossfade and resuming after a long pause (when it goes back a few
  seconds) goes back into the track before and blends again, instead of starting the next track
  without the blend; the track before keeps its end ready for it.
- A track that ends whole (a hard stop, or one that fades by itself) into a track starting with
  silence that is not trimmed: the next one comes in that much earlier, so its sound follows on
  instead of leaving a gap.
- A blend into an Ogg Vorbis or Opus track whose leading silence is trimmed had a cut in the
  middle: the player rebuilt its audio output to reach the trimmed start, and the end of the track
  before could be lost too (half a second of near silence). Now it blends like any other.
- **The same song from several albums**: a recording found again on a compilation, a remaster or
  another edition is kept once in the lists Attacca makes (generated, from a track, quick,
  random, the other kinds, endless) and in smart lists, and "Remove repeated tracks" takes it out
  too: the best copy stays (lossless, else the higher bit rate, else the artist's own album). The
  tags propose the copies (artist, title without "Remastered" and the like, the same length) and
  their sound has the last word (half a minute from the middle compared in the background, once):
  a live or other version, even with the same name and length, is another song.
- **Live tracks, told by their sound**: the analysis also listens to the first and last seconds
  of each track for an audience (applause, cheering, a crowd); an album where several tracks have
  one is a concert, all of it (its songs run together often hide it), while a studio album keeps
  its live extras apart; an album tagged live (its MusicBrainz release type) is live too, unless
  none of its tracks has any audience (a radio session played in a studio); the name can say it
  too ("(Live)", a live album). Settings → Chaining:
  live tracks in the lists Attacca makes (any, left out, only those); smart lists have a Live rule;
  Track information shows it, with the audience heard at its start and end. The same song live and
  in the studio is never taken for a copy. Tracks analysed before are listened to by the next
  analysis pass (only their ends).
- Live tracks can also be chosen in the options of each list as it is made (next to Only
  included: any, no live, only live), starting from the setting; the list keeps the choice, and an
  endless list goes on adding tracks with it.
- Listening for an audience takes far less: the end of a track first (the start only when the end
  has none), and an album no more once it is told (two tracks with an audience make a concert;
  four without any, or two when its MusicBrainz release type says it is not live, a studio album);
  an album whose name says live is not listened to at all. On real albums the verdict is the same
  with a sixth of the listening (a third without MusicBrainz tags).
- An analysis pass cut short (the phone restarted, Android closed the app) goes on by itself the
  next time the app is used, also with the analysis in the background off; the check-up counts the
  tracks still to be listened to for an audience.
- **Setting up another phone with the same music**: the library analysis file (.attlib) also
  carries the audience heard at the tracks' ends and the copies of one song compared by their
  sound, so an imported library needs no pass at all; on a first start, right after choosing the
  music folder, Attacca offers to import a library exported elsewhere before scanning anything;
  and a full backup made on another phone (its memory card has another name) asks for this
  phone's music folder and moves to it everything it kept for each track (tags, analysis,
  listening, lists), when the file is there with the same size.
- **New kinds of list** (Other lists): energy drawn by hand (draw with a finger how it goes along
  the list); a list for two (two inclusion sets, one of each in turn, the tracks both take as
  bridges); what you play at this hour (like what you usually hear around this time, on weekdays
  or at weekends: plays are now kept with their time); a variant of the playing list (the same way
  through moods and energy with other tracks, none heard lately); and a trip with stops: select
  three to five tracks for a bridge that goes through each, in the order chosen.
- **To fall asleep and to wake up**: a list calmer and calmer for the minutes given, the volume
  going down little by little, the player stopping at its end; and, at a time set once or every
  day, Attacca plays a list from calm to lively, starting soft and coming up, without opening the
  app (the phone's alarm clock; the list is made ahead, so it starts at once; set again after a
  restart).
- **Chaining by hand** (Settings → Chaining): four sliders for how much the beat, the sound, the
  energy, and the key and notes count; save them as named profiles and choose one when you make a
  list (next to Live tracks). The list keeps it, also for the tracks it adds when endless.
  **Steps in tune** sets the key and notes to 40 %: on a real library, four steps in five then join
  keys that go together (half of them with Attacca's weights), the beat and the sound still
  counting.
- **Endless lists you can steer**: More like this and Less like this in the ⋮ menu of Now
  playing; the tracks added from then on lean towards one and keep away from the other and its
  look-alikes (those added and not played yet go too).

- Play on connect (a Bluetooth device set to start playing with the player closed) could not
  reach the player from the background; it now connects through the app.
- Attacca World: at the song's peak, when what it shows stands in one place (the red moon over the
  castles, the rainbow, the desert's pyramid), the camera comes round to it and stays looking at it
  while the peak lasts, instead of going round the traveller (it could be behind just then); through
  the traveller's eyes too.
- Attacca World through the traveller's eyes under the sea: the view goes from the submarine's
  nose, not from the sea's floor under it.

- Export the library for players marks the live tracks, for the Rockbox plugin's new choice.

### Attacca Desktop

- **Live tracks**, as on the phone: the scan also listens to the end of each track (and to its
  start when the end has none) for an audience; tracks measured before are listened to after the
  next scan, album by album and no more than tells each album (an album whose name says live, none
  at all). Lists: live tracks any, none or only those (Lists, next to Only included;
  `--live any|none|only` on the command line).
- **The same song from several albums**: copies the tags propose are compared by their sound after
  a scan; the lists keep the best copy only.
- A blend into a track that starts with silence (not trimmed, or the margin kept) starts that much
  earlier, so the next track's sound follows on instead of leaving a gap.
- The library analysis file (.attlib) carries the audience heard and the compared copies both ways,
  with the phone.
- Export the library for players marks the live tracks and the copies left out.
- Attacca World as on the phone: the camera stays on what the peak shows in one place (the red
  moon, the rainbow, the pyramid), and through the eyes under the sea the view goes from the
  submarine.

### Attacca for Rockbox

- Live songs: any, leave them out or only those (More filters); copies of a recording kept on
  another album are left out of every list (libraries exported again from Attacca or Attacca
  Desktop).
- The plugin and the full Rockbox builds (Shanling Q1 zip, Android 2.3 APK) carry version 1.6.0.

## 1.5.0

### Attacca (Android)

- **Attacca World through the traveller's eyes**: the eye button in the controls shows the way as
  the traveller sees it, and again brings the camera behind back. The look stays steady along the
  way and turns to what is worth a look as it comes: the cover boards and the next song's sign,
  the dogs aboard the vehicle or the iceberg, up a rise; at the song's peak it looks towards what
  it shows (the desert's pyramid, the Great Wall's dragon as it flies). Mounted or in a vehicle,
  the head, the handlebars or the steering wheel are ahead, rising and tilting with it; the dogs
  run further ahead, in sight, and sit at the back of the car. Settings → Appearance can make
  World open this way (off unless chosen: the camera behind the traveller).
- The car has a steering wheel and the bike shiny handlebars with black grips.
- O'rama and Attacca World: a tap on the landscape takes the whole screen (as the button does);
  over it, a tap shows the song's name for a moment, and a tap while it shows (or back) brings
  the controls back.
- The boards with the cover and the next song's sign face the way (they were turned away from it).
- Sharp bends in the way (a Z, a 4) are rounded softly by the traveller, the vehicle and the dogs.
- When the beat sends a wave over the land, the traveller, the dogs and the people waiting ride
  it instead of sinking into it.
- The dogs never pass through one another or jump from one spot to another; the podenco is slimmer,
  the podenco and the little pointer have slimmer legs, the pointer's tail curls and the podenco's
  is a short stub.
- Horses and camels turn their heads now and then, and into the bends.
- Hind legs bend at the hock as they should (dogs, horses, camels and the other animals).
- **Endless lists**: a list Attacca made (generated, from a track, quick, random, the other kinds)
  remembers the inclusion it was made with (the inclusion list in use then, or every track), and
  the tracks added as it ends keep to it, whatever list is in use later: a list for someone or for
  an occasion goes on with its own choice. Other lists keep to the one in use, as before.
- A list made from a track opened from another app no longer has that track twice (the same file
  reached by another path, /sdcard/…, is taken as the library's own; endless lists too).

### Attacca Desktop

- The same in Attacca World (the eye button among its controls; Settings → Window to open it
  this way).

### Attacca for Rockbox

- Version 1.5.0, with the rest (no changes of its own).

## 1.4.1

### Attacca (Android)

- About: "Keep logs for reports", off unless turned on: the app's exits, song transitions and
  Attacca World's song changes are noted in files beside the lists only while it is on.
- Opening the app again goes on with what was playing when it was left on the same device (a list
  made on the spot, another list chosen), even when the device has a list of its own without
  "follow the last list": the device's list is for coming to it from another device.
- **Widget**: the play button in the middle; a text size for it in Settings → Appearance, with the
  large widget shown as it will look while sliding (the cover making room for bigger text).
- Taking up the list again after the app was closed: from outside (the widget's play button, the
  system's media card, headphones) the saved place is used when the device's list is the one that
  was playing; every way of taking it up is noted in the exits log.
- **Now playing**: the strip can show O'rama, Attacca World, or both side by side (Settings →
  Appearance); opening O'rama can open O'rama, Attacca World or both split (Settings).
- **Over the whole screen**: back brings the controls back first (and a tap on either half when
  split); a soft band fills with the accent colour as the song goes on (where the halves meet, or
  along the bottom). The song's name shows as each song comes in, with or without the controls.
- **Attacca World**: never a default world before the song's own (opening it or changing songs);
  the traveller in the accent colour, as in O'rama; flames that flicker and lick; lava geysers in
  the volcano (in O'rama too); the dogs never off a bridge or into water or lava; the podenco's
  white feet; people and dogs less stiff; relays where the one waiting walks onto the way and the
  other walks off; piers to get on and off boats, icebergs and the submarine, stairs for the ship;
  glass domes on the submarine's windows; more animals (cows, horses, monkeys, cranes, seals,
  turtles, crabs…) and the camera turning to what happens about the way; the camera closer and
  steadier in tunnels.
- **Attacca World**: houses, ruins and the like never stand on the way; the camera goes under
  arches and the high rope bridge instead of through them. The title box shows the song's mood,
  sound family and chosen world as in O'rama (in the split screen too).
- The desert's peak pyramid stands far back, in the background behind the dunes, never on the
  way. The band over the whole screen is lighter and its accent fill soft.
- The Great Wall's peak dragon has its head (golden snout, horns, an eye and a whisker).
- Softer changes from one world to the next (over a longer stretch, the water's colour too); the
  camera comes close before a tunnel's mouth and stays close until well out of it.
- Relays only where the one waiting stands on dry, firm ground (never in the water, on a bridge or
  in a tunnel), and none aboard the iceberg, a canoe, the ship or the submarine.
- From one song to the next without a flicker: the land in sight stays until the new one is made,
  and the new song starts in the world that was seen coming, turning into its own later; its look
  waits for its cover (no colours changing a moment after); the sky changes over a moment, never
  at once. A song skipped halfway leaves the last world quickly. Quiet or loud stretches never take the land under the sea without the
  submarine. The cover boards and the next song's sign stand on dry ground, and the camera goes
  over them.
- The new song's land is made aside while the last one goes on, so the change never stalls; the
  same world as O'rama for each song (O'rama decides, World follows).
- What is seen coming at a song's end is worked out just as the next song will be (its own cover,
  its first stretch's world), so nothing changes once it has come (in O'rama too).
- The new song's land goes on as the last one was further than the eye reaches (its shape, houses
  and trees), and turns into its own far ahead; the traveller never steps back as it comes in.
  The sun's light, the clouds, rain and snow follow the land's own blend (no jump as a song comes
  in), the dogs go on where they were, the new song's vehicle comes in softly, and a song starting
  quiet or loud no longer cuts the land carried on short (no water appearing all at once).
  A song is taken as skipped only when it was left before the next world began to come in; what
  came in always goes on (whatever the vehicle), and the last song's place, still given by the
  player for a moment, no longer throws the view elsewhere for an instant. Each change is noted
  in attacca-world.txt (beside attacca-exits.txt).
  The player's place comes with the song it belongs to: the next song's start, given a moment
  before the song shown changes, no longer sends World back to the last song's beginning.
- At the peak the camera goes round slowly and gently, its height following the land softly.
- The song's name over the picture shows its album too, smaller.
- Split side by side: the title box in the middle at the top and the small player in the middle at
  the bottom, stretched over both halves (time and next song, then the controls and the wave);
  O'rama's half raises its land over it and brings the traveller a little further in.
- Split, the two landscapes melt into each other where they meet (no band between them); over
  the whole screen the song's progress is a thin line in the accent colour along the bottom.
- Glass bowls on everyone's head in space (the dogs too); in the dark the dogs' collars light up
  with little coloured lights.
- Over the whole screen (split or not) the song's name comes back now and then: softly in, a
  moment, softly out. The band at the bottom (or the seam) shows a little more.
- O'rama's submarine lights the water ahead.

### Attacca Desktop

- The same in Attacca World (but the strip in Now playing), and the band over the whole screen.

### Attacca for Rockbox

- Version (formerly Library info): the plugin's version, and the library's (when it was made, with
  which Attacca, and its songs); the libraries made from now on note the Attacca that made them.
- Fine tuning by ear: the deep tones, the bass line and the noise for the sides are heard on the
  players (they played silently once the music had stopped); the settings it leaves are ones
  Rockbox takes (bass harmonics in its steps of 25 %, with a precut; the compressor's threshold in
  its steps of 3 dB).

## 1.4.0

### Attacca (Android)

- **Attacca World** (the cube button in O'rama): the same song as a land in 3D to go through
  behind the traveller and the four dogs, smooth and warm rather than blocky. The way winds and
  rises and falls with the music; quiet stretches are open valleys and lakes, loud ones mountains;
  a ring runs over the land on each strong beat, and the water swells with it. People with knees
  and elbows walk, run, ride (a horse, a camel, an elephant), cycle, drive, sail, paddle a canoe or
  go down in a submarine (with diving helmets, the dogs too); someone waits along the way to take
  over, the vehicle of the next song waits where its land starts, the dogs get on board. Obstacles
  to jump, jumps, spins and flips on the strong beats (a tap on the traveller asks for one),
  houses and villages, each world's trees and things, clouds, rain, snow, storms, stars; at the
  song's peak the camera goes round low, near or far as the land is open or narrow, under each
  world's show in the sky (northern lights, a red moon, a dragon, fireworks, a whale…; the
  desert's golden pyramid rises from the sand). The camera follows on its own, lower so the sun
  or the moon is in sight, and never goes through a house or a person; one finger turns it, two
  bring it closer or raise it. The land goes on from one song to the next, and long quiet or loud
  stretches bring another world for a while, as in O'rama.
- **O'rama and Attacca World at once**: the split button shows both, World above and O'rama
  below upright, World on the left and O'rama on the right when wide, joined by a soft shadow,
  with smaller titles, buttons and player; both choose their worlds alike.
- **More of O'rama in Attacca World**: its places at the same moments (bridges over rivers,
  tunnels lit by torches, stations with their train going by, villages, a big wheel, ruins,
  natural arches, a moon base, a rocket going up), smoke from chimneys (in O'rama too), birds,
  balloons, grazing animals, other dogs running by, divers under the sea and little men from Mars;
  boards with the song's cover by the way and a sign with the next song before the end; the
  rainbow at the peak, and the red moon where the moon is.
- **In Attacca World**: the next song's world comes into sight ahead before it starts; before a
  change of vehicle the traveller and the dogs get off (the submarine floats at a shore, they
  climb in, it dives, and the dogs look out of its windows; it comes up again at the end); the
  four dogs go their own ways (ahead, behind, off to a side, stopping to sniff, running off);
  the camera rises over crests, comes closer rather than through a house, goes along beside the
  traveller now and then and turns to what is worth seeing; a head torch, a flaming torch in
  tunnels, headlights and the submarine's lamp in the dark; the sun and the moon shine on the
  water.
- On the whole screen (O'rama and Attacca World), the song's name shows in the middle as it starts.
- With the music in Attacca World: trees and plants sway to the beat, torches and lava flicker,
  lights glow up on the beat, and the sun and the moon beat with the low hits.
- **Eight new worlds** in O'rama and in Attacca World: the desert (camels, oases, pyramids), the
  Great Wall of China (a dragon), a jungle of India (temples, elephants), the Amazon (by canoe),
  a canyon of the far west, Japan in cherry blossom, the bottom of the sea (by submarine) and a
  volcano. The genre tag helps choose them, and so do words of the title when the sound agrees
  (Siren Song, a quiet song: under the sea). The globe button shows the song in each world in
  turn, the same in both; the note button brings back each song's own.
- The coast's land goes down into the sea on one side; the way's turns are gentler; O'rama's
  pyramids stand on the dunes.
- **Widget**: bigger text on the large sizes, the time beside the cover in the landscape one,
  which now shows from two rows high and is drawn as soon as it is placed (also with nothing
  playing).
- Browsing folders no longer stalls: the marks of the inclusion list are worked out for every
  folder in one pass, on a thread of their own.
- Wide, the small player of O'rama and Attacca World keeps clear of the side buttons.

### Attacca Desktop

- **Attacca World** (World in the menu on the left, or the 3D button in O'rama): the same land, figures and camera as on the phone,
  drawn by the processor (no graphics card needed). Drag to turn the camera, the wheel to bring it
  closer, drag with the right button to raise it, click the traveller for a move; F11 for the whole
  screen.
- The eight new worlds in O'rama, and words of the title choosing them as on the phone.
- Attacca World as on the phone: O'rama's places, the life about the way, the next song's world
  coming, the four dogs' own ways, clouds, rain, snow and lightning, each world's show in the sky
  at the peak (the rainbow, the red moon…), the lights in the dark, the sun and the moon on the
  water, under the sea, the cover and the next song's sign on the boards; the globe to choose a
  world (in O'rama too), O'rama and World side by side, and the song's name on the whole screen.

### Attacca for Rockbox

- The full Rockbox builds in the release (Shanling Q1 zip, Android 2.3 APK) carry the current
  plugin, with Fine tuning by ear in its menu.

## 1.3.0

### Attacca (Android)

- **Sound guide**: Sound → Tune the sound step by step goes through the effects one at a time on
  the device in use. Each step plays a stretch of your own music picked for it (the bassiest for
  the bass, the brightest for the treble, the widest for crossfeed, the most varied for the
  levels) and you compare two to four choices, A, B, C; left and right with a sound of its own;
  how deep the device plays, with tones one by one or a bass line going down, decides what the
  bass step offers (a boost, or the bass it cannot play heard through its harmonics). At the end,
  before against after, saved as the device's own profile. Also offered when a new device plays
  for the first time and in the first-start guide.
  Saving asks where: the profile in use, replaced, or a new profile with a name.
- **Sound profiles**: Delete… lists every profile but Default (with how many devices use each)
  and asks before deleting; the profile buttons wrap onto more lines on a narrow screen.
- **O'rama**: the strip in Now playing and the whole O'rama are one landscape: switching between
  them goes on where it was (also on the desktop).
- **Transitions by ear** (Settings → Crossfade): the end of one real song into the start of
  another as each choice joins them (one after the other, automatic blend, crossfade of 4 or 8 s),
  a song with silence at its end (left out or kept), two tracks in a row of an album (without
  gaps or blended); saved as the playback settings.
- **Volume by ear** (Sound): the loudest and quietest songs of the library one after the other
  (as the files are or evened out), a quiet and a loud track of one album (as recorded or each
  song the same), the overall level; saved in the profile in use.
- **Check-up** (Settings): tracks not analysed, loudness not measured, damaged tracks, effects of
  the phone or other apps on top, battery saving, devices without a sound of their own; each with
  what it affects and a button to fix it, and the guides by ear.
  Which tracks carry ReplayGain tags is now kept in the library (read after each scan), so the
  loudness count is exact and measuring covers only the tracks with nothing to level them by.
- **O'rama**: in the strip of Now playing, what flies over (balloons, airships, clouds) keeps its
  shape instead of being squashed into a ball; the four dogs change places in the pack now and then
  (going ahead or dropping back gradually) and wander more within it.
  The sun, the moon and space's planets stay behind everything that flies by, and clouds hide the sun whole.
  What crosses the sky fades in and out instead of popping up (balloons rise from behind the hills),
  and a station's train comes in from the left of the screen and goes out on the right.
  The peak of a track stands out more: the sky darkens a little behind it and each effect shines
  (a glowing rainbow, more and brighter shooting stars and fireworks, a beating red moon), and over
  the ice the northern lights fill the sky.
- **Automatic crossfade**: a track whose file ends in the middle of its sound (a live track cut
  before the applause dies, an album running on into the next track, a mix) was kept whole as if
  it ended hard and stopped dead; it now fades out.
- **Chaining to your taste** (Settings → Chaining, and the check-up): the end of a song of your
  music goes into two songs that could follow it, eight times; one matches the end better in one
  thing (the beat, the sound, the energy, or the key and notes) and the other in the rest, and you
  keep the one that follows better. What you keep moves how much each counts when lists are
  chained; the result shows each before and after, and can go back to Attacca's own weights.

### Attacca Desktop

- The sound guide in Sound, for the output in use, with samples from the library.
- Settings → Fine tuning: the check-up and the guides by ear for the transitions, the volume and
  the chaining (to your taste, as on the phone; also for the command line).
- The library exported for Rockbox and the web carries the chaining weights.
- The automatic crossfade fades a track cut off in the middle of its sound.

### Attacca for Rockbox

- **Fine tuning by ear** in the plugin's menu: the sound (Rockbox's own settings: balance and
  mono with a sound of the plugin's, how deep the player goes with tones or a bass line, bass,
  treble, crossfeed or width, compressor, before and after), the transitions (one after the
  other, automatic, crossfade of 4 or 8 s, silences, albums) and the volume (ReplayGain), each
  choice heard on the player; the list that was playing comes back afterwards.
- The automatic crossfade no longer stops dead a song cut off in the middle of its sound (with
  a library exported again from Attacca Desktop 1.3.0).
- Lists chain to your taste when the library comes from an Attacca or Attacca Desktop whose
  chaining guide was used (the web generator too).

## 1.2.1

### Attacca (Android)

- **O'rama in Now playing**: Settings → Appearance → Waveform can show a strip of O'rama in its
  place, made to fit the strip, with the sun or moon in sight (a tap opens the whole O'rama); the
  waveform, as chosen, goes small between the times and still moves through the track. A small
  button in the corner of the waveform or the strip changes from one to the other.
- **O'rama**: the cover, small, in the title's box; the four dogs in a pack each in front of the
  one ahead, so no face hides behind another's back; the houses of a village behind the way stand
  behind its ground; in space the ground stands apart from the hills behind it; the dogs' glass
  helmets close round their necks.

### Attacca Desktop

- O'rama in Now playing in place of the waveform (the button in its corner, or a right click).
- O'rama: the cover in the title's box (a click goes to Now playing), and the same changes to the
  dogs, villages and space.

## 1.2.0

### Attacca (Android)

- **A list from the track playing goes on with it.** Create list from this track, the quick list
  and the other lists made from the playing track keep that track where it is: the new list is
  put around it, without starting it again.
- **New widget**, changing as it is resized: the cover and play; one row with the time going on;
  two rows with the album, what comes next and the list; tall and narrow, the cover big on top and
  more below as it grows; and, bigger, the cover large or a still of the track's O'rama landscape
  (renewed as it plays), as chosen in Settings → Appearance. A heart adds the track to Favorites.
  It takes the colours of the theme in use.
- **Damaged tracks**: a search in their list; marked ⚠ also in the title box of Now playing, in
  Music and in the lists (△ for an album, artist, folder or list with some of them); Repair in the
  ⋮ menus of the title, a file in Folders, a track in Music and the playing list, and Repair
  damaged tracks for a folder (all the damaged ones in it), an album, an artist or a list. A track
  repaired while it plays or waits in the list is read again, from where it was.
- **Better repairs.** In a stretch with bits gone wrong all through it (not only in the frames
  that break), the whole stretch is left out, and the frame after each cut that kept part of its
  sound in what was cut plays silent: a short jump instead of bursts of noise. A file repaired
  before is repaired again from its `.bk`. When much is lost, it says a new copy would be better.
- **The inclusion list in use**, at the top of Lists: tap it to change it.
- **Folders with covers**: each folder and track shows its cover, and a button shows a folder as a
  grid of covers, like the albums in Music; the first level (the music folder) keeps its own choice.
- **Lock screen** (Settings → Appearance): its picture can follow the track playing (its cover with
  the title, or the landscape of O'rama), and Attacca can show over it while music plays when it
  was open as the screen went off.
- **O'rama**: when the red moon comes, the usual moon gives way.
- **Nine more languages**: Hindi, Kannada, Arabic (right to left), Tamazight (Tifinagh), Kabyle,
  Swahili, Hausa, Yoruba and Amharic.

### Attacca Desktop

- The same better repairs; Repair in the right-click menu of a track, Repair damaged tracks for an
  album, a group and a kept list; a search in the damaged tracks; a repaired track playing is read
  again from where it was.
- A list made from the track playing goes on with it.
- Nine more languages (Arabic right to left), and the red moon of O'rama as on the phone.

### Attacca Web

- Nine more languages.

## 1.1.0

### Attacca (Android)

- **Setup guide.** After choosing the music folder, a few steps through what matters first: the
  analysis in the background, how you listen most of the time (a sound template) and how one track
  gives way to the next. It can be run again from Settings → Setup guide.
- **Settings reorganised.** A search that finds any setting by its name, the essentials at the top
  (music folder, analysis, transitions, silence skipping) and the rest grouped by theme.
- **Sound templates.** Headphones (strong crossfeed), earbuds, car, portable speaker, home stereo
  and phone speaker: Sound → Template… starts a device's profile from one, and the first time a
  new device plays, Attacca offers one for it.
- **Several inclusion lists**, one for each occasion (with the children, with friends, just you…):
  kept by name in Settings → Inclusion lists, one in use at a time (or Everything). Changed in a tap
  from Lists, the ⋮ menu of Now playing and the dialogs that make lists; a device can put one in
  use when it connects. Adding a track or folder asks which list it goes to; a list can be
  duplicated to start another. A single list from before becomes the first of them.
- **Damaged tracks.** Found as the library is scanned, as they play (from 0.3 s left out), or with
  Settings → Library → Check new and changed tracks (several files at once, with the analysis
  threads, the time left on screen and in a notification; stopped, it goes on later with what is
  left; Check all again checks every track once more); only damage that is heard counts: from three broken frames inside the music, or a
  stretch written twice (a frame or two at the ends, next to the tags, is no damage). Counted in
  the statistics, marked ⚠ in Folders and Music (△ for a folder with some inside) and left out of
  the lists Attacca makes (a setting). A damaged MP3 can be repaired: written again without its broken or repeated pieces, the original kept beside it as
  `.bk` or deleted, as you choose.
- **Covers from the web.** In a track's tags, Search the web opens the browser with the artist and
  album to find the cover (Attacca itself still has no internet access).
- **O'rama.** Bridges and stations stay level and roads smooth, with crates, barrels, logs,
  rocks, benches, suitcases, ramps and cones to jump where the music rises; the train runs beyond
  the platform, behind the traveller; the iceberg floats in the sea; the land stands out more from
  the sky, and lighthouses stand on their rock.

### Attacca Desktop

- **Several inclusion lists**, as on the phone (Library → Which tracks lists may use): one in use,
  duplicated to start another, and all of them written into the library for players.
- **Damaged tracks**, as on the phone (Library → Damaged tracks): every MP3 checked (several at
  once) for broken frames inside the music or stretches written twice, files the scan could not
  read counted too; marked ⚠ in the track list, left out of lists unless turned off, and damaged
  MP3s repaired (the original kept as `.bk` or deleted).
- **Covers.** A new page shows every album's cover: the missing ones can be looked for online all
  at once, and any album's can be looked for again and chosen among the editions found (also from
  the album's page in Music). What is found is kept by Attacca Desktop; you decide whether it is
  also saved as `cover.jpg` in the album's folder. Covers come from an open music database
  (MusicBrainz) and its cover archive (Cover Art Archive).
- O'rama: the same changes as on the phone.

### Attacca for Rockbox

- **Inclusion lists**: libraries written by this version carry all of them; *More filters →
  Music* chooses which one lists keep to (or Everything).
- **Library**: a new menu item chooses among the `.bpcr2` files at the root of the player and in
  `.rockbox` (any name ending in `.bpcr2`).
- **Fade on skips**: skips by hand blend with your own crossfade or cut cleanly, as you choose;
  the plugin's join for each song is set only near its end, so changes by hand no longer upset
  the joins that follow. Joins without a blend use Rockbox's own gapless playback (its crossfade
  set to skips by hand only for that change), and Rockbox's own crossfade is given back as you
  left it.
- **Keep albums whole** (on unless turned off): the songs of an album follow each other without a
  blend, also with the automatic crossfade off and Rockbox's own crossfade on "Always"; songs the
  library does not know count as an album when they are the next file of the same folder.

### Attacca Web

- **Inclusion lists**: a library that carries several lets you choose which one lists keep to
  (Music: …).

## 1.0.0

Initial version.
