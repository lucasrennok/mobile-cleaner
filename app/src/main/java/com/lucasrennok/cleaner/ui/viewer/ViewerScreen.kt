package com.lucasrennok.cleaner.ui.viewer

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.lucasrennok.cleaner.R
import com.lucasrennok.cleaner.core.apps.ApkReport
import com.lucasrennok.cleaner.core.apps.RiskLevel
import com.lucasrennok.cleaner.core.files.ArchiveTree
import com.lucasrennok.cleaner.core.files.FileKind
import com.lucasrennok.cleaner.core.files.Hashes
import com.lucasrennok.cleaner.core.reports.count
import com.lucasrennok.cleaner.core.reports.size
import com.lucasrennok.cleaner.ui.appViewModel
import com.lucasrennok.cleaner.ui.components.ActionIcon
import com.lucasrennok.cleaner.ui.components.AppIcon
import com.lucasrennok.cleaner.ui.components.ConfirmDialog
import com.lucasrennok.cleaner.ui.components.EmptyState
import com.lucasrennok.cleaner.ui.components.Hint
import com.lucasrennok.cleaner.ui.components.ItemRow
import com.lucasrennok.cleaner.ui.components.PrimaryButton
import com.lucasrennok.cleaner.ui.components.SecondaryButton
import com.lucasrennok.cleaner.ui.components.Working
import com.lucasrennok.cleaner.ui.components.dateTime
import com.lucasrennok.cleaner.ui.components.iconOf
import com.lucasrennok.cleaner.ui.mimeOf
import com.lucasrennok.cleaner.ui.openFile
import com.lucasrennok.cleaner.ui.openWith
import com.lucasrennok.cleaner.ui.screens.CopyRow
import com.lucasrennok.cleaner.ui.screens.RemovalDialog
import com.lucasrennok.cleaner.ui.screens.SecretField
import com.lucasrennok.cleaner.ui.screens.riskColor
import com.lucasrennok.cleaner.ui.shareFiles
import com.lucasrennok.cleaner.ui.tryStart

/** O mesmo visualizador para todas as telas. Fica por cima delas, que continuam onde estavam. */
@Composable
fun viewerViewModel(): ViewerViewModel = appViewModel { ViewerViewModel(it) }

@Composable
fun ViewerHost(viewModel: ViewerViewModel) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val page = state.page
    if (page != null) {
        BackHandler(onBack = viewModel::back)
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            key(page.id) { ViewerPageView(page, state.busy, state.confirmLeave, viewModel) }
        }
    }
}

@Composable
private fun ViewerPageView(page: ViewerPage, busy: String?, confirmLeave: Boolean, viewModel: ViewerViewModel) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    var removing by remember { mutableStateOf(false) }
    var details by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize().safeDrawingPadding().imePadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            ActionIcon(R.drawable.ic_back, "Voltar", onClick = viewModel::back)
            Column(Modifier.weight(1f)) {
                Text((if (page.unsaved) "• " else "") + page.file.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                Text(subtitle(page), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.StartEllipsis)
            }
            ActionIcon(R.drawable.ic_info, "Detalhes") { details = true }
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when (val content = page.content) {
                ViewerContent.Loading -> Column(Modifier.padding(16.dp)) { Working("Abrindo") }
                ViewerContent.Image -> ImageView(page.file, viewModel::failed)
                is ViewerContent.Media -> MediaPlayerView(page.file, content.hasVideo, viewModel::failed)
                ViewerContent.Pdf -> PdfView(page.file, viewModel::failed)
                is ViewerContent.Text -> if (page.editing) TextEditor(content, viewModel::editText) else TextView(content)
                is ViewerContent.Document -> DocumentView(page, content, viewModel)
                is ViewerContent.Sheets -> SheetsView(page, content, viewModel)
                is ViewerContent.Problem -> EmptyState(R.drawable.ic_document, "Não deu para abrir", content.message)
                is ViewerContent.Archive -> ArchiveView(content, viewModel)
                is ViewerContent.Locked -> LockedView(content, viewModel)
                is ViewerContent.Apk -> ApkView(page, content.report, viewModel)
                ViewerContent.Unknown -> UnknownView(page, viewModel)
            }
        }
        if (busy != null) Column(Modifier.padding(horizontal = 16.dp)) { Working(busy, onCancel = { viewModel.cancelOperation() }) }
        if (page.editing || page.unsaved) EditBar(page, busy == null, viewModel) else ActionBar(page, busy == null, viewModel, onRemove = { removing = true })
    }
    if (confirmLeave) {
        ConfirmDialog("Sair sem salvar?", "Descartar mudanças", viewModel::stay, viewModel::leaveWithoutSaving) { Text("O que você mudou em ${page.file.name} ainda não foi salvo.") }
    }

    if (details) DetailsSheet(page, viewModel, onDismiss = { details = false })
    if (removing) RemovalDialog(listOf(page.file.path), settings.removalMode, onDismiss = { removing = false }) { removing = false; viewModel.delete(it) }
}

