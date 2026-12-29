package io.github.nanomoffet.bins.data

import android.content.Context
import androidx.core.content.edit
import io.github.nanomoffet.bins.BuildConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class ServerConfig(val serverUrl: String, val user: String, val password: String) {
    val base: String get() = serverUrl.trim().trimEnd('/')
}

class Settings(context: Context) {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    private val _server = MutableStateFlow(readServer())
    val server: StateFlow<ServerConfig> = _server.asStateFlow()

    /** The server's BASE_URL: the address printed in QR labels. Learned on sync. */
    private val _labelBase = MutableStateFlow(prefs.getString("labelBase", null))
    val labelBase: StateFlow<String?> = _labelBase.asStateFlow()

    private fun readServer() = ServerConfig(
        prefs.getString("serverUrl", null) ?: BuildConfig.DEFAULT_SERVER,
        prefs.getString("user", "")!!,
        prefs.getString("password", "")!!,
    )

    fun saveServer(config: ServerConfig) {
        prefs.edit {
            putString("serverUrl", config.base)
            putString("user", config.user.trim())
            putString("password", config.password)
        }
        _server.value = readServer()
    }

    fun setLabelBase(url: String) {
        if (url == _labelBase.value) return
        prefs.edit { putString("labelBase", url) }
        _labelBase.value = url
    }

    fun labelUrl(code: String) = "${labelBase.value ?: server.value.base}/b/$code"
}
