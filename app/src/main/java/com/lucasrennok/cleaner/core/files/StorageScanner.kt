package com.lucasrennok.cleaner.core.files

import java.io.File
import java.io.IOException
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes
import java.util.PriorityQueue
import java.util.concurrent.TimeUnit

enum class FileKind(val label: String, vararg val extensions: String) {
    IMAGE("Imagens", "jpg", "jpeg", "png", "gif", "webp", "heic", "bmp", "svg", "dng"),
    VIDEO("Vídeos", "mp4", "mkv", "webm", "avi", "mov", "3gp", "m4v"),
    AUDIO("Áudios", "mp3", "wav", "flac", "ogg", "opus", "m4a", "aac", "amr", "mid"),
    DOCUMENT("Documentos", "pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "txt", "md", "csv", "epub", "odt", "odp", "ods", "rtf", "docm", "xlsm", "pptm", "json", "xml", "log", "html"),
    ARCHIVE("Compactados", "zip", "rar", "7z", "tar", "gz", "tgz", "bz2", "xz", "jar"),
    APK("Instaladores (APK)", "apk", "apks", "xapk", "apkm"),
    OTHER("Outros");

    companion object {
        private val byExtension = entries.flatMap { kind -> kind.extensions.map { it to kind } }.toMap()
        fun of(name: String): FileKind = byExtension[name.substringAfterLast('.', "").lowercase()] ?: OTHER
    }
}

enum class CleanupCategory(val label: String, val explanation: String, val safeByDefault: Boolean) {
    TEMPORARY("Temporários", "Sobras de apps e downloads que não terminaram.", true),
    THUMBNAILS("Miniaturas", "O Android recria quando precisar.", true),
    EMPTY_FOLDERS("Pastas vazias", "Não têm nenhum arquivo dentro.", true),
    APKS("Instaladores (APK)", "Depois de instalado, o app não precisa mais do arquivo.", false),
    OLD_DOWNLOADS("Downloads antigos", "Parados na pasta Download há mais de 90 dias.", false),
    DUPLICATES("Duplicados", "Cópias idênticas. A mais antiga fica de fora da lista.", false),
    LARGE("Arquivos pesados", "Com mais de 100 MB. Confira antes de apagar.", false)
}

data class FoundFile(val path: String, val sizeBytes: Long, val modifiedAt: Long) {
    val name: String get() = path.substringAfterLast('/')

    companion object {
        /**
         * Toda leitura de data passa por aqui ou por BasicFileAttributes. No Android, File.lastModified() perde a
         * fração de segundo e, comparado com a análise, faria todo arquivo parecer alterado.
         */
        @Throws(IOException::class)
        fun of(file: File): FoundFile {
            val attributes = Files.readAttributes(file.toPath(), BasicFileAttributes::class.java)
            return FoundFile(file.path, if (attributes.isDirectory) 0 else attributes.size(), attributes.lastModifiedTime().toMillis())
        }
    }
}

data class StorageReport(
    val totalFiles: Int,
    val totalBytes: Long,
    val bytesByKind: Map<FileKind, Long>,
    val bytesByFolder: List<Pair<String, Long>>,
    val largest: List<FoundFile>,
    val cleanup: Map<CleanupCategory, List<FoundFile>>,
    val unreadable: Int
)

/** Percorre o armazenamento uma única vez e tira dali todas as análises. */
class StorageScanner(private val guard: PathGuard, private val clock: () -> Long = System::currentTimeMillis) {

    fun scan(isActive: () -> Boolean = { true }, onProgress: (Int) -> Unit = {}): StorageReport {
        val collector = Collector(clock(), isActive, onProgress)
        guard.volumes.forEach { volume -> Files.walkFileTree(volume.toPath(), collector.visitorFor(volume)) }
        return collector.report()
    }

    private inner class Collector(
        private val now: Long,
        private val isActive: () -> Boolean,
        private val onProgress: (Int) -> Unit
    ) {
        private val byKind = LongArray(FileKind.entries.size)
        private val byFolder = HashMap<String, Long>()
        private val largest = PriorityQueue<FoundFile>(compareBy { it.sizeBytes })
        private val cleanup = CleanupCategory.entries.associateWith { ArrayList<FoundFile>() }
        private val sameSize = HashMap<Long, MutableList<FoundFile>>()
        private var files = 0
        private var bytes = 0L
        private var unreadable = 0

        fun visitorFor(volume: File) = object : SimpleFileVisitor<Path>() {
            private val root = volume.toPath()
            private val downloads = root.resolve("Download")
            private val open = ArrayDeque<Folder>()

            override fun preVisitDirectory(dir: Path, attrs: BasicFileAttributes): FileVisitResult {
                if (!isActive()) return FileVisitResult.TERMINATE
                if (dir != root && isSkipped(root.relativize(dir))) {
                    open.lastOrNull()?.hasContent = true
                    return FileVisitResult.SKIP_SUBTREE
                }
                open.addLast(Folder(dir, open.lastOrNull()?.inThumbnails == true || dir.fileName.toString() == ".thumbnails", attrs.lastModifiedTime().toMillis()))
                return FileVisitResult.CONTINUE
            }

            override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                if (!isActive()) return FileVisitResult.TERMINATE
                open.last().hasContent = true
                if (attrs.isRegularFile) {
                    val top = if (file.nameCount > root.nameCount + 1) file.getName(root.nameCount).toString() else "(raiz)"
                    add(file, attrs, top, open.last().inThumbnails, file.startsWith(downloads))
                }
                return FileVisitResult.CONTINUE
            }

            override fun visitFileFailed(file: Path, exc: IOException): FileVisitResult {
                unreadable++
                open.lastOrNull()?.hasContent = true
                return FileVisitResult.CONTINUE
            }

            override fun postVisitDirectory(dir: Path, exc: IOException?): FileVisitResult {
                val folder = open.removeLast()
                val parent = open.lastOrNull()
                if (exc != null) folder.hasContent = true
                if (folder.hasContent) {
                    parent?.hasContent = true
                    cleanup.getValue(CleanupCategory.EMPTY_FOLDERS) += folder.emptyChildren
                } else if (parent != null && guard.canRemove(dir.toFile())) {
                    // Só a pasta vazia mais de cima entra na lista; as de dentro vão junto.
                    parent.emptyChildren += FoundFile(dir.toString(), 0, folder.modifiedAt)
                } else {
                    parent?.hasContent = true
                    cleanup.getValue(CleanupCategory.EMPTY_FOLDERS) += folder.emptyChildren
                }
                return FileVisitResult.CONTINUE
            }
        }

