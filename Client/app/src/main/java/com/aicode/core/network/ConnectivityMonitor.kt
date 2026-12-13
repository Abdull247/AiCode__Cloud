package com.aicode.core.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Watches the data connection of the phone. The chat uses it to pause a live
 * server stream while the phone is offline and to continue when the network returns.
 */
@Singleton
class ConnectivityMonitor @Inject constructor(
    @param:ApplicationContext context: Context
) {
    private val manager = context.getSystemService(ConnectivityManager::class.java)
    private val _online = MutableStateFlow(hasInternet())
    val online: StateFlow<Boolean> = _online.asStateFlow()

    init {
        runCatching {
            val request = NetworkRequest.Builder()
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .build()
            manager?.registerNetworkCallback(
                request,
                object : ConnectivityManager.NetworkCallback() {
                    override fun onAvailable(network: Network) {
                        _online.value = hasInternet()
                    }

                    override fun onLost(network: Network) {
                        _online.value = hasInternet()
                    }

                    override fun onCapabilitiesChanged(
                        network: Network,
                        capabilities: NetworkCapabilities
                    ) {
                        _online.value = hasInternet()
                    }
                }
            )
        }
    }

    /** True when the phone has a network that says it reaches the internet. */
    fun hasInternet(): Boolean {
        val network = manager?.activeNetwork ?: return false
        val caps = manager.getNetworkCapabilities(network) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }

    /** Suspend until the phone has a data connection again. */
    suspend fun awaitOnline() {
        if (hasInternet()) {
            _online.value = true
            return
        }
        _online.first { it }
    }
}
