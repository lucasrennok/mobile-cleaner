package com.lucasrennok.cleaner.core.docs

import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipException
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import org.w3c.dom.Document

/** Um docx, xlsx, pptx ou odt é um zip de XMLs. Só os XMLs mudados são regravados; o resto é copiado como está. */
class OfficePackage(file: File) : Closeable {
    private val zip = try {
        ZipFile(file)
    } catch (error: ZipException) {
        val old = file.inputStream().use { input -> ByteArray(4).also { input.read(it) } }.contentEquals(byteArrayOf(0xd0.toByte(), 0xcf.toByte(), 0x11, 0xe0.toByte()))
        throw IOException(if (old) "O documento tem senha ou é de um formato antigo do Office. Abra em outro app." else "O documento está corrompido.", error)
    }
    private val parts = LinkedHashMap<String, Document>()

    fun has(name: String): Boolean = zip.getEntry(name) != null

    /** O mesmo XML é lido uma vez só, para as mudanças se acumularem nele. */
    @Throws(IOException::class)
    fun part(name: String): Document = parts.getOrPut(name) { Xml.parse(bytes(name, MAX_XML)) }

    @Throws(IOException::class)
    fun bytes(name: String, limit: Int): ByteArray {
        val entry = zip.getEntry(name) ?: throw IOException("Falta uma parte do documento.")
        val output = ByteArrayOutputStream()
        zip.getInputStream(entry).use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val size = input.read(buffer)
                if (size < 0) break
                output.write(buffer, 0, size)
                if (output.size() > limit) throw IOException("O documento é grande demais para abrir aqui. Use outro app.")
            }
        }
        return output.toByteArray()
    }

    /** Ligações de uma parte com outras: o id usado no XML e o arquivo dentro do zip. */
    fun relations(part: String): Map<String, String> {
        val folder = part.substringBeforeLast('/', "")
        val name = (if (folder.isEmpty()) "" else "$folder/") + "_rels/${part.substringAfterLast('/')}.rels"
        if (!has(name)) return emptyMap()
        return part(name).documentElement.elements().filter { it.attribute("TargetMode") != "External" }.mapNotNull { relation ->
            val target = relation.attribute("Target") ?: return@mapNotNull null
            (relation.attribute("Id") ?: return@mapNotNull null) to resolve(folder, target)
        }.toMap()
    }

    private fun resolve(folder: String, target: String): String {
        if (target.startsWith("/")) return target.drop(1)
        val path = ArrayList(folder.split('/').filter { it.isNotEmpty() })
        target.split('/').forEach { if (it == "..") path.removeLastOrNull() else if (it != ".") path += it }
        return path.joinToString("/")
    }

    fun write(changed: Set<String>, output: OutputStream) {
        ZipOutputStream(output).use { target ->
            for (entry in zip.entries()) {
                val content = if (entry.name in changed) Xml.write(parts.getValue(entry.name)) else null
                val copy = ZipEntry(entry.name)
                if (entry.method == ZipEntry.STORED) {
                    // O odt exige o "mimetype" sem compressão, no começo.
                    copy.method = ZipEntry.STORED
                    copy.size = content?.size?.toLong() ?: entry.size
                    copy.crc = content?.let { CRC32().apply { update(it) }.value } ?: entry.crc
                }
                target.putNextEntry(copy)
                if (content != null) target.write(content) else zip.getInputStream(entry).use { it.copyTo(target) }
                target.closeEntry()
            }
        }
    }

    override fun close() = zip.close()

    private companion object {
        /** O XML aberto ocupa muitas vezes o tamanho dele na memória. */
        const val MAX_XML = 6 * 1024 * 1024
    }
}
