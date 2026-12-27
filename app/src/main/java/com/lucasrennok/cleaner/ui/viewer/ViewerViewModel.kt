package com.lucasrennok.cleaner.ui.viewer

import com.lucasrennok.cleaner.AppGraph
import com.lucasrennok.cleaner.core.apps.ApkReport
import com.lucasrennok.cleaner.core.docs.CellRef
import com.lucasrennok.cleaner.core.docs.DocBlock
import com.lucasrennok.cleaner.core.docs.SheetData
import com.lucasrennok.cleaner.core.docs.Spreadsheet
import com.lucasrennok.cleaner.core.docs.TextDocument
import com.lucasrennok.cleaner.core.files.ArchiveEntry
import com.lucasrennok.cleaner.core.files.ArchiveNode
import com.lucasrennok.cleaner.core.files.ArchiveTree
import com.lucasrennok.cleaner.core.files.CleanupPlan
import com.lucasrennok.cleaner.core.files.FileKind
import com.lucasrennok.cleaner.core.files.FileTree
import com.lucasrennok.cleaner.core.files.FoundFile
import com.lucasrennok.cleaner.core.files.Hashes
import com.lucasrennok.cleaner.core.files.RemovalMode
import com.lucasrennok.cleaner.core.files.TextFiles
import com.lucasrennok.cleaner.core.files.WrongPasswordException
import com.lucasrennok.cleaner.ui.BaseViewModel
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive

sealed interface ViewerContent {
    data object Loading : ViewerContent
    data object Image : ViewerContent
    data class Media(val hasVideo: Boolean) : ViewerContent
    data object Pdf : ViewerContent
    data class Text(val source: TextFiles.Content, val edited: String? = null) : ViewerContent {
        /** Texto cortado no meio não pode ser salvo por cima. Os muito longos deixariam a digitação travada. */
        val editable: Boolean get() = !source.truncated && source.text.length <= 200_000
    }
    data class Document(val blocks: List<DocBlock>, val edits: Map<Int, String> = emptyMap()) : ViewerContent
    data class Sheets(val sheets: List<SheetData>, val edits: Map<CellRef, String> = emptyMap()) : ViewerContent
    data class Problem(val message: String) : ViewerContent
    data class Archive(val entries: List<ArchiveEntry>, val folder: String = "") : ViewerContent
    data class Locked(val wrongPassword: Boolean) : ViewerContent
    data class Apk(val report: ApkReport) : ViewerContent
    data object Unknown : ViewerContent
}

/** Um arquivo aberto. Abrir um item de dentro de um zip empilha outra página por cima. */
data class ViewerPage(
    val file: File,
    val content: ViewerContent = ViewerContent.Loading,
    val canDelete: Boolean = false,
    /** Pasta onde "Extrair" grava. Null na lixeira e na área do sistema. */
    val extractTo: File? = null,
    /** Veio de dentro de um zip: é uma cópia temporária. */
    val fromArchive: Boolean = false,
    val password: String? = null,
    val hashes: Map<String, String>? = null,
    val editing: Boolean = false,
    /** Há mudanças que ainda não foram salvas em lugar nenhum. */
    val unsaved: Boolean = false,
    /** Como o arquivo estava ao abrir, para não passar por cima de uma mudança feita por outro app. */
    val opened: FoundFile? = null,
    val id: String = UUID.randomUUID().toString()
)

data class ViewerState(val pages: List<ViewerPage> = emptyList(), val busy: String? = null, val confirmLeave: Boolean = false) {
    val page: ViewerPage? get() = pages.lastOrNull()
}

class ViewerViewModel(graph: AppGraph) : BaseViewModel(graph) {
    private val _state = MutableStateFlow(ViewerState())
    val state = _state.asStateFlow()
    val settings = graph.settings.state
    private var loading: Job? = null
    private var operation: Job? = null

    fun open(file: File) {
        val parent = file.parentFile
        push(
            ViewerPage(
                file, canDelete = parent?.canWrite() == true && graph.guard.canRemove(file),
                extractTo = parent?.takeIf { graph.browser.isEditable(it) }
            )
        )
    }

    /** Dentro de um zip, volta uma pasta; depois volta ao arquivo anterior; no fim, fecha. */
    fun back() {
        if (_state.value.page?.unsaved == true) return _state.update { it.copy(confirmLeave = true) }
        val content = _state.value.page?.content
        if (content is ViewerContent.Archive && content.folder.isNotEmpty()) return goTo(ArchiveTree.parent(content.folder))
        if (_state.value.busy != null) operation?.cancel()
        loading?.cancel()
        _state.update { it.copy(pages = it.pages.dropLast(1), busy = null, confirmLeave = false) }
    }

    fun stay() = _state.update { it.copy(confirmLeave = false) }

    fun leaveWithoutSaving() {
        val page = _state.value.page ?: return
        change(page.id) { it.copy(unsaved = false) }
        back()
    }

    private fun push(page: ViewerPage) {
        _state.update { it.copy(pages = it.pages + page) }
        load(page, null)
    }