        private fun add(path: Path, attrs: BasicFileAttributes, topFolder: String, inThumbnails: Boolean, inDownloads: Boolean) {
            val file = FoundFile(path.toString(), attrs.size(), attrs.lastModifiedTime().toMillis())
            files++
            if (files % 500 == 0) onProgress(files)
            bytes += file.sizeBytes
            val kind = FileKind.of(file.name)
            byKind[kind.ordinal] += file.sizeBytes
            byFolder.merge(topFolder, file.sizeBytes, Long::plus)

            largest.add(file)
            if (largest.size > MAX_LARGEST) largest.poll()

            val category = categoryOf(file, kind, inThumbnails, inDownloads)
            if (category != null) cleanup.getValue(category) += file
            if (file.sizeBytes >= DUPLICATE_MIN && category != CleanupCategory.TEMPORARY) {
                sameSize.getOrPut(file.sizeBytes) { ArrayList(1) } += file
            }
        }

        private fun categoryOf(file: FoundFile, kind: FileKind, inThumbnails: Boolean, inDownloads: Boolean): CleanupCategory? {
            val age = now - file.modifiedAt
            val extension = file.name.substringAfterLast('.', "").lowercase()
            return when {
                // Os que começam com ponto são o controle do próprio Android, e não miniaturas.
                inThumbnails -> CleanupCategory.THUMBNAILS.takeIf { !file.name.startsWith(".") }
                extension in TEMP_EXTENSIONS && age > TimeUnit.DAYS.toMillis(1) -> CleanupCategory.TEMPORARY
                extension in PARTIAL_EXTENSIONS && age > TimeUnit.DAYS.toMillis(7) -> CleanupCategory.TEMPORARY
                kind == FileKind.APK -> CleanupCategory.APKS
                file.sizeBytes >= LARGE_MIN -> CleanupCategory.LARGE
                inDownloads && age > TimeUnit.DAYS.toMillis(90) -> CleanupCategory.OLD_DOWNLOADS
                else -> null
            }
        }

        fun report(): StorageReport {
            findDuplicates()
            return StorageReport(
                totalFiles = files,
                totalBytes = bytes,
                bytesByKind = FileKind.entries.associateWith { byKind[it.ordinal] }.filterValues { it > 0 },
                bytesByFolder = byFolder.entries.sortedByDescending { it.value }.take(12).map { it.key to it.value },
                largest = largest.sortedByDescending { it.sizeBytes },
                cleanup = cleanup.mapValues { (_, items) -> items.sortedByDescending { it.sizeBytes } }.filterValues { it.isNotEmpty() },
                unreadable = unreadable
            )
        }

        private fun findDuplicates() {
            val groups = sameSize.values.asSequence()
                .filter { it.size > 1 && isActive() }
                .flatMap { group -> group.groupByHash { Hashes.sample(File(it.path)) } }
                .flatMap { group -> group.groupByHash { Hashes.sha256(File(it.path), isActive) } }
            // Um arquivo não pode aparecer em duas categorias: seria contado e apagado duas vezes.
            val listed = cleanup.values.flatten().mapTo(HashSet()) { it.path }
            val duplicates = cleanup.getValue(CleanupCategory.DUPLICATES)
            groups.forEach { group ->
                duplicates += group.sortedBy { it.modifiedAt }.drop(1).filter { it.path !in listed }
            }
        }

        private fun List<FoundFile>.groupByHash(hash: (FoundFile) -> String): List<List<FoundFile>> =
            mapNotNull { file ->
                try {
                    hash(file) to file
                } catch (_: IOException) {
                    null
                } catch (_: InterruptedException) {
                    null
                }
            }.groupBy({ it.first }, { it.second }).values.filter { it.size > 1 }
    }

    private class Folder(val path: Path, val inThumbnails: Boolean, val modifiedAt: Long) {
        var hasContent = false
        val emptyChildren = ArrayList<FoundFile>()
    }

    private fun isSkipped(relative: Path): Boolean {
        val first = relative.getName(0).toString()
        if (first == TrashStore.APP_DIR) return true
        return relative.nameCount == 2 && first.equals("Android", true) && relative.getName(1).toString().lowercase() in setOf("data", "obb")
    }

    private companion object {
        const val MAX_LARGEST = 100
        const val LARGE_MIN = 100L * 1024 * 1024
        const val DUPLICATE_MIN = 1024L * 1024
        val TEMP_EXTENSIONS = setOf("tmp", "temp", "log", "dmp")
        val PARTIAL_EXTENSIONS = setOf("crdownload", "part", "partial", "download")
    }
}
