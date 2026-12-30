<p align="center">
  <img src="docs/icon.svg" alt="Attacca icon" width="96">
</p>

# Attacca

*Attacca [atˈtakka]: in music, go straight on to the next movement, without a pause.*

> ### “Rediscover your music collection: hear it in new ways, with the best sound.”

**Your own music, played as if someone had listened to every track first.** Attacca measures
your files right on your phone — how each track starts and ends, how it sounds, its mood — and
plays them so one song flows into the next.

- 🔗 **Chained lists.** It hears how each track ends and the next begins (tempo, key, timbre,
  energy) and puts any list in an order where every change feels natural. A whole list from a
  single track, in one tap.
- 🎚️ **A complete sound chain.** Graphic and parametric equalizer with headphone corrections,
  dynamic and virtual bass, stereo width, crossfeed, compressor and true-peak limiter; gapless
  playback, crossfades that follow how each track ends, silence trimming, ReplayGain. A profile
  for each output: headphones, car, speaker.
- 🌄 **O'rama: watch the song.** A moving landscape drawn from the song's waveform, mood and
  beat: someone runs, rides or flies through castles, cities, seas and space, jumping on the
  strong beats, through tunnels with a torch, towards a gate into the next track's world, in
  fifteen worlds (deserts, the Great Wall, jungles, the Amazon, canyons, Japan, under the sea,
  volcanoes…). And a few little surprises to find.
- 🗺️ **Attacca World: go through the song.** The same song as a land in 3D, smooth and warm, to
  go through behind the traveller and four dogs: the way rises with the music, the land goes on
  from one song to the next and comes into the next one's world, O'rama's bridges, tunnels,
  stations and villages come by, and someone waits along the way to take over. On the phone (also
  beside O'rama, the screen split in two) and on the desktop, behind the
  traveller or through its own eyes.
- 🖌️ **Art-tacca: the song paints a picture.** On the phone and on the desktop, a painting made as
  the song plays (in watercolour, oil, ink or ballpoint), from its key and chords, its cover, its
  beats and its voice; alone or beside O'rama and World (also as the phone's wallpaper). Each
  finished painting can be kept in a drawer (Pictures/Attacca) to look through later. Or it paints
  the album cover itself, stroke by stroke, in the chosen style (a record for a song without one).
- 🚗 **On the road: the music follows the drive.** A list that builds itself as you drive, each
  next song chosen for the road as it is then (town or motorway, bends and climbs, the time of day
  and the sun, the weather you say), read on the phone and kept there; or a GPX route, its whole
  list made ahead or followed live at your real pace (on foot, by bike or by car); it even
  recognises which of your usual routes you are taking. Lists from a picture too (a mosaic Art-tacca paints tile by tile) and from a
  text (a poem, a diary page: each verse a song, its words painted as it plays).
- 🎭 **Moods and sound families, found by ear.** A sound-recognition network runs on the phone
  itself and groups your music by how it sounds: lists by mood and family, without anyone
  else's tags.
- 🎨 **Make it yours.** Themes with their own colours, fonts, backgrounds and icons, and a Now
  playing screen you lay out piece by piece; a gallery of themes to start from.
- 🔒 **Private by design.** No internet permission, no account, no ads, no tracking. Free and
  open source, in 32 languages.
- 💻 **Not only on the phone.** Attacca Desktop (Windows, Linux, macOS), a web page and a plugin
  for Rockbox players chain your music the same way and share what was measured.

<p align="center">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/player-marina.jpg" width="150" alt="Now playing (Shark Attacca)">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/orama-castle.jpg" width="150" alt="O'rama">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/list-view.jpg" width="150" alt="A chained list">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/player-estelar.jpg" width="150" alt="Now playing (Gattacca)">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/orama-coast.jpg" width="150" alt="O'rama by the sea">
</p>

It comes in five parts that measure the same way and share what they measured:

