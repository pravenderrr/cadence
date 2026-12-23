# Cadence — Native Android Project Explorer & Source Downloader (Revised)

Cadence is a complete, ready-to-import native Android music streaming project built with Kotlin, Jetpack Compose, Material 3, Media3, NewPipeExtractor, LRCLIB synced lyrics, and Room Database, faithfully replicating the Apple Music UI/UX with an on-device behavioral recommendation engine. The live web preview stays intentionally minimal—an OLED-dark file tree, plain monospace code viewer with Copy, Dark/Light toggle, and one-click ZIP download—so full implementation depth goes into complete, un-truncated Kotlin/Compose source files.

## User Review & Critical Decisions

> [!IMPORTANT]
> **Confirmed Scope & Plan Revisions Applied**
> All Phase 1 choices and all 5 requested revisions are incorporated below:

- **Confirmed Decision 1 — Delivery Format**: Full native Kotlin/Compose project browsable in the web viewer and downloadable as `cadence-android.zip` ready to open directly in Android Studio.
- **Confirmed Decision 2 — Minimal Web Explorer (Revision 1)**: Removed the Architecture view, Setup Guide tab, and custom multi-language syntax tokenizer. The browser UI consists solely of a collapsible file tree with quick filter search, a plain monospace code pane with Copy and single-file save actions, an OLED Dark/Light toggle, and the **Download Project ZIP** button. Zero web audio playback.
- **Confirmed Decision 3 — Real Synced Lyrics Backend (Revision 2)**: Integrates the free, keyless **LRCLIB REST API** (`https://lrclib.net/api/get`) over OkHttp to fetch `syncedLyrics` (timestamped LRC) and `plainLyrics` with LRC timestamp parsing for active-line highlighting, auto-scroll, and graceful fallback when lyrics are unavailable or instrumental.
- **Confirmed Decision 4 — Coil 3 & ExoPlayer Shared OkHttp Stack (Revision 3)**: Explicitly includes `io.coil-kt.coil3:coil-network-okhttp` alongside `coil-compose` for remote album art loading, and configures ExoPlayer with `androidx.media3:media3-datasource-okhttp` (`OkHttpDataSource.Factory`) sharing the exact same `OkHttpClient` and browser `User-Agent` header as `OkHttpDownloader` to prevent instant YouTube HTTP 403 errors.
- **Confirmed Decision 5 — Android 14+ Foreground Service & Native Output Switcher (Revision 4)**: Declares `INTERNET`, `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_MEDIA_PLAYBACK`, and `POST_NOTIFICATIONS` in `AndroidManifest.xml` with `android:foregroundServiceType="mediaPlayback"` on the `MediaSessionService`, and wires the Audio Output Picker directly to Android's native system media output/volume panel via `AudioManager` / `MediaRouter` (with Android 11+ system output switcher intent fallback).
- **Confirmed Decision 6 — Manual DI & Complete Gradle Import (Revision 5)**: Uses lightweight manual dependency injection (`AppContainer` initialized once inside `CadenceApp` — zero Hilt boilerplate) and ships complete, version-matched root and module build configuration files (`settings.gradle.kts`, root `build.gradle.kts`, `app/build.gradle.kts`, `gradle.properties`, and `gradle/wrapper/gradle-wrapper.properties`) pinned to **AGP 8.7.3**, **Gradle 8.10.2**, **Kotlin 2.1.0**, **Compose Compiler plugin 2.1.0**, and **KSP 2.1.0-1.0.29**.
- **Confirmed Decision 7 — Theme Default & Brand**: **Cadence** (`com.cadence.music`), defaulting to True OLED Dark Mode (`#000000` / `#1C1C1E` / `#FF2D55`) with a working Light Mode toggle (`#FFFFFF` / `#F2F2F7` / `#FA243C`).

---

## 1. Overview & Core Concept

