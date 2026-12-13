package com.aicode.feature.server.presentation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aicode.feature.server.data.ServerApiClient
import com.aicode.feature.server.data.ServerSettingsRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import javax.inject.Inject

enum class ServerStatus { NOT_CONFIGURED, CHECKING, ONLINE, OFFLINE }

/**
 * Watches the server. The chat input shows an offline overlay while the server
 * cannot be reached, so the user knows the input is disabled and can reconnect.
 */
@HiltViewModel
class ServerConnectionViewModel @Inject constructor(
    private val api: ServerApiClient,
    private val settings: ServerSettingsRepository
) : ViewModel() {

    private val _status = MutableStateFlow(ServerStatus.CHECKING)
    val status: StateFlow<ServerStatus> = _status.asStateFlow()

    init {
        viewModelScope.launch {
            while (isActive) {
                refresh(showChecking = false)
                delay(15_000)
            }
        }
    }

    fun reconnect() {
        viewModelScope.launch { refresh(showChecking = true) }
    }

    /** Forget the saved server, so the setup screen shows again. */
    fun resetServer() {
        viewModelScope.launch {
            settings.clear()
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
}
