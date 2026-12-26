package com.rommmobile.app.core.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged

/** What decides whether a request that failed a moment ago deserves another try. */
data class NetworkStatus(val network: Network? = null, val validated: Boolean = false, val blocked: Boolean = false)

/**
 * The device's default network, now and at every change that matters: another network, internet
 * access confirmed, traffic unblocked. Signal strength and the like are left out.
 */
fun Context.networkStatus(): Flow<NetworkStatus> = callbackFlow {
    val manager = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    var status = NetworkStatus()
    fun publish(next: NetworkStatus) { status = next; trySend(next) }
    val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) = publish(NetworkStatus(network))
        override fun onLost(network: Network) = publish(NetworkStatus())
        override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) =
            publish(status.copy(network = network, validated = capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)))
        override fun onBlockedStatusChanged(network: Network, blocked: Boolean) =
            publish(status.copy(network = network, blocked = blocked))
    }
    trySend(status)
    // Some Android 11 builds throw here; the caller's own retries still work without the callback.
    val registered = runCatching { manager.registerDefaultNetworkCallback(callback) }.isSuccess
    awaitClose { if (registered) manager.unregisterNetworkCallback(callback) }
}.conflate().distinctUntilChanged()
