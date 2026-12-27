package com.lucasrennok.cleaner.ui.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.lucasrennok.cleaner.AppGraph
import com.lucasrennok.cleaner.R
import com.lucasrennok.cleaner.core.integrity.IntegrityStatus
import com.lucasrennok.cleaner.data.db.IntegrityEntity
import com.lucasrennok.cleaner.ui.BaseViewModel
import com.lucasrennok.cleaner.ui.NeedsStorage
import com.lucasrennok.cleaner.ui.appViewModel
import com.lucasrennok.cleaner.ui.components.ActionIcon
import com.lucasrennok.cleaner.ui.components.EmptyState
import com.lucasrennok.cleaner.ui.components.ItemRow
import com.lucasrennok.cleaner.ui.components.SecondaryButton
import com.lucasrennok.cleaner.ui.components.Working
import com.lucasrennok.cleaner.ui.components.dateTime
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

class IntegrityViewModel(graph: AppGraph) : BaseViewModel(graph) {
    private val _files = MutableStateFlow<List<IntegrityEntity>?>(null)
    val files = _files.asStateFlow()
    private val _checking = MutableStateFlow(false)
    val checking = _checking.asStateFlow()

    fun check() {
        if (!_checking.compareAndSet(expect = false, update = true)) return
        work("A conferência não terminou.", onEnd = { _checking.value = false }) {
            _files.value = graph.integrity.list()
            graph.integrity.check()
            _files.value = graph.integrity.list()
        }
    }

    fun accept(path: String) = work("Não foi possível aceitar o arquivo.") {
        graph.integrity.watch(File(path))
        _files.value = graph.integrity.list()
    }

    fun forget(path: String) = work("Não foi possível tirar da lista.") {
        graph.integrity.forget(path)
        _files.value = graph.integrity.list()
    }
}

@Composable
fun IntegrityScreen() = NeedsStorage {
    val viewModel = appViewModel { IntegrityViewModel(it) }
    val files by viewModel.files.collectAsStateWithLifecycle()
    val checking by viewModel.checking.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { viewModel.check() }

    val list = files
    if (list == null) {
        Column(Modifier.padding(16.dp)) { Working("Lendo a lista") }
    } else if (list.isEmpty()) {
        EmptyState(R.drawable.ic_fingerprint, "Nenhum arquivo vigiado", "Em Arquivos, toque em um documento importante e escolha Vigiar mudanças. O Vigia avisa se ele mudar ou sumir.")
    } else {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp)) {
            item(key = "check") { if (checking) Working("Conferindo") else SecondaryButton("Conferir agora", Modifier.padding(bottom = 8.dp), icon = R.drawable.ic_refresh, onClick = viewModel::check) }
            items(list, key = { it.path }) { file ->
                val status = IntegrityStatus.entries.firstOrNull { it.name == file.status } ?: IntegrityStatus.CHANGED
                val same = status == IntegrityStatus.SAME
                ItemRow(
                    file.path.substringAfterLast('/'), detail = "${status.label}, conferido em ${dateTime(file.checkedAt)}\n${file.path.substringBeforeLast('/')}",
                    icon = if (same) R.drawable.ic_ok else R.drawable.ic_warning, iconTint = if (same) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
                ) {
                    if (status == IntegrityStatus.CHANGED) ActionIcon(R.drawable.ic_check, "Aceitar a versão atual") { viewModel.accept(file.path) }
                    ActionIcon(R.drawable.ic_close, "Parar de vigiar") { viewModel.forget(file.path) }
                }
            }
        }
    }
}
