package com.cadence.music.ui.components

import com.cadence.music.data.model.Track
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class QueueReorderMathTest {

    private fun track(id: String) = Track(
        id = id,
        title = "Song $id",
        artist = "Artist $id",
        artworkUrl = "",
        durationMs = 180_000L,
        streamPageUrl = "https://www.youtube.com/watch?v=$id"
    )

    @Test
    fun buildStableEntriesAssignsUniqueFrozenKeysForDuplicateTracks() {
        val queue = listOf(track("a"), track("b"), track("a"), track("a"))
        val entries = QueueReorderMath.buildStableEntries(queue).toMutableList()
        assertEquals(listOf("a#0", "b#0", "a#1", "a#2"), entries.map { it.stableKey })

        // Dragging first duplicate past the second keeps each entry's key identical.
        val moved = entries.removeAt(0)
        entries.add(2, moved)
        assertEquals(listOf("b#0", "a#1", "a#0", "a#2"), entries.map { it.stableKey })
    }

    @Test
    fun canCommitMoveClampsToUpcomingAndRejectsExternalMutation() {
        val initial = listOf(track("p0"), track("cur"), track("u2"), track("u3"), track("u4"))
        val snapshot = QueueDragSnapshot(
            startIndex = 2,
            draggedKey = "u2#0",
            draggedTrackId = "u2",
            currentIndex = 1,
            orderedTrackIds = initial.map { it.id }
        )
        assertTrue(QueueReorderMath.canCommitMove(snapshot, initial, externalCurrentIndex = 1, endIndex = 4))
        // Cannot drop onto current or past track.
        assertFalse(QueueReorderMath.canCommitMove(snapshot, initial, externalCurrentIndex = 1, endIndex = 1))
        assertFalse(QueueReorderMath.canCommitMove(snapshot, initial, externalCurrentIndex = 1, endIndex = 0))
        // Track advanced mid-drag -> reject commit safely.
        assertFalse(QueueReorderMath.canCommitMove(snapshot, initial, externalCurrentIndex = 2, endIndex = 4))
        // Autoplay appended/changed queue mid-drag -> reject commit safely.
        assertFalse(
            QueueReorderMath.canCommitMove(
                snapshot,
                initial + track("u5"),
                externalCurrentIndex = 1,
                endIndex = 4
            )
        )
    }

    @Test
    fun offsetRebasingMaintainsVisualContinuityAcrossSwapAndScroll() {
        // Dragged starts at 300px, user pulls +80px (visual = 380px).
        var dragOffset = 80f
        // Swapped down to offset 368px -> rebase subtracts 68px -> dragOffset = +12f (368+12 = 380px).
        dragOffset += QueueReorderMath.swapOffsetRebase(draggedItemOffsetPx = 300, targetItemOffsetPx = 368)
        assertEquals(12f, dragOffset, 0.001f)
        // Auto-scroll consumed +20f -> item offset moves to 348px -> dragOffset = +32f (348+32 = 380px).
        dragOffset += QueueReorderMath.scrollOffsetRebase(20f)
        assertEquals(32f, dragOffset, 0.001f)
    }

    @Test
    fun swapTargetHysteresisAndEdgeAutoScrollClampCorrectly() {
        // Right at 50% of next row -> hysteresis holds (no jitter).
        assertNull(
            QueueReorderMath.findSwapTargetIndex(
                draggedVisualCenterPx = 234f,
                draggedIndex = 2,
                lockedCurrentIndex = 1,
                lastValidIndex = 5,
                prevItemOffsetPx = 132,
                prevItemSizePx = 64,
                nextItemOffsetPx = 202,
                nextItemSizePx = 64
            )
        )
        // Past 56% of next row -> swap down.
        assertEquals(
            3,
            QueueReorderMath.findSwapTargetIndex(
                draggedVisualCenterPx = 242f,
                draggedIndex = 2,
                lockedCurrentIndex = 1,
                lastValidIndex = 5,
                prevItemOffsetPx = 132,
                prevItemSizePx = 64,
                nextItemOffsetPx = 202,
                nextItemSizePx = 64
            )
        )
        // Upward auto-scroll blocked when already at currentIndex + 1.
        assertEquals(
            0f,
            QueueReorderMath.computeAutoScrollVelocityPxPerSec(
                visualTopPx = 10f,
                visualBottomPx = 74f,
                viewportStartPx = 0f,
                viewportEndPx = 600f,
                edgeZonePx = 64f,
                maxSpeedPxPerSec = 500f,
                canScrollUpPastCurrent = false,
                canScrollDown = true
            ),
            0.001f
        )
    }

    @Test
    fun projectMovedIdsMatchesQueueMoveBothDirections() {
        val ids = listOf("p0", "cur", "u2", "u3", "u4", "u5")
        // Move down: index 2 -> 4
        assertEquals(
            listOf("p0", "cur", "u3", "u4", "u2", "u5"),
            QueueReorderMath.projectMovedIds(ids, fromIndex = 2, toIndex = 4)
        )
        // Move up: index 5 -> 2
        assertEquals(
            listOf("p0", "cur", "u5", "u2", "u3", "u4"),
            QueueReorderMath.projectMovedIds(ids, fromIndex = 5, toIndex = 2)
        )
        // No-op or out of range returns original list.
        assertEquals(ids, QueueReorderMath.projectMovedIds(ids, fromIndex = 2, toIndex = 2))
        assertEquals(ids, QueueReorderMath.projectMovedIds(ids, fromIndex = -1, toIndex = 3))
    }

    @Test
    fun classifyExternalSyncSuppressesStaleSnapshotUntilMatchOrTimeout() {
        val stale = listOf("p0", "cur", "u2", "u3", "u4")
        val expected = listOf("p0", "cur", "u4", "u2", "u3")
        val pending = PendingQueueCommit(staleIds = stale, expectedIds = expected, createdAtMs = 1_000L)

        // Lagging pre-commit emission inside timeout window -> ignore so list never snaps back.
        assertEquals(
            QueueSyncAction.IGNORE_STALE,
            QueueReorderMath.classifyExternalSync(pending, stale, nowMs = 1_050L, timeoutMs = 500L)
        )
        // Matching post-commit emission -> confirm immediately.
        assertEquals(
            QueueSyncAction.CONFIRM_MATCH,
            QueueReorderMath.classifyExternalSync(pending, expected, nowMs = 1_066L, timeoutMs = 500L)
        )
        // Genuine unrelated external mutation -> reconcile immediately.
        assertEquals(
            QueueSyncAction.RECONCILE,
            QueueReorderMath.classifyExternalSync(pending, stale + "u5", nowMs = 1_050L, timeoutMs = 500L)
        )
        // Stale snapshot after timeout -> reconcile safely so UI never stays diverged.
        assertEquals(
            QueueSyncAction.RECONCILE,
            QueueReorderMath.classifyExternalSync(pending, stale, nowMs = 1_500L, timeoutMs = 500L)
        )
        // No pending commit -> always reconcile.
        assertEquals(
            QueueSyncAction.RECONCILE,
            QueueReorderMath.classifyExternalSync(null, stale, nowMs = 1_050L, timeoutMs = 500L)
        )
    }
}
