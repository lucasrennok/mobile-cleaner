package com.lucasrennok.cleaner.core.docs

import java.io.IOException
import java.io.StringReader
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Document
import org.w3c.dom.Element
import org.w3c.dom.Node
import org.xml.sax.InputSource
import org.xml.sax.SAXException

/**
 * XML sem interpretar namespaces: os prefixos e as declarações voltam para o arquivo exatamente como vieram.
 * Arquivos do Office nunca têm DOCTYPE, então ele é recusado, e com ele as entidades externas.
 */
object Xml {
    @Throws(IOException::class)
    fun parse(bytes: ByteArray): Document {
        val text = decode(bytes)
        if (text.contains("<!DOCTYPE", ignoreCase = true)) throw IOException("O arquivo tem um conteúdo que documentos do Office não usam e foi recusado.")
        return try {
            DocumentBuilderFactory.newInstance().apply { isNamespaceAware = false }.newDocumentBuilder().parse(InputSource(StringReader(text)))
        } catch (error: SAXException) {
            throw IOException("O arquivo está corrompido.", error)
        }
    }

    private fun decode(bytes: ByteArray): String {
        val text = when {
            bytes.size >= 2 && bytes[0] == 0xff.toByte() && bytes[1] == 0xfe.toByte() -> bytes.toString(Charsets.UTF_16LE)
            bytes.size >= 2 && bytes[0] == 0xfe.toByte() && bytes[1] == 0xff.toByte() -> bytes.toString(Charsets.UTF_16BE)
            else -> bytes.toString(Charsets.UTF_8)
        }
        return text.removePrefix("\uFEFF")
    }

    fun write(document: Document): ByteArray = buildString {
        append("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n")
        write(document.documentElement, this)
    }.toByteArray()

    private fun write(node: Node, out: StringBuilder) {
        when (node.nodeType) {
            Node.ELEMENT_NODE -> {
                out.append('<').append(node.nodeName)
                val attributes = node.attributes
                for (index in 0 until attributes.length) {
                    val attribute = attributes.item(index)
                    out.append(' ').append(attribute.nodeName).append("=\"")
                    escape(attribute.nodeValue, out, inAttribute = true)
                    out.append('"')
                }
                if (node.firstChild == null) {
                    out.append("/>")
                } else {
                    out.append('>')
                    var child = node.firstChild
                    while (child != null) {
                        write(child, out)
                        child = child.nextSibling
                    }
                    out.append("</").append(node.nodeName).append('>')
                }
            }
            Node.TEXT_NODE, Node.CDATA_SECTION_NODE -> escape(node.nodeValue, out, inAttribute = false)
            Node.PROCESSING_INSTRUCTION_NODE -> out.append("<?").append(node.nodeName).append(' ').append(node.nodeValue).append("?>")
            else -> Unit
        }
    }

    private fun escape(text: String, out: StringBuilder, inAttribute: Boolean) {
        for (char in text) when {
            char == '&' -> out.append("&amp;")
            char == '<' -> out.append("&lt;")
            char == '>' -> out.append("&gt;")
            char == '"' && inAttribute -> out.append("&quot;")
            char == '\r' || inAttribute && (char == '\n' || char == '\t') -> out.append("&#").append(char.code).append(';')
            // O XML não aceita os outros caracteres de controle, nem escapados.
            char < ' ' && char != '\n' && char != '\t' -> Unit
            else -> out.append(char)
        }
    }
}

/** "w:p" e "ns0:p" são a mesma coisa: o prefixo é escolha de quem gravou o arquivo. */
val Node.local: String get() = nodeName.substringAfter(':')

fun Element.attribute(local: String): String? {
    for (index in 0 until attributes.length) attributes.item(index).let { if (it.local == local && !it.nodeName.startsWith("xmlns")) return it.nodeValue }
    return null
}

fun Node.elements(): Sequence<Element> = generateSequence(firstChild) { it.nextSibling }.filterIsInstance<Element>()

fun Node.child(local: String): Element? = elements().firstOrNull { it.local == local }

/** Todos os elementos abaixo, na ordem do documento, sem entrar nos que [skip] recusar. */
fun Node.descend(skip: (Element) -> Boolean = { false }): Sequence<Element> = sequence {
    for (element in elements()) {
        if (skip(element)) continue
        yield(element)
        yieldAll(element.descend(skip))
    }
}

/** Cria um elemento com o mesmo prefixo de [sibling]. */
fun newElementLike(sibling: Node, local: String): Element {
    val prefix = sibling.nodeName.substringBefore(':', "")
    return sibling.ownerDocument.createElement(if (prefix.isEmpty()) local else "$prefix:$local")
}

fun Node.insertAfter(new: Node) {
    parentNode.insertBefore(new, nextSibling)
}
