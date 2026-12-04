package one.buct.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.AlertDialog
import androidx.compose.material.Divider
import androidx.compose.material.LinearProgressIndicator
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import one.buct.desktop.campus.*
import java.awt.Desktop
import java.awt.FileDialog
import java.awt.Frame
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.util.Locale

@Composable internal fun ServiceConfirm(title: String, body: String, confirm: String, close: () -> Unit, accept: () -> Unit) {
    AlertDialog(onDismissRequest = close, backgroundColor = Theme.current.surface,
        title = { Label(title, 17, weight = FontWeight.SemiBold) },
        text = { Label(body, lines = 8) },
        dismissButton = { Action("取消", close) },
        confirmButton = { Action(confirm, accept, primary = true) })
}

private fun chooseFile(saveName: String? = null): Path? {
    val dialog = FileDialog(null as Frame?, if (saveName == null) "选择本地预览文件" else "另存附件",
        if (saveName == null) FileDialog.LOAD else FileDialog.SAVE)
    return try {
        if (saveName != null) dialog.file = saveName.replace(Regex("""[\\/:*?"<>|\p{Cntrl}]"""), "_").take(120)
        dialog.isVisible = true
        dialog.files.firstOrNull()?.toPath()
    } finally { dialog.dispose() }
}

private fun schoolTaskPage(row: CampusRow): URI? = runCatching {
    URI(row.officialUrl).takeIf {
        it.scheme == "https" && it.host == "course.buct.edu.cn" && it.port in setOf(-1, 443) &&
            it.userInfo == null && it.fragment == null && it.rawPath == "/meol/jpk/course/layout/newpage/index.jsp" &&
            it.rawQuery.orEmpty().matches(Regex("""courseId=[1-9]\d*"""))
    }
}.getOrNull()

private fun pageSource(page: CampusPage?): String = when (page?.origin) {
    CampusOrigin.DEMO -> "演示数据"
    CampusOrigin.LIVE -> "已从学校同步"
    CampusOrigin.CACHED -> "本机缓存"
    CampusOrigin.NEVER -> "尚未同步"
    null -> "读取中"
}

private fun safeFailure(e: Exception) = when (e) {
    is CampusUnavailable -> e.message ?: "服务暂不可用"
    is one.buct.desktop.identity.SessionExpiredException -> "学校会话已失效，请重新登录"
    else -> "操作失败，请检查网络、会话或本机文件权限"
}

@Composable internal fun CampusBrowser(repo: CampusRepository, module: CampusModule) {
    key(repo, module) { CampusPane(repo, module) }
}

