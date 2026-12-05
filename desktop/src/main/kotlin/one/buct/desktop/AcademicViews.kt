package one.buct.desktop

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.Divider
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.buct.course.academic.AcademicGrade
import com.buct.course.academic.AcademicScheduleEntry
import com.buct.course.model.BuctGpaScale
import com.buct.course.schedule.ScheduleWeeks
import kotlinx.coroutines.delay
import java.nio.file.Files
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale
import javax.swing.JFileChooser
import javax.swing.JOptionPane
import kotlin.math.abs

internal val weekdays = listOf("一", "二", "三", "四", "五", "六", "日")

private fun courseTone(name: String, isDark: Boolean): Color {
    val palette = if (isDark) {
        listOf(
            Color(0xFFD97C54),
            Color(0xFF7CA0B8),
            Color(0xFF6BA889),
            Color(0xFFD49E54),
            Color(0xFFB489A0),
        )
    } else {
        listOf(
            Color(0xFFB85C38),
            Color(0xFF3E627A),
            Color(0xFF356B52),
            Color(0xFF9C6924),
            Color(0xFF7A5268),
        )
    }
    val idx = abs(name.hashCode()) % palette.size
    return palette[idx]
}

@Composable
internal fun Dashboard(
    wide: Boolean,
    courses: List<AcademicScheduleEntry>?,
    grades: List<AcademicGrade>?,
    tasks: List<LocalTask>,
    week: Int,
    date: LocalDate,
    monday: LocalDate?,
    next: AcademicScheduleEntry?,
    navigate: (View) -> Unit,
    newTask: () -> Unit,
    mini: () -> Unit,
    toggle: (String) -> Unit,
    syncing: Boolean = false,
    syncState: String = "",
) {
    val p = Theme.current
    var selected by remember { mutableStateOf(date) }
    var month by remember { mutableStateOf(YearMonth.from(date)) }

    val parsedCourses = remember(courses) {
        courses.orEmpty().map { it to ScheduleWeeks.parse(it.weeks) }
    }

    fun lessonsFor(d: LocalDate): List<AcademicScheduleEntry> {
        val m = monday ?: return emptyList()
        val w = Math.floorDiv(ChronoUnit.DAYS.between(m, d), 7L).toInt() + 1
        return parsedCourses
            .filter { (entry, parsed) -> entry.day == d.dayOfWeek.value && parsed.visibleIn(w) }
            .map { it.first }
            .sortedBy { it.startPeriod }
    }

    val todayLessons = remember(parsedCourses, monday, date) {
        if (monday == null) emptyList() else lessonsFor(date)
    }
    val selectedLessons = remember(parsedCourses, monday, selected) {
        if (monday == null) emptyList() else lessonsFor(selected)
    }
    val pendingTasks = remember(tasks) { tasks.filter { !it.done }.sortedBy { it.due } }
    val todayPendingTasks = remember(pendingTasks, date) { pendingTasks.filter { it.due == date } }
    val selectedTasks = remember(tasks, selected) { tasks.filter { it.due == selected } }
    val selectedTaskIds = remember(selectedTasks) { selectedTasks.map { it.id }.toSet() }
    val upcomingOtherTasks = remember(pendingTasks, selectedTaskIds) {
        pendingTasks.filterNot { it.id in selectedTaskIds }.take(6)
    }
    val todayWeekNum = remember(monday, date) {
        monday?.let { Math.floorDiv(ChronoUnit.DAYS.between(it, date), 7L).toInt() + 1 }
    }
    val selectedWeekNum = remember(monday, selected) {
        monday?.let { Math.floorDiv(ChronoUnit.DAYS.between(it, selected), 7L).toInt() + 1 }
    }
    val weekCourses = remember(parsedCourses, week) {
        parsedCourses.filter { (_, parsed) -> parsed.visibleIn(week) }.map { it.first }
    }
    val earnedGpa = remember(grades) { grades?.let { weightedGpa(it) } }

    // Guard strictly: only show a next class in today's hero if semester start is known and the course is genuinely today.
    val todayNext = next?.takeIf { monday != null && it.day == date.dayOfWeek.value }
    val nextStartClock = todayNext?.let { periodStarts.getOrNull(it.startPeriod - 1) }
    val nextEndClock = todayNext?.let { periodEnds.getOrNull(it.endPeriod - 1) }

    fun selectDay(target: LocalDate) {
        selected = target
        month = YearMonth.from(target)
    }

    @Composable
    fun editorialAgenda(mod: Modifier, compactHeader: Boolean) {
        val selectedWeekStart = selected.minusDays((selected.dayOfWeek.value - 1).toLong())
        CardBox(mod) {
            if (compactHeader) {
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        EditorialTitle(
                            "${selected.monthValue} 月 ${selected.dayOfMonth} 日 · 周${weekdays[selected.dayOfWeek.value - 1]}",
                            size = 18,
                            weight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f),
                            lines = 1,
                        )
                        if (selected == date) {
                            Tag("今天", active = true)
                        } else if (selectedWeekNum != null && selectedWeekNum in 1..25) {
                            Tag("第 $selectedWeekNum 周")
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (selected != date) {
                            Action("回到今天", { selectDay(date) })
                        }
                        Action("新建待办", newTask, primary = true)
                    }
                }
            } else {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    EditorialTitle(
                        "${selected.monthValue} 月 ${selected.dayOfMonth} 日 · 周${weekdays[selected.dayOfWeek.value - 1]}",
                        size = 18,
                        weight = FontWeight.SemiBold,
                        lines = 1,
                    )
                    if (selected == date) {
                        Tag("今天", active = true)
                    } else if (selectedWeekNum != null && selectedWeekNum in 1..25) {
                        Tag("第 $selectedWeekNum 周")
                    }
                    Spacer(Modifier.weight(1f))
                    if (selected != date) {
                        Action("回到今天", { selectDay(date) })
                    }
                    Action("新建待办", newTask, primary = true)
                }
            }

            // Inline week strip for fast day & week switching
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(pillShape)
                    .background(p.soft.copy(alpha = 0.65f))
                    .padding(horizontal = 6.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Box(
                    Modifier
                        .size(30.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(role = Role.Button) { selectDay(selected.minusWeeks(1)) },
                    contentAlignment = Alignment.Center,
                ) {
                    Label("‹", 15, p.secondary, FontWeight.Bold, lines = 1)
                }
                for (i in 0..6) {
                    val d = selectedWeekStart.plusDays(i.toLong())
                    val isSel = d == selected
                    val isToday = d == date
                    val hasItem = (monday != null && lessonsFor(d).isNotEmpty()) || tasks.any { !it.done && it.due == d }
                    Column(
                        Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (isSel) p.accent else Color.Transparent)
                            .border(
                                width = if (isToday && !isSel) 1.dp else 0.dp,
                                color = if (isToday && !isSel) p.signal else Color.Transparent,
                                shape = RoundedCornerShape(8.dp),
                            )
                            .clickable(role = Role.Button) { selectDay(d) }
                            .padding(vertical = 5.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Label(
                            value = weekdays[i],
                            size = 10,
                            color = if (isSel) p.inkOnAccent.copy(alpha = 0.84f) else p.secondary,
                            weight = FontWeight.Medium,
                            lines = 1,
                        )
                        Label(
                            value = d.dayOfMonth.toString(),
                            size = 12,
                            color = if (isSel) p.inkOnAccent else if (isToday) p.signal else p.text,
                            weight = if (isSel || isToday) FontWeight.Bold else FontWeight.Medium,
                            lines = 1,
                        )
                        Box(
                            Modifier
                                .size(3.5.dp)
                                .clip(CircleShape)
                                .background(
                                    when {
                                        !hasItem -> Color.Transparent
                                        isSel -> p.inkOnAccent.copy(alpha = 0.85f)
                                        else -> p.signal
                                    }
                                )
                        )
                    }
                }
                Box(
                    Modifier
                        .size(30.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(role = Role.Button) { selectDay(selected.plusWeeks(1)) },
                    contentAlignment = Alignment.Center,
                ) {
                    Label("›", 15, p.secondary, FontWeight.Bold, lines = 1)
                }
            }

            // Continuous editorial playlist of classes and tasks
            if (monday != null && selectedLessons.isNotEmpty()) {
                Row(
                    Modifier.fillMaxWidth().padding(top = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Label("当日课程 · ${selectedLessons.size} 门", 12, p.secondary, FontWeight.SemiBold, lines = 1)
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .clickable(role = Role.Button) { navigate(View.SCHEDULE) }
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    ) {
                        Label("查看周课表 ›", 12, p.signal, FontWeight.Medium, lines = 1)
                    }
                }

                Column(Modifier.fillMaxWidth()) {
                    selectedLessons.forEachIndexed { idx, c ->
                        if (idx > 0) Divider(color = p.border.copy(alpha = 0.50f))
                        val tone = courseTone(c.name, p.isDark)
                        val startT = periodStarts.getOrNull(c.startPeriod - 1).orEmpty()
                        val endT = periodEnds.getOrNull(c.endPeriod - 1).orEmpty()
                        val isCurrentNext = selected == date && c == todayNext
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (isCurrentNext) p.tint.copy(alpha = 0.65f) else Color.Transparent)
                                .clickable(role = Role.Button) { navigate(View.SCHEDULE) }
                                .padding(horizontal = 10.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Box(Modifier.width(3.5.dp).height(34.dp).clip(RoundedCornerShape(3.dp)).background(tone))
                            Column(Modifier.width(52.dp), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                                MonoLabel(startT.ifBlank { "第${c.startPeriod}节" }, 12, p.text, FontWeight.Bold)
                                MonoLabel(endT.ifBlank { "第${c.endPeriod}节" }, 10, p.secondary)
                            }
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Label(c.name, 14, p.text, FontWeight.SemiBold, lines = 1)
                                val meta = buildString {
                                    append("第 ${c.startPeriod}–${c.endPeriod} 节")
                                    append(" · ")
                                    append(c.location.ifBlank { "地点待定" })
                                    if (c.teacher.isNotBlank()) append(" · ${c.teacher}")
                                }
                                Label(meta, 12, p.secondary, lines = 1)
                            }
                            if (isCurrentNext) {
                                Tag("下一节", active = true)
                            }
                        }
                    }
                }
            }

            if (selectedTasks.isNotEmpty()) {
                if (monday != null && selectedLessons.isNotEmpty()) {
                    Divider(color = p.border.copy(alpha = 0.65f))
                }
                Label("当日待办 · ${selectedTasks.size} 项", 12, p.secondary, FontWeight.SemiBold, lines = 1)
                Column(Modifier.fillMaxWidth()) {
                    selectedTasks.forEachIndexed { idx, t ->
                        if (idx > 0) Divider(color = p.border.copy(alpha = 0.50f))
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .clickable(role = Role.Checkbox) { toggle(t.id) }
                                .padding(horizontal = 10.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            CleanCheckIndicator(checked = t.done)
                            Label(
                                value = t.title,
                                size = 13,
                                color = if (t.done) p.secondary else p.text,
                                weight = if (t.done) FontWeight.Normal else FontWeight.Medium,
                                modifier = Modifier.weight(1f),
                                lines = 2,
                            )
                            Tag(if (t.done) "已完成" else "待完成", active = !t.done)
                        }
                    }
                }
            }

            if ((monday == null || selectedLessons.isEmpty()) && selectedTasks.isEmpty()) {
                val emptyText = when {
                    courses == null -> "尚未同步本学期课表，点击顶部“同步教务”获取。"
                    monday == null -> "尚未校准第一教学周，可在周课表中设定学期首日。"
                    selected == date -> "今天没有已记录的课程或到期待办。"
                    else -> "${selected.monthValue} 月 ${selected.dayOfMonth} 日没有已记录的课程或待办。"
                }
                Empty(emptyText)
            }

            if (upcomingOtherTasks.isNotEmpty()) {
                Divider(color = p.border.copy(alpha = 0.65f))
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Label("近期未完成待办", 12, p.secondary, FontWeight.SemiBold, lines = 1)
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .clickable(role = Role.Button) { navigate(View.TASKS) }
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    ) {
                        Label("全部待办 ›", 12, p.signal, FontWeight.Medium, lines = 1)
                    }
                }
                Column(Modifier.fillMaxWidth()) {
                    upcomingOtherTasks.forEachIndexed { idx, t ->
                        if (idx > 0) Divider(color = p.border.copy(alpha = 0.45f))
                        val diff = ChronoUnit.DAYS.between(date, t.due)
                        val urgency = when {
                            diff < 0 -> "已逾期"
                            diff == 0L -> "今天"
                            diff == 1L -> "明天"
                            else -> "${diff}天后"
                        }
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .clickable(role = Role.Checkbox) { toggle(t.id) }
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            CleanCheckIndicator(checked = t.done)
                            MonoLabel(
                                text = t.due.format(DateTimeFormatter.ofPattern("MM/dd")),
                                size = 11,
                                color = if (diff <= 0L) p.signal else p.secondary,
                                weight = FontWeight.SemiBold,
                            )
                            Label(t.title, 13, p.text, FontWeight.Medium, modifier = Modifier.weight(1f), lines = 1)
                            Label(
                                value = urgency,
                                size = 11,
                                color = if (diff <= 0L) p.signal else p.secondary,
                                weight = FontWeight.SemiBold,
                                lines = 1,
                            )
                        }
                    }
                }
            }
        }
    }

    @Composable
    fun companionRail(mod: Modifier) {
        Column(mod, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            // Companion month calendar
            CardBox(Modifier.fillMaxWidth()) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    EditorialTitle("${month.year} 年 ${month.monthValue} 月", size = 15, weight = FontWeight.SemiBold, modifier = Modifier.weight(1f), lines = 1)
                    Action("‹", { month = month.minusMonths(1) })
                    Action("›", { month = month.plusMonths(1) })
                }

                Row(Modifier.fillMaxWidth()) {
                    weekdays.forEach { wd ->
                        Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                            Label(wd, 11, p.secondary, FontWeight.Medium, lines = 1)
                        }
                    }
                }

                val start = month.atDay(1).minusDays((month.atDay(1).dayOfWeek.value - 1).toLong())
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    for (row in 0..5) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                            for (col in 0..6) {
                                val day = start.plusDays((row * 7 + col).toLong())
                                val active = day == selected
                                val isToday = day == date
                                val inMonth = day.month == month.month
                                val hasTask = tasks.any { !it.done && it.due == day }
                                val hasClass = monday != null && lessonsFor(day).isNotEmpty()
                                Column(
                                    Modifier
                                        .weight(1f)
                                        .height(28.dp)
                                        .clip(RoundedCornerShape(7.dp))
                                        .background(if (active) p.accent else Color.Transparent)
                                        .border(
                                            width = if (isToday && !active) 1.dp else 0.dp,
                                            color = if (isToday && !active) p.signal else Color.Transparent,
                                            shape = RoundedCornerShape(7.dp),
                                        )
                                        .clickable(role = Role.Button) { selectDay(day) }
                                        .padding(vertical = 1.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.Center,
                                ) {
                                    Label(
                                        value = day.dayOfMonth.toString(),
                                        size = 11,
                                        color = when {
                                            active -> p.inkOnAccent
                                            isToday -> p.signal
                                            inMonth -> p.text
                                            else -> p.secondary.copy(alpha = 0.48f)
                                        },
                                        weight = if (active || isToday) FontWeight.Bold else FontWeight.Normal,
                                        lines = 1,
                                    )
                                    if (hasTask || hasClass) {
                                        Box(
                                            Modifier
                                                .size(3.dp)
                                                .clip(CircleShape)
                                                .background(
                                                    when {
                                                        active -> p.inkOnAccent
                                                        hasTask -> p.signal
                                                        else -> p.secondary.copy(alpha = 0.65f)
                                                    }
                                                )
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Secondary companion links & workspace shortcuts
            CardBox(Modifier.fillMaxWidth()) {
                Label("快捷入口", 13, p.secondary, FontWeight.SemiBold, lines = 1)
                val links = listOf(
                    Triple(
                        "周课表",
                        when {
                            courses == null -> "尚未同步"
                            monday == null -> "待校准教学周"
                            else -> "第 $week 周 · ${weekCourses.size} 堂"
                        },
                        { navigate(View.SCHEDULE) },
                    ),
                    Triple(
                        "成绩单",
                        when {
                            grades == null -> "尚未同步"
                            earnedGpa != null -> "GPA %.2f".format(Locale.ROOT, earnedGpa)
                            else -> "${grades.size} 门记录"
                        },
                        { navigate(View.GRADES) },
                    ),
                    Triple(
                        "待办清单",
                        "${pendingTasks.size} 项未完成",
                        { navigate(View.TASKS) },
                    ),
                    Triple(
                        "日程小窗",
                        todayNext?.name ?: "置顶查看今日安排",
                        mini,
                    ),
                )
                Column(Modifier.fillMaxWidth()) {
                    links.forEachIndexed { idx, (title, sub, onClick) ->
                        if (idx > 0) Divider(color = p.border.copy(alpha = 0.50f))
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .clickable(role = Role.Button, onClick = onClick)
                                .padding(horizontal = 6.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Label(title, 13, p.text, FontWeight.Medium, lines = 1)
                            Spacer(Modifier.weight(1f))
                            Label(sub, 12, p.secondary, lines = 1)
                            Label("›", 13, p.secondary, lines = 1)
                        }
                    }
                }
                if (syncing || syncState.isNotBlank()) {
                    Divider(color = p.border.copy(alpha = 0.50f))
                    Row(
                        Modifier.fillMaxWidth().padding(top = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(7.dp),
                    ) {
                        Box(
                            Modifier
                                .size(7.dp)
                                .clip(CircleShape)
                                .background(
                                    when {
                                        syncing -> p.signal
                                        syncState == "已同步" || syncState == "演示数据" -> p.good
                                        else -> p.secondary
                                    }
                                )
                        )
                        Label(
                            value = if (syncing) "正在同步教务数据…" else "数据状态：$syncState",
                            size = 11,
                            color = p.secondary,
                            lines = 1,
                        )
                    }
                }
            }
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val availW = maxWidth
        val splitColumns = wide || availW >= 820.dp
        val compactHero = availW < 620.dp

        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // Original architectural ink-drawing hero (First Teaching Building: campus-paper / campus-dusk)
            EditorialCoverSurface(
                placement = CampusArtPlacement.HOME_TEACHING_BUILDING,
                compact = compactHero,
                minHeight = 264.dp,
                photoHeightCompact = 158.dp,
                textFraction = 0.52f,
            ) { cover ->
                val dateHeading = buildString {
                    append("${date.monthValue} 月 ${date.dayOfMonth} 日 · 周${weekdays[date.dayOfWeek.value - 1]}")
                    if (todayWeekNum != null && todayWeekNum in 1..25) {
                        append(" · 第 $todayWeekNum 周")
                    } else if (monday == null) {
                        append(" · 未校准教学周")
                    }
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Label(dateHeading, size = 12, color = cover.muted, weight = FontWeight.Medium, lines = 1)
                    if (syncing) {
                        Box(
                            Modifier
                                .clip(RoundedCornerShape(12.dp))
                                .background(cover.accent.copy(alpha = 0.16f))
                                .padding(horizontal = 8.dp, vertical = 2.dp),
                        ) {
                            Label("同步中", size = 11, color = cover.accent, weight = FontWeight.SemiBold, lines = 1)
                        }
                    }
                }

                val heroTitle = when {
                    todayNext != null -> todayNext.name
                    courses == null -> "尚未同步本学期课表"
                    monday == null -> "请先校准第一教学周"
                    todayLessons.isNotEmpty() -> "今日课程已全部结束"
                    else -> "今日无排课"
                }
                EditorialTitle(
                    value = heroTitle,
                    size = if (compactHero) 23 else 27,
                    color = cover.title,
                    weight = FontWeight.SemiBold,
                    lines = 2,
                )

                if (todayNext != null) {
                    val clockRange = listOfNotNull(nextStartClock, nextEndClock).joinToString("–")
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        if (clockRange.isNotBlank()) {
                            TabularFigure(
                                value = clockRange,
                                size = 16,
                                color = cover.accent,
                                weight = FontWeight.SemiBold,
                            )
                        }
                        Label(
                            value = "第 ${todayNext.startPeriod}–${todayNext.endPeriod} 节",
                            size = 13,
                            color = cover.body,
                            weight = FontWeight.Medium,
                            lines = 1,
                        )
                    }
                    val roomTeacher = listOfNotNull(
                        todayNext.location.takeIf { it.isNotBlank() },
                        todayNext.teacher.takeIf { it.isNotBlank() },
                    ).joinToString(" · ").ifBlank { "地点与教师信息待补充" }
                    Label(roomTeacher, size = 13, color = cover.body, lines = 2)
                } else {
                    val truthfulPrompt = when {
                        courses == null -> "点击上方“同步教务”获取本学期课表与成绩，本机待办可随时记录。"
                        monday == null -> "在周课表中设定第一教学周的周一，首页将自动对照显示今日课程。"
                        todayLessons.isNotEmpty() -> buildString {
                            append("今日共 ${todayLessons.size} 门课程已完成")
                            if (todayPendingTasks.isNotEmpty()) append(" · 今日尚有 ${todayPendingTasks.size} 项到期待办")
                        }
                        todayPendingTasks.isNotEmpty() -> "今日到期：${todayPendingTasks.first().title}" +
                            if (todayPendingTasks.size > 1) " 等 ${todayPendingTasks.size} 项待办" else ""
                        pendingTasks.isNotEmpty() -> "近期有 ${pendingTasks.size} 项未完成待办，可在下方清单查看。"
                        else -> "今天没有排课或到期事项。"
                    }
                    Label(truthfulPrompt, size = 13, color = cover.body, lines = 2)
                }

                Spacer(Modifier.height(2.dp))

                Row(
                    Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    EditorialCoverPrimaryButton(
                        label = if (courses != null && monday == null) "校准教学周" else "打开日程小窗",
                        cover = cover,
                        onClick = { if (courses != null && monday == null) navigate(View.SCHEDULE) else mini() },
                    )
                    EditorialCoverChip(
                        title = "周课表",
                        value = when {
                            courses == null -> "未同步"
                            monday == null -> "待校准"
                            else -> "今日 ${todayLessons.size} 门"
                        },
                        cover = cover,
                        onClick = { navigate(View.SCHEDULE) },
                    )
                    EditorialCoverChip(
                        title = "成绩",
                        value = when {
                            grades == null -> "未同步"
                            earnedGpa != null -> "GPA %.2f".format(Locale.ROOT, earnedGpa)
                            else -> "${grades.size} 门"
                        },
                        cover = cover,
                        onClick = { navigate(View.GRADES) },
                    )
                    EditorialCoverChip(
                        title = "待办",
                        value = "${pendingTasks.size} 项",
                        cover = cover,
                        onClick = { navigate(View.TASKS) },
                    )
                }
            }

            if (splitColumns) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    editorialAgenda(Modifier.weight(1f), compactHeader = availW < 960.dp)
                    companionRail(Modifier.width(282.dp))
                }
            } else {
                editorialAgenda(Modifier.fillMaxWidth(), compactHeader = availW < 560.dp)
                companionRail(Modifier.fillMaxWidth())
            }
        }
    }
}

