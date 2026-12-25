# Cadence

Native Android music streaming and offline playback app built with Kotlin, Jetpack Compose, Material 3, Media3, and NewPipeExtractor. Designed with an Apple Music-inspired OLED dark & crisp light aesthetic, dynamic artwork palettes, steady 60/120Hz motion, and zero clutter.

For deep subsystem internals, entity schemas, DataStore keys, ASCII data-flow diagrams, and AI Studio build constraints, see **[docs/ARCHITECTURE.md](docs/ARCHITECTURE.md)**.

---

## Features

### Playback & Streaming
- **Live Streaming via NewPipeExtractor (`v0.27.1`)** — Opus streaming by default (`MAX_OPUS`) with configurable streaming quality (`MAX / OPUS`, `HIGH / AAC`, `DATA SAVER`) and automatic HTTP 403/410 stream re-extraction.
- **Media3 ExoPlayer & Background Service (`1.6.1`)** — Full lock-screen and notification controls (Play/Pause, Previous, Next, Favorite), offline-first scheme-aware DataSource routing (`content://`, `file://`, and `http`/`https` LRU stream cache), and Binder-safe embedded notification artwork. Normal backgrounding keeps playing seamlessly; swiping Cadence from Recents runs an idempotent, `shutdownLock`-synchronized `onTaskRemoved()` teardown that flushes the listening session and a DataStore resume snapshot, stops/clears `ExoPlayer`, removes the notification immediately, and restores the last song **paused at its saved position** on reopen.
- **5-Track Preloading & Race-Safe Algorithmic Radio** — Tapping any individual song in **Search**, **Home**, or **New** immediately starts that track in `GENERAL_FEED`, cancels any in-flight radio job with a monotonic `radioSessionToken` guard, clears stale Up Next items, fetches NewPipe `relatedItems` on `Dispatchers.IO`, filters via `MusicContentFilter`, ranks the top tracks with `RecommendationEngine`, and preloads the next 5 songs. Shelf **Play All** buttons play full shelves in order.
- **Strict Scoped Playback** — Playing an Album or Playlist stays strictly within that collection (`Album Only` / `Playlist Only` indicator in Up Next; Autoplay disabled while scoped).
- **Content Source Control** — Switch between **Official Music Only** *(default)* and **Music & Videos** under **Settings → Playback & Content**. Changes immediately invalidate cached discovery/mix feeds and refresh Home, New, Radio, and any active Search query.
- **Audio Controls** — Optional Crossfade (`0s / 2s / 4s / 6s`, off by default), Volume Normalization (`LoudnessEnhancer`, off by default), Skip Silence, Sleep Timer (countdown or End of Track), and system audio output picker.

### Now Playing, Lyrics, Queue & Overlays
- **Full-Screen Now Playing Sheet** — Dynamic Palette-extracted gradient mesh with low-res (`128×128`) background-only blurred artwork, density-scaled drag-down-to-dismiss gesture (reset cleanly on re-entry/disposal), and a balanced 5-button transport row (`[Shuffle] [Previous] [Play/Pause] [Next] [Repeat]`) with compact **`6.dp` above / `12.dp` below** spacing centered between the seek bar and volume slider.
- **Overlay Touch-Through Protection & Root Snackbar Layering** — Active overlays guard background taps with non-semantic `pointerInput(Unit) { detectTapGestures {} }` blockers plus `ExitInputBlocker` on exiting transitions so taps never bleed through while scrolling, pull-to-refresh, scrubber drags, and swipe-to-dismiss remain smooth. The global `SnackbarHost` sits at the root above `NowPlayingSheet` with dynamic bottom padding so Undo snackbars are always visible.
- **Synced Lyrics (LRCLIB)** — Keyless timestamped and plain lyrics with viewport-centered auto-scroll (using `interactionSource.collectIsDraggedAsState()` so programmatic scrolling never triggers the 4s manual pause loop), RTL-aware leading-edge scale focus, tap-to-seek, and local Room caching.
- **Unified Up Next Queue** — Single continuous session queue displaying dimmed previously played tracks, a highlighted currently playing track with animated `LiveEqualizerBars`, and drag-reorderable upcoming items using live `boundsInRoot` drag-handle hit-testing.
- **Isolated Draw-Phase Scrubber (`PlaybackScrubber`)** — High-frequency position ticks live in a dedicated `playbackProgress: StateFlow<PlaybackProgress>` separate from `PlaybackUiState`, collected strictly inside `PlaybackScrubber`, synced Lyrics, and the `MiniPlayer` progress rail. Uses an explicit `isScrubbing` lock, clamps seek targets strictly `500 ms` shy of track end, keeps `showRemainingTime` hoisted outside `key(trackId)`, and expands timer touch targets to `48.dp`.
- **Floating Mini-Player** — Low-res blurred album-art backdrop beneath a translucent scrim, isolated draw-phase progress rail, and swipe-up-to-expand gesture.

