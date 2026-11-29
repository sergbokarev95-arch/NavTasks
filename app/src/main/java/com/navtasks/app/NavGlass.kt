package com.navtasks.app

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.graphics.graphicsLayer
import android.view.HapticFeedbackConstants
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.border
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.hazeEffect
import kotlin.math.abs
import kotlinx.coroutines.delay

/** Local, lightweight light fields make the translucent layers visibly react to their own backdrop. */
@Composable
fun NavGlassBackdrop(p: NavPalette) {
    Canvas(Modifier.fillMaxSize()) {
        // OLED night mode: the backdrop is EXACTLY black everywhere outside
        // panels. No gradients, glows, or blended blue pixels.
        if (p.dark) {
            drawRect(Color.Black)
            return@Canvas
        }
        // Flat neutral backdrop matches the user's Notes reference pixel #F4F5F7.
        // Do not tint the captured content with unrelated cyan/mint glows.
        // Dock optics, materials, animation, and its active blue are unchanged.
        drawRect(p.background)
    }
}

/**
 * Static glass cards stay lightweight. Only three floating bottom controls use
 * shared real Haze backdrop blur, with the scrolling content as the source.
 * We never sample other apps or device wallpaper.
 */
enum class GlassRole { PANEL, TASK, NESTED_TASK, NAVIGATION, SELECTED, CONTROL }

fun Modifier.navGlass(
    p: NavPalette,
    radius: Dp = 20.dp,
    role: GlassRole = GlassRole.PANEL,
    elevation: Dp = 0.dp, // Kept for existing call sites; material draws NO shadow.
): Modifier {
    val shape = RoundedCornerShape(radius)
    // Non-floating panels have no dynamic content behind them; a half-
    // transparent fill only flattens the source image sampled by Liquid Glass.
    // Keep the original NAVIGATION material untouched. SELECTED belongs to
    // regular UI controls (not the independent Liquid Glass dock renderer).
    navSolidCardTokens(p, role)?.let { solid ->
        return this
            .clip(shape)
            .background(
                Brush.horizontalGradient(listOf(solid.left, solid.right)),
                shape
            )
            .border(
                1.dp,
                Brush.verticalGradient(
                    listOf(solid.borderTop, solid.borderMid, solid.borderBottom)
                ),
                shape
            )
    }
    val fill = when (role) {
        GlassRole.PANEL -> if (p.dark) Color(0x851F3143) else Color(0x85FFFFFF)
        GlassRole.TASK -> if (p.dark) Color(0x781C2D40) else Color(0x79FFFFFF)
        GlassRole.NESTED_TASK -> if (p.dark) Color(0x80234259) else Color(0x7BDDECF7)
        GlassRole.NAVIGATION -> if (p.dark) Color(0x7918202A) else Color(0x7AFFFFFF)
        GlassRole.SELECTED -> p.selectionFill
        GlassRole.CONTROL -> if (p.dark) Color(0x792C3D50) else Color(0x80FFFFFF)
    }
    // The edge, not a white/blue blanket on the surface, communicates the glass.
    // Day dock's top border was almost white on white, while the bottom
    // remained grey. Use a single perceptually uniform neutral border.
    val dockDayEdge = Color(0xFF9DA9B5).copy(alpha = 0.48f)
    val edge = when {
        p.dark -> Color.White.copy(alpha = 0.34f)
        role == GlassRole.NAVIGATION -> dockDayEdge
        else -> Color(0xFF83AAC2).copy(alpha = 0.44f)
    }
    val topGlint = when {
        p.dark -> Color.White.copy(alpha = 0.32f)
        role == GlassRole.NAVIGATION -> dockDayEdge
        else -> Color.White.copy(alpha = 0.79f)
    }
    val bottomEdge = when {
        p.dark -> Color(0xFF54778D).copy(alpha = 0.35f)
        role == GlassRole.NAVIGATION -> dockDayEdge
        else -> Color(0xFF92B0C2).copy(alpha = 0.31f)
    }
    return this
        .clip(shape)
        .background(fill, shape)
        .border(1.dp, Brush.verticalGradient(listOf(topGlint, edge, bottomEdge)), shape)
}

/**
 * True frosted-glass backdrop for the bottom navigation and its two floating
 * sibling buttons. The lower page is already registered with hazeSource(state).
 * Keep a single source and reuse it here to avoid extra offscreen captures.
 * The blur is drawn underneath crisp icons/labels and clipped to the lens.
 */
