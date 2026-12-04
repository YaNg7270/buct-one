package one.buct.desktop

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.buct.course.academic.AcademicGrade
import com.buct.course.model.BuctGpaScale
import java.util.Locale
import kotlin.math.ceil

internal data class GradeBasis(val credits: Double, val points: Double, val courses: Int,
                               val repeats: Int, val makeup: Int) {
    val average: Double? get() = if (credits > 0) points / credits else null
}

internal fun gradeBasis(grades: List<AcademicGrade>): GradeBasis {
    val best = linkedMapOf<String,Pair<Double,Double>>()
    var repeats = 0
    var makeup = 0
    for (grade in grades) {
        val nature = grade.detail + " " + grade.type
        if ("重修" in nature) repeats++
        if ("补考" in nature) makeup++
        val name = grade.name.trim()
        val score = grade.score.trim()
        val credit = grade.credits.toDoubleOrNull()?.takeIf { it.isFinite() && it > 0 } ?: continue
        if (name.isEmpty() || "素质教育" in grade.type || "体育" in name ||
            BuctGpaScale.isPassFailGrade(score) || score.lowercase(Locale.ROOT) in setOf("","--","null","未出分","缓考","免修","缺考")) continue
        val point = grade.gradePoint.toDoubleOrNull()?.takeIf { it.isFinite() && it in 0.0..BuctGpaScale.MAX_GPA }
            ?: run {
                val numeric = score.toDoubleOrNull()
                when {
                    numeric != null && (!numeric.isFinite() || numeric !in 0.0..100.0) -> null
                    "补考" in nature && BuctGpaScale.isCreditEarned(score) -> 1.0
                    else -> BuctGpaScale.gradePointFromScore(score)
                }
            } ?: continue
        val key = if (grade.code.isNotBlank()) "id:" + grade.code.trim().uppercase(Locale.ROOT)
            else "name:" + name.replace('（','(').replace('）',')').replace(" ","")
        if (point > (best[key]?.first ?: -1.0)) best[key] = point to credit
    }
    return GradeBasis(best.values.sumOf { it.second },best.values.sumOf { it.first * it.second },best.size,repeats,makeup)
}

internal fun targetAverage(basis: GradeBasis, target: Double, futureCredits: Double): Double? {
    if (basis.average == null || !target.isFinite() || target !in 0.0..BuctGpaScale.MAX_GPA ||
        !futureCredits.isFinite() || futureCredits <= 0) return null
    // Equivalent to (target * (existingCredits + futureCredits) - weightedPoints) / futureCredits.
    val required = target + (target * basis.credits - basis.points) / futureCredits
    return required.takeIf(Double::isFinite)?.coerceAtLeast(0.0)
}

@Composable internal fun GradePlanning(grades: List<AcademicGrade>) {
    val basis = remember(grades) { gradeBasis(grades) }
    var target by remember { mutableStateOf("3.50") }
    var credits by remember { mutableStateOf("20") }
    fun format(v: Double) = String.format(Locale.ROOT,"%.2f",v)
    CardBox(Modifier.fillMaxWidth()) {
        Section("目标 GPA · 情景估算")
        val current = basis.average
        Label(if (current == null) "当前成绩中没有可用于学分加权的课程。"
            else "当前列表均绩 ${format(current)}，计入 ${basis.courses} 门课程，共 ${format(basis.credits)} 学分。")
        if (basis.repeats + basis.makeup > 0)
            Label("教务记录标注重修 ${basis.repeats} 条、补考 ${basis.makeup} 条。",12,Theme.current.secondary)
        Label("按当前列表及 4.33 制试算。同课程取最高记录，素质教育、体育和两级制课程不计入。官方累计 GPA 以学校公布为准。",12,Theme.current.secondary,lines=4)
        if (current != null) {
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                Input(target,{target=it.take(14)},"目标 GPA",Modifier.weight(1f))
                Input(credits,{credits=it.take(14)},"计划新增计绩学分",Modifier.weight(1f))
            }
            val need = targetAverage(basis,target.toDoubleOrNull() ?: Double.NaN,credits.toDoubleOrNull() ?: Double.NaN)
            val minimum = need?.let { format(ceil(it * 100.0 - 1e-9) / 100.0) }
            val conclusion = when {
                need == null -> "请输入 0 至 4.33 的目标 GPA 和大于零的计划学分。"
                need > BuctGpaScale.MAX_GPA + 1e-9 -> "新增课程需要均绩 $minimum，超过 4.33 上限。"
                else -> "要达到上述目标，新增课程的学分加权均绩应至少为 $minimum。"
            }
            Label(conclusion,14,Theme.current.accent,lines=3)
        }
    }
}
