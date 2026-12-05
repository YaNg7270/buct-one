package one.buct.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.AlertDialog
import androidx.compose.material.Divider
import androidx.compose.material.LinearProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import one.buct.desktop.campus.CampusModule
import one.buct.desktop.campus.CampusOrigin
import one.buct.desktop.campus.CampusPage
import one.buct.desktop.campus.CampusRepository
import one.buct.desktop.campus.CampusRow
import one.buct.desktop.campus.CampusUnavailable
import one.buct.desktop.campus.schoolHomeworkBrowserPage
import one.buct.desktop.campus.campusFailureMessage
import one.buct.desktop.campus.schoolServiceEntry
import one.buct.desktop.campus.schoolInformationPage
import java.awt.Desktop
import java.awt.FileDialog
import java.awt.Frame
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.util.Locale

@Composable
internal fun ServiceConfirm(title: String, body: String, confirm: String, close: () -> Unit, accept: () -> Unit) {
    val p = Theme.current
    AlertDialog(
        onDismissRequest = close,
        backgroundColor = p.surface,
        shape = shape,
        title = { EditorialTitle(title, size = 18, color = p.text, weight = FontWeight.SemiBold) },
        text = { Label(body, size = 13, color = p.secondary, lines = 8) },
        dismissButton = { Action("取消", close) },
        confirmButton = { Action(confirm, accept, primary = true) },
    )
}

private fun chooseFile(saveName: String? = null): Path? {
    val dialog = FileDialog(
        null as Frame?,
        if (saveName == null) "选择本地预览文件" else "另存附件",
        if (saveName == null) FileDialog.LOAD else FileDialog.SAVE,
    )
    return try {
        if (saveName != null) dialog.file = saveName.replace(Regex("""[\\/:*?"<>|\p{Cntrl}]"""), "_").take(120)
        dialog.isVisible = true
        dialog.files.firstOrNull()?.toPath()
    } finally {
        dialog.dispose()
    }
}

private fun pageSource(page: CampusPage?): String = when (page?.origin) {
    CampusOrigin.DEMO -> "演示数据"
    CampusOrigin.LIVE -> "已同步"
    CampusOrigin.CACHED -> "本机缓存"
    CampusOrigin.NEVER -> "尚未同步"
    null -> "读取中"
}

private data class MailRowSummary(
    val sender: String,
    val timestamp: String,
    val extra: String,
)

private fun parseMailDetail(detail: String): MailRowSummary {
    val parts = detail.split("·")
        .map { it.trim() }
        .filter { it.isNotEmpty() && it != "未读" && it != "已读" }
    return when {
        parts.isEmpty() -> MailRowSummary("", "", "")
        parts.size == 1 -> MailRowSummary(parts[0], "", "")
        parts.size == 2 -> MailRowSummary(parts[0], parts[1], "")
        else -> MailRowSummary(parts.first(), parts.last(), parts.subList(1, parts.size - 1).joinToString(" · "))
    }
}

@Composable
internal fun CampusBrowser(repo: CampusRepository, module: CampusModule) {
    key(repo, module) { CampusPane(repo, module) }
}

@Composable
private fun SearchPill(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
) {
    val p = Theme.current
    var focused by remember { mutableStateOf(false) }
    val pill = RoundedCornerShape(18.dp)
    Row(
        modifier
            .height(36.dp)
            .clip(pill)
            .background(if (focused) p.surface else p.soft)
            .border(if (focused) 1.5.dp else 1.dp, if (focused) p.accent else p.border, pill)
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            if (value.isEmpty()) {
                Label(placeholder, 13, p.secondary, lines = 1)
            }
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                singleLine = true,
                cursorBrush = SolidColor(p.accent),
                textStyle = TextStyle(
                    color = p.text,
                    fontSize = 13.sp,
                    fontFamily = UiFont.current,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .onFocusChanged { focused = it.isFocused },
            )
        }
        if (value.isNotEmpty()) {
            Box(
                Modifier
                    .clip(CircleShape)
                    .clickable(role = Role.Button) { onValueChange("") }
                    .padding(horizontal = 6.dp, vertical = 2.dp),
                contentAlignment = Alignment.Center,
            ) {
                Label("清除", 11, p.secondary, FontWeight.Medium, lines = 1)
            }
        }
    }
}

