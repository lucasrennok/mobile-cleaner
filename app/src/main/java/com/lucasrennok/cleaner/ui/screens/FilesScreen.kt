package com.lucasrennok.cleaner.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.lucasrennok.cleaner.R
import com.lucasrennok.cleaner.core.files.FileEntry
import com.lucasrennok.cleaner.core.files.SortBy
import com.lucasrennok.cleaner.core.reports.count
import com.lucasrennok.cleaner.core.reports.size
import com.lucasrennok.cleaner.ui.NeedsStorage
import com.lucasrennok.cleaner.ui.appViewModel
import com.lucasrennok.cleaner.ui.components.ActionIcon
import com.lucasrennok.cleaner.ui.components.AppIcon
import com.lucasrennok.cleaner.ui.components.ConfirmDialog
import com.lucasrennok.cleaner.ui.components.Hint
import com.lucasrennok.cleaner.ui.components.PrimaryButton
import com.lucasrennok.cleaner.ui.components.SecondaryButton
import com.lucasrennok.cleaner.ui.components.Working
import com.lucasrennok.cleaner.ui.components.date
import com.lucasrennok.cleaner.ui.components.FileThumb
import com.lucasrennok.cleaner.ui.shareFiles
import com.lucasrennok.cleaner.ui.viewer.viewerViewModel
import java.io.File

@Composable
fun FilesScreen() = NeedsStorage {
    val viewModel = appViewModel { FilesViewModel(it) }
    val state by viewModel.state.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    var removing by remember { mutableStateOf<List<File>?>(null) }
    var newFolder by remember { mutableStateOf(false) }
    var zipping by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf<File?>(null) }
    val viewer = viewerViewModel()

    // Outra tela ou outro app pode ter mudado a pasta.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.refresh() }
    BackHandler(enabled = state.selected.isNotEmpty() || state.canGoUp) {
        if (state.selected.isNotEmpty()) viewModel.clearSelection() else viewModel.up()
    }

    Column(Modifier.fillMaxSize()) {
        if (state.selected.isEmpty()) {
            BrowseBar(state, settings.showHidden, viewModel, onNewFolder = { newFolder = true })
        } else {
            SelectionBar(state, viewModel, onRemove = { removing = state.selected.map(::File) }, onZip = { zipping = true }, onRename = { renaming = File(state.selected.single()) })
        }
        if (state.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
        state.busy?.let { Column(Modifier.padding(horizontal = 16.dp)) { Working(it, onCancel = { viewModel.cancelOperation() }) } }
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(bottom = 16.dp)) {
            state.note?.let { note -> item(key = "note") { Hint(note, Modifier.padding(16.dp)) } }
            if (state.entries.isEmpty() && state.note == null && !state.loading) item(key = "empty") { Hint("Pasta vazia.", Modifier.padding(16.dp)) }
            items(state.entries, key = { it.file.path }) { entry ->
                EntryRow(entry, entry.file.path in state.selected, state.selected.isNotEmpty(), state.query != null, onTap = { if (entry.isDirectory) viewModel.open(entry.file) else viewer.open(entry.file) }, onToggle = { viewModel.toggle(entry) })
            }
        }
        state.transfer?.let { transfer ->
            Row(
                Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainerHigh).padding(12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically
            ) {
                Text("${count(transfer.files.size, "item", "itens")}", Modifier.weight(1f))
                SecondaryButton("Cancelar", onClick = viewModel::cancelTransfer)
                PrimaryButton(if (transfer.move) "Mover para cá" else "Copiar para cá", enabled = state.editable && state.busy == null, onClick = viewModel::paste)
            }
        }
    }

    removing?.let { files ->
        RemovalDialog(files.map { it.path }, settings.removalMode, onDismiss = { removing = null }) { mode ->
            removing = null
            viewModel.remove(files, mode)
        }
    }
    if (newFolder) TextDialog("Nova pasta", "Nome", "Criar", onDismiss = { newFolder = false }) { newFolder = false; viewModel.createFolder(it) }
    renaming?.let { file ->
        TextDialog("Renomear", "Nome", "Renomear", initial = file.name, onDismiss = { renaming = null }) { renaming = null; viewModel.rename(file, it) }
    }
    if (zipping) TextDialog("Compactar em zip", "Senha (opcional)", "Compactar", allowEmpty = true, secret = true, onDismiss = { zipping = false }) {
        zipping = false
        viewModel.compress(state.selected.map(::File), it)
    }
}

