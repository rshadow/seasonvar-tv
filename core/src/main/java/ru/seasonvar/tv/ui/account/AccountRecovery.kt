package ru.seasonvar.tv.ui.account

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.merge

/** Network validation can return before the site itself. Also retry when only the site was down. */
internal fun recoverySignals(context: Context?): Flow<Unit> {
    val timer = flow {
        var interval = 5_000L
        while (true) {
            delay(interval)
            emit(Unit)
            interval = (interval * 2).coerceAtMost(120_000L)
        }
    }
    if (context == null) return timer
    val online = callbackFlow {
        val connectivity = context.getSystemService(ConnectivityManager::class.java)
        val callback = object : ConnectivityManager.NetworkCallback() {
            private var validated: Network? = null

            override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
                if (capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) {
                    if (validated != network) trySend(Unit)
                    validated = network
                } else onLost(network)
            }

            override fun onLost(network: Network) {
                if (validated == network) validated = null
            }
        }
        try {
            connectivity.registerDefaultNetworkCallback(callback)
        } catch (_: RuntimeException) {
            // Some set-top boxes do not support callbacks. The timer still works.
            close()
            return@callbackFlow
        }
        awaitClose { runCatching { connectivity.unregisterNetworkCallback(callback) } }
    }
    return merge(online, timer)
}
