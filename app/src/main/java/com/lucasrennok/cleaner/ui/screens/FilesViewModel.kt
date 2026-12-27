package com.lucasrennok.cleaner.ui.screens

import com.lucasrennok.cleaner.AppGraph
import com.lucasrennok.cleaner.core.apps.ApkReport
import com.lucasrennok.cleaner.core.files.ArchiveEntry
import com.lucasrennok.cleaner.core.files.CleanupPlan
import com.lucasrennok.cleaner.core.files.FileEntry
import com.lucasrennok.cleaner.core.files.FileKind
import com.lucasrennok.cleaner.core.files.FoundFile
import com.lucasrennok.cleaner.core.files.Hashes
import com.lucasrennok.cleaner.core.files.RemovalMode
import com.lucasrennok.cleaner.core.files.SortBy
import com.lucasrennok.cleaner.core.files.WrongPasswordException
import com.lucasrennok.cleaner.core.reports.count
import com.lucasrennok.cleaner.ui.BaseViewModel
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive

data class FilePlace(val label: String, val root: File)
data class PendingTransfer(val files: List<File>, val move: Boolean)

/** O que está aberto por cima da lista. */
sealed interface FilePanel {
    val file: File

    data class Details(override val file: File, val entry: FileEntry, val hashes: Map<String, String>? = null) : FilePanel
    data class Archive(override val file: File, val entries: List<ArchiveEntry>?, val needsPassword: Boolean = false, val wrongPassword: Boolean = false) : FilePanel
    data class Apk(override val file: File, val report: ApkReport?) : FilePanel
    data class Text(override val file: File, val content: String, val truncated: Boolean) : FilePanel
}

data class FilesState(
    val places: List<FilePlace> = emptyList(),
    val place: FilePlace? = null,
    val directory: File? = null,
    val entries: List<FileEntry> = emptyList(),
    val note: String? = null,
    val editable: Boolean = false,
    val loading: Boolean = false,
    val sortBy: SortBy = SortBy.NAME,
    val query: String? = null,
    val selected: Set<String> = emptySet(),
    val transfer: PendingTransfer? = null,
    val busy: String? = null,
    val panel: FilePanel? = null
) {
    val canGoUp: Boolean get() = query != null || (directory != null && place != null && directory.path != place.root.path)
}

class FilesViewModel(graph: AppGraph) : BaseViewModel(graph) {
    private val _state = MutableStateFlow(FilesState())
    val state = _state.asStateFlow()
    val settings = graph.settings.state

    private var listing: Job? = null
    private var operation: Job? = null

    init {
        val places = graph.guard.volumes.mapIndexed { index, root -> FilePlace(if (index == 0) "Interno" else "Cartão SD", root) } + FilePlace("Sistema", File("/"))
        _state.update { it.copy(places = places) }
        goTo(places.first())
    }

    fun goTo(place: FilePlace) {
        _state.update { it.copy(place = place, query = null) }
        open(place.root)
    }

    fun open(directory: File) {
        _state.update { it.copy(directory = directory, selected = emptySet(), query = null, entries = if (it.directory == directory) it.entries else emptyList()) }
        reload()
    }

    fun up() {
        val current = _state.value
        if (current.query != null) return open(current.directory ?: return)
        if (current.canGoUp) open(current.directory?.parentFile ?: return)
    }

    fun sort(by: SortBy) {
        _state.update { it.copy(sortBy = by) }
        reload()
    }

    fun toggleHidden() {
        graph.settings.update { it.copy(showHidden = !it.showHidden) }
        reload()
    }

    fun refresh() {
        if (_state.value.query == null && _state.value.busy == null) reload()
    }

    fun reload() {
        val directory = _state.value.directory ?: return
        listing?.cancel()
        listing = work("Não foi possível abrir a pasta.") {
            val job = this
            _state.update { it.copy(loading = true) }
            val listed = graph.browser.list(directory, _state.value.sortBy, graph.settings.current.showHidden)
            val editable = graph.browser.isEditable(directory)
            // Uma pasta lenta não pode aparecer por cima da que o usuário abriu depois.
            if (job.isActive) _state.update { it.copy(entries = listed.entries, note = listed.note, editable = editable, loading = false) }
        }
    }

