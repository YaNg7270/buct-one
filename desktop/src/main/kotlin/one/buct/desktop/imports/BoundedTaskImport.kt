package one.buct.desktop.imports

import com.buct.course.importer.ParsedSheetTable
import com.buct.course.importer.TaskTableParser
import com.buct.course.importer.XlsxSheetReader
import one.buct.desktop.LocalTask
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale

internal object BoundedTaskImport {
    private val dateNames = setOf("截止日期","截止时间","DDL","考试时间","日期","DUE","DEADLINE")
    private val courseNames = setOf("课程名称","课程名","课程","COURSE")
    private val titleNames = setOf("任务描述","任务内容","作业内容","任务","标题","事项","TITLE","TASK")
    private val date = Regex("""^(\d{4})[-/.年](\d{1,2})[-/.月](\d{1,2})日?(?:[ T](\d{1,2})[:：](\d{2})(?:[:：](\d{2}))?(?:\s*[-~至].*)?)?$""")

    fun read(path: Path): List<LocalTask> {
        require(Files.isRegularFile(path) && Files.size(path) in 1..XlsxSheetReader.FILE_BYTES.toLong()) { "请选择 4 MiB 以内的普通表格文件" }
        val name = path.fileName.toString()
        require(name.substringAfterLast('.').lowercase() in setOf("xlsx","csv","tsv")) { "仅支持 XLSX、CSV、TSV 文件" }
        val bytes = Files.newInputStream(path).use { it.readNBytes(XlsxSheetReader.FILE_BYTES+1) }
        require(bytes.size <= XlsxSheetReader.FILE_BYTES) { "表格大小已超过读取上限" }
        val tables = XlsxSheetReader.readBytes(bytes,name).map(::validatedDates)
        val report = TaskTableParser.parse(tables,name)
        val result = linkedMapOf<String,LocalTask>()
        fun add(title: String, timestamp: Long) {
            val day = Instant.ofEpochMilli(timestamp).atZone(ZoneId.systemDefault()).toLocalDate()
            val hash = MessageDigest.getInstance("SHA-256").digest(("$title\u0000$day").toByteArray())
            val id = "table-" + hash.take(16).joinToString("") { "%02x".format(it) }
            result[id] = LocalTask(id,title,day)
        }
        report.tasks.forEach { item -> item.deadlineMillis?.let { time ->
            val title = listOf(item.cleanCourseName,item.title).filter(String::isNotBlank).joinToString(" · ")
            add(title,time)
        } }
        report.exams.forEach { add(it.title,it.startAt) }
        return result.values.toList()
    }

    // Feed the shared course/task parser only rows with an explicit supported date in the deadline column.
    // Convert dates to the date-time spelling it accepts, including date-only ISO input.
    private fun validatedDates(sheet: ParsedSheetTable): ParsedSheetTable {
        var due = -1
        var course = -1
        var inputWidth = 0
        var carry = ""
        val rows = mutableListOf<List<String>>()
        for (original in sheet.rows) {
            val normalized = original.map { it.trim().uppercase(Locale.ROOT) }
            val dateColumn = normalized.indexOfFirst { it in dateNames }
            val titleColumn = normalized.indexOfFirst { it in titleNames }
            val courseColumn = normalized.indexOfFirst { it in courseNames }
            if (dateColumn >= 0 && (titleColumn >= 0 || (courseColumn >= 0 && normalized[dateColumn] == "考试时间"))) {
                due = dateColumn
                course = courseColumn
                inputWidth = original.size
                carry = ""
                val header = original.toMutableList()
                if (titleColumn >= 0) header[titleColumn] = "任务内容"
                header[due] = if (normalized[due] == "考试时间") "考试时间" else "截止时间"
                if (course >= 0) header[course] = "课程名称" else header.add("课程名称")
                rows += header
                continue
            }
            if (due < 0) continue
            if (normalized.all(String::isBlank)) { carry = ""; rows.add(emptyList()); continue }
            if (course >= 0) original.getOrNull(course)?.trim()?.takeIf(String::isNotEmpty)?.let { carry = it }
            val day = explicitDate(original.getOrNull(due).orEmpty(), sheet.date1904) ?: continue
            val row = original.take(inputWidth).toMutableList()
            row[due] = "$day 00:00"
            if (course >= 0) {
                while (row.size <= course) row.add("")
                row[course] = carry
            }
            rows += row
        }
        return ParsedSheetTable(sheet.name,rows)
    }

    private fun explicitDate(raw: String, date1904: Boolean): LocalDate? {
        val text = raw.trim()
        text.toDoubleOrNull()?.takeIf { it.isFinite() && it in 20_000.0..100_000.0 }?.let {
            val epoch = if (date1904) LocalDate.of(1904,1,1) else LocalDate.of(1899,12,30)
            return epoch.plusDays(it.toLong())
        }
        val parts = date.matchEntire(text)?.groupValues ?: return null
        val hour = parts[4].toIntOrNull() ?: 0
        val minute = parts[5].toIntOrNull() ?: 0
        val second = parts[6].toIntOrNull() ?: 0
        if (hour !in 0..23 || minute !in 0..59 || second !in 0..59) return null
        return runCatching { LocalDate.of(parts[1].toInt(), parts[2].toInt(), parts[3].toInt()) }.getOrNull()
    }
}
