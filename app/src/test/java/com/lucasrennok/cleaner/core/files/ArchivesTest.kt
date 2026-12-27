package com.lucasrennok.cleaner.core.files

import java.io.File
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.apache.commons.compress.archivers.sevenz.SevenZOutputFile
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.apache.commons.compress.archivers.tar.TarConstants
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ArchivesTest {
    @get:Rule val folder = TemporaryFolder()
    private val volume by lazy { folder.newFolder("0") }
    private val guard by lazy { PathGuard(listOf(volume)) }
    private val archives by lazy { Archives(guard) }

    private fun zip(name: String, vararg entries: Pair<String, ByteArray>) = File(volume, name).apply {
        ZipOutputStream(outputStream()).use { zip -> entries.forEach { (path, data) -> zip.putNextEntry(ZipEntry(path)); zip.write(data); zip.closeEntry() } }
    }

    @Test fun `lista e extrai um zip em pasta nova`() {
        val file = zip("fotos.zip", "a.txt" to "um".toByteArray(), "sub/b.txt" to "dois".toByteArray())
        assertEquals(listOf("a.txt", "sub/b.txt"), archives.list(file).map { it.name })
        File(volume, "fotos").mkdir()
        val destination = archives.extract(file, volume)
        assertEquals("fotos (1)", destination.name)
        assertEquals("dois", File(destination, "sub/b.txt").readText())
    }

    @Test fun `nomes que saem da pasta sao recusados e nada sobra`() {
        listOf("../fora.txt", "a/../../fora.txt", "/fora.txt", "..\\fora.txt", "a/..").forEachIndexed { index, name ->
            val file = zip("mal$index.zip", "ok.txt" to byteArrayOf(1), name to byteArrayOf(1))
            assertThrows(name, IOException::class.java) { archives.extract(file, volume) }
            assertFalse(File(volume, "mal$index").exists())
        }
        assertFalse(File(folder.root, "fora.txt").exists())
        assertFalse(File(volume, "fora.txt").exists())
    }

    @Test fun `bomba zip e interrompida`() {
        val small = Archives(guard, Archives.Limits(maxRatio = 100, ratioFloor = 1024 * 1024))
        val bomb = zip("bomba.zip", "zeros" to ByteArray(20 * 1024 * 1024))
        val error = assertThrows(IOException::class.java) { small.extract(bomb, volume) }
        assertTrue(error.message!!, "bomba" in error.message!!)
        assertFalse(File(volume, "bomba").exists())
    }

    @Test fun `tira um item so, com o destino escolhido por quem chama`() {
        val file = zip("a.zip", "sub/b.txt" to "dois".toByteArray(), "../fora.txt" to "mau".toByteArray())
        val target = File(folder.newFolder("previa"), "b.txt")
        archives.extractOne(file, "sub/b.txt", target)
        assertEquals("dois", target.readText())
        val other = File(target.parentFile, "seguro.txt")
        archives.extractOne(file, "../fora.txt", other)
        assertEquals("mau", other.readText())
        assertFalse(File(folder.root, "fora.txt").exists())
        assertThrows(IOException::class.java) { archives.extractOne(file, "nao-existe", File(target.parentFile, "x")) }
        val locked = archives.compress(listOf(target), volume, "trancado", "s3nha".toCharArray())
        assertThrows(WrongPasswordException::class.java) { archives.extractOne(locked, "b.txt", other, "errada".toCharArray()) }
        archives.extractOne(locked, "b.txt", other, "s3nha".toCharArray())
        assertEquals("dois", other.readText())
    }

    @Test fun `mostra o zip como pastas`() {
        fun entry(name: String, size: Long = 1) = ArchiveEntry(name, size, name.endsWith("/"), false)
        val entries = listOf(entry("./leia.txt"), entry("fotos/praia/1.jpg", 5), entry("fotos/2.jpg", 7), entry("vazia/"), entry("win\\x.txt"))
        assertEquals(listOf("fotos", "vazia", "win", "leia.txt"), ArchiveTree.children(entries, "").map { it.name })
        assertEquals(12L, ArchiveTree.children(entries, "").first().sizeBytes)
        assertEquals(listOf("praia", "2.jpg"), ArchiveTree.children(entries, "fotos").map { it.name })
        assertEquals("fotos/praia/1.jpg", ArchiveTree.children(entries, "fotos/praia").single().entryName)
        assertEquals("fotos", ArchiveTree.parent("fotos/praia"))
        assertEquals("", ArchiveTree.parent("fotos"))
    }

    @Test fun `reconhece texto`() {
        fun read(bytes: ByteArray) = TextFiles.read(File(volume, "t").apply { writeBytes(bytes) })?.text
        assertEquals("olá\n", read("olá\n".toByteArray()))
        assertEquals("ol\u00e1", read("olá".toByteArray(Charsets.ISO_8859_1)))
        assertEquals("", read(ByteArray(0)))
        assertEquals(null, read(byteArrayOf(1, 0, 2)))
        assertTrue(TextFiles.read(File(volume, "t").apply { writeText("á".repeat(200_000)) })!!.truncated)
    }

    @Test fun `limite de itens`() {
        val few = Archives(guard, Archives.Limits(maxEntries = 3))
        val many = zip("muitos.zip", *Array(5) { "$it.txt" to byteArrayOf(1) })
        assertThrows(IOException::class.java) { few.list(many) }
        assertThrows(IOException::class.java) { few.extract(many, volume) }
    }

    @Test fun `zip com senha vai e volta`() {
        val source = File(volume, "segredo.txt").apply { writeText("abc") }
        val zip = archives.compress(listOf(source), volume, "guardado", "s3nha".toCharArray())
        assertTrue(archives.list(zip).single().encrypted)
        assertThrows(WrongPasswordException::class.java) { archives.extract(zip, volume) }
        assertThrows(WrongPasswordException::class.java) { archives.extract(zip, volume, "errada".toCharArray()) }
        assertEquals("abc", File(archives.extract(zip, volume, "s3nha".toCharArray()), "segredo.txt").readText())
    }

    @Test fun `le 7z e tar`() {
        val seven = File(volume, "a.7z")
        SevenZOutputFile(seven).use { out ->
            val source = File(folder.root, "x").apply { writeText("sete") }
            out.putArchiveEntry(out.createArchiveEntry(source, "x.txt"))
            out.write(source.readBytes())
            out.closeArchiveEntry()
        }
        assertEquals("sete", File(archives.extract(seven, volume), "x.txt").readText())
    }

    @Test fun `atalhos dentro de um tar sao ignorados`() {
        val tar = File(volume, "links.tar.gz")
        TarArchiveOutputStream(java.util.zip.GZIPOutputStream(tar.outputStream())).use { out ->
            out.putArchiveEntry(TarArchiveEntry("saida", TarConstants.LF_SYMLINK).apply { linkName = folder.root.path })
            out.closeArchiveEntry()
            val data = "ok".toByteArray()
            out.putArchiveEntry(TarArchiveEntry("saida/pego.txt").apply { size = data.size.toLong() })
            out.write(data)
            out.closeArchiveEntry()
        }
        val destination = archives.extract(tar, volume)
        assertEquals("links", destination.name)
        assertFalse(File(folder.root, "pego.txt").exists())
        assertEquals("ok", File(destination, "saida/pego.txt").readText())
    }

    @Test fun `arquivo que nao e zip da erro claro`() {
        val fake = File(volume, "falso.zip").apply { writeText("não sou um zip") }
        assertThrows(IOException::class.java) { archives.list(fake) }
        assertFalse(archives.isSupported("musica.mp3"))
    }

    @Test fun `cancelar apaga o que ja tinha saido`() {
        val file = zip("grande.zip", "a" to ByteArray(500_000), "b" to ByteArray(500_000))
        var calls = 0
        assertThrows(IOException::class.java) { archives.extract(file, volume) { ++calls < 3 } }
        assertFalse(File(volume, "grande").exists())
    }
}
