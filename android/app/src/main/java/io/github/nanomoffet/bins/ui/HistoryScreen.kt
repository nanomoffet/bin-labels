package io.github.nanomoffet.bins.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.nanomoffet.bins.data.Repository
import io.github.nanomoffet.bins.net.HistoryEvent
import java.io.IOException
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/** A bin's change history. Kept on the server, so it needs a connection. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HistoryScreen(repo: Repository, code: String, onBack: () -> Unit) {
    val bin by remember(code) { repo.bin(code) }.collectAsStateWithLifecycle(null)
    var events by remember { mutableStateOf<List<HistoryEvent>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var attempt by remember { mutableIntStateOf(0) }

    LaunchedEffect(code, attempt) {
        error = null
        try {
            repo.sync() // so this phone's own recent changes are on the server first
            events = repo.history(code)
        } catch (e: IOException) {
            error = e.message
        }
    }

    Scaffold(topBar = {
        TopAppBar(title = { Text("History" + (bin?.let { " · " + binTitle(it.number, it.name) } ?: ""), maxLines = 1) },
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } })
    }) { pad ->
        val list = events
        when {
            error != null -> Column(Modifier.padding(pad).fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                EmptyState("History needs the server", error ?: "")
                Button(onClick = { attempt++ }) { Text("Try again") }
            }
            list == null -> Column(Modifier.padding(pad).fillMaxSize(), verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally) { CircularProgressIndicator() }
            list.isEmpty() -> Column(Modifier.padding(pad)) { EmptyState("No changes recorded yet", "Changes to this bin will show up here.") }
            else -> LazyColumn(Modifier.padding(pad).fillMaxSize()) {
                items(list) { e ->
                    ListItem(headlineContent = { Text(e.summary) }, supportingContent = { Text("${e.actor} · ${formatTime(e.at)}") })
                    HorizontalDivider()
                }
            }
        }
    }
}

private val timeFormat = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT)
private fun formatTime(iso: String): String =
    runCatching { timeFormat.format(Instant.parse(iso).atZone(ZoneId.systemDefault())) }.getOrDefault(iso)