@Composable
private fun CampusPane(repo: CampusRepository, module: CampusModule) {
    val p = Theme.current
    var page by remember { mutableStateOf<CampusPage?>(null) }
    var revision by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf("") }
    var search by remember { mutableStateOf("") }
    var onlyUnread by remember { mutableStateOf(false) }
    var cardLogin by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<CampusRow?>(null) }
    var narrowReading by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(revision) {
        busy = true
        try {
            if (revision == 0) page = withContext(Dispatchers.IO) { repo.load(module) }
            if (page?.origin != CampusOrigin.DEMO) {
                page = withContext(Dispatchers.IO) { repo.refresh(module) }
            } else if (revision > 0) {
                page = withContext(Dispatchers.IO) { repo.load(module) }
            }
            error = ""
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = campusFailureMessage(e)
        } finally {
            busy = false
        }
    }

    val mail = module == CampusModule.MAIL
    val rows = page?.rows.orEmpty()
    val unreadCount = remember(rows) { rows.count { it.detail.contains("未读") } }
    val filtered = remember(rows, search, onlyUnread) {
        rows.filter {
            (!onlyUnread || it.detail.contains("未读")) &&
                (it.title.contains(search, true) || it.detail.contains(search, true))
        }
    }
    val chosen = filtered.firstOrNull {
        it == selected || (!selected?.id.isNullOrBlank() && it.id == selected?.id)
    } ?: if (mail) null else filtered.firstOrNull()

    LaunchedEffect(chosen) {
        if (chosen == null) narrowReading = false
    }

    val notice = error.ifBlank { page?.notice.orEmpty() }
    val capturedAt = page?.capturedAt ?: 0L
    val captureLabel = remember(capturedAt) {
        if (capturedAt > 0L) {
            Instant.ofEpochMilli(capturedAt)
                .atZone(campusZone)
                .format(DateTimeFormatter.ofPattern("MM-dd HH:mm"))
        } else {
            ""
        }
    }

    @Composable
    fun unreadToggle() {
        Row(
            Modifier
                .clip(pillShape)
                .background(p.soft)
                .border(1.dp, p.border, pillShape)
                .padding(3.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            listOf(
                false to if (page?.origin == null || page?.origin == CampusOrigin.NEVER) "全部" else "全部 (${rows.size})",
                true to if (page?.origin == null || page?.origin == CampusOrigin.NEVER) "未读" else "未读 ($unreadCount)",
            ).forEach { (unreadMode, caption) ->
                val active = onlyUnread == unreadMode
                Box(
                    Modifier
                        .clip(RoundedCornerShape(7.dp))
                        .background(if (active) p.surface else Color.Transparent)
                        .clickable(role = Role.Tab) { onlyUnread = unreadMode }
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Label(
                        value = caption,
                        size = 11,
                        color = if (active) p.text else p.secondary,
                        weight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                        lines = 1,
                    )
                }
            }
        }
    }

    @Composable
    fun toolbarActions() {
        Row(
            Modifier.horizontalScroll(rememberScrollState()),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (mail) unreadToggle()
            val statusSummary = buildString {
                append(if (busy) "读取中" else pageSource(page))
                if (captureLabel.isNotBlank()) append(" · $captureLabel")
            }
            Label(statusSummary, 11, p.secondary, lines = 1)
            if (module == CampusModule.CARD && page != null && page?.origin != CampusOrigin.DEMO) {
                Action("校园卡认证", { cardLogin = true }, enabled = !busy)
            }
            Action(
                label = if (busy) "读取中…" else "刷新",
                onClick = { revision++ },
                primary = !busy && page?.origin == CampusOrigin.NEVER,
                enabled = !busy,
            )
        }
    }

    @Composable
    fun messageListPane(narrow: Boolean, mod: Modifier) {
        Column(mod.background(p.surface)) {
            if (filtered.isEmpty()) {
                val status = when {
                    busy -> "正在读取…"
                    notice.isNotEmpty() && page?.origin == CampusOrigin.NEVER -> "当前未取得数据"
                    page?.origin == CampusOrigin.NEVER -> "点击“刷新”以同步学校数据"
                    search.isNotBlank() || onlyUnread -> "没有符合筛选条件的记录"
                    else -> "当前暂无记录"
                }
                Box(Modifier.fillMaxSize().padding(20.dp), contentAlignment = Alignment.Center) {
                    Empty(status)
                }
            } else {
                LazyColumn(Modifier.fillMaxSize()) {
                    items(filtered) { row ->
                        val isChosen = !narrow && row == chosen
                        val isUnread = mail && row.detail.contains("未读")
                        var focused by remember { mutableStateOf(false) }
                        val rowBg = when {
                            isChosen -> p.tint
                            isUnread -> p.surface
                            else -> p.specimenSurface.copy(alpha = if (p.isDark) 0.35f else 0.48f)
                        }

                        Row(
                            Modifier
                                .fillMaxWidth()
                                .background(rowBg)
                                .then(if (focused) Modifier.border(1.5.dp, p.signal) else Modifier)
                                .onFocusChanged { focused = it.isFocused }
                                .clickable(role = Role.Button) {
                                    selected = row
                                    if (narrow) narrowReading = true
                                }
                                .padding(end = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            // Quiet left selection indicator bar
                            Box(
                                Modifier
                                    .width(3.dp)
                                    .height(34.dp)
                                    .clip(RoundedCornerShape(2.dp))
                                    .background(if (isChosen) p.signal else Color.Transparent)
                            )

                            if (mail) {
                                val parsed = remember(row.detail) { parseMailDetail(row.detail) }
                                Row(
                                    Modifier
                                        .weight(1f)
                                        .padding(start = 10.dp, top = 10.dp, bottom = 10.dp),
                                    horizontalArrangement = Arrangement.spacedBy(9.dp),
                                    verticalAlignment = Alignment.Top,
                                ) {
                                    Box(
                                        Modifier
                                            .padding(top = 5.dp)
                                            .size(7.dp)
                                            .clip(CircleShape)
                                            .background(if (isUnread) p.signal else Color.Transparent)
                                    )
                                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                        if (parsed.sender.isNotBlank() || parsed.timestamp.isNotBlank() || isUnread) {
                                            Row(
                                                Modifier.fillMaxWidth(),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            ) {
                                                Label(
                                                    value = parsed.sender.ifBlank { if (isUnread) "未读邮件" else "校园邮件" },
                                                    size = 12,
                                                    color = if (isUnread || isChosen) p.text else p.secondary,
                                                    weight = if (isUnread) FontWeight.Bold else FontWeight.Medium,
                                                    modifier = Modifier.weight(1f),
                                                    lines = 1,
                                                )
                                                if (isUnread) {
                                                    Label("未读", 10, p.signal, FontWeight.SemiBold, lines = 1)
                                                }
                                                if (parsed.timestamp.isNotBlank()) {
                                                    MonoLabel(
                                                        text = parsed.timestamp,
                                                        size = 10,
                                                        color = if (isUnread) p.text else p.secondary,
                                                        weight = if (isUnread) FontWeight.SemiBold else FontWeight.Normal,
                                                    )
                                                }
                                            }
                                        }
                                        Label(
                                            value = row.title,
                                            size = 13,
                                            color = if (isUnread || isChosen) p.text else p.text.copy(alpha = 0.84f),
                                            weight = if (isUnread || isChosen) FontWeight.SemiBold else FontWeight.Normal,
                                            lines = 1,
                                        )
                                        if (parsed.extra.isNotBlank()) {
                                            Label(parsed.extra, 11, p.secondary, lines = 1)
                                        }
                                    }
                                }
                            } else {
                                Column(
                                    Modifier
                                        .weight(1f)
                                        .padding(start = 12.dp, top = 11.dp, bottom = 11.dp),
                                    verticalArrangement = Arrangement.spacedBy(3.dp),
                                ) {
                                    Label(
                                        value = row.title,
                                        size = 13,
                                        color = if (isChosen) p.text else p.text.copy(alpha = 0.90f),
                                        weight = if (isChosen) FontWeight.SemiBold else FontWeight.Medium,
                                        lines = 2,
                                    )
                                    if (row.detail.isNotBlank()) {
                                        Label(row.detail, 11, p.secondary, lines = 2)
                                    }
                                }
                            }
                        }
                        Divider(color = p.border.copy(alpha = 0.50f))
                    }
                }
            }
        }
    }

    @Composable
    fun readingPane(narrow: Boolean, mod: Modifier) {
        Column(mod.background(p.surface)) {
            if (narrow) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .background(p.specimenSurface.copy(alpha = 0.65f))
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Action("‹ 返回列表", { narrowReading = false })
                    Label(
                        value = if (mail) "校园收件箱" else module.title,
                        size = 13,
                        color = p.secondary,
                        weight = FontWeight.Medium,
                        lines = 1,
                    )
                }
                Divider(color = p.border.copy(alpha = 0.65f))
            }

            if (chosen == null) {
                Box(Modifier.fillMaxSize().padding(28.dp), contentAlignment = Alignment.Center) {
                    Empty(if (mail) "从左侧选择一封邮件开始阅读" else "从左侧选择一条记录查看详情")
                }
            } else {
                key(repo, module, chosen.id, chosen.title) {
                    CampusDetail(
                        repo = repo,
                        module = module,
                        selected = chosen,
                        demo = page?.origin == CampusOrigin.DEMO,
                        compactPadding = narrow,
                    ) { revision++ }
                }
            }
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val paneW = maxWidth
        val compactToolbar = paneW < 740.dp

        Column(
            Modifier
                .fillMaxSize()
                .clip(shape)
                .background(p.surface)
                .border(1.dp, p.border, shape),
        ) {
            // Broad, uncluttered Gmail-style top toolbar
            Column(
                Modifier
                    .fillMaxWidth()
                    .background(p.surface)
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (compactToolbar) {
                    SearchPill(
                        value = search,
                        onValueChange = { search = it },
                        placeholder = if (mail) "搜索邮件主题或发件人" else "搜索${module.title}",
                        modifier = Modifier.fillMaxWidth(),
                    )
                    toolbarActions()
                } else {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        SearchPill(
                            value = search,
                            onValueChange = { search = it },
                            placeholder = if (mail) "搜索邮件主题或发件人" else "搜索${module.title}",
                            modifier = Modifier.weight(1f),
                        )
                        toolbarActions()
                    }
                }
            }

            Divider(color = p.border)

            if (cardLogin) {
                CardLogin(repo, { cardLogin = false }) {
                    cardLogin = false
                    revision++
                }
            }

            if (notice.isNotBlank()) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .background(p.tint)
                        .padding(horizontal = 14.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Box(Modifier.width(3.dp).height(15.dp).background(p.signal, RoundedCornerShape(2.dp)))
                    Label(notice, 12, p.text, lines = 3, modifier = Modifier.weight(1f))
                    if (page?.origin != CampusOrigin.DEMO) {
                        val (label, url) = schoolServiceEntry(module)
                        Action(label, {
                            scope.launch {
                                try { withContext(Dispatchers.IO) { Desktop.getDesktop().browse(URI.create(url)) } }
                                catch (e: CancellationException) { throw e }
                                catch (e: Exception) { error = "无法打开系统浏览器，请检查默认浏览器设置" }
                            }
                        })
                    }
                }
                Divider(color = p.border.copy(alpha = 0.7f))
            }

            BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
                val contentW = maxWidth
                val narrow = contentW < 720.dp
                val listWidth = (contentW * 0.36f).coerceIn(288.dp, 368.dp)

                if (narrow) {
                    if (narrowReading && chosen != null) {
                        readingPane(narrow = true, mod = Modifier.fillMaxSize())
                    } else {
                        messageListPane(narrow = true, mod = Modifier.fillMaxSize())
                    }
                } else {
                    Row(Modifier.fillMaxSize()) {
                        messageListPane(narrow = false, mod = Modifier.width(listWidth).fillMaxHeight())
                        Box(Modifier.width(1.dp).fillMaxHeight().background(p.border))
                        readingPane(narrow = false, mod = Modifier.weight(1f).fillMaxHeight())
                    }
                }
            }
        }
    }
}

