package com.lucasrennok.cleaner.core.docs

import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.math.BigDecimal
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.time.temporal.ChronoUnit
import org.w3c.dom.Element

data class CellRef(val sheet: Int, val row: Int, val column: Int)

/** [text] é o que aparece; [input] é o que vai para a edição, como a fórmula. */
data class SheetCell(val text: String, val input: String = text, val locked: Boolean = false)

data class SheetData(val name: String, val rows: Int, val columns: Int, val cells: Map<Int, Map<Int, SheetCell>>) {
    fun cell(row: Int, column: Int): SheetCell? = cells[row]?.get(column)
}

/** Lê e edita células de planilhas xlsx. Fórmulas são recalculadas pelo Excel ou LibreOffice ao abrir. */
class Spreadsheet(private val file: File) {

    fun read(): List<SheetData> = OfficePackage(file).use { office ->
        val strings = sharedStrings(office)
        val styles = numberStyles(office)
        val epoch = epoch(office)
        sheets(office).map { (name, part) ->
            val rows = HashMap<Int, HashMap<Int, SheetCell>>()
            var lastRow = 0
            var lastColumn = 0
            for (cell in cells(office.part(part).documentElement)) {
                val (row, column) = position(cell.attribute("r") ?: continue) ?: continue
                val shown = show(cell, strings, styles, epoch) ?: continue
                rows.getOrPut(row) { HashMap() }[column] = shown
                lastRow = maxOf(lastRow, row)
                lastColumn = maxOf(lastColumn, column)
            }
            SheetData(name, lastRow + 1, minOf(lastColumn + 1, MAX_COLUMNS), rows)
        }
    }

    fun write(edits: Map<CellRef, String>, output: OutputStream) = OfficePackage(file).use { office ->
        val sheets = sheets(office)
        val styles = numberStyles(office)
        val epoch = epoch(office)
        val changed = HashSet<String>()
        edits.entries.groupBy { it.key.sheet }.forEach { (index, group) ->
            val part = sheets[index].second
            val root = office.part(part).documentElement
            val data = root.child("sheetData") ?: throw IOException("A planilha está corrompida.")
            group.forEach { (ref, text) -> put(cellFor(data, ref.row, ref.column), text, styles, epoch) }
            // O tamanho usado pode ter crescido; sem a dica, o programa calcula sozinho.
            root.child("dimension")?.let(root::removeChild)
            changed += part
        }
        if (changed.isNotEmpty()) {
            val workbook = office.part(WORKBOOK).documentElement
            val calculation = workbook.child("calcPr") ?: newElementLike(workbook, "calcPr").also { new ->
                // A ordem dos elementos é obrigatória: calcPr vem depois de definedNames e sheets.
                (workbook.child("definedNames") ?: workbook.child("externalReferences") ?: workbook.child("sheets"))!!.insertAfter(new)
            }
            calculation.setAttribute("fullCalcOnLoad", "1")
            changed += WORKBOOK
        }
        office.write(changed, output)
    }

    private fun epoch(office: OfficePackage): LocalDate =
        if (office.part(WORKBOOK).documentElement.child("workbookPr")?.attribute("date1904") in setOf("1", "true")) EPOCH_1904 else EPOCH_1900

    private fun sheets(office: OfficePackage): List<Pair<String, String>> {
        val relations = office.relations(WORKBOOK)
        val sheets = office.part(WORKBOOK).documentElement.child("sheets")?.elements().orEmpty().mapNotNull { sheet ->
            val id = (0 until sheet.attributes.length).map { sheet.attributes.item(it) }.firstOrNull { ':' in it.nodeName && it.local == "id" }?.nodeValue
            // Folhas de gráfico também aparecem na lista, mas não têm células.
            relations[id]?.takeIf { "/worksheets/" in it }?.let { (sheet.attribute("name") ?: "Planilha") to it }
        }.toList()
        if (sheets.isEmpty()) throw IOException("O arquivo não tem planilhas.")
        return sheets
    }

