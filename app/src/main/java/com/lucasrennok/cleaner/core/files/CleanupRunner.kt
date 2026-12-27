package com.lucasrennok.cleaner.core.files

import java.io.File
import java.io.IOException
import java.util.UUID

enum class RemovalMode(val label: String) {
    TRASH("Mover para a lixeira"),
    DELETE("Apagar de vez"),
    SHRED("Sobrescrever e apagar")
}

/** O token liga a confirmação da tela exatamente a esta lista de arquivos. */
data class CleanupPlan(val items: List<FoundFile>, val confirmationToken: String = UUID.randomUUID().toString()) {
    val estimatedBytes: Long = items.sumOf { it.sizeBytes }
}

data class CleanupResult(val deletedCount: Int, val freedBytes: Long, val failures: List<String>, val mode: RemovalMode)

class CleanupRunner(private val guard: PathGuard, private val trash: TrashStore, private val shredder: Shredder) {

    fun run(plan: CleanupPlan, mode: RemovalMode, onProgress: (Int) -> Unit = {}): CleanupResult {
        var deleted = 0
        var bytes = 0L
        val failures = ArrayList<String>()
        plan.items.forEachIndexed { index, item ->
            val problem = remove(item, mode)
            if (problem == null) {
                deleted++
                bytes += item.sizeBytes
            } else {
                failures += "${item.path}: $problem"
            }
            if (index % 20 == 0) onProgress(index + 1)
        }
        return CleanupResult(deleted, bytes, failures, mode)
    }

    private fun remove(item: FoundFile, mode: RemovalMode): String? {
        val file = File(item.path)
        if (!guard.canRemove(file)) return "caminho protegido"
        if (!file.exists()) return "não existe mais"
        val current = try {
            FoundFile.of(file)
        } catch (_: IOException) {
            return "não pôde ser lido"
        }
        if (file.isFile && current != item) return "mudou depois da análise"
        return when (mode) {
            RemovalMode.TRASH -> try {
                trash.moveToTrash(file)
                null
            } catch (error: IOException) {
                error.message ?: "não foi possível mover"
            }
            RemovalMode.DELETE -> if (FileTree.delete(file)) null else "o Android não deixou apagar"
            RemovalMode.SHRED -> if (shredder.shred(file)) null else "o Android não deixou apagar"
        }
    }
}
