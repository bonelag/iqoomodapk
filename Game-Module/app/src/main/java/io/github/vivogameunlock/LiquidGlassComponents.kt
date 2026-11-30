package io.github.vivogameunlock

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.backdrops.emptyBackdrop
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberCombinedBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.effects.vibrancy
import com.kyant.backdrop.highlight.Highlight
import com.kyant.backdrop.shadow.InnerShadow
import com.kyant.backdrop.shadow.Shadow
import com.kyant.shapes.Capsule
import com.kyant.shapes.RoundedRectangle
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme
import kotlin.math.abs
import kotlin.math.roundToInt

/** Live screen backdrop layer for overlays/floating bars (always null inside layerBackdrop children). */
val LocalAppBackdrop = compositionLocalOf<Backdrop?> { null }

/** Explicit app dark-theme state; falls back to system dark theme when null. */
val LocalAppDarkTheme = compositionLocalOf<Boolean?> { null }

data class LiquidNavTab(
    val label: String,
    val icon: ImageVector,
)

/**
 * Apple iOS 26 style floating Liquid Glass bottom navigation bar powered by Kyant0's Backdrop shaders.
 * - Floating G2-continuous Capsule bar refracting live scrolling page content underneath
 * - Crisp resting glass capsule behind the active tab so icons & labels stay razor sharp
 * - Interactive press/tap/drag morphing Liquid Glass droplet on top with optical refraction,
 *   chromatic aberration, specular Fresnel rim, damped spring physics & velocity stretch.
 */
