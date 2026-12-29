package io.github.nanomoffet.bins.ui

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings as AndroidSettings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.nanomoffet.bins.app
import io.github.nanomoffet.bins.data.ServerConfig
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val app = context.app
    val scope = rememberCoroutineScope()
    val current = app.settings.server.value
    var url by remember { mutableStateOf(current.serverUrl) }
    var user by remember { mutableStateOf(current.user) }
    var password by remember { mutableStateOf(current.password) }
    var result by remember { mutableStateOf<String?>(null) }
    var name by remember { mutableStateOf(app.settings.clientName.value) }
    val status by app.repo.syncStatus.collectAsStateWithLifecycle()
    val labelBase by app.settings.labelBase.collectAsStateWithLifecycle()

    Scaffold(topBar = {
        TopAppBar(title = { Text("Settings") },
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } })
    }) { pad ->
        Column(Modifier.padding(pad).padding(16.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Server", style = MaterialTheme.typography.titleMedium)
            OutlinedTextField(url, { url = it }, label = { Text("Server address") }, singleLine = true,
                placeholder = { Text("http://192.168.4.33:3000") }, modifier = Modifier.fillMaxWidth(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
            OutlinedTextField(user, { user = it }, label = { Text("Username (if the server requires one)") },
                singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(password, { password = it }, label = { Text("Password") }, singleLine = true,
                visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
            Button(enabled = !status.running, onClick = {
                app.settings.saveServer(ServerConfig(url, user, password))
                result = "Connecting…"
                scope.launch { result = if (app.repo.sync()) "Connected and synced ✓" else "Couldn't sync: ${app.repo.syncStatus.value.error}" }
            }) { Text("Save and sync") }
            result?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }

            HorizontalDivider()
            Text("This phone", style = MaterialTheme.typography.titleMedium)
            OutlinedTextField(name, { name = it }, label = { Text("Name shown in bin history") }, singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                supportingText = { Text("Changes made on this phone are listed under this name. If the server has logins, your username is shown too.") })
            OutlinedButton(onClick = { app.settings.setClientName(name); name = app.settings.clientName.value; toast(context, "Saved") },
                enabled = name.trim() != app.settings.clientName.value) { Text("Save name") }

            HorizontalDivider()
            Text("Opening labels in the app", style = MaterialTheme.typography.titleMedium)
            Text(
                "Scan labels with the scan button in this app. To make your phone's camera open label links " +
                    "here too, turn on this app's link in “Open by default”." +
                    (labelBase?.let { "\n\nLabels point to: $it" } ?: ""),
                style = MaterialTheme.typography.bodyMedium,
            )
            if (labelBase?.let(::hostIsIp) == true) Text(
                "Labels point to an IP address. If it changes, printed labels stop working, so set the server's " +
                    "BASE_URL to a hostname before printing many. (Scanning with this app still works, because it only reads the bin code.)",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error,
            )
            if (Build.VERSION.SDK_INT >= 31) {
                OutlinedButton(onClick = {
                    context.startActivity(Intent(AndroidSettings.ACTION_APP_OPEN_BY_DEFAULT_SETTINGS,
                        Uri.parse("package:${context.packageName}")))
                }) { Text("Open by default settings") }
            }
        }
    }
}

private fun hostIsIp(url: String): Boolean {
    val host = Uri.parse(url).host ?: return false
    return host.matches(Regex("""\d{1,3}(\.\d{1,3}){3}""")) || host.contains(':')
}
