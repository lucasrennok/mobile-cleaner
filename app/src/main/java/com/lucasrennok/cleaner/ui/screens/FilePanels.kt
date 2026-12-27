package com.lucasrennok.cleaner.ui.screens

import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import com.lucasrennok.cleaner.R
import com.lucasrennok.cleaner.core.apps.RiskLevel
import com.lucasrennok.cleaner.core.files.FileEntry
import com.lucasrennok.cleaner.core.files.Hashes
import com.lucasrennok.cleaner.core.files.RemovalMode
import com.lucasrennok.cleaner.core.reports.count
import com.lucasrennok.cleaner.core.reports.size
import com.lucasrennok.cleaner.ui.components.ActionIcon
import com.lucasrennok.cleaner.ui.components.ConfirmDialog
import com.lucasrennok.cleaner.ui.components.Hint
import com.lucasrennok.cleaner.ui.components.ItemRow
import com.lucasrennok.cleaner.ui.components.PrimaryButton
import com.lucasrennok.cleaner.ui.components.SecondaryButton
import com.lucasrennok.cleaner.ui.components.Working
import com.lucasrennok.cleaner.ui.components.dateTime
import com.lucasrennok.cleaner.ui.copyText
import com.lucasrennok.cleaner.ui.openFile
import com.lucasrennok.cleaner.ui.shareFiles
import com.lucasrennok.cleaner.ui.tryStart
import java.io.File

/** Confirmação de tudo que apaga: mostra os primeiros itens e deixa escolher como. */
@Composable
fun RemovalDialog(paths: List<String>, initial: RemovalMode, bytes: Long? = null, onDismiss: () -> Unit, onConfirm: (RemovalMode) -> Unit) {
    var mode by remember { mutableStateOf(initial) }
    ConfirmDialog("Apagar ${count(paths.size, "item", "itens")}?", if (mode == RemovalMode.TRASH) "Mover para a lixeira" else "Apagar de vez", onDismiss, { onConfirm(mode) }) {
        if (bytes != null) Text(size(bytes))
        paths.take(5).forEach { Text(it.substringAfterLast('/'), style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.MiddleEllipsis) }
        if (paths.size > 5) Hint("e mais ${paths.size - 5}")
        RemovalMode.entries.forEach { option ->
            Row(
                Modifier.fillMaxWidth().selectable(mode == option, role = Role.RadioButton) { mode = option }.padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                RadioButton(mode == option, null, Modifier.padding(end = 10.dp))
                Text(option.label)
            }
        }
        Hint(
            when (mode) {
                RemovalMode.TRASH -> "Dá para restaurar. O espaço só é liberado ao esvaziar a lixeira."
                RemovalMode.DELETE -> "Não dá para desfazer."
                RemovalMode.SHRED -> "Não dá para desfazer. Demora mais, e em memória de celular dificulta a recuperação sem garantir que ela seja impossível."
            }
        )
    }
}

