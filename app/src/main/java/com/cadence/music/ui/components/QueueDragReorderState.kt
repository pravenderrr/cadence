package com.cadence.music.ui.components

import android.os.SystemClock
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.LazyListItemInfo
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import com.cadence.music.data.model.Track
import com.cadence.music.ui.theme.MotionTokens
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

data class QueueDragEntry(
    val stableKey: String,
    val track: Track
)

data class QueueDragSnapshot(
    val startIndex: Int,
    val draggedKey: String,
    val draggedTrackId: String,
    val currentIndex: Int,
    val orderedTrackIds: List<String>
)

data class PendingQueueCommit(
    val staleIds: List<String>,
    val expectedIds: List<String>,
    val createdAtMs: Long
)

enum class QueueSyncAction {
    IGNORE_STALE,
    CONFIRM_MATCH,
    RECONCILE
}

/**
 * Pure, unit-testable math and safety rules for Up Next queue drag-and-drop reordering.
 */
object QueueReorderMath {

    const val PENDING_COMMIT_TIMEOUT_MS: Long = 500L

    /**
     * Assigns duplicate-safe occurrence suffixes strictly once from a queue snapshot.
     * Never derived from live drag index/rank, so dragging one copy of a repeated song
     * past another copy keeps both stable keys unchanged.
     */
    fun buildStableEntries(queue: List<Track>): List<QueueDragEntry> {
        val counts = HashMap<String, Int>(queue.size)
        return queue.mapIndexed { idx, track ->
            val base = track.id.ifBlank { "_empty_$idx" }
            val occurrence = counts[base] ?: 0
            counts[base] = occurrence + 1
            QueueDragEntry(
                stableKey = "$base#$occurrence",
                track = track
            )
        }
    }

    /**
     * Computes offset delta to keep the dragged row pinned under the user's finger
     * immediately after swapping with an adjacent row.
     */
    fun swapOffsetRebase(
        draggedItemOffsetPx: Int,
        targetItemOffsetPx: Int
    ): Float = (draggedItemOffsetPx - targetItemOffsetPx).toFloat()

    /**
     * Computes offset adjustment for consumed `scrollBy(...)` delta during edge auto-scroll.
     */
    fun scrollOffsetRebase(consumedScrollPx: Float): Float = consumedScrollPx

    /**
     * Verifies the external queue did not mutate incompatibly mid-drag before committing
     * the final move to PlayerController.
     */
    fun canCommitMove(
        snapshot: QueueDragSnapshot,
        externalQueue: List<Track>,
        externalCurrentIndex: Int,
        endIndex: Int
    ): Boolean {
        if (externalCurrentIndex != snapshot.currentIndex) return false
        if (snapshot.startIndex <= externalCurrentIndex || endIndex <= externalCurrentIndex) return false
        if (snapshot.startIndex !in externalQueue.indices || endIndex !in externalQueue.indices) return false
        if (externalQueue.size != snapshot.orderedTrackIds.size) return false
        if (externalQueue[snapshot.startIndex].id != snapshot.draggedTrackId) return false
        for (i in externalQueue.indices) {
            if (externalQueue[i].id != snapshot.orderedTrackIds[i]) return false
        }
        return true
    }

    /**
     * Projects the expected track ID order produced by moving [fromIndex] to [toIndex],
     * mirroring `PlayerController.moveQueueItem`.
     */
    fun projectMovedIds(
        orderedIds: List<String>,
        fromIndex: Int,
        toIndex: Int
    ): List<String> {
        if (fromIndex !in orderedIds.indices || toIndex !in orderedIds.indices || fromIndex == toIndex) {
            return orderedIds
        }
        val mutable = orderedIds.toMutableList()
        val moved = mutable.removeAt(fromIndex)
        mutable.add(toIndex, moved)
        return mutable
    }

    /**
     * Classifies an incoming external queue snapshot while a committed reorder may still
     * be propagating through StateFlow:
     * - [QueueSyncAction.CONFIRM_MATCH] once the expected reordered queue arrives
     * - [QueueSyncAction.IGNORE_STALE] while the pre-move snapshot arrives within [timeoutMs]
     * - [QueueSyncAction.RECONCILE] for unrelated external changes, no pending commit, or timeout
     */
    fun classifyExternalSync(
        pending: PendingQueueCommit?,
        incomingIds: List<String>,
        nowMs: Long,
        timeoutMs: Long = PENDING_COMMIT_TIMEOUT_MS
    ): QueueSyncAction {
        if (pending == null) return QueueSyncAction.RECONCILE
        if (incomingIds == pending.expectedIds) return QueueSyncAction.CONFIRM_MATCH
        if (incomingIds == pending.staleIds && (nowMs - pending.createdAtMs) < timeoutMs) {
            return QueueSyncAction.IGNORE_STALE
        }
        return QueueSyncAction.RECONCILE
    }

