package com.cadence.music.player

import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.FileDataSource
import androidx.media3.datasource.TransferListener
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.datasource.okhttp.OkHttpDataSource
import com.cadence.music.config.AppConfig
import com.cadence.music.data.network.OkHttpDownloader
import java.io.File

/**
 * Process-wide singleton owner of Cadence's 300 MB streaming LRU [SimpleCache].
 * Separate directory (`cacheDir/cadence_stream_cache`) from permanent offline downloads
 * (`filesDir/offline_downloads`) so LRU eviction never touches saved offline songs.
 *
 * Sharing one [SimpleCache] instance prevents Media3's single-folder IllegalStateException
 * when both [CadencePlaybackService] and [QueuePreloader] read/write concurrently.
 */
@OptIn(UnstableApi::class)
class StreamCacheProvider(
    context: Context,
    private val okHttpDownloader: OkHttpDownloader
) {
    private val appContext = context.applicationContext
    private val cacheLock = Any()

    @Volatile
    private var simpleCache: SimpleCache? = null

    @Volatile
    private var databaseProvider: StandaloneDatabaseProvider? = null

    fun getCache(): SimpleCache {
        simpleCache?.let { return it }
        return synchronized(cacheLock) {
            simpleCache ?: run {
                val cacheDir = File(appContext.cacheDir, AppConfig.STREAM_CACHE_DIR_NAME).apply {
                    if (!exists()) mkdirs()
                }
                val dbProvider = StandaloneDatabaseProvider(appContext)
                databaseProvider = dbProvider
                val evictor = LeastRecentlyUsedCacheEvictor(AppConfig.STREAM_CACHE_MAX_BYTES)
                SimpleCache(cacheDir, evictor, dbProvider).also { simpleCache = it }
            }
        }
    }

    private fun buildOkHttpUpstreamFactory(): OkHttpDataSource.Factory =
        OkHttpDataSource.Factory(okHttpDownloader.okHttpClient)
            .setUserAgent(AppConfig.USER_AGENT)
            .setDefaultRequestProperties(
                mapOf(
                    "Accept-Language" to AppConfig.ACCEPT_LANGUAGE,
                    "Cookie" to AppConfig.YOUTUBE_CONSENT_COOKIE
                )
            )

    /**
     * Read/write [CacheDataSource] for [QueuePreloader] (`CacheWriter`).
     */
    fun createPreloadCacheDataSource(): CacheDataSource =
        CacheDataSource.Factory()
            .setCache(getCache())
            .setUpstreamDataSourceFactory(buildOkHttpUpstreamFactory())
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
            .createDataSource()

    /**
     * Hybrid [DataSource.Factory] for ExoPlayer:
     * - `file://` URIs (permanent offline downloads) go straight to [FileDataSource]
     *   with ZERO network calls and ZERO cache duplication.
     * - `http://` / `https://` URIs route through the shared 300 MB [SimpleCache]
     *   keyed by `customCacheKey = trackId`.
     */
    fun createPlaybackDataSourceFactory(): DataSource.Factory {
        val okHttpFactory = buildOkHttpUpstreamFactory()
        val cacheFactory = CacheDataSource.Factory()
            .setCache(getCache())
            .setUpstreamDataSourceFactory(okHttpFactory)
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
        val defaultFactory = DefaultDataSource.Factory(appContext, cacheFactory)

        return DataSource.Factory {
            val fileDataSource = FileDataSource()
            val cacheDataSource = defaultFactory.createDataSource()
            object : DataSource {
                private var active: DataSource = cacheDataSource

                override fun addTransferListener(transferListener: TransferListener) {
                    fileDataSource.addTransferListener(transferListener)
                    cacheDataSource.addTransferListener(transferListener)
                }

                override fun open(dataSpec: DataSpec): Long {
                    val scheme = dataSpec.uri.scheme?.lowercase()
                    active = if (scheme == "file" || scheme == "content") {
                        fileDataSource
                    } else {
                        cacheDataSource
                    }
                    return active.open(dataSpec)
                }

                override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
                    active.read(buffer, offset, length)

                override fun getUri(): Uri? = active.uri

                override fun getResponseHeaders(): Map<String, List<String>> = active.responseHeaders

                override fun close() {
                    active.close()
                }
            }
        }
    }

    fun isPrefixCached(trackId: String, minBytes: Long = AppConfig.PRELOAD_SEGMENT_BYTES / 2): Boolean =
        runCatching {
            val cache = getCache()
            cache.getCachedBytes(trackId, 0L, AppConfig.PRELOAD_SEGMENT_BYTES) >= minBytes
        }.getOrDefault(false)

    fun release() {
        synchronized(cacheLock) {
            runCatching { simpleCache?.release() }
            simpleCache = null
            databaseProvider = null
        }
    }
}
