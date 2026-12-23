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

    @Volatile
    private var skipNextHandler: (() -> Unit)? = null

    @Volatile
    private var skipPreviousHandler: (() -> Unit)? = null

    @Volatile
    private var toggleFavoriteHandler: (() -> Unit)? = null

    fun registerHandlers(
        onSkipNext: () -> Unit,
        onSkipPrevious: () -> Unit,
        onToggleFavorite: () -> Unit
    ) {
        skipNextHandler = onSkipNext
        skipPreviousHandler = onSkipPrevious
        toggleFavoriteHandler = onToggleFavorite
    }

    fun clearHandlers() {
        skipNextHandler = null
        skipPreviousHandler = null
        toggleFavoriteHandler = null
    }

    fun setCurrentFavorite(isFavorite: Boolean) {
        _isCurrentFavorite.value = isFavorite
    }

    fun dispatchSkipNext() {
        skipNextHandler?.invoke()
    }

    fun dispatchSkipPrevious() {
        skipPreviousHandler?.invoke()
    }

    fun dispatchToggleFavorite() {
        toggleFavoriteHandler?.invoke()
    }
}