@Composable private fun CampusPane(repo: CampusRepository, module: CampusModule) {
    val p = Theme.current
    var page by remember { mutableStateOf<CampusPage?>(null) }
    var revision by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf("") }
    var search by remember { mutableStateOf("") }
    var onlyUnread by remember { mutableStateOf(false) }
    var cardLogin by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<CampusRow?>(null) }
    LaunchedEffect(revision) {
        busy = true
        try {
            page = withContext(Dispatchers.IO) { if (revision == 0) repo.load(module) else repo.refresh(module) }
            error = ""
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { error = safeFailure(e) }
        finally { busy = false }
    }
    val mail = module == CampusModule.MAIL
    val rows = page?.rows.orEmpty()
    val filtered = remember(rows, search, onlyUnread) { rows.filter {
        (!onlyUnread || it.detail.contains("未读")) && (it.title.contains(search, true) || it.detail.contains(search, true))
    } }
    val chosen = filtered.firstOrNull { it == selected || (!selected?.id.isNullOrBlank() && it.id == selected?.id) } ?: filtered.firstOrNull()
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(9.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
            Label(if (mail) "收件箱" else module.title, 16, weight = FontWeight.SemiBold)
            Tag(pageSource(page), page?.origin == CampusOrigin.LIVE)
            if ((page?.capturedAt ?: 0) > 0) Label(Instant.ofEpochMilli(page!!.capturedAt)
                .atZone(campusZone).format(DateTimeFormatter.ofPattern("MM-dd HH:mm")), 12, p.secondary)
            Spacer(Modifier.weight(1f))
            if (module == CampusModule.CARD && page != null && page?.origin != CampusOrigin.DEMO) {
                Action("校园卡认证", { cardLogin = true }, enabled = !busy)
            }
            Action(if (busy) "正在读取…" else "刷新", { revision++ }, enabled = !busy)
        }
        if (cardLogin) CardLogin(repo, { cardLogin = false }) { cardLogin = false; revision++ }
        val notice = error.ifBlank { page?.notice.orEmpty() }
        if (notice.isNotBlank()) Label(notice, 12, p.secondary, lines = 3)
        BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
            val contentWidth = maxWidth
            Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                CardBox(Modifier.width(if (contentWidth > 850.dp) 284.dp else (contentWidth * .34f).coerceIn(175.dp, 255.dp)).fillMaxHeight()) {
                    Input(search, { search = it }, if (mail) "搜索邮件或发件人" else "搜索记录", Modifier.fillMaxWidth())
                    if (mail) Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Action("全部", { onlyUnread = false }, primary = !onlyUnread)
                        Action("未读", { onlyUnread = true }, primary = onlyUnread)
                    }
                    Divider(color = p.border)
                    if (filtered.isEmpty()) {
                        val status = when {
                            busy -> "正在读取"
                            notice.isNotEmpty() && page?.origin == CampusOrigin.NEVER -> "当前未取得数据"
                            page?.origin == CampusOrigin.NEVER -> "选择刷新以同步学校数据"
                            search.isNotBlank() || onlyUnread -> "没有符合条件的记录"
                            else -> "本次数据中没有记录"
                        }
                        Empty(status)
                    }
                    LazyColumn(Modifier.fillMaxWidth().weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        items(filtered) { row ->
                            Column(Modifier.fillMaxWidth().background(if (row == chosen) p.tint else p.surface, shape)
                                .clickable(role = Role.Button) { selected = row }.padding(9.dp)) {
                                Label(row.title, 13, if (row == chosen) p.accent else p.text, FontWeight.SemiBold)
                                if (row.detail.isNotBlank()) Label(row.detail, 12, p.secondary, lines = 2)
                            }
                        }
                    }
                }
                CardBox(Modifier.weight(1f).fillMaxHeight()) {
                    if (chosen == null) Empty(if (mail) "选择一封邮件阅读" else "选择一条记录查看详情")
                    else key(repo, module, chosen.id, chosen.title) {
                        CampusDetail(repo, module, chosen, page?.origin == CampusOrigin.DEMO, { revision++ })
                    }
                }
            }
        }
    }
}

