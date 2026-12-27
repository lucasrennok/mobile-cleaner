package com.lucasrennok.cleaner.core.files

import java.io.File
import java.io.RandomAccessFile
import java.security.MessageDigest

object Hashes {
    private const val BUFFER = 256 * 1024
    private const val SAMPLE = 64 * 1024

    fun sha256(file: File, isActive: () -> Boolean = { true }): String = all(file, listOf("SHA-256"), isActive).getValue("SHA-256")

    /** Calcula vários códigos lendo o arquivo uma vez só. */
    fun all(file: File, algorithms: List<String>, isActive: () -> Boolean = { true }): Map<String, String> {
        val digests = algorithms.associateWith { MessageDigest.getInstance(it) }
        file.inputStream().use { input ->
            val buffer = ByteArray(BUFFER)
            while (true) {
                if (!isActive()) throw InterruptedException("Cancelado")
                val read = input.read(buffer)
                if (read < 0) break
                digests.values.forEach { it.update(buffer, 0, read) }
            }
        }
        return digests.mapValues { it.value.digest().toHex() }
    }

    /** Começo e fim do arquivo: descarta quase todos os falsos duplicados sem ler tudo. */
    fun sample(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        RandomAccessFile(file, "r").use { access ->
            val block = ByteArray(SAMPLE)
            digest.update(block, 0, access.read(block).coerceAtLeast(0))
            if (access.length() > 2 * SAMPLE) {
                access.seek(access.length() - SAMPLE)
                digest.update(block, 0, access.read(block).coerceAtLeast(0))
            }
        }
        return digest.digest().toHex()
    }

    /** Compara com o código colado pelo usuário, ignorando espaços e maiúsculas. */
    fun matches(expected: String, computed: Map<String, String>): Boolean {
        val clean = expected.filterNot { it.isWhitespace() || it == ':' }.lowercase()
        return clean.isNotEmpty() && clean in computed.values
    }
}

fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }
