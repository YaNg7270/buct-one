package one.buct.desktop

import com.buct.course.academic.AcademicGrade
import com.buct.course.academic.AcademicScheduleEntry
import com.buct.course.schedule.ScheduleIdentity
import com.buct.course.schedule.ScheduleWeeks
import one.buct.desktop.identity.WindowsDataProtection
import org.json.JSONArray
import org.json.JSONObject
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.UUID

internal val campusZone: ZoneId = ZoneId.of("Asia/Shanghai")
internal val periodStarts = listOf("08:00","08:50","09:45","10:40","11:30","13:30","14:20","15:15","16:05","18:00","18:50","19:40")
internal val periodEnds = listOf("08:45","09:35","10:30","11:25","12:15","14:15","15:05","16:00","16:50","18:45","19:35","20:25")

internal data class LocalTask(val id: String, val title: String, val due: LocalDate, val done: Boolean = false)
internal data class Term(val year: Int, val semester: Int) {
    val label get() = "$year–${year + 1} 学年 · 第${semester}学期"
    val key get() = "$year-$semester"
    companion object {
        fun today(date: LocalDate = LocalDate.now(campusZone)) = if (date.monthValue >= 8) Term(date.year,1) else Term(date.year - 1,2)
    }
}

internal class DeskStore(root: Path, account: String, val demo: Boolean = false) {
    private val dir = if (demo) root.resolve("demo") else root.resolve("profiles").resolve(ScheduleIdentity.digest(account))
    private fun save(name: String, json: JSONObject) {
        Files.createDirectories(dir)
        val body = json.toString().toByteArray(Charsets.UTF_8)
        val encoded = if (demo) body else try { WindowsDataProtection.protect(body) } finally { body.fill(0) }
        val temp = Files.createTempFile(dir,"pending-", ".tmp")
        try {
            Files.write(temp, encoded)
            try {
                Files.move(temp,dir.resolve(name),StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING)
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(temp,dir.resolve(name),StandardCopyOption.REPLACE_EXISTING)
            }
        } finally { Files.deleteIfExists(temp) }
    }
    private fun read(name: String): JSONObject? {
        val path = dir.resolve(name)
        if (!Files.exists(path)) return null
        val bytes = Files.readAllBytes(path)
        val decoded = if (demo) bytes else WindowsDataProtection.unprotect(bytes)
        return try { JSONObject(decoded.toString(Charsets.UTF_8)) } finally { decoded.fill(0) }
    }
    fun saveSchedule(term: Term, data: List<AcademicScheduleEntry>, custom:Boolean=false) {
        val rows = JSONArray()
        for (c in data) rows.put(JSONArray(listOf(c.name,c.teacher,c.location,c.day,c.startPeriod,c.endPeriod,c.weeks,c.sourceId)))
        save("${if(custom) "personal" else "schedule"}-${term.key}.dat", JSONObject().put("rows",rows))
    }
    fun schedule(term: Term, custom:Boolean=false): List<AcademicScheduleEntry>? {
        val rows = read("${if(custom) "personal" else "schedule"}-${term.key}.dat")?.getJSONArray("rows") ?: return null
        return List(rows.length()) { i -> rows.getJSONArray(i).let { r ->
            AcademicScheduleEntry(r.getString(0),r.getString(1),r.getString(2),r.getInt(3),r.getInt(4),r.getInt(5),r.getString(6),r.optString(7))
        } }
    }
    fun saveGrades(term: Term, data: List<AcademicGrade>) {
        saveGradeRows("grades-${term.key}.dat", data)
    }
    fun grades(term: Term): List<AcademicGrade>? = gradeRows("grades-${term.key}.dat")
    fun saveAllGrades(data: List<AcademicGrade>, savedAt: Long = System.currentTimeMillis()) =
        saveGradeRows("grades-all.dat", data, savedAt)
    fun allGradesCache(): Pair<List<AcademicGrade>, Long?>? = read("grades-all.dat")?.let {
        decodeGradeRows(it) to it.optLong("savedAt", 0).takeIf { time -> time > 0 }
    }
    fun hasHistoricalTermGrades(): Boolean {
        if (!Files.isDirectory(dir)) return false
        val semesterFile = Regex("""grades-\d{4}-[123]\.dat""")
        return Files.newDirectoryStream(dir, "grades-*.dat").use { paths ->
            paths.any { path ->
                val name = path.fileName.toString()
                semesterFile.matches(name) && !runCatching { gradeRows(name) }.getOrNull().isNullOrEmpty()
            }
        }
    }
    private fun saveGradeRows(file: String, data: List<AcademicGrade>, savedAt: Long? = null) {
        val rows=JSONArray()
        data.forEach { g -> rows.put(JSONArray(listOf(g.name,g.score,g.credits,g.gradePoint,g.type,g.term,g.code,g.college,g.sectionId,g.detail))) }
        save(file,JSONObject().put("rows",rows).apply { if (savedAt != null) put("savedAt", savedAt) })
    }
    private fun gradeRows(file: String): List<AcademicGrade>? = read(file)?.let(::decodeGradeRows)
    private fun decodeGradeRows(json: JSONObject): List<AcademicGrade> {
        val rows = json.getJSONArray("rows")
        return List(rows.length()) { i -> rows.getJSONArray(i).let { r ->
            AcademicGrade(r.getString(0),r.getString(1),r.getString(2),r.getString(3),r.optString(4),r.optString(5),r.optString(6),r.optString(7),r.optString(8),r.optString(9))
        } }
    }
    fun saveOfficialGpa(value: OfficialGpa) =
        save("official-gpa.dat", JSONObject().put("value", value.point ?: JSONObject.NULL))
    fun officialGpa(): OfficialGpa? = read("official-gpa.dat")?.let {
        OfficialGpa(if (it.get("value") == JSONObject.NULL) null else it.getDouble("value"))
    }
    fun saveAcademicSelection(term: Term, allTerms: Boolean) = save("academic-selection.dat",
        JSONObject().put("year", term.year).put("semester", term.semester).put("allTerms", allTerms))
    fun academicSelection(): Pair<Term, Boolean>? = read("academic-selection.dat")?.let {
        val year = it.getInt("year")
        val semester = it.getInt("semester")
        require(year in 1900..2199 && semester in 1..3)
        Term(year, semester) to it.getBoolean("allTerms")
    }
    fun tasks(): List<LocalTask> {
        val rows=read("tasks.dat")?.getJSONArray("rows") ?: return if (demo) Demo.tasks() else emptyList()
        return List(rows.length()) { i -> rows.getJSONArray(i).let { LocalTask(it.getString(0),it.getString(1),LocalDate.parse(it.getString(2)),it.getBoolean(3)) } }
    }
    fun saveTasks(tasks: List<LocalTask>) {
        val rows=JSONArray()
        tasks.forEach { rows.put(JSONArray(listOf(it.id,it.title,it.due.toString(),it.done))) }
        save("tasks.dat",JSONObject().put("rows",rows))
    }
    fun firstMonday(term: Term): LocalDate? = read("calendar-${term.key}.dat")?.getString("monday")?.let(LocalDate::parse)
    fun setFirstMonday(term: Term, date: LocalDate) {
        require(date.dayOfWeek==DayOfWeek.MONDAY)
        save("calendar-${term.key}.dat",JSONObject().put("monday",date.toString()))
    }
}

