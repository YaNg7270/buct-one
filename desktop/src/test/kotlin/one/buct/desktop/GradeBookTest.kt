package one.buct.desktop

import com.buct.course.academic.AcademicGrade
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlin.test.*

class GradeBookTest {
    @get:Rule val temp = TemporaryFolder()
    private val first = Term(2024, 1)
    private val second = Term(2024, 2)
    private val fall = listOf(
        AcademicGrade("甲", "90", "6", "4", term="2024-2025-1", code="A"),
        AcademicGrade("乙", "40", "2", "0", term="2024-2025-1", code="B"),
    )
    private val spring = listOf(
        AcademicGrade("乙", "80", "2", "3", term="2024-2025-2", code="B", detail="重修"),
        AcademicGrade("丙", "60", "1", "1", term="2024-2025-2", code="C"),
        AcademicGrade("实践", "P", "1", "", term="2024-2025-2", code="D"),
    )
    private fun store(user: String = "synthetic-alpha") = DeskStore(temp.root.toPath(), user)
    private fun noRequest(): Nothing = throw AssertionError("unexpected fetch")

    @Test fun weightedCumulativeAndOfficialSurviveAccountAndTermChanges() {
        val rows = fall + spring
        val db = store()
        val (loaded, errors) = db.syncGradeBook(first, db.gradeBook(first), false, { rows }, ::noRequest, { 3.56 })
        assertTrue(errors.isEmpty())
        assertEquals(fall, loaded.semester)
        assertEquals(31.0 / 9.0, weightedGpa(loaded.all!!))
        assertNotEquals((weightedGpa(fall)!! + weightedGpa(spring)!!) / 2.0, weightedGpa(rows))
        assertEquals(10.0, earnedGradeCredits(rows))
        db.saveAcademicSelection(second, true)
        val reopened = store()
        assertEquals(second to true, reopened.academicSelection())
        val cached = reopened.gradeBook(second)
        assertEquals(spring, cached.semester)
        assertEquals(3.56, cached.official?.point)
        assertFalse(cached.needsSync)
        assertEquals(cached, reopened.syncGradeBook(second, cached, false, ::noRequest, ::noRequest, ::noRequest).first)
        assertEquals(GradeBook(), store("synthetic-beta").gradeBook(second))
        assertNull(store("synthetic-beta").academicSelection())
    }

    @Test fun emptyArchiveSurvivesRestartAndPartialFailuresPreserveResults() {
        val initial = store()
        val empty = initial.syncGradeBook(first, initial.gradeBook(first), false, { emptyList() }, ::noRequest, { null })
        assertTrue(empty.second.isEmpty())
        val db = store()
        val cached = db.gradeBook(second)
        assertFalse(cached.needsSync)
        assertEquals(emptyList(), cached.semester)
        assertNull(weightedGpa(cached.all!!))
        val (kept, errors) = db.syncGradeBook(second, cached, true, { throw IOException("offline") },
            ::noRequest, { throw IOException("offline") })
        assertEquals(2, errors.size)
        assertEquals(cached, kept)
        assertEquals(cached, store().gradeBook(second))
    }

    @Test fun legacySemesterRemainsUsableWhenArchiveFailsAndUnknownTermsUseDedicatedQuery() {
        val db = store()
        db.saveGrades(first, fall)
        val legacy = store().gradeBook(first)
        assertEquals(fall, legacy.semester)
        assertNull(legacy.all)
        val (partial, failures) = db.syncGradeBook(first, legacy, false,
            { throw IOException("offline") }, ::noRequest, { 0.0 })
        assertEquals(1, failures.size)
        assertEquals(fall, partial.semester)
        assertEquals(0.0, partial.official?.point)
        val (updated, success) = db.syncGradeBook(second, store().gradeBook(second), false,
            { fall + spring.map { it.copy(term="") } }, { spring }, ::noRequest)
        assertTrue(success.isEmpty())
        assertEquals(spring, updated.semester)
        val reopened = store()
        assertEquals(fall, reopened.gradeBook(first).semester)
        assertEquals(spring, reopened.gradeBook(second).semester)
    }

    @Test fun futureEmptySemesterCannotClearKnownHistoricalTranscript() {
        val db = store()
        val rows = fall + spring
        val future = Term(2027, 1)
        db.saveGrades(first, fall)
        val (partial, errors) = db.syncGradeBook(future, db.gradeBook(future), false, { emptyList() },
            { emptyList() }, { null })
        assertEquals(1, errors.size)
        assertEquals(emptyList(), partial.semester)
        assertNull(partial.all)
        assertEquals(fall, store().gradeBook(first).semester)
        db.saveAllGrades(rows)
        val previous = db.gradeBook(future)
        val (kept, failures) = db.syncGradeBook(future, previous, true, { emptyList() }, ::noRequest, { 3.56 })
        assertEquals(1, failures.size)
        assertEquals(emptyList(), kept.semester)
        assertEquals(rows, store().gradeBook(second).all)
    }