@Composable
fun LiquidGlassBottomBar(
    tabs: List<LiquidNavTab>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    backdrop: Backdrop,
    isDark: Boolean,
    modifier: Modifier = Modifier,
) {
    if (tabs.isEmpty()) return
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current
    val tabCount = tabs.size
    val safeSelected = selectedIndex.coerceIn(0, tabCount - 1)
    val currentSelected by rememberUpdatedState(safeSelected)
    val currentOnSelect by rememberUpdatedState(onSelect)

    val pillPosition = remember { Animatable(safeSelected.toFloat()) }
    var isDragging by remember { mutableStateOf(false) }
    var isPressingBar by remember { mutableStateOf(false) }
    var dragVelocity by remember { mutableFloatStateOf(0f) }
    var lastHapticTab by remember { mutableIntStateOf(safeSelected) }

    LaunchedEffect(safeSelected) {
        if (!isDragging) {
            pillPosition.animateTo(
                targetValue = safeSelected.toFloat(),
                animationSpec = spring(
                    dampingRatio = 0.66f,
                    stiffness = 360f,
                ),
            )
            lastHapticTab = safeSelected
        }
    }

    val motionDelta = abs(pillPosition.value - safeSelected.toFloat())
    val lensTarget = if (isDragging || isPressingBar || motionDelta > 0.02f || pillPosition.isRunning) 1f else 0f
    val activeLensFactor by animateFloatAsState(
        targetValue = lensTarget,
        animationSpec = spring(dampingRatio = 0.72f, stiffness = 420f),
        label = "liquidLensFactor",
    )
    val barPressScale by animateFloatAsState(
        targetValue = if (isDragging) 1.022f else if (isPressingBar) 1.012f else 1f,
        animationSpec = spring(dampingRatio = 0.64f, stiffness = 420f),
        label = "barPressScale",
    )
    val stretchFactor by animateFloatAsState(
        targetValue = (abs(dragVelocity) / 2600f).coerceIn(0f, 0.14f),
        animationSpec = spring(dampingRatio = 0.7f, stiffness = 500f),
        label = "liquidStretch",
    )

    val surfaceTint = if (isDark) {
        Color(0xFF1A1E28).copy(alpha = 0.56f)
    } else {
        Color(0xFFFCFDFF).copy(alpha = 0.64f)
    }
    val restingPillFill = if (isDark) {
        Color.White.copy(alpha = 0.13f)
    } else {
        Color.Black.copy(alpha = 0.075f)
    }
    val restingPillBorder = if (isDark) {
        Color.White.copy(alpha = 0.16f)
    } else {
        Color.White.copy(alpha = 0.72f)
    }
    val activeAccent = MiuixTheme.colorScheme.primary
    val inactiveColor = if (isDark) Color.White.copy(alpha = 0.72f) else Color(0xFF1D2330).copy(alpha = 0.72f)
    val tabsLayerBackdrop = rememberLayerBackdrop()
    val combinedBackdrop = rememberCombinedBackdrop(backdrop, tabsLayerBackdrop)

    Box(
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 20.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .height(64.dp)
                .graphicsLayer {
                    scaleX = barPressScale
                    scaleY = barPressScale
                }
                .drawBackdrop(
                    backdrop = backdrop,
                    shape = { Capsule() },
                    effects = {
                        vibrancy()
                        blur(11f.dp.toPx())
                        lens(
                            refractionHeight = 16f.dp.toPx(),
                            refractionAmount = 26f.dp.toPx(),
                            depthEffect = true,
                        )
                    },
                    highlight = { Highlight.Default },
                    shadow = {
                        Shadow(
                            radius = 24.dp,
                            offset = DpOffset(0.dp, 8.dp),
                            color = Color.Black.copy(alpha = if (isDark) 0.46f else 0.16f),
                        )
                    },
                    innerShadow = {
                        InnerShadow(
                            radius = 6.dp,
                            offset = DpOffset(0.dp, 1.dp),
                            color = Color.White.copy(alpha = if (isDark) 0.12f else 0.34f),
                        )
                    },
                    onDrawSurface = {
                        drawRect(surfaceTint)
                        drawRect(
                            Brush.verticalGradient(
                                colors = listOf(
                                    Color.White.copy(alpha = if (isDark) 0.09f else 0.24f),
                                    Color.Transparent,
                                ),
                                endY = size.height * 0.48f,
                            ),
                        )
                    },
                )
                .clip(Capsule())
                .padding(4.dp),
        ) {
            val innerWidthPx = with(density) { maxWidth.toPx() }
            val slotWidthPx = if (tabCount > 0) innerWidthPx / tabCount else 1f
            val slotWidthDp = maxWidth / tabCount

            val dragModifier = Modifier
                .pointerInput(tabCount, slotWidthPx) {
                    detectHorizontalDragGestures(
                        onDragStart = { startOffset ->
                            isDragging = true
                            val centeredSlot = (startOffset.x / slotWidthPx - 0.5f)
                                .coerceIn(0f, (tabCount - 1).toFloat())
                            scope.launch { pillPosition.snapTo(centeredSlot) }
                        },
                        onDragEnd = {
                            isDragging = false
                            dragVelocity = 0f
                            val target = pillPosition.value.roundToInt().coerceIn(0, tabCount - 1)
                            if (target != currentSelected) {
                                currentOnSelect(target)
                            }
                            scope.launch {
                                pillPosition.animateTo(
                                    targetValue = target.toFloat(),
                                    animationSpec = spring(
                                        dampingRatio = 0.62f,
                                        stiffness = 380f,
                                    ),
                                )
                            }
                        },
                        onDragCancel = {
                            isDragging = false
                            dragVelocity = 0f
                            scope.launch {
                                pillPosition.animateTo(
                                    targetValue = currentSelected.toFloat(),
                                    animationSpec = spring(
                                        dampingRatio = 0.68f,
                                        stiffness = 380f,
                                    ),
                                )
                            }
                        },
                        onHorizontalDrag = { change, dragAmount ->
                            change.consume()
                            dragVelocity = dragAmount * 60f
                            val next = (pillPosition.value + dragAmount / slotWidthPx)
                                .coerceIn(0f, (tabCount - 1).toFloat())
                            val snapped = next.roundToInt().coerceIn(0, tabCount - 1)
                            if (snapped != lastHapticTab) {
                                lastHapticTab = snapped
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            }
                            scope.launch { pillPosition.snapTo(next) }
                        },
                    )
                }

            // Layer 0 (behind tabs): Crisp Apple resting capsule so active icon & label stay 100% sharp at rest
            val restingAlpha = (1f - activeLensFactor * 0.92f).coerceIn(0f, 1f)
            if (restingAlpha > 0.01f) {
                Box(
                    modifier = Modifier
                        .offset { IntOffset((pillPosition.value * slotWidthPx).roundToInt(), 0) }
                        .width(slotWidthDp)
                        .fillMaxHeight()
                        .graphicsLayer { alpha = restingAlpha }
                        .clip(Capsule())
                        .background(restingPillFill)
                        .border(0.75.dp, restingPillBorder, Capsule()),
                )
            }

            // Layer 1: Tab icons & labels captured into tabsLayerBackdrop so the moving glass droplet refracts them
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .layerBackdrop(tabsLayerBackdrop)
                    .then(dragModifier),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                tabs.forEachIndexed { index, tab ->
                    val distance = abs(pillPosition.value - index.toFloat()).coerceIn(0f, 1f)
                    val isNearActive = distance < 0.5f
                    val itemScale by animateFloatAsState(
                        targetValue = if (isNearActive && !isDragging) 1.05f else 1f,
                        animationSpec = spring(dampingRatio = 0.68f, stiffness = 460f),
                        label = "tabScale",
                    )
                    val tint by animateColorAsState(
                        targetValue = if (isNearActive) activeAccent else inactiveColor,
                        animationSpec = tween(180),
                        label = "tabTint",
                    )
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .clip(Capsule())
                            .pointerInput(index) {
                                awaitEachGesture {
                                    awaitFirstDown(requireUnconsumed = false)
                                    isPressingBar = true
                                    val up = waitForUpOrCancellation()
                                    isPressingBar = false
                                    if (up != null && !isDragging) {
                                        if (index != currentSelected) {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            currentOnSelect(index)
                                        }
                                    }
                                }
                            }
                            .graphicsLayer {
                                scaleX = itemScale
                                scaleY = itemScale
                            },
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Icon(
                            imageVector = tab.icon,
                            contentDescription = tab.label,
                            tint = tint,
                            modifier = Modifier.size(22.dp),
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = tab.label,
                            fontSize = 10.5.sp,
                            fontWeight = if (isNearActive) FontWeight.SemiBold else FontWeight.Medium,
                            color = tint,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            // Layer 2 (top, during tap/press/drag): Morphing Apple iOS 26 refractive Liquid Glass lens droplet
            if (activeLensFactor > 0.01f) {
                val pillScaleX = 1f + activeLensFactor * 0.10f + stretchFactor
                val pillScaleY = 1f + activeLensFactor * 0.10f - stretchFactor * 0.45f
                Box(
                    modifier = Modifier
                        .offset { IntOffset((pillPosition.value * slotWidthPx).roundToInt(), 0) }
                        .width(slotWidthDp)
                        .fillMaxHeight()
                        .graphicsLayer {
                            scaleX = pillScaleX
                            scaleY = pillScaleY
                            alpha = activeLensFactor
                        }
                        .drawBackdrop(
                            backdrop = combinedBackdrop,
                            shape = { Capsule() },
                            effects = {
                                vibrancy()
                                blur((2.5f * activeLensFactor).dp.toPx())
                                lens(
                                    refractionHeight = (12f + 10f * activeLensFactor).dp.toPx(),
                                    refractionAmount = (18f + 18f * activeLensFactor).dp.toPx(),
                                    depthEffect = true,
                                    chromaticAberration = true,
                                )
                            },
                            highlight = {
                                Highlight.Default.copy(alpha = activeLensFactor)
                            },
                            shadow = {
                                Shadow(
                                    radius = (12f * activeLensFactor).dp,
                                    offset = DpOffset(0.dp, (4f * activeLensFactor).dp),
                                    color = Color.Black.copy(alpha = (if (isDark) 0.36f else 0.16f) * activeLensFactor),
                                )
                            },
                            innerShadow = {
                                InnerShadow(
                                    radius = 4.dp,
                                    offset = DpOffset(0.dp, 1.dp),
                                    color = Color.White.copy(alpha = (if (isDark) 0.20f else 0.42f) * activeLensFactor),
                                )
                            },
                            onDrawSurface = {
                                drawRect(
                                    Color.White.copy(
                                        alpha = (if (isDark) 0.06f else 0.14f) * activeLensFactor,
                                    ),
                                )
                            },
                        ),
                )
            }
        }
    }
}

/**
 * Apple iOS 26 style Liquid Glass button with optical refraction, specular Fresnel rim,
 * spring press physics, and finger-tracking light reflection.
 */
@Composable
fun LiquidGlassButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    primary: Boolean = false,
    destructive: Boolean = false,
    enabled: Boolean = true,
    minHeight: Dp = 44.dp,
    cornerRadius: Dp? = null, // null = Apple continuous Capsule()
    contentPadding: PaddingValues = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
    leadingIcon: ImageVector? = null,
    backdrop: Backdrop? = LocalAppBackdrop.current,
) {
    val isDark = LocalAppDarkTheme.current ?: isSystemInDarkTheme()
    val effectiveBackdrop = backdrop ?: remember { emptyBackdrop() }
    val hasRealBackdrop = backdrop != null
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    var touchOffset by remember { mutableStateOf(Offset.Unspecified) }
    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled) 0.95f else 1f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = 520f,
        ),
        label = "liquidBtnScale",
    )
    val glowAlpha by animateFloatAsState(
        targetValue = if (pressed && enabled) 1f else 0f,
        animationSpec = spring(dampingRatio = 0.8f, stiffness = 480f),
        label = "liquidBtnGlow",
    )

    val shape: Shape = remember(cornerRadius) {
        if (cornerRadius == null) Capsule() else RoundedRectangle(cornerRadius)
    }

    val primaryColor = MiuixTheme.colorScheme.primary
    val tintColor = when {
        !enabled -> if (isDark) Color.White.copy(alpha = 0.08f) else Color.Black.copy(alpha = 0.06f)
        destructive -> Color(0xFFE53935).copy(alpha = if (hasRealBackdrop) 0.78f else 0.92f)
        primary -> primaryColor.copy(alpha = if (hasRealBackdrop) 0.78f else 0.94f)
        isDark -> Color(0xFF2B3140).copy(alpha = if (hasRealBackdrop) 0.60f else 0.88f)
        else -> Color(0xFFFFFFFF).copy(alpha = if (hasRealBackdrop) 0.72f else 0.94f)
    }

    val labelColor = when {
        !enabled -> MiuixTheme.colorScheme.onSurfaceVariantSummary.copy(alpha = 0.5f)
        primary || destructive -> Color.White
        isDark -> Color.White.copy(alpha = 0.94f)
        else -> Color(0xFF141820)
    }

    Box(
        modifier = modifier
            .defaultMinSize(minHeight = minHeight)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .drawBackdrop(
                backdrop = effectiveBackdrop,
                shape = { shape },
                effects = {
                    if (hasRealBackdrop) {
                        vibrancy()
                        blur(6f.dp.toPx())
                        lens(
                            refractionHeight = 10f.dp.toPx(),
                            refractionAmount = 16f.dp.toPx(),
                            depthEffect = true,
                        )
                    }
                },
                highlight = {
                    Highlight.Default.copy(
                        alpha = if (primary || destructive) 0.78f else if (isDark) 0.58f else 0.88f,
                    )
                },
                shadow = {
                    Shadow(
                        radius = if (primary || destructive) 12.dp else 8.dp,
                        offset = DpOffset(0.dp, 4.dp),
                        color = if (primary) {
                            primaryColor.copy(alpha = if (isDark) 0.34f else 0.24f)
                        } else if (destructive) {
                            Color(0xFFE53935).copy(alpha = 0.28f)
                        } else {
                            Color.Black.copy(alpha = if (isDark) 0.30f else 0.10f)
                        },
                    )
                },
                innerShadow = {
                    InnerShadow(
                        radius = 4.dp,
                        offset = DpOffset(0.dp, 1.dp),
                        color = Color.White.copy(
                            alpha = if (primary || destructive) 0.28f else if (isDark) 0.12f else 0.38f,
                        ),
                    )
                },
                onDrawSurface = {
                    drawRect(tintColor)
                    drawRect(
                        Brush.verticalGradient(
                            colors = listOf(
                                Color.White.copy(
                                    alpha = if (primary || destructive) 0.22f else if (isDark) 0.11f else 0.34f,
                                ),
                                Color.Transparent,
                            ),
                            startY = 0f,
                            endY = size.height * 0.55f,
                        ),
                    )
                },
                onDrawFront = {
                    if (glowAlpha > 0.01f && size.width > 0f && size.height > 0f) {
                        val center = if (touchOffset != Offset.Unspecified) {
                            touchOffset
                        } else {
                            Offset(size.width * 0.5f, size.height * 0.5f)
                        }
                        drawRect(
                            brush = Brush.radialGradient(
                                colors = listOf(
                                    Color.White.copy(alpha = 0.34f * glowAlpha),
                                    Color.White.copy(alpha = 0.10f * glowAlpha),
                                    Color.Transparent,
                                ),
                                center = center,
                                radius = maxOf(size.width, size.height) * 0.72f,
                            ),
                            blendMode = BlendMode.Plus,
                        )
                    }
                },
            )
            .clip(shape)
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    touchOffset = down.position
                    waitForUpOrCancellation()
                }
            }
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(contentPadding),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (leadingIcon != null) {
                Icon(
                    imageVector = leadingIcon,
                    contentDescription = null,
                    tint = labelColor,
                    modifier = Modifier.size(16.dp),
                )
            }
            Text(
                text = text,
                style = MiuixTheme.textStyles.button,
                fontWeight = if (primary || destructive) FontWeight.SemiBold else FontWeight.Medium,
                color = labelColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * Circular Apple Liquid Glass icon button for TopAppBar & floating/card actions.
 */
@Composable
fun LiquidGlassIconButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tint: Color? = null,
    containerTint: Color? = null,
    size: Dp = 38.dp,
    backdrop: Backdrop? = LocalAppBackdrop.current,
) {
    val isDark = LocalAppDarkTheme.current ?: isSystemInDarkTheme()
    val effectiveBackdrop = backdrop ?: remember { emptyBackdrop() }
    val hasRealBackdrop = backdrop != null
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.89f else 1f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = 540f),
        label = "liquidIconScale",
    )
    val iconColor = tint ?: if (isDark) Color.White.copy(alpha = 0.92f) else Color(0xFF151922)
    val fill = containerTint ?: if (isDark) {
        Color(0xFF262C38).copy(alpha = if (hasRealBackdrop) 0.56f else 0.82f)
    } else {
        Color.White.copy(alpha = if (hasRealBackdrop) 0.68f else 0.88f)
    }

    Box(
        modifier = modifier
            .size(size)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .drawBackdrop(
                backdrop = effectiveBackdrop,
                shape = { Capsule() },
                effects = {
                    if (hasRealBackdrop) {
                        vibrancy()
                        blur(6f.dp.toPx())
                        lens(
                            refractionHeight = 8f.dp.toPx(),
                            refractionAmount = 14f.dp.toPx(),
                            depthEffect = true,
                        )
                    }
                },
                highlight = { Highlight.Default.copy(alpha = if (isDark) 0.58f else 0.85f) },
                shadow = {
                    Shadow(
                        radius = 8.dp,
                        offset = DpOffset(0.dp, 3.dp),
                        color = Color.Black.copy(alpha = if (isDark) 0.30f else 0.10f),
                    )
                },
                innerShadow = {
                    InnerShadow(
                        radius = 3.dp,
                        offset = DpOffset(0.dp, 1.dp),
                        color = Color.White.copy(alpha = if (isDark) 0.12f else 0.36f),
                    )
                },
                onDrawSurface = {
                    drawRect(fill)
                    drawRect(
                        Brush.verticalGradient(
                            colors = listOf(
                                Color.White.copy(alpha = if (isDark) 0.11f else 0.30f),
                                Color.Transparent,
                            ),
                            endY = this.size.height * 0.55f,
                        ),
                    )
                },
            )
            .clip(Capsule())
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                role = Role.Button,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = iconColor,
            modifier = Modifier.size(19.dp),
        )
    }
}

