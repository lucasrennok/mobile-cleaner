package com.lucasrennok.cleaner.core.files

import java.io.BufferedInputStream
import java.io.File
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.util.zip.GZIPInputStream
import net.lingala.zip4j.ZipFile
import net.lingala.zip4j.exception.ZipException
import net.lingala.zip4j.model.ZipParameters
import net.lingala.zip4j.model.enums.EncryptionMethod
import org.apache.commons.compress.archivers.sevenz.SevenZFile
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import org.apache.commons.compress.compressors.xz.XZCompressorInputStream

data class ArchiveEntry(val name: String, val sizeBytes: Long, val isDirectory: Boolean, val encrypted: Boolean)

class WrongPasswordException : IOException("Senha incorreta ou ausente.")

/**
 * Abre e extrai arquivos compactados tratando o conteúdo como não confiável: nomes que tentam sair da pasta
 * são recusados, links não são criados e a extração para se o arquivo crescer demais.
 */
class Archives(private val guard: PathGuard, private val limits: Limits = Limits()) {
    data class Limits(val maxEntries: Int = 50_000, val maxRatio: Long = 200, val ratioFloor: Long = 100L * 1024 * 1024)

    fun isSupported(name: String): Boolean = formatOf(name) != null

    @Throws(IOException::class)
    fun list(archive: File, password: CharArray? = null): List<ArchiveEntry> {
        val entries = ArrayList<ArchiveEntry>()
        read(archive, password) { entry, _ ->
            if (entries.size >= limits.maxEntries) throw IOException("O arquivo tem itens demais.")
            entries += entry
            true
        }
        return entries
    }

    /** Extrai para uma pasta nova dentro de [parent]. Se algo falhar, a pasta incompleta é removida. */
    @Throws(IOException::class)
    fun extract(archive: File, parent: File, password: CharArray? = null, isActive: () -> Boolean = { true }): File {
        if (!guard.canWriteInto(parent)) throw IOException("Esta pasta é protegida.")
        val destination = FileTree.freeName(parent, baseName(archive.name))
        if (!destination.mkdir()) throw IOException("Não foi possível criar a pasta de destino.")
        val budget = Budget(archive.length(), parent.usableSpace - FileBrowser.FREE_MARGIN, isActive)
        try {
            read(archive, password) { entry, open ->
                budget.countEntry()
                val target = resolveInside(destination, entry.name)
                if (entry.isDirectory) {
                    if (!target.isDirectory && !target.mkdirs()) throw IOException("Não foi possível criar ${entry.name}.")
                } else {
                    val folder = target.parentFile!!
                    if (!folder.isDirectory && !folder.mkdirs()) throw IOException("Não foi possível criar ${folder.name}.")
                    if (target.exists()) throw IOException("O arquivo compactado repete o nome ${entry.name}.")
                    copy(open, target, budget)
                }
                true
            }
        } catch (error: Exception) {
            FileTree.delete(destination)
            throw error
        }
        return destination
    }

    /** Tira um item só, para ver ou guardar. O nome dentro do zip não decide onde ele é gravado: quem chama decide. */
    @Throws(IOException::class)
    fun extractOne(archive: File, entryName: String, target: File, password: CharArray? = null, isActive: () -> Boolean = { true }) {
        val folder = target.parentFile ?: throw IOException("Destino inválido.")
        val budget = Budget(archive.length(), folder.usableSpace - FileBrowser.FREE_MARGIN, isActive)
        var found = false
        try {
            read(archive, password) { entry, open ->
                if (entry.name == entryName && !entry.isDirectory) {
                    found = true
                    copy(open, target, budget)
                }
                !found
            }
        } catch (error: Exception) {
            target.delete()
            throw error
        }
        if (!found) throw IOException("O item não está mais no arquivo compactado.")
    }

    private fun copy(open: () -> InputStream, target: File, budget: Budget) {
        open().use { input ->
            target.outputStream().use { output ->
                val buffer = ByteArray(BUFFER)
                while (true) {
                    val size = input.read(buffer)
                    if (size < 0) break
                    budget.countBytes(size)
                    output.write(buffer, 0, size)
                }
            }
        }
    }

    /** Cria um .zip com os itens. Com senha, usa AES-256. */
    @Throws(IOException::class)
    fun compress(items: List<File>, parent: File, name: String, password: CharArray? = null): File {
        if (!guard.canWriteInto(parent)) throw IOException("Esta pasta é protegida.")
        val destination = FileTree.freeName(parent, "$name.zip")
        val parameters = ZipParameters().apply {
            symbolicLinkAction = ZipParameters.SymbolicLinkAction.INCLUDE_LINK_ONLY
            if (password != null) {
                isEncryptFiles = true
                encryptionMethod = EncryptionMethod.AES
            }
        }
        try {
            ZipFile(destination, password).use { zip ->
                items.forEach { if (it.isDirectory) zip.addFolder(it, parameters) else zip.addFile(it, parameters) }
            }
        } catch (error: IOException) {
            destination.delete()
            throw error
        }
        return destination
    }