| Part | What it is | Where |
|---|---|---|
| **Attacca** | Music player for Android: chained lists, its own sound processing, themes, Android Auto, and O'rama (the song as a moving landscape). | [`android/`](android) |
| **Attacca Desktop** | For the PC (Windows, Linux, macOS): plays music as the phone does (crossfades, sound processing), measures a music library, makes chained lists, exports them for the phone and for players, shows O'rama, Attacca World and Art-tacca. Window and command line. | [`desktop/`](desktop) |
| **Attacca Web** | Chained lists in the browser from a library exported by Attacca Desktop. One HTML file, nothing to install. | [`web/`](web) |
| **Attacca for Rockbox** | Plugin for Rockbox players: chained lists on the player itself. | [`rockbox/`](rockbox) |
| **Attacca TV** (prototype) | For a Wii with the Homebrew Channel: what Attacca plays (on the PC, or on the phone through the small Attacca TV app, the only part with network access, home network only), on the TV, in a scene that follows the song, as Attacca O'rama, as Attacca World in 3D or as Art-tacca's painting, or two or three of them side by side; the Wii Remote controls the player. And **Attacca'em'up**, a shooting game for two in which each song is a level, its monsters coming with the music (or, played by bases, the arrow shot at each cleared base choosing the next song), played in the song's own Attacca World through the traveller's eyes, each traveller with its own weapon, or in a street or a crypt; also on the phone itself, for one player, as a small app of its own with no network access. Also a screensaver for Kodi (LibreELEC on a Raspberry Pi) showing O'rama, the World or Art-tacca, alone or side by side. | [`wii/`](wii), [`wii/emup/`](wii/emup), [`kodi/`](kodi), [`android/tv/`](android/tv), [`android/emup/`](android/emup) |

The phone and the PC exchange their libraries (`.attlib`: tags, silences, loudness, analysis, live
tracks, copies of one song), so a collection is measured once. Attacca Desktop exports a compact library (`.bpcr2`) for the web page
and the Rockbox plugin.

## Download

Each [release](https://github.com/sadurni/attacca/releases) has the Android APK, the desktop installers and packages, the web
page and the Rockbox plugin builds. Attacca Web also runs straight from
[sadurni.github.io/attacca](https://sadurni.github.io/attacca/). The Android app is on its way to
F-Droid as well.

## Getting started

**On the phone**

1. Install the APK from the latest release (your phone asks once to allow installing from the
   browser or file manager you open it with).
2. Open Attacca and choose the folder that holds your music. Allow access to all files: Attacca
   plays your folders and playlists where they are.
3. A short setup guide follows: let the analysis run in the background (fastest with the phone
   charging), say how you listen most of the time (headphones, earbuds, car, speaker…) and how one
   track should give way to the next. It is always at hand again in Settings → Setup guide.
4. Play music right away: Music, Folders and Lists work from the start; chained lists, moods and
   sound families get better as the analysis goes on.
5. Make a chained list: open any list and chain it, or choose “Create list from this track” in a
   track's menu for a list of the tracks closest to it.

The defaults are made to sound right without touching anything. When you want more: Settings opens
with the essentials and a search, Sound keeps a profile for each output (a template starts one in a
tap, or a guide tunes it step by step by ear on your own music; transitions and volume have their
guides too, a check-up says what could be better, and chaining learns your taste by ear), Devices says what each one does when it connects, and the **?** opens the help.

**On the PC**

1. Install Attacca Desktop (the `.msi` on Windows, the `.deb` or `.tar.gz` on Linux, the `.dmg` on
   macOS) and choose your music folder: it is measured once, faster than on the phone.
2. Export the library (`.attlib`) and import it on the phone (Settings → Backup → Import), so the
   phone does not have to measure it again — or the other way round.
3. For a Rockbox player, export the library for players (`.bpcr2`) and copy the plugin to it; the
   web page reads the same file.

## What's new

The changes of each version, for every part, are in [CHANGELOG.md](CHANGELOG.md); the app shows
them in About → What's new.

## Repository

```
android/     the Android app (Gradle project)
desktop/     Attacca Desktop (Gradle project, Compose for Desktop)
core/        what both share: analysis, chaining, list making, playlist and exchange formats,
             the sound classifier's weights (pure Kotlin, built with each of them)
web/         Attacca Web (a single HTML file)
rockbox/     the Rockbox plugin (C, built against the Rockbox source)
wii/         Attacca TV for the Wii (C, devkitPPC + libogc; prototype); wii/emup: Attacca'em'up
kodi/        Attacca TV for Kodi on LibreELEC (C++ screensaver, GLES2; prototype)
fastlane/    store texts, screenshots and the notes of each version (F-Droid reads them; the app
             shows the notes in What's new)
tools/       export_soundnet.py: makes the sound classifier's weights from the published model
docs/        the icon
```

Building: see each part's README. Versions: one number for every part; version codes of the app
are major × 100 + minor × 10 + patch.

## Privacy and contributing

Nothing is collected and nothing leaves your devices: see [PRIVACY.md](PRIVACY.md). Reports and
changes are welcome: see [CONTRIBUTING.md](CONTRIBUTING.md).

## License

MIT (see [LICENSE](LICENSE)), except the Rockbox plugin: GPL v2 or later, as Rockbox plugins are
(see [rockbox/LICENSE](rockbox/LICENSE)). Third-party components and the YAMNet sound classifier's
weights (Apache License 2.0): see [NOTICE](NOTICE).