@Composable
private fun BrowseBar(state: FilesState, showHidden: Boolean, viewModel: FilesViewModel, onNewFolder: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    if (state.query != null) {
        OutlinedTextField(
            state.query, viewModel::search, Modifier.fillMaxWidth().padding(horizontal = 16.dp), singleLine = true,
            placeholder = { Text("Procurar em ${state.directory?.name.orEmpty().ifEmpty { "/" }}") },
            trailingIcon = { ActionIcon(R.drawable.ic_close, "Fechar busca") { viewModel.search(null) } }
        )
    } else {
        Row(Modifier.padding(horizontal = 16.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            state.places.forEach { place -> FilterChip(state.place == place, { viewModel.goTo(place) }, { Text(place.label) }) }
        }
        Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            ActionIcon(R.drawable.ic_up, "Subir uma pasta", enabled = state.canGoUp, onClick = viewModel::up)
            Text(pathLabel(state), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.StartEllipsis)
            ActionIcon(R.drawable.ic_search, "Procurar") { viewModel.search("") }
            ActionIcon(R.drawable.ic_new_folder, "Nova pasta", enabled = state.editable, onClick = onNewFolder)
            Column {
                ActionIcon(R.drawable.ic_more, "Mais opções") { menu = true }
                DropdownMenu(menu, { menu = false }) {
                    SortBy.entries.forEach { by ->
                        DropdownMenuItem({ Text("Ordenar por ${by.label.lowercase()}") }, { menu = false; viewModel.sort(by) }, trailingIcon = { if (state.sortBy == by) AppIcon(R.drawable.ic_check) })
                    }
                    DropdownMenuItem({ Text("Mostrar ocultos") }, { menu = false; viewModel.toggleHidden() }, trailingIcon = { if (showHidden) AppIcon(R.drawable.ic_check) })
                    DropdownMenuItem({ Text("Selecionar tudo") }, { menu = false; viewModel.selectAll() })
                }
            }
        }
    }
}

private fun pathLabel(state: FilesState): String {
    val directory = state.directory?.path ?: return ""
    val root = state.place?.root?.path ?: return directory
    if (root == "/") return directory
    return state.place.label + directory.removePrefix(root)
}

@Composable
private fun SelectionBar(state: FilesState, viewModel: FilesViewModel, onRemove: () -> Unit, onZip: () -> Unit, onRename: () -> Unit) {
    val context = LocalContext.current
    Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.primaryContainer).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        ActionIcon(R.drawable.ic_close, "Limpar seleção", onClick = viewModel::clearSelection)
        Text("${state.selected.size}", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
        ActionIcon(R.drawable.ic_share, "Enviar") { if (!context.shareFiles(state.selected.map(::File).filter { it.isFile })) viewModel.nothingToShare() }
        if (state.selected.size == 1) ActionIcon(R.drawable.ic_edit, "Renomear", enabled = state.editable, onClick = onRename)
        ActionIcon(R.drawable.ic_copy, "Copiar") { viewModel.startTransfer(move = false) }
        ActionIcon(R.drawable.ic_move, "Mover", enabled = state.editable) { viewModel.startTransfer(move = true) }
        ActionIcon(R.drawable.ic_archive, "Compactar", enabled = state.editable, onClick = onZip)
        ActionIcon(R.drawable.ic_trash, "Apagar", enabled = state.editable, onClick = onRemove)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun EntryRow(entry: FileEntry, selected: Boolean, selecting: Boolean, showFolder: Boolean, onTap: () -> Unit, onToggle: () -> Unit) {
    Row(
        Modifier.fillMaxWidth()
            .combinedClickable(onClick = if (selecting) onToggle else onTap, onLongClick = onToggle, onLongClickLabel = "Selecionar")
            .background(if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.background)
            .heightIn(min = 60.dp).padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically
    ) {
        if (entry.isDirectory) AppIcon(R.drawable.ic_folder, modifier = Modifier.size(44.dp).padding(8.dp), tint = MaterialTheme.colorScheme.primary)
        else FileThumb(entry.file.path, entry.modifiedAt)
        Column(Modifier.weight(1f)) {
            Text(entry.name, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
            val detail = listOfNotNull(
                if (entry.isDirectory) null else size(entry.sizeBytes),
                date(entry.modifiedAt).ifEmpty { null },
                if (entry.isLink) "atalho" else null,
                if (showFolder) entry.file.parent else null
            ).joinToString("  ·  ")
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (selecting) Checkbox(selected, { onToggle() })
    }
}

@Composable
fun TextDialog(title: String, label: String, confirm: String, initial: String = "", allowEmpty: Boolean = false, secret: Boolean = false, onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var text by remember { mutableStateOf(initial) }
    ConfirmDialog(title, confirm, onDismiss, { onConfirm(text) }, danger = false, enabled = allowEmpty || text.isNotBlank()) {
        if (secret) SecretField(text, { text = it }, label) else OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth(), label = { Text(label) }, singleLine = true)
    }
}
