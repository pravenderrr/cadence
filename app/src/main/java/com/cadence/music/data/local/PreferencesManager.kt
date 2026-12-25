package com.cadence.music.data.local

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.cadence.music.config.AppConfig
import com.cadence.music.data.model.AudioQualityPreset
import com.cadence.music.data.model.CollectionViewMode
import com.cadence.music.data.model.ContentSourceMode
import com.cadence.music.data.model.Track
import com.cadence.music.util.LocalAudioStorage
import com.cadence.music.util.suspendRunCatching
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import org.json.JSONObject

private val Context.cadenceDataStore: DataStore<Preferences> by preferencesDataStore(
    name = AppConfig.PREFERENCES_NAME,
    corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() }
)

data class UserPreferences(
    val isDarkMode: Boolean = true,
    val autoplayEnabled: Boolean = true,
    val contentSourceMode: ContentSourceMode = ContentSourceMode.fromKey(AppConfig.DEFAULT_CONTENT_SOURCE_KEY),
    val streamingQuality: AudioQualityPreset = AudioQualityPreset.fromKey(AppConfig.DEFAULT_STREAMING_QUALITY_KEY),
    val downloadQuality: AudioQualityPreset = AudioQualityPreset.fromKey(AppConfig.DEFAULT_DOWNLOAD_QUALITY_KEY),
    val wifiOnlyDownloads: Boolean = AppConfig.DEFAULT_WIFI_ONLY_DOWNLOADS,
    val maxBitrateKbps: Int = AppConfig.DEFAULT_MAX_BITRATE_KBPS,
    val countryCode: String = AppConfig.DEFAULT_COUNTRY_CODE,
    val preferOpus: Boolean = AppConfig.PREFER_OPUS,
    val skipSilence: Boolean = false,
    val volumeNormalization: Boolean = AppConfig.DEFAULT_VOLUME_NORMALIZATION,
    val crossfadeSeconds: Int = AppConfig.DEFAULT_CROSSFADE_SECONDS,
    val showQualityBadge: Boolean = true,
    val autoFetchLyrics: Boolean = true,
    val cooldownHours: Int = 3,
    val downloadTreeUri: String = "",
    val downloadLocationLabel: String = LocalAudioStorage.DEFAULT_LOCATION_LABEL,
    val collectionViewMode: CollectionViewMode = CollectionViewMode.fromKey(AppConfig.DEFAULT_COLLECTION_VIEW_MODE_KEY),
    val homeCachePrunedOfficialV1: Boolean = false,
    val accentThemeMode: com.cadence.music.data.model.AccentThemeMode = com.cadence.music.data.model.AccentThemeMode.CRIMSON
)

data class ResumePlaybackSnapshot(
    val track: Track,
    val positionMs: Long,
    val durationMs: Long,
    val isPlayingOffline: Boolean,
    val qualityBadge: String,
    val sourceTag: String,
    val savedAtMs: Long
) {
    fun toJson(): String = JSONObject().apply {
        put("id", track.id)
        put("title", track.title)
        put("artist", track.artist)
        put("artworkUrl", track.artworkUrl)
        put("durationMs", if (durationMs > 0L) durationMs else track.durationMs)
        put("streamPageUrl", track.streamPageUrl)
        put("album", track.album)
        put("uploaderUrl", track.uploaderUrl)
        put("qualityLabel", track.qualityLabel)
        put("positionMs", positionMs.coerceAtLeast(0L))
        put("isPlayingOffline", isPlayingOffline)
        put("qualityBadge", qualityBadge)
        put("sourceTag", sourceTag)
        put("savedAtMs", savedAtMs)
    }.toString()

    companion object {
        fun fromJson(raw: String?): ResumePlaybackSnapshot? {
            if (raw.isNullOrBlank()) return null
            return runCatching {
                val obj = JSONObject(raw)
                val id = obj.optString("id")
                if (id.isBlank()) return@runCatching null
                val dur = obj.optLong("durationMs", 0L).coerceAtLeast(0L)
                val track = Track(
                    id = id,
                    title = obj.optString("title"),
                    artist = obj.optString("artist"),
                    artworkUrl = obj.optString("artworkUrl"),
                    durationMs = dur,
                    streamPageUrl = obj.optString("streamPageUrl"),
                    album = obj.optString("album"),
                    uploaderUrl = obj.optString("uploaderUrl"),
                    qualityLabel = obj.optString("qualityLabel")
                )
                ResumePlaybackSnapshot(
                    track = track,
                    positionMs = obj.optLong("positionMs", 0L).coerceAtLeast(0L),
                    durationMs = dur,
                    isPlayingOffline = obj.optBoolean("isPlayingOffline", false),
                    qualityBadge = obj.optString("qualityBadge"),
                    sourceTag = obj.optString("sourceTag", "manual"),
                    savedAtMs = obj.optLong("savedAtMs", 0L)
                )
            }.getOrNull()
        }
    }
}

