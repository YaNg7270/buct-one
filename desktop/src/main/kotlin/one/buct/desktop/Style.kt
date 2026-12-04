package one.buct.desktop

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.OutlinedTextField
import androidx.compose.material.Text
import androidx.compose.material.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.platform.Font
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal data class Palette(
    val canvas: Color,
    val surface: Color,
    val soft: Color,
    val border: Color,
    val text: Color,
    val secondary: Color,
    val accent: Color,
    val tint: Color,
    val good: Color,
)

internal fun palette(dark: Boolean): Palette = if (dark) {
    // Humanistic warm charcoal night with ivory paper typography and restrained terracotta accent
    Palette(
        canvas = Color(0xFF171614),
        surface = Color(0xFF1F1D1A),
        soft = Color(0xFF292622),
        border = Color(0xFF38342E),
        text = Color(0xFFF2ECE2),
        secondary = Color(0xFFA8A095),
        accent = Color(0xFFEEE7DA),
        tint = Color(0xFF2D2823),
        good = Color(0xFF63A67F),
    )
} else {
    // Humanistic warm ivory newspaper paper with charcoal ink and restrained terracotta/ochre accent
    Palette(
        canvas = Color(0xFFF6F2E9),
        surface = Color(0xFFFBF9F4),
        soft = Color(0xFFEFEAE0),
        border = Color(0xFFDDD6C8),
        text = Color(0xFF262421),
        secondary = Color(0xFF655F56),
        accent = Color(0xFF262421),
        tint = Color(0xFFECE5D8),
        good = Color(0xFF2F6E4E),
    )
}

internal val Palette.isDark: Boolean get() = canvas.red < 0.25f
internal val Palette.signal: Color get() = if (isDark) Color(0xFFD97C54) else Color(0xFFB85C38)
internal val Palette.nowLine: Color get() = if (isDark) Color(0xFFE06E52) else Color(0xFFC24A2E)
internal val Palette.inkOnAccent: Color get() = if (isDark) Color(0xFF181614) else Color(0xFFFAF7F1)
internal val Palette.ditherA: Color get() = if (isDark) Color(0xFFD97C54) else Color(0xFFB85C38)
internal val Palette.ditherB: Color get() = if (isDark) Color(0xFFD49E54) else Color(0xFFA67228)
internal val Palette.ditherC: Color get() = if (isDark) Color(0xFF83A4B8) else Color(0xFF47697D)
internal val Palette.specimenSurface: Color get() = if (isDark) Color(0xFF23211D) else Color(0xFFF3EFE6)
internal val Palette.heroSurface: Color get() = if (isDark) Color(0xFF1B1A18) else Color(0xFFFAF5EB)
internal val Palette.heroInk: Color get() = if (isDark) Color(0xFFF4EFE6) else Color(0xFF24211D)
internal val Palette.heroMuted: Color get() = if (isDark) Color(0xFFA8A095) else Color(0xFF645E55)
internal val Palette.heroBorder: Color get() = if (isDark) Color(0xFF38342E) else Color(0xFFDAD2C3)
internal val Palette.heroChipBg: Color get() = if (isDark) Color(0xFF262420) else Color(0xFFF5F0E6)
internal val Palette.heroOrbWell: Color get() = if (isDark) Color(0xFF181715) else Color(0xFFF3EEE4)

internal val Theme = staticCompositionLocalOf { palette(false) }
internal val QuietMotion = staticCompositionLocalOf { false }
internal val UiFont = staticCompositionLocalOf<FontFamily?> { null }
internal val EditorialSerif: FontFamily by lazy {
    val song = java.io.File(System.getenv("WINDIR") ?: "C:/Windows", "Fonts/simsun.ttc")
    if (song.isFile) runCatching { FontFamily(Font(song)) }.getOrDefault(FontFamily.Serif)
    else FontFamily.Serif
}
internal val shape = RoundedCornerShape(14.dp)
internal val pillShape = RoundedCornerShape(10.dp)

