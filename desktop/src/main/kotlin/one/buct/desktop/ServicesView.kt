package one.buct.desktop

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.buct.course.schedule.ScheduleIdentity
import kotlinx.coroutines.*
import one.buct.desktop.campus.*
import one.buct.desktop.identity.*
import org.jetbrains.skia.Image
import java.nio.file.Path
import java.util.UUID

private val academicNames = mapOf("exams" to "考试安排", "curriculum" to "培养方案", "rooms" to "空闲教室",
    "selection" to "选退课", "graduate" to "研究生教务")

@Composable internal fun ServicesView(repo: CampusRepository, service: CampusModule, onService: (CampusModule) -> Unit,
    academicTool: String, onAcademic: (String) -> Unit, identity: DesktopIdentity, user: String, term: Term, demo: Boolean, root: Path) {
    val p = Theme.current
    var campusMenu by remember { mutableStateOf(false) }
    var academicMenu by remember { mutableStateOf(false) }
    val card = service == CampusModule.CARD || service == CampusModule.CARD_BALANCE
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Box {
                val serviceTitle = if (card) "校园卡" else service.title
                Action(if (academicTool.isEmpty()) "$serviceTitle  ▾" else "校园服务  ▾", { campusMenu = true }, primary = academicTool.isEmpty())
                DropdownMenu(campusMenu, { campusMenu = false }, Modifier.background(p.surface)) {
                    CampusModule.entries.filterNot { it == CampusModule.MAIL || it == CampusModule.CARD_BALANCE }.forEach { item ->
                        DropdownMenuItem({
                            campusMenu = false
                            onService(if (item == CampusModule.CARD) CampusModule.CARD_BALANCE else item)
                        }) { Label(item.title) }
                    }
                }
            }
            Box {
                Action((academicNames[academicTool] ?: "教务工具") + "  ▾", { academicMenu = true }, primary = academicTool.isNotEmpty())
                DropdownMenu(academicMenu, { academicMenu = false }, Modifier.background(p.surface)) {
                    academicNames.forEach { (id, title) -> DropdownMenuItem({ academicMenu = false; onAcademic(id) }) { Label(title) } }
                }
            }
        }
        if (academicTool.isEmpty() && card) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Action("余额", { onService(CampusModule.CARD_BALANCE) }, primary = service == CampusModule.CARD_BALANCE)
                Action("消费流水", { onService(CampusModule.CARD) }, primary = service == CampusModule.CARD)
            }
        }
        key(repo, identity, user, demo, term, academicTool) {
            when (academicTool) {
                "exams" -> AcademicResults("考试安排", term.label, demo,
                    listOf(CampusRow("物理化学", "示例 · 教三楼 206 · 09:00—11:00")),
                    { identity.exams(user, term.year, term.semester).map { CampusRow(it.name,
                        listOf(it.examName, it.time, it.location, it.seat.takeIf(String::isNotBlank)?.let { seat -> "座位 $seat" }.orEmpty(),
                            it.teacher).filter(String::isNotBlank).joinToString(" · ")) } })
                "rooms" -> RoomTool(identity, user, term, demo)
                "curriculum" -> CurriculumTool(identity, user, demo)
                "selection" -> EnrollmentTool(root, user, demo)
                "graduate" -> GraduateTool(root, user, term, demo)
                else -> CampusBrowser(repo, service)
            }
        }
    }
}

