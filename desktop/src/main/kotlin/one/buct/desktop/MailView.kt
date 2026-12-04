package one.buct.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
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
import one.buct.desktop.campus.schoolHomeworkBrowserPage
import one.buct.desktop.campus.schoolInformationPage
import one.buct.desktop.campus.CampusUnavailable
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
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                SpecimenPunchHeader(count = 9, accentIndex = 0, barHeight = 6.dp)
                Label(title, 17, weight = FontWeight.Bold)
            }
        },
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

@Composable
internal fun CampusBrowser(repo: CampusRepository, module: CampusModule) {
    key(repo, module) { CampusPane(repo, module) }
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

    LaunchedEffect(revision) {
        busy = true
        try {
            page = withContext(Dispatchers.IO) { if (revision == 0) repo.load(module) else repo.refresh(module) }
            error = ""
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = safeFailure(e)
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
    } ?: filtered.firstOrNull()

    val orbMode = when {
        busy -> OrbMode.RIPPLE
        page?.origin == CampusOrigin.LIVE || page?.origin == CampusOrigin.DEMO -> OrbMode.MOON
        else -> OrbMode.DRAPE
    }
    val orbState = when {
        busy -> OrbState.SEARCHING
        page?.origin == CampusOrigin.LIVE || page?.origin == CampusOrigin.DEMO -> OrbState.DONE
        else -> OrbState.IDLE
    }
    val orbStep = when {
        busy -> 3
        page?.origin == CampusOrigin.LIVE -> 5
        page?.origin == CampusOrigin.CACHED || page?.origin == CampusOrigin.DEMO -> 2
        else -> 0
    }

    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // Distinct Telemetry Ribbon Header (not a generic card)
        Row(
            Modifier
                .fillMaxWidth()
                .clip(shape)
                .background(p.surface)
                .border(1.dp, p.border, shape)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Label(if (mail) "校园收件箱" else module.title, 17, p.text, FontWeight.Bold, lines = 1)
                    if ((page?.capturedAt ?: 0) > 0) {
                        MonoLabel(
                            Instant.ofEpochMilli(page!!.capturedAt)
                                .atZone(campusZone)
                                .format(DateTimeFormatter.ofPattern("MM-dd HH:mm")),
                            size = 11,
                            color = p.secondary,
                        )
                    }
                }
                if (mail) {
                    MonoLabel("INBOX / READER · 共 ${rows.size} 封 · 未读 $unreadCount 封", 10, p.secondary)
                }
            }

            if (mail) {
                Row(
                    Modifier
                        .clip(pillShape)
                        .background(p.specimenSurface)
                        .border(1.dp, p.border, pillShape)
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    MonoLabel("未读", 10, p.secondary)
                    DotMatrixDigits(
                        text = "%02d".format(Locale.ROOT, unreadCount),
                        dotSize = 2.4.dp,
                        dotGap = 1.1.dp,
                        charGap = 3.dp,
                        color = if (unreadCount > 0) p.signal else p.text,
                    )
                }
            }

            OrbStatusSlot(
                mode = orbMode,
                state = orbState,
                label = if (busy) "正在读取" else pageSource(page),
                stepIndex = orbStep,
                compact = true,
            )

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

        if (cardLogin) CardLogin(repo, { cardLogin = false }) { cardLogin = false; revision++ }

        val notice = error.ifBlank { page?.notice.orEmpty() }
        if (notice.isNotBlank()) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(pillShape)
                    .background(p.tint)
                    .border(1.dp, p.border, pillShape)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(Modifier.width(3.dp).height(16.dp).background(p.signal, RoundedCornerShape(2.dp)))
                Label(notice, 12, p.text, lines = 3, modifier = Modifier.weight(1f))
            }
        }

        BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
            val contentW = maxWidth
            val stacked = contentW < 700.dp
            val railWidth = if (contentW > 920.dp) 304.dp else (contentW * 0.35f).coerceIn(205.dp, 276.dp)

            @Composable
            fun inboxRail(mod: Modifier) {
                Column(
                    mod
                        .clip(shape)
                        .background(p.specimenSurface)
                        .border(1.dp, p.border, shape)
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Input(
                        value = search,
                        changed = { search = it },
                        hint = if (mail) "搜索主题或发件人" else "搜索记录",
                        modifier = Modifier.fillMaxWidth(),
                    )

                    if (mail) {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(pillShape)
                                .background(p.surface)
                                .border(1.dp, p.border, pillShape)
                                .padding(3.dp),
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            listOf(
                                Triple(false, "全部 (${rows.size})", !onlyUnread),
                                Triple(true, "未读 ($unreadCount)", onlyUnread),
                            ).forEach { (unreadMode, labelText, active) ->
                                Box(
                                    Modifier
                                        .weight(1f)
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(if (active) p.accent else Color.Transparent)
                                        .clickable(role = Role.Tab) { onlyUnread = unreadMode }
                                        .padding(vertical = 6.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Label(
                                        value = labelText,
                                        size = 11,
                                        color = if (active) p.inkOnAccent else p.secondary,
                                        weight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                                        lines = 1,
                                    )
                                }
                            }
                        }
                    }

                    SpecimenHatchBar(height = 4.dp)

                    if (filtered.isEmpty()) {
                        val status = when {
                            busy -> "正在读取"
                            notice.isNotEmpty() && page?.origin == CampusOrigin.NEVER -> "当前未取得数据"
                            page?.origin == CampusOrigin.NEVER -> "选择刷新以同步学校数据"
                            search.isNotBlank() || onlyUnread -> "没有符合条件的记录"
                            else -> "本次数据中没有记录"
                        }
                        Empty(status)
                    } else {
                        LazyColumn(
                            Modifier.fillMaxWidth().weight(1f),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            items(filtered) { row ->
                                val isChosen = row == chosen
                                val isUnread = mail && row.detail.contains("未读")
                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .clip(pillShape)
                                        .background(if (isChosen) p.surface else Color.Transparent)
                                        .border(
                                            width = if (isChosen) 1.dp else 0.dp,
                                            color = if (isChosen) p.border else Color.Transparent,
                                            shape = pillShape,
                                        )
                                        .clickable(role = Role.Button) { selected = row }
                                        .padding(horizontal = 10.dp, vertical = 10.dp),
                                    horizontalArrangement = Arrangement.spacedBy(9.dp),
                                    verticalAlignment = Alignment.Top,
                                ) {
                                    // Distinct selection bar + unread beacon (not uniform rectangular cards)
                                    Column(
                                        Modifier.padding(top = 3.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.spacedBy(4.dp),
                                    ) {
                                        if (isChosen) {
                                            Box(Modifier.width(3.dp).height(22.dp).clip(RoundedCornerShape(2.dp)).background(p.signal))
                                        } else {
                                            Box(
                                                Modifier
                                                    .size(7.dp)
                                                    .clip(CircleShape)
                                                    .background(if (isUnread) p.signal else Color.Transparent)
                                                    .border(1.dp, if (isUnread) p.signal else p.border, CircleShape)
                                            )
                                        }
                                    }

                                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                        Label(
                                            value = row.title,
                                            size = 13,
                                            color = if (isChosen || isUnread) p.text else p.secondary,
                                            weight = if (isChosen || isUnread) FontWeight.SemiBold else FontWeight.Normal,
                                            lines = 2,
                                        )
                                        if (row.detail.isNotBlank()) {
                                            Label(row.detail, 11, p.secondary, lines = 2)
                                        }
                                        if (isChosen) {
                                            SpecimenMorseStrip(
                                                seed = row.id.ifBlank { row.title },
                                                modifier = Modifier.width(64.dp).padding(top = 2.dp),
                                                barHeight = 3.dp,
                                            )
                                        }
                                    }
                                }
                                if (!isChosen) {
                                    Divider(color = p.border.copy(alpha = 0.45f))
                                }
                            }
                        }
                    }
                }
            }

            @Composable
            fun readerStage(mod: Modifier) {
                DitherWaveBox(
                    triggerKey = chosen?.let { "${it.id}-${it.title}" } ?: "empty",
                    busy = busy && chosen == null,
                    staggerMs = 0,
                    background = p.surface,
                    borderColor = p.border,
                    modifier = mod,
                ) {
                    if (chosen == null) {
                        Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                            Empty(if (mail) "从左侧选择一封邮件开始阅读" else "从左侧选择一条记录查看详情")
                        }
                    } else {
                        key(repo, module, chosen.id, chosen.title) {
                            CampusDetail(repo, module, chosen, page?.origin == CampusOrigin.DEMO) { revision++ }
                        }
                    }
                }
            }

            if (stacked) {
                Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    inboxRail(Modifier.fillMaxWidth().height(230.dp))
                    readerStage(Modifier.fillMaxWidth().weight(1f))
                }
            } else {
                Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    inboxRail(Modifier.width(railWidth).fillMaxHeight())
                    readerStage(Modifier.weight(1f).fillMaxHeight())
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
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            feedback = safeFailure(e)
        } finally {
            busy = false
        }
    }

    val isUnread = mail && selected.detail.contains("未读")
    val detailRows = page?.rows.orEmpty()
    val attachmentEntries = detailRows.filter { it.attachmentPart.isNotBlank() && (mail || course) }
    val contentEntries = detailRows.filterNot { it.attachmentPart.isNotBlank() && (mail || course) }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // =========================================================================
        // ZONE A — SPECIMEN ENVELOPE HEADER (distinct visual zone separated by hatch)
        // =========================================================================
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(p.specimenSurface)
                .border(1.dp, p.border, RoundedCornerShape(14.dp))
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (isUnread) SpecimenBeacon(diameter = 10.dp)
                MonoLabel(
                    text = if (mail) "ENVELOPE / ${selected.id.take(10).ifBlank { "MAIL" }}" else "RECORD / DETAIL",
                    size = 10,
                    color = p.secondary,
                    modifier = Modifier.weight(1f),
                )
                if (hasDetail) {
                    Tag(pageSource(page), active = page?.origin == CampusOrigin.LIVE)
                }
            }

            Label(selected.title, 20, p.text, FontWeight.Bold, lines = 4)

            if (selected.detail.isNotBlank()) {
                Label(
                    value = selected.detail,
                    size = 13,
                    color = p.secondary,
                    lines = if (hasDetail) 5 else 1200,
                )
            }

            if (hasDetail) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Action(
                        label = if (busy) "读取中…" else if (mail) "同步正文" else "同步详情",
                        onClick = { revision++ },
                        primary = page?.origin == CampusOrigin.NEVER && !busy,
                        enabled = !busy && !working,
                    )
                    if (mail) {
                        // Contrast flip: unread -> primary "标为已读"; already read -> quiet secondary "标为未读"
                        Action(
                            label = if (isUnread) "标为已读" else "标为未读",
                            onClick = { readChange = isUnread },
                            primary = isUnread,
                            enabled = !working,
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

        SpecimenHatchBar(height = 6.dp)

        // =========================================================================
        // ZONE B — READING BODY CANVAS (unobstructed typography for body & directories)
        // =========================================================================
        if (hasDetail) {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (mail) {
                    MonoLabel("BODY / 正文内容", 10, p.secondary)
                }
                page?.notice?.takeIf(String::isNotBlank)?.let { Label(it, 12, p.secondary, lines = 4) }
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

        schoolInformationPage(module, selected)?.let { url ->
            Action(if (module == CampusModule.WEBVPN) "打开学校 WebVPN" else "阅读校方原文", { openUrl = url }, enabled = !demo)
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

        // =========================================================================
        // ZONE C — DEDICATED ATTACHMENTS SHELF (hardware ticket cards)
        // =========================================================================
        if (attachmentEntries.isNotEmpty()) {
            Divider(color = p.border)
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Section(if (course) "课程资料下载" else "邮件附件") {
                        MonoLabel("${attachmentEntries.size} FILES", 10, p.signal, FontWeight.Bold)
                    }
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

        // =========================================================================
        // ZONE D — LOCAL FILE PREVIEW SANDBOX DOCK (Mail only, clearly separated)
        // =========================================================================
        if (mail) {
            SpecimenHatchBar(height = 6.dp)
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
                    feedback = safeFailure(e)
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
        SpecimenPunchHeader(count = 11, accentIndex = if (working) 5 else -1, barHeight = 5.dp)

        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Label(entry.title, 14, p.text, FontWeight.SemiBold, lines = 3)
                if (entry.detail.isNotBlank()) Label(entry.detail, 12, p.secondary, lines = 2)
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
                DotMatrixMeter(ratio = frac, segments = 20, activeColor = p.signal, dotHeight = 6.dp)
            } else {
                LinearProgressIndicator(Modifier.fillMaxWidth().height(4.dp), color = p.signal, backgroundColor = p.border)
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
                if (feedback.startsWith("已保存")) PixelCheckBadge(checked = true, sizeDp = 15.dp)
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
                    feedback = safeFailure(e)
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

    SpecimenCard(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                MonoLabel("LOCAL SANDBOX / 只读预览", 10, p.secondary)
                Label("本地附件预览", 14, p.text, FontWeight.Bold)
            }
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
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                SpecimenPunchHeader(count = 9, accentIndex = 4, barHeight = 6.dp)
                Label("校园卡认证", 17, weight = FontWeight.Bold)
            }
        },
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
                                notice = safeFailure(e)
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
