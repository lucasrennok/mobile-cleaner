package com.lucasrennok.cleaner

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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.lucasrennok.cleaner.data.db.ErrorLogEntity
import com.lucasrennok.cleaner.data.db.NotificationEntity
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

private enum class LogFilter(val label: String) { ALL("Todos"), ERRORS("Erros"), VIGIA("Vigia") }

private sealed interface LogRowItem {
    val key: String
    val timestamp: Long
    data class ErrorRow(val entity: ErrorLogEntity) : LogRowItem {
        override val key = "err_${entity.id}"
        override val timestamp = entity.createdAt
    }
    data class NotificationRow(val entity: NotificationEntity) : LogRowItem {
        override val key = "notif_${entity.id}"
        override val timestamp = entity.createdAt
    }
}

@Composable
fun LogsScreen(
    errors: List<ErrorLogEntity>,
    notifications: List<NotificationEntity>,
    pendingRetentionCutoffMillis: Long?,
    lastExportedCutoffMillis: Long?,
    onSelectRoute: (String) -> Unit,
    onPostStatus: (String) -> Unit,
    onBeginRetention: (Int) -> Unit,
    onCancelRetention: () -> Unit,
    onRequestExportOldLogs: (ExportKind) -> Unit,
    onConfirmClearOldLogs: () -> Unit,
    modifier: Modifier = Modifier
) {
    var filter by remember { mutableStateOf(LogFilter.ALL) }
    var expandedKey by remember { mutableStateOf<String?>(null) }
    val dateFormat = remember { SimpleDateFormat("dd/MM HH:mm", Locale.getDefault()) }
    val retentionDays = 7
    val cutoffPreview = pendingRetentionCutoffMillis ?: (System.currentTimeMillis() - TimeUnit.DAYS.toMillis(retentionDays.toLong()))
    val oldCount = remember(errors, notifications, cutoffPreview) {
        errors.count { it.createdAt < cutoffPreview } + notifications.count { it.createdAt < cutoffPreview }
    }
    val rows = remember(errors, notifications, filter) {
        buildList {
            if (filter == LogFilter.ALL || filter == LogFilter.ERRORS) errors.forEach { add(LogRowItem.ErrorRow(it)) }
            if (filter == LogFilter.ALL || filter == LogFilter.VIGIA) notifications.forEach { add(LogRowItem.NotificationRow(it)) }
        }.sortedByDescending { it.timestamp }
    }

    Column(modifier = modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                LogFilter.entries.forEach { option ->
                    FilterChip(selected = filter == option, onClick = { filter = option }, label = { Text(option.label) })
                }
            }
            TextButton(onClick = { onBeginRetention(retentionDays) }, enabled = oldCount > 0) {
                Text("Limpar ($oldCount)", style = MaterialTheme.typography.labelMedium)
            }
        }

        if (pendingRetentionCutoffMillis != null) {
            val exportedSame = lastExportedCutoffMillis == pendingRetentionCutoffMillis
            AlertDialog(
                onDismissRequest = onCancelRetention,
                title = { Text("Apagar logs antigos?") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("Remove $oldCount registro(s) com mais de $retentionDays dias.")
                        OutlinedButton(onClick = { onRequestExportOldLogs(ExportKind.RAW_LOG) }, modifier = Modifier.fillMaxWidth()) {
                            Text(if (exportedSame) "Exportar TXT novamente" else "Exportar TXT antes de apagar")
                        }
                        OutlinedButton(onClick = { onRequestExportOldLogs(ExportKind.HTML_REPORT) }, modifier = Modifier.fillMaxWidth()) {
                            Text("Exportar HTML antes de apagar")
                        }
                    }
                },
                dismissButton = { TextButton(onClick = onCancelRetention) { Text("Cancelar") } },
                confirmButton = { TextButton(onClick = onConfirmClearOldLogs) { Text("Apagar", color = MaterialTheme.colorScheme.error) } }
            )
        }

        LazyColumn(modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(rows, key = { it.key }) { item ->
                when (item) {
                    is LogRowItem.ErrorRow -> {
                        val expanded = expandedKey == item.key
                        ErrorLogCard(item.entity, dateFormat.format(Date(item.timestamp)), expanded, { expandedKey = if (expanded) null else item.key }, onPostStatus)
                    }
                    is LogRowItem.NotificationRow -> {
                        Card(modifier = Modifier.fillMaxWidth().clickable { onSelectRoute(item.entity.targetRoute) }) {
                            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text("${item.entity.category} • ${dateFormat.format(Date(item.timestamp))}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                                Text(item.entity.title, style = MaterialTheme.typography.titleSmall)
                                Text(item.entity.message, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun ErrorLogCard(entity: ErrorLogEntity, formattedTime: String, expanded: Boolean, onClick: () -> Unit, onCopyTrace: (String) -> Unit) {
    val clipboard = LocalClipboardManager.current
    Card(modifier = Modifier.fillMaxWidth().clickable(onClick = onClick)) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("ERRO • $formattedTime", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
                TextButton(onClick = { clipboard.setText(AnnotatedString(entity.rawTrace)); onCopyTrace("Stack trace copiado.") }) {
                    Text("Copiar", style = MaterialTheme.typography.labelSmall)
                }
            }
            Text(entity.ptMessage, style = MaterialTheme.typography.bodyMedium)
            Text(entity.rawTrace, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace, maxLines = if (expanded) Int.MAX_VALUE else 2, overflow = TextOverflow.Ellipsis)
        }
    }
}
