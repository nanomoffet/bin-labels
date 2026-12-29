package io.github.nanomoffet.bins.ui

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Print
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import io.github.nanomoffet.bins.app
import io.github.nanomoffet.bins.data.ItemEntity
import io.github.nanomoffet.bins.data.PhotoEntity
import io.github.nanomoffet.bins.data.Repository
import kotlinx.coroutines.launch
import java.io.File
import java.util.UUID

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BinDetailScreen(repo: Repository, code: String, onBack: () -> Unit) {
    val context = LocalContext.current
    val settings = context.app.settings
    val scope = rememberCoroutineScope()
    val bin by remember(code) { repo.bin(code) }.collectAsStateWithLifecycle(null)
    val items by remember(code) { repo.items(code) }.collectAsStateWithLifecycle(emptyList())
    val photos by remember(code) { repo.photos(code) }.collectAsStateWithLifecycle(emptyList())
    val labelBase by settings.labelBase.collectAsStateWithLifecycle()

    var menu by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var viewing by remember { mutableStateOf<PhotoEntity?>(null) }

    fun addPhotos(uris: List<Uri>) = scope.launch {
        uris.forEach { uri -> runCatching { repo.addPhoto(code, uri) }.onFailure { toast(context, it.message ?: "Couldn't add photo") } }
    }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(10)) { addPhotos(it) }
    var cameraUri by rememberSaveable { mutableStateOf<Uri?>(null) }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        cameraUri?.let { if (ok) addPhotos(listOf(it)) }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(bin?.let { binTitle(it.number, it.name) } ?: "Bin", maxLines = 1) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                actions = {
                    SyncAction(repo)
                    if (bin != null) {
                        IconButton(onClick = { editing = true }) { Icon(Icons.Default.Edit, "Edit bin") }
                        Box {
                            IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, "More options") }
                            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                DropdownMenuItem(
                                    text = { Text("Print label") }, leadingIcon = { Icon(Icons.Default.Print, null) },
                                    onClick = {
                                        menu = false
                                        val url = "${settings.server.value.base}/labels?bin=$code"
                                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                                    },
                                )
                                DropdownMenuItem(
                                    text = { Text("Delete bin") }, leadingIcon = { Icon(Icons.Default.Delete, null) },
                                    onClick = { menu = false; confirmDelete = true },
                                )
                            }
                        }
                    }
                },
            )
        },
    ) { pad ->
        val b = bin
        if (b == null) {
            Column(Modifier.padding(pad)) {
                SyncBanner(repo)
                EmptyState("Bin not on this phone yet",
                    "Code “$code”. It may have been created elsewhere since the last sync, or deleted.")
                Button(onClick = { scope.launch { repo.sync() } }, modifier = Modifier.align(Alignment.CenterHorizontally)) { Text("Sync now") }
            }
            return@Scaffold
        }
        LazyColumn(Modifier.padding(pad).fillMaxSize(), contentPadding = PaddingValues(bottom = 32.dp)) {
            item { SyncBanner(repo) }
            item {
                Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(b.name, style = MaterialTheme.typography.headlineSmall)
                        if (b.location.isNotBlank()) Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.Place, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(" ${b.location}", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (b.notes.isNotBlank()) Text(b.notes, style = MaterialTheme.typography.bodyMedium)
                        Text(if (b.number == null) "Not synced yet" else "Code ${b.code}",
                            style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Image(rememberQr(labelBase?.let { "$it/b/$code" } ?: settings.labelUrl(code)), "QR label",
                        Modifier.size(88.dp).clip(RoundedCornerShape(6.dp)).background(Color.White))
                }
            }

            item { SectionTitle("Contents (${items.size})") }
            item { AddItemRow { name, qty -> scope.launch { repo.addItem(code, name, qty) } } }
            if (items.isEmpty()) item { Text("Nothing listed yet.", Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant) }
            items(items, key = { it.uid }) { item ->
                ItemRow(item,
                    onQty = { d -> scope.launch { repo.changeQty(item.uid, d) } },
                    onDelete = { scope.launch { repo.deleteItem(item.uid) } })
                HorizontalDivider(Modifier.padding(horizontal = 16.dp))
            }

            item { SectionTitle("Photos (${photos.size})") }
            item {
                LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(photos, key = { it.uid }) { p ->
                        AsyncImage(repo.photoModel(p), null, contentScale = ContentScale.Crop,
                            modifier = Modifier.size(120.dp).clip(RoundedCornerShape(10.dp)).clickable { viewing = p })
                    }
                }
            }
            item {
                Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = {
                        val dir = File(context.cacheDir, "camera").apply { mkdirs() }
                        val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", File(dir, "${UUID.randomUUID()}.jpg"))
                        cameraUri = uri
                        camera.launch(uri)
                    }) { Icon(Icons.Default.PhotoCamera, null); Text("  Take photo") }
                    OutlinedButton(onClick = {
                        pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                    }) { Icon(Icons.Default.PhotoLibrary, null); Text("  Choose") }
                }
            }
        }
    }

    bin?.let { b ->
        if (editing) EditBinDialog(b.name, b.location, b.notes, onDismiss = { editing = false }) { n, l, no ->
            editing = false
            scope.launch { repo.updateBin(code, n, l, no) }
        }
        if (confirmDelete) AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete “${b.name}”?") },
            text = { Text("Its items and photos are deleted too, and its printed label stops working.") },
            confirmButton = { TextButton(onClick = {
                confirmDelete = false
                scope.launch { repo.deleteBin(code); onBack() }
            }) { Text("Delete") } },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
        )
    }
    viewing?.let { p ->
        PhotoViewer(repo.photoModel(p), onDismiss = { viewing = null }, onDelete = {
            viewing = null
            scope.launch { repo.deletePhoto(p.uid) }
        })
    }
}