fun Modifier.navFrostedOverlay(
    p: NavPalette,
    hazeState: HazeState,
    radius: Dp,
    role: GlassRole,
): Modifier {
    val shape = RoundedCornerShape(radius)
    return this
        .clip(shape)
        .hazeEffect(
            state = hazeState,
            style = HazeStyle(
                // Dock glass is neutral in Day mode; the previous icy blue
                // source tint was showing through the selected capsule.
                backgroundColor = if (p.dark) Color(0x68172739)
                    else if (role == GlassRole.NAVIGATION) Color(0x88F3F3F3)
                    else Color(0x74F2F3F7),
                blurRadius = 34.dp,
                tints = listOf(
                    HazeTint(if (p.dark) Color(0x24141E2B) else Color(0x16FFFFFF))
                ),
                noiseFactor = 0.025f,
            ),
        )
        .navGlass(p, radius = radius, role = role, elevation = 0.dp)
}

/**
 * Small spring response for ordinary glass controls.
 * Explicit interaction sources keep their existing animation; the moving
 * Liquid Glass dock does NOT use this modifier.
 */
internal object NavPressFeedbackTokens {
    const val cardScale = 1.04f
    const val floatingActionScale = 1.075f
    const val minClickPulseMs = 125L
    const val pressRiseMs = 55
    const val pressReleaseMs = 165
}

@Composable
fun Modifier.glassClickable(onClick: () -> Unit): Modifier =
    glassClickable(
        interactionSource = null,
        pressScale = NavPressFeedbackTokens.cardScale,
        onClick = onClick,
    )

@Composable
fun Modifier.glassClickable(pressScale: Float, onClick: () -> Unit): Modifier =
    glassClickable(interactionSource = null, pressScale = pressScale, onClick = onClick)

@Composable
fun Modifier.glassClickable(
    interactionSource: MutableInteractionSource?,
    pressScale: Float = 1f,
    onClick: () -> Unit,
): Modifier {
    val view = LocalView.current
    val source = interactionSource ?: remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    var tapSerial by remember { mutableIntStateOf(0) }
    var clickPulse by remember { mutableStateOf(false) }
    // A quick tap needs a visible minimum pulse, not only a held-press frame.
    // Business actions remain immediate; the selected dock never uses this.
    LaunchedEffect(tapSerial) {
        if (tapSerial > 0 && pressScale > 1f) {
            clickPulse = true
            delay(NavPressFeedbackTokens.minClickPulseMs)
            clickPulse = false
        }
    }
    val enlarged = (pressed || clickPulse) && pressScale > 1f
    val scale by animateFloatAsState(
        targetValue = if (enlarged) pressScale else 1f,
        animationSpec = tween(
            durationMillis = if (enlarged) NavPressFeedbackTokens.pressRiseMs
                else NavPressFeedbackTokens.pressReleaseMs,
        ),
        label = "glassButtonPressed",
    )
    // Put the animated layer OUTSIDE the existing material modifiers.
    // Previous this.graphicsLayer() only scaled glyph/text drawn AFTER
    // navGlass/drawBackdrop; now glass, rim, shadow and contents press together.
    return Modifier.graphicsLayer {
        scaleX = scale
        scaleY = scale
    }.then(this).clickable(interactionSource = source, indication = null) {
        tapSerial++
        view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
        onClick()
    }
}

/** A single sliding glass lens. No drop shadow, glow or second moving surface. */
fun Modifier.navGlassSelection(p: NavPalette, radius: Dp = 23.dp): Modifier {
    val shape = RoundedCornerShape(radius)
    val fill = if (p.dark) Color(0x2C7193A8) else Color(0x14FFFFFF)
    return this
        .clip(shape)
        .background(fill, shape)
        .border(
            1.dp,
            Brush.verticalGradient(
                listOf(
                    Color.White.copy(alpha = if (p.dark) 0.57f else 0.92f),
                    Color(0xFFB7D2E1).copy(alpha = if (p.dark) 0.23f else 0.45f),
                    Color(0xFF78A9C5).copy(alpha = if (p.dark) 0.48f else 0.38f),
                ),
            ), shape,
        )
}

