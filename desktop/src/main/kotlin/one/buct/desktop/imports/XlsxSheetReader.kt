package com.buct.course.importer

import org.w3c.dom.Element
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.charset.Charset
import java.util.Calendar
import java.util.TimeZone
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilderFactory
import javax.xml.XMLConstants
import javax.xml.stream.XMLInputFactory
import javax.xml.stream.XMLStreamConstants
import kotlin.math.roundToLong

data class ParsedSheetTable(
    val name: String,
    val rows: List<List<String>>,
    val hyperlinks: Map<Pair<Int, Int>, String> = emptyMap(),
    val date1904: Boolean = false
)

/**
 * 纯 Kotlin 零第三方依赖表格读取器：
 * - 支持 `.xlsx`（多 Sheet、共享字符串、inlineStr、合并单元格 `<mergeCells>` 展开、`<hyperlink>` 提取）
 * - 支持 `.csv`（UTF-8 BOM / UTF-8 / GBK 自动识别，兼容多行引号单元格）
 */
object XlsxSheetReader {
    // Adapted from app/.../importer/XlsxSheetReader.kt (BUCT One, GPL-3.0).
    // These are desktop task-table limits, not limits imposed by the Excel file format.
    const val FILE_BYTES = 4 * 1024 * 1024
    private const val ENTRY_BYTES = 2 * 1024 * 1024
    private const val TOTAL_BYTES = 12 * 1024 * 1024
    private const val MAX_ROWS = 3000
    private const val MAX_COLS = 64
    private const val MAX_CELLS = 60_000
    private const val CELL_CHARS = 4096
    private class Budget(var matrix: Long = MAX_CELLS.toLong(), var merge: Long = 30_000,
                         var nodes: Int = 160_000, var chars: Long = 3_000_000)
    private fun limit(ok: Boolean) = require(ok) { "表格结构或数据量超出桌面任务导入上限" }

    private val cellRefRegex = Regex("^([A-Za-z]+)(\\d+)$")

    fun readBytes(bytes: ByteArray, fileName: String): List<ParsedSheetTable> {
        limit(bytes.size <= FILE_BYTES)
        val lower = fileName.lowercase()
        return when {
            lower.endsWith(".tsv") -> listOf(ParsedSheetTable(fileName.substringBeforeLast('.'),parseDelimitedRows(decodeCsvText(bytes),'\t')))
            lower.endsWith(".csv") -> listOf(readCsv(bytes, fileName.substringBeforeLast('.')))
            lower.endsWith(".xlsx") -> readXlsx(bytes)
            else -> throw IllegalArgumentException("请选择 .xlsx、.csv 或 .tsv 表格")
        }
    }

    fun readXlsx(bytes: ByteArray): List<ParsedSheetTable> {
        limit(bytes.size <= FILE_BYTES)
        var count = 0
        var total = 0L
        val budget = Budget()
        val entries = LinkedHashMap<String, ByteArray>()
        val names = hashSetOf<String>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { zis ->
            val chunk = ByteArray(8192)
            while (true) {
                val entry = zis.nextEntry ?: break
                val name = entry.name
                limit(++count <= 256 && name.length <= 256 && entry.size <= ENTRY_BYTES)
                require(!name.startsWith('/') && '\\' !in name && ".." !in name.split('/') && names.add(name)) { "表格压缩成员路径无效" }
                val keep = !entry.isDirectory && name.startsWith("xl/") && (name.endsWith(".xml") || name.endsWith(".rels"))
                val out = if (keep) ByteArrayOutputStream() else null
                var size = 0L
                while (true) {
                    val n = zis.read(chunk)
                    if (n < 0) break
                    size += n; total += n
                    limit(size <= ENTRY_BYTES && total <= TOTAL_BYTES)
                    out?.write(chunk,0,n)
                }
                if (out != null) entries[name] = out.toByteArray()
                zis.closeEntry()
            }
        }

        val sharedStrings = entries["xl/sharedStrings.xml"]?.let { parseSharedStrings(it,budget) }.orEmpty()
        val workbookBytes = entries["xl/workbook.xml"]
            ?: throw IllegalArgumentException("无效的 .xlsx 文件：缺少 xl/workbook.xml")
        val workbookRels = entries["xl/_rels/workbook.xml.rels"]?.let { parseRelationships(it,budget) }.orEmpty()

        val wbDoc = parseXml(workbookBytes,budget)
        val date1904 = wbDoc.getElementsByTagName("workbookPr").item(0)?.attributes?.getNamedItem("date1904")?.nodeValue in setOf("1","true")
        val sheetNodes = wbDoc.getElementsByTagName("sheet")
        limit(sheetNodes.length in 1..16)
        val usedSheets = hashSetOf<String>()
        val result = mutableListOf<ParsedSheetTable>()

        for (i in 0 until sheetNodes.length) {
            val el = sheetNodes.item(i) as? Element ?: continue
            val sheetName = el.getAttribute("name").ifBlank { "Sheet${i + 1}" }
            val relId = el.getAttribute("r:id").ifBlank {
                el.getAttributeNS("http://schemas.openxmlformats.org/officeDocument/2006/relationships", "id")
            }
            val rawTarget = workbookRels[relId] ?: "worksheets/sheet${i + 1}.xml"
            val normalizedTarget = rawTarget.removePrefix("/").let {
                if (it.startsWith("xl/")) it else "xl/$it"
            }
            require(usedSheets.add(normalizedTarget) && normalizedTarget.startsWith("xl/worksheets/") && ".." !in normalizedTarget.split('/')) { "工作表引用无效" }
            val sheetBytes = entries[normalizedTarget] ?: throw IllegalArgumentException("缺少工作表内容")
            val sheetFileName = normalizedTarget.substringAfterLast('/')
            val relsPath = "xl/worksheets/_rels/$sheetFileName.rels"
            val sheetRels = entries[relsPath]?.let { parseRelationships(it,budget) }.orEmpty()
            result += parseWorksheet(sheetName, sheetBytes, sharedStrings, sheetRels,budget).copy(date1904=date1904)
        }
        return result
    }