@Composable
private fun SectionTitle(text: String) =
    Text(text, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 20.dp, bottom = 4.dp))

@Composable
private fun AddItemRow(onAdd: (String, Int) -> Unit) {
    var name by rememberSaveable { mutableStateOf("") }
    var qty by rememberSaveable { mutableStateOf("1") }
    fun submit() {
        if (name.isBlank()) return
        onAdd(name, qty.toIntOrNull() ?: 1)
        name = ""; qty = "1"
    }
    Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(name, { name = it }, placeholder = { Text("Add an item…") }, singleLine = true,
            modifier = Modifier.weight(1f),
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { submit() }))
        OutlinedTextField(qty, { v -> qty = v.filter(Char::isDigit).take(4) }, singleLine = true, modifier = Modifier.width(64.dp),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
        FilledTonalIconButton(onClick = ::submit, enabled = name.isNotBlank()) { Icon(Icons.Default.Add, "Add item") }
    }
}

@Composable
private fun ItemRow(item: ItemEntity, onQty: (Int) -> Unit, onDelete: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(item.name, Modifier.weight(1f))
        IconButton(onClick = { onQty(-1) }, enabled = item.qty > 1) { Icon(Icons.Default.Remove, "Decrease ${item.name}") }
        Text("${item.qty}", style = MaterialTheme.typography.titleMedium)
        IconButton(onClick = { onQty(1) }) { Icon(Icons.Default.Add, "Increase ${item.name}") }
        IconButton(onClick = onDelete) { Icon(Icons.Default.Close, "Remove ${item.name}", tint = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}

@Composable
private fun EditBinDialog(name0: String, location0: String, notes0: String, onDismiss: () -> Unit, onSave: (String, String, String) -> Unit) {
    var name by remember { mutableStateOf(name0) }
    var location by remember { mutableStateOf(location0) }
    var notes by remember { mutableStateOf(notes0) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Edit bin") },
        text = {
            Column {
                OutlinedTextField(name, { name = it }, label = { Text("Name") }, singleLine = true)
                OutlinedTextField(location, { location = it }, label = { Text("Location") }, singleLine = true)
                OutlinedTextField(notes, { notes = it }, label = { Text("Notes") }, minLines = 2)
            }
        },
        confirmButton = { TextButton(onClick = { onSave(name, location, notes) }, enabled = name.isNotBlank()) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun PhotoViewer(model: Any?, onDismiss: () -> Unit, onDelete: () -> Unit) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Card(Modifier.padding(16.dp)) {
            AsyncImage(model, null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxWidth().aspectRatio(0.75f))
            Row(Modifier.fillMaxWidth().padding(8.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                TextButton(onClick = onDelete) { Icon(Icons.Default.Delete, null); Text(" Delete") }
                TextButton(onClick = onDismiss) { Text("Close") }
            }
        }
    }
}