### YouTube / YouTube Music Share-Sheet & Deep-Link Importer
- **Share Sheet & Scoped Deep Links** — Supports `ACTION_SEND` (`text/plain`) and scoped `ACTION_VIEW` intent filters in `AndroidManifest.xml`:
  - Short links: `youtu.be` restricted with `android:pathPattern="/..*"` so bare `https://youtu.be/` does not match as a video link while `https://youtu.be/<id>` does.
  - Full links: `music.youtube.com`, `www.youtube.com`, `youtube.com`, and `m.youtube.com` restricted to explicit prefixes (`/watch`, `/shorts/`, `/live/`, `/embed/`, `/playlist`, `/channel/`, `/@`, `/c/`, `/user/`).
- **Strict Parsing (`YouTubeLinkParser`)** — Handles `/watch/`, `/live/`, `/embed/`, `/shorts/`, `youtu.be`, playlists, and channel handles; strips trailing punctuation and smart quotes (`:`, `”`, `’`, `>`); URL-decodes query parameters (keeping the first non-blank value per key); and rejects non-YouTube hosts without throwing.
- **Compact Action Sheet (`SharedTrackActionSheet`)** — Opening a shared track opens a compact modal sheet (`Loading` → `Ready`) with Play Now, Play Next, and Add to Queue/Playlist actions, avoiding surprise playback hijack. Shared playlists use deterministic `shared_<playlistId>` IDs across `MainViewModel` and `NewPipeMusicRepository`.
- **Duplicate-Intent Handling** — `onNewIntent` passes `allowDuplicate = true` (vs `false` on `onCreate`), and `dismissSharedLinkSheet()` resets `lastHandledIntentSignature` so re-opening the same link after dismissing works reliably.

### Discovery, Search, Library & Playlist Tools
- **Playlist Organize Mode (Multi-Select)** — Enter via the **Organize** chip or by long-pressing any track row (with haptic feedback) inside any playlist, album, or offline collection. Includes a dedicated top **Selection Bar** with Close, live count, and filter-aware **Select All / Deselect All** (keeping the inline search filter usable), circular accent checkmark indicators with `onPrimary` contrast and `10%` row tint, `BackHandler` exit priority, and a floating bottom **Bulk Action Bar** above MiniPlayer/nav insets with non-semantic tap blocking:
  - **Add / Move to Playlist (`BulkAddToPlaylistSheet`)** — Multi-select picker with single first-song covers, track counts, inline **+ New Playlist** creation, disabled `"Current"` badge on the source local playlist, and a **"Move (remove from current playlist)"** toggle (local playlists only).
  - **Bulk Remove + Undo** — Local playlists support immediate bulk removal (including all songs) with root `SnackbarHost` **Undo**; remote playlists, albums, and offline collections hide **Remove** and allow cherry-picking into local playlists.
  - **Atomic Chunked Transactions (`PlaylistBulkOrganize`)** — Runs on `Dispatchers.IO` inside `database.withTransaction`, deduplicates against existing tracks with sequential `position` values, chunks deletes in batches of `500` IDs to stay under SQLite's bind-parameter limit, and restores snapshotted rows safely on Undo.
- **In-Playlist Search Filter & One-Tap Remove Duplicates (`PlaylistCleaner`)** — Local playlists include an inline search filter and a one-tap duplicate cleaner that detects both exact track-ID duplicates and normalized title/artist re-uploads (stripping ` - Topic` and noisy tags like `(Official Audio)` or `(Remastered 2021)`). `computeKeptTrackIds` + `computeSafeDuplicateIdsToRemove` ensure the first occurrence is never deleted even on exact-ID matches, and deletions show a root `SnackbarHost` Undo action backed by a safe existence-checked `withTransaction` restore.
- **Home, New, Radio & Search** — Single-line headers with strict Home video filtering (`TrackContentFilter`), root-hoisted `LazyListState` tabs for preserved scroll, root-only tab reselect scroll-to-top, Search continuation pagination, conditional **Videos** chip in Music & Videos mode, and a floating frosted-glass **Scroll to Top (↑)** button.
- **Library & Grid ↔ List Toggle** — Liked Songs, atomic deduplicated History (`upsertLatestHistory`), Saved Artists & Albums, Custom Local Playlists (pin, rename, wall theme, sort & reorder), **Downloads** (with live speed, MB progress, and ETA), and **Settings**. Remote non-album playlists show a clear full-width **Save Copy to Library** action instead of **Save Album**.
- **Single First-Song Covers & High-Res Artwork** — `SinglePlaylistCover` + `ArtworkUrlResolver` upgrade square/avatar CDN URLs to `1080×1080` and banners to `1440×600`, with Coil `onError` fallbacks.

### Dynamic Accent Theme Selector
- **Three Accent Modes (`AccentThemeMode`)** under **Settings → Appearance**:
  - **Crimson** *(default)* — Classic Cadence accent (`#FF2D55` dark / `#FA243C` light).
  - **Material You** — Follows Android 12+ (`API 31+`) dynamic system palette; remains visible as disabled with an `Android 12+` note on Android 11 and older.
  - **Track Adaptive** — Extracts an accent seed from the currently playing artwork via `PaletteCache`.
- **WCAG AA Contrast & Zero Animation Storms** — `CadenceTheme` snaps accent updates directly (no root-level `animateColorAsState` recomposition storms), clamps `accentText` to `>= 4.5:1` via `clampAccentForContrast`, and picks whichever of `#FFFFFF` or `#111113` yields `>= 4.5:1` (or the higher contrast ratio) via `pickOnAccentColor` across **all** modes including Crimson. Filled accent chips, buttons, and checkboxes consume `MaterialTheme.colorScheme.onPrimary` instead of hardcoded white.

### Offline Downloads & Storage
- **Audio-Tuned Parallel Byte-Range Engine** — Isolated download `OkHttpClient` (larger connection pool/dispatcher, `Accept-Encoding: identity`, static `CONSENT`/`SOCS` cookies attached strictly on YouTube hosts) powering `ParallelRangeDownloader` (`1 MB` HTTP `206` byte-range chunks, up to `4` workers/track and `8` global chunk slots, `3` concurrent tracks, `Content-Range` + short-read checks, stall detection, transient retries, and identity-checked `403` URL re-extraction).
- **Default M4A/AAC Downloads & SAF Subfolders** — Defaults to `HIGH / AAC` (`.m4a`) with custom `OpenDocumentTree` folder selection, named playlist/album subfolders, empty-subfolder cleanup, and safe permission retention.
- **Pure-Kotlin MP4 Metadata Tagging & Artwork Caching** — `Mp4MetadataWriter` writes ISO-compliant `meta` FullBox (`hdlr` + `ilst`: title, artist, album, and JPEG `covr` type `13`) for progressive and fragmented YouTube DASH `.m4a` files inside `cacheDir` staging before sequential `256 KB` final copies.
- **Lifecycle-Safe Foreground Service** — `CadenceDownloadService` runs as `dataSync` with finite 25-minute `WakeLock` + `WifiLock`, API 35+ `onTimeout` handling, Recents-swipe pausing (`DownloadStatus.PAUSED`), cold-start orphan sweep, and live speed/ETA notifications.

### Motion & Performance (60/120Hz)
- Draw-phase-only `Animatable` / state-lambda reads (`graphicsLayer { }`, `offset { }`, `Canvas { }`), `drawWithCache` cached gradients/shimmers, `128×128` background-only `RenderEffect` blur, descender-safe `PlatformTextStyle(includeFontPadding = true)`, lifecycle-paused infinite animations, bounded LRU stream/lyrics/palette caches, and narrowed ProGuard keeps.

---

