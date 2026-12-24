package com.cadence.music.player

import androidx.media3.common.Player
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackTransitionStateTest {

    @Test
    fun artScaleStaysExpandedWhilePlayingIntentActiveEvenWhenBufferingOrExtracting() {
        val isExpanded = PlaybackTransitionState.deriveIsArtExpanded(
            playWhenReady = true,
            isUserPaused = false
        )
        assertTrue(isExpanded)
        assertEquals(1.0f, PlaybackTransitionState.deriveAlbumArtScale(isExpanded), 0.0001f)

        // Buffering / extracting still hold progress while art remains expanded.
        assertTrue(
            PlaybackTransitionState.shouldHoldProgress(
                isExtracting = true,
                isCrossfading = false,
                playbackState = Player.STATE_BUFFERING,
                activeMediaId = "track_1",
                currentTrackId = "track_1",
                transitionToken = 1L,
                appliedTransitionToken = 1L,
                readyTransitionToken = 0L
            )
        )
    }

    @Test
    fun artScaleShrinksOnlyWhenPausedOrUserPaused() {
        assertFalse(
            PlaybackTransitionState.deriveIsArtExpanded(
                playWhenReady = false,
                isUserPaused = true
            )
        )
        assertEquals(
            0.88f,
            PlaybackTransitionState.deriveAlbumArtScale(
                PlaybackTransitionState.deriveIsArtExpanded(playWhenReady = false, isUserPaused = true)
            ),
            0.0001f
        )
        assertFalse(
            PlaybackTransitionState.deriveIsArtExpanded(
                playWhenReady = true,
                isUserPaused = true
            )
        )
        assertFalse(
            PlaybackTransitionState.deriveIsArtExpanded(
                playWhenReady = false,
                isUserPaused = false
            )
        )
    }

    @Test
    fun internalTransitionAndEndOfMediaItemKeepArtExpanded() {
        val afterInternalSwitch = PlaybackTransitionState.resolveUserPausedOnPlayWhenReadyChange(
            playWhenReady = false,
            reason = Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST,
            isInternalTransition = true,
            currentIsUserPaused = false
        )
        assertFalse(afterInternalSwitch)
        assertTrue(PlaybackTransitionState.deriveIsArtExpanded(playWhenReady = true, isUserPaused = afterInternalSwitch))

        val afterEndOfItem = PlaybackTransitionState.resolveUserPausedOnPlayWhenReadyChange(
            playWhenReady = false,
            reason = Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM,
            isInternalTransition = false,
            currentIsUserPaused = false
        )
        assertFalse(afterEndOfItem)
        assertTrue(PlaybackTransitionState.deriveIsArtExpanded(playWhenReady = true, isUserPaused = afterEndOfItem))
    }

    @Test
    fun explicitPauseAndInterruptionsSetUserPausedAndResumeClearsIt() {
        val reasons = listOf(
            Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST,
            Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_FOCUS_LOSS,
            Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_BECOMING_NOISY,
            Player.PLAY_WHEN_READY_CHANGE_REASON_REMOTE
        )
        for (reason in reasons) {
            val paused = PlaybackTransitionState.resolveUserPausedOnPlayWhenReadyChange(
                playWhenReady = false,
                reason = reason,
                isInternalTransition = false,
                currentIsUserPaused = false
            )
            assertTrue("Expected reason=$reason to mark user paused", paused)
        }

        val resumed = PlaybackTransitionState.resolveUserPausedOnPlayWhenReadyChange(
            playWhenReady = true,
            reason = Player.PLAY_WHEN_READY_CHANGE_REASON_REMOTE,
            isInternalTransition = false,
            currentIsUserPaused = true
        )
        assertFalse(resumed)
    }

    @Test
    fun sameTrackIdReplayHoldsProgressUntilNewTransitionTokenIsReady() {
        // Outgoing token 1 was ready, but user replayed the same trackId (token bumped to 2).
        assertTrue(
            PlaybackTransitionState.shouldHoldProgress(
                isExtracting = false,
                isCrossfading = false,
                playbackState = Player.STATE_READY,
                activeMediaId = "same_track",
                currentTrackId = "same_track",
                transitionToken = 2L,
                appliedTransitionToken = 1L,
                readyTransitionToken = 1L
            )
        )

        // Token 2 applied, still waiting for STATE_READY on token 2.
        assertTrue(
            PlaybackTransitionState.shouldHoldProgress(
                isExtracting = false,
                isCrossfading = false,
                playbackState = Player.STATE_READY,
                activeMediaId = "same_track",
                currentTrackId = "same_track",
                transitionToken = 2L,
                appliedTransitionToken = 2L,
                readyTransitionToken = 1L
            )
        )

        // Crossfade holds progress even while outgoing track is STATE_READY.
        assertTrue(
            PlaybackTransitionState.shouldHoldProgress(
                isExtracting = false,
                isCrossfading = true,
                playbackState = Player.STATE_READY,
                activeMediaId = "same_track",
                currentTrackId = "same_track",
                transitionToken = 2L,
                appliedTransitionToken = 2L,
                readyTransitionToken = 2L
            )
        )

        // Once token 2 is applied AND reaches STATE_READY with matching mediaId, progress advances.
        assertFalse(
            PlaybackTransitionState.shouldHoldProgress(
                isExtracting = false,
                isCrossfading = false,
                playbackState = Player.STATE_READY,
                activeMediaId = "same_track",
                currentTrackId = "same_track",
                transitionToken = 2L,
                appliedTransitionToken = 2L,
                readyTransitionToken = 2L
            )
        )
    }

    @Test
    fun shouldHoldProgressOnIdleEndedOrMismatchedMediaId() {
        assertTrue(
            PlaybackTransitionState.shouldHoldProgress(
                isExtracting = false,
                isCrossfading = false,
                playbackState = Player.STATE_IDLE,
                activeMediaId = "t1",
                currentTrackId = "t1",
                transitionToken = 1L,
                appliedTransitionToken = 1L,
                readyTransitionToken = 1L
            )
        )
        assertTrue(
            PlaybackTransitionState.shouldHoldProgress(
                isExtracting = false,
                isCrossfading = false,
                playbackState = Player.STATE_ENDED,
                activeMediaId = "t1",
                currentTrackId = "t1",
                transitionToken = 1L,
                appliedTransitionToken = 1L,
                readyTransitionToken = 1L
            )
        )
        assertTrue(
            PlaybackTransitionState.shouldHoldProgress(
                isExtracting = false,
                isCrossfading = false,
                playbackState = Player.STATE_READY,
                activeMediaId = "old_track",
                currentTrackId = "new_track",
                transitionToken = 2L,
                appliedTransitionToken = 2L,
                readyTransitionToken = 2L
            )
        )
    }

    @Test
    fun artworkMemoryCacheKeysAreTieredAndCanonical() {
        val url = "https://lh3.googleusercontent.com/abc=w1080-h1080-l90-rj"
        val fullKey = buildArtworkMemoryCacheKey(url, ArtworkCacheTier.FULL)
        val thumbKey = buildArtworkMemoryCacheKey(url, ArtworkCacheTier.THUMB)
        val backdropKey = buildArtworkMemoryCacheKey(url, ArtworkCacheTier.BACKDROP_128)

        assertEquals("$url::full", fullKey)
        assertEquals("$url::thumb", thumbKey)
        assertEquals("$url::128", backdropKey)
        assertNotEquals(fullKey, thumbKey)
        assertNotEquals(fullKey, backdropKey)
        assertNotEquals(thumbKey, backdropKey)

        // Same URL with surrounding whitespace or file:// prefix normalizes consistently.
        assertEquals(fullKey, buildArtworkMemoryCacheKey("  $url  ", ArtworkCacheTier.FULL))
        assertEquals(
            "/data/user/0/app/cover.jpg::full",
            buildArtworkMemoryCacheKey("file:///data/user/0/app/cover.jpg", ArtworkCacheTier.FULL)
        )
        assertNull(buildArtworkMemoryCacheKey("   ", ArtworkCacheTier.FULL))
    }
}
