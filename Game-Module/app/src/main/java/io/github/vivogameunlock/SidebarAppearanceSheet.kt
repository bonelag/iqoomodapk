package io.github.vivogameunlock

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.effects.vibrancy
import com.kyant.backdrop.highlight.Highlight
import com.kyant.backdrop.shadow.InnerShadow
import com.kyant.backdrop.shadow.Shadow
import com.kyant.shapes.RoundedRectangle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.HorizontalDivider
import top.yukonga.miuix.kmp.basic.Slider
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.overScrollVertical
import top.yukonga.miuix.kmp.window.WindowBottomSheet
import java.io.File
import java.util.Locale
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

// Exact physical dp dimensions from com.vivo.gamecube res/values/dimens.xml
private const val REAL_DOCK_WIDTH_DP = 62f
private const val REAL_GAP_DP = 6f
private const val REAL_MAIN_WIDTH_DP = 250f
private const val REAL_SIDEBAR_HEIGHT_DP = 335f
private const val REAL_TOTAL_WIDTH_DP = REAL_DOCK_WIDTH_DP + REAL_GAP_DP + REAL_MAIN_WIDTH_DP

private val TINT_SWATCHES = listOf(
    0xFF12161E.toInt(),
    0xFF0E293B.toInt(),
    0xFF1A1636.toInt(),
    0xFF112E24.toInt(),
    0xFF331824.toInt(),
    0xFF2B2214.toInt(),
    0xFF1C2738.toInt(),
    0xFFFFFFFF.toInt(),
)

private val BORDER_SWATCHES = listOf(
    0xFF4F9CFF.toInt(),
    0xFF06D6A0.toInt(),
    0xFFFF4D6D.toInt(),
    0xFFFFB703.toInt(),
    0xFF9B5DE5.toInt(),
    0xFF00E5FF.toInt(),
    0xFFFFFFFF.toInt(),
)

private val RGB_BRUSH = Brush.sweepGradient(
    listOf(
        Color(0xFFFF4D6D),
        Color(0xFFFFB703),
        Color(0xFF06D6A0),
        Color(0xFF00BBF9),
        Color(0xFF9B5DE5),
        Color(0xFFFF4D6D),
    ),
)

