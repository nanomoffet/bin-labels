package io.github.nanomoffet.bins.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.foundation.clickable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import io.github.nanomoffet.bins.data.BinEntity

/** Location text field that suggests locations already in use, so they stay consistent. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LocationField(value: String, onChange: (String) -> Unit, known: List<String>, modifier: Modifier = Modifier) {
    var open by remember { mutableStateOf(false) }
    val matches = known.filter { it.contains(value.trim(), ignoreCase = true) && !it.equals(value.trim(), ignoreCase = true) }.take(8)
    ExposedDropdownMenuBox(expanded = open && matches.isNotEmpty(), onExpandedChange = { open = it }, modifier = modifier) {
        OutlinedTextField(
            value, { onChange(it); open = true },
            label = { Text("Location") }, placeholder = { Text("Garage shelf 2") }, singleLine = true,
            trailingIcon = { if (known.isNotEmpty()) ExposedDropdownMenuDefaults.TrailingIcon(expanded = open && matches.isNotEmpty()) },
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
            modifier = Modifier.fillMaxWidth().menuAnchor(MenuAnchorType.PrimaryEditable, true),
        )
        ExposedDropdownMenu(expanded = open && matches.isNotEmpty(), onDismissRequest = { open = false }) {
            matches.forEach { loc ->
                DropdownMenuItem(text = { Text(loc) }, onClick = { onChange(loc); open = false })
            }
        }
    }
}

/** Comma-separated tags, with the tags already in use offered as one-tap chips. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TagsField(value: String, onChange: (String) -> Unit, known: List<String>) {
    val current = value.split(',').map { it.trim().lowercase() }.filter { it.isNotEmpty() }.toSet()
    Column {
        OutlinedTextField(value, onChange, label = { Text("Tags") }, placeholder = { Text("camping, holiday") },
            singleLine = true, modifier = Modifier.fillMaxWidth(),
            supportingText = { Text("Separate with commas") })
        val offer = known.filter { it !in current }.take(12)
        if (offer.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            offer.forEach { tag ->
                SuggestionChip(onClick = {
                    val parts = value.split(',').map { it.trim() }.filter { it.isNotEmpty() }
                    onChange((parts + tag).joinToString(", "))
                }, label = { Text("+ $tag") })
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TagChips(tags: List<String>, onClick: ((String) -> Unit)? = null) {
    if (tags.isEmpty()) return
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        tags.forEach { t -> AssistChip(onClick = { onClick?.invoke(t) }, label = { Text(t) }) }
    }
}

/** Searchable list of bins to move an item into. */
@Composable
fun BinPickerDialog(title: String, bins: List<BinEntity>, onDismiss: () -> Unit, onPick: (BinEntity) -> Unit) {
    var q by remember { mutableStateOf("") }
    val shown = bins.filter { q.isBlank() || "${it.number ?: ""} ${it.name} ${it.location}".contains(q.trim(), ignoreCase = true) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                OutlinedTextField(q, { q = it }, placeholder = { Text("Find a bin…") }, singleLine = true,
                    leadingIcon = { Icon(Icons.Default.Search, null) }, modifier = Modifier.fillMaxWidth())
                LazyColumn(Modifier.heightIn(max = 360.dp).padding(top = 8.dp)) {
                    items(shown, key = { it.code }) { b ->
                        ListItem(
                            headlineContent = { Text(binTitle(b.number, b.name)) },
                            supportingContent = b.location.takeIf { it.isNotBlank() }?.let { { Text(it) } },
                            modifier = Modifier.clickable { onPick(b) },
                        )
                        HorizontalDivider()
                    }
                    if (shown.isEmpty()) item {
                        Text(if (bins.isEmpty()) "There are no other bins yet." else "No bins match.",
                            Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** Normalized tags as the field shows them ("camping, holiday"). */
fun tagsText(tags: String) = tags.split(',').filter { it.isNotEmpty() }.joinToString(", ")
