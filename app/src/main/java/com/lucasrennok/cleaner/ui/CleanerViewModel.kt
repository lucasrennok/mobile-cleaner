package com.lucasrennok.cleaner.ui

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.lucasrennok.cleaner.ExportKind
import com.lucasrennok.cleaner.core.files.CleanupPlan
import com.lucasrennok.cleaner.core.files.CleanupResult
import com.lucasrennok.cleaner.core.logs.ErrorLogRetentionStore
import com.lucasrennok.cleaner.core.reports.SafHtmlReportExporter
import com.lucasrennok.cleaner.data.db.CleanerDao
import com.lucasrennok.cleaner.data.db.ErrorLogEntity
import com.lucasrennok.cleaner.data.db.NotificationEntity
import java.io.IOException
import java.io.OutputStream
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

interface CleanupExecutor { suspend fun execute(plan: CleanupPlan, useShredder: Boolean): CleanupResult }
interface NotificationReader { suspend fun listRecent(limit: Int = 200): List<NotificationEntity> }
interface LogExporter {
    fun writeHtmlReport(errors: List<ErrorLogEntity>, notifications: List<NotificationEntity>, output: OutputStream) {
        SafHtmlReportExporter().export(errors, notifications, output)
    }
    fun writeRawLog(errors: List<ErrorLogEntity>, output: OutputStream)
}

data class CleanerUiState(
    val activeRoute: String = "cleaner",
    val pendingCleanupPlan: CleanupPlan? = null,
    val lastCleanupResult: CleanupResult? = null,
    val errors: List<ErrorLogEntity> = emptyList(),
    val notifications: List<NotificationEntity> = emptyList(),
    val pendingRetentionCutoffMillis: Long? = null,
    val pendingRetentionDays: Int = 7,
    val lastExportedCutoffMillis: Long? = null,
    val statusMessage: String? = null,
    val flagSecureEnabled: Boolean = false
)

class CleanerViewModel(
    private val dao: CleanerDao,
    private val errorStore: ErrorLogRetentionStore,
    private val notificationReader: NotificationReader,
    private val cleanupExecutor: CleanupExecutor,
    private val logExporter: LogExporter,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val clockMillis: () -> Long = { System.currentTimeMillis() }
) : ViewModel() {
    private val _state = MutableStateFlow(CleanerUiState())
    val state: StateFlow<CleanerUiState> = _state.asStateFlow()

    fun selectRoute(route: String) {
        val normalized = normalizeRoute(route)
        _state.value = _state.value.copy(activeRoute = normalized, flagSecureEnabled = normalized == "vault")
    }

    fun setPendingCleanupPlan(plan: CleanupPlan?) { _state.value = _state.value.copy(pendingCleanupPlan = plan) }
    fun postStatusMessage(message: String) { _state.value = _state.value.copy(statusMessage = message) }
    fun consumeFeedback() { _state.value = _state.value.copy(lastCleanupResult = null, statusMessage = null) }
    fun dismissCleanupDialog() { _state.value = _state.value.copy(pendingCleanupPlan = null) }

    fun refreshLogs() {
        viewModelScope.launch(ioDispatcher) {
            _state.value = _state.value.copy(
                errors = errorStore.listRecentAll(),
                notifications = notificationReader.listRecent()
            )
        }
    }

    fun confirmCleanup(token: String, useShredder: Boolean) {
        val plan = _state.value.pendingCleanupPlan ?: return
        if (plan.confirmationToken != token) return
        viewModelScope.launch(ioDispatcher) {
            val result = cleanupExecutor.execute(plan, useShredder)
            _state.value = _state.value.copy(
                pendingCleanupPlan = null,
                lastCleanupResult = result,
                errors = errorStore.listRecentAll(),
                statusMessage = null
            )
        }
    }

    fun beginOldLogsRetention(retentionDays: Int = 7) {
        val safeDays = retentionDays.coerceAtLeast(1)
        val cutoff = clockMillis() - TimeUnit.DAYS.toMillis(safeDays.toLong())
        _state.value = _state.value.copy(pendingRetentionCutoffMillis = cutoff, pendingRetentionDays = safeDays)
    }

    fun cancelOldLogsRetention() {
        _state.value = _state.value.copy(pendingRetentionCutoffMillis = null, lastExportedCutoffMillis = null)
    }

    fun exportOldLogs(uri: Uri, kind: ExportKind, openOutput: (Uri) -> OutputStream?) {
        val cutoff = _state.value.pendingRetentionCutoffMillis ?: return
        viewModelScope.launch(ioDispatcher) {
            val oldErrors = dao.selectErrorLogsOlderThan(cutoff)
            val oldNotifs = dao.selectNotificationsOlderThan(cutoff)
            if (oldErrors.isEmpty() && oldNotifs.isEmpty()) {
                _state.value = _state.value.copy(statusMessage = "Nenhum registro antigo para exportar.")
                return@launch
            }
            val stream = try {
                withContext(ioDispatcher) { openOutput(uri) }
            } catch (_: IOException) {
                _state.value = _state.value.copy(statusMessage = "Falha ao exportar logs via SAF.")
                return@launch
            }
            if (stream == null) {
                _state.value = _state.value.copy(statusMessage = "Não foi possível abrir o destino no SAF.")
                return@launch
            }
            try {
                stream.use { out ->
                    when (kind) {
                        ExportKind.HTML_REPORT -> logExporter.writeHtmlReport(oldErrors, oldNotifs, out)
                        ExportKind.RAW_LOG -> logExporter.writeRawLog(oldErrors, out)
                    }
                }
            } catch (_: IOException) {
                _state.value = _state.value.copy(statusMessage = "Falha ao exportar logs via SAF.")
                return@launch
            }
            _state.value = _state.value.copy(
                lastExportedCutoffMillis = cutoff,
                statusMessage = "Exportados ${oldErrors.size} erro(s) e ${oldNotifs.size} alerta(s) antigos."
            )
        }
    }

    fun confirmClearOldLogs() {
        val cutoff = _state.value.pendingRetentionCutoffMillis ?: return
        val days = _state.value.pendingRetentionDays
        viewModelScope.launch(ioDispatcher) {
            val deleted = errorStore.clearOlderThan(cutoff) + dao.deleteNotificationsOlderThan(cutoff)
            _state.value = _state.value.copy(
                errors = errorStore.listRecentAll(),
                notifications = notificationReader.listRecent(),
                pendingRetentionCutoffMillis = null,
                lastExportedCutoffMillis = null,
                statusMessage = "Removidos $deleted registro(s) com mais de $days dias."
            )
        }
    }

    companion object {
        fun normalizeRoute(raw: String?): String = when (raw?.lowercase()) {
            "vault", "cofre" -> "vault"
            "security", "vigia" -> "security"
            "logs", "erros" -> "logs"
            else -> "cleaner"
        }
    }
}
