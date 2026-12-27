package com.lucasrennok.cleaner.core.files

import java.io.File
import java.io.FileOutputStream
import java.io.FilterOutputStream
import java.io.IOException
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.BasicFileAttributes
import java.util.UUID

data class FileEntry(
    val file: File,
    val isDirectory: Boolean,
    val sizeBytes: Long,
    val modifiedAt: Long,
    val isLink: Boolean = false
) {
    val name: String get() = file.name.ifEmpty { file.path }
    val kind: FileKind get() = FileKind.of(name)
}

enum class SortBy(val label: String) { NAME("Nome"), SIZE("Tamanho"), DATE("Data") }

data class Listing(val entries: List<FileEntry>, val note: String? = null)

class FileBrowser(private val guard: PathGuard) {

    fun list(directory: File, sortBy: SortBy, showHidden: Boolean): Listing {
        val children = directory.listFiles()
        if (children == null) {
            if (directory.path == "/") {
                // O Android costuma negar a listagem da raiz, mas deixa entrar em algumas pastas dela.
                val known = SYSTEM_DIRS.map(::File).filter { it.exists() }.mapNotNull(::entryOf)
                return Listing(sort(known, sortBy), "O Android não deixa listar a raiz inteira. Estas são as pastas conhecidas.")
            }
            return Listing(emptyList(), deniedReason(directory))
        }
        val entries = children.asSequence()
            .filter { showHidden || !it.name.startsWith(".") }
            .mapNotNull(::entryOf)
            .toList()
        val note = if (isEditable(directory)) null else "Só leitura: área do sistema."
        return Listing(sort(entries, sortBy), note)
    }

    fun isEditable(directory: File): Boolean = guard.canWriteInto(directory) && directory.canWrite()

    fun search(root: File, text: String, limit: Int = 500, isActive: () -> Boolean = { true }): List<FileEntry> {
        val wanted = text.trim()
        if (wanted.isEmpty()) return emptyList()
        val found = ArrayList<FileEntry>()
        Files.walkFileTree(root.toPath(), object : java.nio.file.SimpleFileVisitor<java.nio.file.Path>() {
            fun check(path: java.nio.file.Path, attrs: BasicFileAttributes): java.nio.file.FileVisitResult {
                if (path != root.toPath() && path.fileName.toString().contains(wanted, ignoreCase = true)) {
                    found += FileEntry(path.toFile(), attrs.isDirectory, if (attrs.isDirectory) 0 else attrs.size(), attrs.lastModifiedTime().toMillis())
                }
                return if (isActive() && found.size < limit) java.nio.file.FileVisitResult.CONTINUE else java.nio.file.FileVisitResult.TERMINATE
            }
            override fun preVisitDirectory(dir: java.nio.file.Path, attrs: BasicFileAttributes): java.nio.file.FileVisitResult {
                if (dir.fileName?.toString() == TrashStore.APP_DIR) return java.nio.file.FileVisitResult.SKIP_SUBTREE
                return check(dir, attrs)
            }
            override fun visitFile(file: java.nio.file.Path, attrs: BasicFileAttributes) = check(file, attrs)
            override fun visitFileFailed(file: java.nio.file.Path, exc: IOException) = java.nio.file.FileVisitResult.CONTINUE
            override fun postVisitDirectory(dir: java.nio.file.Path, exc: IOException?) = java.nio.file.FileVisitResult.CONTINUE
        })
        return found
    }

    @Throws(IOException::class)
    fun createFolder(parent: File, name: String): File {
        requireWritable(parent)
        val folder = File(parent, validName(name))
        if (folder.exists()) throw IOException("Já existe um item com esse nome.")
        if (!folder.mkdir()) throw IOException("Não foi possível criar a pasta.")
        return folder
    }

    @Throws(IOException::class)
    fun rename(target: File, newName: String): File {
        if (!guard.canRemove(target)) throw IOException("Este item é protegido.")
        val renamed = File(target.parentFile, validName(newName))
        if (renamed.exists()) throw IOException("Já existe um item com esse nome.")
        if (!target.renameTo(renamed)) throw IOException("Não foi possível renomear.")
        return renamed
    }

    /**
     * Troca o conteúdo de um arquivo. O novo é gravado ao lado e só depois toma o lugar: se faltar espaço ou
     * bateria no meio, o original continua inteiro.
     */
    @Throws(IOException::class)
    fun overwrite(target: File, write: (OutputStream) -> Unit) {
        if (!guard.canRemove(target)) throw IOException("Este arquivo é protegido.")
        val folder = target.parentFile ?: throw IOException("Pasta inválida.")
        requireWritable(folder)
        val temporary = File(folder, ".${target.name}.${UUID.randomUUID()}.tmp")
        try {
            FileOutputStream(temporary).use { output ->
                write(NotClosing(output))
                output.fd.sync()
            }
            if (!temporary.renameTo(target)) throw IOException("O Android não deixou gravar em ${target.name}.")
        } finally {
            temporary.delete()
        }
    }

