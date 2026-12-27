package com.lucasrennok.cleaner.ui.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.lucasrennok.cleaner.AppGraph
import com.lucasrennok.cleaner.R
import com.lucasrennok.cleaner.core.files.TrashItem
import com.lucasrennok.cleaner.core.reports.count
import com.lucasrennok.cleaner.core.reports.size
import com.lucasrennok.cleaner.ui.BaseViewModel
import com.lucasrennok.cleaner.ui.NeedsStorage
import com.lucasrennok.cleaner.ui.appViewModel
import com.lucasrennok.cleaner.ui.components.ActionIcon
import com.lucasrennok.cleaner.ui.components.ConfirmDialog
import com.lucasrennok.cleaner.ui.components.AppIcon
import com.lucasrennok.cleaner.ui.components.EmptyState
import com.lucasrennok.cleaner.ui.components.FileThumb
import com.lucasrennok.cleaner.ui.components.ItemRow
import com.lucasrennok.cleaner.ui.components.SecondaryButton
import com.lucasrennok.cleaner.ui.components.Working
import com.lucasrennok.cleaner.ui.components.date
import com.lucasrennok.cleaner.ui.viewer.viewerViewModel
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

class TrashViewModel(graph: AppGraph) : BaseViewModel(graph) {
    private val _items = MutableStateFlow<List<TrashItem>?>(null)
    val items = _items.asStateFlow()

    fun load() = work("Não foi possível abrir a lixeira.") { _items.value = graph.trash.list() }

    fun restore(item: TrashItem) = work("Não foi possível restaurar.", onEnd = { load() }) {
        val file = graph.trash.restore(item.id)
        say("Restaurado em ${file.parentFile?.name}.")
    }

    fun purge(items: List<TrashItem>) = work("Não foi possível apagar tudo.", onEnd = { load() }) {
        val failed = items.count { !graph.trash.purge(it.id) }
        if (failed > 0) throw IOException("Não foi possível apagar ${count(failed, "item", "itens")}.")
        say("${size(items.sumOf { it.sizeBytes })} liberados.")
    }
}

@Composable
fun TrashScreen() = NeedsStorage {
    val viewModel = appViewModel { TrashViewModel(it) }
    val items by viewModel.items.collectAsStateWithLifecycle()
    val viewer = viewerViewModel()
    var purging by remember { mutableStateOf<List<TrashItem>?>(null) }
    LaunchedEffect(Unit) { viewModel.load() }

    val list = items
    if (list == null) {
        Column(Modifier.padding(16.dp)) { Working("Abrindo a lixeira") }
    } else if (list.isEmpty()) {
        EmptyState(R.drawable.ic_trash, "A lixeira está vazia", "O que você apagar pelo app aparece aqui e pode voltar.")
    } else {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp)) {
            item(key = "all") { SecondaryButton("Esvaziar (${size(list.sumOf { it.sizeBytes })})", Modifier.padding(bottom = 8.dp), icon = R.drawable.ic_delete_forever) { purging = list } }
            items(list, key = { it.id }) { item ->
                val old = System.currentTimeMillis() - item.deletedAt > TimeUnit.DAYS.toMillis(30)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (item.content.isDirectory) AppIcon(R.drawable.ic_folder, modifier = Modifier.size(44.dp).padding(8.dp)) else FileThumb(item.content.path, item.deletedAt)
                    ItemRow(
                        item.name, Modifier.weight(1f).padding(start = 12.dp), onClick = { if (item.content.isFile) viewer.open(item.content) },
                        detail = "${size(item.sizeBytes)}, apagado em ${date(item.deletedAt)}${if (old) ", há mais de 30 dias" else ""}\n${item.originalPath.substringBeforeLast('/')}"
                    ) {
                        ActionIcon(R.drawable.ic_restore, "Restaurar ${item.name}") { viewModel.restore(item) }
                        ActionIcon(R.drawable.ic_delete_forever, "Apagar de vez ${item.name}") { purging = listOf(item) }
                    }
                }
            }
        }
    }
    purging?.let { chosen ->
        ConfirmDialog("Apagar de vez?", "Apagar", { purging = null }, { purging = null; viewModel.purge(chosen) }) {
            Text("${count(chosen.size, "item", "itens")}, ${size(chosen.sumOf { it.sizeBytes })}. Não dá para desfazer.")
        }
    }
}
