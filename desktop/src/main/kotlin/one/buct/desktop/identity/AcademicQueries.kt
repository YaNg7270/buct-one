package one.buct.desktop.identity

import com.buct.course.academic.AcademicGrade
import com.buct.course.academic.AcademicExam
import com.buct.course.academic.AcademicScheduleEntry
import com.buct.course.academic.AcademicTerm
import com.buct.course.model.SchoolConfig
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.Jsoup
import java.io.IOException

data class DesktopRoom(val id: String, val name: String, val campus: String, val building: String, val seats: Int?)
data class CurriculumModule(val id: String, val parentId: String, val name: String, val earnedCredits: String, val requiredCredits: String)
data class CurriculumItem(val name: String, val code: String, val credits: String, val status: String, val score: String)

internal class AcademicQueries(private val client: OkHttpClient) {
    private val school = SchoolConfig("buct", "北京化工大学", teaching.host, "https")

    private fun form(year: Int, semester: Int): FormBody.Builder {
        require(year in 1900..2199 && semester in 1..3) { "学年或学期无效" }
        val fields = school.parseSemester(AcademicTerm.of(year, semester).id)
        return FormBody.Builder().add("xnm", fields[0]).add("xqm", fields[1])
    }

    fun schedule(year: Int, semester: Int): List<AcademicScheduleEntry> {
        val response = query(school.scheduleUrl, form(year, semester).build())
        val rows = response.optJSONArray("kbList") ?: throw IOException("学校课表响应格式已变化")
        return (0 until rows.length()).flatMap { i ->
            val row = rows.requireRow(i)
            val day = row.field("xqj", "XQJ").toIntOrNull()
            val name = row.field("kcmc", "KCMC")
            val periods = periods(row.field("jcs", "JCS", "jcor", "jc"))
            if (name.isEmpty() || day == null || day !in 1..7 || periods.isEmpty()) throw IOException("学校课表缺少可识别的课程或节次")
            periods.map { period ->
                AcademicScheduleEntry(name, row.field("xm", "XM", "jsxm"),
                    listOf(row.field("xqmc", "cdxqmc"), row.field("cdmc", "CDMC", "jxcdmc")).filter(String::isNotEmpty).joinToString(" "),
                    day, period.first, period.last, row.field("zcd", "ZCD", "weeks"),
                    row.field("schedule_source_id", "kcb_id", "kb_id", "jxb_id", "jx0404id", "kch_id"))
            }
        }
    }

    fun grades(year: Int, semester: Int): List<AcademicGrade> =
        gradePages(form(year, semester), AcademicTerm.of(year, semester).id)

    // AcademicStudyReader.zfTerm(null) uses two empty filters for the entire ZF transcript.
    fun allGrades(): List<AcademicGrade> = gradePages(FormBody.Builder().add("xnm", "").add("xqm", ""), "")

    fun officialGpa(): Double? {
        val doc = Jsoup.parse(fetch(Request.Builder().url(school.overallGradesUrl).build()))
        // Don't interpret a semester GPA, an earned-credit figure, or an unrelated colored number as cumulative.
        val label = Regex("""((?:(?:[本该]?学期|累计|总)?平均学分绩点|(?:[本该]?学期|累计|总)绩点)(?:\s*[（(]GPA[）)])?|[（(]GPA[）)])\s*[：:]\s*(\d+(?:\.\d+)?)(?![\d.])""", RegexOption.IGNORE_CASE)
        val match = label.findAll(doc.text()).firstOrNull { "学期" !in it.groupValues[1] }
        if (match != null) {
            val point = match.groupValues[2].toDoubleOrNull()
            return point?.takeIf { it in 0.0..com.buct.course.model.BuctGpaScale.MAX_GPA }
                ?: throw IOException("学校累计绩点超出预期范围")
        }
        if (doc.selectFirst("input[name=xh_id], [xfyqjd_id]") == null)
            throw IOException("学校学业情况页缺少可识别的累计信息")
        return null
    }

