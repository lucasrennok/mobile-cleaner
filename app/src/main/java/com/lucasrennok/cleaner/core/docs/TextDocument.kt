package com.lucasrennok.cleaner.core.docs

import java.io.File
import java.io.IOException
import java.io.OutputStream
import org.w3c.dom.Element
import org.w3c.dom.Node

enum class BlockStyle { TITLE, HEADING, BODY, BULLET, CELL, SECTION }

/** Um parágrafo, uma imagem ou o começo de um slide. O número é a posição dele, usada para gravar a edição. */
data class DocBlock(val id: Int, val text: String, val style: BlockStyle, val image: String? = null) {
    val editable: Boolean get() = image == null && style != BlockStyle.SECTION
}

/**
 * Lê e edita o texto de docx, pptx, odt e odp. A edição troca só as letras que mudaram, então negrito, cores,
 * tabelas, imagens e tudo que o app não mostra continuam no arquivo.
 */
class TextDocument(private val file: File) {
    private val format = Format.of(file.name) ?: throw IOException("Formato não suportado.")

    fun read(): List<DocBlock> = OfficePackage(file).use { office -> items(office).map { it.block } }

    fun image(name: String): ByteArray = OfficePackage(file).use { it.bytes(name, MAX_IMAGE) }

    /** [edits] traz o texto novo de cada bloco mudado. */
    fun write(edits: Map<Int, String>, output: OutputStream) = OfficePackage(file).use { office ->
        val changed = HashSet<String>()
        items(office).forEach { item ->
            val text = edits[item.block.id]
            val paragraph = item.paragraph
            if (text != null && paragraph != null && text != item.block.text) {
                ParagraphText(paragraph, format).replace(text)
                changed += item.part
            }
        }
        office.write(changed, output)
    }

    private class Item(val block: DocBlock, val part: String, val paragraph: Element?)

    private fun items(office: OfficePackage): List<Item> {
        val result = ArrayList<Item>()
        fun add(text: String, style: BlockStyle, part: String, paragraph: Element? = null, image: String? = null) {
            if (result.size >= MAX_BLOCKS) throw IOException("O documento é grande demais para abrir aqui. Use outro app.")
            result += Item(DocBlock(result.size, text, style, image), part, paragraph)
        }
        fun walk(root: Node, part: String, relations: Map<String, String>) {
            root.descend(skip = { it.local == "Fallback" || format.isHidden(it) }).forEach { element ->
                when {
                    format.isParagraph(element) -> add(ParagraphText(element, format).text, format.styleOf(element), part, paragraph = element)
                    element.local == "blip" -> relations[element.attribute("embed")]?.takeIf { office.has(it) }?.let { add("", BlockStyle.BODY, part, image = it) }
                    format.isOdf && element.local == "image" -> element.attribute("href")?.takeIf { office.has(it) }?.let { add("", BlockStyle.BODY, part, image = it) }
                    format == Format.ODP && element.local == "page" -> add("Slide ${result.count { it.block.style == BlockStyle.SECTION } + 1}", BlockStyle.SECTION, part)
                }
            }
        }
        when (format) {
            Format.DOCX -> walk(office.part(DOCX_BODY).documentElement, DOCX_BODY, office.relations(DOCX_BODY))
            Format.ODT, Format.ODP -> walk(office.part(ODF_BODY).documentElement.child("body") ?: throw IOException("O documento está vazio."), ODF_BODY, emptyMap())
            Format.PPTX -> {
                val slides = office.relations(PPTX_MAIN)
                val order = office.part(PPTX_MAIN).documentElement.descend().filter { it.local == "sldId" }.mapNotNull { slide -> slides[slideRelation(slide)] }.toList()
                order.forEachIndexed { index, part ->
                    add("Slide ${index + 1}", BlockStyle.SECTION, part)
                    walk(office.part(part).documentElement, part, office.relations(part))
                }
            }
        }
        return result
    }

