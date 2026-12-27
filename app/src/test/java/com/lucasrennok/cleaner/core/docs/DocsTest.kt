package com.lucasrennok.cleaner.core.docs

import java.io.File
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DocsTest {
    @get:Rule val folder = TemporaryFolder()

    private fun sample(name: String) = folder.newFile(name).also { file -> file.outputStream().use { javaClass.getResourceAsStream("/$name")!!.copyTo(it) } }

    private fun edit(file: File, vararg changes: Pair<String, String>): File {
        val document = TextDocument(file)
        val blocks = document.read()
        val edits = changes.associate { (old, new) -> blocks.first { it.text == old }.id to new }
        return File(folder.root, "novo-${file.name}").also { target -> target.outputStream().use { document.write(edits, it) } }
    }

    private fun part(file: File, name: String) = ZipFile(file).use { it.getInputStream(it.getEntry(name)).readBytes() }

    @Test fun leDocx() {
        val blocks = TextDocument(sample("contrato.docx")).read()
        assertEquals(BlockStyle.TITLE, blocks.first().style)
        assertEquals("Contrato de aluguel", blocks.first().text)
        assertEquals(BlockStyle.HEADING, blocks.first { it.text == "Partes" }.style)
        assertTrue(blocks.any { it.text == "O inquilino João da Silva paga R$ 900 & taxas." })
        assertEquals(BlockStyle.CELL, blocks.first { it.text == "Valor" }.style)
        assertTrue(blocks.any { it.text == "Antes\tdepois" })
        val image = blocks.first { it.image != null }.image!!
        assertEquals(0x89.toByte(), TextDocument(File(folder.root, "contrato.docx")).image(image).first())
    }

    @Test fun edicaoMantemAFormatacao() {
        val original = File(folder.root, "contrato.docx").also { sample("contrato.docx") }
        val new = edit(original, "O inquilino João da Silva paga R$ 900 & taxas." to "O inquilino João de Souza paga R$ 950 & <taxas>.", "" to "Linha nova", "Antes\tdepois" to "Antes depois")
        val texts = TextDocument(new).read().map { it.text }
        assertTrue(texts.contains("O inquilino João de Souza paga R$ 950 & <taxas>."))
        assertTrue(texts.contains("Linha nova"))
        assertTrue(texts.contains("Antes depois"))
        val xml = part(new, "word/document.xml").decodeToString()
        assertTrue("o negrito fica só no nome", Regex("<w:b/></w:rPr><w:t[^>]*>João de Souza</w:t>").containsMatchIn(xml))
        // Tudo que não é o texto sai igual ao que entrou.
        listOf("word/styles.xml", "[Content_Types].xml").forEach { assertArrayEquals(part(original, it), part(new, it)) }
    }

    @Test fun semEdicaoNadaMuda() {
        val original = sample("contrato.docx")
        assertArrayEquals(part(original, "word/document.xml"), part(edit(original), "word/document.xml"))
    }

    @Test fun enterViraQuebraDeLinha() {
        listOf("contrato.docx" to "Primeiro item", "aula.pptx" to "Dois", "contrato.odt" to "Primeiro item").forEach { (name, text) ->
            assertTrue(name, TextDocument(edit(sample(name), text to "um\ndois\ntrês")).read().any { it.text == "um\ndois\ntrês" })
        }
    }

    @Test fun lePptxNaOrdem() {
        val blocks = TextDocument(sample("aula.pptx")).read()
        assertEquals(listOf("Slide 1", "Meu projeto", "Campinas", "Slide 2", "Etapas", "Um", "Dois"), blocks.map { it.text })
        assertEquals(BlockStyle.TITLE, blocks[1].style)
        assertEquals("Etapas novas", TextDocument(edit(File(folder.root, "aula.pptx"), "Etapas" to "Etapas novas")).read()[4].text)
    }

    @Test fun leEEditaOdt() {
        val original = sample("contrato.odt")
        assertTrue(TextDocument(original).read().any { it.text == "O inquilino João da Silva paga R$ 900 & taxas." })
        val new = edit(original, "O inquilino João da Silva paga R$ 900 & taxas." to "O inquilino Ana paga R$ 900 & taxas.")
        assertTrue(TextDocument(new).read().any { it.text == "O inquilino Ana paga R$ 900 & taxas." })
        ZipFile(new).use { assertEquals("mimetype" to ZipEntry.STORED, it.entries().nextElement().let { first -> first.name to first.method }) }
    }

    @Test fun apagarTudoEEscreverDeNovo() {
        val file = sample("contrato.docx")
        val empty = edit(file, "O inquilino João da Silva paga R$ 900 & taxas." to "")
        assertEquals(TextDocument(file).read().count { it.text.isEmpty() } + 1, TextDocument(empty).read().count { it.text.isEmpty() })
    }

    @Test fun recusaDoctypeEArquivoQueNaoEDocumento() {
        val bomb = File(folder.root, "bomba.docx")
        ZipOutputStream(bomb.outputStream()).use { zip ->
            zip.putNextEntry(ZipEntry("word/document.xml"))
            zip.write("<?xml version=\"1.0\"?><!DOCTYPE a [<!ENTITY b SYSTEM \"file:///etc/passwd\">]><a>&b;</a>".toByteArray())
        }
        assertThrows(IOException::class.java) { TextDocument(bomb).read() }
        val text = folder.newFile("texto.docx").apply { writeText("não sou um zip") }
        assertThrows(IOException::class.java) { TextDocument(text).read() }
        val old = folder.newFile("senha.docx").apply { writeBytes(byteArrayOf(0xd0.toByte(), 0xcf.toByte(), 0x11, 0xe0.toByte(), 0, 0)) }
        assertTrue(assertThrows(IOException::class.java) { TextDocument(old).read() }.message!!.contains("senha"))
    }

    @Test fun lePlanilha() {
        val (first, second) = Spreadsheet(sample("gastos.xlsx")).read()
        assertEquals("Gastos", first.name)
        assertEquals("120,5", first.cell(1, 1)?.text)
        assertEquals("01/12/2026", first.cell(1, 2)?.text)
        assertEquals("15%", first.cell(1, 3)?.text)
        assertEquals("=SUM(B2:B3)", first.cell(3, 1)?.input)
        assertEquals("oi", second.cell(0, 0)?.text)
    }

    @Test fun editaPlanilha() {
        val sheet = Spreadsheet(sample("gastos.xlsx"))
        val new = File(folder.root, "novo.xlsx")
        val edits = mapOf(
            CellRef(0, 1, 1) to "1.200,75", CellRef(0, 1, 2) to "24/12/2026", CellRef(0, 1, 3) to "20%", CellRef(0, 2, 0) to "Gás & água",
            CellRef(0, 9, 27) to "longe", CellRef(0, 4, 0) to "012345", CellRef(0, 4, 1) to "=B2*2", CellRef(1, 0, 0) to ""
        )
        new.outputStream().use { sheet.write(edits, it) }
        val (first, second) = Spreadsheet(new).read()
        assertEquals("1200,75", first.cell(1, 1)?.text)
        assertEquals("24/12/2026", first.cell(1, 2)?.text)
        assertEquals("20%", first.cell(1, 3)?.text)
        assertEquals("Gás & água", first.cell(2, 0)?.text)
        assertEquals("longe", first.cell(9, 27)?.text)
        assertEquals("zero na frente continua texto", "012345", first.cell(4, 0)?.text)
        assertEquals("=B2*2", first.cell(4, 1)?.input)
        assertEquals(null, second.cell(0, 0))
    }

    @Test fun edicoesAoAcasoSempreDaoNoTextoPedido() {
        val random = kotlin.random.Random(7)
        val words = listOf("casa", "João", " ", "\n", "\t", "", "& <b>", "fim.", "  ", "ação")
        listOf("contrato.docx", "contrato.odt", "aula.pptx").forEach { name ->
            var file = sample(name)
            repeat(25) { round ->
                val document = TextDocument(file)
                val edits = document.read().filter { it.editable }.associate { block ->
                    val at = random.nextInt(block.text.length + 1)
                    val end = random.nextInt(at, block.text.length + 1)
                    // Tabulação nova vira letra, e não elemento; o texto lido continua o mesmo.
                    block.id to block.text.replaceRange(at, end, List(random.nextInt(4)) { words.random(random) }.joinToString("")) + words.random(random)
                }
                val next = File(folder.root, "$round-$name")
                next.outputStream().use { document.write(edits, it) }
                val read = TextDocument(next).read()
                edits.forEach { (id, text) -> assertEquals("$name, rodada $round", text, read[id].text) }
                file = next
            }
        }
    }

    @Test fun nomesDeColunas() {
        assertEquals("AB", Spreadsheet.columnName(27))
        assertEquals("AAA", Spreadsheet.columnName(702))
        assertEquals(9 to 27, Spreadsheet.position("AB10"))
        assertEquals(null, Spreadsheet.position("10"))
    }

    @Test fun textoVoltaNaMesmaCodificacao() {
        val files = com.lucasrennok.cleaner.core.files.TextFiles
        val old = folder.newFile("velho.txt").apply { writeBytes("ação\r\nfim".toByteArray(Charsets.ISO_8859_1)) }
        val content = files.read(old)!!
        assertEquals("ação\nfim", content.text)
        val output = java.io.ByteArrayOutputStream()
        files.write(content, "opção\nfim", output)
        assertArrayEquals("opção\r\nfim".toByteArray(Charsets.ISO_8859_1), output.toByteArray())
        output.reset()
        files.write(content, "ação €", output)
        assertEquals("ação €", output.toByteArray().toString(Charsets.UTF_8))
    }
}
