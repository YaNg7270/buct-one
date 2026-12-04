package one.buct.desktop

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.Divider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.jetbrains.skia.Image as SkiaImage

/**
 * Approved campus architectural drawing placements and classpath resource contracts.
 * Home uses the First Teaching Building pair; Login uses the Library drawing;
 * Schedule uses the Clock Tower spot illustration.
 */
internal enum class CampusArtPlacement(
    val lightResource: String,
    val darkResource: String?,
    val placementLabel: String,
) {
    HOME_TEACHING_BUILDING(
        lightResource = "art/campus-paper.jpg",
        darkResource = "art/campus-dusk.jpg",
        placementLabel = "首页主封面",
    ),
    LOGIN_LIBRARY(
        lightResource = "art/library-paper.jpg",
        darkResource = null,
        placementLabel = "登录封面",
    ),
    SCHEDULE_CLOCK_TOWER(
        lightResource = "art/clock-paper.jpg",
        darkResource = null,
        placementLabel = "课表插图",
    ),
}

internal data class ResolvedCampusArt(
    val placement: CampusArtPlacement,
    val resourcePath: String,
    val invertPaperForDark: Boolean,
)

internal fun resolveCampusArt(placement: CampusArtPlacement, isDark: Boolean): ResolvedCampusArt =
    if (isDark && placement.darkResource != null) {
        ResolvedCampusArt(
            placement = placement,
            resourcePath = placement.darkResource,
            invertPaperForDark = false,
        )
    } else {
        ResolvedCampusArt(
            placement = placement,
            resourcePath = placement.lightResource,
            invertPaperForDark = isDark,
        )
    }

internal data class EditorialCoverPalette(
    val surface: Color,
    val title: Color,
    val body: Color,
    val muted: Color,
    val accent: Color,
    val chipBg: Color,
    val chipBorder: Color,
    val primaryBg: Color,
    val primaryInk: Color,
    val divider: Color,
)

/**
 * Maps warm ivory paper (#FAF5EB) with dark charcoal ink lines to
 * warm dark charcoal paper (#1B1A18) with crisp pale warm-ivory linework.
 */
private val PaperToCharcoalInkFilter: ColorFilter = ColorFilter.colorMatrix(
    ColorMatrix(
        floatArrayOf(
            -0.95f, 0f, 0f, 0f, 264.5f,
            0f, -0.92f, 0f, 0f, 251.4f,
            0f, 0f, -0.88f, 0f, 230.8f,
            0f, 0f, 0f, 1f, 0f,
        )
    )
)

/**
 * Durable classpath image cache keyed strictly by resource path so live theme changes
 * immediately switch artworks without stale single-bitmap caching.
 */
private object CampusArtCache {
    private val lock = Any()
    private val bitmaps = HashMap<String, ImageBitmap?>()
    private val attempted = HashSet<String>()

    fun load(resourcePath: String): ImageBitmap? {
        synchronized(lock) {
            if (resourcePath in attempted) return bitmaps[resourcePath]
        }
        val decoded = decodeFromClasspath(resourcePath)
        synchronized(lock) {
            attempted += resourcePath
            bitmaps[resourcePath] = decoded
            return decoded
        }
    }

    private fun decodeFromClasspath(resourcePath: String): ImageBitmap? {
        val stream = Thread.currentThread().contextClassLoader?.getResourceAsStream(resourcePath)
            ?: CampusArtCache::class.java.classLoader?.getResourceAsStream(resourcePath)
            ?: CampusArtCache::class.java.getResourceAsStream("/$resourcePath")
            ?: return null
        return runCatching {
            stream.use { input ->
                SkiaImage.makeFromEncoded(input.readBytes()).toComposeImageBitmap()
            }
        }.getOrNull()
    }
}

@Composable
internal fun rememberCampusArtBitmap(resourcePath: String): ImageBitmap? = remember(resourcePath) {
    CampusArtCache.load(resourcePath)
}

