package com.cadence.music.config

/**
 * Central configuration constants for Cadence.
 * Every tunable limit, cache cap, download concurrency, crossfade preset,
 * quality preset, threshold, and endpoint lives here.
 */
object AppConfig {
    // ── Core App Identity ──
    const val APP_NAME = "Cadence"
    const val DATABASE_NAME = "cadence_music.db"
    const val PREFERENCES_NAME = "cadence_preferences"

    // ── Queue Preloading & Streaming Cache ──
    const val PRELOAD_AHEAD_COUNT = 5
    const val PRELOAD_CONCURRENCY = 2
    const val PRELOAD_SEGMENT_BYTES = 512L * 1024L // ~512 KB (~8-20s of audio)
    const val STREAM_CACHE_DIR_NAME = "cadence_stream_cache"
    const val STREAM_CACHE_MAX_BYTES = 300L * 1024L * 1024L // 300 MB LRU streaming cache

    // ── Offline Download Manager (Audio-Tuned Parallel Byte-Range Engine) ──
    const val OFFLINE_DOWNLOADS_DIR_NAME = "offline_downloads"
    const val OFFLINE_ARTWORK_DIR_NAME = "offline_artwork"
    const val MAX_CONCURRENT_DOWNLOADS = 3
    const val MAX_DOWNLOAD_CHUNKS_PER_TRACK = 4
    const val MAX_GLOBAL_DOWNLOAD_CHUNK_WORKERS = 8
    const val DOWNLOAD_CHUNK_BYTES = 1024 * 1024L // 1 MB chunks for streams > 1 MB
    const val DOWNLOAD_PARALLEL_THRESHOLD_BYTES = 1024 * 1024L // > 1 MB uses parallel ranges
    const val DOWNLOAD_BUFFER_BYTES = 128 * 1024 // 128 KB single-stream fallback buffer
    const val DOWNLOAD_COPY_BUFFER_BYTES = 256 * 1024 // 256 KB sequential final copy buffer
    const val DOWNLOAD_MAX_RETRIES = 3
    const val DOWNLOAD_STALL_BYTES_PER_SEC = 32 * 1024L // 32 KB/s stall threshold
    const val DOWNLOAD_STALL_WINDOW_MS = 8_000L
    const val DOWNLOAD_UI_THROTTLE_MS = 300L
    const val DOWNLOAD_DB_THROTTLE_MS = 1_500L
    const val DOWNLOAD_PROGRESS_MIN_STEP = 1 // percent delta for UI StateFlow updates
    const val DOWNLOAD_WAKELOCK_TIMEOUT_MS = 25L * 60L * 1000L // 25 min finite safety timeout
    const val DOWNLOAD_MAX_REQUESTS = 32
    const val DOWNLOAD_MAX_REQUESTS_PER_HOST = 12
    const val DOWNLOAD_READ_TIMEOUT_SECONDS = 30L
    const val DOWNLOAD_POOL_MAX_IDLE = 8
    const val DOWNLOAD_POOL_KEEP_ALIVE_MINUTES = 2L
    const val DEFAULT_WIFI_ONLY_DOWNLOADS = false

    // ── Image & Palette Cache Bounds ──
    const val COIL_MEMORY_CACHE_PERCENT = 0.20
    const val COIL_DISK_CACHE_BYTES = 150L * 1024L * 1024L // 150 MB
    const val PALETTE_LRU_CACHE_SIZE = 48
    const val PALETTE_MAX_BITMAP_DIM = 128

    // ── Artwork Resolution & Collection Layout Defaults ──
    const val ARTWORK_SQUARE_TARGET_PX = 1080
    const val ARTWORK_BANNER_TARGET_WIDTH_PX = 1440
    const val ARTWORK_BANNER_TARGET_HEIGHT_PX = 600
    const val DEFAULT_COLLECTION_VIEW_MODE_KEY = "GRID"

    // ── Audio Quality, Crossfade & Normalization Presets ──
    const val PREFER_OPUS = true
    const val DEFAULT_MAX_BITRATE_KBPS = 256
    const val DEFAULT_STREAMING_QUALITY_KEY = "MAX_OPUS"
    const val DEFAULT_DOWNLOAD_QUALITY_KEY = "HIGH_AAC"
    const val DEFAULT_CROSSFADE_SECONDS = 0 // OFF by default (manual opt-in)
    const val DEFAULT_VOLUME_NORMALIZATION = false // OFF by default (manual opt-in)
    const val NORMALIZATION_TARGET_GAIN_MB = 350 // +3.5 dB subtle leveling via LoudnessEnhancer
    val CROSSFADE_OPTIONS_SECONDS = listOf(0, 2, 4, 6)
    val SLEEP_TIMER_OPTIONS_MINUTES = listOf(15, 30, 45, 60)

    // ── Content Source Filtering (Official Music Only vs. Music & Videos) ──
    const val DEFAULT_CONTENT_SOURCE_KEY = "OFFICIAL_MUSIC_ONLY"
    const val MAX_AUTOPLAY_DURATION_SECONDS = 600L // 10 min cap in Official Music Only Autoplay/Radio
    val NON_MUSIC_BLOCKED_KEYWORDS = listOf(
        "full album",
        "nonstop",
        "non-stop",
        "jukebox",
        "podcast",
        "episode ",
        "reaction",
        "trailer",
        "teaser",
        "behind the scenes",
        "making of",
        "interview",
        "short film",
        "dialogue",
        "scene",
        "status video",
        "mashup"
    )
    const val MIN_HOME_RAIL_SIZE = 3
    const val MAX_HOME_BACKFILL_RETRIES = 1
    val MUSIC_VIDEO_BLOCKED_KEYWORDS = listOf(
        "official video",
        "official music video",
        "full video",
        "music video",
        "(mv)",
        "[mv]",
        "m/v",
        "lyric video",
        "lyrics video",
        "lyrical video",
        "visualizer",
        "official visualizer",
        "performance video",
        "dance practice",
        "video song",
        "full video song",
        "4k video",
        "hd video"
    )

