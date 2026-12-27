package com.lucasrennok.cleaner.core.integrity

import com.lucasrennok.cleaner.core.files.Hashes
import com.lucasrennok.cleaner.data.db.CleanerDao
import com.lucasrennok.cleaner.data.db.IntegrityEntity
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

enum class IntegrityStatus(val label: String) { SAME("Igual"), CHANGED("Mudou"), MISSING("Sumiu") }

class IntegrityMonitor(
    private val dao: CleanerDao,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val clock: () -> Long = System::currentTimeMillis
) {
    suspend fun list(): List<IntegrityEntity> = dao.selectIntegrityFiles()

    /** Também serve para aceitar a versão atual como a nova referência. */
    suspend fun watch(file: File) = withContext(dispatcher) {
        val now = clock()
        dao.upsertIntegrityFile(IntegrityEntity(file.path, Hashes.sha256(file), file.length(), now, now, IntegrityStatus.SAME.name))
    }

    suspend fun forget(path: String) = dao.deleteIntegrityFile(path)

    /** Devolve só os que deixaram de estar iguais desde a última conferência. */
    suspend fun check(): List<IntegrityEntity> = withContext(dispatcher) {
        dao.selectIntegrityFiles().mapNotNull { known ->
            val file = File(known.path)
            val status = try {
                when {
                    !file.exists() -> IntegrityStatus.MISSING
                    file.length() != known.sizeBytes || Hashes.sha256(file) != known.sha256 -> IntegrityStatus.CHANGED
                    else -> IntegrityStatus.SAME
                }
            } catch (_: IOException) {
                IntegrityStatus.MISSING
            }
            val updated = known.copy(status = status.name, checkedAt = clock())
            dao.upsertIntegrityFile(updated)
            updated.takeIf { status != IntegrityStatus.SAME && status.name != known.status }
        }
    }
}