@Composable
fun SidebarAppearanceSheet(
    show: Boolean,
    initial: SidebarAppearanceState,
    hideGameCenter: Boolean,
    perfExtraStats: Boolean,
    language: AppLanguage,
    onPickMedia: (slot: String) -> Unit,
    onClearMedia: (slot: String) -> Unit,
    onSave: (SidebarAppearanceState) -> Unit,
    onReset: () -> Unit,
    onDismiss: () -> Unit,
) {
    var draft by remember(show, initial) { mutableStateOf(initial) }
    var activeSlot by remember(show) { mutableStateOf("main") }

    WindowBottomSheet(
        show = show,
        title = language.tr("Sidebar appearance", "Giao diện Sidebar"),
        onDismissRequest = onDismiss,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 760.dp)
                .verticalScroll(rememberScrollState())
                .overScrollVertical()
                .padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // 1:1 Interactive Real-Size Preview (62 + 6 + 250 = 318 x 335 dp)
            SidebarRealSizePreview(
                state = draft,
                activeSlot = activeSlot,
                hideGameCenter = hideGameCenter,
                perfExtraStats = perfExtraStats,
                language = language,
                onSelectSlot = { activeSlot = it },
                onUpdateMainTransform = { scale, ox, oy ->
                    draft = draft.copy(mainScale = scale, mainOffsetX = ox, mainOffsetY = oy)
                },
                onUpdateDockTransform = { scale, ox, oy ->
                    draft = draft.copy(dockScale = scale, dockOffsetX = ox, dockOffsetY = oy)
                },
            )

            // Display Mode selector (Default / Liquid Glass / Custom Backdrop)
            LiquidGlassSegmentedBar(
                options = listOf(
                    language.tr("Default", "Mặc định"),
                    language.tr("Liquid Glass", "Kính Lỏng"),
                    language.tr("Backdrop", "Ảnh/Video"),
                ),
                selectedIndex = draft.mode.coerceIn(0, 2),
                onSelect = { modeId ->
                    draft = if (modeId == 2 && draft.mode != 2 && !draft.hasAnyMedia()) {
                        draft.copy(mode = 2, bgOpacity = 100, blurRadius = 0)
                    } else if (modeId == 1 && draft.mode != 1) {
                        val nextOpacity = if (draft.bgOpacity > 55) 24 else draft.bgOpacity
                        val nextBlur = if (draft.blurRadius == 0 || draft.blurRadius > 55) 22 else draft.blurRadius
                        draft.copy(mode = 1, bgOpacity = nextOpacity, blurRadius = nextBlur)
                    } else {
                        draft.copy(mode = modeId)
                    }
                },
                height = 42.dp,
            )

            if (draft.mode == 1) {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.defaultColors(color = MiuixTheme.colorScheme.surfaceContainer),
                    insideMargin = PaddingValues(14.dp),
                ) {
                    SliderRow(
                        label = language.tr("Blur radius", "Độ mờ (Blur)"),
                        valueText = "${draft.blurRadius}",
                        value = draft.blurRadius.toFloat(),
                        range = 0f..100f,
                        onChange = { draft = draft.copy(blurRadius = it.roundToInt()) },
                    )
                    Spacer(Modifier.height(10.dp))
                    SliderRow(
                        label = language.tr("Background opacity", "Độ đục nền"),
                        valueText = "${draft.bgOpacity}%",
                        value = draft.bgOpacity.toFloat(),
                        range = 0f..100f,
                        onChange = { draft = draft.copy(bgOpacity = it.roundToInt()) },
                    )
                    Spacer(Modifier.height(12.dp))
                    LiquidGlassSegmentedBar(
                        options = listOf(
                            language.tr("Solid tint", "Màu đơn"),
                            language.tr("Linear gradient", "Chuyển sắc"),
                        ),
                        selectedIndex = if (draft.tintStyle == 1) 1 else 0,
                        onSelect = { draft = draft.copy(tintStyle = it) },
                        height = 38.dp,
                    )
                    Spacer(Modifier.height(12.dp))
                    ColorSwatchRow(
                        label = if (draft.tintStyle == 1) language.tr("Color 1", "Màu 1")
                        else language.tr("Liquid Glass tint", "Màu Kính Lỏng"),
                        swatches = TINT_SWATCHES,
                        selected = draft.tintColor1,
                        onSelect = { draft = draft.copy(tintColor1 = it) },
                    )
                    if (draft.tintStyle == 1) {
                        Spacer(Modifier.height(10.dp))
                        ColorSwatchRow(
                            label = language.tr("Color 2", "Màu 2"),
                            swatches = TINT_SWATCHES,
                            selected = draft.tintColor2,
                            onSelect = { draft = draft.copy(tintColor2 = it) },
                        )
                        Spacer(Modifier.height(10.dp))
                        SliderRow(
                            label = language.tr("Gradient angle", "Góc chuyển sắc"),
                            valueText = "${draft.tintAngle}°",
                            value = draft.tintAngle.toFloat(),
                            range = 0f..360f,
                            onChange = { draft = draft.copy(tintAngle = it.roundToInt()) },
                        )
                    }
                }
            } else if (draft.mode == 2) {
                val isDockSlot = activeSlot == "dock"
                val slotFileName = if (isDockSlot) draft.dockMediaName else draft.mediaName
                val slotScale = if (isDockSlot) draft.dockScale else draft.mainScale
                val slotEffectiveName = if (isDockSlot) draft.effectiveDockMedia().first else draft.mediaName
                val slotEffectiveVideo = if (isDockSlot) draft.effectiveDockMedia().second else draft.mediaVideo

                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.defaultColors(color = MiuixTheme.colorScheme.surfaceContainer),
                    insideMargin = PaddingValues(14.dp),
                ) {
                    // Target slot switcher (Main Panel vs Vertical Dock)
                    LiquidGlassSegmentedBar(
                        options = listOf(
                            language.tr("Main panel", "Bảng chính"),
                            language.tr("Side dock bar", "Thanh dọc"),
                        ),
                        selectedIndex = if (isDockSlot) 1 else 0,
                        onSelect = { activeSlot = if (it == 1) "dock" else "main" },
                        height = 38.dp,
                    )
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = when {
                            slotFileName.isNotEmpty() ->
                                "${language.tr("Selected: ", "Đã chọn: ")}$slotFileName"
                            isDockSlot && draft.mediaName.isNotEmpty() ->
                                language.tr(
                                    "Using main panel image (pick another to set a separate dock image).",
                                    "Đang dùng chung ảnh bảng chính (chọn tệp riêng nếu muốn dùng 2 ảnh khác nhau).",
                                )
                            else ->
                                language.tr(
                                    "Pick an image or video (max 40 MB). Drag & pinch the 1:1 preview above to frame.",
                                    "Chọn ảnh hoặc video (tối đa 40 MB). Kéo & chụm 2 ngón trực tiếp trên bản preview 1:1 ở trên để chọn góc đẹp.",
                                )
                        },
                        style = MiuixTheme.textStyles.footnote1,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )
                    Spacer(Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        LiquidGlassButton(
                            text = if (isDockSlot) {
                                language.tr("Pick dock image / video", "Chọn ảnh / video thanh dọc")
                            } else {
                                language.tr("Pick main image / video", "Chọn ảnh / video bảng chính")
                            },
                            onClick = {
                                onSave(draft)
                                onPickMedia(activeSlot)
                            },
                            modifier = Modifier.weight(1f),
                            primary = true,
                            minHeight = 42.dp,
                        )
                        if (slotFileName.isNotEmpty()) {
                            LiquidGlassButton(
                                text = language.tr("Clear", "Xóa"),
                                onClick = {
                                    draft = if (isDockSlot) {
                                        draft.copy(
                                            dockMediaName = "",
                                            dockMediaVideo = false,
                                            dockScale = 1f,
                                            dockOffsetX = 0f,
                                            dockOffsetY = 0f,
                                        )
                                    } else {
                                        draft.copy(
                                            mediaName = "",
                                            mediaVideo = false,
                                            mainScale = 1f,
                                            mainOffsetX = 0f,
                                            mainOffsetY = 0f,
                                        )
                                    }
                                    onClearMedia(activeSlot)
                                },
                                destructive = true,
                                minHeight = 42.dp,
                            )
                        }
                    }

                    // Zoom slider + Reset framing for active slot (images)
                    if (slotEffectiveName.isNotEmpty() && !slotEffectiveVideo) {
                        Spacer(Modifier.height(12.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(modifier = Modifier.weight(1f)) {
                                SliderRow(
                                    label = if (isDockSlot) {
                                        language.tr("Dock zoom", "Phóng to thanh dọc")
                                    } else {
                                        language.tr("Main zoom", "Phóng to bảng chính")
                                    },
                                    valueText = String.format(Locale.US, "%.2fx", slotScale),
                                    value = slotScale,
                                    range = 1f..4f,
                                    onChange = { nextZ ->
                                        draft = if (isDockSlot) {
                                            draft.copy(dockScale = nextZ.coerceIn(1f, 4f))
                                        } else {
                                            draft.copy(mainScale = nextZ.coerceIn(1f, 4f))
                                        }
                                    },
                                )
                            }
                            LiquidGlassButton(
                                text = language.tr("Center", "Căn giữa"),
                                onClick = {
                                    draft = if (isDockSlot) {
                                        draft.copy(dockScale = 1f, dockOffsetX = 0f, dockOffsetY = 0f)
                                    } else {
                                        draft.copy(mainScale = 1f, mainOffsetX = 0f, mainOffsetY = 0f)
                                    }
                                },
                                minHeight = 36.dp,
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                            )
                        }
                    }

                    Spacer(Modifier.height(12.dp))
                    HorizontalDivider(color = MiuixTheme.colorScheme.dividerLine)
                    Spacer(Modifier.height(10.dp))
                    SliderRow(
                        label = language.tr("Opacity", "Độ đậm nền"),
                        valueText = "${draft.bgOpacity}%",
                        value = draft.bgOpacity.toFloat(),
                        range = 10f..100f,
                        onChange = { draft = draft.copy(bgOpacity = it.roundToInt()) },
                    )
                    Spacer(Modifier.height(10.dp))
                    SliderRow(
                        label = language.tr("Backdrop blur", "Làm mờ ảnh nền"),
                        valueText = "${draft.blurRadius}",
                        value = draft.blurRadius.toFloat(),
                        range = 0f..100f,
                        onChange = { draft = draft.copy(blurRadius = it.roundToInt()) },
                    )
                    Spacer(Modifier.height(10.dp))
                    SliderRow(
                        label = language.tr("Brightness", "Độ sáng"),
                        valueText = "${draft.mediaBrightness}%",
                        value = draft.mediaBrightness.toFloat(),
                        range = 30f..150f,
                        onChange = { draft = draft.copy(mediaBrightness = it.roundToInt()) },
                    )
                    if (draft.mediaVideo || draft.dockMediaVideo) {
                        Spacer(Modifier.height(8.dp))
                        HorizontalDivider(color = MiuixTheme.colorScheme.dividerLine)
                        SwitchPreference(
                            title = language.tr("Loop video", "Lặp video"),
                            checked = draft.mediaLoop,
                            onCheckedChange = { draft = draft.copy(mediaLoop = it) },
                        )
                        SwitchPreference(
                            title = language.tr("Mute video audio", "Tắt tiếng video"),
                            checked = draft.mediaMute,
                            onCheckedChange = { draft = draft.copy(mediaMute = it) },
                        )
                    }
                }
            }

            // Shape, Feature Buttons & Border customization card
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.defaultColors(color = MiuixTheme.colorScheme.surfaceContainer),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        val transparencyPct = (100 - draft.buttonOpacity).coerceIn(0, 100)
                        SliderRow(
                            label = language.tr("Button & bar transparency", "Độ trong suốt nút & thanh bar"),
                            valueText = "$transparencyPct%",
                            value = transparencyPct.toFloat(),
                            range = 0f..100f,
                            onChange = { nextTrans ->
                                draft = draft.copy(buttonOpacity = (100 - nextTrans.roundToInt()).coerceIn(0, 100))
                            },
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = language.tr(
                                "Applies to dock bar buttons, mode bar (Eco/Bal/MON+), and feature tiles (Super Res, Super FPS...)",
                                "Áp dụng cho các nút trên thanh bar (tab, nút sửa), thanh chế độ (Tiết kiệm/Cân bằng/MON+) và nút tính năng (Siêu phân giải, Siêu FPS...)",
                            ),
                            style = MiuixTheme.textStyles.footnote2,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        )
                    }
                    HorizontalDivider(color = MiuixTheme.colorScheme.dividerLine)
                    SliderRow(
                        label = language.tr("Corner radius (Main & Dock)", "Độ bo góc (Bảng chính & Thanh dọc)"),
                        valueText = "${draft.cornerRadius} dp",
                        value = draft.cornerRadius.toFloat(),
                        range = 0f..32f,
                        onChange = { draft = draft.copy(cornerRadius = it.roundToInt()) },
                    )
                }
                HorizontalDivider(
                    modifier = Modifier.padding(horizontal = 16.dp),
                    color = MiuixTheme.colorScheme.dividerLine,
                )
                SwitchPreference(
                    title = language.tr("Glowing border", "Viền phát sáng / RGB"),
                    summary = language.tr(
                        "Draw a solid or animated RGB cycling border around the sidebar",
                        "Vẽ viền màu cố định hoặc chạy màu RGB quanh dock và bảng sidebar",
                    ),
                    checked = draft.borderEnabled,
                    onCheckedChange = { draft = draft.copy(borderEnabled = it) },
                )
                if (draft.borderEnabled) {
                    HorizontalDivider(
                        modifier = Modifier.padding(horizontal = 16.dp),
                        color = MiuixTheme.colorScheme.dividerLine,
                    )
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        LiquidGlassSegmentedBar(
                            options = listOf(
                                language.tr("RGB cycle", "Chạy màu RGB"),
                                language.tr("Solid color", "Màu cố định"),
                            ),
                            selectedIndex = if (draft.borderRgb) 0 else 1,
                            onSelect = { draft = draft.copy(borderRgb = it == 0) },
                            height = 38.dp,
                        )
                        SliderRow(
                            label = language.tr("Border width", "Độ dày viền"),
                            valueText = "${draft.borderWidth} px",
                            value = draft.borderWidth.toFloat(),
                            range = 1f..8f,
                            steps = 6,
                            onChange = { draft = draft.copy(borderWidth = it.roundToInt()) },
                        )
                        if (draft.borderRgb) {
                            SliderRow(
                                label = language.tr("Cycling speed", "Tốc độ chạy màu"),
                                valueText = "${draft.borderSpeed}%",
                                value = draft.borderSpeed.toFloat(),
                                range = 10f..100f,
                                onChange = { draft = draft.copy(borderSpeed = it.roundToInt()) },
                            )
                        } else {
                            ColorSwatchRow(
                                label = language.tr("Border color", "Màu viền"),
                                swatches = BORDER_SWATCHES,
                                selected = draft.borderColor,
                                onSelect = { draft = draft.copy(borderColor = it) },
                            )
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                LiquidGlassButton(
                    text = language.tr("Reset", "Đặt lại"),
                    onClick = {
                        draft = SidebarAppearanceState()
                        onReset()
                    },
                    modifier = Modifier.weight(1f),
                )
                LiquidGlassButton(
                    text = language.tr("Apply", "Áp dụng"),
                    onClick = {
                        onSave(draft)
                        onDismiss()
                    },
                    modifier = Modifier.weight(1.4f),
                    primary = true,
                )
            }
        }
    }
}

