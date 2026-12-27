package com.lucasrennok.cleaner.ui.viewer

import android.graphics.Bitmap
import android.graphics.ImageDecoder
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.lucasrennok.cleaner.core.docs.BlockStyle
import com.lucasrennok.cleaner.core.docs.CellRef
import com.lucasrennok.cleaner.core.docs.DocBlock
import com.lucasrennok.cleaner.core.docs.SheetCell
import com.lucasrennok.cleaner.core.docs.Spreadsheet
import com.lucasrennok.cleaner.core.docs.TextDocument
import com.lucasrennok.cleaner.core.media.Previews
import com.lucasrennok.cleaner.ui.components.ConfirmDialog
import com.lucasrennok.cleaner.ui.components.Hint
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun TextEditor(content: ViewerContent.Text, onChange: (String) -> Unit) {
    // O campo guarda o próprio texto: esperar a volta pelo estado faria o cursor pular em quem digita rápido.
    var text by remember { mutableStateOf(content.edited ?: content.source.text) }
    val color = MaterialTheme.colorScheme.onBackground
    BasicTextField(
        text, { text = it; onChange(it) }, Modifier.fillMaxSize().padding(16.dp).semantics { contentDescription = "Texto do arquivo" },
        textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace, color = color), cursorBrush = SolidColor(MaterialTheme.colorScheme.primary)
    )
}

@Composable
private fun BlockStyle.textStyle(): TextStyle = when (this) {
    BlockStyle.TITLE -> MaterialTheme.typography.headlineSmall
    BlockStyle.HEADING -> MaterialTheme.typography.titleLarge
    BlockStyle.SECTION -> MaterialTheme.typography.labelLarge.copy(color = MaterialTheme.colorScheme.primary)
    else -> MaterialTheme.typography.bodyLarge
}

/** Mostra o texto e as imagens na ordem, sem imitar a página. O que não aparece aqui continua no arquivo. */
@Composable
fun DocumentView(page: ViewerPage, content: ViewerContent.Document, viewModel: ViewerViewModel) {
    val shown = remember(content.blocks, page.editing) {
        content.blocks.filter { page.editing || it.text.isNotBlank() || it.image != null || it.style == BlockStyle.SECTION }
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item(key = "hint") {
            Hint(if (page.editing) "Toque em um parágrafo para mudar. A formatação, as tabelas e as imagens continuam como estão." else "Leitura simples: o texto e as imagens, sem o desenho da página.")
        }
        if (shown.isEmpty()) item(key = "empty") { Hint("O documento não tem texto.") }
        items(shown, key = { it.id }) { block ->
            when {
                block.image != null -> DocumentImage(page.file, block.image)
                page.editing && block.editable -> BlockEditor(block, content.edits[block.id] ?: block.text) { viewModel.editBlock(block, it) }
                else -> SelectionContainer { BlockText(block, content.edits[block.id] ?: block.text) }
            }
        }
    }
}

@Composable
private fun BlockText(block: DocBlock, text: String) {
    val cell = if (block.style == BlockStyle.CELL) Modifier.fillMaxWidth().border(1.dp, MaterialTheme.colorScheme.outlineVariant).padding(8.dp) else Modifier
    Text((if (block.style == BlockStyle.BULLET) "•  " else "") + text, cell, style = block.style.textStyle())
}

@Composable
private fun BlockEditor(block: DocBlock, initial: String, onChange: (String) -> Unit) {
    var text by remember(block.id) { mutableStateOf(initial) }
    BasicTextField(
        text, { text = it; onChange(it) },
        Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainer, MaterialTheme.shapes.small).padding(10.dp).semantics { contentDescription = "Parágrafo" },
        textStyle = block.style.textStyle().copy(color = MaterialTheme.colorScheme.onSurface), cursorBrush = SolidColor(MaterialTheme.colorScheme.primary)
    )
}

