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
import kotlinx.coroutines.withContext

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

    suspend fun extractFor(
        context: Context,
        artworkUrl: String,
        defaultVibrant: Int,
        defaultDarkVibrant: Int,
        defaultDarkMuted: Int
    ): PaletteColors? {
        if (artworkUrl.isBlank()) return null
        cache.get(artworkUrl)?.let { return it }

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

        val raw = bitmap ?: return null
        return withContext(Dispatchers.Default) {
            val safe = if (raw.config == Bitmap.Config.ARGB_8888) {
                raw
            } else {
                raw.copy(Bitmap.Config.ARGB_8888, false)
            }
            val scaled = downsampleIfNeeded(safe, AppConfig.PALETTE_MAX_BITMAP_DIM)
            val palette = Palette.from(scaled).clearFilters().generate()
            val colors = PaletteColors(
                vibrant = palette.getVibrantColor(palette.getDominantColor(defaultVibrant)),
                darkVibrant = palette.getDarkVibrantColor(palette.getDarkMutedColor(defaultDarkVibrant)),
                darkMuted = palette.getDarkMutedColor(defaultDarkMuted)
            )
            cache.put(artworkUrl, colors)
            colors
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
