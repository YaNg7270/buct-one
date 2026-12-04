package one.buct.desktop

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

internal enum class OrbMode { MOON, RIPPLE, DRAPE }

internal enum class OrbState { IDLE, THINKING, SEARCHING, DONE }

private val BAYER_4X4 = arrayOf(
    floatArrayOf(0f / 16f, 8f / 16f, 2f / 16f, 10f / 16f),
    floatArrayOf(12f / 16f, 4f / 16f, 14f / 16f, 6f / 16f),
    floatArrayOf(3f / 16f, 11f / 16f, 1f / 16f, 9f / 16f),
    floatArrayOf(15f / 16f, 7f / 16f, 13f / 16f, 5f / 16f),
)

/**
 * High-legibility solid tabular numeral readout (compatible signature with legacy DotMatrixDigits).
 * Renders continuous native Material Text with system monospace tabular digits and full plain-text semantics.
 */
@Composable
internal fun DotMatrixDigits(
    text: String,
    modifier: Modifier = Modifier,
    dotSize: Dp = 3.5.dp,
    dotGap: Dp = 1.6.dp,
    charGap: Dp = 5.dp,
    color: Color = Theme.current.text,
    ghostColor: Color = Theme.current.border.copy(alpha = if (Theme.current.isDark) 0.42f else 0.34f),
    showGhost: Boolean = true,
    accentChar: Char? = null,
    accentColor: Color = Theme.current.signal,
    roundDots: Boolean = true,
) {
    val display = text.ifEmpty { "—" }
    val fontSp = (dotSize.value * 8.4f).coerceIn(18f, 44f)
    val weight = if (dotSize >= 3.2.dp) FontWeight.Bold else FontWeight.SemiBold
    val letterSp = (charGap.value * 0.12f).coerceIn(0f, 1.0f)
    val styled = buildAnnotatedString {
        if (accentChar == null) {
            append(display)
        } else {
            val targetUpper = accentChar.uppercaseChar()
            for (ch in display) {
                if (ch == accentChar || ch.uppercaseChar() == targetUpper) {
                    withStyle(SpanStyle(color = accentColor)) { append(ch) }
                } else {
                    append(ch)
                }
            }
        }
    }

    Text(
        text = styled,
        modifier = modifier,
        maxLines = 1,
        softWrap = false,
        overflow = TextOverflow.Ellipsis,
        style = TextStyle(
            color = color,
            fontSize = fontSp.sp,
            lineHeight = (fontSp * 1.12f).sp,
            fontWeight = weight,
            fontFamily = FontFamily.Monospace,
            fontFeatureSettings = "tnum",
            letterSpacing = letterSp.sp,
        ),
    )
}

private class OrbLattice(
    val count: Int,
    val x: FloatArray,
    val y: FloatArray,
    val z: FloatArray,
    val theta: FloatArray,
)

private object OrbLatticeCache {
    private fun build(count: Int): OrbLattice {
        val xs = FloatArray(count)
        val ys = FloatArray(count)
        val zs = FloatArray(count)
        val ts = FloatArray(count)
        val goldenAngle = (PI * (3.0 - sqrt(5.0))).toFloat()
        for (k in 0 until count) {
            val yk = ((k + 0.5f) / count.toFloat()) * 2f - 1f
            val rk = sqrt((1f - yk * yk).coerceAtLeast(0f))
            val tk = k * goldenAngle
            xs[k] = rk * cos(tk)
            ys[k] = yk
            zs[k] = rk * sin(tk)
            ts[k] = tk
        }
        return OrbLattice(count, xs, ys, zs, ts)
    }

    val mini: OrbLattice by lazy { build(96) }
    val medium: OrbLattice by lazy { build(320) }
    val hero: OrbLattice by lazy { build(540) }
}

/**
 * 3D projected dense Fibonacci diagonal-lattice sphere inspired by Orbs Components (Moon, Ripple, Drape).
 * Uses cached unit-sphere geometry for smooth high-DPI rendering and freezes cleanly when QuietMotion.current is true.
 */
