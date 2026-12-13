package com.aicode.feature.server.presentation

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aicode.feature.server.data.ServerCatalogRepository
import com.aicode.feature.server.data.ServerFileContent
import com.aicode.feature.server.data.ServerFileEntry
import com.aicode.feature.server.data.ServerSettingsRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

/** One visible row in the server file tree. */
data class ServerFileRow(
    val entry: ServerFileEntry,
    val depth: Int,
    val expanded: Boolean,
    val loading: Boolean
)

/** State of the server workspace file tree. */
data class ServerFilesUiState(
    val loading: Boolean = false,
    val rootName: String = "workspace",
    val rootPath: String = ".",
    val rows: List<ServerFileRow> = emptyList(),
    val error: String? = null,
    val fromCache: Boolean = false,
    val openFile: ServerFileContent? = null,
    val fileLoading: String? = null,
    val fileError: String? = null,
    val unsupportedPath: String? = null
)

/**
 * File tree for the files the server keeps in its workspace. Folders are read
 * one at a time from /api/files when they open, so a big project stays fast.
 * The last loaded tree is cached by [ServerCatalogRepository].
 */
@HiltViewModel
class ServerFilesViewModel @Inject constructor(
    private val catalog: ServerCatalogRepository,
    private val settings: ServerSettingsRepository,
    @param:ApplicationContext private val context: Context
) : ViewModel() {

    private val _state = MutableStateFlow(ServerFilesUiState())
    val state: StateFlow<ServerFilesUiState> = _state.asStateFlow()

    private var children: Map<String, List<ServerFileEntry>> = emptyMap()
    private var expanded: Set<String> = emptySet()
    private var loadingPath: String? = null
    private var loadedOnce = false
    private var loadJob: Job? = null
    private var baseUrl: String = ""

    fun ensureLoaded() {
        if (loadedOnce) return
        loadedOnce = true
        load(force = false)
    }

    fun load(force: Boolean = true) {
        if (loadJob?.isActive == true) return
        _state.value = _state.value.copy(loading = true, error = null)
        loadJob = viewModelScope.launch {
            baseUrl = ServerSettingsRepository.normalizeUrl(settings.config().url)
            val snapshot = catalog.loadTree(force)
            val tree = snapshot.data
            if (tree == null) {
                _state.value = _state.value.copy(
                    loading = false,
                    error = snapshot.error ?: "Cannot read the workspace",
                    fromCache = snapshot.fromCache
                )
                return@launch
            }
            children = flatten(tree)
            expanded = expanded.filter { it in children || it == "." }.toSet()
            _state.value = _state.value.copy(
                loading = false,
                rootName = tree.name.ifBlank { "workspace" },
                rootPath = tree.path.ifBlank { "." },
                error = null,
                fromCache = snapshot.fromCache,
                rows = buildRows()
            )
        }
    }

    /** Open or close a folder. A folder without children is read from /api/files. */
    fun toggle(path: String) {
        if (path in expanded) {
            expanded = expanded - path
            _state.value = _state.value.copy(rows = buildRows())
            return
        }
        expanded = expanded + path
        if (children[path].isNullOrEmpty()) {
            loadingPath = path
            _state.value = _state.value.copy(rows = buildRows())
            viewModelScope.launch {
                val snapshot = catalog.loadDirectory(path)
                if (snapshot.data != null) {
                    children = children + (path to snapshot.data.entries)
                }
                loadingPath = null
                _state.value = _state.value.copy(
                    rows = buildRows(),
                    error = snapshot.error
                )
            }
        } else {
            _state.value = _state.value.copy(rows = buildRows())
        }
    }

    /** Read one text file. Binary files are reported, not decoded. */
    fun open(path: String) {
        _state.value = _state.value.copy(fileLoading = path, fileError = null, unsupportedPath = null)
        viewModelScope.launch {
            val snapshot = catalog.loadFile(path)
            val file = snapshot.data
            _state.value = _state.value.copy(
                fileLoading = null,
                openFile = file?.takeIf { !it.binary },
                fileError = when {
                    file == null -> snapshot.error ?: "Cannot open this file"
                    file.binary -> null
                    else -> null
                },
                unsupportedPath = file?.takeIf { it.binary && it.previewUrl == null }?.path
            )
            if (file != null && file.previewUrl != null) {
                openPreview(file.previewUrl)
            }
        }
    }

    fun closeFile() {
        _state.value = _state.value.copy(openFile = null, fileError = null, unsupportedPath = null)
    }

    /** Full URL of a preview link, so the phone can open it in a browser or viewer. */
    fun absolutePreviewUrl(previewUrl: String): String =
        if (previewUrl.startsWith("http")) previewUrl else "$baseUrl$previewUrl"

    private fun openPreview(previewUrl: String) {
        val url = absolutePreviewUrl(previewUrl)
        _state.value = _state.value.copy(openFile = null)
        runCatching {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        }
    }

    private fun flatten(node: ServerFileEntry): Map<String, List<ServerFileEntry>> {
        val map = mutableMapOf<String, List<ServerFileEntry>>()
        fun walk(item: ServerFileEntry) {
            if (item.isFolder) {
                map[item.path] = item.children
                item.children.forEach(::walk)
            }
        }
        walk(node)
        return map
    }

    private fun buildRows(): List<ServerFileRow> {
        val rows = mutableListOf<ServerFileRow>()
        fun walk(list: List<ServerFileEntry>, depth: Int) {
            list.forEach { entry ->
                rows += ServerFileRow(
                    entry = entry,
                    depth = depth,
                    expanded = entry.path in expanded,
                    loading = entry.path == loadingPath
                )
                if (entry.isFolder && entry.path in expanded) {
                    walk(children[entry.path].orEmpty(), depth + 1)
                }
            }
        }
        walk(children["."].orEmpty(), 0)
        return rows
    }
}
