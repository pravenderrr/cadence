package com.cadence.music.util

import kotlinx.coroutines.CancellationException

/**
 * Cancellation-safe replacement for [runCatching] inside suspending functions:
 * always rethrows [CancellationException] so structured concurrency is never broken.
 */
internal inline fun <T> suspendRunCatching(block: () -> T): Result<T> =
    try {
        Result.success(block())
    } catch (e: CancellationException) {
        throw e
    } catch (t: Throwable) {
        Result.failure(t)
    }
