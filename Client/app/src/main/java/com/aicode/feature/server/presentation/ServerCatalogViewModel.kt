package com.aicode.feature.server.presentation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aicode.feature.server.data.ServerCatalogRepository
import com.aicode.feature.server.data.ServerModel
import com.aicode.feature.server.data.ServerVendor
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

/** State of the Ai vendors page. */
data class VendorListUiState(
    val vendors: List<ServerVendor> = emptyList(),
    val loading: Boolean = false,
    val refreshing: Boolean = false,
    val fromCache: Boolean = false,
    val error: String? = null
)

/** State of one vendor page: details and the model tab. */
data class VendorDetailUiState(
    val vendor: ServerVendor? = null,
    val loading: Boolean = false,
    val models: List<ServerModel> = emptyList(),
    /** Every loaded model, before the search filter. */
    val allModels: List<ServerModel> = emptyList(),
    val modelsLoading: Boolean = false,
    val fromCache: Boolean = false,
    val error: String? = null,
    val query: String = ""
)

/**
 * Loads vendors and models from the server. The last good answer is cached by
 * [ServerCatalogRepository], so the pages also open offline. Reload asks the
 * server again and replaces the list.
 */
@HiltViewModel
class ServerCatalogViewModel @Inject constructor(
    private val repository: ServerCatalogRepository
) : ViewModel() {

    private val _list = MutableStateFlow(VendorListUiState())
    val list: StateFlow<VendorListUiState> = _list.asStateFlow()

    private val _detail = MutableStateFlow(VendorDetailUiState())
    val detail: StateFlow<VendorDetailUiState> = _detail.asStateFlow()

    private var listJob: Job? = null
    private var detailJob: Job? = null
    private var loadedOnce = false

    init {
        load(force = false)
    }

    /** Load the vendor list. [force] skips the cache and asks the server. */
    fun load(force: Boolean = true) {
        if (listJob?.isActive == true) return
        val firstLoad = !loadedOnce && _list.value.vendors.isEmpty()
        _list.value = _list.value.copy(
            loading = firstLoad,
            refreshing = !firstLoad,
            error = null
        )
        listJob = viewModelScope.launch {
            val snapshot = repository.loadVendors(force)
            loadedOnce = true
            _list.value = VendorListUiState(
                vendors = snapshot.data,
                loading = false,
                refreshing = false,
                fromCache = snapshot.fromCache && snapshot.data.isNotEmpty(),
                error = if (snapshot.data.isEmpty()) snapshot.error else null
            )
        }
    }

    fun reload() = load(force = true)

    /** Open one vendor. Details and models come from the server, then the cache. */
    fun openVendor(id: String) {
        detailJob?.cancel()
        _detail.value = VendorDetailUiState(loading = true)
        val known = _list.value.vendors.firstOrNull { it.id == id }
        detailJob = viewModelScope.launch {
            val snapshot = repository.loadVendor(id, force = true)
            val vendor = snapshot.data ?: known
            _detail.value = VendorDetailUiState(
                vendor = vendor,
                loading = false,
                models = vendor?.models.orEmpty(),
                allModels = vendor?.models.orEmpty(),
                modelsLoading = vendor?.models.isNullOrEmpty(),
                fromCache = snapshot.fromCache,
                error = if (vendor == null) snapshot.error else null,
                query = _detail.value.query
            )
            // The details endpoint can return a vendor without models; the model endpoint fills them.
            if (vendor != null && vendor.models.isEmpty()) loadModels(force = true)
        }
    }

    fun closeVendor() {
        detailJob?.cancel()
        _detail.value = VendorDetailUiState()
    }

    /** Ask the model sub-endpoint again, filtered by the current search text. */
    fun loadModels(force: Boolean = true) {
        val id = _detail.value.vendor?.id ?: return
        val query = _detail.value.query
        _detail.value = _detail.value.copy(modelsLoading = true, error = null)
        viewModelScope.launch {
            val snapshot = repository.loadModels(id, query, force)
            val current = _detail.value
            if (current.vendor?.id != id) return@launch
            _detail.value = current.copy(
                models = filterModels(snapshot.data, current.query),
                allModels = snapshot.data,
                modelsLoading = false,
                fromCache = snapshot.fromCache,
                error = if (snapshot.data.isEmpty()) snapshot.error else null
            )
        }
    }

    /** Filter the loaded model list as the user types. Blank shows every model. */
    fun setModelQuery(query: String) {
        val current = _detail.value
        _detail.value = current.copy(
            query = query,
            models = filterModels(current.allModels, query)
        )
    }

    private fun filterModels(models: List<ServerModel>, query: String): List<ServerModel> =
        if (query.isBlank()) {
            models
        } else {
            models.filter {
                it.id.contains(query, ignoreCase = true) || it.name.contains(query, ignoreCase = true)
            }
        }

    fun clearError() {
        _list.value = _list.value.copy(error = null)
        _detail.value = _detail.value.copy(error = null)
    }
}