@Composable
private fun CampusDetail(
    repo: CampusRepository,
    module: CampusModule,
    selected: CampusRow,
    demo: Boolean,
    compactPadding: Boolean,
    reload: () -> Unit,
) {
    val p = Theme.current
    val scope = rememberCoroutineScope()
    val mail = module == CampusModule.MAIL
    val course = module == CampusModule.COURSES
    val hasDetail = selected.id.isNotBlank() && (mail || course || module == CampusModule.TASKS || module == CampusModule.NEWS)
    var directories by remember { mutableStateOf(emptyList<CampusRow>()) }
    val current = directories.lastOrNull() ?: selected
    val detailId = current.id
    val latestDetailId by rememberUpdatedState(detailId)
    var revision by remember(detailId) { mutableIntStateOf(0) }
    var loadedState by remember(detailId) { mutableStateOf<Pair<String, CampusPage>?>(null) }
    var busy by remember(detailId) { mutableStateOf(false) }
    var working by remember { mutableStateOf(false) }
    var readChange by remember { mutableStateOf<Boolean?>(null) }
    var openUrl by remember { mutableStateOf<URI?>(null) }
    var feedback by remember(detailId) { mutableStateOf("") }

    LaunchedEffect(detailId, revision) {
        if (!hasDetail) return@LaunchedEffect
        val targetId = detailId
        busy = true
        try {
            val loaded = withContext(Dispatchers.IO) {
                val cached = repo.loadDetail(module, targetId)
                if (revision > 0 || cached.origin == CampusOrigin.NEVER) repo.refreshDetail(module, targetId) else cached
            }
            if (latestDetailId == targetId) {
                loadedState = targetId to loaded
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (latestDetailId == targetId) {
                feedback = campusFailureMessage(e)
            }
        } finally {
            if (latestDetailId == targetId) {
                busy = false
            }
        }
    }

    val page = loadedState?.takeIf { it.first == detailId }?.second
    val isUnread = mail && selected.detail.contains("未读")
    val detailRows = page?.rows.orEmpty()
    val attachmentEntries = detailRows.filter { it.attachmentPart.isNotBlank() && (mail || course) }
    val contentEntries = detailRows.filterNot { it.attachmentPart.isNotBlank() && (mail || course) }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = if (compactPadding) 16.dp else 26.dp, vertical = 20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        // Spacious flat message header
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                EditorialTitle(
                    value = selected.title,
                    size = 21,
                    color = p.text,
                    weight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                    lines = 4,
                )
                if (hasDetail) {
                    Tag(pageSource(page), active = page?.origin == CampusOrigin.LIVE)
                }
            }

            if (selected.detail.isNotBlank()) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (isUnread) {
                        Box(Modifier.size(7.dp).clip(CircleShape).background(p.signal))
                    }
                    Label(
                        value = selected.detail,
                        size = 13,
                        color = p.secondary,
                        lines = if (hasDetail) 5 else 1200,
                        modifier = Modifier.weight(1f),
                    )
                }
            }

            val infoUrl = schoolInformationPage(module, selected)
            if (hasDetail || infoUrl != null) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(top = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (hasDetail) {
                        Action(
                            label = if (busy) "读取中…" else if (mail) "同步正文" else "同步详情",
                            onClick = { revision++ },
                            primary = page?.origin == CampusOrigin.NEVER && !busy,
                            enabled = !busy && !working,
                        )
                    }
                    if (mail && hasDetail) {
                        Action(
                            label = if (isUnread) "标为已读" else "标为未读",
                            onClick = { readChange = isUnread },
                            primary = isUnread,
                            enabled = !working,
                        )
                    }
                    if (infoUrl != null) {
                        Action(
                            label = when (module) {
                                CampusModule.WEBVPN -> "打开学校 WebVPN"
                                CampusModule.NETWORK_FEES -> "打开校园网自服务"
                                else -> "阅读校方原文"
                            },
                            onClick = { openUrl = infoUrl },
                            enabled = !demo,
                        )
                    }
                }
            }
        }

        if (course && directories.isNotEmpty()) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(pillShape)
                    .background(p.tint)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Action("返回上一级", { directories = directories.dropLast(1) })
                Label(directories.joinToString(" / ") { it.title }, 12, p.text, lines = 2, modifier = Modifier.weight(1f))
            }
        }

        Divider(color = p.border.copy(alpha = 0.65f))

        // Unobstructed flat reading body
        if (hasDetail) {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                page?.notice?.takeIf(String::isNotBlank)?.let { Label(it, 12, p.secondary, lines = 4) }
                if (busy && page == null) {
                    Label("正在加载详情…", 13, p.secondary, lines = 1)
                }
                if (page?.origin == CampusOrigin.NEVER) {
                    Empty("此记录尚无本机详情，点击上方同步按钮读取。")
                }
                if (course && page?.origin in setOf(CampusOrigin.LIVE, CampusOrigin.CACHED, CampusOrigin.DEMO) &&
                    detailRows.isEmpty()
                ) {
                    Empty("此目录没有资料")
                }

                for (entry in contentEntries) {
                    if (course && entry.id.isNotBlank()) {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(pillShape)
                                .background(p.specimenSurface)
                                .border(1.dp, p.border, pillShape)
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Label(entry.title, 14, p.text, FontWeight.SemiBold)
                                if (entry.detail.isNotBlank()) Label(entry.detail, 12, p.secondary)
                            }
                            Action(
                                label = "打开目录",
                                onClick = { directories = directories + entry },
                                enabled = entry.id != selected.id && directories.none { it.id == entry.id },
                            )
                        }
                    } else {
                        if (entry.title != selected.title && entry.title.isNotBlank()) {
                            Label(entry.title, 15, p.text, FontWeight.SemiBold, lines = 5)
                        }
                        if (entry.detail.isNotBlank()) {
                            Label(entry.detail, 14, p.text, lines = Int.MAX_VALUE)
                        }
                        schoolHomeworkBrowserPage(entry, selected.id)?.let { url ->
                            Action("打开学校作业页", { openUrl = url }, primary = !demo, enabled = !demo)
                        }
                    }
                }
            }
        }

        schoolHomeworkBrowserPage(selected, selected.id)?.let { url ->
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(pillShape)
                    .background(p.specimenSurface)
                    .border(1.dp, p.border, pillShape)
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Action("打开学校作业页", { openUrl = url }, primary = !demo, enabled = !demo)
                Label(
                    if (demo) "演示模式不会打开学校页面" else "在系统浏览器中登录学校平台并手动完成作业。",
                    12,
                    p.secondary,
                )
            }
        }

        // Clean flat attachments list
        if (attachmentEntries.isNotEmpty()) {
            Divider(color = p.border.copy(alpha = 0.65f))
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Label(if (course) "课程资料下载" else "邮件附件", 13, p.secondary, FontWeight.SemiBold, lines = 1)
                    Label("${attachmentEntries.size} 项", 12, p.signal, FontWeight.SemiBold, lines = 1)
                }
                for (entry in attachmentEntries) {
                    key(detailId, entry.attachmentPart) {
                        DownloadPanel(repo, module, detailId, entry)
                    }
                }
            }
        }

        if (feedback.isNotBlank()) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(pillShape)
                    .background(p.tint)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(Modifier.size(6.dp).clip(CircleShape).background(p.good))
                Label(feedback, 12, p.text, lines = 4)
            }
        }

        // Clean quiet local file preview panel (Mail only)
        if (mail) {
            Divider(color = p.border.copy(alpha = 0.65f))
            LocalFilePreview()
        }
    }

    readChange?.let { wanted ->
        ServiceConfirm(
            title = "更改邮件状态",
            body = "将“${selected.title}”标记为${if (wanted) "已读" else "未读"}。",
            confirm = "确认更改",
            close = { readChange = null },
        ) {
            readChange = null
            working = true
            scope.launch {
                try {
                    withContext(Dispatchers.IO) { repo.setMailRead(selected.id, wanted) }
                    feedback = if (demo) "演示状态已更新" else "已提交状态更新"
                    reload()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    feedback = campusFailureMessage(e)
                } finally {
                    working = false
                }
            }
        }
    }

    openUrl?.let { url ->
        ServiceConfirm(
            title = "打开学校页面",
            body = "将在系统浏览器中打开 ${url.host}。",
            confirm = "打开学校页面",
            close = { openUrl = null },
        ) {
            openUrl = null
            scope.launch {
                try {
                    withContext(Dispatchers.IO) { Desktop.getDesktop().browse(url) }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    feedback = "无法打开系统浏览器"
                }
            }
        }
    }
}