@Composable
internal fun DataLine(left: String, main: String, right: String) {
    val p = Theme.current
    Divider(color = p.border.copy(alpha = 0.7f))
    Row(
        Modifier.fillMaxWidth().heightIn(min = 34.dp).padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        MonoLabel(left, size = 12, color = p.secondary, weight = FontWeight.SemiBold, modifier = Modifier.widthIn(min = 56.dp), lines = 2)
        Label(main, 13, color = p.text, weight = FontWeight.Medium, modifier = Modifier.weight(1f), lines = 2)
        if (right.isNotBlank()) {
            Label(right, 12, color = p.secondary, modifier = Modifier.widthIn(max = 150.dp), lines = 2)
        }
    }
}

private data class ScheduleSlotLayout(
    val entry: AcademicScheduleEntry,
    val lane: Int,
    val laneCount: Int,
)

private fun layoutDaySlots(entries: List<AcademicScheduleEntry>): List<ScheduleSlotLayout> {
    if (entries.isEmpty()) return emptyList()
    val sorted = entries.sortedWith(
        compareBy<AcademicScheduleEntry> { it.startPeriod }
            .thenByDescending { it.endPeriod - it.startPeriod }
            .thenBy { it.name }
    )
    val clusters = mutableListOf<MutableList<AcademicScheduleEntry>>()
    var clusterMaxEnd = -1
    for (item in sorted) {
        val s = item.startPeriod.coerceAtLeast(1)
        val e = item.endPeriod.coerceAtLeast(s)
        if (clusters.isEmpty() || s > clusterMaxEnd) {
            clusters += mutableListOf(item)
            clusterMaxEnd = e
        } else {
            clusters.last() += item
            if (e > clusterMaxEnd) clusterMaxEnd = e
        }
    }
    val laidOut = mutableListOf<ScheduleSlotLayout>()
    for (cluster in clusters) {
        val laneEnds = mutableListOf<Int>()
        val assigned = mutableListOf<Pair<AcademicScheduleEntry, Int>>()
        for (item in cluster) {
            val s = item.startPeriod.coerceAtLeast(1)
            val e = item.endPeriod.coerceAtLeast(s)
            var laneIdx = -1
            for (i in laneEnds.indices) {
                if (laneEnds[i] < s) {
                    laneIdx = i
                    laneEnds[i] = e
                    break
                }
            }
            if (laneIdx < 0) {
                laneIdx = laneEnds.size
                laneEnds += e
            }
            assigned += item to laneIdx
        }
        val total = laneEnds.size.coerceAtLeast(1)
        for ((item, lane) in assigned) {
            laidOut += ScheduleSlotLayout(item, lane, total)
        }
    }
    return laidOut
}

