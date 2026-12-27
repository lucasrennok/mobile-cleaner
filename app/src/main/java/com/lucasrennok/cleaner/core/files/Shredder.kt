package com.lucasrennok.cleaner.core.files

import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.security.SecureRandom
import java.util.UUID

/**
 * Sobrescreve o conteúdo no lugar, grava no disco e só então apaga.
 * Em memória flash o chip pode guardar cópias antigas em outros blocos, então isto dificulta
 * a recuperação, mas não garante que ela seja impossível.
 */
class Shredder(private val guard: PathGuard) {
    fun shred(target: File): Boolean {
        if (!guard.canRemove(target)) return false
        return try {
            var ok = true
            FileTree.walkFiles(target) { path, _ ->
                val file = path.toFile()
                overwrite(file)
                ok = removeWithoutName(file) && ok
            }
            // Sobram só as pastas e os atalhos; o destino de um atalho não é tocado.
            if (target.exists()) ok = FileTree.delete(target) && ok
            ok
        } catch (_: IOException) {
            false
        }
    }

    /** Grava por cima dos mesmos bytes. Abrir para escrita comum cortaria o arquivo e usaria blocos novos. */
    internal fun overwrite(file: File) {
        RandomAccessFile(file, "rw").use { access ->
            val block = ByteArray(BLOCK_SIZE)
            var remaining = access.length()
            access.seek(0)
            while (remaining > 0) {
                random.nextBytes(block)
                val chunk = minOf(remaining, block.size.toLong()).toInt()
                access.write(block, 0, chunk)
                remaining -= chunk
            }
            access.fd.sync()
        }
    }

    /** O nome também some, para não sobrar em registros antigos do sistema de arquivos. */
    private fun removeWithoutName(file: File): Boolean {
        val anonymous = File(file.parentFile, UUID.randomUUID().toString())
        return if (file.renameTo(anonymous)) anonymous.delete() else file.delete()
    }

    private companion object {
        const val BLOCK_SIZE = 1 shl 20
        val random = SecureRandom()
    }
}