@Composable private fun CampusDetail(repo: CampusRepository, module: CampusModule, selected: CampusRow, demo: Boolean, reload: () -> Unit) {
    val p = Theme.current
    val scope = rememberCoroutineScope()
    val mail = module == CampusModule.MAIL
    val course = module == CampusModule.COURSES
    val hasDetail = selected.id.isNotBlank() && (mail || course || module == CampusModule.TASKS)
    var directories by remember { mutableStateOf(emptyList<CampusRow>()) }
    val current = directories.lastOrNull() ?: selected
    val detailId = current.id
    var revision by remember(detailId) { mutableIntStateOf(0) }
    var page by remember(detailId) { mutableStateOf<CampusPage?>(null) }
    var busy by remember(detailId) { mutableStateOf(false) }
    var working by remember { mutableStateOf(false) }
    var readChange by remember { mutableStateOf<Boolean?>(null) }
    var openUrl by remember { mutableStateOf<URI?>(null) }
    var feedback by remember(detailId) { mutableStateOf("") }
    LaunchedEffect(detailId, revision) {
        if (!hasDetail) return@LaunchedEffect
        busy = true
        try {
            page = withContext(Dispatchers.IO) {
                if (revision > 0) repo.refreshDetail(module, detailId) else repo.loadDetail(module, detailId)
            }
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { feedback = safeFailure(e) }
        finally { busy = false }
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(9.dp)) {
        Label(selected.title, 19, weight = FontWeight.SemiBold, lines = 4)
        if (selected.detail.isNotBlank()) Label(selected.detail, 13, p.secondary, lines = if (hasDetail) 4 else 1200)
        if (hasDetail) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                Tag(pageSource(page))
                Action(if (busy) "读取中…" else if (mail) "同步正文" else "同步详情", { revision++ }, enabled = !busy && !working)
                if (mail) {
                    val read = selected.detail.contains("未读")
                    Action(if (read) "标为已读" else "标为未读", { readChange = read }, enabled = !working)
                }
            }
            if (course && directories.isNotEmpty()) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Action("返回上一级", { directories = directories.dropLast(1) })
                    Label(directories.joinToString(" / ") { it.title }, 12, p.secondary, lines = 2)
                }
            }
            Divider(color = p.border)
            page?.notice?.takeIf(String::isNotBlank)?.let { Label(it, 12, p.secondary) }
            if (page?.origin == CampusOrigin.NEVER) Empty("此记录尚无本机详情，点击同步可读取。")
            if (course && page?.origin in setOf(CampusOrigin.LIVE, CampusOrigin.CACHED, CampusOrigin.DEMO) &&
                page?.rows?.isEmpty() == true) Empty("此目录没有资料")
            for (entry in page?.rows.orEmpty()) {
                if (entry.attachmentPart.isNotBlank() && (mail || course)) {
                    key(detailId, entry.attachmentPart) { DownloadPanel(repo, module, detailId, entry) }
                } else if (course && entry.id.isNotBlank()) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Label(entry.title, 14, weight = FontWeight.SemiBold)
                            if (entry.detail.isNotBlank()) Label(entry.detail, 12, p.secondary)
                        }
                        Action("打开目录", { directories = directories + entry },
                            enabled = entry.id != selected.id && directories.none { it.id == entry.id })
                    }
                } else {
                    if (entry.title != selected.title) Label(entry.title, 14, weight = FontWeight.SemiBold, lines = 5)
                    if (entry.detail.isNotBlank()) Label(entry.detail, 14, lines = Int.MAX_VALUE)
                    schoolTaskPage(entry)?.let { url ->
                        Action("前往学校提交", { openUrl = url }, enabled = !demo)
                    }
                }
            }
        }
        schoolTaskPage(selected)?.let { url ->
            Action("前往学校提交", { openUrl = url }, enabled = !demo)
            Label(if (demo) "演示模式不会打开学校页面" else "在系统浏览器中登录学校平台并手动完成作业。", 12, p.secondary)
        }
        if (mail) {
            Divider(color = p.border)
            LocalFilePreview()
        }
        if (feedback.isNotBlank()) Label(feedback, 12, p.secondary, lines = 4)
    }
    readChange?.let { wanted ->
        ServiceConfirm("更改邮件状态", "将“${selected.title}”标记为${if (wanted) "已读" else "未读"}。", "确认更改",
            { readChange = null }) {
            readChange = null
            working = true
            scope.launch {
                try {
                    withContext(Dispatchers.IO) { repo.setMailRead(selected.id, wanted) }
                    feedback = if (demo) "演示状态已更新" else "已提交状态更新"
                    reload()
                } catch (e: CancellationException) { throw e }
                catch (e: Exception) { feedback = safeFailure(e) }
                finally { working = false }
            }
        }
    }
    openUrl?.let { url -> ServiceConfirm("打开学校作业页面", "将在系统浏览器中打开 course.buct.edu.cn。", "打开学校页面", { openUrl = null }) {
        openUrl = null
        scope.launch { try { withContext(Dispatchers.IO) { Desktop.getDesktop().browse(url) } }
            catch (e: CancellationException) { throw e } catch (e: Exception) { feedback = "无法打开系统浏览器" } }
    } }
}