@Composable
private fun SidebarRealSizePreview(
    state: SidebarAppearanceState,
    activeSlot: String,
    hideGameCenter: Boolean,
    perfExtraStats: Boolean,
    language: AppLanguage,
    onSelectSlot: (String) -> Unit,
    onUpdateMainTransform: (scale: Float, offsetX: Float, offsetY: Float) -> Unit,
    onUpdateDockTransform: (scale: Float, offsetX: Float, offsetY: Float) -> Unit,
) {
    val context = LocalContext.current
    val (dockName, dockIsVideo) = state.effectiveDockMedia()

    var mainBitmap by remember(state.mediaName, state.mediaVideo) { mutableStateOf<Bitmap?>(null) }
    var dockBitmap by remember(dockName, dockIsVideo) { mutableStateOf<Bitmap?>(null) }

    LaunchedEffect(state.mediaName, state.mediaVideo) {
        mainBitmap = if (state.mode == 2 && state.mediaName.isNotEmpty() && !state.mediaVideo) {
            withContext(Dispatchers.IO) { decodePreviewBitmap(context, state.mediaName) }
        } else {
            null
        }
    }
    LaunchedEffect(dockName, dockIsVideo) {
        dockBitmap = if (state.mode == 2 && dockName.isNotEmpty() && !dockIsVideo) {
            withContext(Dispatchers.IO) { decodePreviewBitmap(context, dockName) }
        } else {
            null
        }
    }

    val panelAlpha = (state.bgOpacity / 100f).coerceIn(0.08f, 1f)
    val c1 = Color(state.tintColor1).copy(alpha = panelAlpha)
    val c2 = Color(state.tintColor2).copy(alpha = panelAlpha)
    val panelBgBrush = when {
        state.mode == 1 && state.tintStyle == 1 -> Brush.linearGradient(listOf(c1, c2))
        state.mode == 1 -> Brush.linearGradient(listOf(c1, c1))
        else -> Brush.linearGradient(listOf(Color(0xF2202020), Color(0xF2202020)))
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = language.tr("1:1 Real-Size Preview", "Xem trước kích thước thật 1:1"),
                style = MiuixTheme.textStyles.footnote1,
                fontWeight = FontWeight.SemiBold,
                color = MiuixTheme.colorScheme.onSurface,
            )
            Text(
                text = if (state.mode == 2) {
                    if (activeSlot == "dock") language.tr("Editing: Side dock", "Đang chỉnh: Thanh dọc")
                    else language.tr("Editing: Main panel", "Đang chỉnh: Bảng chính")
                } else {
                    "62 + 250 × 335 dp"
                },
                style = MiuixTheme.textStyles.footnote2,
                color = MiuixTheme.colorScheme.primary,
            )
        }

        val previewBackdrop = rememberLayerBackdrop()

        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(20.dp)),
            contentAlignment = Alignment.Center,
        ) {
            // Vibrant simulated game scene behind the 1:1 sidebar so Liquid Glass mode refracts real colors & light!
            Canvas(
                modifier = Modifier
                    .matchParentSize()
                    .layerBackdrop(previewBackdrop),
            ) {
                drawRect(
                    Brush.linearGradient(
                        colors = listOf(Color(0xFF0A1224), Color(0xFF152544), Color(0xFF0D172B)),
                        start = Offset.Zero,
                        end = Offset(size.width, size.height),
                    ),
                )
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(Color(0xCC38BDF8), Color(0x440EA5E9), Color.Transparent),
                        center = Offset(size.width * 0.22f, size.height * 0.24f),
                        radius = size.maxDimension * 0.45f,
                    ),
                    radius = size.maxDimension * 0.45f,
                    center = Offset(size.width * 0.22f, size.height * 0.24f),
                )
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(Color(0xCCE879F9), Color(0x449333EA), Color.Transparent),
                        center = Offset(size.width * 0.80f, size.height * 0.30f),
                        radius = size.maxDimension * 0.42f,
                    ),
                    radius = size.maxDimension * 0.42f,
                    center = Offset(size.width * 0.80f, size.height * 0.30f),
                )
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(Color(0xCCFB923C), Color(0x44F43F5E), Color.Transparent),
                        center = Offset(size.width * 0.56f, size.height * 0.82f),
                        radius = size.maxDimension * 0.44f,
                    ),
                    radius = size.maxDimension * 0.44f,
                    center = Offset(size.width * 0.56f, size.height * 0.82f),
                )
                // Crisp angled energy lines so Liquid Glass edge lens distortion is unmistakably visible
                val stripeColor = Color.White.copy(alpha = 0.14f)
                for (i in -2..8) {
                    val y = size.height * (i / 7f)
                    drawLine(
                        color = stripeColor,
                        start = Offset(0f, y + size.height * 0.12f),
                        end = Offset(size.width, y - size.height * 0.12f),
                        strokeWidth = 2f,
                    )
                }
            }

            val fitScale = minOf(1f, (maxWidth.value - 8f).coerceAtLeast(180f) / REAL_TOTAL_WIDTH_DP)
            val dockW = (REAL_DOCK_WIDTH_DP * fitScale).dp
            val gapW = (REAL_GAP_DP * fitScale).dp
            val mainW = (REAL_MAIN_WIDTH_DP * fitScale).dp
            val barH = (REAL_SIDEBAR_HEIGHT_DP * fitScale).dp
            val dockCorner = (minOf(state.cornerRadius.toFloat(), REAL_DOCK_WIDTH_DP / 2f) * fitScale).dp
            val mainCorner = (minOf(state.cornerRadius.toFloat(), REAL_MAIN_WIDTH_DP / 2f) * fitScale).dp

            Row(
                modifier = Modifier.padding(vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(gapW),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // 1:1 Vertical Dock (62 x 335 dp)
                PreviewSurfaceBox(
                    width = dockW,
                    height = barH,
                    corner = dockCorner,
                    fitScale = fitScale,
                    isSelected = state.mode == 2 && activeSlot == "dock",
                    state = state,
                    bgBrush = panelBgBrush,
                    previewBackdrop = previewBackdrop,
                    bitmap = dockBitmap,
                    zoom = state.dockScale,
                    offsetX = state.dockOffsetX,
                    offsetY = state.dockOffsetY,
                    onSelect = { onSelectSlot("dock") },
                    onTransform = onUpdateDockTransform,
                ) {
                    MockDockHud(
                        hideGameCenter = hideGameCenter,
                        scale = fitScale,
                        liquidMode = state.mode == 1,
                        buttonOpacity = state.buttonOpacity,
                    )
                }

                // 1:1 Main Panel (250 x 335 dp)
                PreviewSurfaceBox(
                    width = mainW,
                    height = barH,
                    corner = mainCorner,
                    fitScale = fitScale,
                    isSelected = state.mode == 2 && activeSlot == "main",
                    state = state,
                    bgBrush = panelBgBrush,
                    previewBackdrop = previewBackdrop,
                    bitmap = mainBitmap,
                    zoom = state.mainScale,
                    offsetX = state.mainOffsetX,
                    offsetY = state.mainOffsetY,
                    onSelect = { onSelectSlot("main") },
                    onTransform = onUpdateMainTransform,
                ) {
                    MockMainHud(
                        scale = fitScale,
                        language = language,
                        liquidMode = state.mode == 1,
                        buttonOpacity = state.buttonOpacity,
                        perfExtraStats = perfExtraStats,
                    )
                }
            }
        }

        if (state.mode == 2) {
            Text(
                text = language.tr(
                    "Tap a panel to select, then drag with 1 finger or pinch with 2 fingers to frame.",
                    "Chạm vào Thanh dọc hoặc Bảng chính để chọn, sau đó kéo 1 ngón hoặc chụm 2 ngón để căn góc ảnh.",
                ),
                style = MiuixTheme.textStyles.footnote2,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun PreviewSurfaceBox(
    width: Dp,
    height: Dp,
    corner: Dp,
    fitScale: Float,
    isSelected: Boolean,
    state: SidebarAppearanceState,
    bgBrush: Brush,
    previewBackdrop: Backdrop,
    bitmap: Bitmap?,
    zoom: Float,
    offsetX: Float,
    offsetY: Float,
    onSelect: () -> Unit,
    onTransform: (scale: Float, offsetX: Float, offsetY: Float) -> Unit,
    content: @Composable () -> Unit,
) {
    val shape = RoundedCornerShape(corner)
    val liquidShape = remember(corner) { RoundedRectangle(corner) }
    val currentBitmap by rememberUpdatedState(bitmap)
    val currentZoom by rememberUpdatedState(zoom)
    val currentOx by rememberUpdatedState(offsetX)
    val currentOy by rememberUpdatedState(offsetY)
    val currentOnSelect by rememberUpdatedState(onSelect)
    val currentOnTransform by rememberUpdatedState(onTransform)

    val isLiquidGlass = state.mode == 1
    val isInteractive = state.mode == 2 && bitmap != null

    val borderMod = when {
        state.borderEnabled -> {
            val stroke = state.borderWidth.coerceIn(1, 8).dp
            if (state.borderRgb) Modifier.border(stroke, RGB_BRUSH, if (isLiquidGlass) liquidShape else shape)
            else Modifier.border(stroke, Color(state.borderColor), if (isLiquidGlass) liquidShape else shape)
        }
        isSelected -> Modifier.border(2.dp, MiuixTheme.colorScheme.primary, shape)
        isLiquidGlass -> Modifier // Let Apple Liquid Glass Fresnel Highlight.Default shine cleanly
        else -> Modifier.border(1.dp, Color.White.copy(alpha = 0.16f), shape)
    }

    val highlightRing = if (isSelected && state.borderEnabled) {
        Modifier
            .border(2.dp, MiuixTheme.colorScheme.primary.copy(alpha = 0.85f), RoundedCornerShape(corner + 3.dp))
            .padding(2.dp)
    } else {
        Modifier
    }

    Box(modifier = highlightRing) {
        val surfaceVisualMod = when {
            isLiquidGlass -> Modifier.drawBackdrop(
                backdrop = previewBackdrop,
                shape = { liquidShape },
                effects = {
                    vibrancy()
                    if (state.blurRadius > 0) {
                        blur((state.blurRadius * 0.22f * fitScale).dp.toPx())
                    }
                    lens(
                        refractionHeight = (14f * fitScale).dp.toPx(),
                        refractionAmount = (24f * fitScale).dp.toPx(),
                        depthEffect = true,
                        chromaticAberration = true,
                    )
                },
                highlight = { Highlight.Default.copy(alpha = 0.92f) },
                shadow = {
                    Shadow(
                        radius = (14f * fitScale).dp,
                        offset = DpOffset(0.dp, (5f * fitScale).dp),
                        color = Color.Black.copy(alpha = 0.42f),
                    )
                },
                innerShadow = {
                    InnerShadow(
                        radius = (5f * fitScale).dp,
                        offset = DpOffset(0.dp, 1.dp),
                        color = Color.White.copy(alpha = 0.24f),
                    )
                },
                onDrawSurface = {
                    drawLiquidGlassTint(state)
                    // Subtle Apple specular dome sheen
                    drawRect(
                        Brush.verticalGradient(
                            colors = listOf(Color.White.copy(alpha = 0.16f), Color.Transparent),
                            endY = size.height * 0.42f,
                        ),
                    )
                },
            )
            isInteractive -> Modifier.clip(shape).background(Color.Transparent)
            else -> Modifier.clip(shape).background(bgBrush)
        }
        Box(
            modifier = Modifier
                .width(width)
                .height(height)
                .then(surfaceVisualMod)
                .then(if (isLiquidGlass) Modifier.clip(liquidShape) else Modifier)
                .pointerInput(Unit) {
                    detectTapGestures { currentOnSelect() }
                }
                .pointerInput(isInteractive) {
                    if (!isInteractive) return@pointerInput
                    detectTransformGestures { _, pan, gestureZoom, _ ->
                        currentOnSelect()
                        val bmp = currentBitmap ?: return@detectTransformGestures
                        val bw = size.width.toFloat()
                        val bh = size.height.toFloat()
                        val iw = bmp.width.toFloat()
                        val ih = bmp.height.toFloat()
                        if (bw <= 0f || bh <= 0f || iw <= 0f || ih <= 0f) return@detectTransformGestures
                        val nextZoom = (currentZoom * gestureZoom).coerceIn(1f, 4f)
                        val baseScale = maxOf(bw / iw, bh / ih)
                        val maxDx = ((iw * baseScale * nextZoom - bw) * 0.5f).coerceAtLeast(0f)
                        val maxDy = ((ih * baseScale * nextZoom - bh) * 0.5f).coerceAtLeast(0f)
                        val nextOx = if (maxDx > 0.5f) (currentOx + pan.x / maxDx).coerceIn(-1f, 1f) else 0f
                        val nextOy = if (maxDy > 0.5f) (currentOy + pan.y / maxDy).coerceIn(-1f, 1f) else 0f
                        currentOnTransform(nextZoom, nextOx, nextOy)
                    }
                }
                .then(borderMod),
        ) {
            if (state.mode == 2 && bitmap != null) {
                val drawPaint = remember { Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG) }
                val drawMatrix = remember { Matrix() }
                val canvasModifier = if (state.blurRadius > 0) {
                    Modifier
                        .fillMaxSize()
                        .blur(
                            radius = (state.blurRadius * 0.24f * fitScale).dp,
                            edgeTreatment = BlurredEdgeTreatment.Rectangle,
                        )
                } else {
                    Modifier.fillMaxSize()
                }
                Canvas(modifier = canvasModifier) {
                    val bw = size.width
                    val bh = size.height
                    val iw = bitmap.width.toFloat()
                    val ih = bitmap.height.toFloat()
                    if (bw > 0f && bh > 0f && iw > 0f && ih > 0f) {
                        val baseScale = maxOf(bw / iw, bh / ih)
                        val totalScale = baseScale * zoom.coerceIn(1f, 4f)
                        val scaledW = iw * totalScale
                        val scaledH = ih * totalScale
                        val maxDx = ((scaledW - bw) * 0.5f).coerceAtLeast(0f)
                        val maxDy = ((scaledH - bh) * 0.5f).coerceAtLeast(0f)
                        val dx = (bw - scaledW) * 0.5f + offsetX.coerceIn(-1f, 1f) * maxDx
                        val dy = (bh - scaledH) * 0.5f + offsetY.coerceIn(-1f, 1f) * maxDy
                        drawMatrix.reset()
                        drawMatrix.setScale(totalScale, totalScale)
                        drawMatrix.postTranslate(dx, dy)
                        drawPaint.alpha = (255f * state.bgOpacity / 100f).roundToInt().coerceIn(12, 255)
                        val br = state.mediaBrightness / 100f
                        drawPaint.colorFilter = if (kotlin.math.abs(br - 1f) < 0.01f) {
                            null
                        } else {
                            ColorMatrixColorFilter(
                                ColorMatrix(
                                    floatArrayOf(
                                        br, 0f, 0f, 0f, 0f,
                                        0f, br, 0f, 0f, 0f,
                                        0f, 0f, br, 0f, 0f,
                                        0f, 0f, 0f, 1f, 0f,
                                    ),
                                ),
                            )
                        }
                        drawIntoCanvas { canvas ->
                            canvas.nativeCanvas.drawBitmap(bitmap, drawMatrix, drawPaint)
                        }
                    }
                }
            }
            content()
        }
    }
}

@Composable
private fun MockDockHud(
    hideGameCenter: Boolean,
    scale: Float,
    liquidMode: Boolean,
    buttonOpacity: Int,
) {
    val btnFrac = (buttonOpacity / 100f).coerceIn(0f, 1f)
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(vertical = (18f * scale).dp, horizontal = (5f * scale).dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy((10f * scale).dp),
        ) {
            MockDockTab(
                color = Color(0xFFFFD166),
                label = "Hiệu suất",
                scale = scale,
                activePill = liquidMode,
                btnFrac = btnFrac,
            )
            MockDockTab(color = Color.White.copy(alpha = 0.72f), label = "Công cụ", scale = scale, activePill = false, btnFrac = btnFrac)
            if (!hideGameCenter) {
                MockDockTab(color = Color.White.copy(alpha = 0.52f), label = "Center", scale = scale, activePill = false, btnFrac = btnFrac)
            }
        }
        Box(
            modifier = Modifier
                .width((18f * scale).dp)
                .height(1.dp)
                .background(Color.White.copy(alpha = 0.35f)),
        )
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy((10f * scale).dp),
        ) {
            listOf(Color(0xCC111111), Color(0xCCFF2D55), Color(0xCC0084FF)).forEach { c ->
                Box(
                    modifier = Modifier
                        .size((28f * scale).dp)
                        .clip(RoundedCornerShape((8f * scale).dp))
                        .background(c)
                        .border(1.dp, Color.White.copy(alpha = if (liquidMode) 0.55f else 0.35f), RoundedCornerShape((8f * scale).dp)),
                )
            }
        }
    }
}