    fun search(text: String?) {
        if (text == null) return open(_state.value.directory ?: return)
        _state.update { it.copy(query = text, selected = emptySet()) }
        listing?.cancel()
        if (text.trim().length < 2) {
            _state.update { it.copy(entries = emptyList(), note = "Digite pelo menos duas letras.", loading = false) }
            return
        }
        val root = _state.value.directory ?: return
        listing = work("A busca falhou.") {
            val job = this
            kotlinx.coroutines.delay(300)
            _state.update { it.copy(loading = true, note = null) }
            val found = graph.browser.search(root, text, LIMIT) { job.isActive }
            if (job.isActive) {
                val note = when {
                    found.isEmpty() -> "Nada encontrado nesta pasta."
                    found.size >= LIMIT -> "Mostrando os primeiros $LIMIT resultados."
                    else -> null
                }
                _state.update { it.copy(entries = found, note = note, loading = false) }
            }
        }
    }

    fun toggle(entry: FileEntry) = _state.update {
        val path = entry.file.path
        it.copy(selected = if (path in it.selected) it.selected - path else it.selected + path)
    }

    fun selectAll() = _state.update { it.copy(selected = it.entries.mapTo(HashSet()) { entry -> entry.file.path }) }
    fun clearSelection() = _state.update { it.copy(selected = emptySet()) }

    // Painéis

    fun tap(entry: FileEntry) {
        val file = entry.file
        when {
            entry.isDirectory -> open(file)
            entry.kind == FileKind.APK && file.extension.equals("apk", true) -> inspectApk(file)
            graph.archives.isSupported(entry.name) -> openArchive(file, null)
            else -> details(entry)
        }
    }

    fun details(entry: FileEntry) = _state.update { it.copy(panel = FilePanel.Details(entry.file, entry)) }

    fun closePanel() {
        operation?.takeIf { _state.value.busy == null }?.cancel()
        _state.update { it.copy(panel = null) }
    }

    private fun inspectApk(file: File) {
        _state.update { it.copy(panel = FilePanel.Apk(file, null)) }
        operation = work("Não foi possível analisar o APK.") {
            val report = graph.apks.inspect(file)
            if (report == null) {
                say("Este arquivo não é um APK válido.")
                updatePanel(file) { null }
            } else {
                updatePanel(file) { FilePanel.Apk(file, report) }
            }
        }
    }

    fun openArchive(file: File, password: String?) {
        _state.update { it.copy(panel = FilePanel.Archive(file, null)) }
        operation = work("Não foi possível abrir o arquivo compactado.", onEnd = {
            updatePanel(file) { panel -> if (panel is FilePanel.Archive && panel.entries == null && !panel.needsPassword) null else panel }
        }) {
            try {
                val entries = graph.archives.list(file, password?.toCharArray())
                updatePanel(file) { FilePanel.Archive(file, entries, needsPassword = entries.any { it.encrypted }) }
            } catch (_: WrongPasswordException) {
                updatePanel(file) { FilePanel.Archive(file, null, needsPassword = true, wrongPassword = password != null) }
            }
        }
    }

    fun extract(file: File, password: String?) {
        run("Extraindo ${file.name}", "A extração falhou.") {
            try {
                val folder = graph.archives.extract(file, file.parentFile!!, password?.takeIf { it.isNotEmpty() }?.toCharArray()) { isActive }
                _state.update { it.copy(panel = null) }
                say("Extraído em ${folder.name}.")
            } catch (_: WrongPasswordException) {
                updatePanel(file) { panel -> (panel as? FilePanel.Archive)?.copy(needsPassword = true, wrongPassword = true) }
            }
        }
    }

    fun computeHashes(panel: FilePanel.Details) {
        operation = work("Não foi possível calcular os códigos.") {
            val hashes = Hashes.all(panel.file, listOf("SHA-256", "SHA-1", "MD5")) { isActive }
            updatePanel(panel.file) { (it as? FilePanel.Details)?.copy(hashes = hashes) }
        }
    }