    /**
     * Computes clamped edge auto-scroll velocity in px/sec when dragged visual bounds
     * enter top or bottom edge zones. Stops upward scroll strictly at [currentIndex + 1].
     */
    fun computeAutoScrollVelocityPxPerSec(
        visualTopPx: Float,
        visualBottomPx: Float,
        viewportStartPx: Float,
        viewportEndPx: Float,
        edgeZonePx: Float,
        maxSpeedPxPerSec: Float,
        canScrollUpPastCurrent: Boolean,
        canScrollDown: Boolean
    ): Float {
        if (edgeZonePx <= 0f) return 0f
        val topThreshold = viewportStartPx + edgeZonePx
        val bottomThreshold = viewportEndPx - edgeZonePx
        return when {
            visualTopPx < topThreshold && canScrollUpPastCurrent -> {
                val fraction = ((topThreshold - visualTopPx) / edgeZonePx).coerceIn(0f, 1f)
                -maxSpeedPxPerSec * fraction
            }
            visualBottomPx > bottomThreshold && canScrollDown -> {
                val fraction = ((visualBottomPx - bottomThreshold) / edgeZonePx).coerceIn(0f, 1f)
                maxSpeedPxPerSec * fraction
            }
            else -> 0f
        }
    }

    /**
     * Finds an adjacent swap direction using actual rendered bounds with hysteresis
     * to prevent flickering right on row boundaries.
     */
    fun findSwapTargetIndex(
        draggedVisualCenterPx: Float,
        draggedIndex: Int,
        lockedCurrentIndex: Int,
        lastValidIndex: Int,
        prevItemOffsetPx: Int?,
        prevItemSizePx: Int?,
        nextItemOffsetPx: Int?,
        nextItemSizePx: Int?
    ): Int? {
        if (draggedIndex > lockedCurrentIndex + 1 && prevItemOffsetPx != null && prevItemSizePx != null) {
            val prevThreshold = prevItemOffsetPx + prevItemSizePx * 0.44f
            if (draggedVisualCenterPx < prevThreshold) {
                return draggedIndex - 1
            }
        }
        if (draggedIndex < lastValidIndex && nextItemOffsetPx != null && nextItemSizePx != null) {
            val nextThreshold = nextItemOffsetPx + nextItemSizePx * 0.56f
            if (draggedVisualCenterPx > nextThreshold) {
                return draggedIndex + 1
            }
        }
        return null
    }
}

/**
 * Coordinates smooth 60fps drag-and-drop queue reordering inside a [LazyColumn]:
 * - Frozen duplicate-safe keys assigned only on idle sync
 * - Zero `animateItem` conflict (`placementSpec = null` on the dragged row)
 * - Offset rebasing across both slot swaps and consumed edge auto-scroll delta
 * - Frame-paced cancellable edge auto-scroll clamped above `currentIndex + 1`
 * - Spring settle before clearing `draggingKey` / `zIndex` (guards new pickup mid-settle)
 * - Single commit on drop after verifying external queue snapshot matches
 */
