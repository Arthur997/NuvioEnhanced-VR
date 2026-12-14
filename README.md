<div align="center">

  <img src="https://nuvio.tv/assets/nuvio-app-logo-wordmark.webp" alt="Nuvio" width="320" />

  <h1>NuvioVR</h1>

  <p>
    Nuvio for the Meta Quest: the whole app inside a virtual cinema or floating in your own room, with 2D and stereoscopic 3D films.
    <br /><br />
    An unofficial fork of <a href="https://github.com/luqmanfadlli/NuvioMobile-Enhanced">Nuvio Enhanced</a>, itself a fork of
    <a href="https://github.com/NuvioMedia/NuvioMobile">Nuvio Mobile</a>.
    Bring your own sources. Nuvio turns them into a library with artwork, ratings, subtitles, and your place saved.
  </p>

  <p>
    <a href="https://github.com/Arthur997/NuvioEnhanced-VR/releases">Releases</a> ·
    <a href="https://github.com/luqmanfadlli/NuvioMobile-Enhanced">Nuvio Enhanced</a> ·
    <a href="https://github.com/NuvioMedia/NuvioMobile">Nuvio Mobile</a> ·
    <a href="https://nuvio.tv/support">Support Nuvio</a>
  </p>

</div>

> **Unofficial.** This fork is not affiliated with or supported by the Nuvio team or by Nuvio Enhanced. Please report
> bugs you find here to **this** repository.

---

## Install

Built for the Meta Quest 3 and 3S. The APK ships the headset's architecture only (arm64).