@Composable
fun NavGlassBottomBar(
    p: NavPalette,
    selected: Int,
    lang: UiLanguage,
    modifier: Modifier = Modifier,
    hazeState: HazeState,
    onSelect: (Int) -> Unit,
) {
    Box(
        modifier.fillMaxWidth().navigationBarsPadding()
            .padding(start = 15.dp, end = 15.dp, top = 3.dp, bottom = 5.dp),
    ) {
        BoxWithConstraints(
            Modifier.fillMaxWidth().height(56.dp)
                .navFrostedOverlay(p, hazeState, radius = 30.dp, role = GlassRole.NAVIGATION)
                // HONOR screenshot: selected lens height ≈89% of dock height,
                // not the old 79% produced by 4dp padding + 2dp inset.
                .padding(horizontal = 1.dp, vertical = 2.dp),
        ) {
            // Retarget the live spring, retaining position and velocity on rapid taps.
            // Draw one lens directly so no stale composited selection is left behind.
            val target = selected.coerceIn(0, 3).toFloat()
            val slide by animateFloatAsState(
                targetValue = target,
                animationSpec = spring(dampingRatio = 1f, stiffness = 550f,
                    visibilityThreshold = 0.001f),
                label = "navSingleGlassLens",
            )
            val moving = abs(slide - target) > 0.015f
            // Material follows actual travel rather than a timer. Both effects
            // retarget from their current values instead of flashing back to zero.
            val matte by animateFloatAsState(
                targetValue = if (moving) 0f else 1f,
                animationSpec = spring(dampingRatio = 1f, stiffness = 700f),
                label = "navLensMatte",
            )
            val liquidStretch by animateFloatAsState(
                targetValue = if (moving) 1f else 0f,
                animationSpec = spring(dampingRatio = 1f, stiffness = 600f),
                label = "navLensStretch",
            )
            Canvas(Modifier.matchParentSize()) {
                val cell = size.width / 4f
                val inset = 1.dp.toPx()
                val stretch = liquidStretch.coerceIn(0f, 1f) *
                    minOf(10.dp.toPx(), cell * 0.13f)

                // Always use a true round rectangle. The previous hand-drawn
                // cubic path distorted the top/bottom edges and lost the pill
                // silhouette during movement, especially in Day mode.
                val pillHeight = size.height - inset * 2f
                val pillTop = (size.height - pillHeight) / 2f
                // Symmetric clearance, including when the first/last tab is
                // selected: 1dp parent horizontal padding + 2dp inset = 3dp,
                // matching 2dp parent vertical padding + 1dp inset = 3dp.
                // The selection must be narrower than a tab cell to remain
                // centered at both rounded ends without touching the dock.
                val horizontalInset = 2.dp.toPx()
                val pillWidth = cell - 2f * horizontalInset + stretch
                val nominalCenter = cell * (slide + 0.5f)
                val pillLeft = (nominalCenter - pillWidth / 2f)
                    .coerceIn(
                        horizontalInset,
                        (size.width - horizontalInset - pillWidth)
                            .coerceAtLeast(horizontalInset),
                    )
                val pillTopLeft = Offset(pillLeft, pillTop)
                val pillSize = Size(pillWidth, pillHeight)
                val pillRadius = CornerRadius(pillHeight / 2f, pillHeight / 2f)

                // During travel the single lens is unmistakably GLASS:
                // cool translucent material, stronger specular edges, and a
                // thin internal highlight. Only AFTER travel does it fade to
                // a symmetrical matte-grey resting selection.
                val settled = matte.coerceIn(0f, 1f)
                // Night moving/resting capsule now uses neutral grayscale. Day stays unchanged,
                // not blue; same translucent lens animation and draw geometry.
                // Identical top/bottom shades eliminate the weighted lower rim.
                val moveTop = if (p.dark) Color(0xA357575A) else Color(0xC4FAFAFB)
                val moveMid = if (p.dark) Color(0x84505053) else Color(0xA9E2E3E5)
                val moveBottom = if (p.dark) Color(0xA3434346) else Color(0xC4FAFAFB)
                val restingFill = if (p.dark) Color(0xE83A3A3C) else Color(0xB2D7D8DA)
                drawRoundRect(
                    brush = Brush.verticalGradient(
                        listOf(
                            lerp(moveTop, restingFill, settled),
                            lerp(moveMid, restingFill, settled),
                            lerp(moveBottom, restingFill, settled),
                        ),
                    ),
                    topLeft = pillTopLeft,
                    size = pillSize,
                    cornerRadius = pillRadius,
                )

                val movingEdgeTop = if (p.dark) Color(0xC7E0E0E2)
                    else Color(0xEFFFFFFF)
                val movingEdgeMid = if (p.dark) Color(0x89959599)
                    else Color(0xAC818A94)
                val restingEdge = if (p.dark) Color(0x5477777A)
                    else Color(0x8AA8ACB1)
                drawRoundRect(
                    brush = Brush.verticalGradient(
                        listOf(
                            lerp(movingEdgeTop, restingEdge, settled),
                            lerp(movingEdgeMid, restingEdge, settled),
                            lerp(movingEdgeTop, restingEdge, settled),
                        ),
                    ),
                    topLeft = pillTopLeft,
                    size = pillSize,
                    cornerRadius = pillRadius,
                    style = Stroke(width = (1.2f - settled * 0.2f).dp.toPx()),
                )

                // This is a highlight ON the moving capsule, not an isolated
                // circle or droplet over the icon.
                if (settled < 0.99f) {
                    val inner = 2.dp.toPx()
                    val innerHeight = pillHeight - inner * 2f
                    val innerWidth = pillWidth - inner * 2f
                    drawRoundRect(
                        brush = Brush.verticalGradient(
                            listOf(
                                Color.White.copy(alpha = (1f - settled) *
                                    (if (p.dark) 0.34f else 0.44f)),
                                Color.Transparent,
                                Color.White.copy(alpha = (1f - settled) *
                                    (if (p.dark) 0.15f else 0.44f)),
                            ),
                        ),
                        topLeft = Offset(pillLeft + inner, pillTop + inner),
                        size = Size(innerWidth, innerHeight),
                        cornerRadius = CornerRadius(innerHeight / 2f, innerHeight / 2f),
                        style = Stroke(width = 0.65.dp.toPx()),
                    )
                }
            }
            Row(Modifier.fillMaxSize().selectableGroup(), verticalAlignment = Alignment.CenterVertically) {
                val names = listOf(
                    localized("Сегодня", "Today", lang),
                    localized("Работы", "Work", lang),
                    "Handover",
                    localized("Справочник", "Reference", lang),
                )
                repeat(4) { index ->
                    val active = selected == index
                    val interaction = remember { MutableInteractionSource() }
                    val pressed by interaction.collectIsPressedAsState()
                    val pressScale by animateFloatAsState(
                        targetValue = if (pressed) 0.94f else 1f,
                        animationSpec = spring(dampingRatio = 1f, stiffness = 1600f),
                        label = "navTabPress",
                    )
                    val view = LocalView.current
                    // Keep older-Android Haze fallback in the same dock-only
                    // coral color scheme; do not change the refractive material.
                    val activeInk = NavLiquidDockTabs.activeInk(p.dark)
                    Column(
                        Modifier.weight(1f).fillMaxHeight()
                            .clip(RoundedCornerShape(21.dp))
                            .selectable(
                                selected = active,
                                role = Role.Tab,
                                interactionSource = interaction,
                                indication = null,
                            ) {
                                // Dispatch even when selected; parent handles root reset.
                                view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                                onSelect(index)
                            },
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        NavDockFilledGlyph(
                            kind = when (index) {
                                0 -> "today"
                                1 -> "work"
                                2 -> "handover"
                                else -> "reference"
                            },
                            color = if (active) activeInk else p.text.copy(alpha = 0.89f),
                            modifier = Modifier.size(24.dp).graphicsLayer {
                                scaleX = pressScale
                                scaleY = pressScale
                            },
                        )
                        Spacer(Modifier.height(1.dp))
                        Text(names[index], color = if (active) activeInk else p.muted, fontSize = 10.sp,
                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium)
                    }
                }
            }
        }
    }
}

