<div align="center">

  <picture>
    <source media="(prefers-color-scheme: light)" srcset="assets/logo/nuvio%20vr%20long.png" />
    <img src="assets/logo/nuvio%20long%20sem%20fundo.png" alt="NuvioVR" width="420" />
  </picture>

  <p>
    Nuvio for the Meta Quest. The whole app runs inside a virtual cinema, a Japanese loft, a dark void,
    or floats in your own room over passthrough — flat or curved, in 2D and stereoscopic 3D.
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

| Virtual Cinema | Japanese Loft |
|---|---|
| <img src="prints/promo_cinema_fisheye.png" alt="Virtual cinema room with leather seats, warm sconces and NuvioVR entrance logo" /> | <img src="prints/promo_loft_fisheye.png" alt="Japanese loft room with shoji screens, tatami, warm lantern and NuvioVR entrance logo" /> |

| The catalogue with Cinema options open | A film in your own room (Passthrough) |
|---|---|
| <img src="prints/catalogo_v2.png" alt="The Nuvio catalogue inside the upgraded virtual cinema with the Cinema options menu open" /> | <img src="prints/pass.png" alt="A film on a floating screen over the real room, through passthrough" /> |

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

Everything below is reached from the **Cinema** button (in the navigation bar while browsing, or in the player controls
while watching), or anytime by pressing the **Menu** button on the left controller (or clicking either thumbstick during
playback).

### Cinema & Rooms

- **Cold-start cinema entrance.** Opening the app starts in a dark room and smoothly raises the house lights to 80%
  while the NuvioVR emblem reveals the wordmark and crossfades directly into the app.
- **Three virtual environments.** Choose between the upgraded **Cinema** (leather seats, acoustic wall panels, warm
  sconces and exit signage), the new **Loft** (Japanese room with shoji screens, tatami, warm lantern and Front/Back
  viewing positions), or **Void** (the screen alone in the dark).
- **Curved or flat screen.** Switch live between a flat screen and an IMAX-style curved cylindrical screen in **every**
  environment — Cinema, Loft, Void, and Passthrough — with concentric UI alignment and accurate pointer aiming.
- **Always centered.** Wherever you sit or face when the app opens, you start in the seat at eye height looking straight
  at the screen — and switching rooms, rows, or seat height keeps your heading locked so looking toward the options
  menu never shifts the screen off-center. Recentring from the headset or putting it back on re-aligns you.
- **Seat & eye height.** Front, middle or back row, plus a continuous **Seat height** slider (-30 cm to +30 cm).
- **Continuous lighting & auto-dim.** Fine-grained sliders for **Room lights** (0–100%) and **Screen light intensity**
  (10–300%), with smooth automatic dimming when a film plays and brightening when paused (toggleable).
- **Real-time screen glow & direct mode.** A custom room shader samples the live video mipmap so walls, ceiling, floor,
  and leather seats pick up the film's exact colors with zero lag. Turning **Screen light** off switches live to a
  direct compositor layer with hardware super-sampling and sharpening (`HIGHEST_QUALITY`) for lower GPU usage.

### Your own room (Passthrough)

- **Passthrough & Room Dimmer.** Watch in your real room through the headset cameras — 2D or stereoscopic 3D — with a
  continuous **Room dim** slider (0–90%) to darken your surroundings for higher contrast.
- **Clean upright floating window.** Grab the centered white bar below the screen (or any edge) to move it smoothly
  while staying upright (zero pitch or roll tilt), drag any corner handle to resize freely, pick from **Size** and
  **Distance** presets, or switch to **Curved** mode.
- **Bed Mode (6DoF).** Use **Bring in front of me** while lying down looking up (>18°) to place the screen comfortably
  overhead with zero roll in Passthrough or Void.

### 3D

- **Stereoscopic 3D.** Side-by-side and over-under films, half or full frame, with one picture per eye — supported on
  both **ExoPlayer** and **libmpv** (no forced engine override).
- **Detected for you.** From tags in the name (`3D`, `SBS`, `HSBS`, `OU`, `HOU`, `TAB`), or automatically from the
  picture itself when the name does not say.
- **Picture format & eye swap.** Override 3D layout live while playing, watch a 3D film flat, or swap left/right eyes.
- **Smart subtitle depth.** Subtitles automatically sit slightly in front of 3D films so pop-out effects do not cross
  them, while player controls snap flush with the screen edges whenever opened.

### Playback & Comfort