@Composable
internal fun EditorialTitle(
    value: String,
    size: Int = 20,
    color: Color = Theme.current.text,
    weight: FontWeight = FontWeight.SemiBold,
    modifier: Modifier = Modifier,
    lines: Int = 2,
) {
    Text(
        text = value,
        modifier = modifier,
        color = color,
        fontSize = size.sp,
        fontFamily = EditorialSerif,
        fontWeight = weight,
        lineHeight = (size * 1.34).sp,
        letterSpacing = (-0.2).sp,
        maxLines = lines,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
internal fun TabularFigure(
    value: String,
    size: Int = 26,
    color: Color = Theme.current.text,
    weight: FontWeight = FontWeight.SemiBold,
    modifier: Modifier = Modifier,
    align: TextAlign = TextAlign.Start,
) {
    Text(
        text = value,
        modifier = modifier,
        textAlign = align,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        style = TextStyle(
            color = color,
            fontSize = size.sp,
            lineHeight = (size * 1.18).sp,
            fontWeight = weight,
            fontFamily = UiFont.current,
            fontFeatureSettings = "tnum",
        ),
    )
}

@Composable
internal fun Label(
    value: String,
    size: Int = 13,
    color: Color = Theme.current.text,
    weight: FontWeight = FontWeight.Normal,
    modifier: Modifier = Modifier,
    lines: Int = 2,
) {
    Text(
        text = value,
        modifier = modifier,
        color = color,
        fontSize = size.sp,
        fontFamily = UiFont.current,
        fontWeight = weight,
        lineHeight = (size * 1.46).sp,
        maxLines = lines,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
internal fun MonoLabel(
    text: String,
    size: Int = 11,
    color: Color = Theme.current.secondary,
    weight: FontWeight = FontWeight.Medium,
    modifier: Modifier = Modifier,
    lines: Int = 1,
) {
    Text(
        text = text,
        modifier = modifier,
        color = color,
        fontSize = size.sp,
        fontFamily = FontFamily.Monospace,
        fontWeight = weight,
        lineHeight = (size * 1.38).sp,
        maxLines = lines,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
internal fun CardBox(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val p = Theme.current
    Column(
        modifier
            .clip(shape)
            .background(p.surface)
            .border(1.dp, p.border, shape)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        content = content,
    )
}

@Composable
internal fun SpecimenCard(
    modifier: Modifier = Modifier,
    padded: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    val p = Theme.current
    Column(
        modifier
            .clip(shape)
            .background(p.specimenSurface)
            .border(1.dp, p.border, shape)
            .padding(if (padded) 16.dp else 0.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        content = content,
    )
}

@Composable
internal fun Action(
    label: String,
    onClick: () -> Unit,
    primary: Boolean = false,
    enabled: Boolean = true,
    modifier: Modifier = Modifier,
) {
    val p = Theme.current
    var focus by remember { mutableStateOf(false) }
    val targetBg = when {
        !enabled -> p.soft.copy(alpha = 0.65f)
        primary -> p.accent
        else -> p.surface
    }
    val targetFg = when {
        !enabled -> p.secondary.copy(alpha = 0.72f)
        primary -> p.inkOnAccent
        else -> p.text
    }
    val animDuration = if (QuietMotion.current) 0 else 140
    val bg by animateColorAsState(targetValue = targetBg, animationSpec = tween(animDuration), label = "actionBg")
    val fg by animateColorAsState(targetValue = targetFg, animationSpec = tween(animDuration), label = "actionFg")
    val borderColor = when {
        focus -> p.signal
        primary && enabled -> p.accent
        else -> p.border
    }

    Box(
        modifier
            .heightIn(min = 34.dp)
            .clip(pillShape)
            .background(bg)
            .border(if (focus) 2.dp else 1.dp, borderColor, pillShape)
            .onFocusChanged { focus = it.isFocused }
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 13.dp, vertical = 7.dp),
        contentAlignment = Alignment.Center,
    ) {
        Label(label, 12, fg, if (primary) FontWeight.SemiBold else FontWeight.Medium, lines = 1)
    }
}

@Composable
internal fun Input(
    value: String,
    changed: (String) -> Unit,
    hint: String,
    modifier: Modifier = Modifier,
    secret: Boolean = false,
) {
    val p = Theme.current
    OutlinedTextField(
        value = value,
        onValueChange = changed,
        modifier = modifier,
        singleLine = true,
        shape = pillShape,
        label = { Label(hint, 12, p.secondary) },
        textStyle = TextStyle(color = p.text, fontSize = 14.sp, fontFamily = UiFont.current),
        visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
        colors = TextFieldDefaults.outlinedTextFieldColors(
            textColor = p.text,
            backgroundColor = p.soft.copy(alpha = if (p.isDark) 0.55f else 0.35f),
            focusedBorderColor = p.accent,
            unfocusedBorderColor = p.border,
            focusedLabelColor = p.accent,
            unfocusedLabelColor = p.secondary,
            cursorColor = p.signal,
        ),
    )
}

@Composable
internal fun Tag(value: String, active: Boolean = false) {
    val p = Theme.current
    Row(
        Modifier
            .clip(RoundedCornerShape(20.dp))
            .background(if (active) p.signal.copy(alpha = if (p.isDark) 0.18f else 0.11f) else p.soft)
            .border(1.dp, if (active) p.signal.copy(alpha = 0.42f) else p.border.copy(alpha = 0.65f), RoundedCornerShape(20.dp))
            .padding(horizontal = 9.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Label(value, 11, if (active) p.signal else p.secondary, FontWeight.Medium, lines = 1)
    }
}

@Composable
internal fun NavItem(name: String, symbol: String, selected: Boolean, action: () -> Unit) {
    val p = Theme.current
    val bg by animateColorAsState(
        targetValue = if (selected) p.tint else Color.Transparent,
        animationSpec = tween(if (QuietMotion.current) 0 else 130),
        label = "navBg",
    )
    var focus by remember { mutableStateOf(false) }
    val borderColor = when {
        focus -> p.signal
        selected -> p.border
        else -> Color.Transparent
    }

    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 40.dp)
            .clip(pillShape)
            .background(bg)
            .border(if (focus) 2.dp else if (selected) 1.dp else 0.dp, borderColor, pillShape)
            .onFocusChanged { focus = it.isFocused }
            .clickable(role = Role.Tab, onClick = action)
            .padding(vertical = 8.dp)
            .padding(end = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Spacer(
            Modifier
                .width(2.5.dp)
                .height(18.dp)
                .background(if (selected) p.signal else Color.Transparent, RoundedCornerShape(3.dp))
        )
        Spacer(Modifier.width(10.dp))
        Mark(symbol, if (selected) p.text else p.secondary)
        Spacer(Modifier.width(11.dp))
        Label(
            value = name,
            size = 13,
            color = if (selected) p.text else p.secondary,
            weight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            modifier = Modifier.weight(1f),
            lines = 1,
        )
    }
}

@Composable
internal fun Mark(kind: String, color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier.size(18.dp)) {
        if (size.width <= 0f || size.height <= 0f) return@Canvas
        val s = size.width / 24f
        fun line(x: Int, y: Int, u: Int, v: Int) = drawLine(color, Offset(x * s, y * s), Offset(u * s, v * s), 1.8f * s)
        fun rbox(x: Int, y: Int, w: Int, h: Int, r: Float = 2f) = drawRoundRect(
            color = color,
            topLeft = Offset(x * s, y * s),
            size = Size(w * s, h * s),
            cornerRadius = CornerRadius(r * s, r * s),
            style = Stroke(1.6f * s),
        )
        fun dot(x: Int, y: Int, r: Float = 1.6f) = drawCircle(color, r * s, Offset(x * s, y * s))

        when (kind) {
            "home" -> {
                rbox(3, 3, 8, 8, 2.5f)
                rbox(13, 3, 8, 8, 2.5f)
                rbox(3, 13, 18, 8, 2.5f)
                dot(7, 7, 1.4f)
            }
            "time" -> {
                rbox(3, 5, 18, 16, 2.5f)
                line(3, 10, 21, 10)
                line(8, 3, 8, 6)
                line(16, 3, 16, 6)
                dot(8, 14, 1.3f)
                dot(12, 14, 1.3f)
                dot(16, 14, 1.3f)
                dot(8, 18, 1.3f)
                dot(12, 18, 1.3f)
            }
            "grade" -> {
                line(3, 20, 21, 20)
                rbox(5, 13, 3, 5, 1f)
                rbox(10, 9, 4, 9, 1f)
                rbox(16, 4, 3, 14, 1f)
            }
            "mail" -> {
                rbox(3, 5, 18, 14, 2.5f)
                line(4, 7, 12, 13)
                line(12, 13, 20, 7)
                dot(18, 16, 1.2f)
            }
            "tasks" -> {
                rbox(4, 4, 16, 16, 2.5f)
                line(7, 10, 10, 13)
                line(10, 13, 16, 7)
                line(8, 16, 16, 16)
            }
            "system" -> {
                line(3, 7, 21, 7)
                line(3, 17, 21, 17)
                drawCircle(color, 2.8f * s, Offset(9 * s, 7 * s))
                drawCircle(color, 2.8f * s, Offset(15 * s, 17 * s))
            }
            else -> {
                rbox(3, 3, 18, 18, 2.5f)
                dot(8, 8, 1.3f)
                line(11, 8, 17, 8)
                dot(8, 12, 1.3f)
                line(11, 12, 17, 12)
                dot(8, 16, 1.3f)
                line(11, 16, 15, 16)
            }
        }
    }
}

@Composable
internal fun Section(title: String, end: @Composable () -> Unit = {}) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        EditorialTitle(title, size = 16, weight = FontWeight.SemiBold, modifier = Modifier.weight(1f), lines = 1)
        end()
    }
}

@Composable
internal fun CleanCheckIndicator(
    checked: Boolean,
    modifier: Modifier = Modifier,
) {
    val p = Theme.current
    val boxShape = RoundedCornerShape(6.dp)
    Box(
        modifier
            .size(18.dp)
            .clip(boxShape)
            .background(if (checked) p.good else Color.Transparent)
            .border(1.5.dp, if (checked) p.good else p.border, boxShape),
        contentAlignment = Alignment.Center,
    ) {
        if (checked) {
            Canvas(Modifier.size(11.dp)) {
                val stroke = 1.9.dp.toPx()
                val ink = if (p.isDark) Color(0xFF0A1210) else Color.White
                drawLine(ink, Offset(size.width * 0.16f, size.height * 0.54f), Offset(size.width * 0.42f, size.height * 0.78f), stroke)
                drawLine(ink, Offset(size.width * 0.40f, size.height * 0.78f), Offset(size.width * 0.86f, size.height * 0.24f), stroke)
            }
        }
    }
}

@Composable
internal fun Empty(text: String) {
    val p = Theme.current
    Box(
        Modifier
            .fillMaxWidth()
            .clip(pillShape)
            .background(p.soft.copy(alpha = 0.55f))
            .border(1.dp, p.border.copy(alpha = 0.65f), pillShape)
            .padding(horizontal = 18.dp, vertical = 22.dp),
        contentAlignment = Alignment.Center,
    ) {
        Label(text, 13, p.secondary, lines = 5)
    }
}