@Composable
private fun DocumentImage(file: File, name: String) {
    val image by produceState<Bitmap?>(null, file, name) {
        value = withContext(Dispatchers.IO) {
            try {
                Previews.decodeImage(ImageDecoder.createSource(ByteBuffer.wrap(TextDocument(file).image(name))), 1200)
            } catch (_: IOException) {
                null // Desenhos do Windows (EMF, WMF) não abrem no Android.
            }
        }
    }
    image?.let { Image(it.asImageBitmap(), "Imagem do documento", Modifier.fillMaxWidth().heightIn(max = 480.dp), contentScale = ContentScale.Fit) }
}

private val CELL_WIDTH = 120.dp
private val NUMBER_WIDTH = 48.dp

@Composable
fun SheetsView(page: ViewerPage, content: ViewerContent.Sheets, viewModel: ViewerViewModel) {
    var index by rememberSaveable { mutableIntStateOf(0) }
    var opened by remember { mutableStateOf<CellRef?>(null) }
    val sheet = content.sheets[index.coerceIn(content.sheets.indices)]
    // Na edição sobra espaço para criar linhas e colunas.
    val rows = sheet.rows + if (page.editing) 20 else 0
    val columns = sheet.columns + if (page.editing) 3 else 0
    val scroll = rememberScrollState()

    Column(Modifier.fillMaxSize()) {
        if (content.sheets.size > 1) {
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                content.sheets.forEachIndexed { position, item -> FilterChip(position == index, { index = position }, { Text(item.name) }) }
            }
        }
        Row(Modifier.background(MaterialTheme.colorScheme.surfaceContainerHigh)) {
            Box(Modifier.width(NUMBER_WIDTH))
            Row(Modifier.horizontalScroll(scroll)) {
                repeat(columns) { Text(Spreadsheet.columnName(it), Modifier.width(CELL_WIDTH).padding(8.dp), style = MaterialTheme.typography.labelMedium) }
            }
        }
        LazyColumn(Modifier.fillMaxSize()) {
            items(rows) { row ->
                Row(Modifier.heightIn(min = 40.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("${row + 1}", Modifier.width(NUMBER_WIDTH).padding(8.dp), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(Modifier.horizontalScroll(scroll)) {
                        repeat(columns) { column ->
                            val ref = CellRef(index, row, column)
                            val text = content.edits[ref] ?: sheet.cell(row, column)?.text.orEmpty()
                            Text(
                                text, Modifier.width(CELL_WIDTH).border(0.5.dp, MaterialTheme.colorScheme.outlineVariant)
                                    .clickable(onClickLabel = if (page.editing) "Editar" else "Ver") { opened = ref }.padding(8.dp),
                                style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                color = if (ref in content.edits) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onBackground
                            )
                        }
                    }
                }
            }
        }
    }
    opened?.let { ref ->
        val cell = sheet.cell(ref.row, ref.column) ?: SheetCell("")
        CellDialog(ref, cell, content.edits[ref] ?: cell.input, page.editing && !cell.locked, onDismiss = { opened = null }) { opened = null; viewModel.editCell(ref, it) }
    }
}

@Composable
private fun CellDialog(ref: CellRef, cell: SheetCell, initial: String, editable: Boolean, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var text by remember(ref) { mutableStateOf(initial) }
    ConfirmDialog(Spreadsheet.columnName(ref.column) + (ref.row + 1), if (editable) "Mudar" else "Fechar", onDismiss, { if (editable) onSave(text) else onDismiss() }, danger = false) {
        if (editable) {
            OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth(), label = { Text("Conteúdo") })
            if (text.startsWith("=")) Hint("Fórmulas usam os nomes em inglês, como SUM. O resultado é calculado quando o Excel ou o LibreOffice abrir o arquivo.")
        } else {
            SelectionContainer { Text(cell.text.ifEmpty { "Vazia" }) }
            if (cell.input.startsWith("=")) Hint(cell.input)
            if (cell.locked) Hint("Faz parte de uma fórmula em grupo, que só pode ser mudada no Excel ou LibreOffice.")
        }
    }
}