private fun subtitle(page: ViewerPage): String {
    val content = page.content
    return when {
        content is ViewerContent.Archive && content.folder.isNotEmpty() -> content.folder
        page.fromArchive -> "${size(page.file.length())}, dentro do arquivo compactado"
        else -> size(page.file.length())
    }
}

@Composable
private fun ActionBar(page: ViewerPage, enabled: Boolean, viewModel: ViewerViewModel, onRemove: () -> Unit) {
    val context = LocalContext.current
    Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainer).padding(vertical = 4.dp)) {
        if (page.isEditable) BarAction(R.drawable.ic_edit, "Editar", enabled, onClick = viewModel::edit)
        BarAction(R.drawable.ic_share, "Enviar", enabled) { if (!context.shareFiles(listOf(page.file))) viewModel.shareFailed() }
        BarAction(R.drawable.ic_open, "Abrir com", enabled) { if (!context.openWith(page.file)) viewModel.shareFailed() }
        if (page.extractTo != null) {
            if (page.content is ViewerContent.Archive) BarAction(R.drawable.ic_archive, "Extrair tudo", enabled, onClick = viewModel::extractAll)
            else if (page.fromArchive) BarAction(R.drawable.ic_archive, "Extrair", enabled, onClick = viewModel::saveEntry)
        }
        if (page.canDelete) BarAction(R.drawable.ic_trash, "Apagar", enabled, onClick = onRemove)
    }
}

private val ViewerPage.isEditable: Boolean
    get() = when (val content = content) {
        is ViewerContent.Text -> content.editable
        is ViewerContent.Document, is ViewerContent.Sheets -> true
        else -> false
    }

@Composable
private fun EditBar(page: ViewerPage, enabled: Boolean, viewModel: ViewerViewModel) {
    val context = LocalContext.current
    val create = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(mimeOf(page.file))) { uri ->
        if (uri != null) viewModel.saveAs { context.contentResolver.openOutputStream(uri, "wt") }
    }
    Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainer).padding(vertical = 4.dp)) {
        if (page.canDelete) BarAction(R.drawable.ic_check, "Salvar", enabled && page.unsaved, onClick = viewModel::save)
        BarAction(R.drawable.ic_copy, "Salvar como", enabled) { create.launch(copyName(page.file.name)) }
        BarAction(R.drawable.ic_close, "Fechar", enabled, onClick = viewModel::back)
    }
}

private fun copyName(name: String): String {
    val dot = name.lastIndexOf('.').takeIf { it > 0 } ?: name.length
    return name.substring(0, dot) + " (editado)" + name.substring(dot)
}

@Composable
private fun RowScope.BarAction(icon: Int, label: String, enabled: Boolean, onClick: () -> Unit) {
    val color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outline
    Column(
        Modifier.weight(1f).clickable(enabled, role = Role.Button, onClick = onClick).padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        AppIcon(icon, tint = color)
        Text(label, style = MaterialTheme.typography.labelMedium, color = color, maxLines = 1, textAlign = TextAlign.Center)
    }
}

@Composable
private fun TextView(content: ViewerContent.Text) {
    val lines = remember(content) { (content.edited ?: content.source.text).lines() }
    SelectionContainer {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp)) {
            if (content.source.truncated) item { Hint("Mostrando só o começo do arquivo.", Modifier.padding(bottom = 8.dp)) }
            items(lines) { Text(it, style = MaterialTheme.typography.bodyMedium, fontFamily = FontFamily.Monospace) }
        }
    }
}

