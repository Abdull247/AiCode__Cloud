package com.aicode.feature.server.data

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/** One model choice made in the chat model sheet. */
data class ServerModelChoice(val vendorId: String, val model: String, val label: String)

/**
 * Keeps the last model picked in the chat model sheet. The chat header and the
 * model icon show it before the session loads.
 */
@Singleton
class ServerModelStore @Inject constructor(
    @param:ApplicationContext context: Context
) {
    private val prefs = context.getSharedPreferences("server_model_choice", Context.MODE_PRIVATE)
    private val _choice = MutableStateFlow(read())
    val choice: StateFlow<ServerModelChoice?> = _choice.asStateFlow()

    fun set(vendorId: String, model: String, label: String) {
        prefs.edit()
            .putString(KEY_VENDOR, vendorId)
            .putString(KEY_MODEL, model)
            .putString(KEY_LABEL, label)
            .apply()
        _choice.value = ServerModelChoice(vendorId, model, label)
    }

    fun clear() {
        prefs.edit().clear().apply()
        _choice.value = null
    }

    private fun read(): ServerModelChoice? {
        val vendor = prefs.getString(KEY_VENDOR, null) ?: return null
        val model = prefs.getString(KEY_MODEL, null) ?: return null
        return ServerModelChoice(vendor, model, prefs.getString(KEY_LABEL, null).orEmpty())
    }

    private companion object {
        const val KEY_VENDOR = "vendor_id"
        const val KEY_MODEL = "model"
        const val KEY_LABEL = "label"
    }
}
