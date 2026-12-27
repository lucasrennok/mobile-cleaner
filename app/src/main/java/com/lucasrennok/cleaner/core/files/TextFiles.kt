package com.lucasrennok.cleaner.core.files

import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction

object TextFiles {
    /** Guarda como o arquivo estava gravado, para a edição não trocar os acentos nem as quebras de linha dele. */
    class Content(val text: String, val truncated: Boolean, val charset: Charset = Charsets.UTF_8, val hasBom: Boolean = false, val windowsLines: Boolean = false)

    private const val LIMIT = 256 * 1024

    /** Null se não parecer texto. Com [force], mostra assim mesmo. */
    @Throws(IOException::class)
    fun read(file: File, force: Boolean = false): Content? {
        val bytes = file.inputStream().use { input ->
            // Arquivos de /proc dizem ter tamanho zero, então a leitura não confia no tamanho.
            val buffer = ByteArray(LIMIT + 1)
            var total = 0
            while (total < buffer.size) {
                val size = input.read(buffer, total, buffer.size - total)
                if (size < 0) break
                total += size
            }
            buffer.copyOf(total)
        }
        val visible = bytes.copyOf(minOf(bytes.size, LIMIT))
        if (!force && !looksLikeText(visible)) return null
        val hasBom = visible.size >= 3 && visible[0] == 0xef.toByte() && visible[1] == 0xbb.toByte() && visible[2] == 0xbf.toByte()
        val charset = if (isUtf8(visible, whole = bytes.size <= LIMIT)) Charsets.UTF_8 else Charsets.ISO_8859_1
        val text = visible.toString(charset).removePrefix("\uFEFF")
        if (force) return Content(text.map { if (it.isISOControl() && it !in "\n\r\t") '·' else it }.joinToString(""), truncated = true)
        val windowsLines = "\r\n" in text
        return Content(if (windowsLines) text.replace("\r\n", "\n") else text, bytes.size > LIMIT, charset, hasBom, windowsLines)
    }

    fun write(original: Content, text: String, output: OutputStream) {
        val lines = if (original.windowsLines) text.replace("\n", "\r\n") else text
        // Um emoji não cabe na codificação antiga: nesse caso o arquivo passa para UTF-8, em vez de perder a letra.
        val charset = if (original.charset.newEncoder().canEncode(lines)) original.charset else Charsets.UTF_8
        if (original.hasBom) output.write(byteArrayOf(0xef.toByte(), 0xbb.toByte(), 0xbf.toByte()))
        output.write(lines.toByteArray(charset))
    }

    private fun looksLikeText(bytes: ByteArray): Boolean {
        val control = bytes.count { it in 0..8 || it in 14..26 || it in 28..31 }
        return bytes.none { it == 0.toByte() } && control * 50 <= bytes.size
    }

    /** Quando o arquivo foi cortado no limite, a última letra pode ter ficado pela metade. */
    private fun isUtf8(bytes: ByteArray, whole: Boolean): Boolean {
        val decoder = Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
        val output = java.nio.CharBuffer.allocate(bytes.size + 1)
        return !decoder.decode(ByteBuffer.wrap(bytes), output, whole).isError
    }
}