internal object Demo {
    private fun c(n:String,t:String,r:String,d:Int,s:Int,e:Int)=AcademicScheduleEntry(n,t,r,d,s,e,"1-18")
    val courses=listOf(
        c("化工原理","陈老师","教二楼 302",1,1,2),c("大学物理","林老师","教一楼 204",1,6,7),
        c("物理化学","周老师","教三楼 106",2,3,4),c("工程制图","许老师","综合楼 B205",2,8,9),
        c("高等数学","杨老师","教二楼 310",3,1,2),c("化工原理实验","陈老师","实验楼 A208",3,6,9),
        c("大学英语","李老师","教一楼 401",4,3,4),c("过程控制","何老师","教二楼 302",5,1,2),
        c("工程实践","吴老师","实训楼 102",5,6,7))
    val grades=listOf(AcademicGrade("物理化学","91","4","4.00","必修"),AcademicGrade("高等数学","88","5","3.70","必修"),
        AcademicGrade("工程制图","94","2","4.00","必修"),AcademicGrade("大学英语","85","3","3.30","必修"),
        AcademicGrade("化工原理实验","优秀","2","","实践"))
    fun gradeBook(selected: Term, current: Term = Term.today()): GradeBook {
        val previous = if (current.semester == 1) Term(current.year - 1, 2) else Term(current.year, 1)
        fun id(t: Term) = com.buct.course.academic.AcademicTerm.of(t.year, t.semester).id
        val all = grades.map { it.copy(term=id(current)) } +
            AcademicGrade("普通化学", "82", "3", "3.00", "必修", id(previous), "DEMO-CHEM")
        return GradeBook(all.filter { it.term == id(selected) }, all, OfficialGpa(null))
    }
    fun tasks():List<LocalTask> {
        val now=LocalDate.now(campusZone)
        return listOf(LocalTask("demo-1","整理化工原理实验记录",now.plusDays(1)),LocalTask("demo-2","提交工程制图作业",now.plusDays(3)))
    }
}

