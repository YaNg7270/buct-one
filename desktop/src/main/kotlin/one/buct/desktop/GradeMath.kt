package one.buct.desktop

import com.buct.course.academic.AcademicGrade
import com.buct.course.model.BuctGpaScale
import java.util.Locale

internal data class GradeBasis(val credits: Double, val points: Double, val courses: Int,
                               val repeats: Int, val makeup: Int) {
    val average: Double? get() = if (credits > 0) points / credits else null
}

// These decisions follow Android GradesScreen.effectiveGpaPoint and pickBetterGradeAttempt.
private fun AcademicGrade.courseKey(): String = if (code.isNotBlank()) "code:" + code.trim().uppercase(Locale.ROOT)
    else "name:" + name.trim().replace('（','(').replace('）',')').replace(" ","")

private fun AcademicGrade.validCredits() = credits.toDoubleOrNull()?.takeIf { it.isFinite() && it > 0 }

private fun AcademicGrade.effectivePoint(): Double? {
    val raw = score.trim()
    if ("素质教育" in type || "体育" in name || BuctGpaScale.isPassFailGrade(raw) ||
        raw.lowercase(Locale.ROOT) in setOf("", "--", "null", "未出分", "缓考", "免修", "缺考")) return null
    gradePoint.toDoubleOrNull()?.takeIf { it in 0.0..BuctGpaScale.MAX_GPA }?.let { return it }
    val numeric = raw.toDoubleOrNull()
    if (numeric != null && numeric !in 0.0..100.0) return null
    if (("补考" in type || "补考" in detail) && BuctGpaScale.isCreditEarned(raw)) return 1.0
    return BuctGpaScale.gradePointFromScore(raw)
}

private val attemptOrder = compareBy<AcademicGrade>({ it.effectivePoint() ?: -1.0 },
    { it.score.toDoubleOrNull()?.takeIf(Double::isFinite) ?: -1.0 }, { it.term })

private fun bestAttempts(rows: List<AcademicGrade>) = rows
    .filter { it.name.isNotBlank() && it.validCredits() != null }
    .groupBy { it.courseKey() }.values.map { it.maxWith(attemptOrder) }

internal fun earnedGradeCredits(grades: List<AcademicGrade>) =
    bestAttempts(grades.filter { BuctGpaScale.isCreditEarned(it.score) }).sumOf { it.validCredits()!! }

internal fun gradeBasis(grades: List<AcademicGrade>): GradeBasis {
    val best = bestAttempts(grades.filter { it.effectivePoint() != null })
    return GradeBasis(best.sumOf { it.validCredits()!! }, best.sumOf { it.validCredits()!! * it.effectivePoint()!! },
        best.size, grades.count { "重修" in it.type || "重修" in it.detail }, grades.count { "补考" in it.type || "补考" in it.detail })
}

internal fun targetAverage(basis: GradeBasis, target: Double, futureCredits: Double): Double? {
    if (basis.average == null || !target.isFinite() || target !in 0.0..BuctGpaScale.MAX_GPA ||
        !futureCredits.isFinite() || futureCredits <= 0) return null
    // Equivalent to (target * (existingCredits + futureCredits) - weightedPoints) / futureCredits.
    val required = target + (target * basis.credits - basis.points) / futureCredits
    return required.takeIf(Double::isFinite)?.coerceAtLeast(0.0)
}

