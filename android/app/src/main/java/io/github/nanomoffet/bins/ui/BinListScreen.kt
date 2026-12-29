package io.github.nanomoffet.bins.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Print
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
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
import io.github.nanomoffet.bins.data.ItemHit
import io.github.nanomoffet.bins.data.Repository
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BinListScreen(repo: Repository, onOpen: (String) -> Unit, onScanned: (String) -> Unit, onSettings: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var query by rememberSaveable { mutableStateOf("") }
    var location by rememberSaveable { mutableStateOf<String?>(null) }
    var tag by rememberSaveable { mutableStateOf<String?>(null) }
    val bins by remember(query) { repo.bins(query) }.collectAsStateWithLifecycle(null)
    val hits by remember(query) { if (query.isBlank()) flowOf(emptyList()) else repo.itemHits(query) }.collectAsStateWithLifecycle(emptyList())
    val locations by repo.locations.collectAsStateWithLifecycle(emptyList())
    val tags by repo.tags.collectAsStateWithLifecycle(emptyList())
    var creating by remember { mutableStateOf(false) }
    // Long-press a bin to start selecting bins to print labels for.
    var selected by rememberSaveable { mutableStateOf(emptyList<String>()) }
    var printing by remember { mutableStateOf(false) }
    val selecting = selected.isNotEmpty()

    // Filters apply to the bin list; while searching, results cover everything.
    val searching = query.isNotBlank()
    val shown = bins?.filter { b ->
        searching || ((location == null || b.bin.location == location) && (tag == null || tag in b.bin.tagList))
    }

    Scaffold(
        topBar = {
            if (selecting) TopAppBar(
                title = { Text("${selected.size} selected") },
                navigationIcon = { IconButton(onClick = { selected = emptyList() }) { Icon(Icons.Default.Close, "Stop selecting") } },
                actions = {
                    TextButton(onClick = { selected = shown.orEmpty().map { it.bin.code } }) { Text("All") }
                    IconButton(onClick = { printing = true }) { Icon(Icons.Default.Print, "Print labels") }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
            ) else TopAppBar(
                title = { Text("Bins") },
                actions = {
                    SyncAction(repo)
                    IconButton(onClick = { scanLabel(context, onScanned) }) { Icon(Icons.Default.QrCodeScanner, "Scan a label") }
                    IconButton(onClick = onSettings) { Icon(Icons.Default.Settings, "Settings") }
                },
            )
        },
        floatingActionButton = {
            if (!selecting) ExtendedFloatingActionButton(onClick = { creating = true }, icon = { Icon(Icons.Default.Add, null) }, text = { Text("New bin") })
        },
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            SyncBanner(repo)
            OutlinedTextField(
                value = query, onValueChange = { query = it },
                placeholder = { Text("Find an item…") },
                leadingIcon = { Icon(Icons.Default.Search, null) },
                trailingIcon = { if (query.isNotEmpty()) IconButton({ query = "" }) { Icon(Icons.Default.Clear, "Clear search") } },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            )
            if (!searching && (locations.isNotEmpty() || tags.isNotEmpty())) {
                Filters(locations, tags, location, tag, onLocation = { location = it }, onTag = { tag = it })
            }
            val list = shown ?: return@Column
            fun toggle(code: String) { selected = if (code in selected) selected - code else selected + code }
            val rowClick: (String) -> Unit = { code -> if (selecting) toggle(code) else onOpen(code) }
            when {
                searching && list.isEmpty() && hits.isEmpty() -> EmptyState("Nothing matches “$query”", "Try a shorter or different word.")
                list.isEmpty() && (location != null || tag != null) -> EmptyState("No bins match these filters", "Clear a filter to see more.")
                list.isEmpty() -> EmptyState("No bins yet", "Tap New bin to add one, or check the server address in Settings.")
                else -> LazyColumn(contentPadding = PaddingValues(bottom = 96.dp)) {
                    if (searching && hits.isNotEmpty()) {
                        item { Header("${hits.size} item${if (hits.size == 1) "" else "s"}") }
                        items(hits, key = { "i" + it.uid }) { h -> ItemHitRow(h, onClick = { onOpen(h.binCode) }); HorizontalDivider() }
                        if (list.isNotEmpty()) item { Header("${list.size} bin${if (list.size == 1) "" else "s"}") }
                    }
                    items(list, key = { it.bin.code }) { b ->
                        BinRow(b, selected = b.bin.code in selected, onClick = { rowClick(b.bin.code) }, onLongClick = { toggle(b.bin.code) })
                        HorizontalDivider()
                    }
                }
            }
        }
    }

    if (creating) {
        NewBinDialog(
            locations = locations, tags = tags,
            onDismiss = { creating = false },
            onCreate = { name, loc, t ->
                creating = false
                scope.launch { onOpen(repo.createBin(name, loc, t)) }
            },
        )
    }
    if (printing) LabelSizeDialog(selected.size, onDismiss = { printing = false }) { size ->
        printing = false
        val codes = selected
        selected = emptyList()
        scope.launch { printLabels(context, codes, size) }
    }
}