- **What It Does**: Provides a distraction-free web file browser and client-side ZIP bundler delivering the complete **Cadence** native Android studio project. Inside the archive sits a single-activity, single-module Kotlin + Jetpack Compose music streaming app combining Apple Music's visual craft, real NewPipeExtractor audio streaming, LRCLIB synced lyrics, Media3 background playback, and an on-device YouTube Music-style recommendation engine.
- **Target Audience**: Android developers and listeners seeking a clean, zero-backend native music client that opens directly in Android Studio and builds without missing glue code or Hilt overhead.
- **Key Value**: Every single line of networking, stream extraction, 403/410 recovery, LRC parsing, Room persistence, behavioral ranking, foreground media playback, and Compose UI is written completely with no placeholder TODOs.

---

## 2. User Experience & Visual Design

### Minimal Web Code Explorer (Live Preview)

- **Key User Flows**:
  1. **First Load**: Opens immediately into the OLED-dark split workspace with the module file tree on the left, the first core configuration file visible in a crisp plain monospace viewer on the right, and a single prominent **Download Project ZIP** action.
  2. **Navigate & Filter**: Expand/collapse Android source groups or type into the file filter box to locate any file by name or path; clear search in one click if no files match.
  3. **Read & Copy**: Click any file to inspect its complete, un-truncated monospace content with line numbers, copy the file to clipboard (`Copied` inline confirmation), or save that single file directly.
  4. **Toggle Theme**: Switch between OLED Dark Mode (default) and Light Mode inside the minimal toolbar; choice persists in `localStorage`.
  5. **Download Archive**: Click **Download Project ZIP** to bundle every file in its exact Android Studio directory layout into `cadence-android.zip` via `JSZip` entirely in the browser.

- **Visual Identity & Theme**:
  - *Aesthetic Direction*: Ultra-minimal, quiet developer file browser — zero marketing hero, zero extra tabs, zero fake telemetry tickers, zero decorative pulsing dots.
  - *Color Palette & Mood*:
    - **OLED Dark Mode (Default)**: Canvas `#000000`, sidebar/toolbar `#0C0C0E`, code surface `#111113`, hairline borders `rgba(255,255,255,0.08)`, primary text `#F5F5F7`, muted metadata `#8E8E93`, accent **Apple Music Crimson** `#FF2D55` (primary ZIP button and active selection highlight).
    - **Light Mode**: Canvas `#FFFFFF`, sidebar/toolbar `#F2F2F7`, code surface `#FAFAFC`, hairline borders `rgba(0,0,0,0.08)`, primary text `#111113`, muted metadata `#6E6E73`, accent **Apple Music Crimson** `#FA243C`.
    - Dual-theme CSS configured with Tailwind v4 `@custom-variant dark` and semantic light/dark utility pairs.
  - *Typography & Hierarchy*: **Plus Jakarta Sans** for UI chrome and file tree labels; **JetBrains Mono** with `tabular-nums` for line numbers, file sizes, and plain monospace code display. Unboxed metadata separated by typographic middots (`·`).
  - *Layout & Spatial Composition*: Clean 3-zone top bar (`Cadence` wordmark — compact file count/context text eliminated from brand lockup — `Dark/Light` toggle and `Download ZIP` primary button inside a tight single-row header or toolbar), collapsible 272px left file tree (responsive slide-over drawer on mobile), and full-height plain `<pre><code>` scrollable viewer.

### Native Android App UX (Inside the Exported Kotlin/Compose Project)

- **Design Tokens**: Apple Music Crimson (`#FA243C` Light / `#FF2D55` Dark), Pure White (`#FFFFFF`) & Grouped Gray (`#F2F2F7`) Light surfaces, True OLED Black (`#000000`) & Elevated Charcoal (`#1C1C1E`) Dark surfaces, SF-inspired type scale (34sp collapsing bold top titles, 22sp bold section headers, 16sp medium track titles, 14sp secondary subtitles), and frosted-glass translucent chrome (`RenderEffect` blur on Android 12+ with translucent scrim fallback below API 31).
- **5-Tab Bottom Navigation**:
  1. **Home**: Collapsing header, avatar pill, vertical editorial **Top Picks for You**, square **Recently Played** carousel, 4-row swipeable **Quick Picks** grid, **Listen Again**, **Forgotten Favorites**, **Stations for You**, and **Made for You** mixes.
  2. **New**: Featured hero banners, 3-row horizontal **Latest Songs**, numbered **Top Charts**, and color-coded **Browse by Mood & Genre** cards.
  3. **Radio**: Dynamically generated endless genre/artist radio stations built from NewPipe `relatedItems` graphs.
  4. **Library**: Classic crimson-icon menu rows (Playlists, Artists, Albums, Songs, Downloaded/Cached) with right chevrons, plus a 2-column **Recently Added** grid.
  5. **Search**: Rounded search field, live debounced NewPipe autocomplete suggestions, idle category browse tiles, and tabbed results (Top Results, Songs, Albums, Artists, Playlists) with instant play and 3-dot context menus.