    private fun gradePages(filters: FormBody.Builder, selectedTerm: String): List<AcademicGrade> {
        val all = mutableListOf<AcademicGrade>()
        val seenPages = mutableSetOf<List<AcademicGrade>>()
        val url = school.fullBasePath + school.gradesPath + "?doType=query&gnmkdm=" + school.gradeGnmkdm
        for (page in 1..40) {
            val body = filters.build().newForm().add("queryModel.showCount", "1500")
                .add("queryModel.currentPage", page.toString()).add("queryModel.sortName", "")
                .add("queryModel.sortOrder", "asc").add("time", "0").build()
            val data = query(url, body)
            if (data.has("success") && !data.optBoolean("success", true) ||
                data.optInt("code", 0) in 400..599 || data.optString("status").lowercase() in setOf("error", "fail", "failed"))
                throw IOException("学校成绩查询未成功")
            val rows = data.optJSONArray("items") ?: throw IOException("学校成绩响应格式已变化")
            val batch = List(rows.length()) { i ->
                val row = rows.requireRow(i)
                val name = row.field("kc_mc", "kcmc", "KCMC", "courseName")
                if (name.isEmpty()) throw IOException("学校成绩记录缺少课程名称")
                val best = row.field("MAXCJ", "maxcj")
                val nature = row.field("ksxzmc", "ksxz", "KSXZMC", "KSXZ").ifBlank {
                    when {
                        best.isNotEmpty() && best == row.field("CXCJ", "cxcj") -> "重修"
                        best.isNotEmpty() && best == row.field("BKCJ", "bkcj") -> "补考"
                        else -> ""
                    }
                }
                AcademicGrade(name, row.field("zcjstr", "MAXCJ", "maxcj", "cj", "zcj", "CJ"), row.field("xf", "XF"),
                    row.field("jd", "xfjd", "JD"), row.field("kcsx", "kcxzmc", "kcxz", "kclbmc", "KCXZMC"),
                    row.gradeTerm().ifEmpty { selectedTerm }, row.field("kch", "kch_id", "KCH"), row.field("kkbmmc", "jgmc"),
                    row.field("jxb_id", "jx0404id"),
                    listOf(nature,row.field("cjbs", "CJBS")).filter(String::isNotBlank).joinToString(" · "))
            }
            if (batch.isNotEmpty() && !seenPages.add(batch)) throw IOException("学校成绩返回重复分页")
            all.addAll(batch)
            val pages = data.optInt("totalPage", -1)
            val total = listOf("totalResult", "totalCount", "records", "count")
                .firstNotNullOfOrNull { data.optInt(it, -1).takeIf { n -> n >= 0 } }
            if (total != null && (all.size > total || (pages >= 0 && page >= pages && all.size < total)))
                throw IOException("学校成绩总数与分页不一致")
            if (total != null && all.size == total || total == null && (pages in 0..page || pages < 0 && batch.size < 1500)) return all
            if (batch.isEmpty()) throw IOException("学校成绩分页不完整")
        }
        throw IOException("学校成绩分页数超出预期")
    }

    private fun JSONObject.gradeTerm(): String {
        val combined = field("xnxqid", "xnxq01id", "xnxq", "term")
        Regex("""(\d{4})-(\d{4})-([123])""").matchEntire(combined)?.let {
            if (it.groupValues[2].toInt() == it.groupValues[1].toInt() + 1) return combined
        }
        val year = field("xnm", "XNM", "xn", "xnmc").take(4).toIntOrNull()?.takeIf { it in 1900..2199 } ?: return ""
        val part = when (field("xqm", "XQM", "xq", "xqmc")) {
            "3", "1", "第一学期" -> 1
            "12", "2", "第二学期" -> 2
            "16", "第三学期", "小学期" -> 3
            else -> return ""
        }
        return AcademicTerm.of(year, part).id
    }

    fun exams(year: Int, semester: Int): List<AcademicExam> {
        val timeUrl = school.fullBasePath + "/design/funcData_cxFuncDataList.html?func_widget_guid=58944B9C2CD784DBE053839D04CA5AD7&gnmkdm=N358163"
        val infoUrl = school.fullBasePath + "/kwgl/kscx_cxXsksxxIndex.html?doType=query&gnmkdm=N358105"
        val termForm = form(year, semester)
        val info = pages(infoUrl, { page -> termForm.build().newForm().add("ksmcdmb_id", "").add("kch", "")
            .add("kc", "").add("ksrq", "").add("kkbm_id", "").add("_search", "false").add("nd","1")
            .add("queryModel.showCount","100").add("queryModel.currentPage", page.toString())
            .add("queryModel.sortName"," ").add("queryModel.sortOrder","asc").add("time","5").build() }, "items")
            .map { it.exam() }
        val times = pages(timeUrl, { page -> FormBody.Builder().add("xnmc","$year-${year + 1}").add("xq",semester.toString())
            .add("kch","").add("kcmc","").add("jxbmc","").add("kssj","")
            .add("queryModel.showCount","100").add("queryModel.currentPage",page.toString()).add("queryModel.sortName","")
            .add("queryModel.sortOrder","asc").add("time","1").build() }, "items","dwList","list","rows","data")
            .filter { it.field("xnmc").let { v -> v.isBlank() || v == "$year-${year+1}" } &&
                it.field("xq").let { v -> v.isBlank() || v == semester.toString() } }.map { it.exam() }
        val remaining = info.toMutableList()
        val merged = times.map { time ->
            val matches = remaining.filter { it.name == time.name }
            val match = matches.firstOrNull { it.time == time.time } ?: matches.singleOrNull()?.takeIf { times.count { item -> item.name == time.name } == 1 }
            if (match == null) time else {
                remaining.remove(match)
                match.copy(time = time.time.ifBlank { match.time })
            }
        }
        return (merged + remaining).distinct().sortedBy { it.time.ifBlank { "\uffff" } }
    }