    private fun cells(root: Element): Sequence<Element> =
        root.child("sheetData")?.elements().orEmpty().filter { it.local == "row" }.flatMap { row -> row.elements().filter { it.local == "c" } }

    private fun sharedStrings(office: OfficePackage): List<String> {
        if (!office.has(STRINGS)) return emptyList()
        return office.part(STRINGS).documentElement.elements().filter { it.local == "si" }.map(::plainText).toList()
    }

    /** Junta os pedaços formatados, sem a pronúncia (rPh) que o japonês traz. */
    private fun plainText(element: Element): String = element.descend(skip = { it.local == "rPh" }).filter { it.local == "t" }.joinToString("") { it.textContent }

    private enum class NumberStyle { PLAIN, DATE, PERCENT }

    private fun numberStyles(office: OfficePackage): List<NumberStyle> {
        if (!office.has(STYLES)) return emptyList()
        val root = office.part(STYLES).documentElement
        val custom = root.child("numFmts")?.elements().orEmpty().associate { it.attribute("numFmtId") to it.attribute("formatCode").orEmpty() }
        return root.child("cellXfs")?.elements().orEmpty().map { style ->
            val id = style.attribute("numFmtId")
            // Trechos entre aspas e colchetes são texto fixo e cores, não o formato.
            val code = custom[id].orEmpty().replace(Regex("\"[^\"]*\"|\\[[^]]*]|\\\\."), "").lowercase()
            when {
                id?.toIntOrNull() in 14..17 || id == "22" || code.contains('y') || code.contains("d") && code.contains("m") -> NumberStyle.DATE
                id == "9" || id == "10" || code.contains('%') -> NumberStyle.PERCENT
                else -> NumberStyle.PLAIN
            }
        }.toList()
    }

    private fun show(cell: Element, strings: List<String>, styles: List<NumberStyle>, epoch: LocalDate): SheetCell? {
        val value = cell.child("v")?.textContent.orEmpty()
        val text = when (cell.attribute("t")) {
            "s" -> strings.getOrNull(value.toIntOrNull() ?: -1).orEmpty()
            "inlineStr" -> cell.child("is")?.let(::plainText).orEmpty()
            "str", "e", "d" -> value
            "b" -> if (value == "1") "VERDADEIRO" else "FALSO"
            else -> number(value, styles.getOrNull(cell.attribute("s")?.toIntOrNull() ?: 0) ?: NumberStyle.PLAIN, epoch)
        }
        val formula = cell.child("f")
        return when {
            formula == null -> if (text.isEmpty()) null else SheetCell(text)
            // Fórmulas em grupo dependem umas das outras: mudar uma só estragaria as demais.
            formula.attribute("t") in setOf("shared", "array", "dataTable") -> SheetCell(text, locked = true)
            else -> SheetCell(text, "=" + formula.textContent)
        }
    }

    private fun number(value: String, style: NumberStyle, epoch: LocalDate): String {
        val number = value.toBigDecimalOrNull() ?: return value
        return when (style) {
            NumberStyle.DATE -> if (number.toLong() in 1..2_958_465) DATE.format(epoch.plusDays(number.toLong())) else plain(number)
            NumberStyle.PERCENT -> plain(number.multiply(BigDecimal(100))) + "%"
            NumberStyle.PLAIN -> plain(number)
        }
    }

    /** 0,1 + 0,2 chega como 0.30000000000000004; o Excel mostra 15 algarismos. */
    private fun plain(number: BigDecimal): String {
        val rounded = number.round(java.math.MathContext(15)).stripTrailingZeros()
        return (if (rounded.scale() < 0) rounded.setScale(0) else rounded).toPlainString().replace('.', ',')
    }