@Composable
fun NavGlassCircleButton(p: NavPalette, kind: String, onClick: () -> Unit) {
    Box(
        Modifier.size(44.dp).navGlass(p, radius = 22.dp, role = GlassRole.CONTROL)
            .glassClickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        NavGlassGlyph(kind, NavLiquidGlassActionTokens.glyphInk(kind, p.dark, p.text), Modifier.size(25.dp))
    }
}

/** Finger-friendly create button, anchored just above the navigation capsule. */
@Composable
fun NavGlassAddButton(p: NavPalette, hazeState: HazeState, onClick: () -> Unit) {
    Box(
        Modifier.size(54.dp)
            .navFrostedOverlay(p, hazeState, radius = 27.dp, role = GlassRole.CONTROL)
            .glassClickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        NavGlassGlyph("plus", NavLiquidGlassActionTokens.glyphInk("plus", p.dark, p.blue), Modifier.size(28.dp))
    }
}

/** Full-glass calendar shortcut displayed above the dock on Today only. */
@Composable
fun NavGlassCalendarButton(p: NavPalette, hazeState: HazeState, onClick: () -> Unit) {
    Box(
        Modifier.size(54.dp)
            .navFrostedOverlay(p, hazeState, radius = 27.dp, role = GlassRole.CONTROL)
            .glassClickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        NavGlassGlyph("calendar", NavLiquidGlassActionTokens.glyphInk("calendar", p.dark, p.blue), Modifier.size(26.dp))
    }
}

