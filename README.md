# Cadence

Native Android music streaming and offline playback app built with Kotlin, Jetpack Compose, Material 3, Media3, and NewPipeExtractor. Designed with an Apple Music-inspired dark OLED aesthetic, dynamic artwork palettes, steady 60/120Hz motion, and zero clutter.

---

## Features

### Playback & Streaming
- **Live Streaming via NewPipeExtractor (`v0.27.1`)** — Opus streaming by default (`MAX_OPUS`) with configurable streaming quality (`MAX / OPUS`, `HIGH / AAC`, `DATA SAVER`) and automatic HTTP 403/410 stream re-extraction.
- **Media3 ExoPlayer & Background Service (`1.6.1`)** — Full lock-screen and notification controls (Play/Pause, Previous, Next, Favorite), offline-first scheme-aware DataSource routing (`content://`, `file://`, and `http`/`https` LRU stream cache), and Binder-safe embedded notification artwork. Normal backgrounding (Home, app switching, screen lock, rotation) keeps playing seamlessly; swiping Cadence from Recents runs an idempotent `onTaskRemoved()` teardown that flushes the listening session and a DataStore resume snapshot, stops/clears `ExoPlayer`, removes the notification immediately, and restores the last song **paused at its saved position** on reopen (re-extracting expired stream URLs on Play).
- **5-Track Preloading & Race-Safe Algorithmic Radio** — Tapping any individual song in **Search**, **Home**, or **New** immediately starts that track alone in `GENERAL_FEED`, cancels any in-flight radio job with a monotonic `radioSessionToken` guard, clears stale Up Next items (showing a subtle loading state in Up Next), fetches NewPipe `relatedItems` on `Dispatchers.IO`, filters via `MusicContentFilter`, ranks the top 12–15 tracks with `RecommendationEngine`, and preloads the next 5 songs. Shelf **Play All** buttons continue playing full shelves in order.
- **Strict Scoped Playback** — Playing an Album or Playlist stays strictly within that collection (`Album Only` / `Playlist Only` indicator in Up Next; Autoplay is disabled while scoped).
- **Content Source Control** — Switch between **Official Music Only** *(default)* and **Music & Videos** under **Settings → Playback & Content**:
  - *Official Music Only* uses `music_songs`, `music_albums`, `music_artists`, and `music_playlists` endpoints, filters out music videos/teasers/trailers/interviews/podcasts/long clips (> 10 min in Autoplay/Radio), and silently falls back to `music_songs` studio audio queries when Autoplay encounters video-style items.
  - *Music & Videos* enables video browsing with a dedicated **Videos** chip alongside Songs, Albums, Artists, and Playlists in Search.
  - Changing the setting immediately invalidates cached discovery/mix feeds and refreshes Home, New, Radio, and any active Search query.
- **Audio Controls** — Optional Crossfade (`0s / 2s / 4s / 6s`, off by default), Volume Normalization (`LoudnessEnhancer`, off by default), Skip Silence, Sleep Timer (countdown or End of Track), and system audio output picker.

### Now Playing, Lyrics & Queue
- **Full-Screen Now Playing Sheet** — Dynamic Palette-extracted gradient mesh with low-res (`128×128`) background-only blurred artwork, drag-down-to-dismiss gesture, and a balanced 5-button transport row:
  `[Shuffle]  [Previous]  [Play / Pause]  [Next]  [Repeat]`
  Active Shuffle and Repeat (All / One) states highlight with Apple Music Crimson tinted pills and icons.
- **Synced Lyrics (LRCLIB)** — Keyless timestamped and plain lyrics with viewport-centered auto-scroll, leading-edge scale focus, tap-to-seek, and local Room caching.
- **Unified Up Next Queue** — Single continuous session queue (no separate tabs) displaying dimmed previously played tracks, a Crimson-highlighted currently playing track with animated `LiveEqualizerBars`, and full-brightness reorderable upcoming items (clamped to upcoming tracks) paired with the Autoplay / `Playlist Only` / `Album Only` scope chip and smart auto-scroll that yields to manual browsing.
- **Isolated Draw-Phase Scrubber (`PlaybackScrubber`)** — High-frequency playback position ticks live in a dedicated `playbackProgress: StateFlow<PlaybackProgress>` separate from the main `PlaybackUiState`, collected strictly inside `PlaybackScrubber`, the synced Lyrics view, and the `MiniPlayer` progress rail. Uses an explicit `isScrubbing` lock during taps/drags, clamps seek targets strictly `500 ms` shy of track end using single-argument `seekTo(clampedMs)` (preventing premature `STATE_ENDED` random-shuffle skips), separates timestamps safely above the Shuffle touch target (tapping time labels toggles remaining/total display), recovers seek-triggered stream errors on the **same** track at the requested position, and gates frame interpolation strictly on playing/ready/not-scrubbing/resumed state.
- **Floating Mini-Player** — Low-res blurred album-art backdrop beneath a crisp translucent scrim, isolated draw-phase progress rail, and swipe-up-to-expand gesture.