@Composable
private fun MockDockTab(
    color: Color,
    label: String,
    scale: Float,
    activePill: Boolean,
    btnFrac: Float,
) {
    val pillShape = RoundedCornerShape((13f * scale).dp)
    val pillMod = if (activePill) {
        Modifier
            .clip(pillShape)
            .background(Color.White.copy(alpha = (btnFrac * 0.30f).coerceIn(0f, 0.35f)))
            .border(1.dp, Color.White.copy(alpha = (0.20f + 0.65f * btnFrac).coerceIn(0.18f, 0.88f)), pillShape)
            .padding(horizontal = (4f * scale).dp, vertical = (5f * scale).dp)
    } else {
        Modifier.padding(vertical = (2f * scale).dp)
    }
    Column(
        modifier = pillMod,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .size((24f * scale).dp)
                .clip(CircleShape)
                .background(Color.Black.copy(alpha = 0.34f))
                .border(1.dp, color.copy(alpha = 0.75f), CircleShape),
        )
        Spacer(Modifier.height((3f * scale).dp))
        Text(
            text = label,
            fontSize = (8.5f * scale).sp,
            color = color,
            maxLines = 1,
        )
    }
}

@Composable
private fun MockMainHud(
    scale: Float,
    language: AppLanguage,
    liquidMode: Boolean,
    buttonOpacity: Int,
    perfExtraStats: Boolean,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding((14f * scale).dp),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        // CPU / GPU rings
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly,
        ) {
            listOf("CPU\n2.50" to Color(0xFF4ADE80), "GPU\n338" to Color(0xFF38BDF8)).forEach { (txt, accent) ->
                Box(
                    modifier = Modifier
                        .size((52f * scale).dp)
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.32f))
                        .border(1.5.dp, accent.copy(alpha = 0.8f), CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = txt,
                        fontSize = (9.5f * scale).sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Color.White,
                        textAlign = TextAlign.Center,
                        lineHeight = (11.5f * scale).sp,
                    )
                }
            }
        }

        // FPS & Battery row + optional extra CPU/GPU/RAM & Temps rows
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy((4f * scale).dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                listOf("2.6h", "120 FPS", "57%").forEach { item ->
                    Text(
                        text = item,
                        fontSize = (9.8f * scale).sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Color.White.copy(alpha = 0.92f),
                    )
                }
            }
            if (perfExtraStats) {
                Box(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.align(Alignment.TopStart),
                        horizontalAlignment = Alignment.Start,
                    ) {
                        Text(
                            text = "42%",
                            fontSize = (9.5f * scale).sp,
                            fontWeight = FontWeight.SemiBold,
                            color = Color.White.copy(alpha = 0.92f),
                        )
                        Text(
                            text = language.tr("CPU Load", "Tải CPU"),
                            fontSize = (6.5f * scale).sp,
                            color = Color.White.copy(alpha = 0.60f),
                        )
                    }
                    Column(
                        modifier = Modifier.align(Alignment.TopCenter),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(
                            text = "3.6GB/16GB/12.4GB",
                            fontSize = (9.2f * scale).sp,
                            fontWeight = FontWeight.SemiBold,
                            color = Color.White.copy(alpha = 0.92f),
                        )
                        Text(
                            text = language.tr("RAM (Used/Tot/Free)", "RAM (dùng/tổng/dư)"),
                            fontSize = (6.5f * scale).sp,
                            color = Color.White.copy(alpha = 0.60f),
                        )
                    }
                    Column(
                        modifier = Modifier.align(Alignment.TopEnd),
                        horizontalAlignment = Alignment.End,
                    ) {
                        Text(
                            text = "68%",
                            fontSize = (9.5f * scale).sp,
                            fontWeight = FontWeight.SemiBold,
                            color = Color.White.copy(alpha = 0.92f),
                        )
                        Text(
                            text = language.tr("GPU Load", "Tải GPU"),
                            fontSize = (6.5f * scale).sp,
                            color = Color.White.copy(alpha = 0.60f),
                        )
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(horizontalAlignment = Alignment.Start) {
                        Text(
                            text = "38.5°C",
                            fontSize = (9.5f * scale).sp,
                            fontWeight = FontWeight.SemiBold,
                            color = Color.White.copy(alpha = 0.92f),
                        )
                        Text(
                            text = language.tr("Board temp", "Nhiệt độ bo"),
                            fontSize = (6.5f * scale).sp,
                            color = Color.White.copy(alpha = 0.60f),
                        )
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text(
                            text = "36.2°C",
                            fontSize = (9.5f * scale).sp,
                            fontWeight = FontWeight.SemiBold,
                            color = Color.White.copy(alpha = 0.92f),
                        )
                        Text(
                            text = language.tr("Battery temp", "Nhiệt độ pin"),
                            fontSize = (6.5f * scale).sp,
                            color = Color.White.copy(alpha = 0.60f),
                        )
                    }
                }
            }
        }

        // Mode shift pill bar (Liquid Glass capsule + Fresnel pill in Mode 1, live buttonOpacity in all modes)
        val btnFrac = (buttonOpacity / 100f).coerceIn(0f, 1f)
        val trackShape = if (liquidMode) CircleShape else RoundedCornerShape((10f * scale).dp)
        val pillShape = if (liquidMode) CircleShape else RoundedCornerShape((8f * scale).dp)
        val trackBgAlpha = if (liquidMode) (btnFrac * 0.36f) else (btnFrac * 0.34f)
        val pillBgAlpha = if (liquidMode) (0.10f + 0.70f * btnFrac) else (btnFrac * 0.82f)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height((34f * scale).dp)
                .clip(trackShape)
                .background(if (liquidMode) Color(0xFF0C111C).copy(alpha = trackBgAlpha) else Color.Black.copy(alpha = trackBgAlpha))
                .then(
                    if (liquidMode) Modifier.border(1.dp, Color.White.copy(alpha = (0.10f + 0.34f * btnFrac).coerceIn(0.10f, 0.45f)), trackShape)
                    else Modifier,
                )
                .padding((3f * scale).dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .clip(pillShape)
                    .background(
                        if (liquidMode) {
                            Brush.verticalGradient(
                                listOf(
                                    Color(0xFF3EF0A6).copy(alpha = pillBgAlpha.coerceIn(0.08f, 0.85f)),
                                    Color(0xFF22C57E).copy(alpha = (pillBgAlpha * 0.92f).coerceIn(0.08f, 0.82f)),
                                ),
                            )
                        } else {
                            Brush.verticalGradient(
                                listOf(
                                    Color(0xFF54D995).copy(alpha = pillBgAlpha.coerceIn(0f, 0.85f)),
                                    Color(0xFF54D995).copy(alpha = pillBgAlpha.coerceIn(0f, 0.85f)),
                                ),
                            )
                        },
                    )
                    .then(
                        if (liquidMode) Modifier.border(1.dp, Color.White.copy(alpha = (0.28f + 0.56f * btnFrac).coerceIn(0.24f, 0.86f)), pillShape)
                        else Modifier,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "Eco",
                    fontSize = (9.5f * scale).sp,
                    fontWeight = FontWeight.Bold,
                    color = if (pillBgAlpha > 0.42f) Color.Black else Color.White,
                )
            }
            Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.Center) {
                Text(text = "Bal", fontSize = (9.5f * scale).sp, color = Color.White.copy(alpha = 0.8f))
            }
            Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.Center) {
                Text(text = "MON+", fontSize = (9.5f * scale).sp, fontWeight = FontWeight.Bold, color = Color(0xFFFFB703))
            }
        }

        // Feature button tiles live preview (Super Resolution / Super Frame Rate / Color)
        val tileShape = RoundedCornerShape((11f * scale).dp)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy((8f * scale).dp),
        ) {
            val previewTiles = listOf(
                Triple(language.tr("Super Res", "Siêu PG"), true, Color(0xFF2D9CFF)),
                Triple(language.tr("Super FPS", "Siêu FPS"), true, Color(0xFF2D9CFF)),
                Triple(language.tr("Color", "Màu sắc"), false, Color.White),
            )
            previewTiles.forEach { (label, isOn, tint) ->
                val fillAlpha = if (isOn) {
                    if (liquidMode) 0.10f + 0.72f * btnFrac else btnFrac * 0.85f
                } else {
                    if (liquidMode) btnFrac * 0.42f else btnFrac * 0.34f
                }
                val rimAlpha = if (liquidMode) (if (isOn) 0.45f + 0.50f * btnFrac else 0.22f + 0.65f * btnFrac) else 0.18f
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height((34f * scale).dp)
                        .clip(tileShape)
                        .background(tint.copy(alpha = fillAlpha.coerceIn(0f, 0.9f)))
                        .border(1.dp, Color.White.copy(alpha = rimAlpha.coerceIn(0.12f, 0.92f)), tileShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = label,
                        fontSize = (8.5f * scale).sp,
                        fontWeight = if (isOn) FontWeight.SemiBold else FontWeight.Medium,
                        color = Color.White,
                        maxLines = 1,
                    )
                }
            }
        }

        // Refresh rate & brightness bars
        Column(verticalArrangement = Arrangement.spacedBy((9f * scale).dp)) {
            Column(verticalArrangement = Arrangement.spacedBy((5f * scale).dp)) {
                Text(
                    text = language.tr("Refresh rate", "Tốc độ làm mới"),
                    fontSize = (10.5f * scale).sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White,
                )
                Box(
                    modifier = Modifier.fillMaxWidth().height((13f * scale).dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height((4f * scale).dp)
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = 0.28f)),
                    )
                    Box(
                        modifier = Modifier
                            .size((13f * scale).dp)
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = if (liquidMode) 0.26f else 0.28f))
                            .border(2.dp, if (liquidMode) Color.White.copy(alpha = 0.92f) else Color(0xFFEAB308), CircleShape),
                    )
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy((5f * scale).dp)) {
                Text(
                    text = language.tr("Brightness", "Độ sáng"),
                    fontSize = (10.5f * scale).sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White,
                )
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height((9f * scale).dp)
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.32f)),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(0.55f)
                            .fillMaxHeight()
                            .clip(CircleShape)
                            .background(Color(0xFFEAB308)),
                    )
                }
            }
        }
    }
}

