package com.lucasrennok.cleaner.core.files

data class ArchiveNode(val name: String, val path: String, val isDirectory: Boolean, val sizeBytes: Long, val entryName: String?)

/** Mostra a lista corrida de um zip como pastas. Muitos zips nem trazem as pastas como itens. */
object ArchiveTree {
    fun children(entries: List<ArchiveEntry>, folder: String): List<ArchiveNode> {
        val prefix = if (folder.isEmpty()) "" else "$folder/"
        val folders = LinkedHashMap<String, Long>()
        val files = ArrayList<ArchiveNode>()
        for (entry in entries) {
            val path = clean(entry.name)
            if (path.isEmpty() || !path.startsWith(prefix) || path == folder) continue
            val rest = path.removePrefix(prefix)
            val slash = rest.indexOf('/')
            when {
                slash >= 0 -> folders.merge(rest.substring(0, slash), entry.sizeBytes.coerceAtLeast(0), Long::plus)
                entry.isDirectory -> folders.putIfAbsent(rest, 0)
                else -> files += ArchiveNode(rest, path, false, entry.sizeBytes, entry.name)
            }
        }
        return folders.map { (name, size) -> ArchiveNode(name, prefix + name, true, size, null) }.sortedBy { it.name.lowercase() } +
            files.sortedBy { it.name.lowercase() }
    }

    fun parent(folder: String): String = folder.substringBeforeLast('/', "")

    private fun clean(name: String): String = name.replace('\\', '/').split('/').filter { it.isNotEmpty() && it != "." }.joinToString("/")
}
