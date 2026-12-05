package one.buct.desktop

import com.buct.course.academic.AcademicGrade
import com.buct.course.academic.AcademicTerm
import com.buct.course.model.BuctGpaScale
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

internal fun DeskStore.gradeBook(term: Term): GradeBook {
    val all = allGrades()
    return GradeBook(all?.semesterRows(term) ?: grades(term), all, officialGpa())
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
    val freshAll = if (force || previous.all == null)
        update("全部学期成绩") { fetchAll().also(::saveAllGrades) } else null
    val all = freshAll ?: previous.all
    val selected = all?.semesterRows(term)
        ?: if (force || previous.semester == null) update("本学期成绩") { fetchTerm().also { saveGrades(term, it) } }
        else null
    val official = if (force || previous.official == null)
        update("学校累计绩点") { OfficialGpa(fetchOfficial()).also(::saveOfficialGpa) } else null
    return GradeBook(selected ?: previous.semester, all, official ?: previous.official) to errors
}