@Composable
private fun ArchiveView(content: ViewerContent.Archive, viewModel: ViewerViewModel) {
    val nodes = remember(content) { ArchiveTree.children(content.entries, content.folder) }
    val files = remember(content.entries) { content.entries.filter { !it.isDirectory } }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp)) {
        if (content.folder.isEmpty()) {
            item(key = "summary") { Hint("${count(files.size, "arquivo", "arquivos")}, ${size(files.sumOf { it.sizeBytes.coerceAtLeast(0) })} ao extrair. Toque para ver sem extrair.") }
        } else {
            item(key = "up") { ItemRow("Voltar uma pasta", icon = R.drawable.ic_up, onClick = { viewModel.goTo(ArchiveTree.parent(content.folder)) }) }
        }
        items(nodes) { node ->
            ItemRow(
                node.name, detail = if (node.sizeBytes >= 0) size(node.sizeBytes) else null,
                icon = if (node.isDirectory) R.drawable.ic_folder else iconOf(FileKind.of(node.name)),
                iconTint = if (node.isDirectory) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                onClick = { viewModel.openEntry(node) }
            )
        }
    }
}

@Composable
private fun LockedView(content: ViewerContent.Locked, viewModel: ViewerViewModel) {
    var password by remember { mutableStateOf("") }
    Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text("Este arquivo tem senha", style = MaterialTheme.typography.titleLarge)
        SecretField(password, { password = it }, "Senha do arquivo", error = if (content.wrongPassword) "Senha incorreta." else null)
        PrimaryButton("Abrir", icon = R.drawable.ic_key, enabled = password.isNotEmpty()) { viewModel.unlock(password) }
    }
}

@Composable
private fun UnknownView(page: ViewerPage, viewModel: ViewerViewModel) {
    EmptyState(iconOf(FileKind.of(page.file.name)), "Sem visualização", "O app não sabe mostrar este tipo de arquivo, ou ele está corrompido. Tente em outro app.") {
        SecondaryButton("Ver como texto", icon = R.drawable.ic_text, onClick = viewModel::showAsText)
    }
}

@Composable
private fun ApkView(page: ViewerPage, report: ApkReport, viewModel: ViewerViewModel) {
    val context = LocalContext.current
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        ItemRow(
            "Risco: ${report.risk.level.label}", icon = if (report.risk.level == RiskLevel.LOW) R.drawable.ic_ok else R.drawable.ic_warning, iconTint = riskColor(report.risk.level),
            detail = "${report.label}, versão ${report.version}"
        )
        Hint(report.packageName + (report.installedVersion?.let { "\nInstalada agora: $it" } ?: "\nAinda não está instalado"))
        report.risk.reasons.forEach { Text("•  $it", style = MaterialTheme.typography.bodyMedium) }
        Hint("São sinais, não um antivírus. Na dúvida, consulte o código no VirusTotal: só o código é enviado, nunca o arquivo.")
        CopyRow("SHA-256 do arquivo", report.sha256)
        report.signers.firstOrNull()?.let { CopyRow("Assinatura do autor", it) }
        PrimaryButton("Instalar", icon = R.drawable.ic_apk) { if (!context.openFile(page.file)) viewModel.shareFailed() }
        SecondaryButton("Consultar no VirusTotal", icon = R.drawable.ic_search) { context.tryStart(Intent(Intent.ACTION_VIEW, report.virusTotalUrl.toUri())) }
        SecondaryButton("Ver os arquivos de dentro", icon = R.drawable.ic_archive, onClick = viewModel::showApkContent)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DetailsSheet(page: ViewerPage, viewModel: ViewerViewModel, onDismiss: () -> Unit) {
    var expected by remember { mutableStateOf("") }
    ModalBottomSheet(onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(page.file.name, style = MaterialTheme.typography.titleLarge)
            Hint("${size(page.file.length())}  ·  ${dateTime(page.file.lastModified())}" + if (page.fromArchive) "" else "\n${page.file.parent}")
            if (!page.fromArchive) SecondaryButton("Avisar se mudar", icon = R.drawable.ic_fingerprint) { viewModel.watchIntegrity() }
            val hashes = page.hashes
            if (hashes == null) {
                SecondaryButton("Conferir com o código do site", icon = R.drawable.ic_verified) { viewModel.computeHashes() }
            } else {
                OutlinedTextField(expected, { expected = it }, Modifier.fillMaxWidth(), label = { Text("Cole o código do site para comparar") }, singleLine = true)
                if (expected.isNotBlank()) {
                    val same = Hashes.matches(expected, hashes)
                    Text(
                        if (same) "Igual: o arquivo é o mesmo que o site publicou." else "Diferente: o arquivo está corrompido, foi alterado ou o código é de outra versão.",
                        color = if (same) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
                    )
                }
                hashes.forEach { (name, value) -> CopyRow(name, value) }
            }
        }
    }
}