### Discovery, Search & Library
- **Home, New, Radio & Search** — Clean single-line Apple Music-style headers (`Top Picks`, `Recently Played`, `Quick Picks`, `Listen Again`, `Forgotten Favorites`, `Mixes`, `Stations`, `Latest Songs`, `Moods & Genres`, `Top Charts`) with zero repetitive eyebrow/subtitle filler lines.
- **Strict Home Video Filtering (`TrackContentFilter`)** — One centralized classifier reused across Home fetching, `RD<id>`/`RDAMVM<id>` radio mixes, recommendation ranking, history hydration, and stale cache reads. Uses optional InnerTube `musicVideoType` checks (`ATV` vs `OMV`/`UGC`), `MUSIC_SONGS` search enforcement (never falling back to `VIDEOS`), word-safe lookaround regex (`(?<!\w)` / `(?!\w)`) for markers like `(MV)`, `[MV]`, and `M/V` without harming clean audio titles, explicit thumbnail aspect-ratio checks (`>= 1.4f` only when dimensions exist), a one-time DataStore-gated `candidate_pool` prune, and at most 1 `MUSIC_SONGS` retry before hiding sparse/empty Home rails. Previously played videos stay intact in History and recommendation stats.
- **Root-Only Tab Reselect & Preserved Scroll** — `Home`, `New`, and `Search` hoist their `LazyListState` at the root host so switching tabs preserves scroll position. Re-tapping `Home` or `New` pops nested overlays first (without scrolling) and, when already at root, smoothly scrolls to the top using a consumed one-shot reselect event so re-entering a tab never replays a stale tick.
- **Search Pagination, Tab Reset & Frosted ↑ Button** — Smooth auto-loading continuation pagination on scroll via NewPipe `SearchInfo.getMoreItems`, conditional **Videos** tab in Music & Videos mode, re-tapping the Search tab clears query/results/focus and scrolls to top, and a floating frosted-glass **Scroll to Top (↑)** button appears monotonically across Search browse and result lists (`maxOf(chromeBottomPadding, imeBottomPadding) + 14.dp`) without clearing queries or filters.
- **Library & Grid ↔ List Toggle** — Liked Songs, deduplicated History (atomic `upsertLatestHistory` keeping strictly the single latest entry per song with zero schema changes and startup duplicate cleanup while preserving full `TrackStatsEntity`/`ArtistAffinityEntity` recommendation counts, plus selective **Clear History**), Saved Artists & Albums, Custom Local Playlists (with pin, rename, wall theme, sort & reorder), **Downloads** (with live speed, MB progress, and ETA on active rows), and a top-right **Settings** gear button. Playlists, Albums, Artists, and Downloaded Collections default to a **2-column Grid view** with a persistent top-right **Grid ↔ List** toggle (`CollectionViewMode` in DataStore) and smooth `AnimatedContent` transitions.
- **Single First-Song Playlist Covers & High-Res Artwork** — Replaces all 2×2 playlist collages with `SinglePlaylistCover` (explicit cover or first song's artwork, local file preferred offline). `ArtworkUrlResolver` + `CadenceArtworkImage` pick the largest NewPipe image, upgrade Google/YouTube CDN URLs (`1080×1080` squares/avatars, `1440×600` banners with `fcrop64=` safe-area preservation), and automatically advance through Coil `onError` fallbacks (`hq720.jpg` → `sddefault.jpg` → original). Artist detail headers show the wide channel banner with a crisp portrait fallback.
- **Tab Pop-to-Root** — Tapping any bottom tab (including Radio) cleanly pops nested overlays back to that tab's root view.

### Offline Downloads & Storage
- **Audio-Tuned Parallel Byte-Range Download Engine** — Dedicated download `OkHttpClient` (larger connection pool/dispatcher, `Accept-Encoding: identity`, isolated from ExoPlayer streaming) powering `ParallelRangeDownloader` (`1 MB` HTTP `206` byte-range chunks, up to `4` workers per track and `8` global chunk slots, `Content-Range` + short-read verification, stall detection, transient retries, and identity-checked `403` URL re-extraction before resuming). Pipelined URL extraction and out-of-semaphore artwork/lyrics fetches run with `3` concurrent tracks, `~2×` pre-allocation storage checks, pre-copy local MP4 tagging, `256 KB` sequential final copies with exact byte-size verification, throttled UI/Room progress, finite-timeout `WakeLock` + API-appropriate `WifiLock`, API 35+ foreground service `onTimeout`, Recents-swipe pausing (`DownloadStatus.PAUSED`, zero schema change, honest `progress = 0` with staging cleanup, cold-start-only orphan sweep, and per-row/bulk **Resume** controls), and live speed (`MB/s` / `KB/s`), downloaded/total MB, and ETA in both notifications and the Downloads list.
- **Default M4A/AAC Downloads** — Downloads default to `HIGH / AAC` (`.m4a`) with visible file extensions on both app-private storage and custom SAF folders, independent of Opus streaming quality.
- **Custom Download Location (SAF)** — Pick any folder via `OpenDocumentTree` with persistable read/write permissions. Existing downloads keep playing from their saved URIs/paths after changing or resetting folders; old URI permissions are retained until no `DownloadEntity` rows reference them.
- **Playlist & Album Subfolders** — Singles save in the root folder; playlist and album tracks save into sanitized named subfolders, with automatic empty-subfolder cleanup on deletion.
- **Pure-Kotlin MP4 Metadata Tagging & Artwork Caching** — Embeds ISO-compliant `meta` FullBox (`hdlr` + `ilst`: title, artist, album, and JPEG `covr` type `13`) into progressive and fragmented YouTube DASH `.m4a` files inside local `cacheDir` staging before final copy, with a strict `runCatching` fallback. Caches local JPEGs at `filesDir/offline_artwork/` and supplies downscaled (`<= 256 KB`) `MediaMetadata.setArtworkData` bytes for Android 13+ offline notifications.
- **Organize Existing Downloads** — One-tap non-destructive migration in Settings with live progress bar that moves older downloads into the current folder/subfolder structure and backfills missing local artwork and MP4 tags when online.

### Motion & Performance (60/120Hz)
- **Zero Frame-by-Frame Recomposition** — Press-scale (`applePressScale`), favorite bursts, artwork play/pause scaling, `PlaybackScrubber` progress/buffered track & thumb, drag-to-dismiss, and sticky header fades use `Animatable` / isolated `StateFlow` / state lambdas read strictly in `graphicsLayer { }`, `offset { }`, or `Canvas { }`.
- **Descender-Safe Typography & Card Layout** — All `CadenceTypography` styles enforce `PlatformTextStyle(includeFontPadding = true)` with generous `lineHeight` (`>= fontSize + 4.sp`). Collection cards keep rounded clipping strictly on artwork containers, wrap height naturally with `maxLines = 2` titles and bottom breathing room, and list rows enforce `heightIn(min = 64.dp)`.
- **Cached GPU Rendering** — Backdrop `RenderEffect` blur is applied strictly to dedicated `128×128` background artwork layers (never foreground chrome text/icons). The breathing mesh gradient, artwork glow, and shimmer placeholders use `drawWithCache` to avoid per-frame `Brush` allocations.
- **Lifecycle-Aware Animations** — Infinite transitions (mesh drift, live equalizer bars, shimmer) and `PlaybackScrubber` frame interpolation pause automatically when closed, paused, buffering, extracting, dragging, or backgrounded.

---

## Tech Stack

| Layer | Technology |
| --- | --- |
| Language & UI | Kotlin `2.4.21`, Jetpack Compose (BOM `2026.06.01`), Material 3 |
| Build & SDK | AGP `9.1.1`, KSP `2.3.14`, `minSdk 24`, `compileSdk / targetSdk 37`, Java 17 + Core Library Desugaring |
| Streaming & Playback | `NewPipeExtractor v0.27.1`, Media3 (`exoplayer`, `session`, `datasource-okhttp`) `1.6.1` |
| Networking & Imaging | OkHttp `4.10.0`, Coil 3 (`3.1.0`), AndroidX Palette (`1.0.0`) |
| Persistence & Storage | Room `2.7.0` (schema v5), DataStore Preferences `1.1.7`, DocumentFile `1.0.1` |
| Lyrics | LRCLIB (`https://lrclib.net/api/get`, keyless) |

---

## Project Structure (Key Modules)

- `com.cadence.music.config.AppConfig` — Tunable limits, cache caps, quality presets, and content-filtering keyword lists.
- `com.cadence.music.data.local` — Room database (`CadenceDao`), entities, and `PreferencesManager` (DataStore).
- `com.cadence.music.data.network` — `NewPipeMusicRepository`, `OkHttpDownloader`, and `LyricsRepository`.
- `com.cadence.music.data.download` — `OfflineDownloadManager` (staging, SAF/app subfolders, tagging, migration).
- `com.cadence.music.data.recommender` — Behavioral `RecommendationEngine` (recency decay, completion rate, cooldown).
- `com.cadence.music.player` — `CadencePlaybackService`, `PlayerController` (with isolated `playbackProgress: StateFlow<PlaybackProgress>`), `QueuePreloader`, `PlaybackActionBridge`.
- `com.cadence.music.util` — `ArtworkUrlResolver`, `ArtworkUrlHelper`, `MusicContentFilter`, `Mp4MetadataWriter`, `LocalAudioStorage`, `AudioFormatHelper`, `PaletteCache`, `NetworkMonitor`.
- `com.cadence.music.ui` — Theme & `MotionTokens`, reusable components (`CadenceArtworkImage`, `SinglePlaylistCover`, `PlaybackScrubber`, `MiniPlayer`, `NowPlayingSheet`, `LyricsOverlay`, `QueueOverlay`), screens (`HomeScreen`, `NewScreen`, `RadioScreen`, `LibraryScreen`, `SearchScreen`, `DetailAndSettingsSheets`), and `MainViewModel`.
- `com.example.MainActivity` — Edge-to-edge host, translucent bottom bar, tab switching, and overlay routing.

---

### Reliability & Performance Hardening
- **Bounded Caches & Host-Scoped Cookies** — Quality-scoped LRU stream cache (`StreamCacheKey`), bounded mix/cursor caches, bounded LRU lyrics memory cache with HTTP `404`/blank negative caching (never caching `429`, `5xx`, or offline errors) cleared cleanly via Settings, and cookie injection scoped strictly to YouTube/GoogleVideo hosts with `CONSENT`/`SOCS` preservation.
- **Race-Safe Lifecycle & Startup** — Async bounded cold-start restore of `contentSourceMode` and tab refresh states before initial Home/New loads, cancellation-safe search pagination cursors, atomic `ActiveNetworkTracker` handoff handling, repeat-boost gating on prior non-skip plays, and `Locale.ROOT` formatting for time/count labels.
- **Memory, Battery & Recomposition** — Progress ticker parks while paused (with immediate syncs on pause, seek, and opening Now Playing), `LoudnessEnhancer` state caching, lazy scheme-aware `DataSource` with off-main-thread `SimpleCache` warmup, disk-only queue artwork preloading (`BlackholeDecoder`), safe owned-only `Bitmap.recycle()` in `PaletteCache`, batched `getDownloadsByIds` lookups, leaf-scoped high-frequency UI collectors, and narrowed ProGuard keeps.

---

## APK Download

Download the latest built APK directly from the repository's **[GitHub Releases](../../releases/latest)** page.

To publish a new APK release automatically via GitHub Actions (`.github/workflows/android-ci.yml`):
- Push a version tag: `git tag v1.0.0 && git push origin v1.0.0`, **or**
- Open the **Actions** tab → **Android CI & Release** → **Run workflow** (uses `v1.0.0` by default).

---

## Building & Testing

Open the project in Android Studio or run from the command line:

```bash
# Build debug APK
./gradlew :app:assembleDebug

# Run JVM & Robolectric unit tests (24 tests)
./gradlew :app:testDebugUnitTest
```

On pushes and pull requests to `main`, GitHub Actions runs unit tests and uploads the debug APK as a workflow artifact.

> **Note:** No API keys are required for core streaming or lyrics playback. Release signing configs are managed via environment variables (`KEYSTORE_PATH`, `STORE_PASSWORD`, `KEY_PASSWORD`).