/** Consistent, accessible 44dp target for small actions. */
@Composable
fun NavGlassIconAction(
    kind: String,
    color: Color,
    description: String,
    onClick: () -> Unit,
) {
    Box(
        Modifier.size(44.dp)
            .semantics { contentDescription = description }
            .clip(CircleShape)
            .glassClickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        NavGlassGlyph(kind, color, Modifier.size(22.dp))
    }
}

/** Lightweight vector navigation pictograms, no emoji and no extended icon package. */
@Composable
fun NavGlassGlyph(kind: String, color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val s = size.minDimension / 30f
        fun pt(x: Float, y: Float) = Offset(x * s, y * s)
        val width = 2.15f * s
        when (kind) {
            "paperclip" -> {
                // Lightweight attachment symbol matching the existing 30-unit icons.
                val clip = Path().apply {
                    moveTo(11f*s, 13f*s)
                    lineTo(11f*s, 21f*s)
                    cubicTo(11f*s, 27f*s, 21f*s, 27f*s, 21f*s, 21f*s)
                    lineTo(21f*s, 9f*s)
                    cubicTo(21f*s, 2f*s, 8f*s, 2f*s, 8f*s, 10f*s)
                    lineTo(8f*s, 21f*s)
                    cubicTo(8f*s, 31f*s, 24f*s, 31f*s, 24f*s, 21f*s)
                }
                drawPath(clip, color, style = Stroke(width = width,
                    cap = StrokeCap.Round, join = StrokeJoin.Round))
            }
            "today" -> {
                drawCircle(color, radius = 11f * s, center = pt(15f,15f), style = Stroke(width))
                val check = Path().apply {
                    moveTo(8.8f*s, 15f*s)
                    lineTo(13.1f*s, 19f*s)
                    lineTo(21.5f*s, 10.7f*s)
                }
                drawPath(check, color, style = Stroke(width = 2.6f*s, cap = StrokeCap.Round, join = StrokeJoin.Round))
            }
            "calendar" -> {
                drawRoundRect(color, topLeft = pt(4f,6f), size = Size(22f*s,20f*s),
                    cornerRadius = CornerRadius(3.2f*s), style = Stroke(width))
                drawLine(color, pt(4f,12f), pt(26f,12f), width)
                drawLine(color, pt(10f,4f), pt(10f,9f), width, cap = StrokeCap.Round)
                drawLine(color, pt(20f,4f), pt(20f,9f), width, cap = StrokeCap.Round)
                for (x in listOf(10f,15f,20f)) for (y in listOf(17f,22f)) {
                    drawCircle(color, radius = 1.1f*s, center = pt(x,y))
                }
            }
            "work" -> {
                // A work case, distinct from the Tasks checklist glyph.
                drawRoundRect(color, topLeft = pt(3.5f,10f),
                    size = Size(23f*s,16f*s),
                    cornerRadius = CornerRadius(3f*s),
                    style = Stroke(width))
                drawRoundRect(color, topLeft = pt(11f,5f),
                    size = Size(8f*s,5f*s),
                    cornerRadius = CornerRadius(2f*s),
                    style = Stroke(width))
                drawLine(color, pt(3.5f,17f), pt(26.5f,17f), width,
                    cap = StrokeCap.Round)
                drawLine(color, pt(14f,17f), pt(16f,17f), 3f*s,
                    cap = StrokeCap.Round)
            }
            "handover" -> {
                // Distinct handover notebook icon, not the same glyph as Tasks.
                drawRoundRect(color, topLeft = pt(5f,4f), size = Size(20f*s,23f*s),
                    cornerRadius = CornerRadius(3.1f*s), style = Stroke(width))
                drawLine(color, pt(9f,10f), pt(15f,10f), width, cap = StrokeCap.Round)
                drawLine(color, pt(9f,15f), pt(16f,15f), width, cap = StrokeCap.Round)
                drawLine(color, pt(9f,20f), pt(15f,20f), width, cap = StrokeCap.Round)
                drawLine(color, pt(18f,18f), pt(23f,18f), width, cap = StrokeCap.Round)
                drawLine(color, pt(20.5f,15.5f), pt(23f,18f), width, cap = StrokeCap.Round)
                drawLine(color, pt(20.5f,20.5f), pt(23f,18f), width, cap = StrokeCap.Round)
            }
            "equipment-folder" -> {
                val folderOutline = Path().apply {
                    moveTo(3f*s, 9f*s)
                    lineTo(3f*s, 6f*s)
                    lineTo(12f*s, 6f*s)
                    lineTo(15f*s, 9f*s)
                    lineTo(27f*s, 9f*s)
                    lineTo(27f*s, 24f*s)
                    lineTo(3f*s, 24f*s)
                    close()
                }
                drawPath(folderOutline, color, style = Stroke(width, cap = StrokeCap.Round, join = StrokeJoin.Round))
            }
            "certificate" -> {
                drawRoundRect(color, topLeft = pt(5f, 3.5f), size = Size(20f*s, 23f*s),
                    cornerRadius = CornerRadius(3f*s), style = Stroke(width))
                drawLine(color, pt(10f, 9f), pt(20f, 9f), width, cap = StrokeCap.Round)
                drawLine(color, pt(10f, 14f), pt(20f, 14f), width, cap = StrokeCap.Round)
                drawCircle(color, radius = 3.5f*s, center = pt(15f, 21f), style = Stroke(width))
            }
            "reference" -> {
                // Thin open-book outline, drawn with the same stroke as the dock.
                // No filled emoji or extra dependency; centered at 24dp.
                val leftPage = Path().apply {
                    moveTo(15f*s, 9f*s)
                    lineTo(10f*s, 6f*s)
                    lineTo(4f*s, 7f*s)
                    lineTo(4f*s, 23f*s)
                    lineTo(10f*s, 22f*s)
                    lineTo(15f*s, 25f*s)
                }
                val rightPage = Path().apply {
                    moveTo(15f*s, 9f*s)
                    lineTo(20f*s, 6f*s)
                    lineTo(26f*s, 7f*s)
                    lineTo(26f*s, 23f*s)
                    lineTo(20f*s, 22f*s)
                    lineTo(15f*s, 25f*s)
                }
                drawPath(leftPage, color, style = Stroke(width, cap = StrokeCap.Round, join = StrokeJoin.Round))
                drawPath(rightPage, color, style = Stroke(width, cap = StrokeCap.Round, join = StrokeJoin.Round))
                drawLine(color, pt(15f,9f), pt(15f,25f), width, cap = StrokeCap.Round)
            }
            "work-order" -> {
                // AMOS work order: a clipped document, not a task checklist.
                drawRoundRect(color, topLeft = pt(6f, 5.5f),
                    size = Size(18f*s, 21.5f*s),
                    cornerRadius = CornerRadius(2.5f*s), style = Stroke(width))
                drawRoundRect(color, topLeft = pt(11f, 3.5f),
                    size = Size(8f*s, 4.5f*s),
                    cornerRadius = CornerRadius(1.6f*s), style = Stroke(width))
                drawLine(color, pt(10f, 13f), pt(20f, 13f), width,
                    cap = StrokeCap.Round)
                drawLine(color, pt(10f, 17f), pt(18f, 17f), width,
                    cap = StrokeCap.Round)
                val mark = Path().apply {
                    moveTo(10f*s, 22f*s)
                    lineTo(12.5f*s, 24f*s)
                    lineTo(19f*s, 19.5f*s)
                }
                drawPath(mark, color, style = Stroke(
                    width = 2.3f*s, cap = StrokeCap.Round, join = StrokeJoin.Round))
            }
            "tasks" -> {
                for ((i, y) in listOf(7f,15f,23f).withIndex()) {
                    drawCircle(color, radius = 2.2f*s, center = pt(6.5f,y), style = Stroke(width))
                    drawLine(color, pt(13f,y), pt(if (i == 2) 23f else 26f,y), width,
                        cap = StrokeCap.Round)
                }
            }
            "more" -> {
                for (x in listOf(7f, 15f, 23f)) {
                    drawCircle(color, radius = 1.9f * s, center = pt(x, 15f))
                }
            }
            "check" -> {
                val path = Path().apply {
                    moveTo(6f * s, 15.5f * s)
                    lineTo(12.5f * s, 22f * s)
                    lineTo(24f * s, 8.5f * s)
                }
                drawPath(path, color,
                    style = Stroke(width = 2.8f * s,
                        cap = StrokeCap.Round, join = StrokeJoin.Round))
            }
            "edit" -> {
                // Small neutral pencil, matching the dock's stroke-based icons.
                val pencil = Path().apply {
                    moveTo(6.5f * s, 24f * s)
                    lineTo(8.5f * s, 17.2f * s)
                    lineTo(20.8f * s, 4.9f * s)
                    lineTo(25.1f * s, 9.2f * s)
                    lineTo(12.8f * s, 21.5f * s)
                    close()
                }
                drawPath(pencil, color, style = Stroke(
                    width = width, cap = StrokeCap.Round, join = StrokeJoin.Round,
                ))
                drawLine(color, pt(17.3f, 8.5f), pt(21.5f, 12.7f),
                    width, cap = StrokeCap.Round)
                drawLine(color, pt(6.5f, 24f), pt(13f, 24f),
                    width, cap = StrokeCap.Round)
            }
            "back" -> {
                val path = Path().apply {
                    moveTo(19f*s,5f*s)
                    lineTo(9f*s,15f*s)
                    lineTo(19f*s,25f*s)
                }
                drawPath(path,color, style=Stroke(width=3.1f*s,cap=StrokeCap.Round,join=StrokeJoin.Round))
            }
            "chevron-down", "chevron-right", "chevron-left" -> {
                val path = Path().apply {
                    if (kind == "chevron-down") {
                        moveTo(7f*s, 12f*s)
                        lineTo(15f*s, 19f*s)
                        lineTo(23f*s, 12f*s)
                    } else if (kind == "chevron-right") {
                        moveTo(11f*s, 6f*s)
                        lineTo(19f*s, 15f*s)
                        lineTo(11f*s, 24f*s)
                    } else {
                        moveTo(19f*s, 6f*s)
                        lineTo(11f*s, 15f*s)
                        lineTo(19f*s, 24f*s)
                    }
                }
                drawPath(path, color, style = Stroke(width = 2.5f*s,
                    cap = StrokeCap.Round, join = StrokeJoin.Round))
            }
            "search" -> {
                drawCircle(color, radius = 7.5f*s, center = pt(13f, 13f),
                    style = Stroke(width = width, cap = StrokeCap.Round))
                drawLine(color, pt(18.7f, 18.7f), pt(26f, 26f), width * 1.15f,
                    cap = StrokeCap.Round)
            }
            "x" -> {
                drawLine(color, pt(9f, 9f), pt(21f, 21f), width, cap = StrokeCap.Round)
                drawLine(color, pt(21f, 9f), pt(9f, 21f), width, cap = StrokeCap.Round)
            }
            "plus" -> {
                drawLine(color, pt(15f, 6f), pt(15f, 24f), width * 1.2f, cap = StrokeCap.Round)
                drawLine(color, pt(6f, 15f), pt(24f, 15f), width * 1.2f, cap = StrokeCap.Round)
            }
            "settings" -> {
                // A real toothed cog with a cut-out center (not the former sunburst).
                val cog = Path().apply {
                    fillType = PathFillType.EvenOdd
                    for (tooth in 0 until 8) {
                        val center = -Math.PI / 2 + tooth * Math.PI / 4
                        val samples = listOf(
                            Pair(-0.39, 9.8f), Pair(-0.25, 12.8f),
                            Pair(0.25, 12.8f), Pair(0.39, 9.8f),
                        )
                        for ((index, sample) in samples.withIndex()) {
                            val angle = center + sample.first
                            val x = (15f + kotlin.math.cos(angle).toFloat() * sample.second) * s
                            val y = (15f + kotlin.math.sin(angle).toFloat() * sample.second) * s
                            if (tooth == 0 && index == 0) moveTo(x, y) else lineTo(x, y)
                        }
                    }
                    close()
                    addOval(Rect(pt(15f - 3.9f, 15f - 3.9f), pt(15f + 3.9f, 15f + 3.9f)))
                }
                drawPath(cog, color)
            }
        }
    }
}

