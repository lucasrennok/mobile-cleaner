package com.lucasrennok.cleaner

enum class ExportKind(val mimeType: String, val defaultFileName: String) {
    HTML_REPORT("text/html", "mobile-cleaner-relatorio.html"),
    RAW_LOG("text/plain", "mobile-cleaner-logs.txt")
}