private fun DrawScope.drawLiquidGlassTint(state: SidebarAppearanceState) {
    val alpha = (state.bgOpacity / 100f).coerceIn(0f, 1f) * 0.72f
    if (alpha <= 0.005f) return
    val c1 = Color(state.tintColor1).copy(alpha = alpha)
    if (state.tintStyle == 1 && size.width > 0f && size.height > 0f) {
        val c2 = Color(state.tintColor2).copy(alpha = alpha)
        val rad = Math.toRadians(state.tintAngle.toDouble())
        val cx = size.width * 0.5f
        val cy = size.height * 0.5f
        val half = hypot(size.width.toDouble(), size.height.toDouble()).toFloat() * 0.5f
        val dx = cos(rad).toFloat() * half
        val dy = sin(rad).toFloat() * half
        drawRect(
            Brush.linearGradient(
                colors = listOf(c1, c2),
                start = Offset(cx - dx, cy - dy),
                end = Offset(cx + dx, cy + dy),
            ),
        )
    } else {
        drawRect(c1)
    }
}

private fun decodePreviewBitmap(ctx: android.content.Context, fileName: String): Bitmap? {
    return try {
        val file = File(BackdropProvider.mediaDir(ctx), fileName)
        if (!file.isFile) return null
        val path = file.absolutePath
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, opts)
        val maxDim = maxOf(opts.outWidth, opts.outHeight)
        if (maxDim <= 0) return null
        var sample = 1
        while (maxDim / sample > 1440) sample *= 2
        opts.inJustDecodeBounds = false
        opts.inSampleSize = sample
        opts.inPreferredConfig = Bitmap.Config.ARGB_8888
        BitmapFactory.decodeFile(path, opts)
    } catch (_: Throwable) {
        null
    }
}