    /** O slide tem "id" e "r:id"; o segundo é a ligação. */
    private fun slideRelation(slide: Element): String? =
        (0 until slide.attributes.length).map { slide.attributes.item(it) }.firstOrNull { ':' in it.nodeName && it.local == "id" }?.nodeValue

    enum class Format(vararg val extensions: String) {
        DOCX("docx", "docm", "dotx"), PPTX("pptx", "pptm", "ppsx"), ODT("odt"), ODP("odp");

        val isOdf: Boolean get() = this == ODT || this == ODP

        fun isParagraph(element: Element) = element.local == "p" && (this != PPTX || element.parentNode.local == "txBody") ||
            isOdf && element.local == "h"

        /** Texto que existe no arquivo mas não aparece na página: revisões apagadas, anotações e modelos. */
        fun isHidden(element: Element) = element.local in HIDDEN

        fun styleOf(paragraph: Element): BlockStyle = when (this) {
            DOCX -> {
                val properties = paragraph.child("pPr")
                val name = properties?.child("pStyle")?.attribute("val").orEmpty().lowercase()
                when {
                    name == "title" || name == "ttulo" || name == "título" -> BlockStyle.TITLE
                    name.startsWith("heading") || name.startsWith("ttulo") || name.startsWith("título") -> BlockStyle.HEADING
                    properties?.child("numPr") != null -> BlockStyle.BULLET
                    hasAncestor(paragraph, "tc") -> BlockStyle.CELL
                    else -> BlockStyle.BODY
                }
            }
            PPTX -> {
                val shape = generateSequence(paragraph.parentNode) { it.parentNode }.firstOrNull { it.local == "sp" }
                val type = shape?.descend()?.firstOrNull { it.local == "ph" }?.attribute("type")
                if (type == "title" || type == "ctrTitle") BlockStyle.TITLE else BlockStyle.BODY
            }
            ODT, ODP -> when {
                paragraph.local == "h" -> BlockStyle.HEADING
                hasAncestor(paragraph, "table-cell") -> BlockStyle.CELL
                hasAncestor(paragraph, "list-item") -> BlockStyle.BULLET
                else -> BlockStyle.BODY
            }
        }

        private fun hasAncestor(node: Node, local: String) = generateSequence(node.parentNode) { it.parentNode }.any { it.nodeType == Node.ELEMENT_NODE && it.local == local }

        companion object {
            private val HIDDEN = setOf("del", "moveFrom", "annotation", "tracked-changes", "notes", "sequence-decls", "forms")
            fun of(name: String): Format? = entries.firstOrNull { name.substringAfterLast('.', "").lowercase() in it.extensions }
        }
    }

    private companion object {
        const val DOCX_BODY = "word/document.xml"
        const val PPTX_MAIN = "ppt/presentation.xml"
        const val ODF_BODY = "content.xml"
        const val MAX_BLOCKS = 20_000
        const val MAX_IMAGE = 20 * 1024 * 1024
    }
}

/** O texto de um parágrafo, espalhado por vários pedaços com formatação própria. */
private class ParagraphText(private val paragraph: Element, private val format: TextDocument.Format) {
    /** [fixed]: quebra de linha, tabulação e espaços do odt são elementos, e não letras. */
    private class Piece(val node: Node, var text: String, val fixed: Boolean)

    private val pieces = ArrayList<Piece>().also { collect(paragraph, it) }
    val text: String = pieces.joinToString("") { it.text }

