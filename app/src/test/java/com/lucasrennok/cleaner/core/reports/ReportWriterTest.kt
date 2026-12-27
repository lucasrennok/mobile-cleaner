package com.lucasrennok.cleaner.core.reports

import com.lucasrennok.cleaner.data.db.ErrorLogEntity
import com.lucasrennok.cleaner.data.db.NotificationEntity
import java.io.ByteArrayOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReportWriterTest {
    @Test fun `o relatorio neutraliza html vindo de nomes de arquivo`() {
        val hostile = "<script>alert('x')</script>\"&"
        val content = ReportContent(0, errors = listOf(ErrorLogEntity(1, hostile, hostile, 0)), notifications = listOf(NotificationEntity(1, "V", hostile, hostile, "x", 0)))
        val html = ByteArrayOutputStream().also { ReportWriter.writeHtml(content, it) }.toString("UTF-8")
        assertFalse(html.contains("<script"))
        assertTrue(html.contains("&lt;script&gt;alert(&#39;x&#39;)"))
        val text = ByteArrayOutputStream().also { ReportWriter.writeText(content, it) }.toString("UTF-8")
        assertTrue(text.contains("ALERTA") && text.contains("ERRO"))
    }

    @Test fun `tamanhos em portugues`() {
        assertEquals("0 B", size(0))
        assertEquals("1,5 KB", size(1536))
        assertEquals("120 MB", size(120L * 1024 * 1024))
        assertEquals("2,0 GB", size(2L * 1024 * 1024 * 1024))
    }
}
