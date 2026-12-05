package one.buct.desktop

import com.buct.course.academic.AcademicGrade
import com.buct.course.academic.AcademicTerm
import com.buct.course.model.BuctGpaScale
import java.io.IOException
import java.util.concurrent.CancellationException

internal data class OfficialGpa(val point: Double?) {
    init { require(point == null || point in 0.0..BuctGpaScale.MAX_GPA) }
}

internal data class GradeBook(
    val semester: List<AcademicGrade>? = null,
    val all: List<AcademicGrade>? = null,
    val official: OfficialGpa? = null,
) {
    val needsSync get() = semester == null || all == null || official == null
}

// Missing term metadata in the unfiltered ZF response requires a dedicated term request.
// A successfully returned empty transcript is an authoritative empty semester.
private fun List<AcademicGrade>.semesterRows(term: Term): List<AcademicGrade>? {
    if (any { it.term.isEmpty() }) return null
    val id = AcademicTerm.of(term.year, term.semester).id
    return filter { it.term == id }
}

internal fun DeskStore.gradeBook(term: Term, onReadError: (String) -> Unit = {}): GradeBook {
    fun <T> cached(label: String, read: () -> T): T? = try {
        read()
    } catch (e: Exception) {
        onReadError(label)
        null
    }
    val scopedRead = runCatching { grades(term) }
    val scoped = scopedRead.getOrNull()
    val official = cached("学校累计绩点", ::officialGpa)
    val savedAll = cached("全部学期成绩", ::allGrades)
    val all = if (savedAll != null && savedAll.isEmpty() &&
        ((official?.point ?: 0.0) > 0 || !scoped.isNullOrEmpty() || cached("历史学期成绩", ::hasHistoricalTermGrades) == true)) {
        onReadError("与历史记录不一致的全部学期成绩")
        null
    } else savedAll
    val fromAll = all?.semesterRows(term)
    if (scopedRead.isFailure && (fromAll == null || runCatching { saveGrades(term, fromAll) }.isFailure))
        onReadError("所选学期成绩")
    val selected = if (fromAll.isNullOrEmpty() && !scoped.isNullOrEmpty()) scoped else fromAll ?: scoped
    return GradeBook(selected, all, official)
}

internal fun DeskStore.syncGradeBook(
    term: Term, previous: GradeBook, force: Boolean,
    fetchAll: () -> List<AcademicGrade>, fetchTerm: () -> List<AcademicGrade>, fetchOfficial: () -> Double?,
): Pair<GradeBook, List<String>> {
    val errors = mutableListOf<String>()
    fun <T> update(label: String, operation: () -> T): T? = try {
        operation()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        errors += "$label：${e.message ?: "同步失败"}"
        null
    }
    val freshOfficial = if (force || previous.official == null)
        update("学校累计绩点") { OfficialGpa(fetchOfficial()).also(::saveOfficialGpa) } else null
    val official = freshOfficial ?: previous.official
    val freshAll = if (force || previous.all == null) update("全部学期成绩") {
        val rows = fetchAll()
        if (rows.isEmpty() && (!previous.all.isNullOrEmpty() || !previous.semester.isNullOrEmpty() ||
                (official?.point ?: 0.0) > 0.0 || hasHistoricalTermGrades()))
            throw IOException("学校累计信息或历史记录与空明细不一致，已保留缓存")
        rows.also(::saveAllGrades)
    } else null
    val all = freshAll ?: previous.all
    val fromAll = all?.semesterRows(term)
    val selected = (if (fromAll.isNullOrEmpty() && !previous.semester.isNullOrEmpty()) null else fromAll)
        ?: if (force || previous.semester == null) update("本学期成绩") { fetchTerm().also { saveGrades(term, it) } }
        else null
    return GradeBook(selected ?: previous.semester, all, official) to errors
}