1. Turn on developer mode for the headset in the Meta Horizon phone app.
2. Get the APK from [the releases page](https://github.com/Arthur997/NuvioEnhanced-VR/releases), or [build it](#build-from-source).
3. Install it over USB:

```bash
adb install -r NuvioVR-quest.apk
```

The app shows up in the headset library under **Unknown sources**, as **NuvioVR**. It installs beside any other Nuvio and keeps its own account and settings.

---

## Made for the headset

### Cinema

| Feature | Where | Default |
|---|---|---|
| **Opens in the cinema** — the app starts as an immersive screen. You browse Nuvio on a floating panel inside the room; picking a film puts it on the cinema screen and brings the regular player controls over it. | — | Always on |
| **Seat** — front, middle or back row, or the screen alone in the dark. | **Cinema** button → **Seat** | Middle row |
| **Room lights** — house lights from off to 100%. | **Cinema** button → **Room lights** | 50% |
| **Light from the screen** — the walls, floor and ceiling pick up the colours of the film as it plays, and follow a scene cut at once. | **Cinema** button → **Light from the screen** | On |
| **Always in the seat** — wherever you sit or face when the app opens, you start in the seat, looking at the screen. Recentring from the headset puts you back. | Hold the Meta button | Always on |
| **Screen frame** — a thin dark frame marks where the picture begins and ends in dark scenes. | — | Always on |

### Your own room

| Feature | Where | Default |
|---|---|---|
| **Passthrough** — your real room through the headset cameras, with the app and the film on a floating screen. 3D works here too. | **Cinema** button → **Surroundings** | Cinema |
| **A free window** — grab the screen by its handle and put it anywhere; drag a corner to make it any size. The picture, the controls and the options move with it. | Grip button on the screen, or its handle and corners | — |
| **Screen size and distance** — presets from small to huge, near to far. | **Cinema** button → **Floating screen size** / **distance** | Medium, far |
| **Bring it in front of me** — puts the screen back straight ahead, wherever it was left. | **Cinema** button → **Floating screen position** | — |

### 3D

| Feature | Where | Default |
|---|---|---|
| **Stereoscopic 3D** — side-by-side and over-under films, half or full frame, are shown with one picture per eye. | — | Always on |
| **Format detected from the name** — tags such as `3D`, `HSBS`, `SBS`, `HOU`, `OU` and `TAB` in the file, torrent or stream name choose the format. | — | Always on |
| **Format detected from the picture** — a film whose name does not say is watched for a moment: two halves that are the same picture make it 3D, with a notice. | — | With **Light from the screen** on |
| **Picture format** — override the format while the film plays: `2D`, `3D SBS`, `3D OU`, or a 3D film watched flat with `2D (SBS)` and `2D (OU)`. | Player → **Cinema** button → **Picture format** | Detected |
| **Eye swap** — for films packed with the eyes the wrong way round. | Player → **Cinema** button → **3D eyes** | As packed |
| **Subtitle depth** — subtitles and controls hang in front of the screen, so things that come out of a 3D film do not cross them. | Player → **Cinema** button → **Subtitles and controls** | On the screen |

### Playback on the headset

| Feature | Where | Default |
|---|---|---|
| **Display matched to the film** — 72 Hz for 24 fps, 90 Hz for 30, 100 Hz for 25 and 50, 120 Hz for 60, so every frame is shown evenly. 90 Hz while browsing. | — | Always on |
| **Download over four connections** — a film is read ahead over several connections at once, into memory outside the app's heap. | Settings → Playback → **ExoPlayer Native Memory** | On |
| **Sources ranked for the headset** — automatic selection leaves out what a Quest cannot play (Dolby Vision, Blu-ray 3D discs, disc images) and favours what its lenses can show. | — | Always on |
| **Next source on failure** — an automatically chosen source that does not start is replaced by the next best one, up to three. | Settings → Playback → source fallback | On |
| **Errors you can act on** — a file that never starts, or one the chip cannot decode, says so and says what to do. | — | Always on |
| **Controller shortcuts** — push a thumbstick sideways to jump 10 seconds; the upper face button pauses. | — | Always on |
| **Sized for a pointer** — the app and the player are drawn a tenth larger than on a tablet. | — | Always on |

### Known limits

- Dolby Vision does not play: the headset lists a decoder for it that does not run.
- A Blu-ray 3D disc (MVC) plays its first eye only, in 2D.
- The depth of a 3D film cannot be adjusted.
- Picture-in-picture, casting, biometrics and the launcher icon picker are off: the headset has no use for them.

### Roadmap

- Curved screen.
- Dolby Vision played from its HDR10 layer.
- More surroundings.

---

## From Nuvio Enhanced

### Home

| Feature | Where | Default |
|---|---|---|
| **Hero trailer autoplay** — trailers play in the hero carousel instead of static artwork. The carousel stops auto-advancing while a trailer plays, so it only moves when you swipe. | Settings → Layout → Home Layout → **Hero Trailer Playback** | Off |
| **Trailer start with sound** — start the hero trailer unmuted instead of muted. You can still mute it with the speaker button. Appears once trailer playback is on. | Settings → Layout → Home Layout → **Start with sound** | Off |
| **Trailer start delay** — how long the artwork holds before the trailer starts, `Instant` to 10 s. Appears once trailer playback is on. | Settings → Layout → Home Layout → **Trailer Start Delay** | Instant |
| **Hero style** — `Full-bleed` (artwork spans the screen) or `Card` (rounded, inset). | Settings → Layout → Home Layout → **Hero Style** | Full-bleed |
| **Dynamic background** — tints the home screen with a gradient pulled from the featured artwork's colours. | Settings → Layout → Home → **Dynamic background color** | Off |
| **Catalog accent underline** — accent rule under each catalog row heading. | Settings → Layout → Home → **Catalog accent underline** | Off |
| **Cleaner Continue Watching cards** — hide the title text or the status badge (watched %, Next Up, air date) on Continue Watching cards; the progress bar stays. | Settings → Continue Watching → **Show Title on Cards** / **Show Status Badge** | Both shown |
| **Smart hero framing** — when a wide backdrop is cropped to fit the hero, the visible part is chosen to keep the subject in frame instead of always cutting to the centre. | — | Always on |
| **Accent gradient on more surfaces** — the theme's accent gradient also colours settings and Profile Insight icons, Taste DNA bars and chips, the catalog accent underline and primary buttons. | Settings → Layout → **Theme** | Follows the selected theme |

### Appearance

| Feature | Where | Default |
|---|---|---|
| **App background** — set a photo from your gallery or any image URL (JPG, PNG, GIF or WebP) as the background behind every screen. | Settings → Appearance → **Background** | Default |
| **Glass UI** *(experimental)* — cards, sheets, dialogs and headers become frosted glass over the app background, with `Dark`, `Balanced` and `Vivid` styles. | Settings → Appearance → **Glass UI** | Off |
| **Custom interface font** — import a `.ttf` or `.otf` file (up to 10 MB) and use it across the whole app, navigation labels included. Remove it to get the default font back. Kept apart from subtitle fonts and stored on this device only. | Settings → Appearance → **Custom font** | Default font |
| **More posters in landscape** — Discover and collection folders show 6 posters per row in landscape on phones and 7 on tablets. | — | Always on |

### Player

| Feature | Where | Default |
|---|---|---|
| **Tap-to-seek on the timeline** — tap anywhere on the progress bar to jump there. | — | Always on |
| **Volume Boost** — volume can be boosted past 100% | Swipe up all the way past 100% | Always on |
| **Stream Quality Chooser** — add quality indicator and ability to choose quality on HLS stream whenever available, in both the legacy and the new control layout | Player screen overlay | Best quality supported by hardware |
| **Info Button** — add playback info button to show currently playing video and audio information, in both the legacy and the new control layout | Player screen overlay | — |
| **Gesture readouts** — swiping shows the seek target and delta, and the volume/brightness percentage, in the new control layout as well. | — | Always on |
| **Swipe to Seek toggle** — an option to turn it off to prevent accidental seeking while keeping the up/down brightness and volume swipes. | Settings → Playback → **Swipe to Seek** (under Touch Gestures) | On |
| **Hardware keyboard shortcuts** — <kbd>Space</kbd> play/pause, <kbd>←</kbd> / <kbd>→</kbd> seek, <kbd>↑</kbd> / <kbd>↓</kbd> volume, <kbd>Esc</kbd> leave the player. Inert while a panel is open or the controls are locked. | — | Always on |
| **Adjustable subtitle transparency** | Settings → Playback → Subtitle Rendering → **Background Color** | — |
| **Subtitle background per line** — the subtitle background hugs each line of text, like most players. Turn it off for one box around the whole subtitle. | Settings → Playback → Subtitle Rendering → **Background per line** | On |
| **Subtitle shadow** — a soft shadow behind subtitle text, with adjustable strength, to keep it readable on bright scenes. | Settings → Playback → Subtitle Rendering → **Shadow** | Off |
| **Outline blur** — softens only the subtitle outline while the text stays sharp. | Settings → Playback → Subtitle Rendering → **Outline blur** | Off |
| **Subtitle style per device** — subtitle size, colours, outline and position are kept per device, so a headset and a phone on the same profile can look different. | — | Always on |
| **Custom subtitle fonts** — import a `.ttf` or `.otf` file and use it for subtitles. Fonts stay on the device; subtitles in non-Latin scripts keep a font that supports them. | Settings → Playback → Subtitle Rendering → **Font** → **Import Font** | Default |
| **Sync subtitles by ear** — tap **Heard** when you hear a line and **Saw** when its subtitle appears, in either order, and the offset is set for you. | Player → Subtitles panel → **Sync by ear** | — |
| **Buffered range on the legacy seek bar** — the legacy control layout's timeline shows how far ahead the stream is buffered, like the new layout does. | — | Always on |
| **Seek bar thumbnails** — a preview frame floats above the seek bar while you drag it, so you can see where you will land. Frames are grabbed from the stream itself (stream headers and extension-less HLS included) only around scrubbing: the connection opens shortly after the controls appear and is released after a short idle. | Settings → Playback → **Seek Bar Thumbnails** | On |
| **Player buttons** — choose and order the player buttons. In the new layout, put each button on the bar, behind the arrow or turn it off, and align the bar left, center or right. In the legacy layout, reorder or hide the top and bottom bar buttons. Both layouts can also be edited from inside the player with the customize button; changes are saved to the same settings. | Settings → Playback → **Player buttons** (new layout) / **Top bar buttons** and **Bottom bar buttons** (legacy layout), or the customize button in the player | All buttons in the usual order |
| **Movie recommendations** — in the last four minutes of a movie, a small card suggests More Like This titles you haven't watched, from your chosen More Like This source (TMDB, Trakt or SIMKL, falling back to TMDB). Dismissing it snoozes it for a minute. | Settings → Playback → **Movie Recommendations** | On |
| **Night mode** — lifts dialogue and quiet sounds for listening at a low volume, on every engine including iOS. Choose how strong it is (Light +6 dB, Medium +10 dB, Strong +15 dB) in Settings or in the player's audio panel. | Settings → Playback → Audio → **Night Mode** | Off |
| **Anime4K** *(Android)* — a 2x upscaler and a line sharpener for anime, on ExoPlayer and libmpv. Only applied to anime. The line sharpener has a **Performance**, **Balanced** or **Quality** mode to trade image quality for smoother playback. | Settings → Playback → Video → **Anime 2x Upscaler** / **Anime Line Sharpener**; mode in the player's anime panel | Off · Quality |
| **Anime4K** *(iOS)* — anime upscaling with *Fast*, *Soft & Clear* and *Sharp & Detailed* presets, plus **Motion smoothing** that interpolates frames up to 60 FPS. | Player → video settings → **Anime upscaler** / **Motion smoothing** | Off |
| **Plain controls** — hide the glass backgrounds behind player buttons and time pills, the skip back/forward buttons, or the *Ends at* time under the timeline. Stored on this device only. | Settings → Playback → Player interface → **Glass Backgrounds on Controls** / **Show Skip Buttons** / **Show End Time** | On |
| **Title logo in the player** — show the title artwork instead of the title text in the player controls. When playback starts without a logo (for example from Continue Watching), the logo is looked up so the loading screen and the player still show it. | Settings → Playback → Player interface → **Show title logo** | Off |
| **Skip Intro timing** — show the Skip Intro button earlier or later than the intro timestamp. | Settings → Playback → Skip segments → **Skip Intro Timing** | On time |
| **Skip buttons on the right** — Skip Intro, Recap and Outro sit on the right, just above *Ends at*, so they no longer cover the chapter name. The Next Episode and movie recommendation cards line up on the same edge and stack above the skip button. Title, logo and badges stay visible while a skip button is shown. | — | Always on |
| **Watched threshold** — choose how far into a movie or episode it counts as watched (80–99%). Below it, Continue Watching keeps your resume point; playing to the end always counts. Stored on this device only. | Settings → Playback → Watch progress → **Watched threshold** | 90% |
| **Avoid notch and rounded corners** — move the player controls inward so the notch, camera cutout or rounded screen corners don't cover them. | Settings → Playback → Player interface → **Avoid Notch and Rounded Corners** | Off |
| **Any Android player as the external player** *(Android)* — pick any installed video app as the external player instead of only the system chooser. | Settings → Playback → **External Player App** | Android system player |
| **Ended-early guard** — when a stream stops abruptly long before the credits, the episode is not marked watched and Continue Watching keeps your place. | — | Always on |
| **Download speed while loading** — the loading screen shows how fast the stream is downloading. | — | Always on |
| **Private viewing** — play without saving watch progress, Continue Watching or watched status, and without syncing playback to connected trackers. | Settings → Playback → **Private Viewing** | Off |

### Live TV

Upstream Nuvio has no Live TV. This fork adds the whole feature.

| Feature | Where | Default |
|---|---|---|
| **M3U playlists** | Settings → Integrations → Live TV → **Playlists** | — |
| **Xtream** — connect with a server URL, username and password. | Settings → Integrations → Live TV → **Providers** → Xtream | Not configured |
| **Stalker Portal** — connect with a portal URL and MAC address; login details optional. | Settings → Integrations → Live TV → **Providers** → Stalker Portal | Not configured |
| **TV guide (EPG)** — now/next programmes in the channel list and the player, plus a full guide per channel. XMLTV guides linked in playlists and from Xtream/Stalker are found automatically; you can also add your own `.xml` or `.xml.gz` URLs. | Settings → Integrations → Live TV → **TV Guide (EPG)** | Auto-detect on |
| **Quality chooser** — pick a quality on HLS channels that offer several; Auto stays the default. | Player screen overlay | Auto |
| **DRM channels** — channels protected with ClearKey or Widevine play when the playlist gives the license (`#KODIPROP` `license_type` / `license_key` / `drm_legacy`). ExoPlayer plays ClearKey and Widevine; libmpv plays ClearKey with keys from the playlist. | — | Always on |
| **Category search** — Live TV search also matches channel categories. | Live TV → search | Always on |
| **Show Live TV in navigation** — the tab appears once at least one source is configured. | Settings → Integrations → Live TV → **Show Live TV in navigation** | On |

### Profiles

| Feature | Where | Default |
|---|---|---|
| **Profile Insights** — activity, library and taste breakdowns for the active profile, in Overview and Taste sections. | Settings → **Profile** | Always available |
| **Custom profile background** — point a profile at any `http(s)` image URL. | Edit Profile → **Choose Profile Background** → Custom → **Custom background URL** | None |

### Details & discovery

| Feature | Where | Default |
|---|---|---|
| **More Like This → View All** — the recommendation rail's header opens the full list as a paged grid that keeps loading as you scroll, instead of stopping at one page. | — | Always on when the rail has more to show |
| **Episode navigator** — a sticky bar above the episode list of every season to search episodes by title, plot or number, jump straight to an episode number, and sort (first to last, last to first, highest rated, newest aired, unwatched first). | Details page → episode list | Always on for series |
| **Progress on episode cards** — partially watched episodes show a progress bar on their card. | — | Always on |
| **Original-language titles** — show titles, title logos, posters and backdrops in the title's original language, falling back to your TMDB language when unavailable. | Settings → Content & Discovery → TMDB Enrichment → **Original language** | Off |
| **Budget and revenue** — added to the details block for movies. | Shown with Settings → Layout → Detail Page → **Details** | — |
| **Icon action row** — play/resume spans the full width and the other actions (download, start from the beginning, random episode, external player, watched, library) sit as icons underneath it, instead of hiding behind the 3-dots menu. Turn it off to get the old row back. | Settings → Layout → Detail Page → **Icon action row** | On |
| **Download button** — adds a download button under Play that opens the stream list in download mode. | Settings → Downloads → **Show download button** | On |
| **Trailer start with sound** — start the details-page trailer unmuted. Appears once trailer playback is on. | Settings → Layout → Detail Page → **Start with sound** | Off |
| **In-app ratings** — rate a movie, show, season or episode from 1 to 10 on the details page. The rating syncs to Trakt, SIMKL, MDBList, and/or AniList. | Details page → star row under the actions → **Rate** | — |
| **Library icon on saved items** — the library action shows when a title is already saved. | — | Always on |

### Streams

| Feature | Where | Default |
|---|---|---|
| **Pinned sources** — pin an addon or a scraper source so its results always sort to the top of the stream list. Pins are kept per profile. | Stream list → long-press a stream or its source header → **Pin to top** | None pinned |
| **Search bar** — a filter field above the stream list that narrows the results as you type, matching every term against the stream name, description, source, addon, filename and badges — so `1080 hevc multi` works. | Settings → Layout → Streams → **Search bar** | Off |
| **Smart Sorting toggle** — turn Smart Streams off to get the plain addon-ordered stream list back, Smart auto-play is not affected. | Settings → Layout → Streams → **Smart Sorting** | On |
| **Smart Streams: sort & filters** — merge every addon's results into one list and sort it by *Best match*, *Highest quality*, *Smallest file*, *Largest file* or keep *Addon order*. Filter by resolution, HDR / Dolby Vision, codec, audio, source (Remux, Blu-ray, WEB-DL…), file size and *Instant only*; CAM / telesync copies are hidden by default. Active filters show as removable chips. | Stream list → **Sort** / **Filters**, or Settings → Playback → Smart Streams → **Preferences** | Best match, low quality hidden |
| **Play best for this device** — one tap plays the top *Best match* stream. Long-press it to see why it was picked and what the device reports (screen, HDR formats, hardware decoders, memory, connection). | Stream list → **Play best for this device** | — |
| **Device-aware ranking** — *Best match* weighs what the device can really play: hardware HEVC / AV1 decoding and 4K Main10 support (MediaCodec), the HDR formats the screen supports (Dolby Vision only when it can be decoded), and memory (4K only with enough RAM, Remux / very high bitrates held back on 3–5.5 GB devices). In *Auto* it aims at the screen's resolution, instead of a 30+ GB remux. It also prefers instant streams and a sensible bitrate. | Settings → Playback → Smart Streams → **Highest resolution** | Auto |
| **Preferred audio language** — streams in your preferred audio language rank higher, then the secondary language, then multi-audio releases; streams clearly in another language rank lower. Untagged single-audio releases count as English when English is your first language. Uses the languages you already set for audio, read from addon metadata, flags and names such as `ITA` or `Latino`. | Settings → Playback → Audio → **Preferred audio language** | Device language |
| **Last used badge** — the stream you played last for a title is marked **Last used** in the stream list. The last played link is remembered even when Reuse Last Link is off. | — | Always on |
| **Smart auto-play** — a fourth stream selection mode that waits for sources up to your stream timeout, then plays the *Best match* stream without asking. The loading screen shows how many sources have answered and the best candidate so far. With *Fall back to the next source* on, a failed start moves to the next ranked stream, and the next episode keeps the same release group when it can. Stored on this device only, so the official app is not affected. | Settings → Playback → Stream auto-play → **Stream selection** → **Smart auto-play** | Off |

### Library

| Feature | Where | Default |
|---|---|---|
| **Library Calendar** — show release date of ongoing series in the library. | Library screen → **calendar icon toggle** | — |
| **Cloud library as posters** — Library → Cloud shows your debrid and WebDAV files as posters with artwork, grouped per title, or as the plain file list. Files are matched to titles by their name. Opening a poster shows that title's details with only its cloud files as sources; a single file plays right away. Long-press a poster or file to fix or remove the matched title. | Library → Cloud → **Show as posters** / **Show as list** toolbar button | Posters |
| **Cloud as a stream source** — cloud files matched to a title also appear as a **Cloud** source in its stream list. | — | Always on when a cloud provider is connected |
| **WeTrakr Library** — browse your WeTrakr lists as a Library source once WeTrakr is connected. | Library screen → source picker → **WeTrakr** | — |
| **AniList Library** — browse your AniList anime lists as a Library source once AniList is connected. | Library screen → source picker → **AniList** | — |
| **PublicMetaDB Library** — browse your PublicMetaDB lists as a Library source once PublicMetaDB is connected. | Library screen → source picker → **PublicMetaDB** | — |

### Downloads

| Feature | Where | Default |
|---|---|---|
| **Wi-Fi-only downloads** — downloads wait for Wi-Fi unless you allow mobile data. The switch sits at the top of the Downloads screen, not in Settings. | Downloads screen → **Allow mobile data** | Off (Wi-Fi only) |
| **Custom download location** — pick any folder to save downloads to (a folder you grant via Storage Access Framework on Android, or via the Files app on iOS) instead of the app's private storage. | Downloads screen → **gear icon** → **Download Location** | Internal storage |
| **Background downloads (iOS)** — a download keeps transferring after you leave the app, instead of stalling the moment it's backgrounded. Doesn't survive a full force-quit. | — | Always on |
| **Smart Downloads** — auto-delete watched episodes when you leave the player and auto-download the next episode on Wi-Fi while you watch a series, keeping the same release group. Choose when the next episode starts downloading and which addons and plugins it may use. | Settings → Downloads → **Smart Downloads** | Off |
| **Release details for batch downloads** — when picking a source for a season download, each release shows its quality, size and other details. | Details page → season download | Always on |
| **Downloads continue in the background** *(iOS)* — downloads run in the app and hand off to the system's background session when you leave it, so they keep going. | — | Always on |
| **Legacy download** *(iOS)* — write downloads straight into the downloads folder like the original Nuvio, for installs where finished background downloads fail to save. Downloads pause when the app goes to the background. | Settings → Downloads → **Legacy download** | Off |

### Tracking

| Feature | Where | Default |
|---|---|---|
| **AniList** — connect your AniList account to sync anime watch progress, watched episodes, list status (Watching, Planning, Completed, Paused, Dropped, Rewatching) and scores. AniList can also be the source for Continue Watching and the Library. Titles are matched to AniList through IMDb, MAL, Kitsu and AniDB IDs. Connected per profile. | Settings → Tracking → **AniList** → **Connect AniList** | Not connected |
| **WeTrakr** — connect your WeTrakr account to sync lists, watch history, ratings, scrobbles and Continue Watching. WeTrakr can also be the source for the Library (Planning, Watching, Waiting, Watched, Paused, Dropped). | Settings → Tracking → **WeTrakr** → **Connect WeTrakr** | Not connected |
| **PublicMetaDB** — connect with your own PublicMetaDB API key to sync scrobbles, ratings, personal lists and watched history. PublicMetaDB can also be the source for the Library. | Settings → Tracking → **PublicMetaDB** | Not connected |
| **Sign in with a code** — device-code sign-in for **Trakt** and **SIMKL**, for when the browser redirect will not come back. Shows a code to enter on any other device. | Settings → Tracking → provider card → **Connect with code** | — |

### Navigation & settings

| Feature | Where | Default |
|---|---|---|
| **Blurred bottom sheets** — bottom sheets blur the screen behind them. | — | Always on |
| **Nav bar at the top** — move the floating nav bar to the top of the screen. | Settings → Layout → navigation bar → **Position** | Bottom |
| **DNS over HTTPS** — pick an encrypted DNS provider for all of Nuvio's connections (addons, metadata, images, sync, trackers and the ExoPlayer engine). The rest of the device keeps its own DNS. libmpv and web sign-in pages still use the system DNS. | Settings → Advanced → **DNS** | System default |
| **WebDAV servers** — add WebDAV servers (for example debrid WebDAV or NzbDAV) and browse their files in the Cloud library. Read-only and stored on this device only. | Settings → Integrations → **WebDAV** | None |
| **Plugin provider test** — run plugin providers against a title of your choice, the same way a source search does, to see which ones return streams. | Settings → Plugins → **Test providers** | — |
| **Discord Rich Presence** — show what you're watching on your Discord profile, on Android and iOS. | Settings → Integrations → **Discord** | Off |

### iOS look and feel

| Feature | Where | Default |
|---|---|---|
| **Morphed Liquid Glass tab bar** — shrinks to a compact pill, with native drag-across-tabs and the system glass highlight (requires an **iPhone on iOS 26 or newer**). | Settings → Layout → **Liquid Glass tab bar** | Morphed |
| **Skia graphics engine** — rebuild graphics engine for animated artwork rendering with shared codecs and bounded memory. Fixed crash on large animated collection, support animated avatar and badge. Imgur `.gifv` links play as GIF, and a collection card falls back to its static cover when the animation can't load. | — | — |
| **Bundle CJK Font** — fixed Chinese subtitle rendering | — | — |
| **Subtitles in Picture in Picture** — text subtitles keep showing in Picture in Picture and the mini player. | — | Always on |
| **Dolby Vision in Picture in Picture** — Dolby Vision Profile 5 videos keep their colours in Picture in Picture instead of turning purple and green. | — | Always on |

### Performance

- **Instant home** — the last home screen is saved per profile and shown on the next launch while fresh rows load.
- **Lighter Live TV** — channels load only when you open Live TV, sources download in parallel, and the guide is cached for up to 6 hours.
- **Smoother artwork colours** — dynamic background and details-page colours appear without a dark first frame and blend straight from one hero to the next.
- **Faster details** — movie and show details open sooner.
- **Smoother scrolling** — home, shelves and grids scroll with fewer dropped frames.
- **Instant addon switching** — picking an addon chip on the stream screen shows its streams right away; Smart Streams ranking follows once it is ready.
- **Lighter iOS playback polling** — the audio track list is reused until the tracks really change.
- **Lighter background work during playback** — memory caches are freed on memory warnings and before scraping and playback, the metadata cache is capped, background metadata work waits while a player is open, and plugin scraping is bounded in time and concurrency.
- **Libass rendering off the main thread** *(Android, ExoPlayer)* — ASS/SSA subtitles render on their own thread for less stutter with heavy styled subtitles.

---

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

The APK lands in `androidApp/build/outputs/apk/full/debug/`.

## Staying in sync

This fork tracks the `enhanced` branch of Nuvio Enhanced. The headset code lives in its own files and touches the
original ones a line at a time, so merges stay small:

```bash
git remote add upstream https://github.com/luqmanfadlli/NuvioMobile-Enhanced.git
git fetch upstream
git merge upstream/enhanced
```

---

## Credits

Nuvio is built by [NuvioMedia](https://github.com/NuvioMedia), and Nuvio Enhanced by
[luqmanfadlli](https://github.com/luqmanfadlli) and its contributors. All credit for the app itself belongs to them.
This repository only adds the headset experience on top of their work. If you enjoy Nuvio,
[support the upstream project](https://nuvio.tv/support).

## License

[GNU General Public License v3.0](./LICENSE), same as upstream.
