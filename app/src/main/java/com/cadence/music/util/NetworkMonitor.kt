package com.cadence.music.util

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * Thread-safe active-network identity tracker.
 * Atomically marks a network available and clears ONLY when the lost network
 * matches the currently tracked active network, preventing stale `onLost` callbacks
 * from suppressing reconnect recovery events.
 */
internal class ActiveNetworkTracker<T : Any> {
    private val active = AtomicReference<T?>(null)

    fun onAvailable(network: T): Boolean {
        val previous = active.getAndSet(network)
        return previous != network
    }

    fun onLost(network: T): Boolean =
        active.compareAndSet(network, null)

    fun current(): T? = active.get()
}

/**
 * Lightweight [ConnectivityManager.NetworkCallback] monitor exposing real-time
 * connectivity, unmetered (Wi-Fi) state, and reconnect/handoff events so the
 * player can auto-recover stalled streams and the UI can display an offline pill.
 */
class NetworkMonitor(context: Context) {
    private val appContext = context.applicationContext
    private val connectivityManager =
        appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
    private val registered = AtomicBoolean(false)

    private val _isOnline = MutableStateFlow(checkIsOnline())
    val isOnline: StateFlow<Boolean> = _isOnline.asStateFlow()

    private val _isWifiOrUnmetered = MutableStateFlow(checkIsUnmetered())
    val isWifiOrUnmetered: StateFlow<Boolean> = _isWifiOrUnmetered.asStateFlow()

    private val _networkChanges = MutableSharedFlow<Unit>(extraBufferCapacity = 4)
    val networkChanges: SharedFlow<Unit> = _networkChanges.asSharedFlow()

    private val activeNetworkTracker = ActiveNetworkTracker<Network>()

    private val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            val changed = activeNetworkTracker.onAvailable(network)
            updateSnapshot()
            if (changed) {
                _networkChanges.tryEmit(Unit)
            }
        }

        override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
            updateSnapshot()
        }

        override fun onLost(network: Network) {
            activeNetworkTracker.onLost(network)
            updateSnapshot()
        }
    }

    init {
        register()
    }

    private fun register() {
        val cm = connectivityManager ?: return
        if (!registered.compareAndSet(false, true)) return
        runCatching {
            val request = NetworkRequest.Builder()
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .build()
            cm.registerNetworkCallback(request, callback)
        }.onFailure {
            registered.set(false)
        }
    }

    private fun updateSnapshot() {
        _isOnline.value = checkIsOnline()
        _isWifiOrUnmetered.value = checkIsUnmetered()
    }

    private fun checkIsOnline(): Boolean {
        val cm = connectivityManager ?: return true
        val active = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(active) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    private fun checkIsUnmetered(): Boolean {
        val cm = connectivityManager ?: return true
        val active = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(active) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) ||
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
    }

    fun unregister() {
        if (!registered.compareAndSet(true, false)) return
        runCatching {
            connectivityManager?.unregisterNetworkCallback(callback)
        }
    }
}