    fun readCsv(bytes: ByteArray, sheetName: String = "Sheet1"): ParsedSheetTable {
        limit(bytes.size <= FILE_BYTES)
        val text = decodeCsvText(bytes)
        val delimiter = detectDelimiter(text)
        val rows = parseDelimitedRows(text, delimiter)
        return ParsedSheetTable(name = sheetName.ifBlank { "Sheet1" }, rows = rows)
    }

    fun parseExcelSerialToMillis(serial: Double, timeZone: TimeZone = TimeZone.getDefault()): Long? {
        if (!serial.isFinite() || serial < 20000.0 || serial > 100000.0) return null
        val wholeDays = serial.toInt()
        val fraction = serial - wholeDays
        val millisOfDay = (fraction * 86_400_000.0).roundToLong()

        val cal = Calendar.getInstance(timeZone).apply {
            clear()
            // Excel 1900 纪元含虚构的 1900-02-29，1899-12-30 加天数即可对齐 1900-03-01 之后的所有日期
            set(1899, Calendar.DECEMBER, 30, 0, 0, 0)
            set(Calendar.MILLISECOND, 0)
            add(Calendar.DAY_OF_YEAR, wholeDays)
            add(Calendar.MILLISECOND, millisOfDay.toInt())
        }
        return cal.timeInMillis
    }

