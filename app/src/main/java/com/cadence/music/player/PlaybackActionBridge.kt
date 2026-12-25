package com.cadence.music.player

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Lightweight in-process action & favorite-state bridge between
 * [CadencePlaybackService]'s MediaSession/ForwardingPlayer and [PlayerController]
 * / [com.cadence.music.ui.MainViewModel] without holding Activity or Service references.
 */
class PlaybackActionBridge {
    private val _isCurrentFavorite = MutableStateFlow(false)
    val isCurrentFavorite: StateFlow<Boolean> = _isCurrentFavorite.asStateFlow()

    private data class BridgeHandlers(
        val onSkipNext: () -> Unit,
        val onSkipPrevious: () -> Unit,
        val onToggleFavorite: () -> Unit,
        val onTaskRemoved: ((positionMs: Long, durationMs: Long, wasPlaying: Boolean) -> Unit)? = null,
        val onTaskRemovedFlush: (suspend (positionMs: Long, durationMs: Long) -> Unit)? = null
    )

    @Volatile
    private var handlers: BridgeHandlers? = null

    fun registerHandlers(
        onSkipNext: () -> Unit,
        onSkipPrevious: () -> Unit,
        onToggleFavorite: () -> Unit,
        onTaskRemoved: ((positionMs: Long, durationMs: Long, wasPlaying: Boolean) -> Unit)? = null,
        onTaskRemovedFlush: (suspend (positionMs: Long, durationMs: Long) -> Unit)? = null
    ) {
        handlers = BridgeHandlers(
            onSkipNext = onSkipNext,
            onSkipPrevious = onSkipPrevious,
            onToggleFavorite = onToggleFavorite,
            onTaskRemoved = onTaskRemoved,
            onTaskRemovedFlush = onTaskRemovedFlush
        )
    }

    fun clearHandlers() {
        handlers = null
    }

    fun setCurrentFavorite(isFavorite: Boolean) {
        _isCurrentFavorite.value = isFavorite
    }

    fun dispatchSkipNext() {
        handlers?.onSkipNext?.invoke()
    }

    fun dispatchSkipPrevious() {
        handlers?.onSkipPrevious?.invoke()
    }

    fun dispatchToggleFavorite() {
        handlers?.onToggleFavorite?.invoke()
    }

    fun dispatchTaskRemoved(positionMs: Long, durationMs: Long, wasPlaying: Boolean) {
        handlers?.onTaskRemoved?.invoke(positionMs, durationMs, wasPlaying)
    }

    suspend fun flushOnTaskRemoved(positionMs: Long, durationMs: Long) {
        handlers?.onTaskRemovedFlush?.invoke(positionMs, durationMs)
    }
}