    private fun put(cell: Element, text: String, styles: List<NumberStyle>, epoch: LocalDate) {
        while (cell.firstChild != null) cell.removeChild(cell.firstChild)
        cell.removeAttribute("t")
        val style = styles.getOrNull(cell.attribute("s")?.toIntOrNull() ?: 0) ?: NumberStyle.PLAIN
        val number = toNumber(text.trim(), style, epoch)
        when {
            text.isEmpty() -> Unit
            text.startsWith("=") && text.length > 1 -> cell.appendChild(newElementLike(cell, "f").apply { textContent = text.drop(1) })
            number != null -> cell.appendChild(newElementLike(cell, "v").apply { textContent = number })
            else -> {
                cell.setAttribute("t", "inlineStr")
                val holder = newElementLike(cell, "is")
                holder.appendChild(newElementLike(cell, "t").apply {
                    textContent = text
                    setAttribute("xml:space", "preserve")
                })
                cell.appendChild(holder)
            }
        }
    }

    private fun toNumber(text: String, style: NumberStyle, epoch: LocalDate): String? {
        if (style == NumberStyle.DATE) {
            try {
                return ChronoUnit.DAYS.between(epoch, LocalDate.parse(text, DATE)).toString()
            } catch (_: DateTimeParseException) {
                // Não é data: segue como número ou texto.
            }
        }
        val percent = style == NumberStyle.PERCENT && text.endsWith("%")
        val typed = if (percent) text.dropLast(1).trim() else text
        // Em português, 1.234 é mil duzentos e trinta e quatro.
        val clean = if (THOUSANDS.matches(typed)) typed.replace(".", "") else typed
        // CPF, telefone e CEP com zero na frente, ou longos demais, são texto: como número perderiam algarismos.
        if (!NUMBER.matches(clean) || clean.count { it.isDigit() } > 15) return null
        val number = BigDecimal(clean.replace(',', '.'))
        return (if (percent) number.movePointLeft(2) else number).toPlainString()
    }

    /** Linhas e colunas precisam ficar em ordem dentro do XML. */
    private fun cellFor(data: Element, row: Int, column: Int): Element {
        val rowNumber = row + 1
        val line = data.elements().firstOrNull { it.local == "row" && it.attribute("r")?.toIntOrNull() == rowNumber } ?: newElementLike(data, "row").also { new ->
            new.setAttribute("r", "$rowNumber")
            data.insertBefore(new, data.elements().firstOrNull { (it.attribute("r")?.toIntOrNull() ?: 0) > rowNumber })
        }
        return line.elements().firstOrNull { it.local == "c" && it.attribute("r")?.let(::position)?.second == column } ?: newElementLike(data, "c").also { new ->
            new.setAttribute("r", columnName(column) + rowNumber)
            line.insertBefore(new, line.elements().firstOrNull { (it.attribute("r")?.let(::position)?.second ?: -1) > column })
        }
    }

    companion object {
        private const val WORKBOOK = "xl/workbook.xml"
        private const val STRINGS = "xl/sharedStrings.xml"
        private const val STYLES = "xl/styles.xml"
        private const val MAX_COLUMNS = 200
        private val NUMBER = Regex("-?(0|[1-9]\\d*)([.,]\\d+)?")
        private val THOUSANDS = Regex("-?[1-9]\\d{0,2}(\\.\\d{3})+(,\\d+)?")
        private val DATE = DateTimeFormatter.ofPattern("dd/MM/yyyy")

        /** O Excel conta 1900 como bissexto por engano; começar em 30/12/1899 compensa. */
        private val EPOCH_1900 = LocalDate.of(1899, 12, 30)
        private val EPOCH_1904 = LocalDate.of(1904, 1, 1)

        fun supports(name: String): Boolean = name.substringAfterLast('.', "").lowercase() in setOf("xlsx", "xlsm")

        fun columnName(column: Int): String {
            var rest = column + 1
            val name = StringBuilder()
            while (rest > 0) {
                name.insert(0, 'A' + (rest - 1) % 26)
                rest = (rest - 1) / 26
            }
            return name.toString()
        }

        /** "B3" vira linha 2 e coluna 1. */
        fun position(reference: String): Pair<Int, Int>? {
            val letters = reference.takeWhile { it in 'A'..'Z' }
            val row = reference.drop(letters.length).toIntOrNull() ?: return null
            if (letters.isEmpty() || letters.length > 3 || row < 1) return null
            return row - 1 to letters.fold(0) { total, letter -> total * 26 + (letter - 'A' + 1) } - 1
        }
    }
}
