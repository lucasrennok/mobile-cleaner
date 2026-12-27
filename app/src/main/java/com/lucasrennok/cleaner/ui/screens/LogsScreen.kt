package com.lucasrennok.cleaner.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.lucasrennok.cleaner.AppGraph
import com.lucasrennok.cleaner.R
import com.lucasrennok.cleaner.core.reports.ReportContent
import com.lucasrennok.cleaner.core.reports.ReportWriter
import com.lucasrennok.cleaner.core.reports.count
import com.lucasrennok.cleaner.data.db.ErrorLogEntity
import com.lucasrennok.cleaner.data.db.NotificationEntity
import com.lucasrennok.cleaner.ui.BaseViewModel
import com.lucasrennok.cleaner.ui.Route
import com.lucasrennok.cleaner.ui.appViewModel
import com.lucasrennok.cleaner.ui.components.ActionIcon
import com.lucasrennok.cleaner.ui.components.ConfirmDialog
import com.lucasrennok.cleaner.ui.components.EmptyState
import com.lucasrennok.cleaner.ui.components.ItemRow
import com.lucasrennok.cleaner.ui.components.SecondaryButton
import com.lucasrennok.cleaner.ui.components.Working
import com.lucasrennok.cleaner.ui.components.dateTime
import com.lucasrennok.cleaner.ui.copyText
import java.io.IOException
import java.io.OutputStream
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** Registros antigos esperando confirmação. O corte é fixado aqui para exportar e apagar exatamente os mesmos. */
data class OldLogs(val cutoffMillis: Long, val days: Int, val count: Int, val exported: Boolean = false)

data class LogsState(val errors: List<ErrorLogEntity>? = null, val alerts: List<NotificationEntity> = emptyList(), val old: OldLogs? = null)

class LogsViewModel(graph: AppGraph, private val clock: () -> Long = System::currentTimeMillis) : BaseViewModel(graph) {
    private val _state = MutableStateFlow(LogsState())
    val state = _state.asStateFlow()

    fun load() = work("Não foi possível ler os registros.") { read() }

    private suspend fun read() {
        val errors = graph.dao.selectRecentErrorLogs()
        val alerts = graph.dao.selectRecentNotifications()
        _state.update { it.copy(errors = errors, alerts = alerts) }
    }

    fun askClearOld() = work("Não foi possível ler os registros.") {
        val days = graph.settings.current.logRetentionDays
        val cutoff = clock() - TimeUnit.DAYS.toMillis(days.toLong())
        val count = graph.dao.selectErrorLogsOlderThan(cutoff).size + graph.dao.selectNotificationsOlderThan(cutoff).size
        if (count == 0) say("Nenhum registro com mais de $days dias.") else _state.update { it.copy(old = OldLogs(cutoff, days, count)) }
    }

    fun cancelClear() = _state.update { it.copy(old = null) }

    fun exportOld(html: Boolean, open: () -> OutputStream?) {
        val old = _state.value.old ?: return
        work("Não foi possível exportar.") {
            val content = ReportContent(clock(), errors = graph.dao.selectErrorLogsOlderThan(old.cutoffMillis), notifications = graph.dao.selectNotificationsOlderThan(old.cutoffMillis))
            val output = open() ?: throw IOException("O destino não pôde ser aberto.")
            if (html) ReportWriter.writeHtml(content, output) else ReportWriter.writeText(content, output)
            _state.update { it.copy(old = it.old?.copy(exported = true)) }
        }
    }

    fun confirmClear() {
        val old = _state.value.old ?: return
        _state.update { it.copy(old = null) }
        work("Não foi possível apagar os registros.") {
            val removed = graph.dao.deleteErrorLogsOlderThan(old.cutoffMillis) + graph.dao.deleteNotificationsOlderThan(old.cutoffMillis)
            read()
            say("${count(removed, "registro apagado", "registros apagados")}.")
        }
    }
}

private enum class LogFilter(val label: String) { ALL("Todos"), ALERTS("Alertas"), ERRORS("Erros") }

@Composable
fun LogsScreen(open: (Route) -> Unit) {
    val viewModel = appViewModel { LogsViewModel(it) }
    val state by viewModel.state.collectAsStateWithLifecycle()
    var filter by rememberSaveable { mutableStateOf(LogFilter.ALL) }
    LaunchedEffect(Unit) { viewModel.load() }

    val errors = state.errors
    if (errors == null) {
        Column(Modifier.padding(16.dp)) { Working("Lendo os registros") }
    } else {
        val rows = remember(state, filter) {
            val shownErrors = if (filter == LogFilter.ALERTS) emptyList() else errors.map { it.createdAt to it }
            val shownAlerts = if (filter == LogFilter.ERRORS) emptyList() else state.alerts.map { it.createdAt to it }
            (shownErrors + shownAlerts).sortedByDescending { it.first }.map { it.second }
        }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item(key = "filter") {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    LogFilter.entries.forEach { FilterChip(filter == it, { filter = it }, { Text(it.label) }) }
                }
                TextButton(viewModel::askClearOld) { Text("Apagar antigos") }
            }
            if (rows.isEmpty()) item(key = "empty") { EmptyState(R.drawable.ic_bell, "Nada por aqui", "Alertas do Vigia e erros do app aparecem nesta tela.") }
            items(rows, key = { if (it is ErrorLogEntity) "e${it.id}" else "a${(it as NotificationEntity).id}" }) { row ->
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
                    when (row) {
                        is ErrorLogEntity -> ErrorCard(row)
                        is NotificationEntity -> ItemRow(
                            row.title, Modifier.padding(horizontal = 12.dp), detail = "${row.message}\n${dateTime(row.createdAt)}", detailLines = 4,
                            icon = Route.of(row.targetRoute).icon, iconTint = MaterialTheme.colorScheme.primary, onClick = { open(Route.of(row.targetRoute)) }
                        )
                    }
                }
            }
        }
        state.old?.let { ClearOldDialog(it, viewModel) }
    }
}

@Composable
private fun ErrorCard(error: ErrorLogEntity) {
    val context = LocalContext.current
    var expanded by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().clickable { expanded = !expanded }.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(error.ptMessage, style = MaterialTheme.typography.bodyLarge)
                Text(dateTime(error.createdAt), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
            ActionIcon(R.drawable.ic_copy, "Copiar texto técnico") { context.copyText("Erro", error.rawTrace) }
        }
        Text(error.rawTrace, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace, maxLines = if (expanded) 200 else 2, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun ClearOldDialog(old: OldLogs, viewModel: LogsViewModel) {
    val context = LocalContext.current
    fun export(uri: Uri?, html: Boolean) {
        if (uri != null) viewModel.exportOld(html) { context.contentResolver.openOutputStream(uri, "wt") }
    }
    val html = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/html")) { export(it, html = true) }
    val text = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { export(it, html = false) }
    ConfirmDialog("Apagar registros antigos?", "Apagar", viewModel::cancelClear, viewModel::confirmClear) {
        Text("${count(old.count, "registro", "registros")} com mais de ${old.days} dias. Não dá para desfazer.")
        if (old.exported) Text("Exportado.", color = MaterialTheme.colorScheme.primary)
        SecondaryButton("Exportar TXT antes", Modifier.fillMaxWidth()) { text.launch("mobile-cleaner-registros.txt") }
        SecondaryButton("Exportar HTML antes", Modifier.fillMaxWidth()) { html.launch("mobile-cleaner-registros.html") }
    }
}
