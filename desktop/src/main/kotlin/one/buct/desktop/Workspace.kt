package one.buct.desktop

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.Divider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.buct.course.academic.AcademicScheduleEntry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import one.buct.desktop.campus.CampusModule
import one.buct.desktop.campus.CampusRepository
import one.buct.desktop.campus.DemoCampusProvider
import one.buct.desktop.campus.LiveCampusProvider
import one.buct.desktop.identity.DesktopIdentity
import java.nio.file.Path
import java.time.LocalDate
import java.time.LocalTime
import java.time.temporal.ChronoUnit
import java.util.UUID

@Composable
internal fun Workspace(
    root: Path,
    identity: DesktopIdentity,
    account: String?,
    demo: Boolean,
    args: Array<String>,
    mode: String,
    reduced: Boolean,
    trayOnClose: Boolean,
    setMode: (String) -> Unit,
    setReduced: (Boolean) -> Unit,
    setTray: (Boolean) -> Unit,
    openMini: () -> Unit,
    updateMini: (String) -> Unit,
    notify: (String) -> Unit,
    switchUser: () -> Unit,
    logout: () -> Unit,
) {
    val p = Theme.current
    val user = if (demo) "demo" else requireNotNull(account)
    val store = remember(user, demo) { DeskStore(root, user, demo) }
    val repo = remember(user, demo) {
        CampusRepository(
            root.resolve("campus"),
            user,
            if (demo) DemoCampusProvider else LiveCampusProvider(identity.accountHttpClient(user)),
        )
    }
    var view by remember {
        mutableStateOf(
            args.firstOrNull { it.startsWith("--page=") }
                ?.substringAfter('=')
                ?.uppercase()
                ?.let { runCatching { View.valueOf(it) }.getOrNull() }
                ?: View.HOME
        )
    }
    var term by remember { mutableStateOf(Term.today()) }
    var allTerms by remember { mutableStateOf(false) }
    var selectionReady by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    LaunchedEffect(store) {
        runCatching { withContext(Dispatchers.IO) { store.academicSelection() } }
            .onSuccess { selection -> selection?.let { term = it.first; allTerms = it.second } }
            .onFailure { message = "未能读取上次选择的学期" }
        selectionReady = true
    }
    if (!selectionReady) return
    fun changeSelection(next: Term, showAll: Boolean) {
        term = next
        allTerms = showAll
        runCatching { store.saveAcademicSelection(next, showAll) }
            .onFailure { message = "无法保存学期选择" }
    }
    val academicView = view == View.HOME || view == View.SCHEDULE || view == View.GRADES
    val gradeRefresh = remember(store) { GradeRefresh(store) }
    var tasks by remember { mutableStateOf(emptyList<LocalTask>()) }
    var schedule by remember(term) { mutableStateOf<List<AcademicScheduleEntry>?>(null) }
    var personal by remember(term) { mutableStateOf(emptyList<AcademicScheduleEntry>()) }
    var editPersonal by remember { mutableStateOf(false) }
    val displaySchedule = if (schedule == null && personal.isEmpty()) null else schedule.orEmpty() + personal
    var gradeBook by remember(term) { mutableStateOf(GradeBook()) }
    var monday by remember(term) { mutableStateOf<LocalDate?>(null) }
    var dueForm by remember { mutableStateOf(false) }
    var termForm by remember { mutableStateOf(false) }
    var weekForm by remember { mutableStateOf(false) }
    var service by remember { mutableStateOf(CampusModule.COURSES) }
    var academicTool by remember { mutableStateOf("") }
    var refreshId by remember(term) { mutableStateOf(0) }
    var syncing by remember(term) { mutableStateOf(false) }
    var state by remember(term) { mutableStateOf(if (demo) "演示数据" else "尚未同步") }
    var academicMessage by remember(term) { mutableStateOf("") }
    val date = LocalDate.now(campusZone)
    var week by remember(term) { mutableIntStateOf(1) }

    LaunchedEffect(store) {
        runCatching { withContext(Dispatchers.IO) { store.tasks() } }
            .onSuccess { tasks = it }
            .onFailure { message = "本机待办读取失败，请检查 Windows 用户与数据权限" }
    }
    LaunchedEffect(store, term) {
        runCatching { withContext(Dispatchers.IO) { store.schedule(term, true).orEmpty() } }
            .onSuccess { personal = it }
            .onFailure { message = "未能读取本机自定义课程" }
    }
    LaunchedEffect(term, refreshId) {
        val selected = term
        var firstRead = true
        var manualPending = refreshId > 0
        // Collect sequentially: navigating to a different page never cancels a running grade request.
        snapshotFlow { view }.collect { page ->
            val requestAcademic = page == View.HOME || page == View.SCHEDULE || page == View.GRADES
            if (!firstRead && !requestAcademic) return@collect
            val force = manualPending && requestAcademic
            if (force) manualPending = false
            syncing = false
            val readErrors = mutableListOf<String>()
            val (cs, gs, first) = withContext(Dispatchers.IO) {
                val cachedSchedule = runCatching { store.schedule(selected) }.onFailure { readErrors += "课表" }.getOrNull()
                val cachedBook = store.gradeBook(selected) { readErrors += it }
                val cachedMonday = runCatching { store.firstMonday(selected) }.onFailure { readErrors += "教学周起始日" }.getOrNull()
                Triple(cachedSchedule, cachedBook, cachedMonday)
            }
            schedule = if (demo) Demo.courses else cs
            gradeBook = if (demo) Demo.gradeBook(selected) else gs
            monday = first ?: if (demo) date.minusDays((date.dayOfWeek.value - 1).toLong()).minusWeeks(10) else null
            if (firstRead && !force) {
                week = monday?.let { (ChronoUnit.DAYS.between(it, date) / 7 + 1).toInt().coerceIn(1, 25) } ?: 1
            }
            state = if (demo) "演示数据" else if (cs != null || gs.semester != null || gs.all != null) "本机缓存" else "尚未同步"
            val cacheMessage = if (readErrors.isEmpty()) "" else "读取本机缓存时发现问题：" + readErrors.joinToString("、")
            academicMessage = cacheMessage
            firstRead = false
            if (!requestAcademic || demo) return@collect
            if (!force && schedule != null && !gradeBook.needsSync) return@collect
            syncing = true
            val errors = mutableListOf<String>()
            try {
                if (force || schedule == null) {
                    val cs = withContext(Dispatchers.IO) {
                        runCatching { identity.schedule(user, selected.year, selected.semester).also { store.saveSchedule(selected, it) } }
                    }
                    cs.onSuccess { schedule = it }.onFailure { errors += "课表：" + (it.message ?: "同步失败") }
                }
                if (force || gradeBook.needsSync) {
                    val (updated, gradeErrors) = withContext(Dispatchers.IO) {
                        gradeRefresh.refresh(selected, force, { identity.allGrades(user) },
                            { identity.grades(user, selected.year, selected.semester) }, { identity.officialGpa(user) })
                    }
                    gradeBook = updated
                    errors += gradeErrors
                }
                state = if (errors.isEmpty() && !gradeBook.needsSync) "已同步"
                else if (schedule != null || gradeBook.semester != null || gradeBook.official?.point != null) "部分数据可用"
                else "尚未同步"
                academicMessage = (listOf(cacheMessage) + errors).filter(String::isNotEmpty).joinToString("  ·  ")
            } finally {
                syncing = false
            }
        }
    }

    fun persist(next: List<LocalTask>): Boolean =
        runCatching { store.saveTasks(next) }
            .onSuccess { tasks = next }
            .onFailure { message = "保存失败，请检查磁盘空间" }
            .isSuccess

    val todayWeek = monday?.let { Math.floorDiv(ChronoUnit.DAYS.between(it, date), 7L).toInt() + 1 }
    val todayCourses = displaySchedule.orEmpty()
        .filter { it.day == date.dayOfWeek.value && todayWeek != null && com.buct.course.schedule.ScheduleWeeks.parse(it.weeks).visibleIn(todayWeek) }
        .sortedBy { it.startPeriod }
    val next = todayCourses.firstOrNull {
        periodEnds.getOrNull(it.endPeriod - 1)?.let(LocalTime::parse)?.isAfter(LocalTime.now(campusZone)) == true
    }

    LaunchedEffect(next, tasks, monday, week) {
        val event = if (monday != null && next != null) {
            "${next.name} · ${next.location}"
        } else {
            tasks.filter { !it.done }.minByOrNull { it.due }?.let { "${it.title}  ·  ${it.due}" } ?: "暂无待办事项"
        }
        updateMini(event)
    }

    val currentTasks by rememberUpdatedState(tasks)
    LaunchedEffect(user, demo, trayOnClose) {
        if (demo || !trayOnClose) return@LaunchedEffect
        var last: LocalDate? = null
        while (isActive) {
            val now = LocalDate.now(campusZone)
            val due = currentTasks.filter { !it.done && it.due == now }
            if (last != now && due.isNotEmpty()) {
                notify("今天到期的待办有 ${due.size} 项")
                last = now
            }
            delay(60_000)
        }
    }

    val statusDotColor = when {
        syncing -> p.signal
        state == "已同步" || state == "演示数据" -> p.good
        state == "部分数据可用" -> p.signal
        else -> p.secondary
    }

    BoxWithConstraints(Modifier.fillMaxSize().background(p.canvas)) {
        val maxW = maxWidth
        val wide = maxW >= 1110.dp
        val compact = maxW < 1060.dp
        val navWidth = when {
            maxW >= 1260.dp -> 220.dp
            maxW < 960.dp -> 168.dp
            else -> 194.dp
        }

        Row(Modifier.fillMaxSize()) {
            // Clean native desktop navigation rail
            Column(
                Modifier
                    .width(navWidth)
                    .fillMaxHeight()
                    .background(p.surface)
                    .padding(horizontal = 12.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Box(Modifier.padding(horizontal = 6.dp, vertical = 4.dp)) { Brand() }
                Divider(
                    color = p.border.copy(alpha = 0.65f),
                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 8.dp),
                )

                View.entries.filter { it != View.SETTINGS }.forEach { item ->
                    NavItem(item.title, item.icon, view == item) {
                        view = item
                        academicTool = ""
                        message = ""
                    }
                }

                Spacer(Modifier.weight(1f))
                NavItem("设置", "system", view == View.SETTINGS) {
                    view = View.SETTINGS
                    message = ""
                }
                Spacer(Modifier.height(6.dp))

                // Quiet bottom account summary card
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(p.specimenSurface)
                        .border(1.dp, p.border, RoundedCornerShape(12.dp))
                        .padding(horizontal = 11.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                        Box(
                            Modifier
                                .size(7.dp)
                                .clip(CircleShape)
                                .background(if (demo) p.signal else p.good)
                        )
                        Label(if (demo) "演示工作区" else user, 12, p.text, FontWeight.SemiBold, modifier = Modifier.weight(1f), lines = 1)
                    }
                    Label(if (demo) "演示数据" else "当前登录账号", size = 10, color = p.secondary, lines = 1)
                }
            }

            Box(Modifier.width(1.dp).fillMaxHeight().background(p.border))

            // Main content shell
            Column(Modifier.weight(1f).fillMaxHeight()) {
                // Clean humanistic editorial top header bar
                Row(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 54.dp)
                        .background(p.surface)
                        .padding(horizontal = 20.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    EditorialTitle(
                        value = view.title,
                        size = 18,
                        color = p.text,
                        weight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f),
                        lines = 1,
                    )

                    if (academicView) Row(
                        Modifier
                            .clip(RoundedCornerShape(18.dp))
                            .background(p.surface)
                            .border(1.dp, p.border, RoundedCornerShape(18.dp))
                            .padding(horizontal = if (compact) 10.dp else 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(7.dp),
                    ) {
                        Box(Modifier.size(7.dp).clip(CircleShape).background(statusDotColor))
                        Label(
                            value = if (syncing) "正在同步" else state,
                            size = if (compact) 11 else 12,
                            color = p.secondary,
                            weight = FontWeight.Medium,
                            lines = 1,
                        )
                    }

                    if (view in listOf(View.HOME, View.SCHEDULE, View.GRADES, View.SERVICES)) {
                        Action(term.label, { termForm = true })
                    }
                    if (academicView && !demo) {
                        Action(
                            label = if (syncing) "同步中…" else "同步教务",
                            onClick = { refreshId++ },
                            primary = !syncing && state == "尚未同步",
                            enabled = !syncing,
                        )
                    }
                }
                Divider(color = p.border)

                val banner = message.ifBlank { if (academicView) academicMessage else "" }
                if (banner.isNotBlank()) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .background(p.tint)
                            .padding(horizontal = 18.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Box(Modifier.width(3.dp).height(18.dp).background(p.signal, RoundedCornerShape(2.dp)))
                        Label(banner, 12, p.text, modifier = Modifier.weight(1f), lines = 4)
                        Action("关闭", { if (message.isNotBlank()) message = "" else academicMessage = "" })
                    }
                    Divider(color = p.border)
                }

                val animate = if (QuietMotion.current) 0 else 150
                Crossfade(targetState = view, animationSpec = tween(animate), modifier = Modifier.weight(1f), label = "viewCrossfade") { screen ->
                    when (screen) {
                        View.HOME -> Dashboard(
                            wide = wide,
                            courses = displaySchedule,
                            grades = gradeBook.semester,
                            tasks = tasks,
                            week = week,
                            date = date,
                            monday = monday,
                            next = next,
                            navigate = { view = it },
                            newTask = { dueForm = true },
                            mini = openMini,
                            toggle = { id -> persist(tasks.map { if (it.id == id) it.copy(done = !it.done) else it }) },
                            syncing = syncing,
                            syncState = state,
                        )
                        View.SCHEDULE -> ScheduleView(
                            courses = displaySchedule,
                            week = week,
                            setWeek = { week = it },
                            monday = monday,
                            setMonday = { weekForm = true },
                            wide = wide,
                            report = { text -> message = text },
                            edit = { editPersonal = true },
                        )
                        View.GRADES -> GradesView(gradeBook, allTerms, { changeSelection(term, it) })
                        View.TASKS -> TasksView(
                            tasks,
                            repo,
                            { dueForm = true },
                            { id -> persist(tasks.map { if (it.id == id) it.copy(done = !it.done) else it }) },
                            importTasks = { added -> persist((tasks + added).distinctBy { it.id }) },
                            notify = { message = it },
                        )
                        View.MAIL -> Box(Modifier.fillMaxSize().padding(18.dp)) {
                            CampusBrowser(repo, CampusModule.MAIL)
                        }
                        View.SERVICES -> ServicesView(
                            repo,
                            service,
                            { service = it; academicTool = "" },
                            academicTool,
                            { academicTool = it },
                            identity,
                            user,
                            term,
                            demo,
                            root,
                        )
                        View.SETTINGS -> SettingsView(mode, reduced, trayOnClose, setMode, setReduced, setTray, openMini, switchUser, logout, demo)
                    }
                }
            }
        }
    }

    if (dueForm) {
        TaskDialog({ dueForm = false }) { title, due ->
            if (persist(tasks + LocalTask(UUID.randomUUID().toString(), title, due))) dueForm = false
        }
    }
    if (editPersonal) {
        PersonalCourses(personal, { editPersonal = false }) { rows ->
            store.saveSchedule(term, rows, true)
            personal = rows
        }
    }
    if (termForm) {
        TermDialog(term, { termForm = false }) {
            changeSelection(it, if (view == View.GRADES) false else allTerms)
            termForm = false
        }
    }
    if (weekForm) {
        DateDialog("第一教学周的周一", monday ?: date.with(java.time.DayOfWeek.MONDAY), { weekForm = false }) { d ->
            require(d.dayOfWeek == java.time.DayOfWeek.MONDAY) { "请选择周一" }
            store.setFirstMonday(term, d)
            monday = d
            week = (ChronoUnit.DAYS.between(d, date) / 7 + 1).toInt().coerceIn(1, 25)
            weekForm = false
        }
    }
}
