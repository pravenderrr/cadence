package com.cadence.music.ui.viewmodel

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

class ToggleFavoriteRollbackTest {

    @Test
    fun successUpdatesCurrentFavoriteEmitsToastAndClearsOptimistic() = runTest {
        val updates = mutableListOf<Boolean>()
        val toasts = mutableListOf<String>()
        var cleared = false

        executeFavoriteToggle(
            previousFav = false,
            isCurrentTrack = { true },
            updateCurrentFavorite = { updates.add(it) },
            persistToggle = { true },
            clearOptimistic = { cleared = true },
            showToast = { toasts.add(it) }
        )

        assertEquals(listOf(true), updates)
        assertEquals(listOf("Added to Favorites"), toasts)
        assertTrue(cleared)
    }

    @Test
    fun persistenceFailureRollsBackFavoriteStateEmitsErrorToastAndClearsOptimistic() = runTest {
        val updates = mutableListOf<Boolean>()
        val toasts = mutableListOf<String>()
        var cleared = false

        executeFavoriteToggle(
            previousFav = true,
            isCurrentTrack = { true },
            updateCurrentFavorite = { updates.add(it) },
            persistToggle = { throw IOException("db write failed") },
            clearOptimistic = { cleared = true },
            showToast = { toasts.add(it) }
        )

        assertEquals(listOf(true), updates)
        assertEquals(listOf("Couldn't update favorite"), toasts)
        assertTrue(cleared)
    }

    @Test
    fun cancellationRollsBackFavoriteStateClearsOptimisticAndRethrows() = runTest {
        val updates = mutableListOf<Boolean>()
        val toasts = mutableListOf<String>()
        var cleared = false
        var caught = false

        try {
            executeFavoriteToggle(
                previousFav = false,
                isCurrentTrack = { true },
                updateCurrentFavorite = { updates.add(it) },
                persistToggle = { throw CancellationException("cancelled") },
                clearOptimistic = { cleared = true },
                showToast = { toasts.add(it) }
            )
        } catch (_: CancellationException) {
            caught = true
        }

        assertTrue("CancellationException must be rethrown", caught)
        assertEquals(listOf(false), updates)
        assertTrue(toasts.isEmpty())
        assertTrue(cleared)
    }

    @Test
    fun rapidDoubleTapIgnoresStaleCompletionAndPreservesNewerOptimisticState() = runTest {
        val trackId = "track_1"
        val seq = AtomicLong(0L)
        val tokens = ConcurrentHashMap<String, Long>()
        val optimistic = ConcurrentHashMap<String, Boolean>()
        val updates = mutableListOf<Boolean>()
        val toasts = mutableListOf<String>()

        val firstPersist = CompletableDeferred<Boolean>()
        val secondPersist = CompletableDeferred<Boolean>()

        val token1 = seq.incrementAndGet()
        tokens[trackId] = token1
        optimistic[trackId] = true
        val job1 = launch {
            executeFavoriteToggle(
                previousFav = false,
                isCurrentTrack = { true },
                isLatest = { tokens[trackId] == token1 },
                updateCurrentFavorite = { updates.add(it) },
                persistToggle = { firstPersist.await() },
                clearOptimistic = {
                    if (tokens.remove(trackId, token1)) {
                        optimistic.remove(trackId)
                    }
                },
                showToast = { toasts.add(it) }
            )
        }

        val token2 = seq.incrementAndGet()
        tokens[trackId] = token2
        optimistic[trackId] = false
        val job2 = launch {
            executeFavoriteToggle(
                previousFav = true,
                isCurrentTrack = { true },
                isLatest = { tokens[trackId] == token2 },
                updateCurrentFavorite = { updates.add(it) },
                persistToggle = { secondPersist.await() },
                clearOptimistic = {
                    if (tokens.remove(trackId, token2)) {
                        optimistic.remove(trackId)
                    }
                },
                showToast = { toasts.add(it) }
            )
        }

        // First (stale) tap fails AFTER second tap started — must not touch UI, toast, or optimistic state.
        firstPersist.completeExceptionally(IOException("stale failure"))
        job1.join()
        advanceUntilIdle()

        assertTrue("Stale tap must not update favorite state", updates.isEmpty())
        assertTrue("Stale tap must not emit toast", toasts.isEmpty())
        assertEquals("Newer optimistic state must remain intact", false, optimistic[trackId])

        // Second (latest) tap completes — updates UI, emits toast, and clears optimistic map.
        secondPersist.complete(false)
        job2.join()
        advanceUntilIdle()

        assertEquals(listOf(false), updates)
        assertEquals(listOf("Removed from Favorites"), toasts)
        assertFalse("Latest tap must clear optimistic override", optimistic.containsKey(trackId))
        assertFalse("Latest tap must clear token entry", tokens.containsKey(trackId))
    }
}