    private fun load(page: ViewerPage, password: String?) {
        loading?.cancel()
        val file = page.file
        loading = work("Não foi possível abrir o arquivo.", onEnd = {
            change(page.id) { if (it.content == ViewerContent.Loading) it.copy(content = ViewerContent.Unknown) else it }
        }) {
            val kind = FileKind.of(file.name)
            val opened = FoundFile.of(file)
            val content = when {
                kind == FileKind.IMAGE && !file.extension.equals("svg", true) -> ViewerContent.Image
                kind == FileKind.VIDEO || kind == FileKind.AUDIO -> ViewerContent.Media(kind == FileKind.VIDEO)
                file.extension.equals("pdf", true) -> ViewerContent.Pdf
                file.extension.equals("apk", true) -> graph.apks.inspect(file)?.let(ViewerContent::Apk) ?: ViewerContent.Unknown
                TextDocument.Format.of(file.name) != null -> office { ViewerContent.Document(TextDocument(file).read()) }
                Spreadsheet.supports(file.name) -> office { ViewerContent.Sheets(Spreadsheet(file).read()) }
                file.extension.lowercase() in OLD_OFFICE -> ViewerContent.Problem("O app não abre este formato. Use Abrir com e, no outro app, salve como docx, xlsx ou pptx.")
                graph.archives.isSupported(file.name) -> archive(file, password)
                else -> readText(file) ?: ViewerContent.Unknown
            }
            change(page.id) { it.copy(content = content, password = password, opened = opened) }
        }
    }

    private fun archive(file: File, password: String?): ViewerContent = try {
        val entries = graph.archives.list(file, password?.toCharArray())
        // O zip mostra os nomes sem senha, mas abrir um item precisa dela.
        if (password == null && entries.any { it.encrypted }) ViewerContent.Locked(false) else ViewerContent.Archive(entries)
    } catch (_: WrongPasswordException) {
        ViewerContent.Locked(password != null)
    }

    private fun office(read: () -> ViewerContent): ViewerContent = try {
        read()
    } catch (error: IOException) {
        ViewerContent.Problem(error.message ?: "O documento está corrompido.")
    }

    private fun readText(file: File): ViewerContent.Text? = TextFiles.read(file)?.let { ViewerContent.Text(it) }

    fun unlock(password: String) {
        val page = _state.value.page ?: return
        change(page.id) { it.copy(content = ViewerContent.Loading) }
        load(page, password)
    }

    fun showAsText() {
        val page = _state.value.page ?: return
        loading = work("Não foi possível ler o arquivo.") {
            val text = TextFiles.read(page.file, force = true)!!
            change(page.id) { it.copy(content = ViewerContent.Text(text)) }
        }
    }

    /** O APK também é um zip. */
    fun showApkContent() {
        val page = _state.value.page ?: return
        loading = work("Não foi possível abrir o conteúdo.") {
            val entries = graph.archives.list(page.file)
            change(page.id) { it.copy(content = ViewerContent.Archive(entries)) }
        }
    }

    fun failed() {
        val page = _state.value.page ?: return
        change(page.id) { it.copy(content = ViewerContent.Unknown) }
    }

    // Edição

    fun edit() = change(_state.value.page?.id) { it.copy(editing = true) }

    fun editText(text: String) = editContent { (it as? ViewerContent.Text)?.copy(edited = text) }

    fun editBlock(block: DocBlock, text: String) = editContent { content ->
        (content as? ViewerContent.Document)?.let { it.copy(edits = if (text == block.text) it.edits - block.id else it.edits + (block.id to text)) }
    }

    fun editCell(cell: CellRef, text: String) = editContent { content -> (content as? ViewerContent.Sheets)?.let { it.copy(edits = it.edits + (cell to text)) } }

    private fun editContent(update: (ViewerContent) -> ViewerContent?) =
        change(_state.value.page?.id) { page -> update(page.content)?.let { page.copy(content = it, unsaved = true) } ?: page }

    /** Grava por cima do original. */
    fun save() {
        val page = _state.value.page?.takeIf { it.canDelete } ?: return
        run("Salvando", "Não foi possível salvar.") {
            if (FoundFile.of(page.file) != page.opened) throw IOException("O arquivo mudou por fora do app. Use Salvar como para não perder nada.")
            graph.browser.overwrite(page.file) { write(page, it) }
            graph.filesChanged.tryEmit(emptySet())
            say("Salvo.")
            change(page.id) { it.copy(unsaved = false, editing = false, hashes = null, content = ViewerContent.Loading) }
            _state.value.pages.firstOrNull { it.id == page.id }?.let { load(it, null) }
        }
    }

    /** Grava em um arquivo novo, onde o usuário escolher. O original não muda. */
    fun saveAs(open: () -> OutputStream?) {
        val page = _state.value.page ?: return
        run("Salvando", "Não foi possível salvar.") {
            val output = open() ?: throw IOException("O destino não pôde ser aberto.")
            output.use { write(page, it) }
            graph.filesChanged.tryEmit(emptySet())
            say("Salvo como arquivo novo.")
            change(page.id) { it.copy(unsaved = false, editing = false) }
        }
    }

