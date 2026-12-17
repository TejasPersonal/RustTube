<p align="center">
  <img src="assets/logo.png" alt="RustTube" width="120">
</p>

<h1 align="center">RustTube</h1>

<p align="center">
  A native YouTube client for macOS, Windows and Linux, written in Rust.<br>
  No browser, no ads, no tracking. SponsorBlock, DeArrow and Return YouTube Dislike built in.
</p>

<p align="center">
  <img src="https://img.shields.io/badge/platform-macOS%20%7C%20Windows%20%7C%20Linux-0078D6" alt="macOS, Windows and Linux">
  <img src="https://img.shields.io/github/v/release/amitskr/RustTube?include_prereleases&sort=semver&label=release" alt="Latest release">
  <a href="https://github.com/amitskr/RustTube/releases"><img src="https://img.shields.io/github/downloads/amitskr/RustTube/total?label=downloads&color=FF0033&cacheSeconds=3600" alt="Total downloads"></a>
  <img src="https://img.shields.io/badge/built%20with-Rust-B7410E" alt="Rust">
  <img src="https://img.shields.io/badge/license-MIT-green" alt="MIT license">
</p>

<p align="center">
  <img src="docs/screenshots/home.png" alt="Home feed" width="900">
</p>

## Why

I wanted YouTube on my desktop without keeping a browser tab open, and without the
ads, autoplaying junk and sponsor reads. The existing options were either Electron
apps that eat a gigabyte of RAM or web frontends that break every other week.
RustTube is a single native app: the UI is drawn on the GPU with
[GPUI](https://github.com/zed-industries/zed/tree/main/crates/gpui), and video
goes through libmpv, so it starts fast and scrolls smoothly even with big feeds.

## What it does

**No ads, anywhere**
- No pre-roll, mid-roll or overlay ads: the app plays the video stream directly, so YouTube's ads are never loaded
- No promoted videos, banners or sponsored cards in Home, search or Shorts
- Sponsor reads inside videos are skipped too, with SponsorBlock (below)
- Nothing to install or keep updated: it isn't an ad blocker that YouTube can break, ads simply aren't part of how the app plays video

**Watching**
- Home, Shorts, Subscriptions, Explore categories, channels (including their courses and shows), and playlists
- Search with filters, suggestions, recent searches and more results as you scroll
- A personal Home without an account: "For you" recommends videos related to what you've watched and searched in the app, mixed with new uploads from your subscriptions. Signed in, Home is your own YouTube Home feed
- A *Recently uploaded* chip on Home, like youtube.com's: videos from your Home feed and subscriptions uploaded in the last two weeks, newest first
- Hover a video title in a grid or list to read the full title
- Ctrl+click a link, or middle-click a video or a sidebar item, to open it in a background tab. A video's menu also has *Open in new tab*. Switch with Ctrl+Tab, Ctrl+1…9 or a click. Ctrl+T or the + button in the top bar opens a new tab. Ctrl+W or a middle click on the tab closes it.
- Back and Forward buttons in the top bar, and your mouse's back and forward buttons work too
- Videos made for kids (YouTube Kids) play and download like any other video
- Old video annotations are back: notes, speech bubbles and clickable links from YouTube's annotation archive, drawn over the video where they used to be (turn them off in *Settings → Premium features* or from the player's gear menu)
- Arabic, Hebrew and other right-to-left text is shown in the right order
- Shorts follow your account's recommendations when you're signed in, or start from the Shorts you watched last
- Download the current Short from the vertical player's download button
- libmpv player with hardware decoding, codec preference (AV1, VP9 or H.264), 360p up to 4K, enhanced bitrate, speed control with a slider (remembered per channel or across videos if you want), captions you can style (font, colour, opacity, background and edge, with a live preview), chapters and seek-bar preview thumbnails
- A chapters panel beside the player, like youtube.com: click the chapter name in the player bar (or *View all* under the description) to list every chapter with its thumbnail, follow the one playing, and jump to any of them
- Timestamps in descriptions and comments seek the video and bring the player back into view
- Resumes where you left off, remembers your last quality, autoplays the next video or loops, and plays whole playlists as a queue
- Turn on *Original video titles* in Settings to show the creator's title when opening a video.
- Hover over the video to step through available resolutions or adjust playback speed in 0.5× increments. Click the speed to reset it to 1×.
- The picture-in-picture button opens the draggable in-app miniplayer or a floating window above other apps. Choose the mode in *Settings → Player*. Theater mode and fullscreen are also available, and the app remembers your theater setting.
- Keeps playing when minimized, or pauses and resumes when you come back. On Windows, active video playback keeps the display awake.
- Windows media controls can pause playback, resume it and move through the video queue.
- On macOS, the keyboard's media keys, headphone buttons and the Now Playing widget in Control Center play, pause, seek and move through the video queue.
- Music: signed in, *Explore → Music* shows YouTube's music picks for your account, and each song plays on as its mix. Music mode, offered when a mix starts or from the player's note button, works like YouTube Music: a player bar along the bottom of every page and a *Now playing* view with the cover art or the video beside what plays next. The player bar has a volume slider, and the mouse wheel over the bar changes the volume.
- On Windows, *Settings → General → Minimize to tray* keeps Stream Tube in the notification area when you minimize or close the window. Use the tray icon to reopen or quit the app.
- Start *Cast over LAN* in Settings and open the temporary link on a phone on the same trusted network. If the desktop has more than one local address, choose the one on your phone's network. Paste a YouTube video link to play it on the desktop.
- Turn on *Independent tab playback* and restart Stream Tube to play up to three tabs at once. Each tab keeps its own queue. Background tabs play audio, and a tab with a floating picture-in-picture window keeps showing video there.
- Live streams with live chat (Top chat or every message), and chatting when signed in
- Shorts in a vertical player that moves to the next one by itself, or open them in the regular player. Shorts comments work like a video's: replies open as threads, and you can like, reply and post comments there too
- Hold Space or press and hold the main video to play at 2x
- Press `+` / `-` or `>` / `<` to move to the next or previous 0.25x playback speed step
- Hover previews: rest the pointer on a thumbnail and it plays inside it, muted, with a seek bar to skip around
- Most replayed graph with "jump ahead", ambient glow around the player (on or off from the player's gear menu), force original audio instead of auto-dubbing
- Aspect ratio controls for ultrawide screens, like the Ultrawidify extension: *Auto* finds a film's black bars and crops them away so it fills a 21:9 or 32:9 monitor, or pick 21:9, 18:9 or 32:9, *Zoom to fill* or *Stretch*. Choose it from the player's gear menu or *Settings → Player*, or press *Z* to cycle
- A screenshot button in the player bar
- Step one frame at a time with `,` or `.` while paused, or with Previous frame and Next frame in the player's right-click menu
- Comments sorted by Top, Timed or Newest. *Timed* works like youtube.com: comments that mention a moment of the video appear as playback reaches it
- Comments show animated GIFs, stickers and channel emojis, and replies are drawn as threads, with answers to a reply nested under it. Long comments and channel descriptions are shortened with *Read more* / *Show more*
- Post comments and replies, and like comments, under videos and in Shorts. This uses a connected browser session: the *Connect to post comments* button in the comments sets one up
- Keyboard shortcuts for playback, seek, volume, captions, fullscreen, theater, picture-in-picture and the queue. Z changes the aspect ratio and Ctrl+←/→ changes chapters. Playback letter keys also work with the Russian layout.
- Shortcuts show what they did inside the video, like on youtube.com: a play or pause icon, the seconds skipped, the volume or the new playback speed
- "Open in external player" with no setup: it uses VLC or mpv if one is installed, otherwise your default video player, and continues from where you were
- Right-click the video for loop, copy link (optionally at the current time), screenshot and **Stats for nerds**: resolution, codecs, dropped frames, hardware decoding, bitrate, buffer health and connection speed, updated live (also *Shift+I*)

**Saves data**
- Audio only mode fetches just the audio stream, so podcasts, music and talks use a fraction of the data
- Pick a lower default quality, and turn off hover previews or seek-bar thumbnails if you're on a metered connection

**Premium features, free**
- No ads, background play, picture-in-picture, downloads, jump ahead and enhanced bitrate all work without YouTube Premium and without signing in

**Less noise**
- SponsorBlock with per-category behaviour: skip automatically, ask, only mark it on the seek bar, or ignore. Segments show on the seek bar in their category's colour, and hovering the seek bar names the segment under the pointer
- Use your own SponsorBlock private ID and see your contribution stats (segments, skips by others, time saved)
- DeArrow titles and thumbnails, so you see what a video is actually about
- Return YouTube Dislike counts
- Hide Shorts, live streams, premieres, members-only videos, watched videos, comments, related videos, description, chapters, channel avatars, view counts and Explore
- Block channels or keywords from every feed, and bring over the channels you blocked in FreeTube (*Settings → Content filters*)

**Your data stays yours**
- Subscriptions can live locally. The feed is built by fetching each channel directly, no account needed
- Sign in with your Google account to get your own Home feed, subscriptions, playlists, likes and subscribe button. RustTube opens youtube.com/activate in your default browser with the sign-in code already filled in, so you only pick your account and allow access. RustTube imports your YouTube watch history and recent searches automatically after sign-in
- **Local Favorites need no sign-in.** Open a video’s menu, choose **Save to playlist…**, then select **Favorites**. Open **Library → Favorites** to see the videos saved on this device.
- **YouTube playlists are separate.** Sign in to open your account’s Watch later, Liked videos and any account Favorites playlist from the sidebar. Saving a local favorite does not add it to YouTube.
- Signed in, a video that asks to confirm you're not a bot, or an age-restricted one, plays through YouTube's TV client as your account. Other videos start through the faster default client, and your views still reach the account. The JavaScript puzzles in YouTube's stream URLs are solved with the scripts from [yt-dlp/ejs](https://github.com/yt-dlp/ejs) in a built-in QuickJS engine, or in [Deno](https://deno.com) or [Node.js](https://nodejs.org) when one is installed, which is a few times faster
- Videos you watch in RustTube and the positions you stop at go back to your YouTube account through the same sign-in, so other devices resume where you left off. If you prefer, connect a browser session instead under *Settings → General → YouTube watch history*: sign in with a fresh browser profile (Chrome, Edge, Brave or Chromium) that is deleted afterwards, or load a `cookies.txt` file
- Your YouTube watch history refreshes in the background and when you return to RustTube
- History, watch later, favourites and playlists are stored in a local SQLite database, and you can pause or clear history at any time
- Import from YouTube Takeout, NewPipe, FreeTube or OPML. Export to NewPipe JSON, YouTube CSV, OPML or a full backup

**Downloads**
- Download video or audio in any quality through yt-dlp, with SponsorBlock chapters, from a download manager with progress
- Pick *MP4 (H.264 + AAC, 1080p)* in the Download menu, or as the default in *Settings → Downloads*, for files that TVs and older players can open
- Save a transcript as plain text (.txt) or timestamped subtitles (.srt) from the Download menu. A single caption track downloads immediately. If several tracks are available, choose the language; automatically generated tracks are labeled in the picker.
- Without yt-dlp it falls back to the built-in downloader (360p/720p or audio)
- yt-dlp and FFmpeg can be fetched from inside the app, on Windows and Linux (*Settings → Downloads*), with a progress bar, so nothing has to be installed by hand

**Open from the browser**
- The [Stream Tube userscript](userscript/stream-tube.user.js) adds an *Open in Stream Tube* button to youtube.com (or press Alt+S). The video continues in the app from where you were. Install it with Tampermonkey or Violentmonkey; it can also send every video to the app by itself
- `streamtube://open?url=<YouTube link>` links open the app, which is set up when you install it (or the first time the portable build runs)

**Network**
- A proxy setting (HTTP or SOCKS) that covers browsing, playback, thumbnails, downloads and sign-in
- On Linux, a choice of Wayland or X11, with an automatic switch to X11 if a Wayland window never shows up (ChromeOS)
- IPv4-only mode applies to new requests as soon as you change it. You can also choose a playback client (TV, visionOS, Android VR or yt-dlp).

**Looks the way you like**
- Dark, light or follow system (macOS / Windows / Linux)
- Seven accent colours used across the app, and the app icon changes colour to match, on the taskbar and on your desktop shortcuts too
- Interface scaling, density, thumbnail corner style, grid columns, start page, language and region
- English, Arabic, Azerbaijani, French, German, Japanese, Kazakh, Russian, Spanish (Latin America), Turkish, Ukrainian, Vietnamese, Simplified Chinese and Traditional Chinese in *Settings → General → App language*. YouTube has a separate language setting.
- Smooth page, dialog and menu transitions, and mouse-wheel scrolling that glides instead of jumping
- Scrollbars you can drag (shown on hover, or always), and pages scroll from the keyboard too: Page Up/Down, Home/End, the arrow keys and Space
- Optional middle-click autoscroll in Settings → General. Hold the middle button while moving the pointer and release to stop, or middle-click to start and click again to stop.
- Fits narrow windows like youtube.com: the sidebar shrinks to icons and then opens as a slide-over menu, and Home's category chips scroll sideways with arrow buttons. The sidebar remembers whether you left it open

**Keeps itself up to date**
- Checks for new releases at startup and installs them in one click, and can update yt-dlp for you. Every download is checked against its SHA-256 before it is used

## Performance

RustTube versus youtube.com in Microsoft Edge (clean profile, no extensions) on
the same PC, playing the same video. Numbers are the working set of
every process involved, after browsing a few pages.

| | youtube.com in Edge | RustTube |
|---|---|---|
| Processes | 11–12 | 1 |
| RAM, idle on Home | 1,073 MB | **~405 MB** |
| RAM, playing a video | 1,203 MB | **~565 MB** |

RustTube uses less than half the RAM of the browser, and it stays flat as you
browse: thumbnails are kept at the size they're drawn and the ones you've scrolled
past are freed. While playing, part of the memory is a read-ahead buffer that keeps
seeking instant. Turn on *Settings → Player → Hardware decoding* to decode video on
the GPU like the browser does. Results depend on the video, resolution and hardware.
## Screenshots

<table>
  <tr>
    <td><img src="docs/screenshots/live.png" alt="Live stream with live chat"></td>
    <td><img src="docs/screenshots/search.png" alt="Search results"></td>
  </tr>
  <tr>
    <td align="center">Live streams with chat</td>
    <td align="center">Search</td>
  </tr>
  <tr>
    <td><img src="docs/screenshots/settings.png" alt="General settings"></td>
    <td><img src="docs/screenshots/sponsorblock.png" alt="SponsorBlock settings"></td>
  </tr>
  <tr>
    <td align="center">Settings</td>
    <td align="center">SponsorBlock and DeArrow</td>
  </tr>
  <tr>
    <td colspan="2" align="center"><img src="docs/screenshots/stats.png" alt="Stats for nerds" width="60%"><br>Stats for nerds</td>
  </tr>
</table>

## Install

Get the latest build from the [Releases page](https://github.com/amitskr/RustTube/releases).
If something doesn't work, please [open an issue](https://github.com/amitskr/RustTube/issues).

**macOS (Apple Silicon & Intel)**:
1. Download `RustTube-<version>-macos.dmg`.
2. Open the DMG and drag `RustTube.app` to your Applications folder.
   *(Alternatively, download and unpack `RustTube-<version>-macos.tar.gz`).*
3. Install `libmpv` (required for video decoding and audio playback) via [Homebrew](https://brew.sh):
   ```sh
   brew install mpv
   ```
4. *(Optional, for high-res downloads)*:
   ```sh
   brew install yt-dlp ffmpeg
   ```

**Windows 10/11 (64-bit)**: run `RustTube-<version>-setup.exe`. It installs for
your user only, so no administrator prompt, and the app updates itself when a new
release comes out (*Settings → About*).
To run it without installing, choose *Extract All* on
`RustTube-<version>-windows-x64.zip`, then open `rusttube.exe` in the extracted
folder with `libmpv-2.dll` beside it. It doesn't need the Visual C++ runtime.
After you extract a build with portable update support, use *Settings → About*
for future updates. RustTube replaces the app files in that folder and
restarts with the same settings and history.
To keep settings, history and subscriptions in that folder too (for a USB drive,
or moving between computers), put an empty `portable.txt` next to `streamtube.exe`:
everything is then stored in a `Data` folder beside it instead of `%APPDATA%`.
Older PCs whose graphics driver has no Vulkan support (for example Intel HD 4000)
work too: the app carries its own Vulkan loader for libmpv and uses it only when
Windows doesn't have one.

**Debian, Ubuntu, Mint**: install the `.deb`. This also installs libmpv:

```sh
sudo apt install ./rusttube_1.4.0_amd64.deb
```

**Fedora, openSUSE**: install the `.rpm`:

```sh
sudo dnf install ./rusttube-1.4.0.x86_64.rpm
```

**Any Linux (x86_64), nothing to install**: download the AppImage, make it executable
and run it. libmpv is inside, so video plays without installing anything else:

```sh
chmod +x RustTube-1.4.0-x86_64.AppImage
./RustTube-1.4.0-x86_64.AppImage
```

**Other Linux (x86_64), installed for your user**: unpack `RustTube-<version>-linux-x86_64.tar.gz` and run
`./install.sh`. It puts the app in `~/.local/bin` and adds a menu entry.
Video plays through libmpv, so install it if you don't have it:

```sh
sudo apt install libmpv2      # Debian 12+, Ubuntu 24.04+ (Ubuntu 22.04: libmpv1)
sudo dnf install mpv-libs     # Fedora
sudo pacman -S mpv            # Arch
```

Downloads above 360p need yt-dlp and FFmpeg. The app offers to fetch both the first
time you need them, on Windows, macOS and Linux, or get them any time from *Settings → Downloads*.
You can also install them with your package manager instead.

### Verifying a download

Every file on a release is built by the public [Release workflow](.github/workflows/release.yml)
on GitHub's runners. Each release lists the files' SHA-256 checksums in `SHA256SUMS.txt`,
and each file has a signed build provenance attestation that ties it to the workflow
run that built it. With the [GitHub CLI](https://cli.github.com):

```sh
gh attestation verify RustTube-1.4.0-macos.dmg --repo amitskr/RustTube
```

Check a download against those before running it. The in-app updater also checks
the installer's SHA-256 before running it.

## Stream Tube for Android

The `Android/StreamTube-Android/` directory contains the native Android app (version `1.2.0`, Android 8.0+ / API 26+), built with **Kotlin**, **Jetpack Compose (Material 3 + Material You)**, **Media3 (ExoPlayer)**, **Room**, and **NewPipeExtractor**. Download the signed **`StreamTube-Android-1.2.0.apk`** from the [Releases](https://github.com/Avaneesh-Inamdar/Stream-Tube-Desktop/releases) page.

<p align="center">
  <img src="docs/screenshots/android.png" alt="Stream Tube Android — Watch Player" width="260" />
  <img src="docs/screenshots/android-comments.png" alt="Stream Tube Android — Comments" width="260" />
  <img src="docs/screenshots/android-channel.png" alt="Stream Tube Android — Channel & Mini-Player" width="260" />
</p>

**Android features**
- **A Home that follows you**: built from what you watch and search for (in the app and, when signed in, on your Google account), mixed with your account's own recommendations and new uploads from your subscriptions. Pull to refresh for a fresh pick, and it keeps loading as you scroll
- **Live chat**: read a stream's Top chat or every message as it arrives, and chat when signed in
- **A player like YouTube's**: autoplay switch and captions button at the top, end screen cards, an "Up next" countdown, like / dislike / comments / save / share under the fullscreen seek bar, chapters and comments beside the video, and swipe up in fullscreen for more videos
- **Account sync**: signing in brings in your subscriptions, watch history and search history; pull down on the **You** tab to sync again
- **Navigation like YouTube's**: tap the current tab to jump to the top (again to refresh), tap it from a sub-page to go back to its main page; swipe the comments, description, chapters and queue panels down to close them
- **Ad-free playback**: DASH/HLS/progressive streams up to 4K, codec selection (AV1, VP9, H.264), audio-only mode, playback speed (with per-channel memory), chapters, seek-bar preview thumbnails, customizable captions, and `FLAG_KEEP_SCREEN_ON` during video, mini-player, and PiP playback
- **Smooth mini-player, PiP & background controls**: draggable YouTube-style mini-player, Picture-in-Picture with source-rect transitions, lock-screen / system-tray `MediaSessionService` controls, and automatic video-track suspension in the background to save battery
- **Gestures**: double-tap to seek, press-and-hold for 2x speed, swipe for brightness/volume, and swipe down to exit fullscreen
- **Shorts**: dedicated vertical Shorts player with interactive seekbar, hold-for-2x speed, half-to-full comments sheet, clickable channel navigation, and auto-advance
- **Comments**: sort by **Top**, **Timed**, or **Newest**, expandable reply threads, and a **Reply** option in the comment menu
- **SponsorBlock, Return YouTube Dislike & DeArrow**: full per-category SponsorBlock skipping, RYD dislike counts, and DeArrow community titles/thumbnails
- **Offline downloads**: background downloads via WorkManager (MP4 or M4A audio) to app storage or `Download/Stream Tube`
- **Your data stays local**: Room SQLite database for subscriptions, watch history, search history, and playlists; import/export via Google Takeout CSV, NewPipe JSON, FreeTube, OPML, or full JSON backup
- **Privacy, security & in-app updater**: HTTPS-only (`usesCleartextTraffic="false"` with system CA trust only), optional IPv4-only / HTTP / SOCKS5 proxy, Android Keystore-backed token storage, and an **in-app APK updater** that checks GitHub Releases on startup (or manually in *Settings → About*), verifies SHA-256 checksums, launches Android's native installer, and optionally deletes the downloaded APK afterwards

## Building

You need:

- **Rust 1.92 or newer** (some dependencies need it). Get it from [rustup.rs](https://rustup.rs).
- **libmpv**:
  - macOS: `brew install mpv`
  - Windows: download a `mpv-dev-x86_64` archive from [shinchiro's mpv builds](https://github.com/shinchiro/mpv-winbuild-cmake/releases) and put `libmpv-2.dll` in `third_party/mpv/`.
  - Linux: install `libmpv2` / `mpv-libs`.
- **yt-dlp** (optional, recommended) — on your `PATH`, or point to it in
  *Settings → Backend & network*. It's used for downloads and as a fallback when
  the built-in extractor can't get a stream.

Then:

```sh
# Clone your fork
git clone https://github.com/amitskr/RustTube.git
cd RustTube

# Build the release binary
cargo build --release
```

**macOS app bundle & DMG**:
```sh
# Bundle RustTube.app and build RustTube-<version>-macos.dmg:
./packaging/macos/bundle.sh release
```

The executable ends up at `target/release/rusttube` (or `target\release\rusttube.exe` on Windows).

To build the Windows installer, install [Inno Setup 6](https://jrsoftware.org/isinfo.php) and run:

```powershell
ISCC.exe /DAppVersion=1.4.0 installer\rusttube.iss
```

It lands in `dist\`. On Linux, install the packages listed in
[`.github/workflows/linux.yml`](.github/workflows/linux.yml) and run `cargo build --release`.

## Where things are stored

Settings, history and subscriptions go in:
- macOS: `~/Library/Application Support/RustTube/` (`rusttube.db` and `settings.json`)
- Windows: `%APPDATA%\RustTube\` (`rusttube.db` and `settings.json`)
- Linux: `~/.local/share/RustTube/` (`rusttube.db` and `settings.json`)

Settings (content filters, SponsorBlock choices and everything else) are kept in `settings.json` in the
same folder, so they survive updates and signing out. If the database is ever
damaged, it is rebuilt from what can still be read at the next start, and the
damaged file is kept beside it. Set `RUSTTUBE_DATA_DIR` (or `STREAMTUBE_DATA_DIR`) to keep everything
somewhere else. On Windows, a `portable.txt` next to `rusttube.exe` keeps it all
in a `Data` folder beside the app instead (`RUSTTUBE_DATA_DIR` / `STREAMTUBE_DATA_DIR` wins if both are set).
If you used the app previously as StreamTube or Ferrotube, your data is migrated
over automatically on first launch.

## Project layout

```
src/
  api/       Innertube client, stream extraction, sign-in, SponsorBlock/DeArrow/RYD
  player/    libmpv binding, playback controller, player UI, local stream proxy
  ui/        app shell, pages (home, watch, shorts, settings, ...), cards, PiP window
  i18n/      interface translations, one JSON file per language in locales/
  feed.rs    local subscription feed
  import.rs  Takeout / NewPipe / FreeTube / OPML import
  store.rs   SQLite storage
```

## Known issues

- YouTube sometimes answers with "Sign in to confirm you're not a bot". Signing in
  inside the app avoids it; otherwise updating yt-dlp usually fixes it.
- Supported across macOS (Apple Silicon & Intel), Windows 10/11 (x64), and Linux (x86_64).

## Contributing

Pull requests are welcome. See [CONTRIBUTING.md](CONTRIBUTING.md) for how to build,
what makes a PR easy to merge, and what won't be accepted.

## Credits

RustTube is a fork of [Stream-Tube-Desktop](https://github.com/Avaneesh-Inamdar/Stream-Tube-Desktop) and leans on a lot of other people's work:
[mpv](https://mpv.io), [yt-dlp](https://github.com/yt-dlp/yt-dlp),
[SponsorBlock](https://sponsor.ajay.app), [DeArrow](https://dearrow.ajay.app),
[Return YouTube Dislike](https://returnyoutubedislike.com),
[GPUI](https://www.gpui.rs), [FFmpeg](https://ffmpeg.org) and the annotation archive saved by
[Archive Team](https://wiki.archiveteam.org/index.php/YouTube/Annotations).

Thanks also to everyone who has sent fixes and features; each release's notes name
who did what, and the full list is on the [contributors page](https://github.com/Avaneesh-Inamdar/Stream-Tube-Desktop/graphs/contributors).

It's an independent project and isn't affiliated with or endorsed by YouTube or Google.

## License

[MIT](LICENSE)