@Composable private fun AcademicResults(title: String, context: String, demo: Boolean, example: List<CampusRow>,
    read: () -> List<CampusRow>, select: ((CampusRow) -> Unit)? = null) {
    val scope = rememberCoroutineScope()
    val p = Theme.current
    var results by remember { mutableStateOf<List<CampusRow>?>(if (demo) example else null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    var search by remember { mutableStateOf("") }
    val visible = results.orEmpty().filter { it.title.contains(search, true) || it.detail.contains(search, true) }
    CardBox(Modifier.fillMaxSize()) {
        Section(title) { Tag(when { demo -> "演示数据"; results == null -> "尚未查询"; error.isNotBlank() -> "上次查询结果"; else -> "已从学校读取" }) }
        Label(context, 12, p.secondary, lines = 3)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Input(search, { search = it }, "筛选名称或详情", Modifier.weight(1f))
            Action(if (busy) "查询中…" else "查询", {
                busy = true; error = ""
                scope.launch {
                    try { results = if (demo) example else withContext(Dispatchers.IO) { read() } }
                    catch (e: CancellationException) { throw e }
                    catch (e: Exception) { error = academicError(e) }
                    finally { busy = false }
                }
            }, enabled = !busy)
        }
        if (error.isNotBlank()) Label(error, 12, p.secondary, lines = 4)
        if (visible.isEmpty()) Empty(when {
            results == null -> "点击查询读取学校数据"
            search.isNotBlank() -> "没有符合筛选条件的记录"
            else -> "此查询已完成，学校未返回记录"
        })
        LazyColumn(Modifier.fillMaxWidth().weight(1f)) {
            items(visible) { row ->
                Column(Modifier.fillMaxWidth().then(if (select == null) Modifier else Modifier.clickable { select(row) })
                    .padding(vertical = 9.dp, horizontal = 6.dp)) {
                    Label(row.title, 14, weight = FontWeight.SemiBold)
                    if (row.detail.isNotBlank()) Label(row.detail, 12, p.secondary, lines = 6)
                }
                Divider(color = p.border)
            }
        }
    }
}

private fun academicError(e: Exception): String = when (e) {
    is SessionExpiredException -> "学校会话已失效，请重新登录"
    is java.io.IOException -> "无法完成学校查询，请检查校园网、登录状态和学校服务"
    else -> "未能完成操作，请检查输入及本机权限"
}

@Composable private fun RoomTool(identity: DesktopIdentity, user: String, term: Term, demo: Boolean) {
    var week by remember { mutableStateOf("1") }
    var day by remember { mutableStateOf("1") }
    var period by remember { mutableStateOf("1") }
    var campus by remember { mutableIntStateOf(0) }
    var menu by remember { mutableStateOf(false) }
    val areas = mapOf(0 to "全部校区", 2 to "北校区", 1 to "东校区", 3 to "西校区")
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Input(week, { week = it }, "周次 1–31", Modifier.weight(1f))
            Input(day, { day = it }, "星期 1–7", Modifier.weight(1f))
            Input(period, { period = it }, "节次 1–31", Modifier.weight(1f))
            Box {
                Action(areas.getValue(campus) + "  ▾", { menu = true })
                DropdownMenu(menu, { menu = false }, Modifier.background(Theme.current.surface)) {
                    areas.forEach { (id, name) -> DropdownMenuItem({ campus = id; menu = false }) { Label(name) } }
                }
            }
        }
        val w = week.toIntOrNull(); val d = day.toIntOrNull(); val n = period.toIntOrNull()
        if (w == null || d == null || n == null || w !in 1..31 || d !in 1..7 || n !in 1..31) Empty("请输入范围内的周次、星期和节次")
        else key(w,d,n,campus) {
            val sample = listOf(CampusRow("示例自习室 A201", "示例校区 · 第 $w 周 · 星期 $d · 第 $n 节"))
            AcademicResults("空闲教室", term.label, demo, sample, {
                identity.emptyClassrooms(user,term.year,term.semester,w,d,n,campus).map { room ->
                    CampusRow(room.name, listOf(room.campus,room.building,room.seats?.let { "$it 座" }.orEmpty()).filter(String::isNotBlank).joinToString(" · "))
                }
            })
        }
    }
}

