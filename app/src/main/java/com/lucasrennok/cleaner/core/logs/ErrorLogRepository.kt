package com.lucasrennok.cleaner.core.logs

import com.lucasrennok.cleaner.data.db.CleanerDao
import com.lucasrennok.cleaner.data.db.ErrorLogEntity
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class ErrorLogRepository(
    private val dao: CleanerDao,
    private val crashFile: File,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) {
    suspend fun record(ptMessage: String, throwable: Throwable, createdAt: Long = System.currentTimeMillis()) =
        record(ptMessage, throwable.stackTraceToString(), createdAt)

    suspend fun record(ptMessage: String, details: String, createdAt: Long = System.currentTimeMillis()) {
        withContext(ioDispatcher) {
            dao.insertErrorLog(ErrorLogEntity(ptMessage = ptMessage, rawTrace = details.take(MAX_TRACE), createdAt = createdAt))
        }
    }

    /** O app está caindo: só dá tempo de gravar um arquivo. O banco recebe na próxima abertura. */
    fun saveCrash(throwable: Throwable) {
        try {
            crashFile.writeText(throwable.stackTraceToString().take(MAX_TRACE))
        } catch (_: IOException) {
            // Sem espaço para gravar; não há mais o que fazer.
        }
    }

    suspend fun importPendingCrash() = withContext(ioDispatcher) {
        if (crashFile.exists()) {
            record("O app fechou por causa de um erro.", crashFile.readText(), crashFile.lastModified())
            crashFile.delete()
        }
    }

    private companion object {
        const val MAX_TRACE = 16_000
    }
}