    private fun collect(node: Node, into: MutableList<Piece>) {
        var child = node.firstChild
        while (child != null) {
            if (child is Element) {
                when {
                    format.isParagraph(child) || child.local == "Fallback" || format.isHidden(child) -> Unit
                    child.local == "note" || child.local == "pPr" || child.local == "rPr" -> Unit
                    child.local == "tab" -> into += Piece(child, "\t", true)
                    child.local == "br" || child.local == "cr" || child.local == "line-break" -> into += Piece(child, "\n", true)
                    format.isOdf && child.local == "s" -> into += Piece(child, " ".repeat((child.attribute("c")?.toIntOrNull() ?: 1).coerceIn(1, 1000)), true)
                    !format.isOdf && child.local == "t" -> into += Piece(child, child.textContent, false)
                    else -> collect(child, into)
                }
            } else if (format.isOdf && child.nodeType == Node.TEXT_NODE) {
                into += Piece(child, child.nodeValue, false)
            }
            child = child.nextSibling
        }
    }

    /** Mexe só nas palavras que mudaram. Do fim para o começo, para as posições anteriores continuarem valendo. */
    fun replace(new: String) = TextDiff.of(text, new).asReversed().forEach { change(it.start, it.end, it.text) }

    private fun change(start: Int, end: Int, inserted: String) {
        // O texto novo herda a formatação da letra que vem antes, como em qualquer editor.
        val places = HashMap<Piece, Int>()
        var position = 0
        for (piece in pieces) {
            places[piece] = position
            position += piece.text.length
        }
        // Uma troca fica no pedaço da palavra trocada; uma inserção, no fim do pedaço anterior.
        val letters = pieces.filter { !it.fixed }
        val target = letters.firstOrNull { end > start && start >= places.getValue(it) && start < places.getValue(it) + it.text.length }
            ?: letters.firstOrNull { start >= places.getValue(it) && start <= places.getValue(it) + it.text.length }
        val targetAt = target?.let { start - places.getValue(it) } ?: 0
        position = 0
        for (piece in pieces.toList()) {
            val from = (start - position).coerceIn(0, piece.text.length)
            val to = (end - position).coerceIn(0, piece.text.length)
            position += piece.text.length
            if (from >= to) continue
            val rest = piece.text.removeRange(from, to)
            if (piece.fixed) {
                // Um espaço do odt pode valer por vários; sobra a parte que não foi apagada.
                val index = pieces.indexOf(piece)
                pieces.removeAt(index)
                if (rest.isNotEmpty()) {
                    val text = paragraph.ownerDocument.createTextNode(rest)
                    piece.node.parentNode.insertBefore(text, piece.node)
                    pieces.add(index, Piece(text, rest, false))
                }
                piece.node.parentNode.removeChild(piece.node)
            } else {
                piece.text = rest
                setText(piece.node, rest)
            }
        }
        if (inserted.isEmpty()) return
        val into = target ?: newPiece(start)
        into.text = into.text.substring(0, targetAt) + inserted + into.text.substring(targetAt)
        put(into)
    }

    private fun put(piece: Piece) {
        val lines = piece.text.split('\n')
        piece.text = lines.first()
        setText(piece.node, piece.text)
        var last = piece
        for (line in lines.drop(1)) {
            val (breakLine, text) = appendLine(last.node, line)
            val next = Piece(text, line, false)
            pieces.addAll(pieces.indexOf(last) + 1, listOf(Piece(breakLine, "\n", true), next))
            last = next
        }
    }

    private fun setText(node: Node, text: String) {
        if (format.isOdf) {
            node.nodeValue = text
        } else {
            node.textContent = text
            if (format == TextDocument.Format.DOCX && text != text.trim()) (node as Element).setAttribute("xml:space", "preserve")
        }
    }

    /** Enter dentro do parágrafo vira uma quebra de linha, no jeito de cada formato. */
    private fun appendLine(after: Node, line: String): Pair<Node, Node> = when (format) {
        TextDocument.Format.DOCX -> {
            val breakLine = newElementLike(after, "br")
            val text = newElementLike(after, "t")
            after.insertAfter(breakLine)
            breakLine.insertAfter(text)
            setText(text, line)
            breakLine to text
        }
        TextDocument.Format.PPTX -> {
            val run = after.parentNode
            val breakLine = newElementLike(after, "br")
            val copy = run.cloneNode(true) as Element
            run.insertAfter(breakLine)
            breakLine.insertAfter(copy)
            val text = copy.child("t")!!
            setText(text, line)
            breakLine to text
        }
        else -> {
            val breakLine = newElementLike(paragraph, "line-break")
            val text = paragraph.ownerDocument.createTextNode(line)
            after.insertAfter(breakLine)
            breakLine.insertAfter(text)
            breakLine to text
        }
    }

