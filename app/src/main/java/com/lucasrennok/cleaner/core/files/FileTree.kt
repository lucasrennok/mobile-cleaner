package com.lucasrennok.cleaner.core.files

import java.io.File
import java.io.IOException
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes

/** Percursos de pasta que nunca seguem links simbólicos e leem os atributos uma única vez por arquivo. */
object FileTree {
    fun sizeOf(target: File, isActive: () -> Boolean = { true }): Long {
        var total = 0L
        walkFiles(target, isActive) { _, attributes -> total += attributes.size() }
        return total
    }

    fun walkFiles(target: File, isActive: () -> Boolean = { true }, onFile: (Path, BasicFileAttributes) -> Unit) {
        Files.walkFileTree(target.toPath(), object : SimpleFileVisitor<Path>() {
            override fun preVisitDirectory(dir: Path, attrs: BasicFileAttributes) = next(isActive)
            override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                if (attrs.isRegularFile) onFile(file, attrs)
                return next(isActive)
            }
            override fun visitFileFailed(file: Path, exc: IOException) = next(isActive)
            override fun postVisitDirectory(dir: Path, exc: IOException?) = next(isActive)
        })
    }

    /** Apaga de baixo para cima. Um link simbólico é removido sem tocar no destino dele. */
    fun delete(target: File): Boolean {
        val path = target.toPath()
        if (!Files.exists(path, java.nio.file.LinkOption.NOFOLLOW_LINKS)) return false
        var ok = true
        fun remove(item: Path) {
            try {
                Files.delete(item)
            } catch (_: IOException) {
                ok = false
            }
        }
        Files.walkFileTree(path, object : SimpleFileVisitor<Path>() {
            override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                remove(file)
                return FileVisitResult.CONTINUE
            }
            override fun visitFileFailed(file: Path, exc: IOException): FileVisitResult {
                ok = false
                return FileVisitResult.CONTINUE
            }
            override fun postVisitDirectory(dir: Path, exc: IOException?): FileVisitResult {
                remove(dir)
                return FileVisitResult.CONTINUE
            }
        })
        return ok
    }

    /** Devolve um nome livre: "foto.jpg", "foto (1).jpg", "foto (2).jpg"... */
    fun freeName(directory: File, name: String): File {
        val direct = File(directory, name)
        if (!direct.exists()) return direct
        val dot = name.lastIndexOf('.').takeIf { it > 0 } ?: name.length
        val base = name.substring(0, dot)
        val extension = name.substring(dot)
        return generateSequence(1) { it + 1 }
            .map { File(directory, "$base ($it)$extension") }
            .first { !it.exists() }
    }

    private fun next(isActive: () -> Boolean) =
        if (isActive()) FileVisitResult.CONTINUE else FileVisitResult.TERMINATE
}
