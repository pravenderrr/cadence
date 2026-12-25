# Cadence Architecture & Reconstruction Blueprint

Technical reference for reconstructing, understanding, and maintaining **Cadence** (`applicationId = "com.cadence.music"`, `namespace = "com.example"`) without reverse-engineering source files.

---

## 1. System Architecture & Data Flow

Cadence uses a single-Activity Compose architecture backed by a manual DI container (`AppContainer` inside `CadenceApp`) with zero Hilt/Dagger annotation processors.

```text
┌────────────────────────────────────────────────────────────────────────┐
│              com.example.MainActivity (Single Activity)                │
│  Edge-to-Edge · ACTION_SEND/VIEW Intent Intake · Root Box Layering     │
│  BottomNavBar · MiniPlayer · Overlays · SharedTrackActionSheet         │
│  Root SnackbarHost (z-ordered above NowPlayingSheet)                   │
└──────────────────────────────────┬─────────────────────────────────────┘
                                   │ observes StateFlow / dispatches actions
┌──────────────────────────────────▼─────────────────────────────────────┐
│                          MainViewModel (MVVM)                          │
│  Tab State · Search/Detail · Local Playlist Transactions · Undo Queue  │
└───────────┬──────────────────────┬──────────────────────┬──────────────┘
            │                      │                      │
┌───────────▼──────────┐ ┌─────────▼──────────┐ ┌─────────▼──────────────┐
│   PlayerController   │ │    Repositories    │ │ OfflineDownloadManager │
│  playbackProgress    │ │ NewPipeMusicRepo   │ │ ParallelRangeDownloader│
│  QueuePreloader      │ │ LyricsRepository   │ │ Mp4MetadataWriter      │
│  PlaybackActionBridge│ │ RecommendationEng. │ │ LocalAudioStorage (SAF)│
└───────────┬──────────┘ └─────────┬──────────┘ └─────────┬──────────────┘
            │                      │                      │
┌───────────▼──────────┐ ┌─────────▼──────────┐ ┌─────────▼──────────────┐
│CadencePlaybackService│ │ Shared OkHttpClient│ │  CadenceDatabase (v5)  │
│ MediaSessionService  │ │ Download OkHttpCl. │ │  PreferencesManager    │
│ shutdownLock         │ │ StreamCacheProvider│ │  (DataStore)           │
└──────────────────────┘ └────────────────────┘ └────────────────────────┘
```

### `AppContainer` Dependency Graph (`CadenceApp.kt`)
- **Networking:** One shared `OkHttpDownloader` (reused by `NewPipeExtractor`, `LyricsRepository`, `StreamCacheProvider`, and Coil 3 `SingletonImageLoader`) plus one dedicated `downloadHttpClient` (`OkHttpDownloader.createDownloadClient()` with higher pool/per-host concurrency for parallel byte-range transfers).
- **Persistence:** `CadenceDatabase` (`cadence_music.db`, Room v5), `CadenceDao`, and `PreferencesManager` (`cadence_preferences` DataStore).
- **Media & Background:** `StreamCacheProvider` (300 MB LRU `SimpleCache`, warmed off-main-thread), `QueuePreloader`, `PlaybackActionBridge`, `OfflineDownloadManager`, and `PlayerController`.
- **Lifecycle:** `CadenceApp.onCreate()` sets `TrackContentFilter.debugLoggingEnabled` from `FLAG_DEBUGGABLE` and constructs `AppContainer`. `AppContainer.release()` tears down player, preloader, download manager, network monitor, and stream cache.

---

## 2. Persistence Layer

### Room Database (`CadenceDatabase`, `version = 5`, `exportSchema = false`)

> **Constraint:** Keep schema strictly at **`version = 5`** until a dedicated v6 migration plan is approved (`TODO(Room v6)` in `CadenceDatabase.kt` tracks `exportSchema = true`, composite indexes, and removing `fallbackToDestructiveMigration`).

Existing migrations `MIGRATION_1_2` → `MIGRATION_4_5` are retained inside `CadenceDatabase.Companion`.