@Composable
internal fun EditorialCoverSurface(
    placement: CampusArtPlacement,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    minHeight: Dp = 264.dp,
    photoHeightCompact: Dp = 156.dp,
    textFraction: Float = 0.52f,
    content: @Composable ColumnScope.(EditorialCoverPalette) -> Unit,
) {
    val p = Theme.current
    val resolved = remember(placement, p.isDark) { resolveCampusArt(placement, p.isDark) }
    val artwork = rememberCampusArtBitmap(resolved.resourcePath)
    val coverShape = RoundedCornerShape(16.dp)
    val paperBase = if (p.isDark) Color(0xFF1B1A18) else Color(0xFFFAF5EB)
    val leftVeilBase = if (p.isDark) Color(0xFF191A1E) else Color(0xFFFAF5EB)
    val frameBorder = if (p.isDark) Color(0xFF38342E) else Color(0xFFDAD2C3)
    val imageFilter = if (resolved.invertPaperForDark) PaperToCharcoalInkFilter else null

    val coverPalette = remember(p.isDark) {
        if (p.isDark) {
            EditorialCoverPalette(
                surface = Color(0xFF1B1A18),
                title = Color(0xFFF5F0E6),
                body = Color(0xFFD2CAC0),
                muted = Color(0xFFA69E92),
                accent = Color(0xFFD97C54),
                chipBg = Color(0xFF262420),
                chipBorder = Color(0xFF3E3A34),
                primaryBg = Color(0xFFEEE7DA),
                primaryInk = Color(0xFF181614),
                divider = Color(0xFF38342E),
            )
        } else {
            EditorialCoverPalette(
                surface = Color(0xFFFAF5EB),
                title = Color(0xFF24211D),
                body = Color(0xFF4B463F),
                muted = Color(0xFF6B655B),
                accent = Color(0xFFB85C38),
                chipBg = Color(0xFFFBF9F4),
                chipBorder = Color(0xFFD6CEC0),
                primaryBg = Color(0xFF262421),
                primaryInk = Color(0xFFFAF7F1),
                divider = Color(0xFFDDD5C7),
            )
        }
    }

    BoxWithConstraints(modifier.fillMaxWidth()) {
        val stacked = compact || maxWidth < 600.dp

        if (!stacked) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = minHeight)
                    .clip(coverShape)
                    .background(paperBase)
                    .border(1.dp, frameBorder, coverShape),
            ) {
                if (artwork != null) {
                    Image(
                        bitmap = artwork,
                        contentDescription = null,
                        contentScale = ContentScale.Fit,
                        alignment = Alignment.CenterEnd,
                        colorFilter = imageFilter,
                        modifier = Modifier.matchParentSize(),
                    )
                }

                // Subtle left-only paper/ink veil protecting typography while keeping the
                // right architectural linework crisp and unobstructed.
                Box(
                    Modifier
                        .matchParentSize()
                        .background(
                            Brush.horizontalGradient(
                                0.00f to leftVeilBase.copy(alpha = 0.94f),
                                0.35f to leftVeilBase.copy(alpha = 0.86f),
                                0.46f to leftVeilBase.copy(alpha = 0.42f),
                                0.55f to Color.Transparent,
                                1.00f to Color.Transparent,
                            )
                        )
                )

                Column(
                    Modifier
                        .align(Alignment.CenterStart)
                        .fillMaxWidth(textFraction.coerceIn(0.44f, 0.58f))
                        .padding(horizontal = 24.dp, vertical = 22.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    content(coverPalette)
                }
            }
        } else {
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(coverShape)
                    .background(paperBase)
                    .border(1.dp, frameBorder, coverShape),
            ) {
                if (artwork != null) {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .height(photoHeightCompact)
                            .background(paperBase),
                        contentAlignment = Alignment.Center,
                    ) {
                        Image(
                            bitmap = artwork,
                            contentDescription = null,
                            contentScale = ContentScale.Fit,
                            alignment = Alignment.Center,
                            colorFilter = imageFilter,
                            modifier = Modifier.matchParentSize().padding(horizontal = 8.dp, vertical = 4.dp),
                        )
                    }
                    Divider(color = frameBorder.copy(alpha = 0.7f))
                }

                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp, vertical = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    content(coverPalette)
                }
            }
        }
    }
}

@Composable
internal fun CampusSpotIllustration(
    placement: CampusArtPlacement,
    width: Dp = 136.dp,
    height: Dp = 70.dp,
    modifier: Modifier = Modifier,
) {
    val p = Theme.current
    val resolved = remember(placement, p.isDark) { resolveCampusArt(placement, p.isDark) }
    val artwork = rememberCampusArtBitmap(resolved.resourcePath) ?: return
    val paperBg = if (p.isDark) Color(0xFF1B1A18) else Color(0xFFFAF5EB)
    val imageFilter = if (resolved.invertPaperForDark) PaperToCharcoalInkFilter else null

    Box(
        modifier
            .width(width)
            .height(height)
            .clip(RoundedCornerShape(10.dp))
            .background(paperBg),
        contentAlignment = Alignment.Center,
    ) {
        Image(
            bitmap = artwork,
            contentDescription = null,
            contentScale = ContentScale.Fit,
            alignment = Alignment.Center,
            colorFilter = imageFilter,
            modifier = Modifier.matchParentSize().padding(horizontal = 4.dp, vertical = 2.dp),
        )
    }
}

@Composable
internal fun EditorialCoverPrimaryButton(
    label: String,
    cover: EditorialCoverPalette,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var focused by remember { mutableStateOf(false) }
    val btnShape = RoundedCornerShape(10.dp)
    Box(
        modifier
            .heightIn(min = 34.dp)
            .clip(btnShape)
            .background(cover.primaryBg)
            .border(if (focused) 2.dp else 1.dp, if (focused) cover.accent else cover.primaryBg, btnShape)
            .onFocusChanged { focused = it.isFocused }
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 7.dp),
        contentAlignment = Alignment.Center,
    ) {
        Label(label, size = 12, color = cover.primaryInk, weight = FontWeight.SemiBold, lines = 1)
    }
}

@Composable
internal fun EditorialCoverChip(
    title: String,
    value: String,
    cover: EditorialCoverPalette,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var focused by remember { mutableStateOf(false) }
    val chipShape = RoundedCornerShape(10.dp)
    Row(
        modifier
            .heightIn(min = 34.dp)
            .clip(chipShape)
            .background(cover.chipBg)
            .border(if (focused) 2.dp else 1.dp, if (focused) cover.accent else cover.chipBorder, chipShape)
            .onFocusChanged { focused = it.isFocused }
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 11.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Label(title, size = 12, color = cover.muted, weight = FontWeight.Medium, lines = 1)
        Label(value, size = 12, color = cover.title, weight = FontWeight.SemiBold, lines = 1)
    }
}
