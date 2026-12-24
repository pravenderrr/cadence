package com.cadence.music.util

import android.content.Context
import android.graphics.Bitmap
import android.util.LruCache
import androidx.palette.graphics.Palette
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import com.cadence.music.config.AppConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

data class PaletteColors(
    val vibrant: Int,
    val darkVibrant: Int,
    val darkMuted: Int
)

/**
 * In-memory LRU palette cache extracting colors strictly on Dispatchers.Default
 * from downsampled bitmaps to preserve 120Hz UI smoothness.
 */
object PaletteCache {
    private val cache = LruCache<String, PaletteColors>(AppConfig.PALETTE_LRU_CACHE_SIZE)
    private val inFlightLocks = ConcurrentHashMap<String, Mutex>()

    suspend fun extractFor(
        context: Context,
        artworkUrl: String,
        defaultVibrant: Int,
        defaultDarkVibrant: Int,
        defaultDarkMuted: Int
    ): PaletteColors? {
        if (artworkUrl.isBlank()) return null
        cache.get(artworkUrl)?.let { return it }

        val mutex = inFlightLocks.computeIfAbsent(artworkUrl) { Mutex() }
        return mutex.withLock {
            try {
                cache.get(artworkUrl)?.let { return@withLock it }

                val candidates = ArtworkUrlHelper.candidates(artworkUrl)
                val loader = SingletonImageLoader.get(context)
                var bitmap: Bitmap? = null

                for (candidate in candidates) {
                    val request = ImageRequest.Builder(context)
                        .data(candidate)
                        .size(AppConfig.PALETTE_MAX_BITMAP_DIM, AppConfig.PALETTE_MAX_BITMAP_DIM)
                        .allowHardware(false)
                        .build()
                    val result = runCatching { loader.execute(request) }.getOrNull()
                    if (result is SuccessResult) {
                        bitmap = result.image.toBitmap()
                        break
                    }
                }

                val raw = bitmap ?: return@withLock null
                withContext(Dispatchers.Default) {
                    var copied: Bitmap? = null
                    var scaled: Bitmap? = null
                    try {
                        val safe = if (raw.config == Bitmap.Config.ARGB_8888) {
                            raw
                        } else {
                            raw.copy(Bitmap.Config.ARGB_8888, false).also { copied = it }
                        }
                        val target = downsampleIfNeeded(safe, AppConfig.PALETTE_MAX_BITMAP_DIM)
                        if (target !== safe && target !== raw) {
                            scaled = target
                        }
                        val palette = Palette.from(target).clearFilters().generate()
                        val colors = PaletteColors(
                            vibrant = palette.getVibrantColor(palette.getDominantColor(defaultVibrant)),
                            darkVibrant = palette.getDarkVibrantColor(palette.getDarkMutedColor(defaultDarkVibrant)),
                            darkMuted = palette.getDarkMutedColor(defaultDarkMuted)
                        )
                        cache.put(artworkUrl, colors)
                        colors
                    } finally {
                        // Never recycle `raw` (owned by Coil's memory cache).
                        val ownedScaled = scaled
                        if (ownedScaled != null && ownedScaled !== raw && ownedScaled !== copied && !ownedScaled.isRecycled) {
                            ownedScaled.recycle()
                        }
                        val ownedCopy = copied
                        if (ownedCopy != null && ownedCopy !== raw && !ownedCopy.isRecycled) {
                            ownedCopy.recycle()
                        }
                    }
                }
            } finally {
                inFlightLocks.remove(artworkUrl, mutex)
            }
        }
    }

    private fun downsampleIfNeeded(source: Bitmap, maxDim: Int): Bitmap {
        val largest = maxOf(source.width, source.height)
        if (largest <= maxDim || source.width <= 0 || source.height <= 0) return source
        val scale = maxDim.toFloat() / largest.toFloat()
        val w = (source.width * scale).toInt().coerceAtLeast(1)
        val h = (source.height * scale).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(source, w, h, true)
    }
}