| Table Name | Entity Class | Primary Key | Key Indices / FKs | Purpose |
| --- | --- | --- | --- | --- |
| `play_history` | `PlayHistoryEntity` | `id` (`autoGenerate`) | `trackId`, `timestamp` | Latest listening entry per song (`upsertLatestHistory` keeps one row per track on write without losing stats). |
| `artist_affinity` | `ArtistAffinityEntity` | `artistName` | `artistName` | Per-artist behavioral affinity, play/skip/like counts, and recency. |
| `track_stats` | `TrackStatsEntity` | `trackId` | `trackId`, `lastPlayedAt`, `isFavorite`, `isDisliked` | Per-track play/full-play/skip/repeat counters, favorite & disliked flags, preferred time bucket. |
| `candidate_pool` | `CandidatePoolEntity` | `trackId` | `seedTrackId`, `discoveredAt` | Cached discovery candidates (capped at `250` via `AppConfig.MAX_CANDIDATE_POOL`). |
| `playlists` | `PlaylistEntity` | `id` (`autoGenerate`) | — | User-created local playlists (`name`, `coverUrl`, `coverTheme`, `isPinned`, `sortOrder`, `updatedAt`). |
| `playlist_tracks` | `PlaylistTrackCrossRef` | `(playlistId, trackId)` | FK `playlistId` → `playlists.id` (`CASCADE`), `playlistId`, `trackId` | Tracks belonging to local playlists with `addedAt` and `position`. |
| `cached_lyrics` | `CachedLyricsEntity` | `cacheKey` | — | Cached LRCLIB synced/plain lyrics and instrumental flag (30-day TTL). |
| `saved_artists` | `SavedArtistEntity` | `artistKey` | — | Saved/followed artists with channel URL, avatar, and subscriber text. |
| `saved_albums` | `SavedAlbumEntity` | `albumUrl` | — | Saved remote albums with pin status and track count. |
| `downloads` | `DownloadEntity` | `trackId` | `status`, `collectionId`, `downloadedAt` | Offline download rows (`localAudioPath`, `localArtworkPath`, format/bitrate/size, `status`, `progress`, subfolder collection metadata). |
| `search_history` | `SearchHistoryEntity` | `query` | `searchedAt` | Recent search queries (capped at `12`). |

**Key Persistence Invariants:**
- `saveTrackPlaylists` reads `getPlaylistIdsContainingTrack`, computes `toAdd`/`toRemove`, writes additions/removals, and touches `updatedAt` strictly inside a single `database.withTransaction`.
- `removeDuplicatesFromLocalPlaylist` computes `keptIds` via `PlaylistCleaner.computeKeptTrackIds` and excludes them via `computeSafeDuplicateIdsToRemove` so first occurrences are never deleted. Undo runs inside `runCatching { database.withTransaction { ... } }` and verifies `dao.getPlaylistById(playlistId) != null` before re-inserting.
- **Bulk Playlist Organize (`CadenceDao` + `MainViewModel`):** `addTracksToPlaylists`, `createPlaylistAndAddTracks`, and `removeTracksFromLocalPlaylist` execute on `Dispatchers.IO` inside `database.withTransaction`, using `getPlaylistTrackRefs`, `addTracksToPlaylist` (`OnConflictStrategy.IGNORE`), and `removeTracksFromPlaylist` batched in `500`-ID chunks (`PlaylistBulkOrganize.chunkTrackIds`) to stay under SQLite's bind-parameter limit. Move and Remove snapshot removed `PlaylistTrackCrossRef` rows for safe existence-checked Undo restore.

### DataStore (`PreferencesManager`, file: `cadence_preferences`)

