package com.lucasrennok.cleaner.core.files

import java.io.File
import java.io.IOException
import java.nio.file.Files
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class RemovalTest {
    @get:Rule val folder = TemporaryFolder()
    private val volume by lazy { folder.newFolder("0") }
    private val guard by lazy { PathGuard(listOf(volume)) }
    private val trash by lazy { TrashStore(guard) }
    private val runner by lazy { CleanupRunner(guard, trash, Shredder(guard)) }

    private fun file(path: String, text: String = "conteúdo") = File(volume, path).apply { parentFile!!.mkdirs(); writeText(text) }
    private fun found(file: File) = FoundFile(file.path, if (file.isFile) file.length() else 0, file.lastModified())

    @Test fun `a lixeira devolve o arquivo ao lugar`() {
        val original = file("Download/nota.txt")
        val item = trash.moveToTrash(original)
        assertFalse(original.exists())
        assertEquals(listOf(item.id), trash.list().map { it.id })
        assertEquals(original.canonicalFile, trash.restore(item.id))
        assertEquals("conteúdo", original.readText())
        assertTrue(trash.list().isEmpty())
    }

    @Test fun `restaurar nao passa por cima de um arquivo novo`() {
        val original = file("Download/nota.txt", "antigo")
        val item = trash.moveToTrash(original)
        original.writeText("novo")
        val restored = trash.restore(item.id)
        assertEquals("nota (1).txt", restored.name)
        assertEquals("novo", original.readText())
        assertEquals("antigo", restored.readText())
    }

    @Test fun `info adulterado por outro app nao restaura fora do armazenamento`() {
        val item = trash.moveToTrash(file("Download/nota.txt"))
        val info = File(item.content.parentFile!!.parentFile!!, "info.json")
        listOf("${folder.root.path}/fora/nota.txt", "${volume.path}/../fora/nota.txt", "/system/nota.txt", "").forEach { path ->
            info.writeText(JSONObject().put("path", path).put("size", 1).put("deletedAt", 1).toString())
            assertThrows(path, IOException::class.java) { trash.restore(item.id) }
        }
        info.writeText("lixo")
        assertTrue(trash.list().isEmpty())
        assertFalse(trash.purge("../../Download"))
    }

    @Test fun `apagar uma pasta nao segue atalhos para fora`() {
        val outside = File(folder.newFolder("fora"), "importante.txt").apply { writeText("x") }
        val target = file("Download/pasta/a.txt").parentFile!!
        Files.createSymbolicLink(File(target, "atalho").toPath(), outside.parentFile!!.toPath())
        assertTrue(FileTree.delete(target))
        assertFalse(target.exists())
        assertTrue(outside.exists())
    }

    @Test fun `apagar permanente grava por cima dos mesmos bytes`() {
        val target = file("Download/segredo.txt", "s".repeat(3_000_000))
        // Um segundo nome para o mesmo conteúdo prova que a gravação foi no lugar, e não em um arquivo novo.
        val witness = File(folder.root, "testemunha")
        Files.createLink(witness.toPath(), target.toPath())
        Shredder(guard).overwrite(target)
        assertEquals(3_000_000L, witness.length())
        assertFalse(witness.readText(Charsets.ISO_8859_1).contains("ssssssss"))
        assertTrue(Shredder(guard).shred(target))
        assertTrue(target.parentFile!!.listFiles()!!.isEmpty())
    }

    @Test fun `apagar permanente leva a pasta inteira sem tocar no destino dos atalhos`() {
        val outside = File(folder.newFolder("fora"), "importante.txt").apply { writeText("fica") }
        val target = file("Download/pasta/sub/a.txt").parentFile!!.parentFile!!
        Files.createSymbolicLink(File(target, "atalho").toPath(), outside.toPath())
        assertTrue(Shredder(guard).shred(target))
        assertFalse(target.exists())
        assertEquals("fica", outside.readText())
    }

    @Test fun `apagar permanente recusa o que e protegido`() {
        val outside = File(folder.root, "fora.txt").apply { writeText("fica") }
        assertFalse(Shredder(guard).shred(outside))
        assertEquals("fica", outside.readText())
    }

    @Test fun `a limpeza pula o que mudou depois da analise e o que e protegido`() {
        val changed = file("Download/a.tmp")
        val changedItem = found(changed)
        changed.writeText("agora é outra coisa")
        val normal = file("Download/b.tmp")
        val outside = File(folder.root, "fora.txt").apply { writeText("x") }
        val result = runner.run(CleanupPlan(listOf(changedItem, found(normal), found(outside), FoundFile("${volume.path}/sumiu", 1, 1))), RemovalMode.DELETE)
        assertEquals(1, result.deletedCount)
        assertEquals(3, result.failures.size)
        assertTrue(changed.exists())
        assertTrue(outside.exists())
        assertFalse(normal.exists())
    }

    @Test fun `mover e copiar nunca substituem`() {
        val browser = FileBrowser(guard)
        val source = file("Download/a.txt", "novo")
        file("Documents/a.txt", "velho")
        val copy = browser.transfer(source, File(volume, "Documents"), move = false)
        assertEquals("a (1).txt", copy.name)
        assertEquals("velho", File(volume, "Documents/a.txt").readText())
        val moved = browser.transfer(source, File(volume, "Documents"), move = true)
        assertEquals("a (2).txt", moved.name)
        assertFalse(source.exists())
        val dir = file("Documents/p/x").parentFile!!
        assertThrows(IOException::class.java) { browser.transfer(dir, File(dir, "q").apply { mkdir() }, move = false) }
        assertThrows(IOException::class.java) { browser.rename(copy, "../fora.txt") }
        assertThrows(IOException::class.java) { browser.transfer(copy, folder.root, move = false) }
    }

    @Test fun `os codigos batem com os conhecidos`() {
        val hashes = Hashes.all(file("a", "abc"), listOf("SHA-256", "SHA-1", "MD5"))
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", hashes["SHA-256"])
        assertEquals("a9993e364706816aba3e25717850c26c9cd0d89d", hashes["SHA-1"])
        assertTrue(Hashes.matches(" 9001 5098 3CD24FB0D6963F7D28E17F72 ", hashes))
        assertFalse(Hashes.matches("", hashes))
        assertArrayEquals(arrayOf("SHA-256", "SHA-1", "MD5"), hashes.keys.toTypedArray())
    }
}