@Composable private fun CurriculumTool(identity: DesktopIdentity, user: String, demo: Boolean) {
    var selected by remember { mutableStateOf<CampusRow?>(null) }
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        selected?.let { entry ->
            Action("返回培养模块", { selected = null })
            key(entry.id) {
                AcademicResults(entry.title, "模块内课程、学分及修读状态", demo,
                    listOf(CampusRow("高分子物理", "3 学分 · 已完成")), {
                    identity.curriculumCourses(user,entry.id).map { course ->
                        CampusRow(course.name, listOf(course.code, course.credits.takeIf(String::isNotBlank)?.let { "$it 学分" }.orEmpty(),
                            course.status,course.score).filter(String::isNotBlank).joinToString(" · "))
                    }
                })
            }
        } ?: AcademicResults("培养方案", "选择培养模块，查看对应课程及修读情况。", demo,
            listOf(CampusRow("专业必修", "已修 20 / 要求 32 学分", "demo-module")),
            { identity.curriculum(user).map { m -> CampusRow(m.name,
                "已修 ${m.earnedCredits.ifBlank { "—" }} / 要求 ${m.requiredCredits.ifBlank { "—" }} 学分",m.id) } },
            select = { selected = it })
    }
}

@Composable private fun OfficialButton(label: String, page: OfficialSchoolPage, demo: Boolean) {
    val scope = rememberCoroutineScope()
    var ask by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    Action(label, { ask = true }, enabled = !demo)
    if (failed) Label("无法打开系统默认浏览器", 12, Theme.current.secondary)
    if (ask) ServiceConfirm("打开学校官网", "将在系统浏览器打开 ${java.net.URI(page.url).host}，按学校页面的提示手动完成操作。", "打开官网",
        { ask = false }) { ask = false; scope.launch {
            try { withContext(Dispatchers.IO) { page.open() }; failed = false }
            catch (e: CancellationException) { throw e } catch (e: Exception) { failed = true }
        } }
}

@Composable private fun EnrollmentTool(root: Path, user: String, demo: Boolean) {
    val p = Theme.current
    val queue = remember(root,user,demo) { if (demo) null else EnrollmentQueue(root) }
    var graduate by remember { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Action("本科选退课", { graduate = false }, primary = !graduate)
        Action("研究生选退课", { graduate = true }, primary = graduate)
    }
    key(graduate) {
        val owner = (if (graduate) "graduate-intention:" else "undergraduate-intention:") + user
        var records by remember { mutableStateOf(emptyList<EnrollmentItem>()) }
        var course by remember { mutableStateOf("") }
        var section by remember { mutableStateOf("") }
        var drop by remember { mutableStateOf(false) }
        var add by remember { mutableStateOf(false) }
        var remove by remember { mutableStateOf<EnrollmentItem?>(null) }
        var busy by remember { mutableStateOf(true) }
        var feedback by remember { mutableStateOf("") }
        val localScope = rememberCoroutineScope()
        LaunchedEffect(queue, owner) {
            try { if (queue != null) records = withContext(Dispatchers.IO) { queue.list(owner) } }
            catch (e: CancellationException) { throw e } catch (e: Exception) { feedback = "无法读取当前账号的本机意向清单" }
            finally { busy = false }
        }
        fun change(action: () -> List<EnrollmentItem>) {
            if (busy) return
            busy = true; feedback = ""
            localScope.launch {
                try { records = withContext(Dispatchers.IO) { action() } }
                catch (e: CancellationException) { throw e }
                catch (e: Exception) { feedback = "本机意向清单未更新，请检查输入及本机权限" }
                finally { busy = false }
            }
        }
        CardBox(Modifier.fillMaxSize()) {
            Section("选退课意向") { Tag(if (demo) "演示清单" else "本机清单") }
            Label("记录课程与教学班。选课、退课和结果确认均在学校系统内完成。", 13, p.secondary)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Input(course,{course=it.take(120)},"课程名称",Modifier.weight(1f))
                Input(section,{section=it.take(120)},"教学班或代码（选填）",Modifier.weight(1f))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(7.dp), verticalAlignment = Alignment.CenterVertically) {
                Action("选课意向", { drop = false }, primary = !drop)
                Action("退课意向", { drop = true }, primary = drop)
                Action("加入清单", { add = true }, enabled = !busy && course.isNotBlank())
            }
            if (demo) Label("演示清单仅在当前页面有效，官网操作已关闭。", 12, p.secondary)
            OfficialButton("打开学校选退课系统", if (graduate) OfficialSchoolPage.GRADUATE_SELECTION else OfficialSchoolPage.UNDERGRADUATE_SELECTION, demo)
            if (feedback.isNotBlank()) Label(feedback,12,p.secondary)
            if (records.isEmpty()) Empty("本机尚无选退课意向")
            LazyColumn(Modifier.fillMaxWidth().weight(1f)) {
                items(records, key = { it.id }) { item ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) { Label(item.course,14,weight=FontWeight.SemiBold); Label(item.section,12,p.secondary) }
                        Tag(if (item.operation == EnrollmentOperation.DROP) "退课意向" else "选课意向")
                        Spacer(Modifier.width(8.dp)); Action("移除", { remove = item }, enabled = !busy)
                    }
                    Divider(color=p.border)
                }
            }
        }
        if (add) ServiceConfirm("加入本机清单", "$course · $section", "确认加入", { add=false }) {
            add=false
            val name=course.trim(); val group=section.trim(); val op=if(drop)EnrollmentOperation.DROP else EnrollmentOperation.ENROLL
            val old=records
            change { if (queue==null) old+EnrollmentItem(UUID.randomUUID().toString(),name,group,op)
                else { queue.add(owner,name,group,op); queue.list(owner) } }
        }
        remove?.let { item -> ServiceConfirm("移除本机意向", item.course + " · " + item.section, "确认移除", { remove=null }) {
            remove=null
            val old=records
            change { if(queue==null)old.filterNot{it.id==item.id} else {queue.remove(owner,item.id);queue.list(owner)} }
        } }
    }
}