    private fun JSONObject.exam(): AcademicExam {
        val name = field("kcmc")
        if (name.isEmpty()) throw IOException("考试记录缺少课程名称")
        return AcademicExam(name,field("kssj"),field("cdmc"),field("zwh"),field("ksmc"),field("jsxx"))
    }

    fun emptyClassrooms(year: Int, semester: Int, week: Int, day: Int, period: Int, campusId: Int): List<DesktopRoom> {
        require(week in 1..31 && day in 1..7 && period in 1..31 && campusId in 0..3) { "周次、星期、节次或校区无效" }
        val url = school.fullBasePath + "/cdjy/cdjy_cxKxcdlb.html?doType=query&gnmkdm=N2155"
        val campuses = if (campusId == 0) listOf(2,1,3) else listOf(campusId)
        return campuses.flatMap { campus ->
            pages(url, { page -> form(year, semester).add("xqh_id",campus.toString())
                .add("zcd",(1 shl (week-1)).toString()).add("xqj",day.toString()).add("jcd",(1 shl (period-1)).toString())
                .add("jyfs","0").add("queryModel.showCount","5000").add("queryModel.currentPage",page.toString())
                .add("queryModel.sortName","cdbh").add("queryModel.sortOrder","asc").add("time",System.currentTimeMillis().toString())
                .apply { for (k in "cdlb_id cdejlb_id qszws jszws cdmc cd_id lh cdjylx zysx sflb hbsl bbsl sfyzz sfjtjs tjsl tymbsl yczb zws sfbhkc kszws1".split(" ")) add(k,"") }.build() }, "items")
        }.mapNotNull { row ->
            if (row.field("sfybyy") == "1") return@mapNotNull null
            val name = row.field("cdmc")
            val code = row.field("cdbh")
            val fake = Regex("^北\\d.*")
            if (name.isBlank() || fake.matches(name) || fake.matches(code)) return@mapNotNull null
            DesktopRoom(row.field("cd_id").ifBlank { "$code|$name" },name,row.field("xqmc"),row.field("jxlmc"),row.field("zws").toIntOrNull())
        }.distinctBy { it.id }
    }

    private fun FormBody.newForm() = FormBody.Builder().also { builder ->
        for (i in 0 until size) builder.add(name(i), value(i))
    }

    private fun pages(url: String, form: (Int) -> FormBody, vararg names: String): List<JSONObject> {
        val rows = mutableListOf<JSONObject>()
        for (page in 1..40) {
            val data = query(url, form(page))
            val array = names.firstNotNullOfOrNull { data.optJSONArray(it) } ?: throw IOException("学校列表格式已变化")
            for (i in 0 until array.length()) rows += array.requireRow(i)
            if (data.optInt("totalPage",1) <= page) return rows
            if (array.length() == 0) throw IOException("学校分页不完整")
        }
        throw IOException("学校分页数超出预期")
    }

    private data class Plan(val modules: List<CurriculumModule>, val student: String, val year: String, val part: String)

    fun curriculum() = plan().modules

    private fun plan(): Plan {
        val html = fetch(Request.Builder().url(school.overallGradesUrl).build())
        val doc = Jsoup.parse(html)
        val fragment = doc.select("script").joinToString("\n") { it.data() }
            .replace(Regex("""["']\s*\+\s*["']"""), "")
        val modules = linkedMapOf<String,CurriculumModule>()
        for (dom in listOf(doc, Jsoup.parseBodyFragment(fragment))) {
            for (node in dom.select("[xfyqjd_id]")) {
                val id = node.attr("xfyqjd_id")
                val title = node.selectFirst("p.title1") ?: continue
                val name = title.ownText().trim().trim('"').trim()
                if (id.isEmpty() || name.isEmpty()) continue
                val parent = node.parents().firstOrNull { it.hasAttr("fxfyqjd_id") }?.attr("fxfyqjd_id").orEmpty()
                modules[id] = CurriculumModule(id,parent,name,title.attr("yxxf"),title.attr("yqzdxf"))
            }
        }
        if (modules.isEmpty()) throw IOException("学校页面没有可识别的培养方案节点")
        fun input(name: String) = doc.selectFirst("input[name=$name]")?.attr("value").orEmpty()
        return Plan(modules.values.toList(),input("xh_id"),input("cjlrxn"),input("cjlrxq"))
    }