    /** Parágrafo sem nenhuma letra ainda, ou ponto entre duas quebras de linha. */
    private fun newPiece(start: Int): Piece {
        val node: Node
        val holder: Node
        if (format.isOdf) {
            node = paragraph.ownerDocument.createTextNode("")
            holder = node
        } else {
            node = newElementLike(paragraph, "t")
            holder = newElementLike(paragraph, "r").apply { appendChild(node) }
        }
        var position = 0
        var before: Piece? = null
        for (piece in pieces) {
            position += piece.text.length
            if (position > start) break
            before = piece
        }
        val new = Piece(node, "", false)
        when {
            before == null -> {
                val properties = paragraph.child("pPr")
                paragraph.insertBefore(holder, if (properties != null) properties.nextSibling else paragraph.firstChild)
                pieces.add(0, new)
            }
            else -> {
                // No docx a quebra mora dentro de um trecho, e outro trecho não pode ficar dentro dele.
                val sibling = if (before.node.parentNode.local == "r") before.node.parentNode else before.node
                if (sibling === before.node) sibling.insertAfter(holder) else before.node.insertAfter(node)
                pieces.add(pieces.indexOf(before) + 1, new)
            }
        }
        return new
    }
}

class TextChange(val start: Int, val end: Int, val text: String)

/** Compara palavra por palavra, para duas mudanças no mesmo parágrafo não levarem junto o que está entre elas. */
object TextDiff {
    private val WORDS = Regex("[\\p{L}\\p{M}\\p{N}]+|[^\\p{L}\\p{M}\\p{N}]")

    fun of(old: String, new: String): List<TextChange> {
        if (old == new) return emptyList()
        val before = WORDS.findAll(old).map { it.value }.toList()
        val after = WORDS.findAll(new).map { it.value }.toList()
        val limit = minOf(before.size, after.size)
        var start = 0
        while (start < limit && before[start] == after[start]) start++
        var end = 0
        while (end < limit - start && before[before.size - 1 - end] == after[after.size - 1 - end]) end++
        val rows = before.size - start - end
        val columns = after.size - start - end
        val changes = ArrayList<TextChange>()
        var position = before.take(start).sumOf { it.length }
        if (rows.toLong() * columns > 1_000_000) {
            // Parágrafo enorme todo reescrito: vale como uma troca só.
            val removed = before.subList(start, start + rows).sumOf { it.length }
            return listOf(TextChange(position, position + removed, after.subList(start, start + columns).joinToString("")))
        }
        // Tamanho da maior sequência em comum a partir de cada par de palavras.
        val common = Array(rows + 1) { IntArray(columns + 1) }
        for (row in rows - 1 downTo 0) for (column in columns - 1 downTo 0) {
            common[row][column] = if (before[start + row] == after[start + column]) common[row + 1][column + 1] + 1 else maxOf(common[row + 1][column], common[row][column + 1])
        }
        var row = 0
        var column = 0
        while (row < rows || column < columns) {
            if (row < rows && column < columns && before[start + row] == after[start + column]) {
                position += before[start + row].length
                row++
                column++
                continue
            }
            val from = position
            val text = StringBuilder()
            while ((row < rows || column < columns) && !(row < rows && column < columns && before[start + row] == after[start + column])) {
                if (column >= columns || row < rows && common[row + 1][column] >= common[row][column + 1]) position += before[start + row++].length else text.append(after[start + column++])
            }
            changes += TextChange(from, position, text.toString())
        }
        return changes
    }
}
