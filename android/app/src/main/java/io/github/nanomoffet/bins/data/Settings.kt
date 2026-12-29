package io.github.nanomoffet.bins.data

import android.content.Context
import android.os.Build
import android.provider.Settings as AndroidSettings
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

    /** Whether the server can list items from a photo. Learned on sync. */
    private val _aiEnabled = MutableStateFlow(prefs.getBoolean("aiEnabled", false))
    val aiEnabled: StateFlow<Boolean> = _aiEnabled.asStateFlow()

    /** The phone's own name ("Sam's Pixel"), or its model. */
    private val defaultDeviceName: String =
        AndroidSettings.Global.getString(context.contentResolver, AndroidSettings.Global.DEVICE_NAME)?.takeIf { it.isNotBlank() }
            ?: Build.MODEL

    /** Name shown in each bin's history for changes made on this phone. */
    private val _clientName = MutableStateFlow(prefs.getString("clientName", null) ?: defaultDeviceName)
    val clientName: StateFlow<String> = _clientName.asStateFlow()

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

    fun setClientName(name: String) {
        val n = name.trim().take(40).ifEmpty { defaultDeviceName }
        prefs.edit { putString("clientName", n) }
        _clientName.value = n
    }

    fun setLabelBase(url: String) {
        if (url == _labelBase.value) return
        prefs.edit { putString("labelBase", url) }
        _labelBase.value = url
    }

    fun setAiEnabled(on: Boolean) {
        if (on == _aiEnabled.value) return
        prefs.edit { putBoolean("aiEnabled", on) }
        _aiEnabled.value = on
    }

    fun labelUrl(code: String) = "${labelBase.value ?: server.value.base}/b/$code"
}