- **Floating Mini-Player & Full-Screen Now Playing Sheet**:
  - Translucent rounded Mini-Player pinned above the bottom nav bar (Coil 3 artwork, marquee title, play/pause, next) expanding via spring animation into the full-screen sheet.
  - Full-screen Now Playing: real-time **Palette-extracted animated Mesh Gradient**, playback-responsive scaling album art with soft elevation, clickable artist navigation, Star (Favorite) and 3-dot More menu, minimal thickening scrubber with elapsed/`-mm:ss` remaining time and inline quality badge (`Opus 160k` / `AAC 256k`), haptic transport controls, volume slider wired to `AudioManager`, and bottom action row for **LRCLIB Synced Lyrics Overlay** (glowing active line, soft-blurred inactive lines, plain-text/unavailable/instrumental fallback), **Native Audio Output Picker** (launches system output switcher / `MediaRouter` panel), and **Up Next Queue** (Shuffle, Repeat Off/All/One, Autoplay Infinity toggle, drag-to-reorder list, and History tab).
- **Stability & Edge States**: Shimmer loading skeletons matching Apple Music layouts, graceful offline mode banner preserving Library/History/cached metadata with retry controls, and runtime `POST_NOTIFICATIONS` permission request on Android 13+.

---

## 3. Key Product Decisions & Trade-Offs

- **Decision 1 — Plain Monospace Viewer Over Custom Highlighter**:
  - *Chosen Approach*: Render source files cleanly in a crisp plain monospace viewer with line numbers and native copy/download controls.
  - *Why*: Eliminates unnecessary frontend parsing complexity and keeps generation focus squarely on complete, un-truncated Kotlin/Compose source files.
  - *Alternatives Considered*: Custom multi-language tokenizer / Monaco editor — adds bundle weight and diverts effort from the native Android codebase.

- **Decision 2 — Shared OkHttpClient Across NewPipe, ExoPlayer & LRCLIB**:
  - *Chosen Approach*: Expose a single configured `OkHttpClient` (consistent desktop browser `User-Agent`, timeouts, redirect handling, consent cookies) from `OkHttpDownloader` and inject it into `OkHttpDataSource.Factory` for ExoPlayer, `LyricsRepository` (LRCLIB), and Coil 3's `OkHttpNetworkFetcherFactory`.
  - *Why*: Matching HTTP headers and connection pooling directly prevents YouTube CDN HTTP 403 rejections during ExoPlayer playback and avoids duplicating network pools.
  - *Alternatives Considered*: Default `DefaultHttpDataSource` in ExoPlayer — frequently blocked with HTTP 403 because its headers diverge from NewPipe's extractor requests.

- **Decision 3 — Manual `AppContainer` DI (No Hilt)**:
  - *Chosen Approach*: Construct repositories, Room database, `NewPipeMusicRepository`, `LyricsRepository`, `RecommendationEngine`, and `PlayerController` lazily inside a single `AppContainer` owned by `CadenceApp`.
  - *Why*: Cuts annotation-processing overhead, eliminates Hilt/KSP version conflicts, and makes every object graph dependency immediately readable for developers importing the ZIP.
  - *Alternatives Considered*: Hilt — heavier Gradle/KSP setup and unnecessary boilerplate for a single-module app.

