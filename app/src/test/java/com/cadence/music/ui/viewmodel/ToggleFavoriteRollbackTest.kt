package com.cadence.music.ui.viewmodel

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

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
}