    @Test fun corruptedFilesAreIsolatedAndOnlyMissingPartsAreAutomaticallyRefetched() {
        val db = store()
        val rows = fall + spring
        db.saveGrades(first, fall)
        db.saveAllGrades(rows)
        db.saveOfficialGpa(OfficialGpa(3.56))
        fun corrupt(name: String) = Files.walk(temp.root.toPath()).use { paths ->
            Files.write(paths.filter { it.fileName.toString() == name }.findFirst().get(), byteArrayOf(1,2,3))
        }
        corrupt("official-gpa.dat")
        val issues = mutableListOf<String>()
        val withoutOfficial = store().gradeBook(first) { issues += it }
        assertEquals(listOf("学校累计绩点"), issues)
        assertEquals(rows, withoutOfficial.all)
        assertEquals(fall, withoutOfficial.semester)
        assertEquals(3.56, db.syncGradeBook(first, withoutOfficial, false, ::noRequest, ::noRequest, { 3.56 }).first.official?.point)
        corrupt("grades-all.dat")
        issues.clear()
        val withoutArchive = store().gradeBook(first) { issues += it }
        assertEquals(listOf("全部学期成绩"), issues)
        assertEquals(fall, withoutArchive.semester)
        assertEquals(3.56, withoutArchive.official?.point)
        assertEquals(rows, db.syncGradeBook(first, withoutArchive, false, { rows }, ::noRequest, ::noRequest).first.all)
        corrupt("grades-${first.key}.dat")
        assertEquals(fall, store().gradeBook(first).semester)
        assertEquals(fall, store().grades(first))
        assertFalse(store().gradeBook(first).needsSync)
    }

    @Test fun sixHourExpiryIncludesEmptyArchivesAndLegacyFilesRemainVisible() = runBlocking {
        val dir = temp.root.toPath()
        val db = DeskStore(dir, "synthetic-demo", true)
        val saved = 1_790_000_000_000L
        val sixHours = 6 * 60 * 60 * 1000L
        var now = saved + sixHours - 1
        val gate = GradeRefresh(db) { now }
        db.saveAllGrades(emptyList(), saved)
        db.saveOfficialGpa(OfficialGpa(null))
        val (fresh, _) = gate.refresh(first, false, ::noRequest, ::noRequest, ::noRequest)
        assertEquals(emptyList(), fresh.all)
        assertFalse(fresh.archiveExpired(now))
        now++
        val (refreshed, errors) = gate.refresh(first, false, { fall }, ::noRequest, { 3.0 })
        assertTrue(errors.isEmpty())
        assertEquals(now, refreshed.savedAt)
        assertEquals(fall, db.gradeBook(first).semester)
        val path = dir.resolve("demo/grades-all.dat")
        val old = org.json.JSONObject(Files.readString(path)).apply { remove("savedAt") }
        Files.writeString(path, old.toString())
        val legacy = DeskStore(dir, "synthetic-demo", true).gradeBook(first)
        assertEquals(fall, legacy.semester)
        assertTrue(legacy.archiveExpired(now))
        assertTrue(GradeBook(savedAt = now + 1).archiveExpired(now))
    }

    @Test fun failedExpiredRefreshKeepsOldAgeAndManualRefreshBypassesRetryDelay() = runBlocking {
        val db = store()
        val saved = System.currentTimeMillis() - 7 * 60 * 60 * 1000L
        var now = saved + 7 * 60 * 60 * 1000L
        val gate = GradeRefresh(db) { now }
        db.saveAllGrades(fall, saved)
        db.saveOfficialGpa(OfficialGpa(3.0))
        val (kept, errors) = gate.refresh(first, false, { throw IOException("offline") }, ::noRequest, { throw IOException("offline") })
        assertEquals(2, errors.size)
        assertEquals(fall, kept.all)
        assertEquals(saved, store().gradeBook(first).savedAt)
        now += 1_000
        assertEquals(fall, gate.refresh(second, false, ::noRequest, ::noRequest, ::noRequest).first.all)
        val (updated, retryErrors) = gate.refresh(second, true, { fall + spring }, ::noRequest, { 3.56 })
        assertTrue(retryErrors.isEmpty())
        assertEquals(spring, updated.semester)
        assertEquals(now, store().gradeBook(second).savedAt)
    }

    @Test fun concurrentPageAndTermEntriesShareTheInFlightArchive() = runBlocking {
        val db = store()
        val clock = System.currentTimeMillis()
        db.saveAllGrades(fall, clock - 7 * 60 * 60 * 1000L)
        db.saveOfficialGpa(OfficialGpa(3.0))
        db.saveAcademicSelection(second, true)
        val gate = GradeRefresh(db) { clock }
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val calls = AtomicInteger()
        val firstVisit = async(Dispatchers.IO) {
            gate.refresh(first, false, {
                calls.incrementAndGet()
                started.countDown()
                check(release.await(10, TimeUnit.SECONDS))
                fall + spring
            }, ::noRequest, { 3.56 })
        }
        try {
            assertTrue(started.await(10, TimeUnit.SECONDS))
            assertEquals(fall, store().gradeBook(first).semester)
            val secondVisit = async(Dispatchers.IO, start = CoroutineStart.UNDISPATCHED) {
                gate.refresh(second, false, ::noRequest, ::noRequest, ::noRequest)
            }
            assertFalse(secondVisit.isCompleted)
            release.countDown()
            assertEquals(fall, firstVisit.await().first.semester)
            assertEquals(spring, secondVisit.await().first.semester)
            assertEquals(1, calls.get())
            assertEquals(second to true, store().academicSelection())
        } finally { release.countDown() }
    }
}
