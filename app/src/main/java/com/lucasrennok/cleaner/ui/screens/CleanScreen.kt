package com.lucasrennok.cleaner.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TriStateCheckbox
import androidx.compose.material3.Checkbox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.lucasrennok.cleaner.AppGraph
import com.lucasrennok.cleaner.R
import com.lucasrennok.cleaner.core.files.CleanupCategory
import com.lucasrennok.cleaner.core.files.CleanupPlan
import com.lucasrennok.cleaner.core.files.FoundFile
import com.lucasrennok.cleaner.core.files.RemovalMode
import com.lucasrennok.cleaner.core.files.StorageReport
import com.lucasrennok.cleaner.core.reports.count
import com.lucasrennok.cleaner.core.reports.size
import com.lucasrennok.cleaner.ui.BaseViewModel
import com.lucasrennok.cleaner.ui.NeedsStorage
import com.lucasrennok.cleaner.ui.Route
import com.lucasrennok.cleaner.ui.appViewModel
import com.lucasrennok.cleaner.ui.components.AppIcon
import com.lucasrennok.cleaner.ui.components.EmptyState
import com.lucasrennok.cleaner.ui.components.FileThumb
import com.lucasrennok.cleaner.ui.components.Hint
import com.lucasrennok.cleaner.ui.components.ItemRow
import com.lucasrennok.cleaner.ui.components.PrimaryButton
import com.lucasrennok.cleaner.ui.components.SecondaryButton
import com.lucasrennok.cleaner.ui.components.Working
import com.lucasrennok.cleaner.ui.components.date
import com.lucasrennok.cleaner.ui.viewer.ViewerViewModel
import com.lucasrennok.cleaner.ui.viewer.viewerViewModel
import java.io.File
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

data class CleanState(
    val report: StorageReport? = null,
    val scannedFiles: Int? = null,
    val selected: Set<String> = emptySet(),
    val plan: CleanupPlan? = null,
    val removing: Pair<Int, Int>? = null
) {
    val selectedBytes: Long by lazy { report?.cleanup.orEmpty().values.sumOf { items -> items.sumOf { if (it.path in selected) it.sizeBytes else 0 } } }
}

class CleanViewModel(graph: AppGraph) : BaseViewModel(graph) {
    private val _state = MutableStateFlow(CleanState(graph.lastStorage.value))
    val state = _state.asStateFlow()
    val settings = graph.settings.state
    private var scan: Job? = null

    init {
        // O que for apagado no explorador ou no visualizador também sai desta lista.
        viewModelScope.launch { graph.filesChanged.collect { if (it.isNotEmpty()) forget(it) } }
    }

    fun scan() {
        scan?.cancel()
        _state.value = CleanState(scannedFiles = 0)
        scan = work("A análise não terminou.", onEnd = { _state.update { it.copy(scannedFiles = null) } }) {
            val job = this
            val report = graph.scanner.scan({ job.isActive }) { files -> _state.update { it.copy(scannedFiles = files) } }
            if (!job.isActive) return@work
            graph.lastStorage.value = report
            val safe = report.cleanup.filterKeys { it.safeByDefault }.values.flatten().mapTo(HashSet()) { it.path }
            _state.update { it.copy(report = report, selected = safe) }
        }
    }

    fun cancelScan() = scan?.cancel()

    fun toggle(file: FoundFile) = _state.update { it.copy(selected = if (file.path in it.selected) it.selected - file.path else it.selected + file.path) }

    fun toggle(category: CleanupCategory) = _state.update { state ->
        val paths = state.report?.cleanup?.get(category).orEmpty().mapTo(HashSet()) { it.path }
        state.copy(selected = if (state.selected.containsAll(paths)) state.selected - paths else state.selected + paths)
    }

    fun ask() = _state.update { state -> state.copy(plan = CleanupPlan(state.report?.cleanup.orEmpty().values.flatten().filter { it.path in state.selected })) }

    fun dismiss() = _state.update { it.copy(plan = null) }