/** Reusable compact glass input: unlike Material OutlinedTextField it does not reserve 56dp. */
@Composable
fun NavGlassInput(
    value: String,
    onValueChange: (String) -> Unit,
    p: NavPalette,
    placeholder: String = "",
    modifier: Modifier = Modifier,
    keyboardOptions: KeyboardOptions = NavTitleKeyboard,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    neutralStyle: Boolean = false,
    highContrastField: Boolean = false,
) {
    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier.height(44.dp)
            .then(if (neutralStyle && highContrastField && !p.dark)
                Modifier.personalNoteCard(p, 12.dp)
                    .border(1.dp, NavTodayVisualTokens.checklistInsetRim(false), RoundedCornerShape(12.dp))
                else if (neutralStyle) Modifier.personalNoteCard(p, 12.dp, nested = true)
                else Modifier.navGlass(p, radius = 12.dp, role = GlassRole.CONTROL, elevation = 0.dp)),
        singleLine = true,
        keyboardOptions = keyboardOptions,
        keyboardActions = keyboardActions,
        textStyle = TextStyle(color = p.text, fontSize = 14.sp),
        cursorBrush = SolidColor(if (neutralStyle) NavTodayVisualTokens.accentInk(p.dark) else p.blue),
        decorationBox = { input ->
            Box(Modifier.fillMaxSize().padding(horizontal = 13.dp), contentAlignment = Alignment.CenterStart) {
                if (value.isBlank() && placeholder.isNotEmpty())
                    Text(placeholder, color = p.muted, fontSize = 13.sp)
                input()
            }
        },
    )
}

