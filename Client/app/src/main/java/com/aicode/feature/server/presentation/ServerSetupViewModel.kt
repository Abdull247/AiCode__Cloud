package com.aicode.feature.server.presentation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aicode.feature.server.data.ServerApiClient
import com.aicode.feature.server.data.ServerConfig
import com.aicode.feature.server.data.ServerConfigResponse
import com.aicode.feature.server.data.ServerSettingsRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

/** Setup screen state: connect the app to the server, then show what the server offers. */
@HiltViewModel
class ServerSetupViewModel @Inject constructor(
    private val settings: ServerSettingsRepository,
    private val api: ServerApiClient
) : ViewModel() {

    val config: StateFlow<ServerConfig?> = settings.configFlow
        .map { it as ServerConfig? }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    private val _serverConfig = MutableStateFlow<ServerConfigResponse?>(null)
    val serverConfig: StateFlow<ServerConfigResponse?> = _serverConfig.asStateFlow()

    fun connect(urlInput: String, passwordInput: String) {
        val url = ServerSettingsRepository.normalizeUrl(urlInput)
        val password = passwordInput.trim()
        if (url.isBlank() || password.isBlank()) {
            _message.value = "Enter the server address and password."
            return
        }
        viewModelScope.launch {
            _busy.value = true
            _message.value = "Checking the server..."
            if (!api.health(url)) {
                _message.value =
                    "Cannot reach $url. Check the IP address, the port, and that the server is running."
                _busy.value = false
                return@launch
            }
            api.fetchConfig(url, password)
                .onSuccess { summary ->
                    _serverConfig.value = summary
                    settings.save(url, password)
                    _message.value = null
                }
                .onFailure { error ->
                    _message.value = error.message ?: "Connection failed."
                }
            _busy.value = false
        }
    }
}
