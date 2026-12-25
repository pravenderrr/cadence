package com.cadence.music.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class YouTubeLinkParserTest {

    @Test
    fun parsesShortAndStandardTrackLinksFromSharedText() {
        val fromShort = YouTubeLinkParser.parseFromSharedText(
            "Check out this song: https://youtu.be/dQw4w9WgXcQ?si=abc123"
        )
        assertTrue(fromShort is ParsedYouTubeLink.TrackLink)
        assertEquals("dQw4w9WgXcQ", (fromShort as ParsedYouTubeLink.TrackLink).videoId)

        val fromMusic = YouTubeLinkParser.parseUrl(
            "https://music.youtube.com/watch?v=abcDEF12345&list=RDAMVMabcDEF12345"
        )
        assertTrue(fromMusic is ParsedYouTubeLink.TrackLink)
        assertEquals("abcDEF12345", (fromMusic as ParsedYouTubeLink.TrackLink).videoId)

        val fromShorts = YouTubeLinkParser.parseUrl("https://www.youtube.com/shorts/1234567890a")
        assertTrue(fromShorts is ParsedYouTubeLink.TrackLink)
        assertEquals("1234567890a", (fromShorts as ParsedYouTubeLink.TrackLink).videoId)
    }

    @Test
    fun parsesPlaylistAndChannelLinks() {
        val playlist = YouTubeLinkParser.parseUrl(
            "https://music.youtube.com/playlist?list=PL1234567890ABCDEF"
        )
        assertTrue(playlist is ParsedYouTubeLink.PlaylistLink)
        assertEquals("PL1234567890ABCDEF", (playlist as ParsedYouTubeLink.PlaylistLink).playlistId)

        val handle = YouTubeLinkParser.parseUrl("https://www.youtube.com/@Cadence_Artist")
        assertTrue(handle is ParsedYouTubeLink.ChannelLink)
        assertEquals("Cadence Artist", (handle as ParsedYouTubeLink.ChannelLink).displayHint)

        val channel = YouTubeLinkParser.parseUrl("https://youtube.com/channel/UC12345")
        assertTrue(channel is ParsedYouTubeLink.ChannelLink)
        assertEquals("https://www.youtube.com/channel/UC12345", (channel as ParsedYouTubeLink.ChannelLink).channelUrl)
    }

    @Test
    fun rejectsNonYouTubeHostsAndInvalidUrls() {
        assertNull(YouTubeLinkParser.parseUrl("https://evil.example/watch?v=dQw4w9WgXcQ"))
        assertNull(YouTubeLinkParser.parseUrl("https://notyoutube.com/watch?v=dQw4w9WgXcQ"))
        assertNull(YouTubeLinkParser.parseFromSharedText("not a link at all"))
        assertNull(YouTubeLinkParser.parseUrl("javascript:alert(1)"))
        assertNull(YouTubeLinkParser.parseUrl(""))
        assertNull(YouTubeLinkParser.parseUrl(null))
    }

    @Test
    fun parsesTrailingSlashWatchLiveEmbedPunctuationAndEncodedParams() {
        val watchSlash = YouTubeLinkParser.parseUrl("https://www.youtube.com/watch/?v=abcDEF12345")
        assertTrue(watchSlash is ParsedYouTubeLink.TrackLink)
        assertEquals("abcDEF12345", (watchSlash as ParsedYouTubeLink.TrackLink).videoId)

        val live = YouTubeLinkParser.parseUrl("https://www.youtube.com/live/1234567890a?feature=share")
        assertTrue(live is ParsedYouTubeLink.TrackLink)
        assertEquals("1234567890a", (live as ParsedYouTubeLink.TrackLink).videoId)

        val embed = YouTubeLinkParser.parseUrl("https://www.youtube.com/embed/dQw4w9WgXcQ")
        assertTrue(embed is ParsedYouTubeLink.TrackLink)
        assertEquals("dQw4w9WgXcQ", (embed as ParsedYouTubeLink.TrackLink).videoId)

        val trailingColon = YouTubeLinkParser.parseFromSharedText("Listen here https://youtu.be/dQw4w9WgXcQ:")
        assertTrue(trailingColon is ParsedYouTubeLink.TrackLink)
        assertEquals("dQw4w9WgXcQ", (trailingColon as ParsedYouTubeLink.TrackLink).videoId)

        val trailingSmartDouble = YouTubeLinkParser.parseUrl("https://youtu.be/dQw4w9WgXcQ\u201D")
        assertTrue(trailingSmartDouble is ParsedYouTubeLink.TrackLink)
        assertEquals("dQw4w9WgXcQ", (trailingSmartDouble as ParsedYouTubeLink.TrackLink).videoId)

        val trailingSmartSingle = YouTubeLinkParser.parseUrl("https://youtu.be/dQw4w9WgXcQ\u2019")
        assertTrue(trailingSmartSingle is ParsedYouTubeLink.TrackLink)
        assertEquals("dQw4w9WgXcQ", (trailingSmartSingle as ParsedYouTubeLink.TrackLink).videoId)

        val encodedPlaylist = YouTubeLinkParser.parseUrl(
            "https://music.youtube.com/playlist?list=PL_1234%2D5678"
        )
        assertTrue(encodedPlaylist is ParsedYouTubeLink.PlaylistLink)
        assertEquals("PL_1234-5678", (encodedPlaylist as ParsedYouTubeLink.PlaylistLink).playlistId)

        val duplicateParam = YouTubeLinkParser.parseUrl(
            "https://www.youtube.com/watch?v=&v=abcDEF12345&v=zzzzzzzzzzz"
        )
        assertTrue(duplicateParam is ParsedYouTubeLink.TrackLink)
        assertEquals("abcDEF12345", (duplicateParam as ParsedYouTubeLink.TrackLink).videoId)
    }
}
