package one.buct.desktop

import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.Checkbox
import androidx.compose.material.CheckboxDefaults
import androidx.compose.material.Divider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import one.buct.desktop.identity.DesktopIdentity
import one.buct.desktop.identity.LoginStep
import org.jetbrains.skia.Image

@Composable
internal fun LoginView(
    identity: DesktopIdentity,
    logged: (String) -> Unit,
    demo: () -> Unit,
    graduate: () -> Unit,
) {
    val p = Theme.current
    val scope = rememberCoroutineScope()
    var account by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var rememberMe by remember { mutableStateOf(false) }
    var step by remember { mutableStateOf<LoginStep?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    val previous = remember { runCatching { identity.accounts() }.getOrDefault(emptyList()) }

    DisposableEffect(Unit) { onDispose { identity.cancelLogin() } }

    fun submit() {
        if (busy) return
        val current = step
        val input = code
        val user = account.trim()
        if (current == null && (user.isBlank() || password.isEmpty())) {
            error = "请输入学号和密码"
            return
        }
        if (current != null && input.isBlank()) {
            error = "请输入验证码"
            return
        }
        val secret = password.toCharArray()
        password = ""
        busy = true
        error = ""
        scope.launch {
            try {
                val next = withContext(Dispatchers.IO) {
                    when (current) {
                        null -> identity.login(user, secret, rememberMe)
                        is LoginStep.PasswordCaptcha -> identity.submitCaptcha(input)
                        is LoginStep.SmsCaptcha -> identity.sendSms(input)
                        is LoginStep.SmsCode -> identity.submitSms(input)
                        is LoginStep.SignedIn -> current
                    }
                }
                if (next is LoginStep.SignedIn) {
                    logged(next.account)
                } else {
                    step = next
                    code = ""
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = e.message ?: "登录暂未完成"
            } finally {
                secret.fill('\u0000')
                busy = false
            }
        }
    }

    val orbState = when {
        busy -> OrbState.THINKING
        step != null -> OrbState.SEARCHING
        else -> OrbState.IDLE
    }
    val stageCode = when (step) {
        null -> "01"
        is LoginStep.PasswordCaptcha, is LoginStep.SmsCaptcha -> "02"
        is LoginStep.SmsCode -> "03"
        is LoginStep.SignedIn -> "04"
    }
    val stageLabel = when {
        busy -> "连接认证"
        step is LoginStep.SmsCode -> "短信核验"
        step != null -> "图形核验"
        else -> "待命就绪"
    }
    val stageIndex = when {
        busy -> 2
        step is LoginStep.PasswordCaptcha || step is LoginStep.SmsCaptcha -> 3
        step is LoginStep.SmsCode -> 4
        else -> 0
    }

    @Composable
    fun identityShowcase(modifier: Modifier) {
        Column(modifier, verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Brand()
                MonoLabel("WIN11 / DESKTOP", size = 10, color = p.secondary)
            }

            // Dark obsidian kinetic orb stage inspired by Orbs Components
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(shape)
                    .background(p.heroSurface)
                    .border(1.dp, if (p.isDark) p.border else Color(0xFF252A36), shape)
                    .padding(horizontal = 20.dp, vertical = 18.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SpecimenBeacon(diameter = 12.dp)
                        MonoLabel("ORBS / IDENTITY STAGE", size = 10, color = Color(0xFF9BA5B6))
                    }
                    MonoLabel(stageLabel, size = 11, color = Color(0xFFF2F5FA), weight = FontWeight.SemiBold)
                }

                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val items = listOf(
                        Triple(OrbMode.MOON, "待命", step == null && !busy),
                        Triple(OrbMode.RIPPLE, "连接", busy),
                        Triple(OrbMode.DRAPE, "核验", step != null && !busy),
                    )
                    items.forEach { (mode, caption, active) ->
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            KineticOrb(
                                mode = mode,
                                state = if (active) orbState else OrbState.IDLE,
                                color = if (active) Color(0xFFF4F6FA) else Color(0xFF8A94A6),
                                accentColor = p.signal,
                                modifier = Modifier.size(72.dp),
                            )
                            MonoLabel(
                                text = caption,
                                size = 10,
                                color = if (active) Color(0xFFF4F6FA) else Color(0xFF7D8799),
                                weight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                            )
                        }
                    }
                }

                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    for (i in 0 until 7) {
                        val active = i == stageIndex
                        Box(
                            Modifier
                                .padding(horizontal = 3.dp)
                                .size(if (active) 5.dp else 3.5.dp)
                                .clip(CircleShape)
                                .background(if (active) Color(0xFFF4F6FA) else Color(0xFF475063))
                        )
                    }
                }
            }

            // Specimen credential overview card inspired by Micrographics and Artifacts
            SpecimenCard(Modifier.fillMaxWidth()) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Label("校园工作台", 22, weight = FontWeight.Bold, modifier = Modifier.weight(1f), lines = 1)
                    DotMatrixDigits(
                        text = stageCode,
                        dotSize = 2.6.dp,
                        dotGap = 1.2.dp,
                        charGap = 3.dp,
                        color = p.text,
                    )
                }
                Label("在电脑上查看课表、成绩、邮件与本机待办，按 Windows 账号隔离保存缓存。", 13, p.secondary, lines = 3)
                SpecimenHatchBar(height = 6.dp)
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Action(
                            label = "体验演示工作台",
                            onClick = { identity.cancelLogin(); demo() },
                            enabled = !busy,
                            modifier = Modifier.weight(1f),
                        )
                        Action(
                            label = "进入研究生教务",
                            onClick = { identity.cancelLogin(); graduate() },
                            enabled = !busy,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    Action(
                        label = "使用学校网页与 Windows Hello",
                        onClick = {
                            runCatching { one.buct.desktop.identity.OfficialSchoolPage.WINDOWS_HELLO.open() }
                                .onFailure { error = "无法打开系统浏览器" }
                        },
                        enabled = !busy,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                SpecimenMorseStrip(seed = "BUCT-ONE-ENTRY-$stageCode", barHeight = 4.dp)
            }
        }
    }

    @Composable
    fun authPassCard(modifier: Modifier) {
        DitherWaveBox(
            triggerKey = "${step?.javaClass?.simpleName ?: "base"}-$busy",
            busy = busy,
            modifier = modifier,
            background = p.surface,
            borderColor = p.border,
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(22.dp)
                    .onPreviewKeyEvent { ev ->
                        if (ev.type == KeyEventType.KeyUp && (ev.key == Key.Enter || ev.key == Key.NumPadEnter)) {
                            submit()
                            true
                        } else {
                            false
                        }
                    },
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                SpecimenPunchHeader(count = 13, accentIndex = if (step == null) 1 else 6, barHeight = 10.dp)

                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        MonoLabel(if (step == null) "PASS / CREDENTIALS" else "PASS / VERIFY", size = 10, color = p.secondary)
                        Label(if (step == null) "统一身份认证" else "身份验证", 21, weight = FontWeight.Bold, lines = 1)
                    }
                    Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        MonoLabel("STEP $stageCode", size = 11, color = p.text, weight = FontWeight.SemiBold)
                        Box(Modifier.width(34.dp).height(3.dp).clip(RoundedCornerShape(2.dp)).background(p.signal))
                    }
                }

                Divider(color = p.border)

                if (step == null) {
                    Input(account, { account = it }, "学号 / 账号", Modifier.fillMaxWidth())
                    Input(password, { password = it }, "密码", Modifier.fillMaxWidth(), secret = true)
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(pillShape)
                            .background(p.soft.copy(alpha = 0.55f))
                            .clickable(role = Role.Checkbox, enabled = !busy) { rememberMe = !rememberMe }
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(
                            checked = rememberMe,
                            onCheckedChange = { if (!busy) rememberMe = it },
                            colors = CheckboxDefaults.colors(
                                checkedColor = p.accent,
                                uncheckedColor = p.secondary,
                                checkmarkColor = p.inkOnAccent,
                            ),
                        )
                        Label("在此 Windows 用户下记住会话", 12, p.text, lines = 2)
                    }
                } else {
                    val image = when (val s = step) {
                        is LoginStep.PasswordCaptcha -> s.image
                        is LoginStep.SmsCaptcha -> s.image
                        else -> null
                    }
                    if (image != null) {
                        val bitmap = remember(image) {
                            runCatching { Image.makeFromEncoded(image).toComposeImageBitmap() }.getOrNull()
                        }
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .clip(pillShape)
                                .background(p.soft)
                                .border(1.dp, p.border, pillShape)
                                .padding(12.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (bitmap != null) {
                                androidx.compose.foundation.Image(bitmap, "学校图形验证码", Modifier.height(60.dp))
                            } else {
                                Label("验证码图像无法显示，请返回重新登录", 12, p.secondary)
                            }
                        }
                    }
                    Input(
                        value = code,
                        changed = { code = it },
                        hint = if (step is LoginStep.SmsCode) "短信验证码" else "图形验证码",
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (step is LoginStep.SmsCode) {
                        val phone = (step as LoginStep.SmsCode).phoneHint
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(pillShape)
                                .background(p.tint)
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            SpecimenBeacon(diameter = 10.dp)
                            Label("验证码接收号码：$phone", 12, p.text, lines = 2)
                        }
                    }
                }

                if (error.isNotBlank()) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(pillShape)
                            .background(p.signal.copy(alpha = if (p.isDark) 0.16f else 0.10f))
                            .border(1.dp, p.signal.copy(alpha = 0.55f), pillShape)
                            .padding(horizontal = 12.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Box(Modifier.width(3.dp).height(18.dp).background(p.signal, RoundedCornerShape(2.dp)))
                        Label(error, 12, color = p.text, lines = 5, modifier = Modifier.weight(1f))
                    }
                }

                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Action(
                        label = if (busy) "正在连接…" else if (step == null) "登录工作台" else "继续核验",
                        onClick = { submit() },
                        primary = true,
                        enabled = !busy,
                        modifier = Modifier.weight(1f),
                    )
                    if (step != null) {
                        Action(
                            label = "重新登录",
                            onClick = {
                                identity.cancelLogin()
                                step = null
                                code = ""
                                error = ""
                            },
                            enabled = !busy,
                        )
                    }
                }

                if (step == null && previous.isNotEmpty()) {
                    SpecimenHatchBar(height = 6.dp)
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Label("本机已记住的账号", 12, p.secondary, FontWeight.Medium)
                        MonoLabel("${previous.size} SAVED", size = 10, color = p.secondary)
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        previous.forEach { name ->
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .clip(pillShape)
                                    .background(p.specimenSurface)
                                    .border(1.dp, p.border, pillShape)
                                    .clickable(enabled = !busy, role = Role.Button) {
                                        if (!busy) {
                                            busy = true
                                            error = ""
                                            scope.launch {
                                                val ok = withContext(Dispatchers.IO) {
                                                    runCatching { identity.restore(name) }.getOrDefault(false)
                                                }
                                                busy = false
                                                if (ok) {
                                                    logged(name)
                                                } else {
                                                    account = name
                                                    error = "上次会话已过期，请重新登录"
                                                }
                                            }
                                        }
                                    }
                                    .padding(horizontal = 12.dp, vertical = 9.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                PixelCheckBadge(checked = true, sizeDp = 16.dp)
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Label("使用 $name", 13, p.text, FontWeight.SemiBold, lines = 1)
                                    SpecimenMorseStrip(seed = name, modifier = Modifier.width(72.dp), barHeight = 3.dp)
                                }
                                MonoLabel("恢复会话 ›", size = 11, color = p.secondary)
                            }
                        }
                    }
                }
            }
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize().background(p.canvas)) {
        val maxW = maxWidth
        val wide = maxW >= 880.dp
        val pad = if (wide) 32.dp else 20.dp

        Box(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(pad),
            contentAlignment = Alignment.Center,
        ) {
            if (wide) {
                Row(
                    Modifier.widthIn(max = 1040.dp).fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(26.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    identityShowcase(Modifier.weight(1f))
                    authPassCard(Modifier.weight(1f).widthIn(max = 460.dp))
                }
            } else {
                Column(
                    Modifier.widthIn(max = 520.dp).fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(18.dp),
                ) {
                    authPassCard(Modifier.fillMaxWidth())
                    identityShowcase(Modifier.fillMaxWidth())
                }
            }
        }
    }
}