@Composable private fun DownloadPanel(repo: CampusRepository, module: CampusModule, detailId: String, entry: CampusRow) {
    val p = Theme.current
    val scope = rememberCoroutineScope()
    var destination by remember { mutableStateOf<Path?>(null) }
    var existed by remember { mutableStateOf(false) }
    var working by remember { mutableStateOf(false) }
    var cancelling by remember { mutableStateOf(false) }
    val cancelRequested = remember { java.util.concurrent.atomic.AtomicBoolean(false) }
    val course = module == CampusModule.COURSES
    var bytes by remember { mutableLongStateOf(0L) }
    var total by remember { mutableStateOf<Long?>(null) }
    var feedback by remember { mutableStateOf("") }
    Column(Modifier.fillMaxWidth().border(1.dp, p.border, shape).padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Label(entry.title, 14, weight = FontWeight.SemiBold, lines = 3)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Label(entry.detail, 12, p.secondary, modifier = Modifier.weight(1f))
            Action(if (course) "保存资料" else "另存附件", {
                val target = chooseFile(entry.suggestedFileName.ifBlank { "attachment" })
                if (target != null) scope.launch { existed = withContext(Dispatchers.IO) { Files.exists(target) }; destination = target }
            }, enabled = !working)
        }
        if (working) {
            val max = total
            if (max != null && max > 0) LinearProgressIndicator((bytes.toDouble() / max).coerceIn(0.0, 1.0).toFloat(), Modifier.fillMaxWidth(), color = p.accent)
            else LinearProgressIndicator(Modifier.fillMaxWidth(), color = p.accent)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Label(if (max != null) "$bytes / $max 字节" else "已接收 $bytes 字节", 12, p.secondary, modifier = Modifier.weight(1f))
                Action(if (cancelling) "正在取消…" else "取消下载", {
                    cancelRequested.set(true)
                    cancelling = true
                }, enabled = !cancelling)
            }
        }
        if (feedback.isNotBlank()) Label(feedback, 12, p.secondary)
    }
    destination?.let { target ->
        ServiceConfirm(if (existed) "覆盖已有文件" else if (course) "保存课程资料" else "保存附件", target.toString(),
            if (existed) "确认覆盖" else "确认保存", { destination = null }) {
            destination = null; working = true; cancelling = false; cancelRequested.set(false)
            bytes = 0; total = null; feedback = "正在接收文件"
            scope.launch {
                val job = currentCoroutineContext().job
                try {
                    withContext(Dispatchers.IO) {
                        val progress: (Long, Long?) -> Unit = { n, t ->
                            job.ensureActive()
                            if (cancelRequested.get()) throw CancellationException("用户取消保存")
                            bytes = n; total = t
                        }
                        if (course) repo.downloadCourseResource(detailId, entry.attachmentPart, target, existed, progress)
                        else repo.downloadMailAttachment(detailId, entry.attachmentPart, target, existed, progress)
                    }
                    feedback = "已保存至 ${target.fileName}"
                } catch (e: CancellationException) {
                    if (!job.isActive) throw e
                    feedback = "已取消保存"
                } catch (e: Exception) { feedback = safeFailure(e) }
                finally { working = false; cancelling = false }
            }
        }
    }
}

@Composable private fun LocalFilePreview() {
    val p = Theme.current
    var path by remember { mutableStateOf<Path?>(null) }
    var info by remember { mutableStateOf("") }
    LaunchedEffect(path) {
        val target = path ?: return@LaunchedEffect
        info = try {
            withContext(Dispatchers.IO) {
                val size = Files.size(target)
                val ext = target.fileName.toString().substringAfterLast('.', "").lowercase(Locale.ROOT)
                val preview = if (ext in setOf("txt", "md", "csv") && size <= 262144L) {
                    Files.newBufferedReader(target).use { reader ->
                        val buf = CharArray(1024); val n = reader.read(buf)
                        if (n > 0) "\n" + String(buf, 0, n) else ""
                    }
                } else ""
                "${target.fileName} · $size 字节$preview"
            }
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { "无法预览该文件" }
    }
    Label("本地附件预览", 14, weight = FontWeight.SemiBold)
    Label("选择文件查看名称和大小。小型 UTF-8 文本可预览开头内容，文件保留在本机。", 12, p.secondary, lines = 3)
    Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
        Action("选择本地文件", { chooseFile()?.let { info = ""; path = it } })
        if (path != null) Action("清除", { path = null; info = "" })
    }
    if (info.isNotBlank()) Label(info, 12, lines = 8)
}


@Composable private fun CardLogin(repo: CampusRepository, close: () -> Unit, authenticated: () -> Unit) {
    val p = Theme.current
    val scope = rememberCoroutineScope()
    var password by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf("") }
    AlertDialog(onDismissRequest = { if (!busy) { password = ""; close() } }, backgroundColor = p.surface,
        title = { Label("校园卡认证", 17, weight = FontWeight.SemiBold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                Label("请输入当前账号的独立校园卡口令。口令仅用于此次认证。", 13, p.secondary, lines = 3)
                Input(password, { if (!busy) password = it }, "校园卡口令", Modifier.fillMaxWidth(), secret = true)
                if (notice.isNotBlank()) Label(notice, 12, p.secondary, lines = 3)
            }
        },
        dismissButton = { Action("取消", { password = ""; close() }, enabled = !busy) },
        confirmButton = { Action(if (busy) "认证中…" else "确认认证", {
            if (!busy) {
                val secret = password.toCharArray()
                password = ""; busy = true; notice = ""
                scope.launch {
                    try { withContext(Dispatchers.IO) { repo.loginCard(secret) }; authenticated() }
                    catch (e: CancellationException) { throw e }
                    catch (e: Exception) { notice = safeFailure(e) }
                    finally { secret.fill('\u0000'); password = ""; busy = false }
                }
            }
        }, primary = true, enabled = !busy && password.isNotEmpty()) })
}
