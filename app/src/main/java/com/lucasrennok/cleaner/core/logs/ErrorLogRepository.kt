package com.lucasrennok.cleaner.core.logs

import com.lucasrennok.cleaner.data.db.CleanerDao
import com.lucasrennok.cleaner.data.db.ErrorLogEntity
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

interface ErrorLogRetentionStore {
    suspend fun listRecentAll(): List<ErrorLogEntity>
    suspend fun clearOlderThan(cutoffMillis: Long): Int
}

class RepositoryRetentionAdapter(private val delegate: ErrorLogRepository) : ErrorLogRetentionStore {
    override suspend fun listRecentAll(): List<ErrorLogEntity> = delegate.listRecentAll()
    override suspend fun clearOlderThan(cutoffMillis: Long): Int = delegate.clearOlderThan(cutoffMillis)
}

class ErrorLogRepository(
    private val dao: CleanerDao,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) : ErrorLogRetentionStore {
    suspend fun recordError(ptMessage: String, throwable: Throwable, createdAt: Long = System.currentTimeMillis()) {
        withContext(ioDispatcher) {
            dao.insertErrorLog(
                ErrorLogEntity(
                    ptMessage = ptMessage,
                    rawTrace = throwable.stackTraceToString().take(16_000),
                    createdAt = createdAt
                )
            )
        }
    }

    override suspend fun listRecentAll(): List<ErrorLogEntity> = withContext(ioDispatcher) {
        dao.selectRecentErrorLogs(limit = 500)
    }

    override suspend fun clearOlderThan(cutoffMillis: Long): Int = withContext(ioDispatcher) {
        dao.deleteErrorLogsOlderThan(cutoffMillis)
    }

    fun exportRawLog(errors: List<ErrorLogEntity>, output: OutputStream) {
        val formatter = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
        output.bufferedWriter(Charsets.UTF_8).use { writer ->
            errors.forEach { err ->
                writer.appendLine("[${formatter.format(Date(err.createdAt))}] ${err.ptMessage}")
                writer.appendLine(err.rawTrace)
                writer.appendLine("----------------------------------------")
            }
            writer.flush()
        }
    }
}