@Composable
private fun Header(text: String) = Text(text, style = MaterialTheme.typography.titleSmall,
    color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(start = 16.dp, top = 16.dp, bottom = 4.dp))

@Composable
private fun Filters(
    locations: List<String>, tags: List<String>, location: String?, tag: String?,
    onLocation: (String?) -> Unit, onTag: (String?) -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (locations.isNotEmpty()) item {
            Box {
                FilterChip(
                    selected = location != null, onClick = { menu = true },
                    label = { Text(location ?: "All locations", maxLines = 1) },
                    leadingIcon = { Icon(Icons.Default.Place, null) },
                    trailingIcon = { Icon(Icons.Default.ArrowDropDown, null) },
                )
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(text = { Text("All locations") }, onClick = { onLocation(null); menu = false })
                    locations.forEach { l -> DropdownMenuItem(text = { Text(l) }, onClick = { onLocation(l); menu = false }) }
                }
            }
        }
        items(tags) { t ->
            FilterChip(selected = tag == t, onClick = { onTag(if (tag == t) null else t) }, label = { Text(t) },
                leadingIcon = if (tag == t) { { Icon(Icons.Default.CheckCircle, null) } } else null)
        }
    }
}

@Composable
private fun ItemHitRow(h: ItemHit, onClick: () -> Unit) {
    ListItem(
        modifier = Modifier.clickable(onClick = onClick),
        headlineContent = {
            Text(buildAnnotatedString {
                withStyle(SpanStyle(fontWeight = FontWeight.SemiBold, background = MaterialTheme.colorScheme.tertiaryContainer)) { append(h.name) }
                if (h.qty > 1) append("  ×${h.qty}")
            })
        },
        supportingContent = {
            Text("in ${binTitle(h.binNumber, h.binName)}" + (if (h.location.isNotBlank()) " · ${h.location}" else ""))
        },
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun BinRow(b: BinWithItems, selected: Boolean, onClick: () -> Unit, onLongClick: () -> Unit) {
    ListItem(
        modifier = Modifier.combinedClickable(onClick = onClick, onLongClick = onLongClick, onLongClickLabel = "Select for printing"),
        colors = if (selected) ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.secondaryContainer) else ListItemDefaults.colors(),
        leadingContent = if (selected) { { Icon(Icons.Default.CheckCircle, "Selected", tint = MaterialTheme.colorScheme.primary) } } else null,
        overlineContent = (listOfNotNull(b.bin.location.takeIf { it.isNotBlank() }) + b.bin.tagList.map { "#$it" })
            .takeIf { it.isNotEmpty() }?.let { { Text(it.joinToString("  ·  "), maxLines = 1) } },
        headlineContent = {
            Text(buildAnnotatedString {
                withStyle(SpanStyle(color = MaterialTheme.colorScheme.onSurfaceVariant)) {
                    append(b.bin.number?.let { "#$it  " } ?: "new  ")
                }
                withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append(b.bin.name) }
            })
        },
        supportingContent = {
            val text = if (b.items.isEmpty()) "empty" else
                b.items.sortedBy { it.position }.take(6).joinToString(", ") { it.name } + if (b.items.size > 6) "…" else ""
            Text(text, maxLines = 2)
        },
    )
}

@Composable
fun NewBinDialog(locations: List<String>, tags: List<String>, onDismiss: () -> Unit, onCreate: (String, String, String) -> Unit) {
    var name by remember { mutableStateOf("") }
    var location by remember { mutableStateOf("") }
    var tagText by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("New bin") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                OutlinedTextField(name, { name = it }, label = { Text("Name") }, singleLine = true,
                    placeholder = { Text("Holiday lights") }, modifier = Modifier.fillMaxWidth(),
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences))
                LocationField(location, { location = it }, locations)
                TagsField(tagText, { tagText = it }, tags)
            }
        },
        confirmButton = { TextButton(onClick = { onCreate(name, location, tagText) }, enabled = name.isNotBlank()) { Text("Create") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
