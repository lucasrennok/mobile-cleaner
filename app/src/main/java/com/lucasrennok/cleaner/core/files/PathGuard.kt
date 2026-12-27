package com.lucasrennok.cleaner.core.files

import java.io.File
import java.nio.file.Files

/**
 * Único lugar que decide se um caminho pode ser apagado ou receber arquivos.
 * Toda operação que muda o armazenamento passa por aqui.
 */
class PathGuard(volumes: List<File>) {
    val volumes: List<File> = volumes.mapNotNull { runCatching { it.canonicalFile }.getOrNull() }.distinct()

    /** Pode apagar ou mover este item? */
    fun canRemove(target: File): Boolean {
        val segments = segmentsInsideVolume(target) ?: return false
        if (segments.isEmpty()) return false
        if (segments.size == 1 && segments[0].lowercase() in STANDARD_DIRS) return false
        return !isReserved(segments)
    }

    /** Pode criar arquivos dentro desta pasta? */
    fun canWriteInto(directory: File): Boolean {
        val segments = segmentsInsideVolume(directory) ?: return false
        return segments.isEmpty() || !isReserved(segments)
    }

    fun volumeOf(target: File): File? {
        val path = resolve(target)?.path ?: return null
        return volumes.firstOrNull { path == it.path || path.startsWith(it.path + File.separator) }
    }

    private fun segmentsInsideVolume(target: File): List<String>? {
        if (Files.isSymbolicLink(target.toPath())) return null
        val real = resolve(target) ?: return null
        val volume = volumeOf(target) ?: return null
        return real.path.removePrefix(volume.path).split(File.separatorChar).filter { it.isNotEmpty() }
    }

    private fun resolve(target: File): File? = runCatching { target.canonicalFile }.getOrNull()

    private fun isReserved(segments: List<String>): Boolean {
        if (segments[0] == TrashStore.APP_DIR) return true
        if (!segments[0].equals("Android", ignoreCase = true)) return false
        // Dentro de Android, só o conteúdo de "media" (fotos do WhatsApp etc.) pode mudar.
        return segments.size < 3 || !segments[1].equals("media", ignoreCase = true)
    }

    companion object {
        private val STANDARD_DIRS = setOf(
            "alarms", "android", "audiobooks", "dcim", "documents", "download", "movies", "music",
            "notifications", "pictures", "podcasts", "recordings", "ringtones"
        )
    }
}
