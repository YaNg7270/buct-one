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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.Divider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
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
        listOf(Color(0xFF4ED8DF), Color(0xFF9B7BFF), Color(0xFFFFA94D), Color(0xFF34D382))
    } else {
        listOf(Color(0xFF0E8796), Color(0xFF5A4FCF), Color(0xFFC26D15), Color(0xFF158550))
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
    var nowClock by remember { mutableStateOf(LocalTime.now(campusZone)) }

    LaunchedEffect(Unit) {
        while (true) {
            delay(30_000)
            nowClock = LocalTime.now(campusZone)
        }
    }

    fun lessonsFor(d: LocalDate): List<AcademicScheduleEntry> {
        val w = monday?.let { Math.floorDiv(ChronoUnit.DAYS.between(it, d), 7L).toInt() + 1 } ?: week
        return courses.orEmpty()
            .filter { it.day == d.dayOfWeek.value && ScheduleWeeks.parse(it.weeks).visibleIn(w) }
            .sortedBy { it.startPeriod }
    }

    val todayLessons = remember(courses, monday, week, date) {
        if (monday == null) emptyList() else lessonsFor(date)
    }
    val selectedLessons = remember(courses, monday, week, selected) {
        if (monday == null) emptyList() else lessonsFor(selected)
    }
    val pendingTasks = remember(tasks) { tasks.filter { !it.done }.sortedBy { it.due } }
    val selectedTasks = remember(tasks, selected) { tasks.filter { it.due == selected } }
    val todayPendingCount = remember(pendingTasks, date) { pendingTasks.count { it.due == date } }
    val todayWeekNum = monday?.let { Math.floorDiv(ChronoUnit.DAYS.between(it, date), 7L).toInt() + 1 } ?: week
    val nextStartClock = next?.let { periodStarts.getOrNull(it.startPeriod - 1) }
    val clockText = nextStartClock ?: nowClock.format(DateTimeFormatter.ofPattern("HH:mm"))
    val liveClockText = nowClock.format(DateTimeFormatter.ofPattern("HH:mm"))
    val earnedGpa = remember(grades) { grades?.let { weightedGpa(it) } }

    // Real weekly dot-matrix density levels (7 weekdays x 6 two-period blocks) derived from active week's courses & tasks
    val weekCourses = remember(courses, week) {
        courses.orEmpty().filter { ScheduleWeeks.parse(it.weeks).visibleIn(week) }
    }
    val weekLevels = remember(weekCourses, tasks, monday, week) {
        val weekStart = monday?.plusWeeks((week - 1).toLong())
        List(7) { dayIdx ->
            val dayNum = dayIdx + 1
            val dayLessons = weekCourses.filter { it.day == dayNum }
            val dayDate = weekStart?.plusDays(dayIdx.toLong())
            val hasDue = dayDate != null && tasks.any { !it.done && it.due == dayDate }
            List(6) { blockIdx ->
                val pStart = blockIdx * 2 + 1
                val pEnd = pStart + 1
                val covered = (pStart..pEnd).count { pr -> dayLessons.any { pr in it.startPeriod..it.endPeriod } }
                val base = covered / 2f
                if (hasDue && blockIdx == 5) (base + 0.35f).coerceAtMost(1f) else base
            }
        }
    }
    val totalWeekPeriods = remember(weekCourses) {
        weekCourses.sumOf { (it.endPeriod - it.startPeriod + 1).coerceAtLeast(1) }
    }
    val busiestDayIdx = remember(weekCourses) {
        (1..7).maxByOrNull { d ->
            weekCourses.filter { it.day == d }.sumOf { (it.endPeriod - it.startPeriod + 1).coerceAtLeast(1) }
        }?.takeIf { d -> weekCourses.any { it.day == d } }?.minus(1)
    }

    val heroOrbMode = when {
        syncing -> OrbMode.RIPPLE
        next != null -> OrbMode.MOON
        todayPendingCount > 0 -> OrbMode.DRAPE
        else -> OrbMode.MOON
    }
    val heroOrbState = when {
        syncing -> OrbState.THINKING
        next != null -> OrbState.SEARCHING
        todayPendingCount == 0 -> OrbState.DONE
        else -> OrbState.IDLE
    }
    val heroOrbLabel = when {
        syncing -> "正在同步"
        next != null -> "待上课程"
        todayPendingCount > 0 -> "今日待办"
        else -> "节奏平稳"
    }
    val heroStep = when {
        syncing -> 3
        next != null -> 4
        todayPendingCount > 0 -> 2
        else -> 5
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val availW = maxWidth
        val splitColumns = wide || availW >= 820.dp
        val heroSideBySide = availW >= 720.dp

        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            // =========================================================================
            // TIER 1 — HERO FOCUS STAGE (Now / Next Class + Dot-Matrix Clock + Kinetic Orb)
            // =========================================================================
            val heroInk = Color(0xFFF3F6FA)
            val heroMuted = Color(0xFF9EA8BA)
            val heroSubSurface = Color(0xFF1C202A)
            val heroBorder = if (p.isDark) p.border else Color(0xFF282E3B)

            DitherWaveBox(
                triggerKey = "${next?.name ?: "idle"}-$syncState-$date",
                busy = syncing,
                staggerMs = 0,
                background = p.heroSurface,
                borderColor = heroBorder,
                modifier = Modifier.fillMaxWidth(),
            ) {
                @Composable
                fun heroFocusLeft(mod: Modifier) {
                    Column(mod, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            SpecimenBeacon(color = p.signal, diameter = 12.dp)
                            MonoLabel(
                                text = "NOW / FOCUS  ·  W%02d  ·  %02d/%02d 周%s".format(
                                    Locale.ROOT,
                                    todayWeekNum,
                                    date.monthValue,
                                    date.dayOfMonth,
                                    weekdays[date.dayOfWeek.value - 1],
                                ),
                                size = 11,
                                color = heroMuted,
                            )
                        }

                        Row(
                            verticalAlignment = Alignment.Bottom,
                            horizontalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            DotMatrixDigits(
                                text = clockText,
                                dotSize = if (heroSideBySide) 4.6.dp else 3.8.dp,
                                dotGap = 1.8.dp,
                                charGap = 6.dp,
                                color = heroInk,
                                ghostColor = Color(0xFF2B3140),
                                accentChar = ':',
                                accentColor = p.signal,
                            )
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                MonoLabel(
                                    text = if (nextStartClock != null) "NEXT CLASS" else "LOCAL TIME",
                                    size = 10,
                                    color = p.signal,
                                    weight = FontWeight.Bold,
                                )
                                MonoLabel(
                                    text = if (nextStartClock != null) "当前 $liveClockText" else "BUCT ZONE",
                                    size = 11,
                                    color = heroMuted,
                                )
                            }
                        }

                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            val headline = when {
                                next != null -> next.name
                                monday == null -> "尚未校准第一教学周"
                                todayLessons.isNotEmpty() -> "今日课程已全部结束"
                                else -> "今日无排课，自由安排时段"
                            }
                            val subline = when {
                                next != null -> "第 ${next.startPeriod}–${next.endPeriod} 节  ·  ${next.location.ifBlank { "地点待定" }}  ·  ${next.teacher.ifBlank { "教师待定" }}"
                                monday == null -> "在周课表中设定学期首日后，此处将自动聚焦下一堂课。"
                                pendingTasks.isNotEmpty() -> "下一项待办：${pendingTasks.first().title}（截止 ${pendingTasks.first().due}）"
                                else -> "本机待办已清空，可随时新建事项或同步最新教务数据。"
                            }
                            Label(headline, size = 20, color = heroInk, weight = FontWeight.Bold, lines = 2)
                            Label(subline, size = 13, color = heroMuted, lines = 2)
                        }

                        Row(
                            Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            // High-contrast crisp primary CTA inside obsidian hero
                            Box(
                                Modifier
                                    .clip(pillShape)
                                    .background(heroInk)
                                    .clickable(role = Role.Button) {
                                        if (monday == null) navigate(View.SCHEDULE) else mini()
                                    }
                                    .padding(horizontal = 14.dp, vertical = 8.dp),
                            ) {
                                Label(
                                    value = if (monday == null) "校准教学周" else "打开日程小窗",
                                    size = 12,
                                    color = Color(0xFF0D1016),
                                    weight = FontWeight.SemiBold,
                                    lines = 1,
                                )
                            }
                            // Compact telemetry jump chips
                            listOf(
                                Triple("周课表", if (courses == null || monday == null) "未校准" else "${todayLessons.size}门", View.SCHEDULE),
                                Triple("成绩", grades?.let { "${it.size}门" } ?: "—", View.GRADES),
                                Triple("待办", "${pendingTasks.size}项", View.TASKS),
                            ).forEach { (title, count, target) ->
                                Row(
                                    Modifier
                                        .clip(pillShape)
                                        .background(heroSubSurface)
                                        .border(1.dp, heroBorder, pillShape)
                                        .clickable(role = Role.Button) { navigate(target) }
                                        .padding(horizontal = 11.dp, vertical = 7.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Label(title, 12, heroMuted, FontWeight.Medium, lines = 1)
                                    MonoLabel(count, 11, heroInk, FontWeight.SemiBold)
                                }
                            }
                        }
                    }
                }

                @Composable
                fun heroOrbStage(mod: Modifier) {
                    Column(
                        mod
                            .clip(RoundedCornerShape(14.dp))
                            .background(Color(0xFF0D0F14))
                            .border(1.dp, heroBorder, RoundedCornerShape(14.dp))
                            .padding(horizontal = 18.dp, vertical = 14.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        KineticOrb(
                            mode = heroOrbMode,
                            state = heroOrbState,
                            color = heroInk,
                            accentColor = p.signal,
                            modifier = Modifier.size(if (heroSideBySide) 92.dp else 68.dp),
                        )
                        Label(heroOrbLabel, 12, heroInk, FontWeight.SemiBold, lines = 1)
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                            for (i in 0 until 7) {
                                Box(
                                    Modifier
                                        .size(if (i == heroStep) 5.dp else 3.5.dp)
                                        .clip(CircleShape)
                                        .background(
                                            when {
                                                i == heroStep && heroOrbState == OrbState.DONE -> Color(0xFF34D382)
                                                i == heroStep -> p.signal
                                                else -> Color(0xFF3F475A)
                                            }
                                        )
                                )
                            }
                        }
                    }
                }

                if (heroSideBySide) {
                    Row(
                        Modifier.fillMaxWidth().padding(22.dp),
                        horizontalArrangement = Arrangement.spacedBy(20.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        heroFocusLeft(Modifier.weight(1f))
                        heroOrbStage(Modifier.width(154.dp))
                    }
                } else {
                    Column(
                        Modifier.fillMaxWidth().padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        heroFocusLeft(Modifier.fillMaxWidth())
                        heroOrbStage(Modifier.fillMaxWidth())
                    }
                }
            }

            // =========================================================================
            // TIER 2 — STAGGERED SCHEDULE & ACTION TICKET PASSES (Dither Waves inspired)
            // =========================================================================
            @Composable
            fun agendaPass(mod: Modifier) {
                DitherWaveBox(
                    triggerKey = "$selected-${tasks.count { it.done }}",
                    staggerMs = 0,
                    background = p.surface,
                    borderColor = p.border,
                    modifier = mod,
                ) {
                    Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                MonoLabel("PASS / AGENDA", size = 10, color = p.secondary)
                                Label(
                                    "${selected.monthValue} 月 ${selected.dayOfMonth} 日 · 周${weekdays[selected.dayOfWeek.value - 1]}",
                                    size = 17,
                                    weight = FontWeight.Bold,
                                    lines = 1,
                                )
                            }
                            Action("新建待办", newTask, primary = true)
                        }

                        SpecimenHatchBar(height = 6.dp)

                        if (monday != null && selectedLessons.isNotEmpty()) {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                selectedLessons.forEach { c ->
                                    val tone = courseTone(c.name, p.isDark)
                                    val startT = periodStarts.getOrNull(c.startPeriod - 1).orEmpty()
                                    val endT = periodEnds.getOrNull(c.endPeriod - 1).orEmpty()
                                    Row(
                                        Modifier
                                            .fillMaxWidth()
                                            .clip(pillShape)
                                            .background(p.specimenSurface)
                                            .border(1.dp, p.border, pillShape)
                                            .clickable(role = Role.Button) { navigate(View.SCHEDULE) }
                                            .padding(horizontal = 12.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    ) {
                                        Box(Modifier.width(4.dp).height(34.dp).clip(RoundedCornerShape(3.dp)).background(tone))
                                        Column(Modifier.width(56.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                            MonoLabel(startT.ifBlank { "P${c.startPeriod}" }, 12, p.text, FontWeight.Bold)
                                            MonoLabel(endT.ifBlank { "P${c.endPeriod}" }, 10, p.secondary)
                                        }
                                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                            Label(c.name, 14, p.text, FontWeight.SemiBold, lines = 1)
                                            Label(
                                                "第${c.startPeriod}–${c.endPeriod}节  ·  ${c.location.ifBlank { "地点待定" }}",
                                                12,
                                                p.secondary,
                                                lines = 1,
                                            )
                                        }
                                        Tag("课程", active = c == next && selected == date)
                                    }
                                }
                            }
                        }

                        if (selectedTasks.isNotEmpty()) {
                            Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                                selectedTasks.forEach { t ->
                                    Row(
                                        Modifier
                                            .fillMaxWidth()
                                            .clip(pillShape)
                                            .background(if (t.done) p.soft.copy(alpha = 0.55f) else p.surface)
                                            .border(1.dp, p.border, pillShape)
                                            .clickable(role = Role.Checkbox) { toggle(t.id) }
                                            .padding(horizontal = 12.dp, vertical = 9.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    ) {
                                        PixelCheckBadge(checked = t.done, sizeDp = 18.dp)
                                        Label(
                                            value = t.title,
                                            size = 13,
                                            color = if (t.done) p.secondary else p.text,
                                            weight = if (t.done) FontWeight.Normal else FontWeight.Medium,
                                            modifier = Modifier.weight(1f),
                                            lines = 2,
                                        )
                                        // Dither Waves inspired contrast flip: active pending vs calm done
                                        Box(
                                            Modifier
                                                .clip(RoundedCornerShape(16.dp))
                                                .background(if (t.done) p.soft else p.accent)
                                                .padding(horizontal = 9.dp, vertical = 3.dp),
                                        ) {
                                            Label(
                                                value = if (t.done) "已完成" else "待完成",
                                                size = 11,
                                                color = if (t.done) p.secondary else p.inkOnAccent,
                                                weight = FontWeight.Medium,
                                                lines = 1,
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        if ((monday == null || selectedLessons.isEmpty()) && selectedTasks.isEmpty()) {
                            Empty(
                                if (monday == null) "尚未校准课表日期，可在周课表中设置学期首日。"
                                else "当天没有已记录的课程或待办。"
                            )
                        }
                    }
                }
            }

            @Composable
            fun calendarPass(mod: Modifier) {
                DitherWaveBox(
                    triggerKey = month,
                    staggerMs = 110,
                    background = p.surface,
                    borderColor = p.border,
                    modifier = mod,
                ) {
                    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Column(Modifier.weight(1f)) {
                                MonoLabel("CALENDAR", size = 10, color = p.secondary)
                                Label("${month.year} 年 ${month.monthValue} 月", 15, weight = FontWeight.Bold, lines = 1)
                            }
                            Action("‹", { month = month.minusMonths(1) })
                            Action("›", { month = month.plusMonths(1) })
                        }

                        Row(Modifier.fillMaxWidth()) {
                            weekdays.forEach { wd ->
                                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                                    MonoLabel(wd, 10, p.secondary)
                                }
                            }
                        }

                        val start = month.atDay(1).minusDays((month.atDay(1).dayOfWeek.value - 1).toLong())
                        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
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
                                                .height(32.dp)
                                                .clip(RoundedCornerShape(7.dp))
                                                .background(if (active) p.accent else Color.Transparent)
                                                .border(
                                                    width = if (isToday && !active) 1.dp else 0.dp,
                                                    color = if (isToday && !active) p.signal else Color.Transparent,
                                                    shape = RoundedCornerShape(7.dp),
                                                )
                                                .clickable(role = Role.Button) { selected = day }
                                                .padding(vertical = 2.dp),
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                            verticalArrangement = Arrangement.Center,
                                        ) {
                                            Label(
                                                value = day.dayOfMonth.toString(),
                                                size = 11,
                                                color = when {
                                                    active -> p.inkOnAccent
                                                    inMonth -> p.text
                                                    else -> p.secondary.copy(alpha = 0.50f)
                                                },
                                                weight = if (active || isToday) FontWeight.Bold else FontWeight.Normal,
                                                lines = 1,
                                            )
                                            if (hasTask || hasClass) {
                                                Box(
                                                    Modifier
                                                        .size(3.5.dp)
                                                        .clip(CircleShape)
                                                        .background(
                                                            when {
                                                                active -> p.signal
                                                                hasTask -> p.signal
                                                                else -> p.secondary.copy(alpha = 0.7f)
                                                            }
                                                        )
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        Divider(color = p.border)

                        // Integrated compact floating mini-window pass strip
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(pillShape)
                                .background(p.specimenSurface)
                                .border(1.dp, p.border, pillShape)
                                .padding(horizontal = 11.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Label("日程小窗", 12, p.text, FontWeight.SemiBold, lines = 1)
                                Label(next?.name ?: "置顶查看下一堂课或待办", 11, p.secondary, lines = 1)
                            }
                            Action("小窗", mini)
                        }
                    }
                }
            }

            if (splitColumns) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    agendaPass(Modifier.weight(1f))
                    calendarPass(Modifier.width(292.dp))
                }
            } else {
                agendaPass(Modifier.fillMaxWidth())
                calendarPass(Modifier.fillMaxWidth())
            }

            // =========================================================================
            // TIER 3 — MICROGRAPHIC SPECIMEN & TREND DECK (Micrographics and Artifacts inspired)
            // =========================================================================
            @Composable
            fun weeklySpecimen(mod: Modifier) {
                SpecimenCard(mod) {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                            MonoLabel("02 / THIS WEEK · SPECIMEN", size = 10, color = p.secondary)
                            Label("本周课业节奏", 16, weight = FontWeight.Bold, lines = 1)
                        }
                        Action("周课表 ›", { navigate(View.SCHEDULE) })
                    }

                    DotMatrixGrid(
                        rows = 7,
                        cols = 6,
                        levels = weekLevels,
                        rowLabels = weekdays,
                        colLabels = listOf("1-2", "3-4", "5-6", "7-8", "9-10", "11+"),
                        highlightRow = date.dayOfWeek.value - 1,
                    )

                    Divider(color = p.border)

                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            MonoLabel("TOTAL PERIODS", size = 9, color = p.secondary)
                            DotMatrixDigits(
                                text = "%02d".format(Locale.ROOT, totalWeekPeriods),
                                dotSize = 2.6.dp,
                                dotGap = 1.2.dp,
                                charGap = 3.dp,
                            )
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            MonoLabel("BUSIEST", size = 9, color = p.secondary)
                            Label(
                                value = busiestDayIdx?.let { "周${weekdays[it]}" } ?: "—",
                                size = 14,
                                weight = FontWeight.Bold,
                                lines = 1,
                            )
                        }
                        Column(
                            Modifier
                                .clip(pillShape)
                                .background(p.surface)
                                .border(1.dp, p.border, pillShape)
                                .clickable(role = Role.Button) { navigate(View.GRADES) }
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                            horizontalAlignment = Alignment.End,
                        ) {
                            MonoLabel("TERM GPA ›", size = 9, color = p.secondary)
                            Label(
                                value = earnedGpa?.let { "%.2f".format(Locale.ROOT, it) } ?: "查看成绩",
                                size = 13,
                                weight = FontWeight.Bold,
                                lines = 1,
                            )
                        }
                    }
                }
            }

            @Composable
            fun upcomingSpecimen(mod: Modifier) {
                SpecimenCard(mod) {
                    SpecimenPunchHeader(count = 11, accentIndex = 2, barHeight = 8.dp)
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                            MonoLabel("03 / QUEUE · LOCAL", size = 10, color = p.secondary)
                            Label("即将截止待办", 16, weight = FontWeight.Bold, lines = 1)
                        }
                        Action("全部待办", { navigate(View.TASKS) })
                    }

                    val upcoming = pendingTasks.take(5)
                    if (upcoming.isEmpty()) {
                        Empty("暂无未完成待办事项")
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            upcoming.forEach { t ->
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
                                        .clip(pillShape)
                                        .background(p.surface)
                                        .border(1.dp, p.border, pillShape)
                                        .clickable(role = Role.Checkbox) { toggle(t.id) }
                                        .padding(horizontal = 10.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(9.dp),
                                ) {
                                    PixelCheckBadge(checked = t.done, sizeDp = 16.dp)
                                    MonoLabel(
                                        text = t.due.format(DateTimeFormatter.ofPattern("MM/dd")),
                                        size = 11,
                                        color = if (diff <= 0L) p.signal else p.secondary,
                                        weight = FontWeight.SemiBold,
                                    )
                                    Label(t.title, 13, p.text, FontWeight.Medium, modifier = Modifier.weight(1f), lines = 1)
                                    MonoLabel(
                                        text = urgency,
                                        size = 10,
                                        color = if (diff <= 0L) p.signal else p.secondary,
                                        weight = FontWeight.SemiBold,
                                    )
                                }
                            }
                        }
                    }

                    SpecimenMorseStrip(seed = "TASKS-${pendingTasks.size}-$date", barHeight = 4.dp)
                }
            }

            if (splitColumns) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    weeklySpecimen(Modifier.weight(1.08f))
                    upcomingSpecimen(Modifier.weight(1f))
                }
            } else {
                weeklySpecimen(Modifier.fillMaxWidth())
                upcomingSpecimen(Modifier.fillMaxWidth())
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
    val active = remember(courses, week) {
        courses.orEmpty()
            .filter { ScheduleWeeks.parse(it.weeks).visibleIn(week) }
            .sortedWith(compareBy<AcademicScheduleEntry> { it.day }.thenBy { it.startPeriod })
    }
    val today = LocalDate.now(campusZone)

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

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val availW = maxWidth
        val sideInspector = wide || availW >= 880.dp
        val compactHeader = availW < 780.dp

        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // Top Week Controller & Dot-Matrix Week Readout
            CardBox(Modifier.fillMaxWidth()) {
                @Composable
                fun weekStepper() {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Action("‹", { setWeek(week - 1) }, enabled = week > 1)
                        DotMatrixDigits(
                            text = "W%02d".format(Locale.ROOT, week),
                            dotSize = 3.2.dp,
                            dotGap = 1.4.dp,
                            charGap = 4.dp,
                            accentChar = 'W',
                            accentColor = p.signal,
                        )
                        Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                            Label("第 $week 周", 14, weight = FontWeight.Bold, lines = 1)
                            MonoLabel("${active.size} 堂排课", 10, p.secondary)
                        }
                        Action("›", { setWeek(week + 1) }, enabled = week < 25)
                    }
                }

                @Composable
                fun controlButtons() {
                    Row(
                        Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Action(if (allDays) "仅工作日" else "显示全周", { allDays = !allDays })
                        Action("自定义课程", edit)
                        Action("校准日期", setMonday, primary = monday == null)
                        Action("导出 ICS", { exportIcs() }, enabled = !courses.isNullOrEmpty())
                    }
                }

                if (compactHeader) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        weekStepper()
                        controlButtons()
                    }
                } else {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        weekStepper()
                        controlButtons()
                    }
                }
            }

            if (courses == null) {
                Empty("尚未同步本学期课表，请点击上方“同步教务”。")
                return@Column
            }

            val days = if (allDays) 7 else 5
            val first = monday?.plusWeeks((week - 1).toLong())

            @Composable
            fun matrixGrid(mod: Modifier) {
                CardBox(mod) {
                    // Weekday header with today beacon
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.width(52.dp), contentAlignment = Alignment.CenterStart) {
                            MonoLabel("节次", 10, p.secondary)
                        }
                        for (d in 1..days) {
                            val colDate = first?.plusDays((d - 1).toLong())
                            val isTodayCol = colDate == today
                            Column(
                                Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(if (isTodayCol) p.tint else Color.Transparent)
                                    .padding(vertical = 5.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    if (isTodayCol) {
                                        Box(Modifier.size(5.dp).clip(CircleShape).background(p.signal))
                                    }
                                    Label(
                                        value = "周${weekdays[d - 1]}",
                                        size = 12,
                                        color = if (isTodayCol) p.text else p.secondary,
                                        weight = if (isTodayCol) FontWeight.Bold else FontWeight.Medium,
                                        lines = 1,
                                    )
                                }
                                if (colDate != null) {
                                    MonoLabel(
                                        text = "%02d/%02d".format(Locale.ROOT, colDate.monthValue, colDate.dayOfMonth),
                                        size = 9,
                                        color = if (isTodayCol) p.signal else p.secondary.copy(alpha = 0.8f),
                                    )
                                }
                            }
                        }
                    }

                    for (period in 1..12) {
                        if (period == 5 || period == 9) {
                            Row(
                                Modifier.fillMaxWidth().padding(vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                MonoLabel(if (period == 5) "下午" else "晚上", 10, p.signal, FontWeight.Bold)
                                SpecimenHatchBar(Modifier.weight(1f), height = 5.dp)
                            }
                        } else {
                            Divider(color = p.border.copy(alpha = 0.65f))
                        }

                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.Top,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            // Redesigned Period Rail
                            Column(
                                Modifier.width(48.dp).padding(top = 4.dp),
                                verticalArrangement = Arrangement.spacedBy(1.dp),
                            ) {
                                MonoLabel("%02d".format(Locale.ROOT, period), 12, p.text, FontWeight.Bold)
                                MonoLabel(periodStarts.getOrElse(period - 1) { "" }, 9, p.secondary)
                            }

                            for (day in 1..days) {
                                val group = active.filter { it.day == day && it.startPeriod == period }
                                val occupiedByEarlier = active.any { it.day == day && period > it.startPeriod && period <= it.endPeriod }
                                Column(
                                    Modifier
                                        .weight(1f)
                                        .heightIn(min = 38.dp),
                                    verticalArrangement = Arrangement.spacedBy(3.dp),
                                ) {
                                    if (group.isEmpty() && occupiedByEarlier) {
                                        // Quiet continuation indicator for multi-period classes
                                        Box(
                                            Modifier
                                                .fillMaxWidth()
                                                .height(26.dp)
                                                .clip(RoundedCornerShape(6.dp))
                                                .background(p.soft.copy(alpha = 0.42f))
                                        )
                                    }
                                    group.forEach { c ->
                                        val isSelected = selected == c
                                        val tone = courseTone(c.name, p.isDark)
                                        Row(
                                            Modifier
                                                .fillMaxWidth()
                                                .clip(RoundedCornerShape(8.dp))
                                                .background(if (isSelected) p.accent else p.specimenSurface)
                                                .border(
                                                    width = if (isSelected) 2.dp else 1.dp,
                                                    color = if (isSelected) p.signal else p.border,
                                                    shape = RoundedCornerShape(8.dp),
                                                )
                                                .clickable(role = Role.Button) { selected = if (isSelected) null else c }
                                                .padding(horizontal = 6.dp, vertical = 6.dp),
                                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                                        ) {
                                            Box(
                                                Modifier
                                                    .width(3.dp)
                                                    .height(28.dp)
                                                    .clip(RoundedCornerShape(2.dp))
                                                    .background(if (isSelected) p.signal else tone)
                                            )
                                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                                Label(
                                                    value = c.name,
                                                    size = 11,
                                                    color = if (isSelected) p.inkOnAccent else p.text,
                                                    weight = FontWeight.SemiBold,
                                                    lines = 2,
                                                )
                                                if (c.location.isNotBlank()) {
                                                    Label(
                                                        value = c.location,
                                                        size = 10,
                                                        color = if (isSelected) p.inkOnAccent.copy(alpha = 0.85f) else p.secondary,
                                                        lines = 1,
                                                    )
                                                }
                                                MonoLabel(
                                                    text = "${c.startPeriod}-${c.endPeriod}节",
                                                    size = 9,
                                                    color = if (isSelected) p.inkOnAccent.copy(alpha = 0.78f) else tone,
                                                    weight = FontWeight.SemiBold,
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

            @Composable
            fun inspectorPanel(mod: Modifier) {
                val c = selected
                DitherWaveBox(
                    triggerKey = c?.let { "${it.name}-${it.day}-${it.startPeriod}" } ?: "week-$week",
                    staggerMs = 0,
                    background = p.specimenSurface,
                    borderColor = p.border,
                    modifier = mod,
                ) {
                    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        SpecimenPunchHeader(
                            count = 11,
                            accentIndex = if (c != null) 0 else -1,
                            barHeight = 8.dp,
                        )
                        if (c != null) {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Row(
                                    Modifier.weight(1f),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    SpecimenBeacon(diameter = 10.dp)
                                    MonoLabel("COURSE SPECIMEN", 10, p.secondary)
                                }
                                Action("列表", { selected = null })
                            }

                            Label(c.name, 18, p.text, FontWeight.Bold, lines = 3)

                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                DotMatrixDigits(
                                    text = "%02d-%02d".format(Locale.ROOT, c.startPeriod, c.endPeriod),
                                    dotSize = 2.8.dp,
                                    dotGap = 1.2.dp,
                                    charGap = 3.dp,
                                    accentChar = '-',
                                    accentColor = p.signal,
                                )
                                Column {
                                    MonoLabel("第 ${c.startPeriod}–${c.endPeriod} 节", 11, p.text, FontWeight.SemiBold)
                                    val timeSpan = listOfNotNull(
                                        periodStarts.getOrNull(c.startPeriod - 1),
                                        periodEnds.getOrNull(c.endPeriod - 1),
                                    ).joinToString("–")
                                    if (timeSpan.isNotBlank()) MonoLabel(timeSpan, 10, p.secondary)
                                }
                            }

                            SpecimenHatchBar(height = 5.dp)

                            val metaRows = listOf(
                                "星期" to "周${weekdays.getOrElse(c.day - 1) { "?" }}",
                                "地点" to c.location.ifBlank { "地点待定" },
                                "教师" to c.teacher.ifBlank { "教师待定" },
                                "周次" to c.weeks.ifBlank { "未标明" },
                            )
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                metaRows.forEach { (k, v) ->
                                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                                        MonoLabel(k, 11, p.secondary, modifier = Modifier.width(44.dp))
                                        Label(v, 13, p.text, FontWeight.Medium, modifier = Modifier.weight(1f), lines = 3)
                                    }
                                }
                            }

                            SpecimenMorseStrip(seed = "${c.name}-${c.location}-${c.startPeriod}", barHeight = 4.dp)
                        } else {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    MonoLabel("WEEK INDEX", 10, p.secondary)
                                    Label("本周课程目录", 16, weight = FontWeight.Bold, lines = 1)
                                }
                                MonoLabel("${active.size} 项", 11, p.signal, FontWeight.Bold)
                            }
                            Label("点击课表矩阵或下方条目，查看教室、教师与周次凭据。", 12, p.secondary, lines = 3)
                            SpecimenHatchBar(height = 5.dp)

                            if (active.isEmpty()) {
                                Empty("第 $week 周无排课")
                            } else {
                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    active.forEach { entry ->
                                        val tone = courseTone(entry.name, p.isDark)
                                        Row(
                                            Modifier
                                                .fillMaxWidth()
                                                .clip(pillShape)
                                                .background(p.surface)
                                                .border(1.dp, p.border, pillShape)
                                                .clickable(role = Role.Button) { selected = entry }
                                                .padding(horizontal = 10.dp, vertical = 8.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        ) {
                                            Box(Modifier.size(7.dp).clip(CircleShape).background(tone))
                                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                                                Label(entry.name, 12, p.text, FontWeight.SemiBold, lines = 1)
                                                Label(
                                                    "周${weekdays.getOrElse(entry.day - 1) { "?" }} 第${entry.startPeriod}–${entry.endPeriod}节 · ${entry.location.ifBlank { "地点待定" }}",
                                                    11,
                                                    p.secondary,
                                                    lines = 1,
                                                )
                                            }
                                            MonoLabel("›", 12, p.secondary)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            if (sideInspector) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    matrixGrid(Modifier.weight(1f))
                    inspectorPanel(Modifier.width(268.dp))
                }
            } else {
                matrixGrid(Modifier.fillMaxWidth())
                inspectorPanel(Modifier.fillMaxWidth())
            }
        }
    }
}

@Composable
internal fun GradesView(data: List<AcademicGrade>?) {
    val p = Theme.current
    var search by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf("全部") }
    var bandFilter by remember { mutableStateOf<Int?>(null) }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val availW = maxWidth
        val wideLayout = availW >= 780.dp

        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            if (data == null) {
                Empty("本学期尚未同步成绩，请点击上方“同步教务”。")
                return@Column
            }

            val gpa = remember(data) { weightedGpa(data) }
            val credits = remember(data) {
                data.filter { BuctGpaScale.isCreditEarned(it.score) }
                    .sumOf { it.credits.toDoubleOrNull() ?: 0.0 }
            }
            val passedCount = remember(data) { data.count { BuctGpaScale.isCreditEarned(it.score) } }
            val passRatio = if (data.isEmpty()) 0f else passedCount.toFloat() / data.size

            // Tier 1: Asymmetric Dot-Matrix KPI Specimen Header
            val heroInk = Color(0xFFF3F6FA)
            val heroMuted = Color(0xFF9EA8BA)

            @Composable
            fun gpaHero(mod: Modifier) {
                Row(
                    mod
                        .clip(shape)
                        .background(p.heroSurface)
                        .border(1.dp, if (p.isDark) p.border else Color(0xFF282E3B), shape)
                        .padding(18.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                            SpecimenBeacon(color = p.signal, diameter = 10.dp)
                            MonoLabel("WEIGHTED GPA", 10, heroMuted)
                        }
                        DotMatrixDigits(
                            text = gpa?.let { "%.2f".format(Locale.ROOT, it) } ?: "--",
                            dotSize = 4.4.dp,
                            dotGap = 1.7.dp,
                            charGap = 5.dp,
                            color = heroInk,
                            ghostColor = Color(0xFF2B3140),
                            accentChar = '.',
                            accentColor = p.signal,
                        )
                        Label("加权平均绩点 · 按当前学期可计成绩计算", 12, heroMuted, lines = 2)
                    }
                    KineticOrb(
                        mode = OrbMode.MOON,
                        state = if (data.isEmpty()) OrbState.IDLE else OrbState.DONE,
                        color = heroInk,
                        accentColor = p.signal,
                        modifier = Modifier.size(66.dp),
                    )
                }
            }

            @Composable
            fun creditsSpecimen(mod: Modifier) {
                SpecimenCard(mod) {
                    MonoLabel("EARNED CREDITS", 10, p.secondary)
                    DotMatrixDigits(
                        text = "%.1f".format(Locale.ROOT, credits),
                        dotSize = 3.6.dp,
                        dotGap = 1.5.dp,
                        charGap = 4.dp,
                        accentChar = '.',
                        accentColor = p.signal,
                    )
                    Label("已获学分 · 已通过 $passedCount 门课程", 12, p.secondary, lines = 2)
                }
            }

            @Composable
            fun countSpecimen(mod: Modifier) {
                SpecimenCard(mod) {
                    MonoLabel("PUBLISHED GRADES", 10, p.secondary)
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        DotMatrixDigits(
                            text = "%02d".format(Locale.ROOT, data.size),
                            dotSize = 3.6.dp,
                            dotGap = 1.5.dp,
                            charGap = 4.dp,
                        )
                        PixelCheckBadge(checked = data.isNotEmpty() && passedCount == data.size, sizeDp = 18.dp)
                    }
                    Label("已出成绩 · 通过率 ${(passRatio * 100).toInt()}%", 12, p.secondary, lines = 2)
                }
            }

            if (wideLayout) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    gpaHero(Modifier.weight(1.45f))
                    creditsSpecimen(Modifier.weight(1f))
                    countSpecimen(Modifier.weight(1f))
                }
            } else {
                gpaHero(Modifier.fillMaxWidth())
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    creditsSpecimen(Modifier.weight(1f))
                    countSpecimen(Modifier.weight(1f))
                }
            }

            // Tier 2: Data-Driven Score Distribution Dot-Matrix Specimen (1 dot = 1 real course)
            val bands = listOf(
                Triple(0, "90–100", 90..100),
                Triple(1, "80–89", 80..89),
                Triple(2, "70–79", 70..79),
                Triple(3, "60–69", 60..69),
                Triple(4, "0–59", 0..59),
            )
            val nonNumericCount = data.count { it.score.toDoubleOrNull() == null }

            CardBox(Modifier.fillMaxWidth()) {
                Section("分数段点阵分布") {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        MonoLabel(if (nonNumericCount > 0) "1点=1门 · 另含等级制 $nonNumericCount 门" else "1点=1门实录课程", 10, p.secondary)
                        if (bandFilter != null) {
                            Action("清除分段", { bandFilter = null })
                        }
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    bands.forEach { (idx, title, range) ->
                        val count = data.count { g -> g.score.toDoubleOrNull()?.toInt()?.let { it in range } == true }
                        val ratio = if (data.isEmpty()) 0f else count.toFloat() / data.size
                        val active = bandFilter == idx
                        val dotTint = when (idx) {
                            0 -> p.signal
                            1 -> p.good
                            4 -> p.ditherB
                            else -> p.text
                        }
                        Column(
                            Modifier
                                .weight(1f)
                                .clip(pillShape)
                                .background(if (active) p.tint else p.specimenSurface)
                                .border(if (active) 2.dp else 1.dp, if (active) p.signal else p.border, pillShape)
                                .clickable(role = Role.Button) { bandFilter = if (active) null else idx }
                                .padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(7.dp),
                        ) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                MonoLabel(title, 11, if (active) p.text else p.secondary, FontWeight.SemiBold)
                                MonoLabel("${count}门", 11, if (count > 0) dotTint else p.secondary, FontWeight.Bold)
                            }
                            // Real 1:1 dot cluster derived from actual course count in this score band
                            Canvas(Modifier.fillMaxWidth().height(26.dp)) {
                                if (size.width <= 0f || size.height <= 0f) return@Canvas
                                val cols = 5
                                val shown = count.coerceAtMost(15)
                                val cellW = size.width / cols
                                val cellH = size.height / 3f
                                val r = (minOf(cellW, cellH) * 0.34f).coerceIn(2.dp.toPx(), 4.dp.toPx())
                                for (i in 0 until 15) {
                                    val c = i % cols
                                    val row = i / cols
                                    val cx = (c + 0.5f) * cellW
                                    val cy = (row + 0.5f) * cellH
                                    val filled = i < shown
                                    drawCircle(
                                        color = if (filled) dotTint else p.border.copy(alpha = 0.35f),
                                        radius = if (filled) r else r * 0.55f,
                                        center = Offset(cx, cy),
                                    )
                                }
                            }
                            DotMatrixMeter(
                                ratio = ratio,
                                segments = 8,
                                activeColor = dotTint,
                                dotHeight = 5.dp,
                            )
                        }
                    }
                }
            }

            // Tier 3: Existing GradePlanning preserved seamlessly
            GradePlanning(data)

            // Tier 4: Comparable Grade Ledger
            DitherWaveBox(
                triggerKey = "$filter-$bandFilter",
                staggerMs = 0,
                background = p.surface,
                borderColor = p.border,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Section("成绩明细对比") {
                        MonoLabel("${data.size} RECORDS", 10, p.secondary)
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

                    val selectedRange = bandFilter?.let { idx -> bands.firstOrNull { it.first == idx }?.third }
                    val rows = data.filter { g ->
                        val matchType = filter == "全部" || g.type == filter
                        val matchSearch = g.name.contains(search, true) || g.code.contains(search, true)
                        val matchBand = selectedRange == null || g.score.toDoubleOrNull()?.toInt()?.let { it in selectedRange } == true
                        matchType && matchSearch && matchBand
                    }

                    SpecimenHatchBar(height = 5.dp)

                    if (rows.isEmpty()) {
                        Empty(if (data.isEmpty()) "学校已返回本学期无成绩。" else "没有符合条件的成绩记录。")
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            rows.forEach { g ->
                                val num = g.score.toDoubleOrNull()
                                val earned = BuctGpaScale.isCreditEarned(g.score)
                                val scoreRatio = when {
                                    num != null -> (num / 100.0).toFloat().coerceIn(0f, 1f)
                                    earned -> 0.80f
                                    else -> 0.25f
                                }
                                val scoreColor = when {
                                    num != null && num >= 90.0 -> p.signal
                                    earned -> p.good
                                    else -> p.ditherB
                                }

                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .clip(pillShape)
                                        .background(p.specimenSurface)
                                        .border(1.dp, p.border, pillShape)
                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    // Crisp numeric/grade specimen badge
                                    Box(
                                        Modifier
                                            .width(64.dp)
                                            .clip(RoundedCornerShape(8.dp))
                                            .background(p.surface)
                                            .border(1.dp, scoreColor.copy(alpha = 0.55f), RoundedCornerShape(8.dp))
                                            .padding(vertical = 6.dp),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        MonoLabel(g.score.ifBlank { "—" }, 14, scoreColor, FontWeight.Bold)
                                    }

                                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                        Label(g.name, 14, p.text, FontWeight.SemiBold, lines = 2)
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        ) {
                                            if (g.code.isNotBlank()) MonoLabel(g.code, 10, p.secondary)
                                            if (g.type.isNotBlank()) Tag(g.type, active = false)
                                        }
                                    }

                                    Column(
                                        Modifier.width(126.dp),
                                        horizontalAlignment = Alignment.End,
                                        verticalArrangement = Arrangement.spacedBy(5.dp),
                                    ) {
                                        MonoLabel("${g.credits.ifBlank { "—" }} 学分", 11, p.text, FontWeight.SemiBold)
                                        DotMatrixMeter(
                                            ratio = scoreRatio,
                                            segments = 10,
                                            activeColor = scoreColor,
                                            dotHeight = 5.dp,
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