    /** O plano sai do estado antes de começar: dois toques seguidos não limpam duas vezes. */
    fun confirm(token: String, mode: RemovalMode) {
        val plan = _state.getAndUpdate { it.copy(plan = null) }.plan?.takeIf { it.confirmationToken == token } ?: return
        _state.update { it.copy(removing = 0 to plan.items.size) }
        work("A limpeza não terminou.", onEnd = { _state.update { it.copy(removing = null) } }) {
            val result = graph.cleanup.run(plan, mode) { done -> _state.update { it.copy(removing = done to plan.items.size) } }
            if (result.failures.isNotEmpty()) graph.errors.record("Não foi possível apagar ${count(result.failures.size, "item", "itens")}.", result.failures.joinToString("\n"))
            forget(plan.items.map { it.path }.toSet() - result.failures.map { it.substringBeforeLast(": ") }.toSet())
            val what = if (mode == RemovalMode.TRASH) "na lixeira" else "liberados"
            val problems = if (result.failures.isEmpty()) "" else " ${result.failures.size} com erro, veja em Alertas e erros."
            say("${size(result.freedBytes)} $what.$problems")
        }
    }

    private fun forget(paths: Set<String>) {
        val report = _state.value.report ?: return
        val updated = report.copy(
            cleanup = report.cleanup.mapValues { (_, items) -> items.filter { it.path !in paths } }.filterValues { it.isNotEmpty() },
            largest = report.largest.filter { it.path !in paths }
        )
        graph.lastStorage.value = updated
        _state.update { it.copy(report = updated, selected = it.selected - paths) }
    }
}

@Composable
fun CleanScreen(open: (Route) -> Unit) = NeedsStorage {
    val viewModel = appViewModel { CleanViewModel(it) }
    val state by viewModel.state.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val viewer = viewerViewModel()

    Column(Modifier.fillMaxSize()) {
        val report = state.report
        when {
            state.scannedFiles != null -> Column(Modifier.padding(16.dp)) { Working("Analisando: ${state.scannedFiles} arquivos", onCancel = { viewModel.cancelScan() }) }
            report == null -> EmptyState(R.drawable.ic_clean, "Veja o que ocupa espaço", "A análise só lê. Você escolhe o que apagar depois.") { PrimaryButton("Analisar", onClick = viewModel::scan) }
            else -> {
                PrimaryTabRow(tab, containerColor = MaterialTheme.colorScheme.background) {
                    Tab(tab == 0, { tab = 0 }, text = { Text("Para limpar") })
                    Tab(tab == 1, { tab = 1 }, text = { Text("Espaço") })
                }
                if (tab == 0) CleanupList(report, state, viewModel, viewer, open, Modifier.weight(1f)) else SpaceList(report, viewer, Modifier.weight(1f))
                state.removing?.let { (done, total) -> Column(Modifier.padding(horizontal = 16.dp)) { Working("Apagando $done de $total", done / total.coerceAtLeast(1).toFloat()) } }
                Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainerHigh).padding(12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("${count(state.selected.size, "selecionado", "selecionados")}\n${size(state.selectedBytes)}", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    PrimaryButton("Limpar", icon = R.drawable.ic_clean, enabled = state.selected.isNotEmpty() && state.removing == null) { viewModel.ask() }
                }
            }
        }
    }
    state.plan?.let { plan ->
        RemovalDialog(plan.items.map { it.path }, settings.removalMode, plan.estimatedBytes, viewModel::dismiss) { viewModel.confirm(plan.confirmationToken, it) }
    }
}

