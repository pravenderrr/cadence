package com.cadence.music.data.network

import com.cadence.music.config.AppConfig
import okhttp3.ConnectionPool
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.Dispatcher
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request
import org.schabi.newpipe.extractor.downloader.Response
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * Shared OkHttp network stack used across:
 * 1) NewPipeExtractor (OkHttpDownloader)
 * 2) ExoPlayer (OkHttpDataSource.Factory)
 * 3) LRCLIB LyricsRepository
 * 4) Coil 3 (OkHttpNetworkFetcherFactory)
 *
 * Sharing one client + consistent browser User-Agent and consent cookies
 * prevents YouTube CDN HTTP 403 mismatches and reuses connection pools.
 */
class OkHttpDownloader private constructor(
    val okHttpClient: OkHttpClient
) : Downloader() {

    private val dynamicCookies = ConcurrentHashMap<String, String>()

    fun setCookies(key: String, cookie: String) {
        dynamicCookies[key] = cookie
    }

    fun getCookies(url: String): String {
        val host = runCatching { java.net.URI(url).host.orEmpty() }.getOrDefault("")
        if (!isYouTubeHost(host)) return ""
        val parts = mutableListOf(AppConfig.YOUTUBE_CONSENT_COOKIE)
        dynamicCookies.values.forEach { if (it.isNotBlank()) parts.add(it) }
        return parts.joinToString("; ")
    }

    @Throws(IOException::class, ReCaptchaException::class)
    override fun execute(request: Request): Response {
        val httpMethod = request.httpMethod()
        val url = request.url()
        val headers = request.headers()
        val dataToSend = request.dataToSend()

        val requestBody: RequestBody? = when {
            dataToSend != null -> dataToSend.toRequestBody(
                contentType = headers["Content-Type"]?.firstOrNull()?.toMediaTypeOrNull()
                    ?: "application/json; charset=utf-8".toMediaTypeOrNull()
            )
            httpMethod.equals("POST", ignoreCase = true) -> ByteArray(0).toRequestBody(null)
            else -> null
        }

        val builder = okhttp3.Request.Builder()
            .method(httpMethod, requestBody)
            .url(url)

        headers.forEach { (headerName, headerValues) ->
            builder.removeHeader(headerName)
            headerValues.forEach { value ->
                builder.addHeader(headerName, value)
            }
        }

        okHttpClient.newCall(builder.build()).execute().use { response ->
            if (response.code == 429) {
                throw ReCaptchaException("reCaptcha Challenge requested", url)
            }

            val bodyString = response.body?.string() ?: ""
            val latestUrl = response.request.url.toString()

            return Response(
                response.code,
                response.message,
                response.headers.toMultimap(),
                bodyString,
                latestUrl
            )
        }
    }

    companion object {
        private const val MAX_COOKIE_HOSTS = 32
        private const val MAX_COOKIES_PER_HOST = 40
        private val PROTECTED_COOKIE_NAMES = setOf("CONSENT", "SOCS")

        internal fun isYouTubeHost(host: String): Boolean {
            if (host.isBlank()) return false
            val h = host.lowercase()
            return h == "youtube.com" || h.endsWith(".youtube.com") ||
                h == "googlevideo.com" || h.endsWith(".googlevideo.com") ||
                h == "youtu.be" || h.endsWith(".youtu.be")
        }

        fun createShared(): OkHttpDownloader {
            val memoryCookies = ConcurrentHashMap<String, MutableList<Cookie>>()
            val dynamicCookiesRef = java.util.concurrent.atomic.AtomicReference<ConcurrentHashMap<String, String>?>(null)

            val cookieJar = object : CookieJar {
                override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
                    val host = url.host
                    if (memoryCookies.size >= MAX_COOKIE_HOSTS && !memoryCookies.containsKey(host)) {
                        val evictKey = memoryCookies.keys.firstOrNull { !isYouTubeHost(it) }
                        if (evictKey != null) memoryCookies.remove(evictKey)
                    }
                    val existing = memoryCookies.getOrPut(host) { mutableListOf() }
                    synchronized(existing) {
                        cookies.forEach { incoming ->
                            existing.removeAll { it.name == incoming.name }
                            existing.add(incoming)
                        }
                        if (existing.size > MAX_COOKIES_PER_HOST) {
                            val protected = existing.filter { it.name in PROTECTED_COOKIE_NAMES }
                            val others = existing
                                .filterNot { it.name in PROTECTED_COOKIE_NAMES }
                                .takeLast((MAX_COOKIES_PER_HOST - protected.size).coerceAtLeast(0))
                            existing.clear()
                            existing.addAll(protected)
                            existing.addAll(others)
                        }
                    }
                }

                override fun loadForRequest(url: HttpUrl): List<Cookie> {
                    if (!isYouTubeHost(url.host)) return emptyList()
                    val now = System.currentTimeMillis()
                    return memoryCookies[url.host]?.let { list ->
                        synchronized(list) {
                            list.removeAll { it.expiresAt < now && it.name !in PROTECTED_COOKIE_NAMES }
                            list.toList()
                        }
                    } ?: emptyList()
                }
            }

            val client = OkHttpClient.Builder()
                .connectTimeout(AppConfig.HTTP_CONNECT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .readTimeout(AppConfig.HTTP_READ_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .writeTimeout(AppConfig.HTTP_WRITE_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .followRedirects(true)
                .followSslRedirects(true)
                .retryOnConnectionFailure(true)
                .cookieJar(cookieJar)
                .addInterceptor { chain ->
                    val original = chain.request()
                    val reqBuilder = original.newBuilder()
                    if (original.header("User-Agent") == null) {
                        reqBuilder.header("User-Agent", AppConfig.USER_AGENT)
                    }
                    if (original.header("Accept-Language") == null) {
                        reqBuilder.header("Accept-Language", AppConfig.ACCEPT_LANGUAGE)
                    }
                    // Single source of truth: cookies are injected strictly for YouTube/GoogleVideo hosts.
                    val host = original.url.host
                    if (original.header("Cookie") == null && isYouTubeHost(host)) {
                        val parts = mutableListOf(AppConfig.YOUTUBE_CONSENT_COOKIE)
                        dynamicCookiesRef.get()?.values?.forEach { if (it.isNotBlank()) parts.add(it) }
                        reqBuilder.header("Cookie", parts.joinToString("; "))
                    }
                    chain.proceed(reqBuilder.build())
                }
                .build()

            return OkHttpDownloader(client).also {
                dynamicCookiesRef.set(it.dynamicCookies)
            }
        }

        /**
         * Dedicated media-download client tuned for parallel byte-range transfers:
         * larger ConnectionPool and per-host concurrency (12 vs OkHttp default 5),
         * generous read timeout, no injected mismatched headers/cookies.
         */
        fun createDownloadClient(): OkHttpClient {
            val dispatcher = Dispatcher().apply {
                maxRequests = AppConfig.DOWNLOAD_MAX_REQUESTS
                maxRequestsPerHost = AppConfig.DOWNLOAD_MAX_REQUESTS_PER_HOST
            }
            val pool = ConnectionPool(
                AppConfig.DOWNLOAD_POOL_MAX_IDLE,
                AppConfig.DOWNLOAD_POOL_KEEP_ALIVE_MINUTES,
                TimeUnit.MINUTES
            )
            return OkHttpClient.Builder()
                .dispatcher(dispatcher)
                .connectionPool(pool)
                .connectTimeout(AppConfig.HTTP_CONNECT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .readTimeout(AppConfig.DOWNLOAD_READ_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .writeTimeout(AppConfig.HTTP_WRITE_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .followRedirects(true)
                .followSslRedirects(true)
                .retryOnConnectionFailure(true)
                .build()
        }
    }
}