@Composable
private fun DownloadPanel(repo: CampusRepository, module: CampusModule, detailId: String, entry: CampusRow) {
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

    Column(
        Modifier
            .fillMaxWidth()
            .clip(pillShape)
            .background(p.specimenSurface)
            .border(1.dp, p.border, pillShape)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Label(entry.title, 13, p.text, FontWeight.SemiBold, lines = 3)
                if (entry.detail.isNotBlank()) Label(entry.detail, 11, p.secondary, lines = 2)
            }
            Action(
                label = if (course) "保存资料" else "另存附件",
                onClick = {
                    val target = chooseFile(entry.suggestedFileName.ifBlank { "attachment" })
                    if (target != null) {
                        scope.launch {
                            existed = withContext(Dispatchers.IO) { Files.exists(target) }
                            destination = target
                        }
                    }
                },
                primary = !working && feedback.isBlank(),
                enabled = !working,
            )
        }

        if (working) {
            val max = total
            if (max != null && max > 0) {
                val frac = (bytes.toDouble() / max).coerceIn(0.0, 1.0).toFloat()
                LinearProgressIndicator(
                    progress = frac,
                    modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)),
                    color = p.signal,
                    backgroundColor = p.border,
                )
            } else {
                LinearProgressIndicator(
                    modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)),
                    color = p.signal,
                    backgroundColor = p.border,
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MonoLabel(
                    text = if (max != null) "$bytes / $max B" else "已接收 $bytes B",
                    size = 11,
                    color = p.secondary,
                    modifier = Modifier.weight(1f),
                )
                Action(
                    label = if (cancelling) "正在取消…" else "取消下载",
                    onClick = {
                        cancelRequested.set(true)
                        cancelling = true
                    },
                    enabled = !cancelling,
                )
            }
        }

        if (feedback.isNotBlank()) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (feedback.startsWith("已保存")) CleanCheckIndicator(checked = true)
                Label(feedback, 12, p.secondary, lines = 2)
            }
        }
    }

    destination?.let { target ->
        ServiceConfirm(
            title = if (existed) "覆盖已有文件" else if (course) "保存课程资料" else "保存附件",
            body = target.toString(),
            confirm = if (existed) "确认覆盖" else "确认保存",
            close = { destination = null },
        ) {
            destination = null
            working = true
            cancelling = false
            cancelRequested.set(false)
            bytes = 0
            total = null
            feedback = "正在接收文件"
            scope.launch {
                val job = currentCoroutineContext().job
                try {
                    withContext(Dispatchers.IO) {
                        val progress: (Long, Long?) -> Unit = { n, t ->
                            job.ensureActive()
                            if (cancelRequested.get()) throw CancellationException("用户取消保存")
                            bytes = n
                            total = t
                        }
                        if (course) repo.downloadCourseResource(detailId, entry.attachmentPart, target, existed, progress)
                        else repo.downloadMailAttachment(detailId, entry.attachmentPart, target, existed, progress)
                    }
                    feedback = "已保存至 ${target.fileName}"
                } catch (e: CancellationException) {
                    if (!job.isActive) throw e
                    feedback = "已取消保存"
                } catch (e: Exception) {
                    feedback = campusFailureMessage(e)
                } finally {
                    working = false
                    cancelling = false
                }
            }
        }
    }
}