/**
 * Touching the result list clears search focus and closes the keyboard.
 * Initial-pass down is observed but never consumed, so clicks and scroll
 * gestures are delivered to the original handlers.
 */
@Composable
fun Modifier.dismissSearchImeOnResultsGesture(searchOpen: Boolean): Modifier {
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    return if (!searchOpen) this else this.pointerInput(searchOpen) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            focus.clearFocus()
            keyboard?.hide()
        }
    }
}

/** Compact search input shared across AMOS, maintenance and Handover. */
@Composable
fun NavGlassSearchField(
    value: String,
    onValueChange: (String) -> Unit,
    p: NavPalette,
    lang: UiLanguage,
    placeholder: String = localized("Поиск", "Search", lang),
    resultCount: Int? = null,
    currentResult: Int = 0,
    onPreviousResult: () -> Unit = {},
    onNextResult: () -> Unit = {},
    neutralStyle: Boolean = false,
    highContrastField: Boolean = false,
) {
    val focusRequester = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    // Newly opened search must be immediately ready for typing, without
    // a second tap. Wait for the BasicTextField's focus target to attach.
    LaunchedEffect(Unit) {
        withFrameNanos { }
        focusRequester.requestFocus()
        keyboard?.show()
    }
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        NavGlassGlyph("search", if (neutralStyle) p.text else p.blue, Modifier.size(20.dp))
        NavGlassInput(
            value = value, onValueChange = { onValueChange(it.take(120)) }, p = p,
            placeholder = placeholder, neutralStyle = neutralStyle,
            highContrastField = highContrastField,
            modifier = Modifier.weight(1f).focusRequester(focusRequester),
        )
        if (resultCount != null) {
            NavSearchMatchControls(
                count = resultCount, current = currentResult, p = p, lang = lang,
                onPrevious = onPreviousResult, onNext = onNextResult,
            )
        }
        if (value.isNotEmpty()) {
            NavGlassIconAction("x", p.muted,
                localized("Очистить поиск", "Clear search", lang)) { onValueChange("") }
        }
    }
}
