package com.lucasrennok.cleaner.core.files

import java.io.File
import java.io.IOException
import java.util.UUID
import org.json.JSONException
import org.json.JSONObject

data class TrashItem(
    val id: String,
    val name: String,
    val originalPath: String,
    val sizeBytes: Long,
    val deletedAt: Long,
    val content: File
)

/**
 * Lixeira do app. Fica no mesmo volume do arquivo, então mover é instantâneo e não gasta espaço extra.
 * O armazenamento é compartilhado com outros apps: nada do info.json é usado sem passar pelo [PathGuard].
 */
class TrashStore(private val guard: PathGuard, private val clock: () -> Long = System::currentTimeMillis) {

    @Throws(IOException::class)
    fun moveToTrash(target: File): TrashItem {
        if (!guard.canRemove(target)) throw IOException("Este item é protegido e não pode ser apagado.")
        if (!target.exists()) throw IOException("O arquivo não existe mais.")
        val source = target.canonicalFile
        val volume = guard.volumeOf(source) ?: throw IOException("Volume desconhecido.")
        val size = FileTree.sizeOf(source)
        val folder = File(trashDir(volume), UUID.randomUUID().toString())
        val content = File(File(folder, CONTENT_DIR), source.name)
        if (!content.parentFile!!.mkdirs()) throw IOException("Não foi possível criar a lixeira.")
        File(volume, "$APP_DIR/.nomedia").apply { if (!exists()) createNewFile() }
        val now = clock()
        // O info é gravado antes de mover: se o celular desligar no meio, nada fica sem origem conhecida.
        File(folder, INFO_FILE).writeText(
            JSONObject().put("path", source.path).put("size", size).put("deletedAt", now).toString()
        )
        if (!source.renameTo(content)) {
            FileTree.delete(folder)
            throw IOException("O Android não deixou mover ${source.name}.")
        }
        return TrashItem(folder.name, source.name, source.path, size, now, content)
    }

    fun list(): List<TrashItem> = guard.volumes
        .flatMap { trashDir(it).listFiles()?.toList().orEmpty() }
        .mapNotNull(::read)
        .sortedByDescending { it.deletedAt }

    /** Restaura sem nunca passar por cima de um arquivo que já exista. Devolve onde ficou. */
    @Throws(IOException::class)
    fun restore(id: String): File {
        val item = find(id) ?: throw IOException("Item não encontrado na lixeira.")
        val parent = File(item.originalPath).parentFile ?: throw IOException("Pasta de origem inválida.")
        if (!guard.canWriteInto(parent)) throw IOException("A pasta de origem não é permitida.")
        if (!parent.isDirectory && !parent.mkdirs()) throw IOException("Não foi possível recriar a pasta de origem.")
        val destination = FileTree.freeName(parent, item.name)
        if (!item.content.renameTo(destination)) throw IOException("O Android não deixou restaurar ${item.name}.")
        FileTree.delete(folderOf(item))
        return destination
    }

    fun purge(id: String): Boolean {
        val item = find(id) ?: return false
        return FileTree.delete(folderOf(item))
    }

    private fun find(id: String): TrashItem? = list().firstOrNull { it.id == id }

    private fun folderOf(item: TrashItem): File = item.content.parentFile!!.parentFile!!

    private fun read(folder: File): TrashItem? {
        if (!ID_PATTERN.matches(folder.name)) return null
        val content = File(folder, CONTENT_DIR).listFiles()?.singleOrNull() ?: return null
        val info = try {
            JSONObject(File(folder, INFO_FILE).readText())
        } catch (_: IOException) {
            return null
        } catch (_: JSONException) {
            return null
        }
        return TrashItem(
            id = folder.name,
            name = content.name,
            originalPath = info.optString("path"),
            sizeBytes = info.optLong("size").coerceAtLeast(0),
            deletedAt = info.optLong("deletedAt"),
            content = content
        )
    }

    private fun trashDir(volume: File) = File(volume, "$APP_DIR/lixeira")

    companion object {
        const val APP_DIR = ".MobileCleaner"
        private const val CONTENT_DIR = "item"
        private const val INFO_FILE = "info.json"
        private val ID_PATTERN = Regex("[0-9a-f-]{36}")
    }
}