private fun currentPeriodMarkerPosition(now: LocalTime, periodCount: Int): Float? {
    val starts = List(periodCount) { idx -> periodStarts.getOrNull(idx)?.let { runCatching { LocalTime.parse(it) }.getOrNull() } }
    val ends = List(periodCount) { idx -> periodEnds.getOrNull(idx)?.let { runCatching { LocalTime.parse(it) }.getOrNull() } }
    for (i in 0 until periodCount) {
        val s = starts[i] ?: continue
        val e = ends[i] ?: continue
        if (!now.isBefore(s) && !now.isAfter(e)) {
            val spanMin = ChronoUnit.MINUTES.between(s, e).coerceAtLeast(1L)
            val passedMin = ChronoUnit.MINUTES.between(s, now).coerceIn(0L, spanMin)
            return i + passedMin.toFloat() / spanMin.toFloat()
        }
        val nextS = starts.getOrNull(i + 1)
        if (nextS != null && now.isAfter(e) && now.isBefore(nextS)) {
            return (i + 1).toFloat()
        }
    }
    return null
}

@Composable
internal fun ScheduleView(
    courses: List<AcademicScheduleEntry>?,
    week: Int,
    setWeek: (Int) -> Unit,
    monday: LocalDate?,
    setMonday: () -> Unit,
    wide: Boolean,
    report: (String) -> Unit,
    edit: () -> Unit,
) {
    val p = Theme.current
    var allDays by remember { mutableStateOf(true) }
    var selected by remember(week, courses) { mutableStateOf<AcademicScheduleEntry?>(null) }
    var nowClock by remember { mutableStateOf(LocalTime.now(campusZone)) }

    LaunchedEffect(Unit) {
        while (true) {
            delay(60_000)
            nowClock = LocalTime.now(campusZone)
        }
    }

    val active = remember(courses, week) {
        courses.orEmpty()
            .filter { ScheduleWeeks.parse(it.weeks).visibleIn(week) }
            .sortedWith(compareBy<AcademicScheduleEntry> { it.day }.thenBy { it.startPeriod }.thenBy { it.name })
    }
    val today = LocalDate.now(campusZone)
    val days = if (allDays) 7 else 5
    val first = monday?.plusWeeks((week - 1).toLong())
    val lastVisibleDate = first?.plusDays((days - 1).toLong())
    val todayColIndex = remember(first, days, today) {
        if (first == null) null
        else (0 until days).firstOrNull { first.plusDays(it.toLong()) == today }
    }
    val periodCount = remember(active) {
        maxOf(12, periodStarts.size, active.maxOfOrNull { it.endPeriod } ?: 12).coerceAtMost(14)
    }
    val dayLayouts = remember(active, days) {
        (1..days).associateWith { d -> layoutDaySlots(active.filter { it.day == d }) }
    }
    val defaultCompactDay = remember(week, todayColIndex, active, days) {
        todayColIndex?.plus(1)
            ?: active.firstOrNull { it.day in 1..days }?.day
            ?: 1
    }
    var compactDay by remember(week, first) { mutableStateOf(defaultCompactDay) }
    var compactAgendaAll by remember { mutableStateOf(false) }
    var showWeekList by remember { mutableStateOf(false) }

    fun exportIcs() {
        if (monday == null) {
            report("请先设置第一教学周的周一")
            return
        }
        val chooser = JFileChooser().apply { selectedFile = java.io.File("北化课表.ics") }
        if (chooser.showSaveDialog(null) == JFileChooser.APPROVE_OPTION) {
            val target = chooser.selectedFile
            if (!target.exists() || JOptionPane.showConfirmDialog(
                    null,
                    "替换已有日历文件？",
                    "导出课表",
                    JOptionPane.YES_NO_OPTION,
                ) == JOptionPane.YES_OPTION
            ) {
                runCatching { Files.writeString(target.toPath(), exportCalendar(courses.orEmpty(), monday)) }
                    .onSuccess { report("已导出日历") }
                    .onFailure { report(it.message ?: "导出失败") }
            }
        }
    }

    val weekRangeLabel = if (first != null && lastVisibleDate != null) {
        "${first.monthValue} 月 ${first.dayOfMonth} 日 – ${lastVisibleDate.monthValue} 月 ${lastVisibleDate.dayOfMonth} 日 · ${active.size} 堂排课"
    } else {
        "未校准学期首日 · ${active.size} 堂排课"
    }

    @Composable
    fun weekStepper(showClockArt: Boolean) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (monday != null) {
                val actualWeek = Math.floorDiv(ChronoUnit.DAYS.between(monday, today), 7L).toInt() + 1
                Action("今天", {
                    selected = null
                    compactAgendaAll = false
                    showWeekList = false
                    compactDay = today.dayOfWeek.value
                    if (compactDay > 5) allDays = true
                    setWeek(actualWeek)
                }, primary = false, enabled = actualWeek in 1..25)
            }
            Action("‹", { setWeek(week - 1) }, enabled = week > 1)
            Action("›", { setWeek(week + 1) }, enabled = week < 25)
            Column(Modifier.padding(start = 4.dp), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                EditorialTitle("第 $week 周", size = 20, color = p.text, weight = FontWeight.SemiBold, lines = 1)
                Label(weekRangeLabel, 11, p.secondary, lines = 1)
            }
            if (showClockArt) {
                Spacer(Modifier.width(4.dp))
                CampusSpotIllustration(
                    placement = CampusArtPlacement.SCHEDULE_CLOCK_TOWER,
                    width = 128.dp,
                    height = 62.dp,
                )
            }
        }
    }

    @Composable
    fun controlButtons() {
        Row(
            Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(7.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // Segmented 5-day / 7-day toggle
            Row(
                Modifier
                    .clip(pillShape)
                    .background(p.soft)
                    .border(1.dp, p.border, pillShape)
                    .padding(3.dp),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                listOf(false to "工作日", true to "全周").forEach { (modeAll, caption) ->
                    val chosen = allDays == modeAll
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(7.dp))
                            .background(if (chosen) p.surface else Color.Transparent)
                            .clickable(role = Role.Tab) {
                                if (allDays != modeAll) {
                                    selected = null
                                    if (!modeAll && compactDay > 5) compactDay = 1
                                    allDays = modeAll
                                }
                            }
                            .padding(horizontal = 10.dp, vertical = 5.dp),
                    ) {
                        Label(
                            value = caption,
                            size = 12,
                            color = if (chosen) p.text else p.secondary,
                            weight = if (chosen) FontWeight.SemiBold else FontWeight.Normal,
                            lines = 1,
                        )
                    }
                }
            }
            Action("自定义课程", edit)
            Action("校准日期", setMonday, primary = monday == null)
            Action("导出 ICS", { exportIcs() }, enabled = !courses.isNullOrEmpty())
        }
    }

    @Composable
    fun courseInspectorContent(c: AcademicScheduleEntry, onBack: () -> Unit) {
        val tone = courseTone(c.name, p.isDark)
        val colDate = first?.plusDays((c.day - 1).toLong())
        val timeSpan = listOfNotNull(
            periodStarts.getOrNull(c.startPeriod - 1),
            periodEnds.getOrNull(c.endPeriod - 1),
        ).joinToString("–")

        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Label("课程详情", 13, p.secondary, FontWeight.SemiBold, modifier = Modifier.weight(1f), lines = 1)
            Action("关闭", onBack)
        }

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.Top) {
            Box(Modifier.padding(top = 3.dp).width(3.5.dp).height(40.dp).clip(RoundedCornerShape(3.dp)).background(tone))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                EditorialTitle(c.name, size = 18, color = p.text, weight = FontWeight.SemiBold, lines = 3)
                if (timeSpan.isNotBlank()) {
                    TabularFigure(
                        value = timeSpan,
                        size = 15,
                        color = p.signal,
                        weight = FontWeight.SemiBold,
                    )
                }
                Label("第 ${c.startPeriod}–${c.endPeriod} 节", 12, p.secondary, FontWeight.Medium, lines = 1)
            }
        }

        Divider(color = p.border.copy(alpha = 0.65f))

        val dayLabel = buildString {
            append("周${weekdays.getOrElse(c.day - 1) { "?" }}")
            if (colDate != null) append(" · ${colDate.monthValue} 月 ${colDate.dayOfMonth} 日")
        }
        val metaRows = listOf(
            "日期" to dayLabel,
            "地点" to c.location.ifBlank { "地点待定" },
            "教师" to c.teacher.ifBlank { "教师待定" },
            "周次" to c.weeks.ifBlank { "未标明" },
        )
        Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
            metaRows.forEach { (k, v) ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                    Label(k, 12, p.secondary, modifier = Modifier.width(46.dp), lines = 1)
                    Label(v, 13, p.text, FontWeight.Medium, modifier = Modifier.weight(1f), lines = 3)
                }
            }
        }
    }

    @Composable
    fun sideInspectorPanel(mod: Modifier) {
        val c = selected
        Column(
            mod
                .clip(shape)
                .background(p.surface)
                .border(1.dp, p.border, shape)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (c != null) {
                courseInspectorContent(c) { selected = null }
            } else {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    EditorialTitle("本周课程", size = 16, color = p.text, weight = FontWeight.SemiBold, modifier = Modifier.weight(1f), lines = 1)
                    Label("${active.size} 堂", 12, p.signal, FontWeight.SemiBold, lines = 1)
                }
                Label("点击左侧时间网格或下方条目查看详情。", 12, p.secondary, lines = 2)
                Divider(color = p.border.copy(alpha = 0.65f))

                if (active.isEmpty()) {
                    Empty("第 $week 周无排课")
                } else {
                    Column(Modifier.fillMaxWidth()) {
                        active.forEachIndexed { idx, entry ->
                            if (idx > 0) Divider(color = p.border.copy(alpha = 0.45f))
                            val tone = courseTone(entry.name, p.isDark)
                            val startClock = periodStarts.getOrNull(entry.startPeriod - 1).orEmpty()
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable(role = Role.Button) { selected = entry }
                                    .padding(horizontal = 6.dp, vertical = 9.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(9.dp),
                            ) {
                                Box(Modifier.width(3.dp).height(28.dp).clip(RoundedCornerShape(2.dp)).background(tone))
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Label(entry.name, 13, p.text, FontWeight.SemiBold, lines = 1)
                                    val sub = buildString {
                                        append("周${weekdays.getOrElse(entry.day - 1) { "?" }}")
                                        if (startClock.isNotBlank()) append(" $startClock")
                                        append(" · ${entry.startPeriod}–${entry.endPeriod}节")
                                        if (entry.location.isNotBlank()) append(" · ${entry.location}")
                                    }
                                    Label(sub, 11, p.secondary, lines = 1)
                                }
                                Label("›", 13, p.secondary, lines = 1)
                            }
                        }
                    }
                }
            }
        }
    }

    @Composable
    fun weekTimeGrid(mod: Modifier) {
        val periodHeight = 58.dp
        val totalHeight = periodHeight * periodCount
        val gutterWidth = 72.dp
        val nowMarkerPos = remember(nowClock, periodCount, todayColIndex) {
            if (todayColIndex == null) null else currentPeriodMarkerPosition(nowClock, periodCount)
        }

        Column(
            mod
                .clip(shape)
                .background(p.surface)
                .border(1.dp, p.border, shape),
        ) {
            // Sticky-looking spacious weekday & date header
            Row(
                Modifier
                    .fillMaxWidth()
                    .background(p.surface)
                    .padding(vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.width(gutterWidth), contentAlignment = Alignment.Center) {
                    Label("节次", 11, p.secondary, FontWeight.Medium, lines = 1)
                }
                for (d in 1..days) {
                    val colDate = first?.plusDays((d - 1).toLong())
                    val isTodayCol = colDate != null && colDate == today
                    Column(
                        Modifier.weight(1f),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Label(
                            value = "周${weekdays[d - 1]}",
                            size = 11,
                            color = if (isTodayCol) p.signal else p.secondary,
                            weight = if (isTodayCol) FontWeight.Bold else FontWeight.Medium,
                            lines = 1,
                        )
                        if (colDate != null) {
                            Box(
                                Modifier
                                    .size(30.dp)
                                    .clip(CircleShape)
                                    .background(if (isTodayCol) p.signal else Color.Transparent),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = colDate.dayOfMonth.toString(),
                                    maxLines = 1,
                                    style = TextStyle(
                                        color = if (isTodayCol) (if (p.isDark) Color(0xFF181614) else Color(0xFFFAF7F1)) else p.text,
                                        fontSize = 14.sp,
                                        fontWeight = if (isTodayCol) FontWeight.Bold else FontWeight.SemiBold,
                                        fontFamily = UiFont.current,
                                        fontFeatureSettings = "tnum",
                                    ),
                                )
                            }
                        }
                    }
                }
            }

            Divider(color = p.border)

            // Vertically scrollable full-span time grid
            Row(
                Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .verticalScroll(rememberScrollState()),
            ) {
                // Time gutter with actual period numbers and clock times
                Box(
                    Modifier
                        .width(gutterWidth)
                        .height(totalHeight)
                        .background(p.specimenSurface.copy(alpha = 0.55f)),
                ) {
                    for (pr in 1..periodCount) {
                        val startClock = periodStarts.getOrNull(pr - 1).orEmpty()
                        val endClock = periodEnds.getOrNull(pr - 1).orEmpty()
                        Column(
                            Modifier
                                .offset(y = periodHeight * (pr - 1))
                                .fillMaxWidth()
                                .height(periodHeight)
                                .padding(horizontal = 8.dp, vertical = 4.dp),
                            horizontalAlignment = Alignment.End,
                            verticalArrangement = Arrangement.spacedBy(1.dp),
                        ) {
                            MonoLabel(
                                text = "第${pr}节",
                                size = 10,
                                color = p.secondary,
                                weight = FontWeight.Medium,
                            )
                            if (startClock.isNotBlank()) {
                                MonoLabel(
                                    text = startClock,
                                    size = 11,
                                    color = p.text,
                                    weight = FontWeight.Bold,
                                )
                            }
                            if (endClock.isNotBlank()) {
                                MonoLabel(
                                    text = endClock,
                                    size = 9,
                                    color = p.secondary.copy(alpha = 0.85f),
                                )
                            }
                        }
                    }
                }

                Box(Modifier.width(1.dp).height(totalHeight).background(p.border))

                // Day columns with continuous grid lines, true duration blocks, overlap lanes, and current-time line
                Box(Modifier.weight(1f).height(totalHeight)) {
                    val hairline = p.border.copy(alpha = if (p.isDark) 0.55f else 0.70f)
                    val breakLine = p.border
                    val todayWash = p.tint.copy(alpha = if (p.isDark) 0.24f else 0.36f)
                    val nowColor = p.nowLine

                    Canvas(Modifier.matchParentSize()) {
                        val colW = size.width / days
                        val rowH = size.height / periodCount

                        if (todayColIndex != null) {
                            drawRect(
                                color = todayWash,
                                topLeft = Offset(todayColIndex * colW, 0f),
                                size = androidx.compose.ui.geometry.Size(colW, size.height),
                            )
                        }

                        for (pr in 1 until periodCount) {
                            val y = pr * rowH
                            val isSessionBreak = pr == 4 || pr == 8
                            drawLine(
                                color = if (isSessionBreak) breakLine else hairline,
                                start = Offset(0f, y),
                                end = Offset(size.width, y),
                                strokeWidth = if (isSessionBreak) 1.5.dp.toPx() else 1.dp.toPx(),
                            )
                        }

                        for (c in 1 until days) {
                            val x = c * colW
                            drawLine(
                                color = hairline,
                                start = Offset(x, 0f),
                                end = Offset(x, size.height),
                                strokeWidth = 1.dp.toPx(),
                            )
                        }

                        if (todayColIndex != null && nowMarkerPos != null) {
                            val y = (nowMarkerPos * rowH).coerceIn(2f, size.height - 2f)
                            val xStart = todayColIndex * colW
                            val xEnd = xStart + colW
                            drawLine(
                                color = nowColor,
                                start = Offset(xStart, y),
                                end = Offset(xEnd, y),
                                strokeWidth = 2.dp.toPx(),
                            )
                            drawCircle(
                                color = nowColor,
                                radius = 4.dp.toPx(),
                                center = Offset(xStart + 3.dp.toPx(), y),
                            )
                        }
                    }

                    Row(Modifier.fillMaxSize()) {
                        for (d in 1..days) {
                            val slots = dayLayouts[d].orEmpty()
                            BoxWithConstraints(Modifier.weight(1f).fillMaxHeight().clipToBounds()) {
                                val colW = maxWidth
                                slots.forEach { slot ->
                                    val c = slot.entry
                                    val startP = c.startPeriod.coerceIn(1, periodCount)
                                    val endP = c.endPeriod.coerceIn(startP, periodCount)
                                    val span = (endP - startP + 1).coerceAtLeast(1)
                                    val blockH = (periodHeight * span - 4.dp).coerceAtLeast(38.dp)
                                    val topY = periodHeight * (startP - 1) + 2.dp
                                    val usableW = (colW - 4.dp).coerceAtLeast(0.dp)
                                    val laneGap = minOf(2.dp, usableW / (2f * slot.laneCount))
                                    val laneW = ((usableW - laneGap * (slot.laneCount - 1)) / slot.laneCount).coerceAtLeast(0.dp)
                                    val leftX = 2.dp + (laneW + laneGap) * slot.lane

                                    val isSelected = selected == c
                                    val tone = courseTone(c.name, p.isDark)
                                    val blockShape = RoundedCornerShape(8.dp)
                                    val bgColor = if (isSelected) tone else tone.copy(alpha = if (p.isDark) 0.22f else 0.14f)
                                    val borderCol = if (isSelected) p.text else tone.copy(alpha = if (p.isDark) 0.55f else 0.45f)
                                    val titleColor = if (isSelected) (if (p.isDark) Color(0xFF0A1118) else Color.White) else p.text
                                    val metaColor = if (isSelected) titleColor.copy(alpha = 0.85f) else p.secondary
                                    val timeSpan = listOfNotNull(
                                        periodStarts.getOrNull(c.startPeriod - 1),
                                        periodEnds.getOrNull(c.endPeriod - 1),
                                    ).joinToString("–")

                                    Row(
                                        Modifier
                                            .offset(x = leftX, y = topY)
                                            .width(laneW)
                                            .height(blockH)
                                            .clip(blockShape)
                                            .background(bgColor)
                                            .border(if (isSelected) 1.5.dp else 1.dp, borderCol, blockShape)
                                            .clickable(role = Role.Button) { selected = if (isSelected) null else c },
                                    ) {
                                        Box(
                                            Modifier
                                                .width(if (slot.laneCount > 1) 2.5.dp else 3.5.dp)
                                                .fillMaxHeight()
                                                .background(if (isSelected) titleColor.copy(alpha = 0.45f) else tone)
                                        )
                                        Column(
                                            Modifier
                                                .weight(1f)
                                                .fillMaxHeight()
                                                .padding(horizontal = if (slot.laneCount > 1) 4.dp else 6.dp, vertical = 4.dp),
                                            verticalArrangement = Arrangement.spacedBy(2.dp),
                                        ) {
                                            Label(
                                                value = c.name,
                                                size = if (slot.laneCount > 1) 10 else 11,
                                                color = titleColor,
                                                weight = FontWeight.SemiBold,
                                                lines = if (span >= 2) 2 else 1,
                                            )
                                            if (blockH >= 52.dp && timeSpan.isNotBlank()) {
                                                MonoLabel(
                                                    text = if (slot.laneCount > 1) "${c.startPeriod}-${c.endPeriod}节" else timeSpan,
                                                    size = 9,
                                                    color = metaColor,
                                                )
                                            }
                                            if (blockH >= 72.dp && c.location.isNotBlank()) {
                                                Label(
                                                    value = c.location,
                                                    size = 10,
                                                    color = metaColor,
                                                    lines = if (span >= 3) 2 else 1,
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    @Composable
    fun compactDailyAgenda(mod: Modifier) {
        val activeDay = compactDay.coerceIn(1, days)
        val picked = selected
        Column(mod.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (picked != null) {
                CardBox(Modifier.fillMaxWidth()) {
                    courseInspectorContent(picked) { selected = null }
                }
            }

            // Weekday picker bar + full-week agenda toggle
            CardBox(Modifier.fillMaxWidth()) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    for (d in 1..days) {
                        val colDate = first?.plusDays((d - 1).toLong())
                        val isToday = colDate != null && colDate == today
                        val isPicked = !compactAgendaAll && activeDay == d
                        val hasClasses = active.any { it.day == d }
                        Column(
                            Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(8.dp))
                                .background(if (isPicked) p.accent else Color.Transparent)
                                .border(
                                    width = if (isToday && !isPicked) 1.dp else 0.dp,
                                    color = if (isToday && !isPicked) p.accent else Color.Transparent,
                                    shape = RoundedCornerShape(8.dp),
                                )
                                .clickable(role = Role.Tab) {
                                    selected = null
                                    compactDay = d
                                    compactAgendaAll = false
                                }
                                .padding(vertical = 6.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Label(
                                value = weekdays[d - 1],
                                size = 11,
                                color = if (isPicked) p.inkOnAccent else if (isToday) p.accent else p.secondary,
                                weight = if (isPicked || isToday) FontWeight.Bold else FontWeight.Medium,
                                lines = 1,
                            )
                            if (colDate != null) {
                                Label(
                                    value = colDate.dayOfMonth.toString(),
                                    size = 11,
                                    color = if (isPicked) p.inkOnAccent else p.text,
                                    weight = FontWeight.SemiBold,
                                    lines = 1,
                                )
                            }
                            Box(
                                Modifier
                                    .size(3.5.dp)
                                    .clip(CircleShape)
                                    .background(
                                        when {
                                            !hasClasses -> Color.Transparent
                                            isPicked -> p.inkOnAccent
                                            else -> p.signal
                                        }
                                    )
                            )
                        }
                    }
                    Action(
                        label = "全周",
                        onClick = { selected = null; compactAgendaAll = !compactAgendaAll },
                        primary = compactAgendaAll,
                    )
                }

                Divider(color = p.border.copy(alpha = 0.65f))

                val shownDays = if (compactAgendaAll) (1..days).filter { d -> active.any { it.day == d } } else listOf(activeDay)
                if (shownDays.isEmpty() || (!compactAgendaAll && dayLayouts[activeDay].isNullOrEmpty())) {
                    Empty(
                        if (compactAgendaAll) "第 $week 周无排课"
                        else "周${weekdays[activeDay - 1]}暂无排课"
                    )
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        shownDays.forEach { d ->
                            val colDate = first?.plusDays((d - 1).toLong())
                            val isToday = colDate != null && colDate == today
                            if (compactAgendaAll) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Label(
                                        value = buildString {
                                            append("周${weekdays[d - 1]}")
                                            if (colDate != null) append(" · ${colDate.monthValue}月${colDate.dayOfMonth}日")
                                        },
                                        size = 13,
                                        color = if (isToday) p.accent else p.secondary,
                                        weight = FontWeight.Bold,
                                        lines = 1,
                                    )
                                    if (isToday) Tag("今天", active = true)
                                }
                            }
                            val slots = dayLayouts[d].orEmpty()
                            slots.forEach { slot ->
                                val c = slot.entry
                                val isSelected = selected == c
                                val tone = courseTone(c.name, p.isDark)
                                val startClock = periodStarts.getOrNull(c.startPeriod - 1).orEmpty()
                                val endClock = periodEnds.getOrNull(c.endPeriod - 1).orEmpty()
                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .clip(pillShape)
                                        .background(if (isSelected) p.tint else p.specimenSurface)
                                        .border(if (isSelected) 1.5.dp else 1.dp, if (isSelected) p.accent else p.border, pillShape)
                                        .clickable(role = Role.Button) { selected = if (isSelected) null else c }
                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    Box(Modifier.width(3.5.dp).height(38.dp).clip(RoundedCornerShape(3.dp)).background(tone))
                                    Column(Modifier.width(52.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        MonoLabel(startClock.ifBlank { "第${c.startPeriod}节" }, 12, p.text, FontWeight.Bold)
                                        MonoLabel(endClock.ifBlank { "第${c.endPeriod}节" }, 10, p.secondary)
                                    }
                                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Label(c.name, 14, p.text, FontWeight.SemiBold, lines = 2)
                                        val detail = buildString {
                                            append("第 ${c.startPeriod}–${c.endPeriod} 节")
                                            append(" · ")
                                            append(c.location.ifBlank { "地点待定" })
                                            if (c.teacher.isNotBlank()) append(" · ${c.teacher}")
                                        }
                                        Label(detail, 12, p.secondary, lines = 2)
                                    }
                                    if (slot.laneCount > 1) {
                                        Tag("重叠", active = false)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val availW = maxWidth
        val compactGrid = availW < 700.dp
        val showSideInspector = wide || availW >= 980.dp
        val compactHeader = availW < 960.dp
        val showClockArt = availW >= 780.dp

        Column(
            Modifier
                .fillMaxSize()
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // Spacious editorial week control bar with unobtrusive clock-tower spot illustration on comfortable/wide windows
            CardBox(Modifier.fillMaxWidth()) {
                if (compactHeader) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        weekStepper(showClockArt = showClockArt)
                        controlButtons()
                    }
                } else {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        weekStepper(showClockArt = showClockArt)
                        controlButtons()
                    }
                }
            }

            if (courses == null) {
                Empty("尚未同步本学期课表，请点击上方“同步教务”。")
                return@Column
            }

            if (compactGrid) {
                compactDailyAgenda(Modifier.fillMaxWidth().weight(1f))
            } else if (showSideInspector) {
                Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    weekTimeGrid(Modifier.weight(1f).fillMaxHeight())
                    sideInspectorPanel(Modifier.width(276.dp).fillMaxHeight())
                }
            } else {
                val picked = selected
                Column(Modifier.fillMaxWidth().weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Action(if (showWeekList) "返回周网格" else "全周课程清单", {
                        selected = null
                        showWeekList = !showWeekList
                    })
                    if (showWeekList) {
                        sideInspectorPanel(Modifier.fillMaxWidth().weight(1f))
                    } else {
                        if (picked != null) {
                            CardBox(Modifier.fillMaxWidth()) {
                                courseInspectorContent(picked) { selected = null }
                            }
                        }
                        weekTimeGrid(Modifier.fillMaxWidth().weight(1f))
                    }
                }
            }
        }
    }
}

@Composable
internal fun GradesView(book: GradeBook, allTerms: Boolean, setAllTerms: (Boolean) -> Unit) {
    val p = Theme.current
    val basis = remember(book.all) { book.all?.let(::gradeBasis) }
    val official = book.official?.point
    val source = when {
        official != null -> "学校学业情况页公布"
        basis?.average != null -> "按全部学期成绩估算 · ${basis.courses} 门计绩课程"
        book.all != null -> "全部学期暂无可计绩成绩"
        else -> "尚无学校累计值或完整成绩"
    }
    Column(Modifier.fillMaxSize()) {
        CardBox(Modifier.fillMaxWidth().padding(start = 18.dp, end = 18.dp, top = 14.dp)) {
            Section("累计绩点") {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Action("所选学期", { setAllTerms(false) }, primary = !allTerms)
                    Action("全部学期", { setAllTerms(true) }, primary = allTerms)
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                TabularFigure((official ?: basis?.average)?.let { "%.2f".format(Locale.ROOT, it) } ?: "—",
                    size = 25, color = p.signal, weight = FontWeight.SemiBold)
                Label(source, 12, p.secondary, lines = 2)
            }
        }
        GradeTable(if (allTerms) book.all else book.semester, allTerms)
    }
}

@Composable
private fun GradeTable(data: List<AcademicGrade>?, allTerms: Boolean) {
    val p = Theme.current
    var search by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf("全部") }
    var bandFilter by remember { mutableStateOf<Int?>(null) }

    if (data == null) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp)) {
            Empty(if (allTerms) "尚未取得全部学期成绩，可点击“同步教务”重试。" else "尚未取得所选学期成绩，可点击“同步教务”重试。")
        }
        return
    }

    val gpa = remember(data) { weightedGpa(data) }
    val credits = remember(data) { earnedGradeCredits(data) }
    val passedCount = remember(data) { data.count { BuctGpaScale.isCreditEarned(it.score) } }
    val passRatio = if (data.isEmpty()) null else (passedCount.toFloat() / data.size)
    val bands = listOf(
        Triple(0, "90–100", 90..100),
        Triple(1, "80–89", 80..89),
        Triple(2, "70–79", 70..79),
        Triple(3, "60–69", 60..69),
        Triple(4, "0–59", 0..59),
    )
    val nonNumericCount = remember(data) { data.count { it.score.toDoubleOrNull() == null } }
    val highScoreCount = remember(data) { data.count { (it.score.toDoubleOrNull() ?: -1.0) >= 90.0 } }

    @Composable
    fun metricBlock(title: String, figure: String, note: String, valueColor: Color, mod: Modifier) {
        Column(mod.padding(horizontal = 4.dp, vertical = 2.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Label(title, 12, p.secondary, FontWeight.Medium, lines = 1)
            TabularFigure(
                value = figure,
                size = 28,
                color = valueColor,
                weight = FontWeight.SemiBold,
            )
            Label(note, 11, p.secondary, lines = 1)
        }
    }

    @Composable
    fun bandFilterTile(idx: Int, title: String, range: IntRange, mod: Modifier) {
        val count = data.count { g -> g.score.toDoubleOrNull()?.toInt()?.let { it in range } == true }
        val ratio = if (data.isEmpty()) 0f else count.toFloat() / data.size
        val active = bandFilter == idx
        val barColor = when (idx) {
            0 -> p.signal
            1 -> p.good
            4 -> p.nowLine
            else -> p.secondary
        }
        Column(
            mod
                .clip(pillShape)
                .background(if (active) p.tint else p.specimenSurface)
                .border(if (active) 1.5.dp else 1.dp, if (active) p.signal else p.border, pillShape)
                .clickable(role = Role.Button) { bandFilter = if (active) null else idx }
                .padding(horizontal = 11.dp, vertical = 9.dp),
            verticalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                MonoLabel(title, 11, if (active) p.text else p.secondary, FontWeight.SemiBold)
                MonoLabel("${count}门", 11, if (count > 0) barColor else p.secondary, FontWeight.Bold)
            }
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(5.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(p.border.copy(alpha = 0.45f)),
            ) {
                if (ratio > 0f) {
                    Box(
                        Modifier
                            .fillMaxWidth(ratio.coerceIn(0.06f, 1f))
                            .fillMaxHeight()
                            .clip(RoundedCornerShape(4.dp))
                            .background(barColor)
                    )
                }
            }
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val availW = maxWidth
        val wideSummary = availW >= 760.dp
        val wideTable = availW >= 660.dp

        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // Compact transcript summary strip with solid tabular numbers (no orb/dot-matrix hero)
            CardBox(Modifier.fillMaxWidth()) {
                if (wideSummary) {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        metricBlock(
                            title = "加权平均 GPA",
                            figure = gpa?.let { "%.2f".format(Locale.ROOT, it) } ?: "—",
                            note = if (allTerms) "按全部学期可计成绩计算" else "按所选学期可计成绩计算",
                            valueColor = p.signal,
                            mod = Modifier.weight(1.25f),
                        )
                        Box(Modifier.width(1.dp).height(56.dp).background(p.border))
                        metricBlock(
                            title = "已获学分",
                            figure = "%.1f".format(Locale.ROOT, credits),
                            note = "已通过 $passedCount 门课程",
                            valueColor = p.text,
                            mod = Modifier.weight(1f),
                        )
                        Box(Modifier.width(1.dp).height(56.dp).background(p.border))
                        metricBlock(
                            title = "已出成绩",
                            figure = data.size.toString(),
                            note = passRatio?.let { "通过率 ${(it * 100).toInt()}%" } ?: "暂无已出成绩",
                            valueColor = p.text,
                            mod = Modifier.weight(1f),
                        )
                        Box(Modifier.width(1.dp).height(56.dp).background(p.border))
                        metricBlock(
                            title = "90 分及以上",
                            figure = highScoreCount.toString(),
                            note = if (nonNumericCount > 0) "另含等级制 $nonNumericCount 门" else "百分制实录统计",
                            valueColor = p.text,
                            mod = Modifier.weight(1f),
                        )
                    }
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            metricBlock(
                                title = "加权平均 GPA",
                                figure = gpa?.let { "%.2f".format(Locale.ROOT, it) } ?: "—",
                                note = if (allTerms) "全部学期可计成绩" else "所选学期可计成绩",
                                valueColor = p.signal,
                                mod = Modifier.weight(1f),
                            )
                            metricBlock(
                                title = "已获学分",
                                figure = "%.1f".format(Locale.ROOT, credits),
                                note = "已通过 $passedCount 门",
                                valueColor = p.text,
                                mod = Modifier.weight(1f),
                            )
                        }
                        Divider(color = p.border.copy(alpha = 0.65f))
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            metricBlock(
                                title = "已出成绩",
                                figure = data.size.toString(),
                                note = passRatio?.let { "通过率 ${(it * 100).toInt()}%" } ?: "暂无记录",
                                valueColor = p.text,
                                mod = Modifier.weight(1f),
                            )
                            metricBlock(
                                title = "90 分及以上",
                                figure = highScoreCount.toString(),
                                note = if (nonNumericCount > 0) "等级制 $nonNumericCount 门" else "百分制实录",
                                valueColor = p.text,
                                mod = Modifier.weight(1f),
                            )
                        }
                    }
                }
            }

            // Interactive score-band distribution filter
            CardBox(Modifier.fillMaxWidth()) {
                Section("分数段分布") {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (nonNumericCount > 0) {
                            Label("另含等级制 $nonNumericCount 门", 11, p.secondary, lines = 1)
                        }
                        if (bandFilter != null) {
                            Action("清除分段", { bandFilter = null })
                        }
                    }
                }
                if (availW >= 680.dp) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        bands.forEach { (idx, title, range) -> bandFilterTile(idx, title, range, Modifier.weight(1f)) }
                    }
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            bands.take(3).forEach { (idx, title, range) -> bandFilterTile(idx, title, range, Modifier.weight(1f)) }
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            bands.drop(3).forEach { (idx, title, range) -> bandFilterTile(idx, title, range, Modifier.weight(1f)) }
                        }
                    }
                }
            }

            GradePlanning(data)

            // Clean transcript-style ledger
            CardBox(Modifier.fillMaxWidth()) {
                val selectedRange = bandFilter?.let { idx -> bands.firstOrNull { it.first == idx }?.third }
                val rows = data.filter { g ->
                    val matchType = filter == "全部" || g.type == filter
                    val matchSearch = g.name.contains(search, true) || g.code.contains(search, true)
                    val matchBand = selectedRange == null || g.score.toDoubleOrNull()?.toInt()?.let { it in selectedRange } == true
                    matchType && matchSearch && matchBand
                }

                Section("成绩单明细") {
                    Label("显示 ${rows.size} / 共 ${data.size} 门", 12, p.secondary, lines = 1)
                }

                Input(search, { search = it }, "搜索课程名称或课程代码", Modifier.fillMaxWidth())

                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    (listOf("全部") + data.map { it.type }.filter { it.isNotBlank() }.distinct().take(6)).forEach { t ->
                        Action(t, { filter = t }, primary = t == filter)
                    }
                }

                if (rows.isEmpty()) {
                    Empty(if (data.isEmpty()) "学校已返回此范围内无成绩。" else "没有符合条件的成绩记录。")
                } else {
                    Column(Modifier.fillMaxWidth()) {
                        if (wideTable) {
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 8.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Label("课程名称 / 代码", 11, p.secondary, FontWeight.SemiBold, modifier = Modifier.weight(1f), lines = 1)
                                Label("性质", 11, p.secondary, FontWeight.SemiBold, modifier = Modifier.width(104.dp), lines = 1)
                                Text(
                                    text = "学分",
                                    modifier = Modifier.width(64.dp),
                                    textAlign = TextAlign.End,
                                    style = TextStyle(color = p.secondary, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, fontFamily = UiFont.current),
                                )
                                Text(
                                    text = "成绩",
                                    modifier = Modifier.width(74.dp),
                                    textAlign = TextAlign.End,
                                    style = TextStyle(color = p.secondary, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, fontFamily = UiFont.current),
                                )
                            }
                        }

                        rows.forEach { g ->
                            Divider(color = p.border.copy(alpha = 0.55f))
                            val num = g.score.toDoubleOrNull()
                            val earned = BuctGpaScale.isCreditEarned(g.score)
                            val scoreColor = when {
                                num != null && num >= 90.0 -> p.signal
                                earned -> p.good
                                else -> p.nowLine
                            }

                            if (wideTable) {
                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 8.dp, vertical = 11.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Label(g.name, 14, p.text, FontWeight.SemiBold, lines = 2)
                                        if (g.code.isNotBlank()) MonoLabel(g.code, 11, p.secondary)
                                        if (allTerms) Label(g.term.ifBlank { "学期未标明" }, 11, p.secondary)
                                    }
                                    Box(Modifier.width(104.dp), contentAlignment = Alignment.CenterStart) {
                                        if (g.type.isNotBlank()) Tag(g.type, active = false)
                                        else Label("—", 12, p.secondary, lines = 1)
                                    }
                                    Text(
                                        text = g.credits.ifBlank { "—" },
                                        modifier = Modifier.width(64.dp),
                                        textAlign = TextAlign.End,
                                        maxLines = 1,
                                        style = TextStyle(
                                            color = p.text,
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.Medium,
                                            fontFamily = FontFamily.Monospace,
                                            fontFeatureSettings = "tnum",
                                        ),
                                    )
                                    Box(Modifier.width(74.dp), contentAlignment = Alignment.CenterEnd) {
                                        Text(
                                            text = g.score.ifBlank { "—" },
                                            maxLines = 1,
                                            style = TextStyle(
                                                color = scoreColor,
                                                fontSize = 15.sp,
                                                fontWeight = FontWeight.Bold,
                                                fontFamily = FontFamily.Monospace,
                                                fontFeatureSettings = "tnum",
                                            ),
                                        )
                                    }
                                }
                            } else {
                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 6.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                        Label(g.name, 14, p.text, FontWeight.SemiBold, lines = 2)
                                        if (allTerms) Label(g.term.ifBlank { "学期未标明" }, 11, p.secondary)
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        ) {
                                            if (g.code.isNotBlank()) MonoLabel(g.code, 10, p.secondary)
                                            if (g.type.isNotBlank()) Label(g.type, 11, p.secondary, lines = 1)
                                            MonoLabel("${g.credits.ifBlank { "—" }} 学分", 11, p.secondary)
                                        }
                                    }
                                    Text(
                                        text = g.score.ifBlank { "—" },
                                        maxLines = 1,
                                        style = TextStyle(
                                            color = scoreColor,
                                            fontSize = 16.sp,
                                            fontWeight = FontWeight.Bold,
                                            fontFamily = FontFamily.Monospace,
                                            fontFeatureSettings = "tnum",
                                        ),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
