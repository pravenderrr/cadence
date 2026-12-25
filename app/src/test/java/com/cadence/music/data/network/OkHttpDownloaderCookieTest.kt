package com.cadence.music.data.network

import com.cadence.music.config.AppConfig
import okhttp3.Cookie
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OkHttpDownloaderCookieTest {

    @Test
    fun consentCookiesPreservedAfterSetCookieAndScopedToYouTubeHosts() {
        val downloader = OkHttpDownloader.createShared()
        val cookieJar = downloader.okHttpClient.cookieJar

        val ytUrl = "https://music.youtube.com/youtubei/v1/browse".toHttpUrl()
        val expectedConsent = OkHttpDownloader.parseCookies(AppConfig.YOUTUBE_CONSENT_COOKIE, ytUrl)
            .associate { it.name to it.value }

        val incoming = listOf(
            Cookie.parse(ytUrl, "CONSENT=REJECTED; Path=/; Domain=music.youtube.com")!!,
            Cookie.parse(ytUrl, "SOCS=BAD; Path=/; Domain=music.youtube.com")!!,
            Cookie.parse(ytUrl, "PREF=tz=UTC&hl=en; Path=/; Domain=music.youtube.com")!!
        )
        cookieJar.saveFromResponse(ytUrl, incoming)
        downloader.setCookies("session", "SAPISIDHASH=abc123")

        val loadedYt = cookieJar.loadForRequest(ytUrl).associate { it.name to it.value }
        assertEquals(expectedConsent["CONSENT"], loadedYt["CONSENT"])
        assertEquals(expectedConsent["SOCS"], loadedYt["SOCS"])
        assertEquals("tz=UTC&hl=en", loadedYt["PREF"])
        assertEquals("abc123", loadedYt["SAPISIDHASH"])

        val googleVideoUrl = "https://rr1---sn-abc.googlevideo.com/videoplayback".toHttpUrl()
        val loadedGVideo = cookieJar.loadForRequest(googleVideoUrl).associate { it.name to it.value }
        assertEquals(expectedConsent["CONSENT"], loadedGVideo["CONSENT"])
        assertEquals(expectedConsent["SOCS"], loadedGVideo["SOCS"])
        assertEquals("abc123", loadedGVideo["SAPISIDHASH"])

        // Non-YouTube hosts must never receive YouTube consent or dynamic cookies.
        val lrclibUrl = "https://lrclib.net/api/get".toHttpUrl()
        val artworkUrl = "https://lh3.googleusercontent.com/cover=w544-h544".toHttpUrl()
        assertTrue(cookieJar.loadForRequest(lrclibUrl).isEmpty())
        assertTrue(cookieJar.loadForRequest(artworkUrl).isEmpty())
    }
}