@Composable internal fun GraduateTool(root: Path, user: String, term: Term, demo: Boolean) {
    val p=Theme.current
    val scope=rememberCoroutineScope()
    val enrolled = remember(root,user,demo) {
        if(demo) null else GraduateIdentity(root.resolve("graduate-profiles").resolve(ScheduleIdentity.digest(user)))
    }
    DisposableEffect(enrolled){ onDispose { enrolled?.deactivate() } }
    var signed by remember { mutableStateOf<String?>(if(demo)"演示研究生" else null) }
    var account by remember { mutableStateOf("") }
    var pass by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var rememberMe by remember { mutableStateOf(false) }
    var captcha by remember { mutableStateOf<LoginStep.PasswordCaptcha?>(null) }
    var busy by remember { mutableStateOf(false) }
    var accounts by remember { mutableStateOf(emptyList<String>()) }
    var notice by remember { mutableStateOf("") }
    var signOut by remember { mutableStateOf(false) }
    var grades by remember { mutableStateOf(false) }
    LaunchedEffect(enrolled) {
        if(enrolled!=null) try { accounts=withContext(Dispatchers.IO){enrolled.accounts()} }
        catch(e:CancellationException){throw e} catch(e:Exception){notice="无法读取本机研究生会话"}
    }
    fun loginAction(action: () -> LoginStep) {
        if(busy)return
        busy=true; notice=""
        scope.launch {
            try {
                when(val result=withContext(Dispatchers.IO){action()}) {
                    is LoginStep.SignedIn -> {signed=result.account;captcha=null}
                    is LoginStep.PasswordCaptcha -> {captcha=result;code=""}
                    else -> {notice="学校返回未支持的认证步骤";captcha=null}
                }
            } catch(e:CancellationException){throw e}
            catch(e:Exception){notice=if(e is SessionExpiredException) "研究生登录已过期，请重新开始" else "无法完成研究生认证，请检查账号、验证码或学校网络"}
            finally{busy=false}
        }
    }
    if(signed==null && enrolled!=null) {
        CardBox(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            Section("研究生教务登录")
            Label("使用研究生系统账号；请连接校园网或校方 VPN。",13,p.secondary)
            if(captcha==null) {
                Input(account,{account=it},"研究生账号",Modifier.widthIn(max=370.dp).fillMaxWidth())
                Input(pass,{pass=it},"研究生密码",Modifier.widthIn(max=370.dp).fillMaxWidth(),secret=true)
                Row(verticalAlignment=Alignment.CenterVertically){Checkbox(rememberMe,{rememberMe=it});Label("在此 Windows 账号下记住本次会话",12,p.secondary)}
                Action("获取验证码", {
                    val secret=pass.toCharArray();pass="";val id=account.trim();val keep=rememberMe
                    loginAction { try { enrolled.login(id, secret, keep) } finally { secret.fill('\u0000') } }
                },primary=true,enabled=!busy && account.isNotBlank() && pass.isNotEmpty())
                accounts.forEach { saved -> Action("恢复 $saved 的会话", {
                    busy=true;scope.launch {
                        try { if(withContext(Dispatchers.IO){enrolled.restore(saved)}) signed=saved else notice="记住的会话已不可用，请重新登录" }
                        catch(e:CancellationException){throw e}catch(e:Exception){notice="无法读取该账号的会话"}
                        finally{busy=false}
                    }
                },enabled=!busy) }
            } else {
                val bytes=captcha!!.image
                val picture=remember(bytes){runCatching{Image.makeFromEncoded(bytes).toComposeImageBitmap()}.getOrNull()}
                if(picture!=null) androidx.compose.foundation.Image(picture,"研究生学校图形验证码",Modifier.height(55.dp))
                Input(code,{code=it},"图形验证码",Modifier.widthIn(max=230.dp))
                Row(horizontalArrangement=Arrangement.spacedBy(7.dp)) {
                    Action("确认登录",{val entered=code.trim();code="";loginAction { enrolled.submitCaptcha(entered) }},true,!busy && code.isNotBlank())
                    Action("换一张",{loginAction { enrolled.refreshCaptcha() }},enabled=!busy)
                    Action("返回",{enrolled.cancelLogin();captcha=null;code="";notice=""},enabled=!busy)
                }
            }
            if(notice.isNotEmpty()) Label(notice,12,p.secondary,lines=3)
        }
        return
    }
    val current=signed ?: return
    Column(Modifier.fillMaxSize(), verticalArrangement=Arrangement.spacedBy(8.dp)) {
        Row(horizontalArrangement=Arrangement.spacedBy(8.dp), verticalAlignment=Alignment.CenterVertically) {
            Action("学期课表",{grades=false},primary=!grades)
            Action("历年成绩",{grades=true},primary=grades)
            Spacer(Modifier.weight(1f));Tag(if(demo)"演示数据" else current)
            if(!demo) Action("退出研究生账号",{signOut=true})
        }
        if(notice.isNotBlank()) Label(notice,12,p.secondary)
        key(grades,current,term) {
            if(grades) AcademicResults("研究生历年成绩","研究生系统返回全部历史成绩",demo,
                listOf(CampusRow("高分子材料专题","示例 · 90 分 · 3 学分")),{
                    requireNotNull(enrolled).grades(current).map { g -> CampusRow(g.name,listOf(g.term,g.score,g.credits.takeIf(String::isNotBlank)?.let{"$it 学分"}.orEmpty(),g.type).filter(String::isNotBlank).joinToString(" · ")) }
                })
            else AcademicResults("研究生课表",term.label,demo,listOf(CampusRow("高分子材料专题","示例 · 星期二 · 第 3–4 节")),{
                requireNotNull(enrolled).schedule(current,term.year,term.semester).map { c ->
                    CampusRow(c.name,listOf("星期${c.day} · 第 ${c.startPeriod}–${c.endPeriod} 节",c.location,c.teacher,c.weeks).filter(String::isNotBlank).joinToString(" · "))
                }
            })
        }
    }
    if(signOut && enrolled!=null) ServiceConfirm("退出研究生会话", "将清除此研究生账号在当前工作台下保存的会话。", "退出", {signOut=false}) {
        signOut=false;scope.launch {
            try{withContext(Dispatchers.IO){enrolled.signOut(current)};signed=null;account="";captcha=null;accounts=accounts.filterNot { it==current };notice=""}
            catch(e:CancellationException){throw e}catch(e:Exception){notice="未能清除保存的会话"}
        }
    }
}
