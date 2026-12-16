<div align="center">

  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="assets/logo/nuvio%20long%20sem%20fundo.png" />
    <img src="assets/logo/nuvio%20vr%20long.png" alt="NuvioVR" width="420" />
  </picture>

  <p>
    <img src="prints/banner%20nuviovr.png" alt="A film playing in the virtual cinema" width="880" />
  </p>

  <p>
    Nuvio for the Meta Quest. The whole app runs inside a virtual cinema, or floats in your own room,
    and plays 2D and stereoscopic 3D films.
  </p>

  <p>
    <a href="https://github.com/Arthur997/NuvioEnhanced-VR/releases/latest">Download</a> ·
    <a href="https://github.com/luqmanfadlli/NuvioMobile-Enhanced">Nuvio Enhanced</a> ·
    <a href="https://github.com/NuvioMedia/NuvioMobile">Nuvio Mobile</a> ·
    <a href="https://nuvio.tv/support">Support Nuvio</a>
  </p>

</div>

> **Unofficial.** A fork of [Nuvio Enhanced](https://github.com/luqmanfadlli/NuvioMobile-Enhanced), itself a fork of
> [Nuvio Mobile](https://github.com/NuvioMedia/NuvioMobile). Not affiliated with or supported by either team.
> Report bugs you find here to **this** repository.

Nuvio plays nothing by itself: you bring your own sources, and it turns them into a library with artwork, ratings,
subtitles and your place saved.

## Screenshots

| The catalogue, inside the cinema | A film in your own room |
|---|---|
| <img src="prints/catalogo.png" alt="The Nuvio catalogue on a panel inside the virtual cinema" /> | <img src="prints/pass.png" alt="A film on a floating screen over the real room, through passthrough" /> |

## Install

Built for the Meta Quest 3 and 3S.

1. Turn on developer mode for the headset in the Meta Horizon phone app.
2. Download `NuvioVR-quest.apk` from [the latest release](https://github.com/Arthur997/NuvioEnhanced-VR/releases/latest).
3. Install it over USB:

```bash
adb install -r NuvioVR-quest.apk
```

The app appears in the headset library under **Unknown sources**, as **NuvioVR**. It installs beside any other Nuvio
and keeps its own account and settings. Later versions are offered inside the app, from this repository.

## What the headset adds

Everything below is reached from the **Cinema** button, the armchair beside the screen, unless it says otherwise.

### Cinema

- **Opens in the cinema.** You browse Nuvio on a panel inside the room. Picking a film puts it on the cinema screen,
  with the regular player controls over it.
- **Seat.** Front, middle or back row, or the screen alone in the dark.
- **Always in the seat.** Wherever you sit or face when the app opens, you start in the seat, at eye height, looking
  at the screen. Recentring from the headset, or taking it off and on, puts you back.
- **Room lights.** House lights from off to full.
- **Light from the screen.** The walls, ceiling, stage and the wall around the picture pick up the colours of the
  film as it plays, fading with distance, and follow a scene cut at once.

### Your own room

- **Passthrough.** Your real room through the headset cameras, with the app and the film on a floating screen.
  3D works here too.
- **A free window.** Grab the screen by its handle to put it anywhere; drag a corner to make it any size.
- **Size and distance presets**, and **bring it in front of me** when you have lost it.

### 3D

- **Stereoscopic 3D.** Side-by-side and over-under films, half or full frame, with one picture per eye.
- **Detected for you.** From tags in the name (`3D`, `SBS`, `HSBS`, `OU`, `HOU`, `TAB`), or from the picture itself
  when the name does not say.
- **Picture format.** Override it while the film plays, or watch a 3D film flat.
- **Eye swap**, for films packed the wrong way round.
- **Subtitle depth.** Subtitles and controls can hang in front of the screen, so things that come out of a 3D film
  do not cross them.

### Playback

- **Display matched to the film.** 72 Hz for 24 fps, 90 for 30, 100 for 25 and 50, 120 for 60.
- **Sources ranked for the headset.** Automatic selection leaves out what a Quest cannot play and favours what its
  lenses can show.
- **Next source on failure.** A source that does not start is replaced by the next best one.
- **Read ahead over four connections**, into memory outside the app's heap.
- **Controller shortcuts.** Push a thumbstick sideways to jump 10 seconds; the upper face button pauses.
- **Sized for a pointer.** The interface is drawn larger than on a tablet.

### Known limits

- Dolby Vision does not play: the headset lists a decoder for it that does not run.
- A Blu-ray 3D disc (MVC) plays its first eye only, in 2D.
- The depth of a 3D film cannot be adjusted.
- Picture-in-picture, casting, biometrics and the launcher icon picker are off: the headset has no use for them.

## From Nuvio Enhanced

NuvioVR carries everything Nuvio Enhanced adds to Nuvio Mobile, up to `1.1.0-beta.8`. In short, by area; the
[Nuvio Enhanced README](https://github.com/luqmanfadlli/NuvioMobile-Enhanced#readme) describes each one.

- **Home:** hero trailer autoplay, hero styles, dynamic background, smart hero framing, cleaner Continue Watching.
- **Appearance:** app background, Glass UI, custom interface font.
- **Player:** tap-to-seek, volume boost, stream quality chooser, seek bar thumbnails, configurable player buttons,
  night mode, Anime4K, movie recommendations, skip intro timing, private viewing, external players.
- **Subtitles:** transparency, background, shadow and outline, custom fonts, styles per device, sync by ear.
- **Streams:** pinned sources, search, Smart Streams sorting and filters, play best for this device, preferred audio
  language, last used badge, smart auto-play.
- **Live TV:** M3U playlists, Xtream, Stalker Portal, TV guide, DRM channels, category search.
- **Library:** calendar, Cloud library as posters and as a stream source, WeTrakr, AniList and PublicMetaDB libraries.
- **Tracking:** AniList, WeTrakr, PublicMetaDB, sign in with a code for Trakt and SIMKL.
- **Details:** episode navigator, progress on episode cards, original-language titles, in-app ratings.
- **Downloads:** custom location, Wi-Fi only, Smart Downloads, release details for batch downloads.
- **Settings:** DNS over HTTPS, WebDAV servers, Discord Rich Presence, nav bar at the top, profile insights.
- **Performance:** instant home, lighter Live TV, faster details, smoother scrolling.

## Build from source

Requires Android Studio with the Android SDK and NDK, and Rust with `cargo-ndk` and the Android arm64 target:

```bash
rustup target add aarch64-linux-android
cargo install cargo-ndk
```

```bash
git clone https://github.com/Arthur997/NuvioEnhanced-VR.git
cd NuvioEnhanced-VR
./gradlew :androidApp:assembleFullDebug
```

The APK lands in `androidApp/build/outputs/apk/full/debug/`. A debug build is signed with your own debug key, so it
does not install over a release from this page: uninstall one before installing the other.

This fork tracks the `enhanced` branch of Nuvio Enhanced. The headset code lives in its own files and touches the
original ones a line at a time, so merges stay small.

## Credits

Nuvio is built by [NuvioMedia](https://github.com/NuvioMedia), and Nuvio Enhanced by
[luqmanfadlli](https://github.com/luqmanfadlli) and its contributors. All credit for the app itself belongs to them.
This repository only adds the headset experience on top of their work. If you enjoy Nuvio,
[support the upstream project](https://nuvio.tv/support).

## License

[GNU General Public License v3.0](./LICENSE), same as upstream.
