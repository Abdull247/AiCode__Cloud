package com.aicode.feature.server.presentation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aicode.feature.server.data.ServerModel
import com.aicode.feature.server.data.ServerModelChoice
import com.aicode.feature.server.data.ServerModelStore
import com.aicode.feature.server.data.ServerCatalogRepository
import com.aicode.feature.server.data.ServerVendor
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

/** State of the chat model bottom sheet. Models come from the server catalog. */
data class ModelPickerUiState(
    val loading: Boolean = false,
    val vendors: List<ServerVendor> = emptyList(),
    val models: List<ServerModel> = emptyList(),
    val query: String = "",
    val error: String? = null,
    val fromCache: Boolean = false
) {
    /** Models that match the search text. */
    val visibleModels: List<ServerModel>
        get() = if (query.isBlank()) {
            models
        } else {
            models.filter {
                it.id.contains(query, ignoreCase = true) || it.name.contains(query, ignoreCase = true)
            }
        }

    fun vendorName(providerId: String): String =
        vendors.firstOrNull { it.id == providerId }?.name ?: providerId
}

/**
 * Loads the server model list for the chat sheet. The list is cached by
 * [ServerCatalogRepository], so the sheet also opens when the server is offline.
 */
@HiltViewModel
class ServerModelPickerViewModel @Inject constructor(
    private val catalog: ServerCatalogRepository,
    private val store: ServerModelStore
) : ViewModel() {

    private val _state = MutableStateFlow(ModelPickerUiState())
    val state: StateFlow<ModelPickerUiState> = _state.asStateFlow()

    val choice: StateFlow<ServerModelChoice?> = store.choice

    private var job: Job? = null
    private var loaded = false

    /** Load once when the sheet opens. */
    fun ensureLoaded() {
        if (loaded) return
        loaded = true
        load(force = false)
    }

    fun reload() = load(force = true)

    private fun load(force: Boolean) {
        if (job?.isActive == true) return
        _state.value = _state.value.copy(loading = true, error = null)
        job = viewModelScope.launch {
            val vendors = catalog.loadVendors(force)
            val models = catalog.loadAllModels(force)
            _state.value = ModelPickerUiState(
                loading = false,
                vendors = vendors.data,
                models = models.data,
                error = models.error ?: vendors.error,
                fromCache = models.fromCache || vendors.fromCache
            )
        }
    }

    fun setQuery(query: String) {
        _state.value = _state.value.copy(query = query)
    }

    /** Remember the choice so the chat header and the model icon show it. */
    fun remember(vendorId: String, model: ServerModel) {
        store.set(vendorId, model.id, model.label)
    }
}
