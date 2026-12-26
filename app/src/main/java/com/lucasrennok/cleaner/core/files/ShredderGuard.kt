package com.lucasrennok.cleaner.core.files

import java.io.File
import java.nio.file.Files

data class CleanupPlan(val confirmationToken: String, val candidatePaths: List<String>, val estimatedBytes: Long)
data class CleanupResult(val deletedCount: Int, val freedBytes: Long, val failedCount: Int)

object ShredderGuard {
    fun isSafeTarget(target: File, allowedRoots: List<File>): Boolean {
        if (Files.isSymbolicLink(target.toPath()) || target.isDirectory) return false
        val canonicalTarget = runCatching { target.canonicalFile }.getOrNull() ?: return false
        return allowedRoots.any { root ->
            val canonicalRoot = runCatching { root.canonicalFile }.getOrNull() ?: return@any false
            canonicalTarget.path.startsWith(canonicalRoot.path + File.separator)
        }
    }

    fun shredFile(target: File, allowedRoots: List<File>, passes: Int = 1): Boolean {
        if (!isSafeTarget(target, allowedRoots)) return false
        val length = target.length()
        if (length in 1..(16L * 1024L * 1024L)) {
            repeat(passes.coerceIn(1, 3)) {
                target.outputStream().buffered().use { out ->
                    val zeros = ByteArray(4096)
                    var remaining = length
                    while (remaining > 0) {
                        val chunk = minOf(remaining, zeros.size.toLong()).toInt()
                        out.write(zeros, 0, chunk)
                        remaining -= chunk
                    }
                    out.flush()
                }
            }
        }
        return target.delete()
    }
}