    fun watchIntegrity(file: File) = work("Não foi possível vigiar o arquivo.") {
        graph.integrity.watch(file)
        say("${file.name} entrou na lista da tela Integridade.")
    }

    fun readText(file: File) {
        operation = work("Não foi possível ler o arquivo.") {
            val bytes = file.inputStream().use { input ->
                // Arquivos de /proc dizem ter tamanho zero, então a leitura não confia no tamanho.
                val buffer = ByteArray(TEXT_LIMIT + 1)
                var total = 0
                while (total < buffer.size) {
                    val size = input.read(buffer, total, buffer.size - total)
                    if (size < 0) break
                    total += size
                }
                buffer.copyOf(total)
            }
            val visible = bytes.copyOf(minOf(bytes.size, TEXT_LIMIT))
            if (visible.any { it == 0.toByte() }) say("Este arquivo não é de texto.")
            else _state.update { it.copy(panel = FilePanel.Text(file, visible.decodeToString(), bytes.size > TEXT_LIMIT)) }
        }
    }

    // Mudanças

    fun createFolder(name: String) = run("Criando pasta", "Não foi possível criar a pasta.") { graph.browser.createFolder(current(), name) }

    fun rename(file: File, name: String) = run("Renomeando", "Não foi possível renomear.") {
        graph.browser.rename(file, name)
        _state.update { it.copy(panel = null, selected = emptySet()) }
    }

    fun startTransfer(move: Boolean) = _state.update { it.copy(transfer = PendingTransfer(it.selected.map(::File), move), selected = emptySet()) }
    fun cancelTransfer() = _state.update { it.copy(transfer = null) }

    fun paste() {
        val transfer = _state.value.transfer ?: return
        run(if (transfer.move) "Movendo" else "Copiando", "A cópia não terminou.") {
            val destination = current()
            transfer.files.forEach { graph.browser.transfer(it, destination, transfer.move) }
            _state.update { it.copy(transfer = null) }
            say(if (transfer.move) "Movido." else "Copiado.")
        }
    }

    fun compress(files: List<File>, password: String?) = run("Compactando", "Não foi possível criar o zip.") {
        val zip = graph.archives.compress(files, current(), files.singleOrNull()?.nameWithoutExtension ?: "arquivos", password?.takeIf { it.isNotEmpty() }?.toCharArray())
        _state.update { it.copy(selected = emptySet()) }
        say("Criado ${zip.name}.")
    }

    fun remove(files: List<File>, mode: RemovalMode) = run("Apagando", "Não foi possível apagar.") {
        val plan = CleanupPlan(files.map { FoundFile(it.path, it.length().takeIf { _ -> it.isFile } ?: 0, it.lastModified()) })
        val result = graph.cleanup.run(plan, mode)
        if (result.failures.isNotEmpty()) graph.errors.record("${count(result.failures.size, "item", "itens")} não puderam ser apagados.", result.failures.joinToString("\n"))
        _state.update { it.copy(panel = null, selected = emptySet()) }
        say(
            when {
                result.failures.isNotEmpty() -> "${result.deletedCount} apagados e ${result.failures.size} com erro. ${result.failures.first().substringAfterLast(": ")}."
                mode == RemovalMode.TRASH -> "${result.deletedCount} na lixeira."
                else -> "${result.deletedCount} apagados."
            }
        )
    }

    fun cancelOperation() = operation?.cancel()

    private fun run(label: String, failure: String, block: suspend CoroutineScope.() -> Unit) {
        if (_state.value.busy != null) return
        _state.update { it.copy(busy = label) }
        operation = work(failure, onEnd = {
            _state.update { it.copy(busy = null) }
            if (_state.value.query == null) reload() else search(_state.value.query)
        }, block = block)
    }

    private fun updatePanel(file: File, change: (FilePanel?) -> FilePanel?) = _state.update { state ->
        // Se o usuário já fechou ou abriu outro arquivo, o resultado antigo é descartado.
        if (state.panel?.file == file) state.copy(panel = change(state.panel)) else state
    }

    private fun current(): File = _state.value.directory ?: throw IOException("Nenhuma pasta aberta.")

    private companion object {
        const val LIMIT = 500
        const val TEXT_LIMIT = 256 * 1024
    }
}