@Composable
fun SecretField(value: String, onChange: (String) -> Unit, label: String, modifier: Modifier = Modifier, error: String? = null) {
    var visible by remember { mutableStateOf(false) }
    OutlinedTextField(
        value, onChange, modifier.fillMaxWidth(), label = { Text(label) }, singleLine = true, isError = error != null,
        supportingText = error?.let { { Text(it) } },
        visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Password),
        trailingIcon = { ActionIcon(if (visible) R.drawable.ic_visibility_off else R.drawable.ic_visibility, if (visible) "Esconder" else "Mostrar") { visible = !visible } }
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FilePanelSheet(panel: FilePanel, state: FilesState, viewModel: FilesViewModel, onRemove: (File) -> Unit) {
    ModalBottomSheet(viewModel::closePanel, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(panel.file.name, style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.MiddleEllipsis)
            when (panel) {
                is FilePanel.Details -> DetailsPanel(panel, state, viewModel, onRemove)
                is FilePanel.Archive -> ArchivePanel(panel, state, viewModel, onRemove)
                is FilePanel.Apk -> ApkPanel(panel, state, viewModel, onRemove)
                is FilePanel.Text -> TextPanel(panel)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DetailsPanel(panel: FilePanel.Details, state: FilesState, viewModel: FilesViewModel, onRemove: (File) -> Unit) {
    val context = LocalContext.current
    var renaming by remember { mutableStateOf(false) }
    var expected by remember { mutableStateOf("") }
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Hint("${size(panel.entry.sizeBytes)}  ·  ${dateTime(panel.entry.modifiedAt)}\n${panel.file.parent}")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (state.place?.root?.path != "/") {
                PrimaryButton("Abrir") { if (!context.openFile(panel.file)) viewModel.readText(panel.file) }
                SecondaryButton("Compartilhar", icon = R.drawable.ic_share) { context.shareFiles(listOf(panel.file)) }
            }
            SecondaryButton("Ver como texto", icon = R.drawable.ic_document) { viewModel.readText(panel.file) }
            if (state.editable) {
                SecondaryButton("Renomear", icon = R.drawable.ic_edit) { renaming = true }
                SecondaryButton("Apagar", icon = R.drawable.ic_trash) { onRemove(panel.file) }
            }
            SecondaryButton("Vigiar mudanças", icon = R.drawable.ic_fingerprint) { viewModel.watchIntegrity(panel.file) }
            if (panel.hashes == null) SecondaryButton("Conferir download", icon = R.drawable.ic_verified) { viewModel.computeHashes(panel) }
        }
        panel.hashes?.let { hashes ->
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
    if (renaming) TextDialog("Renomear", "Nome", "Renomear", initial = panel.file.name, onDismiss = { renaming = false }) { renaming = false; viewModel.rename(panel.file, it) }
}

@Composable
fun CopyRow(name: String, value: String) {
    val context = LocalContext.current
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(name, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(value, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
        }
        ActionIcon(R.drawable.ic_copy, "Copiar $name") { context.copyText(name, value) }
    }
}

@Composable
private fun ArchivePanel(panel: FilePanel.Archive, state: FilesState, viewModel: FilesViewModel, onRemove: (File) -> Unit) {
    var password by remember { mutableStateOf("") }
    if (panel.needsPassword) SecretField(password, { password = it }, "Senha do arquivo", error = if (panel.wrongPassword) "Senha incorreta." else null)
    if (panel.entries == null) {
        if (panel.needsPassword) PrimaryButton("Abrir", enabled = password.isNotEmpty()) { viewModel.openArchive(panel.file, password) } else Working("Lendo o conteúdo")
    } else {
        val files = panel.entries.filter { !it.isDirectory }
        Hint("${count(files.size, "arquivo", "arquivos")}, ${size(files.sumOf { it.sizeBytes.coerceAtLeast(0) })} ao extrair")
        LazyColumn(Modifier.heightIn(max = 320.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            items(panel.entries) { entry ->
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(entry.name, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.StartEllipsis)
                    if (!entry.isDirectory && entry.sizeBytes >= 0) Text(size(entry.sizeBytes), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        if (state.busy != null) {
            Working(state.busy, onCancel = { viewModel.cancelOperation() })
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PrimaryButton("Extrair aqui", icon = R.drawable.ic_archive, enabled = state.editable && (!panel.needsPassword || password.isNotEmpty())) { viewModel.extract(panel.file, password) }
                MoreAndTrash(panel.file, state, viewModel, onRemove)
            }
        }
    }
}

@Composable
private fun MoreAndTrash(file: File, state: FilesState, viewModel: FilesViewModel, onRemove: (File) -> Unit) {
    ActionIcon(R.drawable.ic_info, "Detalhes") { viewModel.details(FileEntry(file, false, file.length(), file.lastModified())) }
    if (state.editable) ActionIcon(R.drawable.ic_trash, "Apagar") { onRemove(file) }
}

@Composable
fun riskColor(level: RiskLevel) = when (level) {
    RiskLevel.HIGH -> MaterialTheme.colorScheme.error
    RiskLevel.MEDIUM -> MaterialTheme.colorScheme.tertiary
    RiskLevel.LOW -> MaterialTheme.colorScheme.primary
}

@Composable
private fun ApkPanel(panel: FilePanel.Apk, state: FilesState, viewModel: FilesViewModel, onRemove: (File) -> Unit) {
    val context = LocalContext.current
    val report = panel.report
    if (report == null) {
        Working("Analisando o instalador")
    } else {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            ItemRow(
                "Risco: ${report.risk.level.label}", icon = if (report.risk.level == RiskLevel.LOW) R.drawable.ic_ok else R.drawable.ic_warning, iconTint = riskColor(report.risk.level),
                detail = "${report.label}, versão ${report.version}, ${size(report.sizeBytes)}"
            )
            Hint(report.packageName + (report.installedVersion?.let { "\nInstalada agora: $it" } ?: "\nAinda não está instalado"))
            report.risk.reasons.forEach { Text("•  $it", style = MaterialTheme.typography.bodyMedium) }
            Hint("São sinais, não um antivírus. Na dúvida, consulte o código no VirusTotal: só o código é enviado, nunca o arquivo.")
            CopyRow("SHA-256 do arquivo", report.sha256)
            report.signers.firstOrNull()?.let { CopyRow("Assinatura do autor", it) }
            SecondaryButton("Consultar no VirusTotal", icon = R.drawable.ic_search) { context.tryStart(Intent(Intent.ACTION_VIEW, report.virusTotalUrl.toUri())) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (state.place?.root?.path != "/") PrimaryButton("Instalar") { context.openFile(panel.file) }
                SecondaryButton("Conteúdo", icon = R.drawable.ic_archive) { viewModel.openArchive(panel.file, null) }
                MoreAndTrash(panel.file, state, viewModel, onRemove)
            }
        }
    }
}

@Composable
private fun TextPanel(panel: FilePanel.Text) {
    if (panel.truncated) Hint("Mostrando só o começo do arquivo.")
    val lines = remember(panel.content) { panel.content.lines() }
    SelectionContainer {
        LazyColumn(Modifier.fillMaxWidth()) {
            items(lines) { Text(it, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace) }
        }
    }
}