class PreferencesManager(private val context: Context) {

    private object Keys {
        val DARK_MODE = booleanPreferencesKey("is_dark_mode")
        val AUTOPLAY = booleanPreferencesKey("autoplay_enabled")
        val CONTENT_SOURCE = stringPreferencesKey("content_source_mode")
        val STREAMING_QUALITY = stringPreferencesKey("streaming_quality")
        val DOWNLOAD_QUALITY = stringPreferencesKey("download_quality")
        val WIFI_ONLY_DOWNLOADS = booleanPreferencesKey("wifi_only_downloads")
        val MAX_BITRATE = intPreferencesKey("max_bitrate_kbps")
        val COUNTRY_CODE = stringPreferencesKey("country_code")
        val PREFER_OPUS = booleanPreferencesKey("prefer_opus")
        val SKIP_SILENCE = booleanPreferencesKey("skip_silence")
        val VOLUME_NORMALIZATION = booleanPreferencesKey("volume_normalization")
        val CROSSFADE_SECONDS = intPreferencesKey("crossfade_seconds")
        val SHOW_QUALITY_BADGE = booleanPreferencesKey("show_quality_badge")
        val AUTO_FETCH_LYRICS = booleanPreferencesKey("auto_fetch_lyrics")
        val COOLDOWN_HOURS = intPreferencesKey("cooldown_hours")
        val DOWNLOAD_TREE_URI = stringPreferencesKey("download_tree_uri")
        val DOWNLOAD_LOCATION_LABEL = stringPreferencesKey("download_location_label")
        val COLLECTION_VIEW_MODE = stringPreferencesKey("collection_view_mode")
        val HOME_CACHE_PRUNED_OFFICIAL_V1 = booleanPreferencesKey("home_cache_pruned_official_v1")
        val RESUME_PLAYBACK_SNAPSHOT = stringPreferencesKey("resume_playback_snapshot_v1")
        val HOME_REFRESH_GEN = intPreferencesKey("home_refresh_gen_v1")
        val HOME_RECENT_SHOWN_IDS = stringPreferencesKey("home_recent_shown_ids_v1")
        val NEW_REFRESH_GEN = intPreferencesKey("new_refresh_gen_v1")
        val NEW_RECENT_SHOWN_IDS = stringPreferencesKey("new_recent_shown_ids_v1")
        val ACCENT_THEME_MODE = stringPreferencesKey("accent_theme_mode_v1")
    }

