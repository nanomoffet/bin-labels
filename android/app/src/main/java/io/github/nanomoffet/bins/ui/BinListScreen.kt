package io.github.nanomoffet.bins.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.nanomoffet.bins.data.BinWithItems
import io.github.nanomoffet.bins.data.Repository
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BinListScreen(repo: Repository, onOpen: (String) -> Unit, onSettings: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var query by rememberSaveable { mutableStateOf("") }
    val bins by remember(query) { repo.bins(query) }.collectAsStateWithLifecycle(null)
    var creating by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Bins") },
                actions = {
                    SyncAction(repo)
                    IconButton(onClick = { scanLabel(context, onOpen) }) { Icon(Icons.Default.QrCodeScanner, "Scan a label") }
                    IconButton(onClick = onSettings) { Icon(Icons.Default.Settings, "Settings") }
                },
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(onClick = { creating = true }, icon = { Icon(Icons.Default.Add, null) }, text = { Text("New bin") })
        },
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            SyncBanner(repo)
            OutlinedTextField(
                value = query, onValueChange = { query = it },
                placeholder = { Text("Find an item…") },
                leadingIcon = { Icon(Icons.Default.Search, null) },
                trailingIcon = { if (query.isNotEmpty()) IconButton({ query = "" }) { Icon(Icons.Default.Clear, "Clear") } },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            )
            val list = bins ?: return@Column
            when {
                list.isEmpty() && query.isNotBlank() -> EmptyState("Nothing matches “$query”", "Try another word.")
                list.isEmpty() -> EmptyState("No bins yet", "Tap New bin to add one, or check the server address in Settings.")
                else -> LazyColumn(contentPadding = PaddingValues(bottom = 96.dp)) {
                    items(list, key = { it.bin.code }) { b ->
                        BinRow(b, query.trim(), onClick = { onOpen(b.bin.code) })
                        HorizontalDivider()
                    }
                }
            }
        }
    }

    if (creating) {
        NewBinDialog(
            onDismiss = { creating = false },
            onCreate = { name, location ->
                creating = false
                scope.launch { onOpen(repo.createBin(name, location)) }
            },
        )
    }
}

@Composable
private fun BinRow(b: BinWithItems, query: String, onClick: () -> Unit) {
    val matches = if (query.isEmpty()) emptyList() else b.items.filter { it.name.contains(query, ignoreCase = true) }
    ListItem(
        modifier = Modifier.clickable(onClick = onClick),
        overlineContent = b.bin.location.takeIf { it.isNotBlank() }?.let { { Text(it) } },
        headlineContent = {
            Text(buildAnnotatedString {
                withStyle(SpanStyle(color = MaterialTheme.colorScheme.onSurfaceVariant)) {
                    append(b.bin.number?.let { "#$it  " } ?: "new  ")
                }
                withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append(b.bin.name) }
            })
        },
        supportingContent = {
            val text = when {
                matches.isNotEmpty() -> buildAnnotatedString {
                    matches.forEachIndexed { i, it ->
                        if (i > 0) append(", ")
                        withStyle(SpanStyle(background = MaterialTheme.colorScheme.tertiaryContainer)) { append(it.name) }
                        if (it.qty > 1) append(" ×${it.qty}")
                    }
                }
                b.items.isEmpty() -> buildAnnotatedString { append("empty") }
                else -> buildAnnotatedString {
                    append(b.items.sortedBy { it.position }.take(6).joinToString(", ") { it.name })
                    if (b.items.size > 6) append("…")
                }
            }
            Text(text, maxLines = 2)
        },
    )
}

@Composable
fun NewBinDialog(onDismiss: () -> Unit, onCreate: (String, String) -> Unit) {
    var name by remember { mutableStateOf("") }
    var location by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("New bin") },
        text = {
            Column {
                OutlinedTextField(name, { name = it }, label = { Text("Name") }, singleLine = true,
                    placeholder = { Text("Holiday lights") },
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences))
                OutlinedTextField(location, { location = it }, label = { Text("Location") }, singleLine = true,
                    placeholder = { Text("Garage shelf 2") },
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences))
            }
        },
        confirmButton = { TextButton(onClick = { onCreate(name, location) }, enabled = name.isNotBlank()) { Text("Create") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