@Composable
internal fun KineticOrb(
    mode: OrbMode,
    state: OrbState,
    modifier: Modifier = Modifier,
    color: Color = Theme.current.text,
    accentColor: Color = Theme.current.signal,
) {
    val quiet = QuietMotion.current
    val staticPhase = when (state) {
        OrbState.IDLE -> 0.52f
        OrbState.THINKING -> 2.10f
        OrbState.SEARCHING -> 3.55f
        OrbState.DONE -> 5.05f
    }
    val phase = if (quiet) {
        staticPhase
    } else {
        val duration = when (state) {
            OrbState.IDLE -> 9600
            OrbState.THINKING -> 3800
            OrbState.SEARCHING -> 2600
            OrbState.DONE -> 8200
        }
        val transition = rememberInfiniteTransition(label = "kineticOrb")
        val animated by transition.animateFloat(
            initialValue = 0f,
            targetValue = (2.0 * PI).toFloat(),
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = duration, easing = LinearEasing),
                repeatMode = RepeatMode.Restart,
            ),
            label = "orbPhase",
        )
        animated
    }

    val isDark = Theme.current.isDark
    val backTint = color.copy(alpha = if (isDark) 0.11f else 0.09f)

    Canvas(modifier.clearAndSetSemantics {}) {
        if (size.width <= 0f || size.height <= 0f) return@Canvas
        val minSide = min(size.width, size.height)
        val cx = size.width * 0.5f
        val cy = size.height * 0.5f
        val baseR = minSide * 0.42f

        val lattice = when {
            minSide >= 84.dp.toPx() -> OrbLatticeCache.hero
            minSide >= 40.dp.toPx() -> OrbLatticeCache.medium
            else -> OrbLatticeCache.mini
        }
        val dotBase = (baseR * when {
            lattice.count >= 480 -> 0.025f
            lattice.count >= 240 -> 0.034f
            else -> 0.056f
        }).coerceIn(0.85.dp.toPx(), 1.95.dp.toPx())

        val activeEnergy = when (state) {
            OrbState.IDLE -> 0.42f
            OrbState.THINKING -> 0.82f
            OrbState.SEARCHING -> 1.0f
            OrbState.DONE -> 0.55f
        }

        // Subtle sphere volume disc so dark and light themes both show crisp circular boundaries
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(
                    color.copy(alpha = if (isDark) 0.07f else 0.05f),
                    Color.Transparent,
                ),
                center = Offset(cx, cy),
                radius = (baseR * 1.18f).coerceAtLeast(1f),
            ),
            radius = baseR * 1.18f,
            center = Offset(cx, cy),
        )

        val rot = phase * when (mode) {
            OrbMode.MOON -> 0.22f
            OrbMode.RIPPLE -> 0.45f
            OrbMode.DRAPE -> 0.28f
        }
        val cosRot = cos(rot)
        val sinRot = sin(rot)

        val moonAngle = when (state) {
            OrbState.IDLE -> 1.18f + 0.16f * sin(phase)
            OrbState.THINKING -> 0.42f + 0.38f * cos(phase)
            OrbState.SEARCHING -> -0.18f + 0.34f * sin(phase)
            OrbState.DONE -> 0.16f
        }
        val lightX = sin(moonAngle)
        val lightY = -0.22f
        val lightZ = cos(moonAngle)

        val xs = lattice.x
        val ys = lattice.y
        val zs = lattice.z
        val ts = lattice.theta
        val count = lattice.count

        for (k in 0 until count) {
            val x0 = xs[k]
            val y0 = ys[k]
            val z0 = zs[k]
            var rx = x0 * cosRot + z0 * sinRot
            var ry = y0
            var rz = -x0 * sinRot + z0 * cosRot

            var rScale = 1f
            var shade = 0.5f

            when (mode) {
                OrbMode.MOON -> {
                    val ndotl = rx * lightX + ry * lightY + rz * lightZ
                    val lit = ((ndotl + 0.18f) / 1.18f).coerceIn(0f, 1f)
                    shade = if (state == OrbState.DONE) {
                        (0.28f + 0.72f * lit).coerceIn(0f, 1f)
                    } else {
                        (lit * lit).coerceIn(0f, 1f)
                    }
                }
                OrbMode.RIPPLE -> {
                    val diag = rx * 0.74f - ry * 0.67f
                    val wave = sin(diag * 9.8f - phase * 2.1f)
                    val bulgeRegion = if (rx > 0.06f && ry < -0.06f) ((rx - 0.06f) * (-ry)).coerceIn(0f, 1f) else 0f
                    val crest = if (state == OrbState.SEARCHING || state == OrbState.THINKING) {
                        bulgeRegion * (0.28f + 0.18f * max(0f, sin(phase * 1.5f + diag * 4f))) * activeEnergy
                    } else {
                        bulgeRegion * 0.10f
                    }
                    rScale = 1f + wave * 0.058f * activeEnergy + crest
                    val ridge = (wave + 1f) * 0.5f
                    shade = (0.10f + 0.90f * (ridge * ridge) * (0.38f + 0.62f * ((rz + 1f) * 0.5f))).coerceIn(0f, 1f)
                }
                OrbMode.DRAPE -> {
                    val lowerMask = ((ry - 0.02f) / 0.98f).coerceIn(0f, 1f)
                    val ang = ts[k] + rot
                    val foldWave = sin(ang * 4f + phase * 1.2f)
                    val hemDrop = (0.5f + 0.5f * foldWave) * 0.24f * lowerMask * lowerMask * (0.68f + 0.32f * activeEnergy)
                    val flare = cos(ang * 3f - phase * 0.9f) * 0.11f * lowerMask * activeEnergy
                    ry = (ry + hemDrop).coerceAtMost(1.16f)
                    rx *= (1f + flare)
                    rz *= (1f + flare * 0.55f)
                    val crease = (foldWave + 1f) * 0.5f
                    shade = (0.14f + 0.54f * ((rz + 1f) * 0.5f) + 0.32f * (crease * crease)).coerceIn(0f, 1f)
                }
            }

            val px = cx + rx * baseR * rScale
            val py = cy + ry * baseR * rScale

            if (rz < -0.08f) {
                drawCircle(
                    color = backTint,
                    radius = dotBase * 0.56f,
                    center = Offset(px, py),
                )
                continue
            }

            val depthAlpha = ((rz + 0.20f) / 1.20f).coerceIn(0.16f, 1f)
            val floor = if (isDark) 0.10f else 0.14f
            val litAlpha = (floor + (1f - floor) * shade) * depthAlpha
            val highlightCrest = mode == OrbMode.RIPPLE && state == OrbState.SEARCHING && shade > 0.86f
            val dotColor = if (highlightCrest) {
                accentColor.copy(alpha = litAlpha.coerceIn(0.30f, 0.96f))
            } else {
                color.copy(alpha = litAlpha.coerceIn(0.09f, 0.96f))
            }
            drawCircle(
                color = dotColor,
                radius = dotBase * (0.58f + 0.58f * shade),
                center = Offset(px, py),
            )
        }
    }
}