    val preferences: Flow<UserPreferences> = context.cadenceDataStore.data.map { prefs ->
        val streamPreset = AudioQualityPreset.fromKey(
            prefs[Keys.STREAMING_QUALITY] ?: AppConfig.DEFAULT_STREAMING_QUALITY_KEY
        )
        val downloadPreset = AudioQualityPreset.fromKey(
            prefs[Keys.DOWNLOAD_QUALITY] ?: AppConfig.DEFAULT_DOWNLOAD_QUALITY_KEY
        )
        val contentSource = ContentSourceMode.fromKey(
            prefs[Keys.CONTENT_SOURCE] ?: AppConfig.DEFAULT_CONTENT_SOURCE_KEY
        )
        UserPreferences(
            isDarkMode = prefs[Keys.DARK_MODE] ?: true,
            autoplayEnabled = prefs[Keys.AUTOPLAY] ?: true,
            contentSourceMode = contentSource,
            streamingQuality = streamPreset,
            downloadQuality = downloadPreset,
            wifiOnlyDownloads = prefs[Keys.WIFI_ONLY_DOWNLOADS] ?: AppConfig.DEFAULT_WIFI_ONLY_DOWNLOADS,
            maxBitrateKbps = prefs[Keys.MAX_BITRATE] ?: streamPreset.maxBitrateKbps,
            countryCode = prefs[Keys.COUNTRY_CODE] ?: AppConfig.DEFAULT_COUNTRY_CODE,
            preferOpus = prefs[Keys.PREFER_OPUS] ?: streamPreset.preferOpus,
            skipSilence = prefs[Keys.SKIP_SILENCE] ?: false,
            volumeNormalization = prefs[Keys.VOLUME_NORMALIZATION] ?: AppConfig.DEFAULT_VOLUME_NORMALIZATION,
            crossfadeSeconds = prefs[Keys.CROSSFADE_SECONDS] ?: AppConfig.DEFAULT_CROSSFADE_SECONDS,
            showQualityBadge = prefs[Keys.SHOW_QUALITY_BADGE] ?: true,
            autoFetchLyrics = prefs[Keys.AUTO_FETCH_LYRICS] ?: true,
            cooldownHours = prefs[Keys.COOLDOWN_HOURS] ?: 3,
            downloadTreeUri = prefs[Keys.DOWNLOAD_TREE_URI].orEmpty(),
            downloadLocationLabel = prefs[Keys.DOWNLOAD_LOCATION_LABEL]
                ?.takeIf { it.isNotBlank() }
                ?: LocalAudioStorage.DEFAULT_LOCATION_LABEL,
            collectionViewMode = CollectionViewMode.fromKey(
                prefs[Keys.COLLECTION_VIEW_MODE] ?: AppConfig.DEFAULT_COLLECTION_VIEW_MODE_KEY
            ),
            homeCachePrunedOfficialV1 = prefs[Keys.HOME_CACHE_PRUNED_OFFICIAL_V1] ?: false,
            accentThemeMode = com.cadence.music.data.model.AccentThemeMode.fromKey(prefs[Keys.ACCENT_THEME_MODE])
        )
    }

    suspend fun setDarkMode(enabled: Boolean) {
        context.cadenceDataStore.edit { it[Keys.DARK_MODE] = enabled }
    }

    suspend fun setAutoplayEnabled(enabled: Boolean) {
        context.cadenceDataStore.edit { it[Keys.AUTOPLAY] = enabled }
    }

    suspend fun setContentSourceMode(mode: ContentSourceMode) {
        context.cadenceDataStore.edit { it[Keys.CONTENT_SOURCE] = mode.name }
    }

    suspend fun setStreamingQuality(preset: AudioQualityPreset) {
        context.cadenceDataStore.edit {
            it[Keys.STREAMING_QUALITY] = preset.name
            it[Keys.PREFER_OPUS] = preset.preferOpus
            it[Keys.MAX_BITRATE] = preset.maxBitrateKbps
        }
    }

    suspend fun setDownloadQuality(preset: AudioQualityPreset) {
        context.cadenceDataStore.edit { it[Keys.DOWNLOAD_QUALITY] = preset.name }
    }

    suspend fun setWifiOnlyDownloads(enabled: Boolean) {
        context.cadenceDataStore.edit { it[Keys.WIFI_ONLY_DOWNLOADS] = enabled }
    }

    suspend fun setMaxBitrateKbps(kbps: Int) {
        context.cadenceDataStore.edit { it[Keys.MAX_BITRATE] = kbps }
    }

    suspend fun setPreferOpus(prefer: Boolean) {
        context.cadenceDataStore.edit { it[Keys.PREFER_OPUS] = prefer }
    }

    suspend fun setCountryCode(code: String) {
        context.cadenceDataStore.edit { it[Keys.COUNTRY_CODE] = code }
    }

    suspend fun setSkipSilence(enabled: Boolean) {
        context.cadenceDataStore.edit { it[Keys.SKIP_SILENCE] = enabled }
    }

    suspend fun setVolumeNormalization(enabled: Boolean) {
        context.cadenceDataStore.edit { it[Keys.VOLUME_NORMALIZATION] = enabled }
    }

    suspend fun setCrossfadeSeconds(seconds: Int) {
        context.cadenceDataStore.edit { it[Keys.CROSSFADE_SECONDS] = seconds.coerceIn(0, 12) }
    }