| Key Name | Type | Default | Purpose |
| --- | --- | --- | --- |
| `is_dark_mode` | `Boolean` | `true` | OLED dark vs light theme. |
| `autoplay_enabled` | `Boolean` | `true` | Continuous radio autoplay for `GENERAL_FEED`. |
| `content_source_mode` | `String` | `"OFFICIAL_MUSIC_ONLY"` | `OFFICIAL_MUSIC_ONLY` vs `MUSIC_AND_VIDEOS`. |
| `streaming_quality` | `String` | `"MAX_OPUS"` | Streaming preset (`MAX_OPUS`, `HIGH_AAC`, `DATA_SAVER`). |
| `download_quality` | `String` | `"HIGH_AAC"` | Offline download preset (defaults to `.m4a`). |
| `wifi_only_downloads` | `Boolean` | `false` | Restrict offline downloads to Wi-Fi. |
| `max_bitrate_kbps` | `Int` | `256` | Max target bitrate synced with streaming preset. |
| `country_code` | `String` | `"IN"` | NewPipeExtractor localization region. |
| `prefer_opus` | `Boolean` | `true` | Codec preference synced with streaming preset. |
| `skip_silence` | `Boolean` | `false` | ExoPlayer skip-silence toggle. |
| `volume_normalization` | `Boolean` | `false` | `LoudnessEnhancer` (+3.5 dB target gain). |
| `crossfade_seconds` | `Int` | `0` | Crossfade duration (`0` / `2` / `4` / `6`, coerced `0..12`). |
| `show_quality_badge` | `Boolean` | `true` | Toggle audio quality badge beneath scrubber. |
| `auto_fetch_lyrics` | `Boolean` | `true` | Automatically query LRCLIB for active tracks. |
| `cooldown_hours` | `Int` | `3` | Recommendation cooldown window (coerced `0..24`). |
| `download_tree_uri` | `String` | `""` | SAF `OpenDocumentTree` URI for custom folder. |
| `download_location_label` | `String` | `DEFAULT_LOCATION_LABEL` | Display label for download destination. |
| `collection_view_mode` | `String` | `"GRID"` | Persistent Library Grid ↔ List toggle. |
| `home_cache_pruned_official_v1` | `Boolean` | `false` | One-time gate for pruning video entries from `candidate_pool`. |
| `accent_theme_mode_v1` | `String` | `"CRIMSON"` | `CRIMSON`, `MATERIAL_YOU`, or `TRACK_ADAPTIVE`. |
| `resume_playback_snapshot_v1` | `String` (JSON) | `null` | Last track, position, offline flag, badge, and timestamp saved on Recents swipe. |
| `home_refresh_gen_v1` | `Int` | `0` | Rotation generation counter for Home refresh freshness. |
| `home_recent_shown_ids_v1` | `String` | `""` | Serialized `BoundedIdRingBuffer` of recently shown Home tracks. |
| `new_refresh_gen_v1` | `Int` | `0` | Rotation generation counter for New tab refresh freshness. |
| `new_recent_shown_ids_v1` | `String` | `""` | Serialized `BoundedIdRingBuffer` of recently shown New tracks. |

Uses `ReplaceFileCorruptionHandler { emptyPreferences() }` so a corrupt preferences file never crashes startup.

---

## 3. Playback & Streaming Pipeline

```text
Track Tap -> PlayerController -> NewPipeMusicRepository (OkHttpDownloader)
                                     │ (host-scoped CONSENT/SOCS cookies)
                                     ▼
                           StreamCacheKey (45 min TTL)
                                     │
                                     ▼
                  StreamCacheProvider (300 MB SimpleCache LRU)
           content:// (SAF) │ file:// (offline) │ http(s):// (cached)
                                     │
                                     ▼
                 CadencePlaybackService (MediaSessionService)
           ExoPlayer + ForwardingPlayer + LoudnessEnhancer + shutdownLock
                                     │
                      ┌──────────────┴──────────────┐
                      ▼                             ▼
           playbackProgress StateFlow        QueuePreloader
           (PlaybackScrubber, Lyrics,        (5 tracks ahead, 2 concurrent,
            MiniPlayer progress rail)         512 KB segment preload)
```

- **Host-Scoped Cookies (`OkHttpDownloader`):** `YOUTUBE_CONSENT_COOKIE` (`CONSENT=...; SOCS=CAI`) and browser-consistent `User-Agent` / `Accept-Language` are injected strictly on YouTube/GoogleVideo hosts (never leaked to third-party hosts like LRCLIB).
- **Seek & Recovery (`PlayerController`):**
  - Position ticks are emitted via an isolated `playbackProgress: StateFlow<PlaybackProgress>` separate from `PlaybackUiState` to prevent full-screen recompositions. Ticker parks while paused.
  - Seek targets are clamped `500 ms` before track end with single-argument `seekTo(clampedMs)` to prevent premature `STATE_ENDED` shuffle skips.
  - HTTP `403`/`410` stream errors trigger automatic re-extraction (up to `MAX_RETRY_REEXTRACTIONS = 2`) at the requested playback position.
  - Every `recommendationEngine.filterLiveMixTracks(...)` call passes `contentSourceMode` explicitly so `MUSIC_AND_VIDEOS` is preserved.
- **Background Service & Teardown (`CadencePlaybackService`):**
  - `ForwardingPlayer` keeps lock-screen Previous/Next enabled (Next triggers Autoplay Infinity at end of queue).
  - Exposes a custom Favorite star `CommandButton` synced with Room.
  - `onTaskRemoved()` coordinates `isFlushingOnTaskRemoved` and `isReleased` under `synchronized(shutdownLock)`, flushes listening history + `ResumePlaybackSnapshot`, stops `ExoPlayer`, and removes the notification.