    // ── Localization defaults for NewPipeExtractor ──
    const val DEFAULT_COUNTRY_CODE = "IN"
    const val DEFAULT_LANGUAGE_CODE = "en"

    // ── Shared HTTP client & browser-consistent headers (prevents YouTube CDN HTTP 403) ──
    const val USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
    const val ACCEPT_LANGUAGE = "en-US,en;q=0.9"
    const val YOUTUBE_CONSENT_COOKIE = "CONSENT=YES+cb.20231219-08-p0.en+FX+906; SOCS=CAI"
    const val HTTP_CONNECT_TIMEOUT_SECONDS = 15L
    const val HTTP_READ_TIMEOUT_SECONDS = 25L
    const val HTTP_WRITE_TIMEOUT_SECONDS = 15L

    // ── Audio stream selection & caching ──
    const val STREAM_CACHE_TTL_MS = 45 * 60 * 1000L // 45 minutes (YouTube URLs expire ~6h)
    const val MAX_RETRY_REEXTRACTIONS = 2

    // ── LRCLIB synced lyrics backend (keyless) ──
    const val LRCLIB_BASE_URL = "https://lrclib.net/api/get"
    const val LYRICS_CACHE_TTL_MS = 30L * 24 * 60 * 60 * 1000L // 30 days

    // ── Behavioral recommendation engine thresholds & weights ──
    const val EARLY_SKIP_THRESHOLD_MS = 30_000L
    const val FULL_LISTEN_RATIO = 0.80f
    const val REPEAT_WINDOW_MS = 24L * 60 * 60 * 1000L
    const val LISTEN_AGAIN_WINDOW_MS = 14L * 24 * 60 * 60 * 1000L
    const val FORGOTTEN_FAVORITE_MIN_AGE_MS = 30L * 24 * 60 * 60 * 1000L
    const val HALF_LIFE_DAYS = 14.0

    // Signal deltas
    const val SCORE_FULL_LISTEN_TRACK = 3.0
    const val SCORE_FULL_LISTEN_ARTIST = 2.0
    const val SCORE_REPEAT_BOOST = 4.0
    const val SCORE_FAVORITE_BOOST = 8.0
    const val SCORE_EARLY_SKIP_TRACK = -3.5
    const val SCORE_EARLY_SKIP_ARTIST = -1.0

    // Weighted ranking formula coefficients (sum = 1.0)
    const val WEIGHT_ARTIST_AFFINITY = 0.35
    const val WEIGHT_COMPLETION_RATE = 0.25
    const val WEIGHT_TIME_OF_DAY = 0.15
    const val WEIGHT_RECENCY_DECAY = 0.15
    const val WEIGHT_NOVELTY = 0.10

    // ── Discovery & pagination limits ──
    const val SEARCH_DEBOUNCE_MS = 300L
    const val MAX_SEARCH_HISTORY = 12
    const val MAX_QUICK_PICKS = 16
    const val MAX_TOP_PICKS = 8
    const val MAX_CANDIDATE_POOL = 250
    const val AUTOPLAY_PREFETCH_THRESHOLD = 3
    const val AUTOPLAY_BATCH_SIZE = 10

    // ── Notifications & Custom MediaSession Actions ──
    const val PLAYBACK_NOTIFICATION_CHANNEL_ID = "cadence_playback_channel"
    const val PLAYBACK_NOTIFICATION_ID = 1001
    const val DOWNLOAD_NOTIFICATION_CHANNEL_ID = "cadence_downloads_channel"
    const val DOWNLOAD_NOTIFICATION_ID = 2001
    const val ACTION_TOGGLE_FAVORITE = "com.cadence.music.ACTION_TOGGLE_FAVORITE"

    // ── YouTube Music discovery queries ──
    val DISCOVERY_QUERIES_HOME = listOf(
        "top music hits official audio",
        "trending indie pop songs",
        "new chill lofi acoustic songs",
        "late night r&b soul music"
    )
    val DISCOVERY_QUERIES_NEW = listOf(
        "new music releases this week official audio",
        "viral top 50 music hits"
    )
    val RADIO_SEED_QUERIES = listOf(
        Triple("pop_radio", "Pop Hits Radio", "top pop hits playlist music"),
        Triple("chill_radio", "Chill & Focus", "ambient chill study beats music"),
        Triple("rock_radio", "Alt & Indie Rock", "indie alternative rock anthems"),
        Triple("hiphop_radio", "Hip-Hop Flow", "modern hip hop rap official audio"),
        Triple("rnb_radio", "Midnight R&B", "smooth r&b soul classics music"),
        Triple("bollywood_radio", "Desi Vibes", "latest hindi romantic hits audio"),
        Triple("edm_radio", "Electronic Pulse", "melodic house electronic music"),
        Triple("acoustic_radio", "Acoustic Unplugged", "acoustic guitar vocal covers")
    )
}