@Composable
internal fun Brand() {
    val p = Theme.current
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(
            Modifier
                .size(36.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(p.accent)
                .border(1.dp, p.border, RoundedCornerShape(10.dp)),
            contentAlignment = Alignment.Center,
        ) {
            // Crisp original pixel-grid emblem with single-point rose-magenta corner dot
            Canvas(Modifier.size(22.dp)) {
                if (size.width <= 0f || size.height <= 0f) return@Canvas
                val ink = p.inkOnAccent
                val sig = p.signal
                val cell = size.width / 5f
                val coords = listOf(
                    0 to 0, 0 to 1, 0 to 2, 0 to 3, 0 to 4,
                    1 to 2,
                    2 to 0, 2 to 1, 2 to 2, 2 to 3, 2 to 4,
                    4 to 1, 4 to 2, 4 to 3, 4 to 4,
                )
                coords.forEach { (c, r) ->
                    drawRoundRect(
                        color = ink,
                        topLeft = Offset(c * cell + 0.5f, r * cell + 0.5f),
                        size = Size((cell - 1f).coerceAtLeast(1f), (cell - 1f).coerceAtLeast(1f)),
                        cornerRadius = CornerRadius(cell * 0.28f, cell * 0.28f),
                    )
                }
                drawCircle(
                    color = sig,
                    radius = cell * 0.44f,
                    center = Offset(4.5f * cell, 0.5f * cell),
                )
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Label("北化一站", 16, color = p.text, weight = FontWeight.Bold, lines = 1)
            MonoLabel("BUCT ONE", size = 10, color = p.secondary, weight = FontWeight.Medium)
        }
    }
}
