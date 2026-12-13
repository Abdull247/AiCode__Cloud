package com.aicode.feature.server.data

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

private val Context.serverPreferences by preferencesDataStore(name = "server_prefs")

/** Server address and access password. Both are required for remote mode. */
data class ServerConfig(
    val url: String = "",
    val password: String = ""
) {
    val isConfigured: Boolean get() = url.isNotBlank() && password.isNotBlank()
}

/**
 * Stores the one mandatory app setting: the AiCode server URL and password.
 * All AI settings (providers, models, tools) now live on the server.
 */
@Singleton
class ServerSettingsRepository @Inject constructor(
    @param:ApplicationContext private val context: Context
) {
    private companion object {
        val URL_KEY = stringPreferencesKey("server_url")
        val PASSWORD_KEY = stringPreferencesKey("server_password")
    }

    val configFlow: Flow<ServerConfig> = context.serverPreferences.data.map { prefs ->
        ServerConfig(
            url = prefs[URL_KEY].orEmpty(),
            password = prefs[PASSWORD_KEY].orEmpty()
        )
    }

    suspend fun config(): ServerConfig = configFlow.first()

    suspend fun save(url: String, password: String) {
        context.serverPreferences.edit {
            it[URL_KEY] = normalizeUrl(url)
            it[PASSWORD_KEY] = password.trim()
        }
    }

    suspend fun clear() {
        context.serverPreferences.edit { it.clear() }
    }

    companion object {
        /** Accepts `host:port`, `http://host:port` or `https://host`, and drops trailing slashes. */
        fun normalizeUrl(raw: String): String {
            var value = raw.trim().trimEnd('/')
            if (value.isEmpty()) return value
            if (!value.startsWith("http://") && !value.startsWith("https://")) {
                value = "http://$value"
            }
            return value
        }
    }
}