/**
 * Compact status indicator inspired by Orbs Components:
 * mini KineticOrb + status text + 7-dot discrete state bar.
 */
@Composable
internal fun OrbStatusSlot(
    mode: OrbMode,
    state: OrbState,
    label: String,
    stepIndex: Int,
    modifier: Modifier = Modifier,
    totalSteps: Int = 7,
    compact: Boolean = false,
) {
    val p = Theme.current
    Row(
        modifier
            .clip(RoundedCornerShape(20.dp))
            .background(p.soft)
            .border(1.dp, p.border, RoundedCornerShape(20.dp))
            .padding(horizontal = if (compact) 10.dp else 12.dp, vertical = if (compact) 5.dp else 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        KineticOrb(mode = mode, state = state, modifier = Modifier.size(if (compact) 22.dp else 26.dp))
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Label(label, size = if (compact) 11 else 12, color = p.text, weight = FontWeight.SemiBold, lines = 1)
            Row(horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) {
                val clamped = stepIndex.coerceIn(0, (totalSteps - 1).coerceAtLeast(0))
                for (i in 0 until totalSteps) {
                    val active = i == clamped
                    Box(
                        Modifier
                            .size(if (active) 4.5.dp else 3.dp)
                            .clip(CircleShape)
                            .background(
                                when {
                                    active && state == OrbState.DONE -> p.good
                                    active && state == OrbState.SEARCHING -> p.signal
                                    active -> p.accent
                                    else -> p.secondary.copy(alpha = 0.35f)
                                }
                            )
                    )
                }
            }
        }
    }
}