    private fun parseXml(bytes: ByteArray, budget: Budget): org.w3c.dom.Document {
        // Bound element/attribute counts and depth before allocating a DOM.
        val stream = XMLInputFactory.newDefaultFactory().apply {
            setProperty(XMLInputFactory.SUPPORT_DTD,false)
            setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES,false)
            setProperty(XMLConstants.ACCESS_EXTERNAL_DTD,"")
        }.createXMLStreamReader(ByteArrayInputStream(bytes))
        var depth = 0
        var partNodes = 0
        try {
            while (stream.hasNext()) when (stream.next()) {
                XMLStreamConstants.START_ELEMENT -> {
                    limit(++depth <= 48 && ++partNodes <= 36000 && --budget.nodes >= 0 && stream.attributeCount <= 40)
                    for (i in 0 until stream.attributeCount) limit(stream.getAttributeValue(i).length <= CELL_CHARS)
                }
                XMLStreamConstants.END_ELEMENT -> depth--
                XMLStreamConstants.DTD, XMLStreamConstants.ENTITY_REFERENCE -> throw IllegalArgumentException("导入表格不支持 DTD 或实体引用")
            }
        } finally { stream.close() }
        return DocumentBuilderFactory.newDefaultInstance().apply {
            isNamespaceAware = true
            isXIncludeAware = false
            isExpandEntityReferences = false
            setFeature(XMLConstants.FEATURE_SECURE_PROCESSING,true)
            setFeature("http://apache.org/xml/features/disallow-doctype-decl",true)
            setFeature("http://xml.org/sax/features/external-general-entities",false)
            setFeature("http://xml.org/sax/features/external-parameter-entities",false)
            setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD,"")
            setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA,"")
        }.newDocumentBuilder().parse(ByteArrayInputStream(bytes))
    }

    private fun parseSharedStrings(bytes: ByteArray, budget: Budget): List<String> {
        val doc = parseXml(bytes,budget)
        val sis = doc.getElementsByTagName("si")
        val list = ArrayList<String>(sis.length)
        for (i in 0 until sis.length) {
            val si = sis.item(i) as? Element ?: continue
            val ts = si.getElementsByTagName("t")
            val sb = StringBuilder()
            for (j in 0 until ts.length) {
                val part = ts.item(j)?.textContent.orEmpty()
                limit(sb.length.toLong()+part.length <= CELL_CHARS)
                sb.append(part)
            }
            list += sb.toString()
        }
        return list
    }

    private fun parseRelationships(bytes: ByteArray, budget: Budget): Map<String, String> {
        val doc = parseXml(bytes,budget)
        val nodes = doc.getElementsByTagName("Relationship")
        val map = LinkedHashMap<String, String>()
        for (i in 0 until nodes.length) {
            val el = nodes.item(i) as? Element ?: continue
            val id = el.getAttribute("Id")
            val target = el.getAttribute("Target")
            if (id.isNotBlank() && target.isNotBlank()) {
                map[id] = target
            }
        }
        return map
    }

    private fun parseWorksheet(
        sheetName: String,
        bytes: ByteArray,
        sharedStrings: List<String>,
        sheetRels: Map<String, String>,
        budget: Budget
    ): ParsedSheetTable {
        val doc = parseXml(bytes,budget)
        val cells = LinkedHashMap<Pair<Int, Int>, String>()
        var maxRow = -1
        var maxCol = -1

        val cellNodes = doc.getElementsByTagName("c")
        for (i in 0 until cellNodes.length) {
            val c = cellNodes.item(i) as? Element ?: continue
            val ref = c.getAttribute("r")
            val pos = parseCellRef(ref) ?: continue
            val (rowIdx, colIdx) = pos
            val type = c.getAttribute("t")
            val value = when (type) {
                "s" -> {
                    val v = firstChildText(c, "v")?.trim()?.toIntOrNull()
                    if (v != null && v in sharedStrings.indices) sharedStrings[v] else ""
                }
                "inlineStr" -> {
                    val isNode = firstChildElement(c, "is")
                    if (isNode != null) {
                        val ts = isNode.getElementsByTagName("t")
                        buildString {
                            for (j in 0 until ts.length) {
                                val part = ts.item(j)?.textContent.orEmpty()
                                limit(length.toLong()+part.length <= CELL_CHARS)
                                append(part)
                            }
                        }
                    } else ""
                }
                "str", "b", "e" -> firstChildText(c, "v").orEmpty()
                else -> firstChildText(c, "v").orEmpty()
            }
            if (value.isNotEmpty()) {
                limit(value.length <= CELL_CHARS)
                budget.chars -= value.length
                limit(budget.chars >= 0)
                cells[rowIdx to colIdx] = value
                if (rowIdx > maxRow) maxRow = rowIdx
                if (colIdx > maxCol) maxCol = colIdx
            }
        }

        // 展开合并单元格（将左上角内容铺开到合并区域内的空单元格）
        val mergeNodes = doc.getElementsByTagName("mergeCell")
        for (i in 0 until mergeNodes.length) {
            val el = mergeNodes.item(i) as? Element ?: continue
            val range = el.getAttribute("ref")
            val parts = range.split(':')
            if (parts.size != 2) continue
            val start = parseCellRef(parts[0]) ?: continue
            val end = parseCellRef(parts[1]) ?: continue
            limit(end.first >= start.first && end.second >= start.second)
            val area = (end.first-start.first+1L)*(end.second-start.second+1L)
            budget.merge -= area
            limit(budget.merge >= 0)
            val anchorVal = cells[start.first to start.second].orEmpty()
            if (anchorVal.isEmpty()) continue
            budget.chars -= area * anchorVal.length
            limit(budget.chars >= 0)
            for (r in start.first..end.first) {
                for (col in start.second..end.second) {
                    if (cells[r to col].isNullOrEmpty()) {
                        cells[r to col] = anchorVal
                    }
                    if (r > maxRow) maxRow = r
                    if (col > maxCol) maxCol = col
                }
            }
        }

        // 提取单元格超链接
        val hyperlinks = LinkedHashMap<Pair<Int, Int>, String>()
        val linkNodes = doc.getElementsByTagName("hyperlink")
        for (i in 0 until linkNodes.length) {
            val el = linkNodes.item(i) as? Element ?: continue
            val ref = el.getAttribute("ref")
            val pos = parseCellRef(ref) ?: continue
            val relId = el.getAttribute("r:id").ifBlank {
                el.getAttributeNS("http://schemas.openxmlformats.org/officeDocument/2006/relationships", "id")
            }
            val url = sheetRels[relId].orEmpty()
            if (url.startsWith("http://") || url.startsWith("https://")) {
                hyperlinks[pos] = url
            }
        }

        if (maxRow < 0 || maxCol < 0) {
            return ParsedSheetTable(sheetName, emptyList(), hyperlinks)
        }

        budget.matrix -= (maxRow + 1L)*(maxCol + 1L)
        limit(budget.matrix >= 0)
        val rows = List(maxRow + 1) { r ->
            List(maxCol + 1) { c -> cells[r to c].orEmpty() }
        }
        return ParsedSheetTable(sheetName, rows, hyperlinks)
    }

    private fun firstChildElement(parent: Element, localName: String): Element? {
        val children = parent.childNodes
        for (i in 0 until children.length) {
            val node = children.item(i) as? Element ?: continue
            if (node.localName == localName || node.tagName == localName) return node
        }
        return null
    }

    private fun firstChildText(parent: Element, localName: String): String? =
        firstChildElement(parent, localName)?.textContent

    private fun parseCellRef(ref: String): Pair<Int, Int>? {
        limit(ref.length <= 12)
        val match = cellRefRegex.matchEntire(ref.trim()) ?: return null
        val colLetters = match.groupValues[1].uppercase()
        val rowNum = match.groupValues[2].toIntOrNull() ?: throw IllegalArgumentException("无效的单元格行号")
        limit(rowNum in 1..MAX_ROWS && colLetters.length <= 2)
        var col = 0
        for (ch in colLetters) {
            col = col * 26 + (ch - 'A' + 1)
        }
        limit(col in 1..MAX_COLS)
        return (rowNum - 1) to (col - 1)
    }

    private fun decodeCsvText(bytes: ByteArray): String {
        if (bytes.size >= 3 &&
            bytes[0] == 0xEF.toByte() &&
            bytes[1] == 0xBB.toByte() &&
            bytes[2] == 0xBF.toByte()
        ) {
            return String(bytes, 3, bytes.size - 3, Charsets.UTF_8)
        }
        val utf8 = String(bytes, Charsets.UTF_8)
        return if (utf8.contains('\uFFFD')) {
            runCatching { String(bytes, Charset.forName("GB18030")) }.getOrDefault(utf8)
        } else {
            utf8
        }
    }

    private fun detectDelimiter(text: String): Char {
        val firstLine = text.lineSequence().firstOrNull { it.isNotBlank() }.orEmpty()
        val tabs = firstLine.count { it == '\t' }
        val commas = firstLine.count { it == ',' }
        return if (tabs > commas) '\t' else ','
    }

    private fun parseDelimitedRows(text: String, delimiter: Char): List<List<String>> {
        val rows = mutableListOf<List<String>>()
        val currentRow = mutableListOf<String>()
        val cell = StringBuilder()
        var inQuotes = false
        var count = 0
        fun append(ch: Char) { limit(cell.length < CELL_CHARS); cell.append(ch) }
        fun finishCell() {
            limit(currentRow.size < MAX_COLS && ++count <= MAX_CELLS)
            currentRow += cell.toString()
            cell.clear()
        }
        fun finishRow() {
            limit(rows.size < MAX_ROWS)
            finishCell()
            rows += currentRow.toList()
            currentRow.clear()
        }
        var i = 0
        while (i < text.length) {
            val ch = text[i]
            if (inQuotes) {
                if (ch == '"') {
                    if (i + 1 < text.length && text[i + 1] == '"') {
                        append('"')
                        i += 2
                        continue
                    } else {
                        inQuotes = false
                    }
                } else {
                    append(ch)
                }
            } else {
                when (ch) {
                    '"' -> inQuotes = true
                    delimiter -> finishCell()
                    '\r' -> {
                        if (i + 1 < text.length && text[i + 1] == '\n') i++
                        finishRow()
                    }
                    '\n' -> finishRow()
                    else -> append(ch)
                }
            }
            i++
        }
        require(!inQuotes) { "CSV/TSV 引号未闭合" }
        if (cell.isNotEmpty() || currentRow.isNotEmpty()) finishRow()
        return rows
    }
}