- **Race-Safe Radio (`QueuePreloader` + `radioSessionToken`):** Single-track taps cancel in-flight radio fetches via monotonic `radioSessionToken`. `QueuePreloader` pre-extracts and caches ~`512 KB` of the next `5` upcoming tracks (`PRELOAD_CONCURRENCY = 2`) and disk-preloads artwork with Coil `BlackholeDecoder`.

---

## 4. Offline Download Engine

```text
Enqueue -> atomic activeJobs.putIfAbsent -> Room upsert -> CadenceDownloadService
   │                                                          (dataSync FGS,
   ▼                                                           25m WakeLock + WifiLock)
URL Extract (outside transferSemaphore) + Artwork/Lyrics Fetch
   │
   ▼ (max 3 concurrent tracks)
ParallelRangeDownloader (cacheDir/download_staging)
  - > 1 MB: 1 MB HTTP 206 chunks, 4 workers/track, 8 global slots
  - <= 1 MB: 128 KB single-stream fallback
  - Content-Range + short-read verify, 32 KB/s / 8s stall detection, 3 retries
  - 403 re-extraction with identity check
   │
   ▼
Mp4MetadataWriter (ISO meta FullBox: hdlr + ilst ©nam/©ART/©alb/covr JPEG type 13)
  - Progressive: patches stco/co64 offsets
  - Fragmented DASH: patches moof/traf/tfhd base_data_offset
  - Safe runCatching fallback to untagged file
   │
   ▼
256 KB sequential copy -> App-Private (filesDir/offline_downloads) OR SAF Tree URI
  - Named subfolder per album/playlist; root folder for singles; empty-dir cleanup
  - Local artwork cached at filesDir/offline_artwork (<= 256 KB for notifications)
```

- **Throttling & Lifecycle:** UI progress updates are throttled (`300 ms` / `1%` delta); Room updates every `1,500 ms`. Swiping from Recents pauses active downloads (`DownloadStatus.PAUSED`, cleans staging, resets progress to `0`), and orphan sweeps run once per cold start.
- **Android 14/15+ Compliance:** `CadenceDownloadService` declares `FOREGROUND_SERVICE_TYPE_DATA_SYNC`, handles `ForegroundServiceStartNotAllowedException` gracefully, and implements `onTimeout` for API 35+ time limits.

---

## 5. Discovery, Filtering & Recommendations

- **Behavioral Ranking (`RecommendationEngine`):**
  - Signal deltas: Full listen (`>= 80%`) `+3.0` track / `+2.0` artist; repeat boost (gated on prior non-skip plays) `+4.0`; favorite `+8.0`; early skip (`< 30s`) `-3.5` track / `-1.0` artist.
  - Weighted score coefficients (sum `1.0`): artist affinity `0.35`, completion rate `0.25`, time-of-day (`currentBucket()` / `TimeOfDayContextBoost`) `0.15`, recency decay (`14-day` half-life) `0.15`, novelty `0.10`.
- **Video Filtering (`TrackContentFilter` & `MusicContentFilter`):** Single centralized classifier checking optional InnerTube `musicVideoType`, `MUSIC_SONGS` search enforcement, word-safe lookaround regex (`(?<!\w)` / `(?!\w)`) against `MUSIC_VIDEO_BLOCKED_KEYWORDS` / `NON_MUSIC_BLOCKED_KEYWORDS`, thumbnail aspect ratios (`>= 1.4f`), and a `10 min` duration cap in Official Music Only Autoplay/Radio.
- **Tab Freshness (`DiscoveryRefreshHelper`):** Uses generation counters and `BoundedIdRingBuffer` persisted in DataStore to rotate discovery results across refreshes.

---

## 6. UI, Navigation, Theme & Motion Rules

