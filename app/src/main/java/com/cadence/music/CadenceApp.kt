package com.cadence.music

import android.app.Application
import android.content.Context
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.disk.DiskCache
import coil3.memory.MemoryCache
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.crossfade
import com.cadence.music.config.AppConfig
import com.cadence.music.data.download.OfflineDownloadManager
import com.cadence.music.data.local.CadenceDatabase
import com.cadence.music.data.local.PreferencesManager
import com.cadence.music.data.network.LyricsRepository
import com.cadence.music.data.network.NewPipeMusicRepository
import com.cadence.music.data.network.OkHttpDownloader
import com.cadence.music.data.recommender.RecommendationEngine
import com.cadence.music.player.PlaybackActionBridge
import com.cadence.music.player.PlayerController
import com.cadence.music.player.QueuePreloader
import com.cadence.music.player.StreamCacheProvider
import android.content.pm.ApplicationInfo
import com.cadence.music.util.NetworkMonitor
import com.cadence.music.util.TrackContentFilter
import okio.Path.Companion.toOkioPath

/**
 * Manual Dependency Injection container owned by CadenceApp (zero Hilt boilerplate).
 * Shares one OkHttpClient across NewPipeExtractor, ExoPlayer, OfflineDownloadManager,
 * LRCLIB, and Coil 3, and owns the singleton 300 MB streaming SimpleCache.
 */
class AppContainer(context: Context) {
    val appContext: Context = context.applicationContext

    val okHttpDownloader: OkHttpDownloader by lazy { OkHttpDownloader.createShared() }
    val preferencesManager: PreferencesManager by lazy { PreferencesManager(appContext) }
    val networkMonitor: NetworkMonitor by lazy { NetworkMonitor(appContext) }
    val database: CadenceDatabase by lazy { CadenceDatabase.build(appContext) }
    val dao by lazy { database.cadenceDao() }

    val musicRepository: NewPipeMusicRepository by lazy {
        NewPipeMusicRepository(okHttpDownloader)
    }

    val lyricsRepository: LyricsRepository by lazy {
        LyricsRepository(okHttpDownloader.okHttpClient, dao)
    }

    val recommendationEngine: RecommendationEngine by lazy {
        RecommendationEngine(database, dao)
    }

    val streamCacheProvider: StreamCacheProvider by lazy {
        StreamCacheProvider(appContext, okHttpDownloader)
    }

    val queuePreloader: QueuePreloader by lazy {
        QueuePreloader(
            context = appContext,
            dao = dao,
            musicRepository = musicRepository,
            lyricsRepository = lyricsRepository,
            preferencesManager = preferencesManager,
            streamCacheProvider = streamCacheProvider
        )
    }

    val playbackActionBridge: PlaybackActionBridge by lazy { PlaybackActionBridge() }

    val downloadHttpClient by lazy { OkHttpDownloader.createDownloadClient() }

    val downloadManager: OfflineDownloadManager by lazy {
        OfflineDownloadManager(
            context = appContext,
            dao = dao,
            musicRepository = musicRepository,
            lyricsRepository = lyricsRepository,
            okHttpClient = okHttpDownloader.okHttpClient,
            preferencesManager = preferencesManager,
            networkMonitor = networkMonitor,
            downloadHttpClient = downloadHttpClient
        )
    }

    val playerController: PlayerController by lazy {
        PlayerController(
            context = appContext,
            dao = dao,
            musicRepository = musicRepository,
            lyricsRepository = lyricsRepository,
            recommendationEngine = recommendationEngine,
            preferencesManager = preferencesManager,
            queuePreloader = queuePreloader,
            networkMonitor = networkMonitor,
            playbackActionBridge = playbackActionBridge
        )
    }

    fun release() {
        playerController.release()
        queuePreloader.release()
        downloadManager.release()
        networkMonitor.unregister()
        streamCacheProvider.release()
    }
}

class CadenceApp : Application(), SingletonImageLoader.Factory {

    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        TrackContentFilter.debugLoggingEnabled =
            (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
        container = AppContainer(this)
    }

    override fun newImageLoader(context: Context): ImageLoader {
        return ImageLoader.Builder(context)
            .components {
                add(
                    OkHttpNetworkFetcherFactory(
                        callFactory = { container.okHttpDownloader.okHttpClient }
                    )
                )
            }
            .memoryCache {
                MemoryCache.Builder()
                    .maxSizePercent(context, AppConfig.COIL_MEMORY_CACHE_PERCENT)
                    .build()
            }
            .diskCache {
                DiskCache.Builder()
                    .directory(context.cacheDir.resolve("coil3_image_cache").toOkioPath())
                    .maxSizeBytes(AppConfig.COIL_DISK_CACHE_BYTES)
                    .build()
            }
            .crossfade(true)
            .build()
    }
}