    /** O zip do documento fecha a saída ao terminar, mas ela ainda precisa ir para o disco. */
    private class NotClosing(output: OutputStream) : FilterOutputStream(output) {
        override fun write(bytes: ByteArray, offset: Int, length: Int) = out.write(bytes, offset, length)
        override fun close() = flush()
    }

    /** Copia ou move sem nunca substituir o que já está no destino. */
    @Throws(IOException::class)
    fun transfer(source: File, destinationDir: File, move: Boolean): File {
        requireWritable(destinationDir)
        if (move && !guard.canRemove(source)) throw IOException("${source.name} é protegido e não pode ser movido.")
        val from = source.canonicalFile
        val into = destinationDir.canonicalFile
        if (into.path == from.path || into.path.startsWith(from.path + File.separator)) {
            throw IOException("Não dá para colocar uma pasta dentro dela mesma.")
        }
        val destination = FileTree.freeName(into, from.name)
        if (move && from.renameTo(destination)) return destination
        if (into.usableSpace < FileTree.sizeOf(from) + FREE_MARGIN) throw IOException("Não há espaço suficiente no destino.")
        try {
            copyTree(from, destination)
        } catch (error: IOException) {
            FileTree.delete(destination)
            throw error
        }
        if (move && !FileTree.delete(from)) throw IOException("Copiado, mas a origem não pôde ser apagada por completo.")
        return destination
    }

    private fun copyTree(from: File, to: File) {
        if (Files.isSymbolicLink(from.toPath())) return
        if (from.isDirectory) {
            if (!to.mkdir()) throw IOException("Não foi possível criar ${to.name}.")
            val children = from.listFiles() ?: throw IOException("Sem acesso a ${from.name}.")
            children.forEach { copyTree(it, File(to, it.name)) }
        } else {
            Files.copy(from.toPath(), to.toPath(), StandardCopyOption.COPY_ATTRIBUTES)
        }
    }

    private fun entryOf(file: File): FileEntry? {
        val path = file.toPath()
        return try {
            val own = Files.readAttributes(path, BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
            val attrs = if (own.isSymbolicLink) Files.readAttributes(path, BasicFileAttributes::class.java) else own
            FileEntry(file, attrs.isDirectory, if (attrs.isDirectory) 0 else attrs.size(), attrs.lastModifiedTime().toMillis(), own.isSymbolicLink)
        } catch (_: IOException) {
            // Sem permissão para ler os atributos: mostra o nome mesmo assim.
            FileEntry(file, file.isDirectory, 0, 0)
        }
    }

    private fun sort(entries: List<FileEntry>, sortBy: SortBy): List<FileEntry> {
        val order: Comparator<FileEntry> = when (sortBy) {
            SortBy.NAME -> compareBy(String.CASE_INSENSITIVE_ORDER) { it.name }
            SortBy.SIZE -> compareByDescending { it.sizeBytes }
            SortBy.DATE -> compareByDescending { it.modifiedAt }
        }
        return entries.sortedWith(compareByDescending<FileEntry> { it.isDirectory }.then(order))
    }

    private fun deniedReason(directory: File): String {
        val path = directory.path.lowercase()
        return if (path.endsWith("/android/data") || path.endsWith("/android/obb") || "/android/data/" in path || "/android/obb/" in path) {
            "Desde o Android 11, só o próprio app dono e o sistema abrem esta pasta."
        } else {
            "O Android não deixa abrir esta pasta sem root."
        }
    }

    private fun requireWritable(directory: File) {
        if (!guard.canWriteInto(directory)) throw IOException("Esta pasta é protegida.")
    }

    private fun validName(name: String): String {
        val clean = name.trim()
        if (clean.isEmpty() || clean == "." || clean == ".." || clean.length > 200 || clean.any { it in "/\\:*?\"<>|" || it.isISOControl() }) {
            throw IOException("Nome inválido.")
        }
        return clean
    }

    companion object {
        const val FREE_MARGIN = 50L * 1024 * 1024
        private val SYSTEM_DIRS = listOf(
            "/system", "/system_ext", "/vendor", "/product", "/odm", "/apex", "/data", "/storage",
            "/sdcard", "/proc", "/dev", "/etc", "/cache", "/metadata"
        )
    }
}
