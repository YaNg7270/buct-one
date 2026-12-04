package one.buct.desktop

import com.buct.course.academic.AcademicGrade
import com.buct.course.academic.AcademicScheduleEntry
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.nio.file.Files
import java.time.LocalDate
import kotlin.test.*

class DeskDataTest {
    @get:Rule val temp=TemporaryFolder()
    private val start=LocalDate.of(2026,9,7)
    private val term=Term(2026,1)

    @Test fun independentWindowsAccountsRetainOnlyTheirOwnCache(){
        val dir=temp.root.toPath();val a=DeskStore(dir,"local-alice")
        val list=listOf(AcademicScheduleEntry("TEST-COURSE","TEST-TEACHER","TEST-ROOM",1,1,2,"1-3"))
        a.saveSchedule(term,list)
        val fresh=DeskStore(dir,"local-alice")
        assertEquals(list,fresh.schedule(term))
        assertNull(DeskStore(dir,"local-bob").schedule(term))
        assertNull(fresh.schedule(Term(2025,2)))
        Files.walk(dir).use{paths->paths.filter{ Files.isRegularFile(it) }.forEach{file->
            assertFalse(Files.readAllBytes(file).toString(Charsets.ISO_8859_1).contains("TEST-"))
        }}
        a.saveGrades(term,emptyList())
        assertEquals(emptyList(),fresh.grades(term))
    }

    @Test fun calendarHonorsOddWeeksShanghaiTimeAndEscapesNames(){
        val row=AcademicScheduleEntry("中文,课名;测试","教师","A,101",1,1,2,"1-3(单)")
        val text=exportCalendar(listOf(row),start)
        assertEquals(2,"BEGIN:VEVENT".toRegex().findAll(text).count())
        assertTrue("DTSTART:20260907T000000Z" in text)
        assertTrue("DTSTART:20260921T000000Z" in text)
        assertTrue("SUMMARY:中文\\,课名\\;测试" in text)
        assertTrue(text.split("\r\n").all{it.toByteArray().size<=75})
        assertFailsWith<IllegalArgumentException>{exportCalendar(listOf(row.copy(weeks="待确认")),start)}
    }

    @Test fun gpaUsesCreditsAndSkipsPassFail(){
        assertEquals(3.25,weightedGpa(listOf(AcademicGrade("A","90","1","4"),AcademicGrade("B","80","3","3"),AcademicGrade("C","合格","8","4"))))
        assertNull(weightedGpa(emptyList()))
    }
}

