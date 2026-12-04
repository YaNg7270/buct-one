package one.buct.desktop

import com.buct.course.academic.AcademicGrade
import kotlin.test.*

class GradePlanningTest {
    @Test fun weightedBestAttemptsAndExclusions() {
        fun row(name: String, score: String, credits: String, point: String, code: String, detail: String = "") =
            AcademicGrade(name,score,credits,point,code=code,detail=detail)
        val result = gradeBasis(listOf(row("课程甲","50","3","0","A"),row("课程甲","90","3","4.0","A","重修"),
            row("课程乙","80","1","","B","补考"),row("体育课程","99","2","4.33","C"),
            row("两级课","P","2","4","D"),row("未评","","2","4","E"),row("坏学分","80","NaN","3","F")))
        assertEquals(4.0,result.credits)
        assertEquals(3.25,result.average)
        assertEquals(1,result.makeup)
        assertEquals(1,result.repeats)
        assertEquals(3.75,targetAverage(result,3.5,4.0))
    }

    @Test fun insufficientDataAndUnreachableTargets() {
        assertNull(targetAverage(gradeBasis(emptyList()),3.5,10.0))
        val base = gradeBasis(listOf(AcademicGrade("离线样例","95","2","","必修")))
        assertEquals(4.33,base.average)
        assertNull(targetAverage(base,3.5,0.0))
        assertNull(targetAverage(base,Double.NaN,2.0))
        assertEquals(0.0,targetAverage(base,0.0,1.0))
        val low = gradeBasis(listOf(AcademicGrade("课程","40","3","","必修")))
        assertTrue(targetAverage(low,4.0,1.0)!! > 4.33)
    }
}