    fun curriculumCourses(moduleId: String): List<CurriculumItem> {
        val plan = plan()
        require(plan.modules.any { it.id == moduleId }) { "所选模块不在当前账号的培养方案中" }
        if (plan.student.isBlank()) throw IOException("学校未返回当前培养方案的查询上下文")
        val body = FormBody.Builder().add("xfyqjd_id",moduleId).add("xh_id",plan.student).add("cjlrxn",plan.year)
            .add("cjlrxq",plan.part).add("xscjcxkz","0").add("cjcxkzzt","2").add("cjztkz","0").add("cjzt","").build()
        val raw = fetch(Request.Builder().url(school.overallGradesDataUrl).post(body).build())
        val rows = if (raw.trimStart().startsWith("[")) JSONArray(raw) else JSONObject(raw).optJSONArray("items")
        if (rows == null) throw IOException("培养方案课程列表格式已变化")
        return (0 until rows.length()).map { i ->
            val r = rows.requireRow(i)
            val name = r.field("KCMC","kcmc")
            if (name.isBlank()) throw IOException("培养方案课程缺少名称")
            val status = when (val rawStatus = r.field("XDZT","xdzt")) {
                "4" -> "已修通过"; "1" -> "在修"; "2" -> "未通过"; "3" -> "未修"; else -> rawStatus
            }
            CurriculumItem(name,r.field("KCH","kch","KCH_ID","kch_id"),r.field("XF","xf"),status,r.field("MAXCJ","CJ","cj"))
        }.distinctBy { it.code to it.name }
    }

    private fun query(url: String, form: FormBody): JSONObject {
        val text = fetch(Request.Builder().url(url).post(form).build())
        val root = runCatching { JSONObject(text) }.getOrElse { throw IOException("教务返回内容无法解析，保留原有数据") }
        if (listOf("code","status","statusCode").any { root.optInt(it,0) in setOf(401,403,901) }) throw SessionExpiredException()
        return root
    }

    private fun fetch(original: Request): String {
        val request = original.newBuilder().header("X-Requested-With", "XMLHttpRequest")
            .header("Accept", if (original.method == "GET") "text/html" else "application/json, text/javascript, */*; q=0.01")
            .header("Referer", school.fullBasePath + "/xtgl/index_initMenu.html").build()
        client.newCall(request).execute().use { r ->
            if (r.code in setOf(401,403,901) || r.isRedirect) throw SessionExpiredException("教务系统要求重新认证或未授予查询权限")
            if (!r.isSuccessful) throw IOException("教务查询失败（${r.code}）")
            val text = r.limitedBytes(8L * 1024 * 1024).toString(r.body?.contentType()?.charset(Charsets.UTF_8) ?: Charsets.UTF_8)
            if (text.contains("login-page-flowkey") || text.contains("login_slogin")) throw SessionExpiredException()
            return text
        }
    }

    private fun JSONArray.requireRow(i: Int) = optJSONObject(i) ?: throw IOException("学校记录格式已变化")
    private fun JSONObject.field(vararg keys: String): String = keys.firstNotNullOfOrNull {
        if (isNull(it)) null else Jsoup.parseBodyFragment(optString(it)).text().trim().takeIf(String::isNotEmpty)
    }.orEmpty()

    private fun periods(value: String): List<IntRange> {
        val parts = value.removeSuffix("节").replace('—','-').split(',', '，', '、')
        val numbers = sortedSetOf<Int>()
        val pattern = Regex("""\s*(\d+)(?:\s*-\s*(\d+))?\s*""")
        for (part in parts) {
            val group = pattern.matchEntire(part)?.groupValues ?: return emptyList()
            val start = group[1].toIntOrNull() ?: return emptyList()
            val end = group[2].ifEmpty { group[1] }.toIntOrNull() ?: return emptyList()
            if (start !in 1..30 || end !in start..30) return emptyList()
            numbers.addAll(start..end)
        }
        val ranges = mutableListOf<IntRange>()
        for (n in numbers) {
            val prev = ranges.lastOrNull()
            if (prev != null && prev.last + 1 == n) ranges[ranges.lastIndex] = prev.first..n
            else ranges.add(n..n)
        }
        return ranges
    }
}