- **Tab Navigation & Scroll:** `Home`, `New`, and `Search` hoist `LazyListState` at the root host so tab switches preserve scroll. Re-tapping pops overlays first, then scrolls to top (Search clears query/focus).
- **Overlay Stack & Touch Protection:** Overlays (`NowPlayingSheet`, `LyricsOverlay`, `QueueOverlay`, `DetailAndSettingsSheets`) render in a root `Box`. Background touch-through is blocked using non-semantic `pointerInput(Unit) { detectTapGestures {} }` modifiers (never consuming on `PointerEventPass.Initial`) plus `ExitInputBlocker` during exit animations. Root `SnackbarHost` sits last in the root `Box` above `NowPlayingSheet` with dynamic bottom padding.
- **Now Playing Layout & Gestures:** Transport row uses `6.dp` spacing above and `12.dp` below. Shared vertical drag-to-dismiss uses `rememberUpdatedState(onDismiss)` + `VelocityTracker` and cancels/resets `dismissOffsetY` and `rawDragOffsetY` on re-entry/disposal.
- **Queue Drag Reorder (`QueueDragReorderState`):** Stores raw `boundsInRoot` per stable item key and translates pointer coordinates live inside `findHitHandleKey` to eliminate stale offset bugs.
- **Draw-Phase Motion (`MotionTokens`):** Press-scale, scrubber progress/thumb, sticky header fades, and drag offsets read values only in `graphicsLayer { }`, `offset { }`, or `Canvas { }`. Infinite transitions pause automatically via `rememberIsAppResumed()` and respect reduced-motion settings.
- **Contrast-Safe Theme (`CadenceTheme`):**
  - Snaps accent updates directly (no root-level `animateColorAsState`).
  - `clampAccentForContrast` shifts `accentText` until `>= 4.5:1` against both `canvas` and `elevatedSurface`.
  - `pickOnAccentColor` selects `#FFFFFF` or `#111113` achieving `>= 4.5:1` (or the higher ratio) across **all** modes including Crimson. Controls on accent backgrounds use `MaterialTheme.colorScheme.onPrimary`.
- **Utility Contracts:**
  - `YouTubeLinkParser` — Validates `youtu.be` and YouTube/YouTube Music hosts, strips trailing punctuation and smart quotes (`:`, `”`, `’`, `>`), handles `/watch/`, `/live/`, `/embed/`, `/shorts/`, playlists, and channels, and URL-decodes query params keeping the first non-blank value per key.
  - `PlaylistCleaner` — Normalizes title/artist signatures (` - Topic`, parenthetical noise), finds exact-ID + normalized duplicates, and exposes `computeKeptTrackIds` / `computeSafeDuplicateIdsToRemove`.
  - `PlaylistBulkOrganize` — Pure multi-select helpers for individual toggle, filter-aware `toggleSelectAll` / `areAllSelected`, `pruneSelection`, deduplicated sequential `buildNewTrackRefs`, and `500`-ID `chunkTrackIds`.

---

## 7. Build, R8/ProGuard & AI Studio Constraints

- **`namespace` vs `applicationId`:** `namespace = "com.example"` (and `com.example.MainActivity`) MUST remain unchanged because AI Studio's preview/launcher contract resolves `.MainActivity` and generated `R`/`BuildConfig` under `com.example`. The Play/device package ID is `applicationId = "com.cadence.music"`.
- **Signing Configs (Do Not Modify):** `signingConfigs.release` (`KEYSTORE_PATH` / `STORE_PASSWORD` / `KEY_PASSWORD`, `keyAlias = "upload"`) and `signingConfigs.debugConfig` (`${rootDir}/debug.keystore`, password/alias `"android"`) plus their `buildTypes` assignments must remain untouched for AI Studio APK installation and upgrades.
- **JitPack Repository:** `settings.gradle.kts` includes `https://jitpack.io` exclusively for `com.github.teamnewpipe:newpipeextractor:v0.27.1`.
- **R8 & ProGuard Keeps (`app/proguard-rules.pro`):**
  - Keeps `org.schabi.newpipe.extractor.**`, `org.mozilla.javascript.**`, and `org.mozilla.classfile.**` so R8 does not strip NewPipe's Rhino JS evaluator.
  - Keeps Room `@Entity`, `@Dao`, `RoomDatabase` subclasses, and `com.cadence.music.data.local.**`.
  - Keeps `MediaSessionService` constructors, `okhttp3.internal.publicsuffix.PublicSuffixDatabase`, `coil3.network.okhttp.OkHttpNetworkFetcherFactory`, `coil3.decode.BlackholeDecoder$Factory`, `androidx.palette.graphics.Palette`, and persisted string enums under `com.cadence.music.data.model.**`.
  - Release minification is verified unsigned in CI via `./gradlew :app:minifyReleaseWithR8`.
- **No Unnecessary Dependencies:** Keep unused template dependencies commented out in `app/build.gradle.kts` to minimize APK size and build time.