internal fun weightedGpa(grades: List<AcademicGrade>): Double? = gradeBasis(grades).average

internal fun exportCalendar(courses: List<AcademicScheduleEntry>, start: LocalDate): String {
    require(start.dayOfWeek == DayOfWeek.MONDAY) { "请选择第一教学周的周一" }
    val fmt=DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'").withZone(ZoneOffset.UTC)
    val stamp=fmt.format(Instant.now())
    fun escape(s:String)=s.replace("\\","\\\\").replace("\r\n","\n").replace('\r','\n').replace("\n","\\n").replace(",","\\,").replace(";","\\;")
    val lines=mutableListOf("BEGIN:VCALENDAR","VERSION:2.0","PRODID:-//BUCT One//Desktop//ZH","CALSCALE:GREGORIAN")
    for(c in courses) {
        val weeks=ScheduleWeeks.parse(c.weeks)
        require(weeks.valid && c.day in 1..7 && c.startPeriod in 1..12 && c.endPeriod in c.startPeriod..12) { "课程“${c.name}”的周次或节次不明确，暂不能准确导出" }
        for (week in weeks.weeks) {
            val date=start.plusWeeks((week-1).toLong()).plusDays((c.day-1).toLong())
            fun instant(time:String)=fmt.format(date.atTime(LocalTime.parse(time)).atZone(campusZone))
            val id=UUID.nameUUIDFromBytes(listOf(date,c.name,c.location,c.startPeriod,c.endPeriod,c.teacher).joinToString("|").toByteArray(Charsets.UTF_8))
            lines.addAll(listOf("BEGIN:VEVENT","UID:$id@buct-one.local","DTSTAMP:$stamp","DTSTART:${instant(periodStarts[c.startPeriod-1])}",
                "DTEND:${instant(periodEnds[c.endPeriod-1])}","SUMMARY:${escape(c.name)}","LOCATION:${escape(c.location)}","DESCRIPTION:${escape(c.teacher)}","END:VEVENT"))
        }
    }
    lines.add("END:VCALENDAR")
    // RFC 5545 folds at 75 octets; do not split a UTF-8 code point.
    return buildString {
        for (line in lines) {
            var width=0
            line.codePoints().forEach { cp ->
                val piece=String(Character.toChars(cp))
                val size=piece.toByteArray(Charsets.UTF_8).size
                if (width+size>75) { append("\r\n "); width=1 }
                append(piece); width+=size
            }
            append("\r\n")
        }
    }
}

