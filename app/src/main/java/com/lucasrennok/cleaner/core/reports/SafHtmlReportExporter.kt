package com.lucasrennok.cleaner.core.reports

import com.lucasrennok.cleaner.data.db.ErrorLogEntity
import com.lucasrennok.cleaner.data.db.NotificationEntity
import java.io.OutputStream
import java.util.Date

class SafHtmlReportExporter {
    fun export(errors: List<ErrorLogEntity>, notifications: List<NotificationEntity>, output: OutputStream) {
        output.bufferedWriter(Charsets.UTF_8).use { writer ->
            writer.write(
                """
                <!doctype html><html lang="pt-BR"><head><meta charset="utf-8"><title>Relatório Mobile Cleaner</title>
                <style>body{font-family:sans-serif;margin:20px;color:#111}pre{background:#f4f4f6;padding:10px;overflow-x:auto;font-size:12px}.card{border:1px solid #ddd;border-radius:8px;padding:12px;margin-bottom:12px}</style>
                </head><body><h1>Relatório de Auditoria</h1><h2>Erros (${errors.size})</h2>
                """.trimIndent()
            )
            errors.forEach { e ->
                writer.write("<div class=\"card\"><strong>${escapeHtml(Date(e.createdAt).toString())}</strong><p>${escapeHtml(e.ptMessage)}</p><pre>${escapeHtml(e.rawTrace)}</pre></div>")
            }
            writer.write("<h2>Alertas Vigia (${notifications.size})</h2>")
            notifications.forEach { n ->
                writer.write("<div class=\"card\"><strong>${escapeHtml(n.category)} • ${escapeHtml(n.targetRoute)}</strong><h3>${escapeHtml(n.title)}</h3><p>${escapeHtml(n.message)}</p></div>")
            }
            writer.write("</body></html>")
            writer.flush()
        }
    }

    private fun escapeHtml(raw: String): String = buildString(raw.length) {
        for (ch in raw) {
            when (ch) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                '\'' -> append("&#39;")
                else -> append(ch)
            }
        }
    }
}