@Composable
private fun SliderRow(
    label: String,
    valueText: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    steps: Int = 0,
    onChange: (Float) -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = label,
                style = MiuixTheme.textStyles.body2,
                color = MiuixTheme.colorScheme.onSurface,
            )
            Text(
                text = valueText,
                style = MiuixTheme.textStyles.footnote1,
                fontWeight = FontWeight.SemiBold,
                color = MiuixTheme.colorScheme.primary,
            )
        }
        Spacer(Modifier.height(6.dp))
        Slider(
            value = value.coerceIn(range.start, range.endInclusive),
            onValueChange = onChange,
            valueRange = range,
            steps = steps,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun ColorSwatchRow(
    label: String,
    swatches: List<Int>,
    selected: Int,
    onSelect: (Int) -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = label,
            style = MiuixTheme.textStyles.footnote1,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        )
        Spacer(Modifier.height(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            swatches.forEach { argb ->
                val isSelected = (argb and 0xFFFFFF) == (selected and 0xFFFFFF)
                Box(
                    modifier = Modifier
                        .size(30.dp)
                        .clip(CircleShape)
                        .background(Color(argb))
                        .border(
                            width = if (isSelected) 2.5.dp else 1.dp,
                            color = if (isSelected) MiuixTheme.colorScheme.primary
                            else MiuixTheme.colorScheme.outline,
                            shape = CircleShape,
                        )
                        .clickable { onSelect(argb) },
                )
            }
        }
    }
}