/**
 * Rounded surface with Dither Waves inspired staggered halftone transition wave & RGB perimeter dispersion.
 * Plays smoothly when triggerKey changes; freezes cleanly with a calm corner micro-halftone when QuietMotion is enabled.
 */
@Composable
internal fun DitherWaveBox(
    triggerKey: Any?,
    modifier: Modifier = Modifier,
    busy: Boolean = false,
    staggerMs: Int = 0,
    containerShape: Shape = shape,
    background: Color = Theme.current.surface,
    borderColor: Color = Theme.current.border,
    content: @Composable BoxScope.() -> Unit,
) {
    val p = Theme.current
    val quiet = QuietMotion.current
    val wave = remember { Animatable(1f) }

    LaunchedEffect(triggerKey, quiet) {
        if (quiet) {
            wave.snapTo(1f)
            return@LaunchedEffect
        }
        if (staggerMs > 0) delay(staggerMs.toLong())
        wave.snapTo(0f)
        wave.animateTo(
            targetValue = 1f,
            animationSpec = tween(durationMillis = 820, easing = FastOutSlowInEasing),
        )
    }

    val busyPhase = if (busy && !quiet) {
        val inf = rememberInfiniteTransition(label = "ditherBusy")
        val v by inf.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1600, easing = LinearEasing),
                repeatMode = RepeatMode.Restart,
            ),
            label = "ditherBusyPhase",
        )
        v
    } else {
        -1f
    }

    Box(
        modifier
            .clip(containerShape)
            .background(background)
            .border(1.dp, borderColor, containerShape)
    ) {
        content()

        val progress = wave.value
        val showSweep = !quiet && progress < 0.995f
        val showBusyRim = busy
        if (showSweep || showBusyRim) {
            Canvas(Modifier.matchParentSize().clearAndSetSemantics {}) {
                if (size.width <= 0f || size.height <= 0f) return@Canvas
                val cell = max(5.5.dp.toPx(), max(size.width / 115f, size.height / 75f)).coerceAtLeast(1f)
                val cols = (size.width / cell).toInt().coerceAtLeast(1)
                val rows = (size.height / cell).toInt().coerceAtLeast(1)
                val cx = size.width * 0.5f
                val cy = size.height * 0.54f
                val maxDist = sqrt(cx * cx + cy * cy).coerceAtLeast(1f)
                val alphaScale = if (p.isDark) 0.72f else 0.46f

                if (showSweep) {
                    // Radial outward halftone wavefront: center clears immediately behind wave, colorful dither lingers to rim
                    val front = progress * 1.32f
                    val bandWidth = 0.36f
                    val fadeOut = (1f - progress * 0.85f).coerceIn(0f, 1f)
                    for (r in 0 until rows) {
                        for (c in 0 until cols) {
                            val px = (c + 0.5f) * cell
                            val py = (r + 0.5f) * cell
                            val d = sqrt((px - cx) * (px - cx) + (py - cy) * (py - cy)) / maxDist
                            if (d < front - bandWidth * 0.45f) continue
                            val delta = abs(d - front)
                            if (delta > bandWidth) continue
                            val intensity = (1f - delta / bandWidth) * fadeOut
                            val threshold = BAYER_4X4[r and 3][c and 3]
                            if (intensity <= threshold * 0.64f) continue

                            val paletteColor = when ((c + r) % 3) {
                                0 -> p.ditherA
                                1 -> p.ditherB
                                else -> p.ditherC
                            }
                            val rad = (cell * 0.37f) * (0.55f + 0.45f * intensity)
                            drawCircle(
                                color = paletteColor.copy(alpha = (intensity * alphaScale).coerceIn(0.08f, 0.76f)),
                                radius = rad,
                                center = Offset(px, py),
                            )
                            if (delta < bandWidth * 0.38f) {
                                drawCircle(
                                    color = p.signal.copy(alpha = (intensity * alphaScale * 0.52f).coerceIn(0.05f, 0.42f)),
                                    radius = rad * 0.74f,
                                    center = Offset((px + 2.dp.toPx()).coerceAtMost(size.width), py),
                                )
                            }
                        }
                    }
                }

                if (showBusyRim) {
                    // Perimeter-only halftone shimmer while loading/syncing; fixed static corner dots when QuietMotion is enabled
                    val rimDepth = if (quiet) 14.dp.toPx() else 20.dp.toPx()
                    val sweepX = if (busyPhase >= 0f) busyPhase * size.width else size.width * 0.18f
                    for (r in 0 until rows) {
                        for (c in 0 until cols) {
                            val px = (c + 0.5f) * cell
                            val py = (r + 0.5f) * cell
                            val edgeDist = min(min(px, size.width - px), min(py, size.height - py))
                            if (edgeDist > rimDepth) continue
                            if (quiet && py > rimDepth) continue
                            val edgeFactor = 1f - edgeDist / rimDepth
                            val waveFocus = if (quiet) {
                                0.48f
                            } else {
                                val dx = abs(px - sweepX) / size.width.coerceAtLeast(1f)
                                (1f - min(dx, 1f - dx) * 3.0f).coerceIn(0.14f, 1f)
                            }
                            val strength = edgeFactor * waveFocus
                            if (strength <= BAYER_4X4[r and 3][c and 3] * 0.80f) continue
                            val dotTint = if ((c + r) % 2 == 0) p.ditherA else p.ditherC
                            drawCircle(
                                color = dotTint.copy(alpha = (strength * alphaScale * 0.72f).coerceIn(0.06f, 0.48f)),
                                radius = cell * 0.25f,
                                center = Offset(px, py),
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Diagonal hatch architectural separator inspired by Micrographics and Artifacts frame 2 (0.63s).
 */
@Composable
internal fun SpecimenHatchBar(
    modifier: Modifier = Modifier,
    color: Color = Theme.current.border,
    height: Dp = 8.dp,
) {
    Canvas(modifier.fillMaxWidth().height(height).clearAndSetSemantics {}) {
        if (size.width <= 0f || size.height <= 0f) return@Canvas
        val step = 6.dp.toPx()
        val stroke = 1.25.dp.toPx()
        var x = -size.height
        while (x < size.width + size.height) {
            drawLine(
                color = color,
                start = Offset(x, size.height),
                end = Offset(x + size.height * 0.85f, 0f),
                strokeWidth = stroke,
                cap = StrokeCap.Round,
            )
            x += step
        }
    }
}

/**
 * Top punch-bar capsule row inspired by Micrographics and Artifacts frame 4 (1.59s).
 */
@Composable
internal fun SpecimenPunchHeader(
    modifier: Modifier = Modifier,
    count: Int = 13,
    color: Color = Theme.current.text.copy(alpha = if (Theme.current.isDark) 0.78f else 0.85f),
    accentIndex: Int = -1,
    accentColor: Color = Theme.current.signal,
    barHeight: Dp = 12.dp,
) {
    Canvas(modifier.fillMaxWidth().height(barHeight).clearAndSetSemantics {}) {
        if (size.width <= 0f || size.height <= 0f || count <= 0) return@Canvas
        val slot = size.width / count
        val barW = (slot * 0.36f).coerceIn(3.dp.toPx(), 7.dp.toPx())
        val radius = CornerRadius(barW * 0.5f, barW * 0.5f)
        for (i in 0 until count) {
            val left = i * slot + (slot - barW) * 0.5f
            drawRoundRect(
                color = if (i == accentIndex) accentColor else color,
                topLeft = Offset(left, 0f),
                size = Size(barW, size.height),
                cornerRadius = radius,
            )
        }
    }
}

/**
 * Deterministic Morse-like dash-and-dot capsule rhythm strip inspired by Micrographics frames 1 & 4.
 */
@Composable
internal fun SpecimenMorseStrip(
    seed: String,
    modifier: Modifier = Modifier,
    color: Color = Theme.current.text.copy(alpha = if (Theme.current.isDark) 0.72f else 0.80f),
    accentColor: Color = Theme.current.signal,
    barHeight: Dp = 5.dp,
) {
    Canvas(modifier.fillMaxWidth().height(barHeight).clearAndSetSemantics {}) {
        if (size.width <= 0f || size.height <= 0f) return@Canvas
        var h = seed.hashCode().let { if (it == 0) 0x5A3C91 else it }
        var x = 0f
        val gap = 4.dp.toPx()
        val unit = size.height
        val radius = CornerRadius(unit * 0.5f, unit * 0.5f)
        var step = 0
        while (x + unit < size.width && step < 18) {
            h = h * 1664525 + 1013904223
            val kind = (h ushr 24) and 3
            val w = when (kind) {
                0 -> unit
                1 -> unit * 2.6f
                2 -> unit * 4.8f
                else -> unit * 1.4f
            }
            val drawW = min(w, size.width - x)
            if (drawW >= unit * 0.8f) {
                drawRoundRect(
                    color = if (step == 3 && kind == 0) accentColor else color,
                    topLeft = Offset(x, 0f),
                    size = Size(drawW, unit),
                    cornerRadius = radius,
                )
            }
            x += drawW + gap
            step++
        }
    }
}

/**
 * Diffused single-point rose-magenta specimen glow beacon inspired by Micrographics frame 1 (0.16s).
 */
@Composable
internal fun SpecimenBeacon(
    modifier: Modifier = Modifier,
    color: Color = Theme.current.signal,
    diameter: Dp = 16.dp,
) {
    Canvas(modifier.size(diameter).clearAndSetSemantics {}) {
        if (size.width <= 0f || size.height <= 0f) return@Canvas
        val c = Offset(size.width * 0.5f, size.height * 0.5f)
        val r = (min(size.width, size.height) * 0.5f).coerceAtLeast(1f)
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(color.copy(alpha = 0.92f), color.copy(alpha = 0.35f), Color.Transparent),
                center = c,
                radius = r,
            ),
            radius = r,
            center = c,
        )
    }
}

/**
 * Pixelated emerald checkmark badge inspired by Dither Waves frames 3 & 4 (1.62s / 2.35s).
 */
@Composable
internal fun PixelCheckBadge(
    checked: Boolean,
    modifier: Modifier = Modifier,
    activeColor: Color = Theme.current.good,
    idleColor: Color = Theme.current.border,
    sizeDp: Dp = 20.dp,
) {
    val p = Theme.current
    Canvas(modifier.size(sizeDp)) {
        if (size.width <= 0f || size.height <= 0f) return@Canvas
        val grid = 7
        val cell = min(size.width, size.height) / grid
        val bg = if (checked) activeColor else p.soft
        val fg = if (checked) (if (p.isDark) Color(0xFF0A0B0E) else Color.White) else idleColor
        val checkPixels = setOf(
            Pair(1, 3), Pair(2, 4), Pair(3, 5), Pair(4, 4), Pair(5, 3), Pair(5, 2),
        )
        for (r in 0 until grid) {
            for (c in 0 until grid) {
                val corner = (r == 0 || r == grid - 1) && (c == 0 || c == grid - 1)
                if (corner) continue
                val isMark = checked && Pair(c, r) in checkPixels
                val isBorder = !checked && (r == 0 || r == grid - 1 || c == 0 || c == grid - 1)
                val fill = when {
                    isMark -> fg
                    checked -> bg
                    isBorder -> idleColor
                    else -> bg
                }
                drawRect(
                    color = fill,
                    topLeft = Offset(c * cell + 0.4f, r * cell + 0.4f),
                    size = Size((cell - 0.8f).coerceAtLeast(1f), (cell - 0.8f).coerceAtLeast(1f)),
                )
            }
        }
    }
}

/**
 * Data-driven circular dot-matrix density heatmap inspired by Micrographics frame 3 (1.10s "This week").
 * levels[row][col] should be in 0f..1f computed strictly from real app data.
 */
@Composable
internal fun DotMatrixGrid(
    rows: Int,
    cols: Int,
    levels: List<List<Float>>,
    rowLabels: List<String>,
    colLabels: List<String>,
    modifier: Modifier = Modifier,
    highlightRow: Int = -1,
    activeColor: Color = Theme.current.text,
    mutedColor: Color = Theme.current.border,
    accentColor: Color = Theme.current.signal,
) {
    val p = Theme.current
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        if (colLabels.isNotEmpty()) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Spacer(Modifier.width(22.dp))
                colLabels.forEach { label ->
                    Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                        MonoLabel(label, size = 10, color = p.secondary)
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(
                Modifier.width(22.dp),
                horizontalAlignment = Alignment.Start,
            ) {
                for (r in 0 until rows) {
                    val isToday = r == highlightRow
                    Box(Modifier.height(17.dp), contentAlignment = Alignment.CenterStart) {
                        MonoLabel(
                            text = rowLabels.getOrElse(r) { "" },
                            size = 10,
                            color = if (isToday) accentColor else p.secondary,
                            weight = if (isToday) FontWeight.Bold else FontWeight.Medium,
                        )
                    }
                }
            }
            Canvas(Modifier.weight(1f).height((rows * 17).dp)) {
                if (size.width <= 0f || size.height <= 0f || rows <= 0 || cols <= 0) return@Canvas
                val cellW = size.width / cols
                val cellH = size.height / rows
                val maxR = (min(cellW, cellH) * 0.34f).coerceIn(2.2.dp.toPx(), 5.5.dp.toPx())
                for (r in 0 until rows) {
                    val rowData = levels.getOrNull(r)
                    for (c in 0 until cols) {
                        val v = (rowData?.getOrNull(c) ?: 0f).coerceIn(0f, 1f)
                        val cx = (c + 0.5f) * cellW
                        val cy = (r + 0.5f) * cellH
                        val dotColor = when {
                            v <= 0.02f -> mutedColor.copy(alpha = if (p.isDark) 0.45f else 0.55f)
                            r == highlightRow && v >= 0.72f -> accentColor
                            else -> activeColor.copy(alpha = (0.28f + v * 0.72f).coerceIn(0.28f, 1f))
                        }
                        val rad = if (v <= 0.02f) maxR * 0.62f else maxR * (0.72f + 0.28f * v)
                        drawCircle(color = dotColor, radius = rad, center = Offset(cx, cy))
                    }
                }
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(top = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            MonoLabel("低", size = 10, color = p.secondary)
            listOf(0.15f, 0.38f, 0.62f, 0.85f, 1.0f).forEachIndexed { idx, alpha ->
                Box(
                    Modifier
                        .size(if (idx == 4) 6.dp else 5.dp)
                        .clip(CircleShape)
                        .background(if (idx == 4) accentColor else activeColor.copy(alpha = alpha))
                )
            }
            MonoLabel("高", size = 10, color = p.secondary)
        }
    }
}

/**
 * Segmented pixel-dot meter for scores, ratios, and download progress.
 */
@Composable
internal fun DotMatrixMeter(
    ratio: Float,
    modifier: Modifier = Modifier,
    segments: Int = 12,
    activeColor: Color = Theme.current.accent,
    mutedColor: Color = Theme.current.border,
    dotHeight: Dp = 6.dp,
) {
    val clamped = ratio.coerceIn(0f, 1f)
    Canvas(modifier.fillMaxWidth().height(dotHeight)) {
        if (size.width <= 0f || size.height <= 0f || segments <= 0) return@Canvas
        val slot = size.width / segments
        val rad = min(slot * 0.32f, size.height * 0.46f).coerceAtLeast(1.5f)
        val litCount = (clamped * segments + 0.001f).toInt().coerceIn(0, segments)
        for (i in 0 until segments) {
            val cx = (i + 0.5f) * slot
            val cy = size.height * 0.5f
            val isLit = i < litCount
            drawCircle(
                color = if (isLit) activeColor else mutedColor.copy(alpha = 0.45f),
                radius = if (isLit) rad else rad * 0.72f,
                center = Offset(cx, cy),
            )
        }
    }
}
