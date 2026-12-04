package one.buct.desktop.imports

import com.buct.course.importer.XlsxSheetReader
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.time.LocalDate
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.*

class BoundedTaskImportTest {
    private fun xlsx(sheet: String, date1904: Boolean = false): ByteArray {
        val result = ByteArrayOutputStream()
        ZipOutputStream(result).use { zip ->
            fun entry(name: String, value: String) {
                zip.putNextEntry(ZipEntry(name)); zip.write(value.toByteArray()); zip.closeEntry()
            }
            entry("xl/workbook.xml","<workbook><workbookPr date1904='${if (date1904) 1 else 0}'/><sheets><sheet name='任务'/></sheets></workbook>")
            entry("xl/worksheets/sheet1.xml",sheet)
        }
        return result.toByteArray()
    }
    private fun cell(pos: String, v: String) = "<c r='$pos' t='inlineStr'><is><t>$v</t></is></c>"

    @Test fun csvAndTsvImportOnlyExplicitValidDates() {
        val dir = Files.createTempDirectory("desktop-import-fixture")
        try {
            val csv = dir.resolve("fixture.csv")
            Files.writeString(csv,"课程名称,任务内容,截止日期,备注\n合成课,\"阅读,第一章\",2026-12-04,\n,无日期,,46000\n,错日期,2026-02-30,\n")
            val a = BoundedTaskImport.read(csv).single()
            assertTrue(a.title.contains("阅读,第一章"))
            assertEquals(LocalDate.of(2026,12,4),a.due)
            assertEquals(listOf(a),BoundedTaskImport.read(csv))
            val tsv = dir.resolve("fixture.tsv")
            Files.writeString(tsv,"任务\t截止日期\n提交报告\t2026/12/06\n")
            assertEquals("提交报告",BoundedTaskImport.read(tsv).single().title)
        } finally { dir.toFile().deleteRecursively() }
    }

    @Test fun xlsxMergeAnd1904DateSystem() {
        val folder = Files.createTempDirectory("desktop-xlsx-fixture")
        try {
            val file = folder.resolve("fixture.xlsx")
            val sheet = "<worksheet><sheetData><row>" + cell("A1","课程名称") + cell("B1","任务内容") + cell("C1","截止日期") +
                "</row><row>" + cell("A2","课程甲") + cell("B2","阅读") + cell("C2","44000") + "</row><row>" +
                cell("B3","答题") + cell("C3","44001") + "</row></sheetData><mergeCells><mergeCell ref='A2:A3'/></mergeCells></worksheet>"
            Files.write(file,xlsx(sheet,true))
            val tasks = BoundedTaskImport.read(file)
            assertEquals(2,tasks.size)
            assertEquals(LocalDate.of(1904,1,1).plusDays(44000),tasks[0].due)
            assertTrue(tasks.all { "课程甲" in it.title })
        } finally { folder.toFile().deleteRecursively() }
    }

    @Test fun rejectsOutOfBudgetDimensionsBeforeMaterializingCells() {
        // Small boundary fixtures; no oversized compression stream or external service.
        val single = "<worksheet><sheetData><row>" + cell("A1","header") + cell("BL1000","x") + "</row></sheetData></worksheet>"
        assertFailsWith<IllegalArgumentException> { XlsxSheetReader.readXlsx(xlsx(single)) }
        val merge = "<worksheet><sheetData><row>" + cell("A1","x") + "</row></sheetData><mergeCells><mergeCell ref='A1:BL500'/></mergeCells></worksheet>"
        assertFailsWith<IllegalArgumentException> { XlsxSheetReader.readXlsx(xlsx(merge)) }
        val wide = List(65) { "col" }.joinToString(",").toByteArray()
        assertFailsWith<IllegalArgumentException> { XlsxSheetReader.readCsv(wide) }
        assertFails { XlsxSheetReader.readXlsx(xlsx("<!DOCTYPE worksheet><worksheet/>")) }
    }
}