@Stable
class QueueDragReorderState(
    val listState: LazyListState,
    private val scope: CoroutineScope,
    private var edgeZonePx: Float,
    private var maxAutoScrollPxPerSec: Float,
    private var onPickupHaptic: () -> Unit,
    private var onSwapHaptic: () -> Unit,
    private val onCommitMove: (fromIndex: Int, toIndex: Int) -> Unit
) {
    val entries = mutableStateListOf<QueueDragEntry>()

    var draggingKey by mutableStateOf<String?>(null)
        private set

    var isActivelyDragging by mutableStateOf(false)
        private set

    var isSettling by mutableStateOf(false)
        private set

    var dragOffsetPx by mutableFloatStateOf(0f)
        private set

    var liftFraction by mutableFloatStateOf(0f)
        private set

    val isBusy: Boolean
        get() = isActivelyDragging || isSettling || draggingKey != null

    // Handle hit boxes stored in raw root coordinates and compared against live listRootOrigin.
    private val handleBounds = HashMap<String, Rect>()
    private var listRootOrigin: Offset = Offset.Zero
    private var dragSnapshot: QueueDragSnapshot? = null
    private var pendingCommit: PendingQueueCommit? = null
    private var latestExternalQueue: List<Track> = emptyList()
    private var latestExternalCurrentIndex: Int = -1
    private var autoScrollJob: Job? = null
    private var settleJob: Job? = null
    private var lastKnownDraggedOffsetPx: Int? = null

    fun updateConfig(
        edgeZonePx: Float,
        maxAutoScrollPxPerSec: Float,
        onPickupHaptic: () -> Unit,
        onSwapHaptic: () -> Unit
    ) {
        this.edgeZonePx = edgeZonePx
        this.maxAutoScrollPxPerSec = maxAutoScrollPxPerSec
        this.onPickupHaptic = onPickupHaptic
        this.onSwapHaptic = onSwapHaptic
    }

    fun updateListRootOrigin(originInRoot: Offset) {
        listRootOrigin = originInRoot
    }

    fun updateHandleBounds(stableKey: String, boundsInRoot: Rect) {
        handleBounds[stableKey] = boundsInRoot
    }

    fun removeHandleBounds(stableKey: String) {
        handleBounds.remove(stableKey)
    }

    fun syncExternalQueue(queue: List<Track>, currentIndex: Int) {
        latestExternalQueue = queue
        latestExternalCurrentIndex = currentIndex
        val incomingIds = queue.map { it.id }

        val pending = pendingCommit
        if (pending != null) {
            when (
                QueueReorderMath.classifyExternalSync(
                    pending = pending,
                    incomingIds = incomingIds,
                    nowMs = SystemClock.elapsedRealtime()
                )
            ) {
                QueueSyncAction.CONFIRM_MATCH -> {
                    pendingCommit = null
                    if (!isBusy) {
                        refreshMetadataInPlace(queue)
                    }
                    return
                }
                QueueSyncAction.IGNORE_STALE -> {
                    return
                }
                QueueSyncAction.RECONCILE -> {
                    pendingCommit = null
                    if (isBusy) return
                }
            }
        } else if (isBusy) {
            return
        }

        val existingIds = entries.map { it.track.id }
        if (existingIds != incomingIds || entries.size != queue.size) {
            entries.clear()
            entries.addAll(QueueReorderMath.buildStableEntries(queue))
        } else {
            refreshMetadataInPlace(queue)
        }
    }

    private fun refreshMetadataInPlace(queue: List<Track>) {
        if (entries.size != queue.size) return
        // Refresh metadata in place without changing frozen stable keys.
        for (i in queue.indices) {
            if (entries[i].track != queue[i]) {
                entries[i] = entries[i].copy(track = queue[i])
            }
        }
    }

    fun findHitHandleKey(positionInList: Offset): String? {
        if (isBusy) return null
        val pointInRoot = positionInList + listRootOrigin
        val lockedIdx = latestExternalCurrentIndex
        for (i in entries.indices) {
            if (i <= lockedIdx) continue
            val key = entries[i].stableKey
            val rect = handleBounds[key] ?: continue
            if (rect.contains(pointInRoot)) return key
        }
        return null
    }

    fun startDrag(stableKey: String): Boolean {
        if (isBusy || pendingCommit != null) return false
        val index = entries.indexOfFirst { it.stableKey == stableKey }
        if (index <= latestExternalCurrentIndex || index !in entries.indices) return false
        val itemInfo = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.key == stableKey } ?: return false

        dragSnapshot = QueueDragSnapshot(
            startIndex = index,
            draggedKey = stableKey,
            draggedTrackId = entries[index].track.id,
            currentIndex = latestExternalCurrentIndex,
            orderedTrackIds = latestExternalQueue.map { it.id }
        )
        draggingKey = stableKey
        isActivelyDragging = true
        isSettling = false
        dragOffsetPx = 0f
        liftFraction = 1f
        lastKnownDraggedOffsetPx = itemInfo.offset
        onPickupHaptic()
        return true
    }

    fun onDragBy(deltaY: Float) {
        if (!isActivelyDragging || draggingKey == null) return
        dragOffsetPx += deltaY
        checkAndApplySwap()
        ensureAutoScrollLoop()
    }

    fun onDragEnd() {
        cancelAutoScroll()
        if (!isActivelyDragging || draggingKey == null) return
        isActivelyDragging = false
        isSettling = true

        val key = draggingKey
        val snapshot = dragSnapshot
        val endIndex = key?.let { k -> entries.indexOfFirst { it.stableKey == k } } ?: -1
        val startOffset = dragOffsetPx
        val startLift = liftFraction
        val movedSlot = snapshot != null && endIndex != snapshot.startIndex
        val shouldRollback = movedSlot && !QueueReorderMath.canCommitMove(
            snapshot = snapshot!!,
            externalQueue = latestExternalQueue,
            externalCurrentIndex = latestExternalCurrentIndex,
            endIndex = endIndex
        )

        // Commit immediately on release so StateFlow publishes the updated queue while settling,
        // and guard against stale pre-commit emissions so entries never snap back down and up.
        if (movedSlot && !shouldRollback) {
            val s = snapshot!!
            val expectedIds = QueueReorderMath.projectMovedIds(s.orderedTrackIds, s.startIndex, endIndex)
            pendingCommit = PendingQueueCommit(
                staleIds = s.orderedTrackIds,
                expectedIds = expectedIds,
                createdAtMs = SystemClock.elapsedRealtime()
            )
            onCommitMove(s.startIndex, endIndex)
        }

        settleJob?.cancel()
        settleJob = scope.launch {
            try {
                val progress = Animatable(0f)
                progress.animateTo(
                    targetValue = 1f,
                    animationSpec = MotionTokens.SettleSpring
                ) {
                    val remaining = (1f - value).coerceIn(0f, 1f)
                    dragOffsetPx = startOffset * remaining
                    liftFraction = startLift * remaining
                }
                if (shouldRollback) {
                    pendingCommit = null
                    entries.clear()
                    entries.addAll(QueueReorderMath.buildStableEntries(latestExternalQueue))
                }
            } catch (e: CancellationException) {
                throw e
            } finally {
                dragOffsetPx = 0f
                liftFraction = 0f
                lastKnownDraggedOffsetPx = null
                dragSnapshot = null
                draggingKey = null
                isSettling = false
                isActivelyDragging = false
                // Safe reconciliation: suppressed if pendingCommit still awaits its matching emission.
                syncExternalQueue(latestExternalQueue, latestExternalCurrentIndex)
            }
        }
    }

    fun onDragCancel() {
        cancelAutoScroll()
        // Never wipe or revert an already-committed reorder while its spring settle runs.
        if (isSettling && pendingCommit != null) return
        settleJob?.cancel()
        pendingCommit = null
        dragOffsetPx = 0f
        liftFraction = 0f
        lastKnownDraggedOffsetPx = null
        dragSnapshot = null
        draggingKey = null
        isActivelyDragging = false
        isSettling = false
        entries.clear()
        entries.addAll(QueueReorderMath.buildStableEntries(latestExternalQueue))
    }

    fun cancelAutoScroll() {
        autoScrollJob?.cancel()
        autoScrollJob = null
    }

    fun dispose() {
        cancelAutoScroll()
        settleJob?.cancel()
    }

    private fun checkAndApplySwap() {
        val key = draggingKey ?: return
        val snapshot = dragSnapshot ?: return
        val draggedIndex = entries.indexOfFirst { it.stableKey == key }
        if (draggedIndex !in entries.indices) return

        val visible = listState.layoutInfo.visibleItemsInfo
        val draggedInfo = visible.firstOrNull { it.key == key } ?: return

        // Keep offset continuous if layout shifted since previous frame.
        val prevKnown = lastKnownDraggedOffsetPx
        if (prevKnown != null && prevKnown != draggedInfo.offset) {
            dragOffsetPx += (prevKnown - draggedInfo.offset).toFloat()
        }
        lastKnownDraggedOffsetPx = draggedInfo.offset

        val visualCenter = draggedInfo.offset + dragOffsetPx + draggedInfo.size / 2f
        val prevInfo: LazyListItemInfo? = if (draggedIndex - 1 in entries.indices) {
            val pk = entries[draggedIndex - 1].stableKey
            visible.firstOrNull { it.key == pk }
        } else null
        val nextInfo: LazyListItemInfo? = if (draggedIndex + 1 in entries.indices) {
            val nk = entries[draggedIndex + 1].stableKey
            visible.firstOrNull { it.key == nk }
        } else null

        val targetIndex = QueueReorderMath.findSwapTargetIndex(
            draggedVisualCenterPx = visualCenter,
            draggedIndex = draggedIndex,
            lockedCurrentIndex = snapshot.currentIndex,
            lastValidIndex = entries.lastIndex,
            prevItemOffsetPx = prevInfo?.offset,
            prevItemSizePx = prevInfo?.size,
            nextItemOffsetPx = nextInfo?.offset,
            nextItemSizePx = nextInfo?.size
        ) ?: return

        val targetInfo = if (targetIndex < draggedIndex) prevInfo else nextInfo
        val moved = entries.removeAt(draggedIndex)
        entries.add(targetIndex, moved)

        if (targetInfo != null) {
            dragOffsetPx += QueueReorderMath.swapOffsetRebase(
                draggedItemOffsetPx = draggedInfo.offset,
                targetItemOffsetPx = targetInfo.offset
            )
            lastKnownDraggedOffsetPx = targetInfo.offset
        }
        onSwapHaptic()
    }

    private fun ensureAutoScrollLoop() {
        if (autoScrollJob?.isActive == true) return
        autoScrollJob = scope.launch {
            var lastNanos = 0L
            while (isActive && isActivelyDragging) {
                val frameDeltaPx = withFrameNanos { nowNanos ->
                    if (lastNanos == 0L) {
                        lastNanos = nowNanos
                        return@withFrameNanos 0f
                    }
                    val dtSec = ((nowNanos - lastNanos) / 1_000_000_000f).coerceIn(0f, 0.05f)
                    lastNanos = nowNanos

                    val key = draggingKey ?: return@withFrameNanos 0f
                    val snapshot = dragSnapshot ?: return@withFrameNanos 0f
                    val layout = listState.layoutInfo
                    val draggedInfo = layout.visibleItemsInfo.firstOrNull { it.key == key }
                        ?: return@withFrameNanos 0f

                    val minUpcomingIdx = (snapshot.currentIndex + 1).coerceAtMost(entries.lastIndex)
                    val firstUpcomingVisible = layout.visibleItemsInfo
                        .firstOrNull { it.index >= minUpcomingIdx }
                    val canScrollUpPastCurrent = firstUpcomingVisible == null ||
                        firstUpcomingVisible.index > minUpcomingIdx ||
                        firstUpcomingVisible.offset < layout.viewportStartOffset
                    val canScrollDown = listState.canScrollForward

                    val velocity = QueueReorderMath.computeAutoScrollVelocityPxPerSec(
                        visualTopPx = draggedInfo.offset + dragOffsetPx,
                        visualBottomPx = draggedInfo.offset + dragOffsetPx + draggedInfo.size,
                        viewportStartPx = layout.viewportStartOffset.toFloat(),
                        viewportEndPx = layout.viewportEndOffset.toFloat(),
                        edgeZonePx = edgeZonePx,
                        maxSpeedPxPerSec = maxAutoScrollPxPerSec,
                        canScrollUpPastCurrent = canScrollUpPastCurrent && listState.canScrollBackward,
                        canScrollDown = canScrollDown
                    )
                    velocity * dtSec
                }

                if (frameDeltaPx != 0f && isActivelyDragging) {
                    val key = draggingKey ?: break
                    val offsetBefore = listState.layoutInfo.visibleItemsInfo
                        .firstOrNull { it.key == key }?.offset
                    val consumed = listState.scrollBy(frameDeltaPx)
                    if (consumed != 0f && isActivelyDragging) {
                        val offsetAfter = listState.layoutInfo.visibleItemsInfo
                            .firstOrNull { it.key == key }?.offset
                        if (offsetBefore != null && offsetAfter != null && offsetAfter != offsetBefore) {
                            dragOffsetPx += (offsetBefore - offsetAfter).toFloat()
                            lastKnownDraggedOffsetPx = offsetAfter
                        } else {
                            dragOffsetPx += QueueReorderMath.scrollOffsetRebase(consumed)
                            if (offsetAfter != null) {
                                lastKnownDraggedOffsetPx = offsetAfter
                            }
                        }
                        checkAndApplySwap()
                    }
                }
            }
        }
    }
}
