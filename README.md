<div align="center">

  <img src="prints/banner%20nuviovr.png" alt="NuvioVR: a film playing in the virtual cinema" width="880" />

  <h1>NuvioVR</h1>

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

| Upgraded Cinema with reactive screen glow | New Japanese Loft room |
|---|---|
| <img src="prints/cinema_v2.png" alt="Upgraded virtual cinema with leather seats and real-time screen glow" /> | <img src="prints/loft.png" alt="Japanese loft room with shoji screens, tatami and reactive screen lighting" /> |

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

### Cinema & Rooms

- **Three virtual environments.** Choose between the upgraded **Cinema** (leather seats, acoustic panels, warm sconces), the new **Loft** (Japanese room with shoji screens, tatami and two viewing distances), or **Void** (screen alone in the dark).
- **Curved or flat screen.** Switch live between a flat screen and an IMAX-style curved cylindrical screen in **every** environment, including Passthrough.
- **Always centered.** Wherever you sit or face when the app opens, you start in the seat at eye height looking straight at the screen—and switching rooms, rows or seat height keeps your view locked without drifting off-center.
- **Seat & eye height.** Front, middle or back row, plus a continuous **Seat height** slider (-30 cm to +30 cm).
- **Continuous lighting & auto-dim.** Fine-grained sliders for **Room lights** (0–100%) and **Screen light intensity** (10–300%), with automatic smooth house-light dimming when a film plays and brightening when paused.
- **Real-time screen glow.** Custom room shader samples the live video mipmap so walls, ceiling, floor and leather seats pick up the film's exact colors with zero lag; turning Screen glow off switches live to a direct compositor layer with hardware super-sampling and sharpening (`HIGHEST_QUALITY`) for lower GPU usage.

### Your own room (Passthrough)

- **Passthrough & dimmer.** Watch in your real room through the headset cameras—2D or stereoscopic 3D—with a continuous **Room dim** slider (0–90%) to darken your surroundings for higher contrast.
- **Clean upright floating window.** Grab the centered white bar below the screen (or any edge) to move it smoothly while staying upright, drag any corner to resize freely, or switch to **Curved** mode.
- **Bed Mode.** Use **Bring in front of me** while lying down looking up (>18°) to place the screen comfortably overhead with zero roll in Passthrough or Void.

### 3D

- **Stereoscopic 3D.** Side-by-side and over-under films, half or full frame, with one picture per eye, supported on both ExoPlayer and libmpv.
- **Detected for you.** From tags in the name (`3D`, `SBS`, `HSBS`, `OU`, `HOU`, `TAB`), or from the picture itself when the name does not say.
- **Picture format & eye swap.** Override 3D layout live while playing, watch a 3D film flat, or swap left/right eyes.
- **Smart subtitle depth.** Subtitles automatically sit in front of 3D films so pop-out effects don't cross them, while player controls snap flush with the screen edges whenever opened.

### Playback & Comfort

- **Display matched to the film.** 72 Hz for 24 fps, 90 for 30, 100 for 25 and 50, 120 for 60.
- **Sharpness & performance.** `HIGHEST_QUALITY` compositor filtering on UI and direct video panels, async startup bootstrap, and automatic LiquidGlass bypass on Quest for smooth browsing.
- **Controller shortcuts & auto-hiding rays.** Thumbstick left/right seeks 10 seconds, thumbstick up/down adjusts volume, B/Y closes overlays or pauses, Menu/thumbstick click opens Cinema options—and idle controller laser rays fade away after 3 seconds while watching.
- **Interface scale & Dialogue boost.** Toggle larger VR UI scale (115%) for effortless readability and enable Dialogue boost (+4 dB clarity) directly from Cinema options.
- **Sources ranked for the headset & auto-fallback.** Automatic selection favors Quest-compatible streams and seamlessly advances to the next source if one fails.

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