@Composable
private fun LocalFilePreview() {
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
                        val buf = CharArray(1024)
                        val n = reader.read(buf)
                        if (n > 0) "\n" + String(buf, 0, n) else ""
                    }
                } else ""
                "${target.fileName} · $size 字节$preview"
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            "无法预览该文件"
        }
    }

    Column(
        Modifier
            .fillMaxWidth()
            .clip(pillShape)
            .background(p.specimenSurface)
            .border(1.dp, p.border, pillShape)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Label("本地附件预览", 13, p.text, FontWeight.SemiBold, modifier = Modifier.weight(1f), lines = 1)
            Action("选择本地文件", { chooseFile()?.let { info = ""; path = it } })
            if (path != null) Action("清除", { path = null; info = "" })
        }
        Label("选择文件查看名称和大小。小型 UTF-8 文本可预览开头内容，文件始终保留在本机。", 12, p.secondary, lines = 3)
        if (info.isNotBlank()) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .clip(pillShape)
                    .background(p.surface)
                    .border(1.dp, p.border, pillShape)
                    .padding(12.dp),
            ) {
                Label(info, 12, p.text, lines = 10)
            }
        }
    }
}

@Composable
private fun CardLogin(repo: CampusRepository, close: () -> Unit, authenticated: () -> Unit) {
    val p = Theme.current
    val scope = rememberCoroutineScope()
    var password by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = { if (!busy) { password = ""; close() } },
        backgroundColor = p.surface,
        shape = shape,
        title = { EditorialTitle("校园卡认证", size = 18, color = p.text, weight = FontWeight.SemiBold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Label("请输入当前账号的独立校园卡口令。口令仅用于此次认证。", 13, p.secondary, lines = 3)
                Input(password, { if (!busy) password = it }, "校园卡口令", Modifier.fillMaxWidth(), secret = true)
                if (notice.isNotBlank()) Label(notice, 12, p.signal, lines = 3)
            }
        },
        dismissButton = { Action("取消", { password = ""; close() }, enabled = !busy) },
        confirmButton = {
            Action(
                label = if (busy) "认证中…" else "确认认证",
                onClick = {
                    if (!busy) {
                        val secret = password.toCharArray()
                        password = ""
                        busy = true
                        notice = ""
                        scope.launch {
                            try {
                                withContext(Dispatchers.IO) { repo.loginCard(secret) }
                                authenticated()
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                notice = campusFailureMessage(e)
                            } finally {
                                secret.fill('\u0000')
                                password = ""
                                busy = false
                            }
                        }
                    }
                },
                primary = true,
                enabled = !busy && password.isNotEmpty(),
            )
        },
    )
}