    suspend fun setShowQualityBadge(enabled: Boolean) {
        context.cadenceDataStore.edit { it[Keys.SHOW_QUALITY_BADGE] = enabled }
    }

    suspend fun setAutoFetchLyrics(enabled: Boolean) {
        context.cadenceDataStore.edit { it[Keys.AUTO_FETCH_LYRICS] = enabled }
    }

    suspend fun setCooldownHours(hours: Int) {
        context.cadenceDataStore.edit { it[Keys.COOLDOWN_HOURS] = hours.coerceIn(0, 24) }
    }

    suspend fun setDownloadLocation(treeUri: String, label: String) {
        context.cadenceDataStore.edit {
            it[Keys.DOWNLOAD_TREE_URI] = treeUri
            it[Keys.DOWNLOAD_LOCATION_LABEL] = label.ifBlank { LocalAudioStorage.DEFAULT_LOCATION_LABEL }
        }
    }

    suspend fun clearDownloadLocation() {
        context.cadenceDataStore.edit {
            it.remove(Keys.DOWNLOAD_TREE_URI)
            it.remove(Keys.DOWNLOAD_LOCATION_LABEL)
        }
    }

    suspend fun setCollectionViewMode(mode: CollectionViewMode) {
        context.cadenceDataStore.edit { it[Keys.COLLECTION_VIEW_MODE] = mode.name }
    }

    suspend fun setHomeCachePrunedOfficialV1(done: Boolean) {
        context.cadenceDataStore.edit { it[Keys.HOME_CACHE_PRUNED_OFFICIAL_V1] = done }
    }

    suspend fun setAccentThemeMode(mode: com.cadence.music.data.model.AccentThemeMode) {
        context.cadenceDataStore.edit { it[Keys.ACCENT_THEME_MODE] = mode.name }
    }

    suspend fun saveResumePlaybackSnapshot(snapshot: ResumePlaybackSnapshot) {
        context.cadenceDataStore.edit {
            it[Keys.RESUME_PLAYBACK_SNAPSHOT] = snapshot.toJson()
        }
    }

    suspend fun readResumePlaybackSnapshot(): ResumePlaybackSnapshot? {
        val raw = context.cadenceDataStore.data.first()[Keys.RESUME_PLAYBACK_SNAPSHOT]
        return ResumePlaybackSnapshot.fromJson(raw)
    }

    suspend fun clearResumePlaybackSnapshot() {
        context.cadenceDataStore.edit { it.remove(Keys.RESUME_PLAYBACK_SNAPSHOT) }
    }

    suspend fun saveTabRefreshState(
        tabKey: String,
        generation: Int,
        serializedIds: String
    ) {
        suspendRunCatching {
            context.cadenceDataStore.edit { prefs ->
                if (tabKey == "home") {
                    prefs[Keys.HOME_REFRESH_GEN] = generation
                    prefs[Keys.HOME_RECENT_SHOWN_IDS] = serializedIds
                } else {
                    prefs[Keys.NEW_REFRESH_GEN] = generation
                    prefs[Keys.NEW_RECENT_SHOWN_IDS] = serializedIds
                }
            }
        }
    }

    suspend fun readTabRefreshState(tabKey: String): Pair<Int, List<String>> = suspendRunCatching {
        val prefs = context.cadenceDataStore.data.first()
        val gen = if (tabKey == "home") prefs[Keys.HOME_REFRESH_GEN] ?: 0 else prefs[Keys.NEW_REFRESH_GEN] ?: 0
        val raw = if (tabKey == "home") prefs[Keys.HOME_RECENT_SHOWN_IDS] else prefs[Keys.NEW_RECENT_SHOWN_IDS]
        gen to com.cadence.music.data.recommender.BoundedIdRingBuffer.deserialize(raw)
    }.getOrDefault(0 to emptyList())

    suspend fun clearTabRefreshStates() {
        suspendRunCatching {
            context.cadenceDataStore.edit { prefs ->
                prefs.remove(Keys.HOME_REFRESH_GEN)
                prefs.remove(Keys.HOME_RECENT_SHOWN_IDS)
                prefs.remove(Keys.NEW_REFRESH_GEN)
                prefs.remove(Keys.NEW_RECENT_SHOWN_IDS)
            }
        }
    }
}