    /** [onEntry] recebe o item e um jeito de abrir o conteúdo dele, e devolve se a leitura continua. */
    private fun read(archive: File, password: CharArray?, onEntry: (ArchiveEntry, () -> InputStream) -> Boolean) {
        when (formatOf(archive.name) ?: throw IOException("Formato não suportado.")) {
            Format.ZIP -> readZip(archive, password, onEntry)
            Format.SEVEN_ZIP -> readSevenZip(archive, password, onEntry)
            Format.TAR -> readTar(archive.inputStream(), onEntry)
            Format.TAR_GZ -> readTar(GZIPInputStream(archive.inputStream()), onEntry)
            Format.TAR_BZ2 -> readTar(BZip2CompressorInputStream(BufferedInputStream(archive.inputStream())), onEntry)
            Format.TAR_XZ -> readTar(XZCompressorInputStream(BufferedInputStream(archive.inputStream()), false, XZ_MEMORY_KB), onEntry)
            Format.GZ -> onEntry(ArchiveEntry(baseName(archive.name), -1, isDirectory = false, encrypted = false)) { GZIPInputStream(archive.inputStream()) }
        }
    }

    private fun readZip(archive: File, password: CharArray?, onEntry: (ArchiveEntry, () -> InputStream) -> Boolean) {
        try {
            ZipFile(archive, password).use { zip ->
                for (header in zip.fileHeaders) {
                    val entry = ArchiveEntry(header.fileName, header.uncompressedSize, header.isDirectory, header.isEncrypted)
                    val goOn = onEntry(entry) {
                        if (header.isEncrypted && password == null) throw WrongPasswordException()
                        zip.getInputStream(header)
                    }
                    if (!goOn) break
                }
            }
        } catch (error: ZipException) {
            if (error.type == ZipException.Type.WRONG_PASSWORD) throw WrongPasswordException()
            throw IOException("O arquivo está corrompido ou não é um zip válido.", error)
        }
    }

    private fun readSevenZip(archive: File, password: CharArray?, onEntry: (ArchiveEntry, () -> InputStream) -> Boolean) {
        val builder = SevenZFile.builder().setFile(archive).setMaxMemoryLimitKb(XZ_MEMORY_KB)
        if (password != null) builder.setPassword(password)
        try {
            builder.get().use { sevenZip ->
                for (item in sevenZip.entries) {
                    if (item.isAntiItem) continue
                    val entry = ArchiveEntry(item.name ?: continue, item.size, item.isDirectory, encrypted = false)
                    if (!onEntry(entry) { sevenZip.getInputStream(item) }) break
                }
            }
        } catch (error: org.apache.commons.compress.PasswordRequiredException) {
            throw WrongPasswordException()
        }
    }

    private fun readTar(source: InputStream, onEntry: (ArchiveEntry, () -> InputStream) -> Boolean) {
        TarArchiveInputStream(BufferedInputStream(source, BUFFER)).use { tar ->
            while (true) {
                val item = tar.nextEntry ?: break
                if (!item.isDirectory && !item.isFile || item.isSymbolicLink || item.isLink) continue
                if (!onEntry(ArchiveEntry(item.name, item.size, item.isDirectory, encrypted = false)) { KeepOpen(tar) }) break
            }
        }
    }

    /** O tar é uma leitura só: fechar um item fecharia todos os seguintes. */
    private class KeepOpen(source: InputStream) : FilterInputStream(source) {
        override fun close() = Unit
    }

    private fun resolveInside(destination: File, rawName: String): File {
        val name = rawName.replace('\\', '/').trimEnd('/')
        val parts = name.split('/')
        if (name.isEmpty() || name.startsWith("/") || parts.any { it == ".." } || name.any { it.isISOControl() }) {
            throw IOException("O arquivo compactado tem um nome perigoso e foi recusado: $rawName")
        }
        val target = File(destination, name)
        if (!target.canonicalPath.startsWith(destination.canonicalPath + File.separator)) {
            throw IOException("O arquivo compactado tenta gravar fora da pasta e foi recusado.")
        }
        return target
    }

    private inner class Budget(private val archiveBytes: Long, private val available: Long, private val isActive: () -> Boolean) {
        private var written = 0L
        private var entries = 0

        fun countEntry() {
            if (++entries > limits.maxEntries) throw IOException("O arquivo tem itens demais.")
        }

        fun countBytes(size: Int) {
            if (!isActive()) throw IOException("Extração cancelada.")
            written += size
            if (written > available) throw IOException("Não há espaço suficiente para extrair.")
            if (written > limits.ratioFloor && written / archiveBytes.coerceAtLeast(1) > limits.maxRatio) {
                throw IOException("O conteúdo cresce demais ao extrair. Parece uma bomba zip e foi recusado.")
            }
        }
    }

    private enum class Format { ZIP, SEVEN_ZIP, TAR, TAR_GZ, TAR_BZ2, TAR_XZ, GZ }

    private fun formatOf(name: String): Format? {
        val lower = name.lowercase()
        return when {
            lower.endsWith(".tar.gz") || lower.endsWith(".tgz") -> Format.TAR_GZ
            lower.endsWith(".tar.bz2") || lower.endsWith(".tbz2") -> Format.TAR_BZ2
            lower.endsWith(".tar.xz") || lower.endsWith(".txz") -> Format.TAR_XZ
            lower.endsWith(".tar") -> Format.TAR
            lower.endsWith(".gz") -> Format.GZ
            lower.endsWith(".7z") -> Format.SEVEN_ZIP
            ZIP_EXTENSIONS.any(lower::endsWith) -> Format.ZIP
            else -> null
        }
    }

    private fun baseName(name: String): String {
        val short = name.replace(Regex("\\.(tar\\.(gz|bz2|xz)|[^.]+)$", RegexOption.IGNORE_CASE), "")
        return short.ifBlank { "extraído" }
    }

    private companion object {
        const val BUFFER = 128 * 1024
        const val XZ_MEMORY_KB = 128 * 1024
        val ZIP_EXTENSIONS = listOf(".zip", ".jar", ".apk", ".apks", ".xapk", ".apkm", ".cbz")
    }
}