@Composable
private fun CleanupList(report: StorageReport, state: CleanState, viewModel: CleanViewModel, viewer: ViewerViewModel, open: (Route) -> Unit, modifier: Modifier) {
    var expanded by rememberSaveable { mutableStateOf<CleanupCategory?>(null) }
    LazyColumn(modifier, contentPadding = PaddingValues(16.dp)) {
        item(key = "cache") { ItemRow("Cache dos apps", detail = "Quanto cada app guarda e como limpar.", icon = R.drawable.ic_broom, onClick = { open(Route.CACHE) }) }
        item(key = "trash") { ItemRow("Lixeira", detail = "O espaço só volta quando ela é esvaziada.", icon = R.drawable.ic_trash, onClick = { open(Route.TRASH) }) }
        if (report.cleanup.isEmpty()) item(key = "none") { Hint("Nada para limpar por aqui.", Modifier.padding(vertical = 16.dp)) }
        report.cleanup.forEach { (category, items) ->
            item(key = category.name) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                CategoryRow(category, items, state.selected, expanded == category, onToggle = { viewModel.toggle(category) }, onExpand = { expanded = category.takeIf { it != expanded } })
            }
            if (expanded == category) {
                items(items, key = { "${category.name}:${it.path}" }) { file ->
                    val isFolder = category == CleanupCategory.EMPTY_FOLDERS
                    Row(
                        Modifier.fillMaxWidth().clickable(onClickLabel = if (isFolder) "Selecionar" else "Ver") { if (isFolder) viewModel.toggle(file) else viewer.open(File(file.path)) },
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(file.path in state.selected, { viewModel.toggle(file) }, Modifier.semantics { contentDescription = "Selecionar ${file.name}" })
                        if (isFolder) AppIcon(R.drawable.ic_folder, modifier = Modifier.size(44.dp).padding(8.dp)) else FileThumb(file.path, file.modifiedAt)
                        Column(Modifier.weight(1f).padding(start = 12.dp, top = 6.dp, bottom = 6.dp)) {
                            Text(file.name, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                            Text("${file.path.substringBeforeLast('/')}  ·  ${date(file.modifiedAt)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.StartEllipsis)
                        }
                        if (file.sizeBytes > 0) Text(size(file.sizeBytes), Modifier.padding(start = 8.dp), style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
        if (expanded != null) item(key = "tip") { Hint("Toque no arquivo para ver antes de decidir. A caixinha marca para limpar.", Modifier.padding(top = 12.dp)) }
        item(key = "refresh") { Row(Modifier.padding(top = 16.dp)) { SecondaryButton("Analisar de novo", icon = R.drawable.ic_refresh, onClick = viewModel::scan) } }
    }
}

@Composable
private fun CategoryRow(category: CleanupCategory, items: List<FoundFile>, selected: Set<String>, expanded: Boolean, onToggle: () -> Unit, onExpand: () -> Unit) {
    val chosen = items.count { it.path in selected }
    val toggle = when (chosen) {
        0 -> ToggleableState.Off
        items.size -> ToggleableState.On
        else -> ToggleableState.Indeterminate
    }
    Row(Modifier.fillMaxWidth().clickable(onClickLabel = if (expanded) "Recolher" else "Ver itens", onClick = onExpand).padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        TriStateCheckbox(toggle, onToggle, Modifier.semantics { contentDescription = "Selecionar ${category.label}" })
        Column(Modifier.weight(1f)) {
            Text(category.label, style = MaterialTheme.typography.titleSmall)
            Text(category.explanation, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Column(horizontalAlignment = Alignment.End) {
            Text(size(items.sumOf { it.sizeBytes }), style = MaterialTheme.typography.titleSmall)
            Text("${items.size}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        AppIcon(R.drawable.ic_expand, modifier = Modifier.padding(start = 4.dp).rotate(if (expanded) 180f else 0f))
    }
}

@Composable
private fun SpaceList(report: StorageReport, viewer: ViewerViewModel, modifier: Modifier) {
    LazyColumn(modifier, contentPadding = PaddingValues(16.dp)) {
        item {
            Text("${size(report.totalBytes)} em ${report.totalFiles} arquivos", style = MaterialTheme.typography.titleMedium)
            Hint("Apps instalados ficam na tela Apps." + if (report.unreadable > 0) " Sem acesso a ${count(report.unreadable, "item", "itens")}." else "")
        }
        item { Text("Por tipo", Modifier.padding(top = 20.dp, bottom = 8.dp), style = MaterialTheme.typography.titleSmall) }
        items(report.bytesByKind.entries.sortedByDescending { it.value }) { (kind, bytes) -> Meter(kind.label, bytes, report.totalBytes) }
        item { Text("Por pasta", Modifier.padding(top = 20.dp, bottom = 8.dp), style = MaterialTheme.typography.titleSmall) }
        items(report.bytesByFolder) { (name, bytes) -> Meter(name, bytes, report.totalBytes) }
        item { Text("Maiores arquivos", Modifier.padding(top = 20.dp, bottom = 8.dp), style = MaterialTheme.typography.titleSmall) }
        items(report.largest, key = { it.path }) { file ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                FileThumb(file.path, file.modifiedAt)
                ItemRow(file.name, Modifier.weight(1f).padding(start = 12.dp), detail = file.path.substringBeforeLast('/'), detailLines = 1, onClick = { viewer.open(File(file.path)) }) { Text(size(file.sizeBytes)) }
            }
        }
    }
}

@Composable
private fun Meter(label: String, bytes: Long, total: Long) {
    Column(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row {
            Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            Text(size(bytes), style = MaterialTheme.typography.bodyMedium)
        }
        LinearProgressIndicator(progress = { if (total > 0) bytes.toFloat() / total else 0f }, modifier = Modifier.fillMaxWidth())
    }
}