- **Display matched to the film.** 72 Hz for 24 fps, 90 for 30, 100 for 25 and 50, 120 for 60.
- **Sharpness & performance.** `HIGHEST_QUALITY` compositor filtering on UI and direct video panels, async storage
  bootstrap for faster cold launch, read-ahead buffering over four connections, and automatic LiquidGlass offscreen
  blur bypass on Quest for smooth browsing.
- **VR-tuned interface & subtitles.** Larger pointer-friendly hit targets (48 dp), subtle hover highlight on posters
  and stream cards, optional **Large (115%)** UI scale, readable VR default subtitles (32 sp with soft dark backdrop),
  and **Dialogue boost** (+4 dB clarity) right in Cinema options.
- **Auto-hiding controller rays.** Idle controller pointers automatically fade out after 3 seconds while watching with
  the HUD hidden, and reappear as soon as you move or press a button.
- **Sources ranked for the headset & auto-fallback.** Automatic selection favors Quest-compatible streams and seamlessly
  advances to the next source if one fails.
- **External players.** Launching an external player opens cleanly in its own Horizon OS window and reports progress
  back when you return.

#### Controller shortcuts

| Input | Action |
|---|---|
| Thumbstick Left / Right | Seek backward / forward 10 s |
| Thumbstick Up / Down | Volume up / down |
| `B` / `Y` | Close open overlays, or play / pause |
| `Menu` (left controller) | Toggle Cinema options (browsing or watching) |
| Thumbstick Click (L / R) | Toggle Cinema options while watching |

### Known limits

- Dolby Vision does not play: the headset lists a decoder for it that does not run.
- A Blu-ray 3D disc (MVC) plays its first eye only, in 2D.
- The depth of a 3D film cannot be adjusted.
- Picture-in-picture, casting, biometrics and the launcher icon picker are off: the headset has no use for them.

## From Nuvio Enhanced

NuvioVR carries everything Nuvio Enhanced adds to Nuvio Mobile, up to `1.1.0-beta.10`. In short, by area; the
[Nuvio Enhanced README](https://github.com/luqmanfadlli/NuvioMobile-Enhanced#readme) describes each one.

- **Home:** hero trailer autoplay, hero styles, dynamic background, smart hero framing, cleaner Continue Watching.
- **Appearance:** app background, Glass UI, custom interface font, scrollable dialogs and sheets.
- **Player:** tap-to-seek, volume boost, stream quality chooser, seek bar thumbnails & filmstrip, configurable player
  buttons, night mode, Anime4K, movie recommendations, skip intro timing, private viewing, external players.
- **Subtitles:** transparency, background, shadow and outline, custom fonts, styles per device, sync by ear, subtitle
  sync panel & quick toggle, external add-on ASS rendering via libass.
- **Streams:** pinned sources, search, Smart Streams sorting and filters, play best for this device, preferred audio
  language, last used badge, smart auto-play, faster scraper cancellation.
- **Live TV:** M3U playlists, Xtream, Stalker Portal, TV guide, DRM channels, category search, Sports addon matching.
- **Library:** calendar, Cloud library with filters & sorting, saved library source switcher, WeTrakr, AniList and
  PublicMetaDB libraries.
- **Tracking:** AniList, WeTrakr, PublicMetaDB, MDBList v2 scrobbles & completion thresholds, Simkl rewatch tracking,
  sign in with a code for Trakt and SIMKL.
- **Details:** episode navigator, progress on episode cards, original-language titles, in-app ratings.
- **Downloads:** custom location, Wi-Fi only, Smart Downloads, release details for batch downloads.
- **Settings:** DNS over HTTPS, WebDAV servers, Discord Rich Presence, nav bar at the top, profile insights.
- **Performance:** instant home, lighter Live TV, faster details, smoother scrolling.

## Build from source

Requires Java 21, Android Studio with the Android SDK and NDK, and Rust with `cargo-ndk` and the Android arm64 target:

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

You can also preview the 3D rooms and screen-glow shader directly in a desktop browser without a headset:

```bash
python -m http.server 8765
# Open http://localhost:8765/androidApp/quest3d/preview/
```

This fork tracks the `enhanced` branch of Nuvio Enhanced. The headset code lives in its own files and touches the
original ones a line at a time, so merges stay small.

## Credits

Nuvio is built by [NuvioMedia](https://github.com/NuvioMedia), and Nuvio Enhanced by
[luqmanfadlli](https://github.com/luqmanfadlli) and its contributors. All credit for the app itself belongs to them.
This repository only adds the headset experience on top of their work. If you enjoy Nuvio,
[support the upstream project](https://nuvio.tv/support).

The Japanese Loft environment is adapted from *"Loft 16 interior"* by `dasy444` (Sketchfab).

## License

[GNU General Public License v3.0](./LICENSE), same as upstream.