/**
 * Apple-style Liquid Glass segmented pill bar with spring-gliding glass thumb & haptic tick.
 */
@Composable
fun LiquidGlassSegmentedBar(
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    height: Dp = 40.dp,
    backdrop: Backdrop? = LocalAppBackdrop.current,
) {
    if (options.isEmpty()) return
    val isDark = LocalAppDarkTheme.current ?: isSystemInDarkTheme()
    val haptic = LocalHapticFeedback.current
    val effectiveBackdrop = backdrop ?: remember { emptyBackdrop() }
    val safeIndex = selectedIndex.coerceIn(0, options.lastIndex)
    val thumbPos by animateFloatAsState(
        targetValue = safeIndex.toFloat(),
        animationSpec = spring(dampingRatio = 0.68f, stiffness = 400f),
        label = "segThumbPos",
    )
    val moving = abs(thumbPos - safeIndex.toFloat()) > 0.03f
    val thumbScale by animateFloatAsState(
        targetValue = if (moving) 1.035f else 1f,
        animationSpec = spring(dampingRatio = 0.72f, stiffness = 440f),
        label = "segThumbScale",
    )
    val primaryColor = MiuixTheme.colorScheme.primary
    val trackBg = if (isDark) Color(0xFF1D222E).copy(alpha = 0.82f) else Color(0xFFE6ECF5).copy(alpha = 0.90f)
    val thumbBg = primaryColor.copy(alpha = if (moving) 0.78f else 0.92f)
    val density = LocalDensity.current

    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
            .drawBackdrop(
                backdrop = effectiveBackdrop,
                shape = { Capsule() },
                effects = {},
                highlight = { Highlight.Default.copy(alpha = if (isDark) 0.36f else 0.68f) },
                innerShadow = {
                    InnerShadow(
                        radius = 4.dp,
                        offset = DpOffset(0.dp, 1.dp),
                        color = Color.Black.copy(alpha = if (isDark) 0.25f else 0.06f),
                    )
                },
                onDrawSurface = { drawRect(trackBg) },
            )
            .clip(Capsule())
            .padding(3.dp),
    ) {
        val slotW = maxWidth / options.size
        val slotPx = with(density) { slotW.toPx() }
        // Gliding Liquid Glass active pill
        Box(
            modifier = Modifier
                .offset { IntOffset((thumbPos * slotPx).roundToInt(), 0) }
                .width(slotW)
                .fillMaxHeight()
                .graphicsLayer {
                    scaleX = thumbScale
                    scaleY = thumbScale
                }
                .drawBackdrop(
                    backdrop = effectiveBackdrop,
                    shape = { Capsule() },
                    effects = {},
                    highlight = { Highlight.Default.copy(alpha = 0.85f) },
                    shadow = {
                        Shadow(
                            radius = 8.dp,
                            offset = DpOffset(0.dp, 2.dp),
                            color = primaryColor.copy(alpha = 0.30f),
                        )
                    },
                    innerShadow = {
                        InnerShadow(
                            radius = 3.dp,
                            offset = DpOffset(0.dp, 1.dp),
                            color = Color.White.copy(alpha = 0.30f),
                        )
                    },
                    onDrawSurface = {
                        drawRect(thumbBg)
                        drawRect(
                            Brush.verticalGradient(
                                colors = listOf(Color.White.copy(alpha = 0.24f), Color.Transparent),
                                endY = size.height * 0.55f,
                            ),
                        )
                    },
                ),
        )
        Row(
            modifier = Modifier.fillMaxSize(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            options.forEachIndexed { idx, label ->
                val isSelected = idx == safeIndex
                val textColor by animateColorAsState(
                    targetValue = if (isSelected) Color.White else MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    animationSpec = tween(160),
                    label = "segLabelColor",
                )
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clip(Capsule())
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            role = Role.Tab,
                            onClick = {
                                if (idx != safeIndex) {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onSelect(idx)
                                }
                            },
                        )
                        .padding(horizontal = 4.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = label,
                        style = MiuixTheme.textStyles.footnote1,
                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                        color = textColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}