- **Decision 4 — Keyless LRCLIB Lyrics with Graceful Fallback**:
  - *Chosen Approach*: Call `GET https://lrclib.net/api/get` with URL-encoded `track_name`, `artist_name`, optional `album_name`, and `duration` (seconds), caching responses in memory (and Room cache if desired) and parsing `[mm:ss.xx]` LRC timestamps into sorted `LyricLine` models.
  - *Why*: Real synced lyrics with zero API keys, clean instrumental handling, and safe fallback to `plainLyrics` or an unobtrusive empty state when no match exists.

- **Decision 5 — Verified Aligned Gradle Toolchain**:
  - *Chosen Approach*: Pin **Gradle 8.10.2**, **AGP 8.7.3**, **Kotlin 2.1.0**, **Compose Compiler plugin 2.1.0**, **KSP 2.1.0-1.0.29**, **NewPipeExtractor `v0.27.1`** via JitPack, **`desugar_jdk_libs_nio`**, **Media3** (`media3-exoplayer`, `media3-session`, `media3-ui`, `media3-datasource-okhttp`), **Room 2.8.5**, **Compose BOM**, **Coil 3** (`coil-compose` + `coil-network-okhttp`), **Palette KTX**, and **OkHttp**.
  - *Why*: Avoids Gradle sync mismatches on Kotlin 2.x Compose Compiler and KSP tasks when opened fresh in Android Studio.

---

## 4. Technical Architecture & Data Strategy

### System Architecture Diagram

```
┌──────────────────────────────────────────────────────────────────────┐
│            Minimal Web Code Explorer (React + Vite + Tailwind)       │
│  ┌────────────────┐  ┌──────────────────────────┐  ┌──────────────┐  │
│  │ Collapsible    │  │ Plain Monospace Viewer   │  │ JSZip Client │  │
│  │ File Tree +    │─►│ Line Numbers · Copy      │  │ Bundler      │  │
│  │ Search Filter  │  │ Single-File Save · Theme │  │ cadence.zip  │  │
│  └────────────────┘  └──────────────────────────┘  └──────┬───────┘  │
│                                                           ▼          │
│                   Complete Native Android Source Tree                │
└───────────────────────────────────┬──────────────────────────────────┘
                                    ▼  Open in Android Studio
┌──────────────────────────────────────────────────────────────────────┐
│            Cadence Native Android App (Manual AppContainer DI)       │
│                                                                      │
│  ┌────────────────────────────────────────────────────────────────┐  │
│  │  ui.theme · ui.components · ui.screens (Compose + Material 3)  │  │
│  │  Home │ New │ Radio │ Library │ Search │ Mini/Now Playing      │  │
│  │  LRCLIB Lyrics Overlay │ Up Next Queue │ Artist Page │ Shimmer │  │
│  └───────────────────────────────┬────────────────────────────────┘  │
│                                  ▼  StateFlow / Intents              │
│  ┌────────────────────────────────────────────────────────────────┐  │
│  │  data.repository + config (AppConfig Constants & AppContainer) │  │
│  └──────┬────────────────┬───────────────────┬─────────────┬──────┘  │
│         ▼                ▼                   ▼             ▼         │
│  ┌─────────────┐  ┌─────────────┐  ┌──────────────────┐  ┌────────┐  │
│  │ NewPipe     │  │ LRCLIB      │  │ Recommender      │  │ Room   │  │
│  │ Engine      │  │ Lyrics Repo │  │ Scoring Engine   │  │ Local  │  │
│  │ Search/Info │  │ /api/get    │  │ Decay & Cooldown │  │ DB     │  │
│  │ Related     │  │ LRC Parser  │  │ Autoplay Queue   │  │ Tables │  │
│  └──────┬──────┘  └──────┬──────┘  └──────────────────┘  └────────┘  │
│         │   Shared       │                                           │
│         └─► OkHttpClient ◄─ Coil 3 (coil-network-okhttp)             │
│                  │                                                   │
│                  ▼  OkHttpDataSource.Factory                         │
│  ┌────────────────────────────────────────────────────────────────┐  │
│  │  player: CadencePlaybackService (MediaSessionService)          │  │
│  │  ExoPlayer │ FOREGROUND_SERVICE_MEDIA_PLAYBACK │ AudioFocus    │  │
│  │  Noisy Audio Pause │ BT/Headset Keys │ 403/410 Re-Extraction   │  │
│  │  System Media Output Switcher (AudioManager / MediaRouter)     │  │
│  └────────────────────────────────────────────────────────────────┘  │
└──────────────────────────────────────────────────────────────────────┘
```