## Tech Stack & Versions

All versions verified directly from `gradle/libs.versions.toml`, `app/build.gradle.kts`, and `settings.gradle.kts`:

| Layer | Technology | Version |
| --- | --- | --- |
| Language & Compiler | Kotlin (`plugin.compose`) | `2.4.21` |
| Build System & SDK | AGP / KSP / `minSdk` / `compileSdk` / `targetSdk` | `9.1.1` / `2.3.14` / `24` / `37` / `37` |
| JVM Compatibility | Java `17` + Core Library Desugaring (`desugar_jdk_libs_nio`) | `17` / `2.1.5` |
| UI Framework | Jetpack Compose BOM + Material 3 | `2026.06.01` |
| Streaming Extractor | `NewPipeExtractor` (via JitPack `https://jitpack.io`) | `v0.27.1` |
| Playback & Session | Media3 (`exoplayer`, `session`, `datasource-okhttp`) | `1.6.1` |
| Networking | OkHttp | `4.10.0` |
| Imaging & Palette | Coil 3 (`coil-compose`, `coil-network-okhttp`) / AndroidX Palette | `3.1.0` / `1.0.0` |
| Database & Preferences | Room (schema **v5**) / DataStore Preferences | `2.7.0` / `1.1.7` |
| Storage Access | AndroidX DocumentFile | `1.0.1` |
| Env / Secrets Plugin | `secrets-gradle-plugin` (reads `.env`, fallback `.env.example`) | `2.0.1` |
| Synced Lyrics Backend | LRCLIB (`https://lrclib.net/api/get`, keyless) | — |
| Testing | JUnit 4 / Coroutines Test / Robolectric | `4.13.2` / `1.10.2` / `4.16.1` |

---

## Build & Reconstruct from Scratch

### 1. Prerequisites
- **JDK 17** (Eclipse Temurin or JetBrains Runtime) — compiles Java 17 bytecode. *(GitHub Actions uses Temurin JDK 21 to run Gradle while targeting Java 17.)*
- **Android SDK Platform 37** + **Build-Tools** (via Android Studio or `sdkmanager`). Set `ANDROID_HOME` (or `ANDROID_SDK_ROOT`) in your shell environment.
- **Git**

### 2. Clone & Environment Setup
No API keys are required for streaming, lyrics, or downloads. The `secrets-gradle-plugin` reads `.env` and automatically falls back to `.env.example`, so fresh clones build without creating any secrets file.

```bash
git clone <repository-url>
cd Cadence
```

### 3. Debug Keystore Setup (Required for Fresh Clones)
`app/build.gradle.kts` configures the `debugConfig` signing config to read **`${rootDir}/debug.keystore`** (`storePassword = "android"`, `keyAlias = "androiddebugkey"`, `keyPassword = "android"`). Generate it once at the repository root before running `:app:assembleDebug`:

**macOS / Linux (Bash):**
```bash
keytool -genkeypair -keystore debug.keystore -storepass android -alias androiddebugkey -keypass android -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=Android Debug,O=Android,C=US" -noprompt
```

**Windows (PowerShell):**
```powershell
keytool -genkeypair -keystore debug.keystore -storepass android -alias androiddebugkey -keypass android -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=Android Debug,O=Android,C=US" -noprompt
```

> **Note:** On macOS/Linux, ensure the Gradle wrapper is executable once: `chmod +x gradlew`.

### 4. Build, Test & Sideload Commands

**macOS / Linux (Bash):**
```bash
# Run all JVM & Robolectric unit tests (56 tests across 16 suites)
./gradlew :app:testDebugUnitTest

# Build debug APK -> app/build/outputs/apk/debug/app-debug.apk
./gradlew :app:assembleDebug

# Verify unsigned release R8 minification (no release keystore needed)
env -u KEYSTORE_PATH -u STORE_PASSWORD -u KEY_PASSWORD ./gradlew :app:minifyReleaseWithR8

# Install / update debug APK via ADB
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

**Windows (PowerShell):**
```powershell
# Run all JVM & Robolectric unit tests (56 tests across 16 suites)
.\gradlew.bat :app:testDebugUnitTest

# Build debug APK -> app\build\outputs\apk\debug\app-debug.apk
.\gradlew.bat :app:assembleDebug

