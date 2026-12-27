package com.lucasrennok.cleaner.core.reports

import com.lucasrennok.cleaner.core.files.StorageReport
import com.lucasrennok.cleaner.core.security.Finding
import com.lucasrennok.cleaner.data.db.ErrorLogEntity
import com.lucasrennok.cleaner.data.db.NotificationEntity
import java.io.OutputStream
import java.io.Writer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class ReportContent(
    val createdAt: Long,
    val storage: StorageReport? = null,
    val findings: List<Finding>? = null,
    val errors: List<ErrorLogEntity> = emptyList(),
    val notifications: List<NotificationEntity> = emptyList()
)

/** Relatórios em HTML e em texto. O cofre nunca entra aqui. */
object ReportWriter {
    fun writeHtml(content: ReportContent, output: OutputStream) = output.bufferedWriter().use { writer ->
        writer.write(
            """<!doctype html><html lang="pt-BR"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width">""" +
                """<meta http-equiv="Content-Security-Policy" content="default-src 'none'; style-src 'unsafe-inline'"><title>Relatório do Mobile Cleaner</title>""" +
                "<style>body{font-family:sans-serif;max-width:900px;margin:24px auto;padding:0 16px;color:#17211f}h2{margin-top:32px}" +
                "table{border-collapse:collapse;width:100%}td,th{text-align:left;padding:6px;border-bottom:1px solid #d9e0de;overflow-wrap:anywhere}" +
                ".card{border:1px solid #d9e0de;border-radius:8px;padding:12px;margin:8px 0}pre{white-space:pre-wrap;overflow-wrap:anywhere;font-size:12px}</style></head><body>"
        )
        writer.write("<h1>Relatório do Mobile Cleaner</h1><p>${html(date(content.createdAt))}</p>")
        content.findings?.let { findings ->
            writer.write("<h2>Segurança</h2>")
            findings.forEach {
                writer.write("<div class=\"card\"><strong>${html(it.severity.label)}: ${html(it.title)}</strong><p>${html(it.explanation)}</p>")
                it.tip?.let { tip -> writer.write("<p>${html(tip)}</p>") }
                writer.write("</div>")
            }
        }
        content.storage?.let { storage ->
            writer.write("<h2>Armazenamento</h2><p>${storage.totalFiles} arquivos, ${size(storage.totalBytes)}</p>")
            table(writer, "Tipo", storage.bytesByKind.map { it.key.label to it.value })
            table(writer, "Pasta", storage.bytesByFolder)
            table(writer, "Maiores arquivos", storage.largest.take(30).map { it.path to it.sizeBytes })
        }
        writer.write("<h2>Alertas (${content.notifications.size})</h2>")
        content.notifications.forEach {
            writer.write("<div class=\"card\"><strong>${html(date(it.createdAt))} · ${html(it.title)}</strong><p>${html(it.message)}</p></div>")
        }
        writer.write("<h2>Erros (${content.errors.size})</h2>")
        content.errors.forEach {
            writer.write("<div class=\"card\"><strong>${html(date(it.createdAt))} · ${html(it.ptMessage)}</strong><pre>${html(it.rawTrace)}</pre></div>")
        }
        writer.write("</body></html>")
    }

    fun writeText(content: ReportContent, output: OutputStream) = output.bufferedWriter().use { writer ->
        writer.appendLine("Mobile Cleaner, ${date(content.createdAt)}")
        content.findings?.forEach { writer.appendLine("[${it.severity.label}] ${it.title}: ${it.explanation}") }
        content.storage?.let { storage ->
            writer.appendLine("${storage.totalFiles} arquivos, ${size(storage.totalBytes)}")
            storage.largest.take(30).forEach { writer.appendLine("${size(it.sizeBytes)}  ${it.path}") }
        }
        content.notifications.forEach { writer.appendLine("[${date(it.createdAt)}] ALERTA ${it.title}: ${it.message}") }
        content.errors.forEach {
            writer.appendLine("[${date(it.createdAt)}] ERRO ${it.ptMessage}")
            writer.appendLine(it.rawTrace)
        }
    }

    private fun table(writer: Writer, title: String, rows: List<Pair<String, Long>>) {
        writer.write("<table><tr><th>${html(title)}</th><th>Tamanho</th></tr>")
        rows.forEach { (name, bytes) -> writer.write("<tr><td>${html(name)}</td><td>${size(bytes)}</td></tr>") }
        writer.write("</table>")
    }

    private fun date(millis: Long): String = SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.ROOT).format(Date(millis))

    private fun html(raw: String): String = buildString(raw.length) {
        for (char in raw) when (char) {
            '&' -> append("&amp;")
            '<' -> append("&lt;")
            '>' -> append("&gt;")
            '"' -> append("&quot;")
            '\'' -> append("&#39;")
            else -> append(char)
        }
    }
}

/** "1 item", "3 itens". */
fun count(amount: Int, one: String, many: String): String = "$amount ${if (amount == 1) one else many}"

private val UNITS = listOf("B", "KB", "MB", "GB", "TB")

fun size(bytes: Long): String {
    var value = bytes.toDouble()
    var unit = 0
    while (value >= 1024 && unit < UNITS.lastIndex) {
        value /= 1024
        unit++
    }
    val decimals = if (unit == 0 || value >= 100) 0 else 1
    return String.format(Locale.forLanguageTag("pt-BR"), "%.${decimals}f %s", value, UNITS[unit])
}
