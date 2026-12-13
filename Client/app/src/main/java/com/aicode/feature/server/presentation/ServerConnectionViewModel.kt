package com.aicode.feature.server.presentation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aicode.feature.server.data.ServerApiClient
import com.aicode.feature.server.data.ServerCatalogRepository
import com.aicode.feature.server.data.ServerSettingsRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import javax.inject.Inject

enum class ServerStatus { NOT_CONFIGURED, CHECKING, ONLINE, OFFLINE }

/**
 * Watches the server. The chat input shows a same-size overlay while the server
 * cannot be reached. Reconnect checks the health endpoint until it answers, so the
 * button never spins forever: it either succeeds or reports that the server is still down.
 */
@HiltViewModel
class ServerConnectionViewModel @Inject constructor(
    private val api: ServerApiClient,
    private val settings: ServerSettingsRepository,
    private val catalog: ServerCatalogRepository
) : ViewModel() {

    private val _status = MutableStateFlow(ServerStatus.CHECKING)
    val status: StateFlow<ServerStatus> = _status.asStateFlow()

    private var reconnectJob: Job? = null

    init {
        viewModelScope.launch {
            while (isActive) {
                refresh(showChecking = false)
                delay(15_000)
            }
        }
    }

    /**
     * Check the health endpoint until it answers or the attempts run out. Every
     * attempt is short (see [ServerApiClient.health]), so this cannot hang.
     */
    fun reconnect() {
        if (reconnectJob?.isActive == true) return
        reconnectJob = viewModelScope.launch {
            val config = settings.config()
            if (!config.isConfigured) {
                _status.value = ServerStatus.NOT_CONFIGURED
                return@launch
            }
            _status.value = ServerStatus.CHECKING
            repeat(MAX_RECONNECT_ATTEMPTS) {
                if (api.health(config.url)) {
                    _status.value = ServerStatus.ONLINE
                    return@launch
                }
                delay(RECONNECT_DELAY_MS)
            }
            _status.value = ServerStatus.OFFLINE
        }
    }

    /** Forget the saved server, so the setup screen shows again. */
    fun resetServer() {
        viewModelScope.launch {
            settings.clear()
            catalog.clear()
            _status.value = ServerStatus.NOT_CONFIGURED
        }
    }

    private suspend fun refresh(showChecking: Boolean) {
        val config = settings.config()
        if (!config.isConfigured) {
            _status.value = ServerStatus.NOT_CONFIGURED
            return
        }
        if (showChecking) _status.value = ServerStatus.CHECKING
        val online = api.health(config.url)
        _status.value = if (online) ServerStatus.ONLINE else ServerStatus.OFFLINE
    }

    private companion object {
        const val MAX_RECONNECT_ATTEMPTS = 15
        const val RECONNECT_DELAY_MS = 2_000L
    }
}