# Verify unsigned release R8 minification
.\gradlew.bat :app:minifyReleaseWithR8

# Install / update debug APK via ADB
adb install -r app\build\outputs\apk\debug\app-debug.apk
```

### 5. Release Signing
The `release` signing config in `app/build.gradle.kts` reads:
- `KEYSTORE_PATH` — path to your release keystore (defaults to `${rootDir}/my-upload-key.jks`)
- `STORE_PASSWORD` — keystore password
- `KEY_PASSWORD` — key password
- `keyAlias` — fixed as `"upload"`

```bash
KEYSTORE_PATH=/path/to/my-upload-key.jks STORE_PASSWORD=... KEY_PASSWORD=... ./gradlew :app:assembleRelease
```

### 6. CI/CD Pipeline
`.github/workflows/android-ci.yml` defines three jobs:
1. **`build-and-test`** (`permissions: contents: read`) — Checks out code, sets up Temurin JDK 21 & Gradle, generates `debug.keystore` if missing, runs `./gradlew :app:testDebugUnitTest :app:assembleDebug`, renames the APK to `Cadence-<tag>-debug.apk`, and uploads it as an artifact.
2. **`r8-check`** (`permissions: contents: read`) — Blocking check running `./gradlew :app:minifyReleaseWithR8 --stacktrace` without a release keystore.
3. **`release`** (`needs: [build-and-test, r8-check]`, `if: github.event_name != 'pull_request'`, isolated `permissions: contents: write`) — Downloads the artifact and publishes it to GitHub Releases.

Download prebuilt APKs from **[GitHub Releases](../../releases/latest)**, push a `v*` tag (`git tag v1.0.0 && git push origin v1.0.0`), or trigger **Actions → Android CI & Release → Run workflow**.

---

## Module & Directory Map

See **[docs/ARCHITECTURE.md](docs/ARCHITECTURE.md)** for full architecture diagrams, Room v5 entity tables, DataStore keys, pipeline details, and build constraints.

```text
app/src/main/java/
├── com/example/MainActivity.kt              # Edge-to-edge host, tabs, overlays, share/deep-link entry, root SnackbarHost
└── com/cadence/music/
    ├── CadenceApp.kt                        # Manual DI graph (AppContainer) + Coil 3 SingletonImageLoader
    ├── config/AppConfig.kt                  # Tunable limits, cache caps, quality presets, filtering keywords
    ├── data/
    │   ├── model/MusicModels.kt             # Domain models & persisted enums (AccentThemeMode, ContentSourceMode, etc.)
    │   ├── local/                           # CadenceDatabase (v5), CadenceEntities, CadenceDao, PreferencesManager (DataStore)
    │   ├── network/                         # NewPipeMusicRepository, OkHttpDownloader, LyricsRepository
    │   ├── download/                        # OfflineDownloadManager, ParallelRangeDownloader
    │   └── recommender/                     # RecommendationEngine (incl. TimeOfDayBucket mix), DiscoveryRefreshHelper
    ├── player/                              # CadencePlaybackService, CadenceDownloadService, PlayerController,
    │                                        #   QueuePreloader, StreamCacheProvider, StreamCacheKey, PlaybackActionBridge
    ├── ui/
    │   ├── theme/                           # CadenceTheme (WCAG AA contrast clamping), MotionTokens
    │   ├── viewmodel/MainViewModel.kt       # App-wide UI state, Room transactions, deep-link & playlist handlers
    │   ├── components/                      # NowPlayingSheet, LyricsOverlay, QueueOverlay, PlaybackScrubber,
    │   │                                    #   MiniPlayer, QueueDragReorderState, BulkPlaylistSheet, CadenceComponents
    │   └── screens/                         # HomeScreen, NewScreen, RadioScreen, LibraryScreen, SearchScreen,
    │                                        #   DetailAndSettingsSheets
    └── util/                                # YouTubeLinkParser, PlaylistCleaner, PlaylistBulkOrganize, Mp4MetadataWriter,
                                             #   LocalAudioStorage, ArtworkUrlResolver, ArtworkUrlHelper, AudioFormatHelper,
                                             #   MusicContentFilter, TrackContentFilter, PaletteCache, NetworkMonitor
```