### Data Model & State

- **Web Explorer State**:
  - Selected file ID, expanded group IDs, search filter text, appearance mode (`dark` OLED default / `light` persisted in `localStorage`), copy confirmation flag, and ZIP export busy state.

- **Native Android Data & Config Entities**:
  - **`AppConfig`**: Central constants for localization (`"IN"`, `"en"`), codec priority (`OPUS` / `M4A`), max bitrate cap, stream cache TTL, skip threshold (`30s`), completion threshold (`0.80`), recommendation weights, 3-hour cooldown window, pagination limits, and LRCLIB endpoint URL.
  - **`PlayHistoryEntity`**: `trackId`, `title`, `artist`, `artworkUrl`, `durationMs`, `listenedMs`, `completionRatio`, `wasSkippedEarly`, `timestamp`, `timeOfDayBucket`, `source`.
  - **`ArtistAffinityEntity`**: `artistName`, `affinityScore`, `playCount`, `skipCount`, `likeCount`, `lastPlayedAt`.
  - **`TrackStatsEntity`**: `trackId`, `title`, `artist`, `artworkUrl`, `durationMs`, `playCount`, `fullPlayCount`, `earlySkipCount`, `repeatCount`, `isFavorite`, `isDisliked`, `lastPlayedAt`.
  - **`CandidatePoolEntity`**: Passive `relatedItems` discoveries cached with `seedTrackId` and `discoveredAt`.
  - **`PlaylistEntity` & `PlaylistTrackCrossRef`**: Local playlists and Library "Recently Added" backing tables for full offline browsing.
  - **Lyrics Models**: `LyricLine(timeMs, text)` and `LyricsResult` (`Synced`, `Plain`, `Instrumental`, `Unavailable`).

### Behavioral Recommendation Scoring

- **Signal Updates** on track completion, skip, repeat, like, or dislike:
  - Full listen (`completionRatio >= 0.80`): `+3.0` track score, `+2.0` artist affinity.
  - Repeat play within 24h: `+4.0` boost.
  - Favorite (Star): `+8.0` boost.
  - Early skip (`< 30s`): `-3.5` track penalty, `-1.0` artist affinity.
  - Dislike: hard exclusion filter across all recommendations and Autoplay.
- **Weighted Formula**:
  `Score = (ArtistAffinity * 0.35) + (CompletionRateScore * 0.25) + (TimeOfDayContextBoost * 0.15) + (RecencyDecay * 0.15) + (NoveltyDiscoveryBoost * 0.10)`
  with exponential time decay and a 3-hour repeat cooldown feeding **Quick Picks & Top Picks**, **Listen Again** (14-day window), **Forgotten Favorites** (30+ days unplayed), and **Autoplay Infinity Queue** (from `relatedItems` of the last 2–3 well-received tracks).

### Interactive Component & State Mapping (Web Explorer)

- **Header (`Download ZIP` button)** -> Packages every build file, manifest, ProGuard file, resource XML, and Kotlin source file into `cadence-android.zip` via `JSZip` and initiates browser download.
- **Header (`Dark/Light` toggle)** -> Toggles `.dark` on `document.documentElement` and persists preference in `localStorage`.
- **File Tree Search Input** -> Filters package groups and files live by path or name with an inline clear control and empty-state reset button.
- **Collapsible Package Tree** -> Expands/collapses logical project groups (Gradle & Build, Manifest & Resources, Config & App, Data Layer, NewPipe & Lyrics, Recommender, Media3 Player, Theme & Components, Screens); clicking any file opens it in the right monospace pane and dismisses the mobile drawer.
- **Viewer Action Bar (`Copy` & `Save`)** -> Copies exact raw file contents to clipboard with brief `"Copied"` feedback; saves the individual file locally with its native filename.
