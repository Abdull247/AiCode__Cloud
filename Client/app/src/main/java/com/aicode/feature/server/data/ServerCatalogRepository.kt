package com.aicode.feature.server.data

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Loads the vendor catalog from the server and keeps the last good copy on the phone.
 * When the server is unreachable the cached copy is returned, so the pages still work
 * offline. A reload always tries the network first.
 */
@Singleton
class ServerCatalogRepository @Inject constructor(
    private val api: ServerApiClient,
    private val settings: ServerSettingsRepository,
    @param:ApplicationContext context: Context
) {
    /** Data plus where it came from. [error] is set when the network copy failed. */
    data class Snapshot<T>(
        val data: T,
        val fromCache: Boolean,
        val error: String? = null
    )

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val prefs = context.getSharedPreferences("server_catalog_cache", Context.MODE_PRIVATE)

    private fun write(key: String, encoded: String) {
        runCatching { prefs.edit().putString(key, encoded).apply() }
    }

    private inline fun <reified T> read(key: String): T? {
        val raw = prefs.getString(key, null) ?: return null
        return runCatching { json.decodeFromString<T>(raw) }.getOrNull()
    }

    suspend fun loadVendors(force: Boolean): Snapshot<List<ServerVendor>> {
        val cached = read<List<ServerVendor>>(KEY_VENDORS).orEmpty()
        val config = settings.config()
        if (!config.isConfigured) {
            return Snapshot(cached, fromCache = true, error = "The server is not set up")
        }
        val fresh = api.fetchVendors(config.url, config.password)
        fresh.getOrNull()?.let { list ->
            write(KEY_VENDORS, json.encodeToString(list))
            return Snapshot(list, fromCache = false)
        }
        return Snapshot(cached, fromCache = true, error = fresh.exceptionOrNull()?.message ?: "Cannot reach the server")
    }

    suspend fun loadVendor(id: String, force: Boolean): Snapshot<ServerVendor?> {
        val key = "$KEY_VENDOR_PREFIX$id"
        val cached = read<ServerVendor>(key)
        val config = settings.config()
        if (!config.isConfigured) {
            return Snapshot(cached, fromCache = true, error = "The server is not set up")
        }
        val fresh = api.fetchVendor(config.url, config.password, id)
        fresh.getOrNull()?.let { vendor ->
            write(key, json.encodeToString(vendor))
            return Snapshot(vendor, fromCache = false)
        }
        return Snapshot(cached, fromCache = true, error = fresh.exceptionOrNull()?.message ?: "Cannot reach the server")
    }

    suspend fun loadModels(providerId: String, query: String, force: Boolean): Snapshot<List<ServerModel>> {
        val key = "$KEY_MODELS_PREFIX$providerId"
        val cached = read<List<ServerModel>>(key).orEmpty()
        val config = settings.config()
        if (!config.isConfigured) {
            return Snapshot(cached, fromCache = true, error = "The server is not set up")
        }
        val fresh = api.fetchModels(config.url, config.password, providerId, query)
        fresh.getOrNull()?.let { list ->
            if (query.isBlank()) write(key, json.encodeToString(list))
            return Snapshot(list, fromCache = false)
        }
        return Snapshot(cached, fromCache = true, error = fresh.exceptionOrNull()?.message ?: "Cannot reach the server")
    }

    /** Every model of every vendor, cached for the chat model sheet. */
    suspend fun loadAllModels(force: Boolean): Snapshot<List<ServerModel>> {
        val cached = read<List<ServerModel>>(KEY_ALL_MODELS).orEmpty()
        val config = settings.config()
        if (!config.isConfigured) {
            return Snapshot(cached, fromCache = true, error = "The server is not set up")
        }
        val fresh = api.fetchAllModels(config.url, config.password)
        fresh.getOrNull()?.let { list ->
            write(KEY_ALL_MODELS, json.encodeToString(list))
            return Snapshot(list, fromCache = false)
        }
        return Snapshot(cached, fromCache = true, error = fresh.exceptionOrNull()?.message ?: "Cannot reach the server")
    }

    /** Vendor ids in the saved catalog. Used to avoid sending an unknown vendor to the server. */
    fun cachedVendorIds(): Set<String> =
        read<List<ServerVendor>>(KEY_VENDORS).orEmpty().mapTo(mutableSetOf()) { it.id }

    suspend fun loadTree(force: Boolean): Snapshot<ServerFileEntry?> {
        val cached = read<ServerFileEntry>(KEY_TREE)
        val config = settings.config()
        if (!config.isConfigured) {
            return Snapshot(cached, fromCache = true, error = "The server is not set up")
        }
        val fresh = api.fetchTree(config.url, config.password)
        fresh.getOrNull()?.let { tree ->
            write(KEY_TREE, json.encodeToString(tree))
            return Snapshot(tree, fromCache = false)
        }
        return Snapshot(cached, fromCache = true, error = fresh.exceptionOrNull()?.message ?: "Cannot reach the server")
    }

    suspend fun loadDirectory(path: String): Snapshot<ServerDirectoryListing?> {
        val key = "$KEY_DIR_PREFIX$path"
        val cached = read<ServerDirectoryListing>(key)
        val config = settings.config()
        if (!config.isConfigured) {
            return Snapshot(cached, fromCache = true, error = "The server is not set up")
        }
        val fresh = api.fetchDirectory(config.url, config.password, path)
        fresh.getOrNull()?.let { listing ->
            write(key, json.encodeToString(listing))
            return Snapshot(listing, fromCache = false)
        }
        return Snapshot(cached, fromCache = true, error = fresh.exceptionOrNull()?.message ?: "Cannot reach the server")
    }

    suspend fun loadFile(path: String): Snapshot<ServerFileContent?> {
        val key = "$KEY_FILE_PREFIX$path"
        val cached = read<ServerFileContent>(key)
        val config = settings.config()
        if (!config.isConfigured) {
            return Snapshot(cached, fromCache = true, error = "The server is not set up")
        }
        val fresh = api.fetchFileContent(config.url, config.password, path)
        fresh.getOrNull()?.let { file ->
            write(key, json.encodeToString(file))
            return Snapshot(file, fromCache = false)
        }
        return Snapshot(cached, fromCache = true, error = fresh.exceptionOrNull()?.message ?: "Cannot reach the server")
    }

    /** Drop every cached copy. Used when the server address changes. */
    fun clear() {
        prefs.edit().clear().apply()
    }

    private companion object {
        const val KEY_VENDORS = "vendors"
        const val KEY_ALL_MODELS = "models_all"
        const val KEY_TREE = "file_tree"
        const val KEY_VENDOR_PREFIX = "vendor_"
        const val KEY_MODELS_PREFIX = "models_"
        const val KEY_DIR_PREFIX = "dir_"
        const val KEY_FILE_PREFIX = "file_"
    }
}