    private fun write(page: ViewerPage, output: OutputStream) {
        when (val content = page.content) {
            is ViewerContent.Text -> TextFiles.write(content.source, content.edited ?: content.source.text, output)
            is ViewerContent.Document -> TextDocument(page.file).write(content.edits, output)
            is ViewerContent.Sheets -> Spreadsheet(page.file).write(content.edits, output)
            else -> page.file.inputStream().use { it.copyTo(output) }
        }
    }

    // Dentro do compactado

    fun goTo(folder: String) {
        val page = _state.value.page ?: return
        change(page.id) { current -> (current.content as? ViewerContent.Archive)?.let { current.copy(content = it.copy(folder = folder)) } ?: current }
    }

    fun openEntry(node: ArchiveNode) {
        val page = _state.value.page ?: return
        val entry = node.entryName ?: return goTo(node.path)
        run("Abrindo ${node.name}", "Não foi possível abrir o item.") {
            discardOldPreviews()
            val folder = File(graph.previewFolder, UUID.randomUUID().toString())
            if (!folder.mkdirs()) throw IOException("Não há espaço para abrir o item.")
            val copy = File(folder, safeName(node.name))
            withPassword(page) { graph.archives.extractOne(page.file, entry, copy, page.password?.toCharArray()) { isActive } }
            if (_state.value.page?.id == page.id) push(ViewerPage(copy, extractTo = page.extractTo, fromArchive = true))
        }
    }

    fun extractAll() {
        val page = _state.value.page ?: return
        val destination = page.extractTo ?: return
        run("Extraindo ${page.file.name}", "A extração falhou.") {
            withPassword(page) {
                val folder = graph.archives.extract(page.file, destination, page.password?.toCharArray()) { isActive }
                graph.filesChanged.tryEmit(emptySet())
                say("Extraído em ${folder.name}.")
            }
        }
    }

    /** Guarda só este item ao lado do arquivo compactado. */
    fun saveEntry() {
        val page = _state.value.page ?: return
        val destination = page.extractTo?.takeIf { page.fromArchive } ?: return
        run("Extraindo ${page.file.name}", "Não foi possível extrair o item.") {
            val saved = graph.browser.transfer(page.file, destination, move = false)
            graph.filesChanged.tryEmit(emptySet())
            say("Extraído como ${saved.name}.")
        }
    }

    private inline fun withPassword(page: ViewerPage, block: () -> Unit) = try {
        block()
    } catch (_: WrongPasswordException) {
        change(page.id) { it.copy(content = ViewerContent.Locked(true)) }
    }

    /** Uma cópia recente pode estar sendo lida pelo app que recebeu o compartilhamento. */
    private fun discardOldPreviews() {
        val limit = System.currentTimeMillis() - TimeUnit.HOURS.toMillis(1)
        val open = _state.value.pages.mapNotNullTo(HashSet()) { it.file.parentFile }
        graph.previewFolder.listFiles().orEmpty().filter { it.lastModified() < limit && it !in open }.forEach { FileTree.delete(it) }
    }

    private fun safeName(name: String) = name.map { if (it in "/\\:*?\"<>|" || it.isISOControl()) '_' else it }.joinToString("").takeLast(120).ifBlank { "item" }

    // Ações

    fun computeHashes() {
        val page = _state.value.page ?: return
        operation = work("Não foi possível calcular os códigos.") {
            val hashes = Hashes.all(page.file, listOf("SHA-256", "SHA-1", "MD5")) { isActive }
            change(page.id) { it.copy(hashes = hashes) }
        }
    }

    fun watchIntegrity() {
        val file = _state.value.page?.file ?: return
        work("Não foi possível vigiar o arquivo.") {
            graph.integrity.watch(file)
            say("${file.name} entrou na lista da tela Integridade.")
        }
    }

    fun delete(mode: RemovalMode) {
        val page = _state.value.page?.takeIf { it.canDelete } ?: return
        run("Apagando", "Não foi possível apagar.") {
            val result = graph.cleanup.run(CleanupPlan(listOf(FoundFile.of(page.file))), mode)
            result.failures.firstOrNull()?.let { throw IOException("Não foi possível apagar: ${it.substringAfterLast(": ")}.") }
            _state.update { state -> state.copy(pages = state.pages.filter { it.id != page.id }) }
            graph.filesChanged.tryEmit(setOf(page.file.path))
            say(if (mode == RemovalMode.TRASH) "Na lixeira." else "Apagado.")
        }
    }

    fun shareFailed() = say("Nenhum app aceitou este arquivo.")

    fun cancelOperation() = operation?.cancel()

    private fun run(label: String, failure: String, block: suspend CoroutineScope.() -> Unit) {
        if (_state.value.busy != null) return
        _state.update { it.copy(busy = label) }
        operation = work(failure, onEnd = { _state.update { it.copy(busy = null) } }, block = block)
    }

    private fun change(id: String?, update: (ViewerPage) -> ViewerPage) =
        _state.update { state -> state.copy(pages = state.pages.map { if (it.id == id) update(it) else it }) }

    private companion object {
        val OLD_OFFICE = setOf("doc", "xls", "ppt", "rtf", "ods", "pages", "numbers", "key")
    }
}
