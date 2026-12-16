package io.github.vivogameunlock

import android.content.Context
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.HorizontalDivider
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.InfiniteProgressIndicator
import top.yukonga.miuix.kmp.basic.ScrollBehavior
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Clear
import top.yukonga.miuix.kmp.icon.extended.Close
import top.yukonga.miuix.kmp.icon.extended.Delete
import top.yukonga.miuix.kmp.icon.extended.Info
import top.yukonga.miuix.kmp.icon.extended.Ok
import top.yukonga.miuix.kmp.icon.extended.Refresh
import top.yukonga.miuix.kmp.icon.extended.Search
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.preference.RadioButtonPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.preference.WindowDropdownPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.PressFeedbackType
import top.yukonga.miuix.kmp.utils.overScrollVertical
import top.yukonga.miuix.kmp.utils.scrollEndHaptic
import top.yukonga.miuix.kmp.window.WindowBottomSheet
import top.yukonga.miuix.kmp.window.WindowDialog

@Composable
fun HomeTab(
    diagnostics: ModuleDiagnostics,
    device: DeviceSummary,
    enabled: Boolean,
    bypassDevice: Boolean,
    isDark: Boolean,
    language: AppLanguage,
    contentPadding: PaddingValues,
    scrollBehavior: ScrollBehavior,
    onToggleEnabled: (Boolean) -> Unit,
    onRecheck: () -> Unit,
    onRestartGameCube: () -> Unit,
) {
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .overScrollVertical()
            .scrollEndHaptic()
            .nestedScroll(scrollBehavior.nestedScrollConnection),
        contentPadding = PaddingValues(
            top = contentPadding.calculateTopPadding() + 8.dp,
            bottom = contentPadding.calculateBottomPadding() + 24.dp,
            start = 12.dp,
            end = 12.dp,
        ),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(key = "hero") {
            HeroStatusCard(
                diagnostics = diagnostics,
                bypassDevice = bypassDevice,
                isDark = isDark,
                language = language,
                onRecheck = onRecheck,
            )
        }

        item(key = "module_section") {
            Column {
                SmallTitle(text = language.tr("Module", "Mô-đun"))
                Card(modifier = Modifier.fillMaxWidth()) {
                    SwitchPreference(
                        title = language.tr("Enable module", "Bật mô-đun"),
                        summary = language.tr(
                            "Master switch for all games",
                            "Công tắc tổng cho mọi trò chơi",
                        ),
                        checked = enabled,
                        onCheckedChange = onToggleEnabled,
                    )
                    HorizontalDivider(
                        modifier = Modifier.padding(horizontal = 16.dp),
                        color = MiuixTheme.colorScheme.dividerLine,
                    )
                    ArrowPreference(
                        title = language.tr("Restart GameCube", "Khởi động lại GameCube"),
                        summary = language.tr(
                            "Force-restart GameCube to apply new config immediately",
                            "Khởi động lại ứng dụng GameCube để nhận cấu hình mới ngay lập tức",
                        ),
                        onClick = onRestartGameCube,
                    )
                }
            }
        }

        item(key = "device_section") {
            Column {
                SmallTitle(text = language.tr("About this device", "Thông tin thiết bị"))
                Card(modifier = Modifier.fillMaxWidth()) {
                    val lsposedApiText = when {
                        diagnostics.selfHookActive && diagnostics.xposedApi > 0 ->
                            "API ${diagnostics.xposedApi}"
                        diagnostics.selfHookActive ->
                            language.tr("Active", "Đã kích hoạt")
                        diagnostics.anyTargetActive ->
                            language.tr("Hooked (target scope)", "Đã móc phạm vi")
                        else ->
                            language.tr("Not detected", "Chưa phát hiện")
                    }
                    val dexLabel = when {
                        diagnostics.dexStatus.contains("gpu=true") ->
                            language.tr("Dynamic DEX ready", "DEX động sẵn sàng")
                        diagnostics.dexStatus.isNotEmpty() -> diagnostics.dexStatus
                        bypassDevice -> language.tr("Standby (Bypass ON)", "Chờ GameCube (Bypass Bật)")
                        else -> language.tr("Pinned PD2507", "Cố định PD2507")
                    }
                    val rows = listOf(
                        language.tr("Device", "Thiết bị") to device.device,
                        language.tr("Display chip", "Chip hiển thị") to diagnostics.displayChip,
                        "Android" to device.android,
                        "Cube Unlocker" to device.appVersion,
                        "LSPosed" to lsposedApiText,
                        "DEX Resolver" to dexLabel,
                        "GameCube" to device.gameCubeVersion,
                        "GameWatch" to device.gameWatchVersion,
                    )
                    rows.forEachIndexed { index, (label, value) ->
                        DeviceInfoRow(label = label, value = value)
                        if (index < rows.lastIndex) {
                            HorizontalDivider(
                                modifier = Modifier.padding(horizontal = 16.dp),
                                color = MiuixTheme.colorScheme.dividerLine,
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HeroStatusCard(
    diagnostics: ModuleDiagnostics,
    bypassDevice: Boolean,
    isDark: Boolean,
    language: AppLanguage,
    onRecheck: () -> Unit,
) {
    val (containerColor, contentColor, badgeBg) = when (diagnostics.state) {
        ModuleHealthState.Active -> if (isDark) {
            Triple(Color(0xFF143528), Color(0xFFB5F2D2), Color(0xFF1E523E))
        } else {
            Triple(Color(0xFFE3F6EC), Color(0xFF0E5A3E), Color(0xFFC5ECD8))
        }

        ModuleHealthState.Probing -> Triple(
            MiuixTheme.colorScheme.primaryContainer,
            MiuixTheme.colorScheme.onPrimaryContainer,
            MiuixTheme.colorScheme.primary.copy(alpha = 0.16f),
        )

        ModuleHealthState.Disabled, ModuleHealthState.NeedsScopeOrReboot -> if (isDark) {
            Triple(Color(0xFF3E2E14), Color(0xFFFFDC96), Color(0xFF5A421B))
        } else {
            Triple(Color(0xFFFFF3DD), Color(0xFF7A4B00), Color(0xFFFFE2B0))
        }

        ModuleHealthState.Inactive -> Triple(
            MiuixTheme.colorScheme.errorContainer,
            MiuixTheme.colorScheme.onErrorContainer,
            MiuixTheme.colorScheme.error.copy(alpha = 0.18f),
        )
    }

    val title = when (diagnostics.state) {
        ModuleHealthState.Active -> language.tr("Module active", "Mô-đun đang hoạt động")
        ModuleHealthState.Probing -> if (diagnostics.selfHookActive) {
            language.tr("LSPosed active · Verifying scopes…", "LSPosed đã bật · Đang xác nhận…")
        } else {
            language.tr("Checking LSPosed status…", "Đang kiểm tra kết nối LSPosed…")
        }

        ModuleHealthState.Disabled -> language.tr("Module disabled", "Mô-đun đang tắt")
        ModuleHealthState.NeedsScopeOrReboot -> language.tr(
            "Reboot or check scope",
            "Cần khởi động lại hoặc kiểm tra phạm vi",
        )

        ModuleHealthState.Inactive -> language.tr("Module not active", "Mô-đun chưa kích hoạt")
    }

    val gamesLine = if (diagnostics.gamesKnown) {
        "${diagnostics.gameCount}${language.tr(" games in Ultra Game Mode", " trò chơi trong Ultra Game Mode")}"
    } else {
        language.tr("Syncing game list…", "Đang đồng bộ danh sách game…")
    }

    val detail = when (diagnostics.state) {
        ModuleHealthState.Active -> language.tr(
            "LSPosed connected. Unlocks apply to games in Ultra Game Mode.",
            "Đã kết nối LSPosed. Các mở khóa áp dụng cho trò chơi trong Chế độ siêu trò chơi.",
        )

        ModuleHealthState.Probing -> language.tr(
            "Pinging System, GameCube and GameWatch hooks…",
            "Đang kiểm tra phản hồi trực tiếp từ System, GameCube và GameWatch…",
        )

        ModuleHealthState.Disabled -> language.tr(
            "LSPosed connected. Turn on the master switch below to apply unlocks.",
            "Đã kết nối LSPosed. Bật công tắc tổng bên dưới để áp dụng.",
        )

        ModuleHealthState.NeedsScopeOrReboot -> language.tr(
            "LSPosed loaded this module, but System/GameCube haven't replied yet. Check module scope in LSPosed and reboot.",
            "LSPosed đã nạp mô-đun, nhưng System/GameCube chưa phản hồi. Hãy kiểm tra phạm vi trong LSPosed rồi khởi động lại.",
        )

        ModuleHealthState.Inactive -> language.tr(
            "Enable Cube Unlocker in LSPosed (System Framework, GameCube, GameWatch), then reboot.",
            "Hãy bật Cube Unlocker trong LSPosed (Khung hệ thống, GameCube, GameWatch) rồi khởi động lại.",
        )
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        cornerRadius = 20.dp,
        colors = CardDefaults.defaultColors(color = containerColor, contentColor = contentColor),
        insideMargin = PaddingValues(18.dp),
        pressFeedbackType = PressFeedbackType.Sink,
        onClick = onRecheck,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .background(badgeBg),
                contentAlignment = Alignment.Center,
            ) {
                if (diagnostics.state == ModuleHealthState.Probing) {
                    InfiniteProgressIndicator(
                        color = contentColor,
                        size = 24.dp,
                        strokeWidth = 2.6.dp,
                    )
                } else {
                    val icon = when (diagnostics.state) {
                        ModuleHealthState.Active -> MiuixIcons.Regular.Ok
                        ModuleHealthState.Disabled, ModuleHealthState.NeedsScopeOrReboot -> MiuixIcons.Regular.Info
                        ModuleHealthState.Inactive -> MiuixIcons.Regular.Close
                        ModuleHealthState.Probing -> MiuixIcons.Regular.Refresh
                    }
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        modifier = Modifier.size(26.dp),
                        tint = contentColor,
                    )
                }
            }

            Spacer(Modifier.width(14.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MiuixTheme.textStyles.title3,
                    fontWeight = FontWeight.Bold,
                    color = contentColor,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = gamesLine,
                    style = MiuixTheme.textStyles.body2,
                    fontWeight = FontWeight.Medium,
                    color = contentColor.copy(alpha = 0.88f),
                )
            }

            LiquidGlassIconButton(
                icon = MiuixIcons.Regular.Refresh,
                contentDescription = language.tr("Recheck LSPosed status", "Kiểm tra lại trạng thái LSPosed"),
                onClick = onRecheck,
                tint = contentColor,
                containerTint = badgeBg,
                size = 38.dp,
                backdrop = null,
            )
        }

        Spacer(Modifier.height(10.dp))

        Text(
            text = detail,
            style = MiuixTheme.textStyles.footnote1,
            color = contentColor.copy(alpha = 0.82f),
        )

        if (diagnostics.versionMismatch) {
            Spacer(Modifier.height(8.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(badgeBg)
                    .padding(horizontal = 10.dp, vertical = 6.dp),
            ) {
                Text(
                    text = language.tr(
                        "Loaded hook version (${diagnostics.mismatchedVersion}) differs from installed app. Reboot to apply update.",
                        "Phiên bản hook đang chạy (${diagnostics.mismatchedVersion}) khác bản mới cài. Khởi động lại để áp dụng.",
                    ),
                    style = MiuixTheme.textStyles.footnote2,
                    fontWeight = FontWeight.Medium,
                    color = contentColor,
                )
            }
        }

        Spacer(Modifier.height(12.dp))

        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            ScopeStatusPill(
                label = "LSPosed",
                active = diagnostics.selfHookActive,
                contentColor = contentColor,
                pillBg = badgeBg,
            )
            ScopeStatusPill(
                label = diagnostics.systemScope.label,
                active = diagnostics.systemScope.active,
                contentColor = contentColor,
                pillBg = badgeBg,
            )
            ScopeStatusPill(
                label = diagnostics.gameCubeScope.label,
                active = diagnostics.gameCubeScope.active,
                contentColor = contentColor,
                pillBg = badgeBg,
            )
            ScopeStatusPill(
                label = diagnostics.gameWatchScope.label,
                active = diagnostics.gameWatchScope.active,
                contentColor = contentColor,
                pillBg = badgeBg,
            )
            if (bypassDevice) {
                ScopeStatusPill(
                    label = "DEX Bypass",
                    active = diagnostics.dexStatus.isNotEmpty() || diagnostics.gameCubeScope.active,
                    contentColor = contentColor,
                    pillBg = badgeBg,
                )
            }
        }
    }
}

@Composable
private fun ScopeStatusPill(
    label: String,
    active: Boolean,
    contentColor: Color,
    pillBg: Color,
) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(if (active) pillBg else contentColor.copy(alpha = 0.08f))
            .padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(6.dp)
                .clip(CircleShape)
                .background(if (active) contentColor else contentColor.copy(alpha = 0.35f)),
        )
        Spacer(Modifier.width(6.dp))
        Text(
            text = label,
            style = MiuixTheme.textStyles.footnote2,
            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
            color = if (active) contentColor else contentColor.copy(alpha = 0.62f),
        )
    }
}

@Composable
private fun DeviceInfoRow(label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MiuixTheme.textStyles.body2,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            modifier = Modifier.weight(0.85f),
        )
        Spacer(Modifier.width(12.dp))
        Text(
            text = value,
            style = MiuixTheme.textStyles.body2,
            fontWeight = FontWeight.Medium,
            color = MiuixTheme.colorScheme.onSurface,
            textAlign = TextAlign.End,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1.15f),
        )
    }
}

@Composable
fun AppsTab(
    managedApps: List<AppChoice>,
    gameMembers: Set<String>,
    profiles: Map<String, GameProfile>,
    defaults: GameProfile,
    query: String,
    language: AppLanguage,
    iconCache: LruCache<String, ImageBitmap>,
    contentPadding: PaddingValues,
    scrollBehavior: ScrollBehavior,
    onQueryChange: (String) -> Unit,
    onEditProfile: (AppChoice) -> Unit,
    onRequestRemove: (AppChoice) -> Unit,
) {
    val filtered = remember(managedApps, gameMembers, query) {
        managedApps.filter { gameMembers.contains(it.pkg) && matchesAppQuery(it, query) }
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .overScrollVertical()
            .scrollEndHaptic()
            .nestedScroll(scrollBehavior.nestedScrollConnection)
            .imePadding(),
        contentPadding = PaddingValues(
            top = contentPadding.calculateTopPadding() + 8.dp,
            bottom = contentPadding.calculateBottomPadding() + 24.dp,
            start = 12.dp,
            end = 12.dp,
        ),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item(key = "search_bar") {
            SearchTextField(
                value = query,
                onValueChange = onQueryChange,
                placeholder = language.tr("Search your games", "Tìm trò chơi của bạn"),
                clearDescription = language.tr("Clear search", "Xóa tìm kiếm"),
            )
        }

        item(key = "count_header") {
            val count = gameMembers.size
            val summary = if (count > 0) {
                "$count${language.tr(" games synced", " trò chơi đã đồng bộ")}"
            } else {
                language.tr("No games yet. Add one with +.", "Chưa có trò chơi. Thêm bằng nút +.")
            }
            SmallTitle(
                text = summary,
                insideMargin = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
            )
        }

        if (filtered.isEmpty()) {
            item(key = "empty_state") {
                val message = when {
                    gameMembers.isEmpty() -> language.tr(
                        "No games yet.\nAdd a game with + after GameCube syncs.",
                        "Chưa có trò chơi.\nThêm trò chơi bằng nút + sau khi GameCube đồng bộ.",
                    )

                    managedApps.isEmpty() -> language.tr(
                        "Loading games…",
                        "Đang tải trò chơi…",
                    )

                    else -> language.tr(
                        "No matching games.\nTry another name or package name.",
                        "Không tìm thấy trò chơi.\nThử tên hoặc tên gói ứng dụng khác.",
                    )
                }
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    insideMargin = PaddingValues(horizontal = 20.dp, vertical = 32.dp),
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        if (gameMembers.isNotEmpty() && managedApps.isEmpty()) {
                            InfiniteProgressIndicator(size = 24.dp)
                            Spacer(Modifier.height(12.dp))
                        }
                        Text(
                            text = message,
                            style = MiuixTheme.textStyles.body2,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            }
        } else {
            items(items = filtered, key = { it.pkg }) { app ->
                val profile = profiles[app.pkg] ?: defaults
                ManagedGameCard(
                    app = app,
                    profile = profile,
                    language = language,
                    iconCache = iconCache,
                    onClick = { onEditProfile(app) },
                    onRemove = { onRequestRemove(app) },
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ManagedGameCard(
    app: AppChoice,
    profile: GameProfile,
    language: AppLanguage,
    iconCache: LruCache<String, ImageBitmap>,
    onClick: () -> Unit,
    onRemove: () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        insideMargin = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
        pressFeedbackType = PressFeedbackType.Sink,
        onClick = onClick,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AppIcon(pkg = app.pkg, size = 46.dp, iconCache = iconCache)
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = app.name,
                    style = MiuixTheme.textStyles.headline2,
                    fontWeight = FontWeight.SemiBold,
                    color = MiuixTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = app.pkg,
                    style = MiuixTheme.textStyles.footnote1,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(7.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    FeatureBadge(
                        text = if (profile.memc) "MEMC ${profile.targetFps} FPS" else "MEMC ${language.tr("Off", "Tắt")}",
                        active = profile.memc,
                    )
                    FeatureBadge(text = "VSR", active = profile.vsr)
                    FeatureBadge(text = "GPU", active = profile.gpuControl)
                    FeatureBadge(text = "Monster+", active = profile.monsterPlus)
                    FeatureBadge(text = "144Hz/Q2", active = profile.display)
                    FeatureBadge(text = language.tr("Tools", "Công cụ"), active = profile.tools)
                    if (profile.refreshHz > 0) {
                        FeatureBadge(text = "RRM ${profile.refreshHz}Hz", active = true)
                    }
                }
            }
            Spacer(Modifier.width(4.dp))
            IconButton(
                onClick = onRemove,
                modifier = Modifier.size(40.dp),
            ) {
                Icon(
                    imageVector = MiuixIcons.Regular.Delete,
                    contentDescription = "${language.tr("Remove", "Xóa")} ${app.name}",
                    modifier = Modifier.size(20.dp),
                    tint = MiuixTheme.colorScheme.onSurfaceVariantActions,
                )
            }
        }
    }
}

@Composable
private fun FeatureBadge(text: String, active: Boolean) {
    val bg = if (active) {
        MiuixTheme.colorScheme.primaryContainer
    } else {
        MiuixTheme.colorScheme.surfaceContainerHigh
    }
    val fg = if (active) {
        MiuixTheme.colorScheme.onPrimaryContainer
    } else {
        MiuixTheme.colorScheme.onSurfaceVariantSummary
    }
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(bg)
            .padding(horizontal = 8.dp, vertical = 3.dp),
    ) {
        Text(
            text = text,
            style = MiuixTheme.textStyles.footnote2,
            fontWeight = FontWeight.Medium,
            color = fg,
        )
    }
}

@Composable
fun SettingsTab(
    defaults: GlobalDefaults,
    appearance: SidebarAppearanceState,
    themeMode: ThemeMode,
    language: AppLanguage,
    contentPadding: PaddingValues,
    scrollBehavior: ScrollBehavior,
    onToggleFlag: (String, Boolean) -> Unit,
    onSelectTargetFps: (Int) -> Unit,
    onOpenSidebarAppearance: () -> Unit,
    onSelectFpsCounterMode: (Int) -> Unit,
    onSelectRrmGlobalHz: (Int) -> Unit,
    onSelectRrmPriority: (Int) -> Unit,
    onSelectThemeMode: (ThemeMode) -> Unit,
    onSelectLanguage: (AppLanguage) -> Unit,
    onRestartGameCube: () -> Unit,
) {
    val fpsLabels = remember {
        listOf("30 → 60 FPS", "45 → 90 FPS", "60 → 120 FPS", "72 → 144 FPS")
    }
    val fpsCounterLabels = remember(language) {
        listOf(
            language.tr("System default", "Theo hệ thống"),
            language.tr("Always show", "Luôn hiển thị"),
            language.tr("Always hide", "Luôn ẩn"),
        )
    }
    val rrmHzLabels = remember(language) {
        listOf(
            language.tr("Automatic (system)", "Tự động (hệ thống)"),
            "60 Hz",
            "90 Hz",
            "120 Hz",
            "144 Hz",
        )
    }
    val rrmTierLabels = remember(language) {
        listOf(
            "Tier 1 · Interaction (70015)",
            "Tier 2 · AppRequest (80008)",
            "Tier 3 · WindowPreferred (80025)",
            "Tier 4 · Video (80035)",
            "Tier 5 · GameSDK (80050)",
            "Tier 6 · Power (90040)",
            "Tier 7 · Animation (100060)",
            language.tr("Tier 8 · Recommended / DC Dimming (104999)", "Tier 8 · Khuyên dùng / giữ DC Dimming (104999)"),
            language.tr("Tier 9 · Absolute Max (105100)", "Tier 9 · Tối đa tuyệt đối (105100)"),
        )
    }
    val themeLabels = remember(language) {
        listOf(
            language.tr("System default", "Theo hệ thống"),
            language.tr("Light", "Sáng"),
            language.tr("Dark", "Tối"),
        )
    }
    val languageLabels = remember { listOf("English", "Tiếng Việt") }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .overScrollVertical()
            .scrollEndHaptic()
            .nestedScroll(scrollBehavior.nestedScrollConnection),
        contentPadding = PaddingValues(
            top = contentPadding.calculateTopPadding() + 8.dp,
            bottom = contentPadding.calculateBottomPadding() + 24.dp,
            start = 12.dp,
            end = 12.dp,
        ),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(key = "sidebar_customization_card") {
            Column {
                SmallTitle(text = language.tr("Sidebar customization", "Tùy biến Sidebar GameCube"))
                Card(modifier = Modifier.fillMaxWidth()) {
                    ArrowPreference(
                        title = language.tr("Sidebar appearance", "Giao diện Sidebar"),
                        summary = appearance.summary(language),
                        onClick = onOpenSidebarAppearance,
                    )
                    HorizontalDivider(
                        modifier = Modifier.padding(horizontal = 16.dp),
                        color = MiuixTheme.colorScheme.dividerLine,
                    )
                    SwitchPreference(
                        title = language.tr("Hide Game Center", "Ẩn Game Center"),
                        summary = language.tr(
                            "Hide the embedded Game Center tab in the sidebar dock",
                            "Ẩn nút Trung tâm trò chơi khỏi thanh dock bên trái",
                        ),
                        checked = defaults.hideGameCenter,
                        onCheckedChange = { onToggleFlag("hide_game_center", it) },
                    )
                    HorizontalDivider(
                        modifier = Modifier.padding(horizontal = 16.dp),
                        color = MiuixTheme.colorScheme.dividerLine,
                    )
                    WindowDropdownPreference(
                        title = language.tr("FPS counter", "Bộ đếm FPS"),
                        summary = language.tr(
                            "Force show or hide the sidebar FPS readout",
                            "Ép hiển thị hoặc ẩn chỉ số FPS trong bảng trạng thái",
                        ),
                        items = fpsCounterLabels,
                        selectedIndex = defaults.fpsCounterMode,
                        onSelectedIndexChange = onSelectFpsCounterMode,
                    )
                    HorizontalDivider(
                        modifier = Modifier.padding(horizontal = 16.dp),
                        color = MiuixTheme.colorScheme.dividerLine,
                    )
                    SwitchPreference(
                        title = language.tr("Extra performance stats", "Thông số hiệu suất mở rộng"),
                        summary = language.tr(
                            "Show CPU%, GPU%, RAM, and board/battery temps in Performance panel",
                            "Hiển thị %CPU, %GPU, RAM và nhiệt độ bo/pin trong Bảng hiệu suất",
                        ),
                        checked = defaults.perfExtraStats,
                        onCheckedChange = { onToggleFlag("perf_extra_stats", it) },
                    )
                    HorizontalDivider(
                        modifier = Modifier.padding(horizontal = 16.dp),
                        color = MiuixTheme.colorScheme.dividerLine,
                    )
                    ArrowPreference(
                        title = language.tr("Restart GameCube", "Khởi động lại GameCube"),
                        summary = language.tr(
                            "Force-restart GameCube to reload sidebar & config immediately",
                            "Khởi động lại GameCube để áp dụng giao diện và cấu hình mới ngay lập tức",
                        ),
                        onClick = onRestartGameCube,
                    )
                }
            }
        }

        item(key = "rrm_card") {
            Column {
                SmallTitle(text = language.tr("Refresh rate lock (RRM)", "Khóa tần số quét RRM"))
                Card(modifier = Modifier.fillMaxWidth()) {
                    WindowDropdownPreference(
                        title = language.tr("System-wide refresh rate", "Tần số quét toàn hệ thống"),
                        summary = language.tr(
                            "Locks via system_server RefreshRateAdjuster; per-game overrides in Apps tab",
                            "Khóa qua RefreshRateAdjuster trong system_server; có thể chỉnh riêng từng game ở tab Ứng dụng",
                        ),
                        items = rrmHzLabels,
                        selectedIndex = rrmHzIndex(defaults.rrmGlobalHz),
                        onSelectedIndexChange = { idx ->
                            onSelectRrmGlobalHz(RRM_HZ_OPTIONS.getOrElse(idx) { 0 })
                        },
                    )
                    HorizontalDivider(
                        modifier = Modifier.padding(horizontal = 16.dp),
                        color = MiuixTheme.colorScheme.dividerLine,
                    )
                    WindowDropdownPreference(
                        title = language.tr("RRM priority tier", "Cấp ưu tiên RRM"),
                        summary = language.tr(
                            "Tier 8 keeps DC dimming; Tier 9 overrides thermal & FixRate",
                            "Tier 8 giữ DC Dimming; Tier 9 ghi đè mọi giới hạn kể cả nhiệt & FixRate",
                        ),
                        items = rrmTierLabels,
                        selectedIndex = (defaults.rrmPriority - 1).coerceIn(0, 8),
                        onSelectedIndexChange = { idx -> onSelectRrmPriority(idx + 1) },
                    )
                }
            }
        }

        item(key = "defaults_card") {
            Column {
                SmallTitle(text = language.tr("Defaults for new games", "Mặc định cho trò chơi mới"))
                Card(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = language.tr(
                            "Copied when adding a game. Existing game profiles stay unchanged.",
                            "Sao chép khi thêm trò chơi. Không thay đổi profile trò chơi đã có.",
                        ),
                        style = MiuixTheme.textStyles.footnote1,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 4.dp),
                    )
                    SwitchPreference(
                        title = language.tr("Default frame interpolation", "Nội suy mặc định"),
                        summary = "MEMC (60 / 90 / 120 / 144 FPS)",
                        checked = defaults.memc,
                        onCheckedChange = { onToggleFlag("memc", it) },
                    )
                    HorizontalDivider(
                        modifier = Modifier.padding(horizontal = 16.dp),
                        color = MiuixTheme.colorScheme.dividerLine,
                    )
                    SwitchPreference(
                        title = language.tr("Default super resolution", "Siêu độ phân giải mặc định"),
                        summary = "VSR",
                        checked = defaults.vsr,
                        onCheckedChange = { onToggleFlag("vsr", it) },
                    )
                    HorizontalDivider(
                        modifier = Modifier.padding(horizontal = 16.dp),
                        color = MiuixTheme.colorScheme.dividerLine,
                    )
                    SwitchPreference(
                        title = language.tr("GPU driver control & panel", "Tùy chọn GPU & Bảng điều khiển GPU"),
                        summary = language.tr(
                            "Unlock in-game GpuPanelView (Adreno/MediaTek), AutoVRS/AIVRS & profile saving",
                            "Mở khóa GpuPanelView trong game (Adreno/MediaTek), AutoVRS/AIVRS và sửa lỗi lưu cấu hình",
                        ),
                        checked = defaults.gpuControl,
                        onCheckedChange = { onToggleFlag("gpu_control", it) },
                    )
                    HorizontalDivider(
                        modifier = Modifier.padding(horizontal = 16.dp),
                        color = MiuixTheme.colorScheme.dividerLine,
                    )
                    SwitchPreference(
                        title = language.tr("Monster+ (no cooling clip)", "Monster+ không cần sò lạnh"),
                        summary = language.tr(
                            "Unlock Monster+ mode in performance panel without OEM back-clip cooler",
                            "Mở chế độ Monster+ trong bảng hiệu suất mà không cần gắn sò lạnh OEM",
                        ),
                        checked = defaults.monsterPlus,
                        onCheckedChange = { onToggleFlag("monster_plus", it) },
                    )
                    HorizontalDivider(
                        modifier = Modifier.padding(horizontal = 16.dp),
                        color = MiuixTheme.colorScheme.dividerLine,
                    )
                    SwitchPreference(
                        title = language.tr("Display & filter unlock", "Mở khóa màn hình & bộ lọc"),
                        summary = language.tr(
                            "90/144Hz refresh rate, private 144Hz, Q2 Light Reconstruction & PQ Enhance",
                            "Tần số quét 90/144Hz thực, bộ lọc Ánh sáng Q2 & Nguyên bản",
                        ),
                        checked = defaults.display,
                        onCheckedChange = { onToggleFlag("display", it) },
                    )
                    HorizontalDivider(
                        modifier = Modifier.padding(horizontal = 16.dp),
                        color = MiuixTheme.colorScheme.dividerLine,
                    )
                    SwitchPreference(
                        title = language.tr("Sidebar & touch/audio tools", "Công cụ sidebar, cảm ứng & âm thanh"),
                        summary = language.tr(
                            "Super Touch (VsyncImd), Super Gyro, swipe/joystick & 300Hz+ touch, Esports, AI voice, EQ, 4D",
                            "Cảm ứng siêu nhạy, Siêu Gyro, nhạy vuốt/joystick & lấy mẫu tối đa, Esports, đổi giọng AI, EQ, 4D",
                        ),
                        checked = defaults.tools,
                        onCheckedChange = { onToggleFlag("tools", it) },
                    )
                }
            }
        }

        item(key = "fps_card") {
            Column {
                SmallTitle(text = language.tr("Default frame rate", "Khung hình mặc định"))
                Card(modifier = Modifier.fillMaxWidth()) {
                    WindowDropdownPreference(
                        title = language.tr("Target frame rate", "Khung hình mục tiêu"),
                        summary = language.tr("For newly added games", "Dành cho trò chơi thêm mới"),
                        items = fpsLabels,
                        selectedIndex = fpsIndex(defaults.targetFps),
                        onSelectedIndexChange = { index ->
                            onSelectTargetFps(FPS_OPTIONS.getOrElse(index) { 120 })
                        },
                    )
                }
            }
        }

        item(key = "compatibility_card") {
            Column {
                SmallTitle(text = language.tr("Device compatibility", "Tương thích đa thiết bị"))
                Card(modifier = Modifier.fillMaxWidth()) {
                    SwitchPreference(
                        title = language.tr("All-device Bypass Mode", "Chế độ Bypass đa thiết bị"),
                        summary = language.tr(
                            "Skip PD2507 model/fingerprint lock and resolve GameCube hooks dynamically via DEX scanner across Vivo/iQOO ROMs",
                            "Bỏ khóa model/ROM PD2507 và tự dò hook GameCube động qua bộ quét DEX trên mọi máy/ROM Vivo & iQOO",
                        ),
                        checked = defaults.bypassDevice,
                        onCheckedChange = { onToggleFlag("bypass_device", it) },
                    )
                }
            }
        }

        item(key = "appearance_card") {
            Column {
                SmallTitle(text = language.tr("Appearance & language", "Giao diện & ngôn ngữ"))
                Card(modifier = Modifier.fillMaxWidth()) {
                    WindowDropdownPreference(
                        title = language.tr("Appearance", "Giao diện"),
                        items = themeLabels,
                        selectedIndex = themeMode.ordinal,
                        onSelectedIndexChange = { index ->
                            onSelectThemeMode(ThemeMode.entries.getOrElse(index) { ThemeMode.System })
                        },
                    )
                    HorizontalDivider(
                        modifier = Modifier.padding(horizontal = 16.dp),
                        color = MiuixTheme.colorScheme.dividerLine,
                    )
                    WindowDropdownPreference(
                        title = language.tr("Language", "Ngôn ngữ"),
                        items = languageLabels,
                        selectedIndex = if (language == AppLanguage.Vi) 1 else 0,
                        onSelectedIndexChange = { index ->
                            onSelectLanguage(if (index == 1) AppLanguage.Vi else AppLanguage.En)
                        },
                    )
                }
            }
        }
    }
}

@Composable
fun ThemePickerDialog(
    show: Boolean,
    currentMode: ThemeMode,
    language: AppLanguage,
    onSelect: (ThemeMode) -> Unit,
    onDismiss: () -> Unit,
) {
    val options = listOf(
        ThemeMode.System to language.tr("System default", "Theo hệ thống"),
        ThemeMode.Light to language.tr("Light", "Sáng"),
        ThemeMode.Dark to language.tr("Dark", "Tối"),
    )
    WindowDialog(
        show = show,
        title = language.tr("Appearance", "Giao diện"),
        onDismissRequest = onDismiss,
    ) {
        Column {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.defaultColors(color = MiuixTheme.colorScheme.surfaceContainer),
            ) {
                options.forEachIndexed { index, (mode, label) ->
                    RadioButtonPreference(
                        title = label,
                        selected = currentMode == mode,
                        onClick = {
                            onSelect(mode)
                            onDismiss()
                        },
                    )
                    if (index < options.lastIndex) {
                        HorizontalDivider(
                            modifier = Modifier.padding(horizontal = 16.dp),
                            color = MiuixTheme.colorScheme.dividerLine,
                        )
                    }
                }
            }
            Spacer(Modifier.height(14.dp))
            LiquidGlassButton(
                text = language.tr("Cancel", "Hủy"),
                onClick = onDismiss,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
fun LanguagePickerDialog(
    show: Boolean,
    currentLanguage: AppLanguage,
    onSelect: (AppLanguage) -> Unit,
    onDismiss: () -> Unit,
) {
    val options = listOf(
        AppLanguage.En to "English",
        AppLanguage.Vi to "Tiếng Việt",
    )
    WindowDialog(
        show = show,
        title = currentLanguage.tr("Language", "Ngôn ngữ"),
        onDismissRequest = onDismiss,
    ) {
        Column {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.defaultColors(color = MiuixTheme.colorScheme.surfaceContainer),
            ) {
                options.forEachIndexed { index, (lang, label) ->
                    RadioButtonPreference(
                        title = label,
                        selected = currentLanguage == lang,
                        onClick = {
                            onSelect(lang)
                            onDismiss()
                        },
                    )
                    if (index < options.lastIndex) {
                        HorizontalDivider(
                            modifier = Modifier.padding(horizontal = 16.dp),
                            color = MiuixTheme.colorScheme.dividerLine,
                        )
                    }
                }
            }
            Spacer(Modifier.height(14.dp))
            LiquidGlassButton(
                text = currentLanguage.tr("Cancel", "Hủy"),
                onClick = onDismiss,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
fun ProfileEditorSheet(
    app: AppChoice?,
    initialProfile: GameProfile,
    language: AppLanguage,
    onSave: (String, GameProfile) -> Unit,
    onDismiss: () -> Unit,
) {
    var memc by remember(app?.pkg, initialProfile) { mutableStateOf(initialProfile.memc) }
    var vsr by remember(app?.pkg, initialProfile) { mutableStateOf(initialProfile.vsr) }
    var display by remember(app?.pkg, initialProfile) { mutableStateOf(initialProfile.display) }
    var gpuControl by remember(app?.pkg, initialProfile) { mutableStateOf(initialProfile.gpuControl) }
    var monsterPlus by remember(app?.pkg, initialProfile) { mutableStateOf(initialProfile.monsterPlus) }
    var tools by remember(app?.pkg, initialProfile) { mutableStateOf(initialProfile.tools) }
    var targetFps by remember(app?.pkg, initialProfile) { mutableIntStateOf(initialProfile.targetFps) }
    var refreshHz by remember(app?.pkg, initialProfile) { mutableIntStateOf(initialProfile.refreshHz) }

    WindowBottomSheet(
        show = app != null,
        title = app?.name.orEmpty(),
        onDismissRequest = onDismiss,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 580.dp)
                .verticalScroll(rememberScrollState())
                .overScrollVertical()
                .padding(bottom = 16.dp),
        ) {
            if (app != null) {
                Text(
                    text = app.pkg,
                    style = MiuixTheme.textStyles.footnote1,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    modifier = Modifier.padding(bottom = 12.dp),
                )
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.defaultColors(color = MiuixTheme.colorScheme.surfaceContainer),
                ) {
                    SwitchPreference(
                        title = "MEMC",
                        checked = memc,
                        onCheckedChange = { memc = it },
                    )
                    HorizontalDivider(
                        modifier = Modifier.padding(horizontal = 16.dp),
                        color = MiuixTheme.colorScheme.dividerLine,
                    )
                    SwitchPreference(
                        title = "VSR",
                        checked = vsr,
                        onCheckedChange = { vsr = it },
                    )
                    HorizontalDivider(
                        modifier = Modifier.padding(horizontal = 16.dp),
                        color = MiuixTheme.colorScheme.dividerLine,
                    )
                    SwitchPreference(
                        title = language.tr(
                            "GPU driver control & AutoVRS",
                            "Tùy chọn GPU & AutoVRS",
                        ),
                        checked = gpuControl,
                        onCheckedChange = { gpuControl = it },
                    )
                    HorizontalDivider(
                        modifier = Modifier.padding(horizontal = 16.dp),
                        color = MiuixTheme.colorScheme.dividerLine,
                    )
                    SwitchPreference(
                        title = language.tr(
                            "Monster+ (no cooler)",
                            "Monster+ (không cần sò lạnh)",
                        ),
                        checked = monsterPlus,
                        onCheckedChange = { monsterPlus = it },
                    )
                    HorizontalDivider(
                        modifier = Modifier.padding(horizontal = 16.dp),
                        color = MiuixTheme.colorScheme.dividerLine,
                    )
                    SwitchPreference(
                        title = language.tr(
                            "Display & filter (90/144Hz, Q2)",
                            "Màn hình & bộ lọc (90/144Hz, Q2)",
                        ),
                        checked = display,
                        onCheckedChange = { display = it },
                    )
                    HorizontalDivider(
                        modifier = Modifier.padding(horizontal = 16.dp),
                        color = MiuixTheme.colorScheme.dividerLine,
                    )
                    SwitchPreference(
                        title = language.tr(
                            "Sidebar, touch & audio tools",
                            "Công cụ sidebar, cảm ứng & âm thanh",
                        ),
                        checked = tools,
                        onCheckedChange = { tools = it },
                    )
                }

                Spacer(Modifier.height(14.dp))

                Text(
                    text = language.tr("Target MEMC frame rate", "Khung hình nội suy MEMC"),
                    style = MiuixTheme.textStyles.footnote1,
                    fontWeight = FontWeight.Medium,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 6.dp),
                )

                LiquidGlassSegmentedBar(
                    options = FPS_OPTIONS.map { fps -> "$fps FPS" },
                    selectedIndex = fpsIndex(targetFps),
                    onSelect = { idx -> targetFps = FPS_OPTIONS.getOrElse(idx) { 120 } },
                    height = 40.dp,
                )

                Spacer(Modifier.height(12.dp))

                Text(
                    text = language.tr("Per-game RRM refresh rate", "Khóa tần số quét RRM riêng"),
                    style = MiuixTheme.textStyles.footnote1,
                    fontWeight = FontWeight.Medium,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 6.dp),
                )

                LiquidGlassSegmentedBar(
                    options = RRM_HZ_OPTIONS.map { hz ->
                        if (hz == 0) language.tr("Auto", "Tự động") else "${hz}Hz"
                    },
                    selectedIndex = rrmHzIndex(refreshHz),
                    onSelect = { idx -> refreshHz = RRM_HZ_OPTIONS.getOrElse(idx) { 0 } },
                    height = 38.dp,
                )

                Spacer(Modifier.height(18.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    LiquidGlassButton(
                        text = language.tr("Cancel", "Hủy"),
                        onClick = onDismiss,
                        modifier = Modifier.weight(1f),
                    )
                    LiquidGlassButton(
                        text = language.tr("Save", "Lưu"),
                        onClick = {
                            onSave(
                                app.pkg,
                                GameProfile(
                                    memc = memc,
                                    vsr = vsr,
                                    display = display,
                                    tools = tools,
                                    gpuControl = gpuControl,
                                    monsterPlus = monsterPlus,
                                    targetFps = targetFps,
                                    refreshHz = refreshHz,
                                ),
                            )
                        },
                        modifier = Modifier.weight(1f),
                        primary = true,
                    )
                }
            }
        }
    }
}

@Composable
fun RemoveGameDialog(
    app: AppChoice?,
    language: AppLanguage,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    WindowDialog(
        show = app != null,
        title = language.tr("Remove game", "Xóa trò chơi"),
        summary = app?.let {
            language.tr(
                "Remove from GameCube? Profile will be kept.\n${it.name}",
                "Xóa khỏi GameCube? Profile vẫn được giữ.\n${it.name}",
            )
        },
        onDismissRequest = onDismiss,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            LiquidGlassButton(
                text = language.tr("Cancel", "Hủy"),
                onClick = onDismiss,
                modifier = Modifier.weight(1f),
            )
            LiquidGlassButton(
                text = language.tr("Remove", "Xóa"),
                onClick = {
                    if (app != null) onConfirm(app.pkg)
                    onDismiss()
                },
                modifier = Modifier.weight(1f),
                destructive = true,
            )
        }
    }
}

@Composable
fun AppPickerSheet(
    show: Boolean,
    existingMembers: Set<String>,
    language: AppLanguage,
    iconCache: LruCache<String, ImageBitmap>,
    onPick: (AppChoice) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    var searchQuery by remember(show) { mutableStateOf("") }
    var loading by remember(show) { mutableStateOf(false) }
    var loadError by remember(show) { mutableStateOf<String?>(null) }
    var candidates by remember(show) { mutableStateOf<List<AppChoice>>(emptyList()) }

    LaunchedEffect(show, existingMembers, language) {
        if (!show) return@LaunchedEffect
        loading = true
        loadError = null
        try {
            candidates = withContext(Dispatchers.IO) {
                loadInstallableUserApps(context, existingMembers, language)
            }
        } catch (error: RuntimeException) {
            loadError = error.message ?: error.javaClass.simpleName
            candidates = emptyList()
        } finally {
            loading = false
        }
    }

    val filtered = remember(candidates, searchQuery) {
        candidates.filter { matchesAppQuery(it, searchQuery) }
    }

    WindowBottomSheet(
        show = show,
        title = language.tr("Add game", "Thêm trò chơi"),
        onDismissRequest = onDismiss,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .imePadding()
                .padding(bottom = 14.dp),
        ) {
            SearchTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                placeholder = language.tr("Search installed apps", "Tìm ứng dụng đã cài"),
                clearDescription = language.tr("Clear search", "Xóa tìm kiếm"),
                enabled = !loading && loadError == null,
            )
            Spacer(Modifier.height(10.dp))

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 220.dp, max = 420.dp),
                contentAlignment = Alignment.Center,
            ) {
                when {
                    loading -> {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            InfiniteProgressIndicator(size = 26.dp)
                            Spacer(Modifier.height(10.dp))
                            Text(
                                text = language.tr("Loading installed apps…", "Đang tải ứng dụng đã cài…"),
                                style = MiuixTheme.textStyles.body2,
                                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                            )
                        }
                    }

                    loadError != null -> {
                        Text(
                            text = "${language.tr("Could not load apps: ", "Không tải được ứng dụng: ")}$loadError",
                            style = MiuixTheme.textStyles.body2,
                            color = MiuixTheme.colorScheme.error,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.padding(16.dp),
                        )
                    }

                    filtered.isEmpty() -> {
                        Text(
                            text = if (candidates.isEmpty()) {
                                language.tr("No more apps available to add.", "Không còn ứng dụng có thể thêm.")
                            } else {
                                language.tr(
                                    "No matching apps. Try a name or package name.",
                                    "Không tìm thấy ứng dụng. Thử tên hoặc tên gói.",
                                )
                            },
                            style = MiuixTheme.textStyles.body2,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.padding(16.dp),
                        )
                    }

                    else -> {
                        Card(
                            modifier = Modifier.fillMaxSize(),
                            colors = CardDefaults.defaultColors(color = MiuixTheme.colorScheme.surfaceContainer),
                        ) {
                            LazyColumn(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .overScrollVertical(),
                            ) {
                                items(items = filtered, key = { it.pkg }) { app ->
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable { onPick(app) }
                                            .padding(horizontal = 14.dp, vertical = 11.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        AppIcon(pkg = app.pkg, size = 40.dp, iconCache = iconCache)
                                        Spacer(Modifier.width(12.dp))
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = app.name,
                                                style = MiuixTheme.textStyles.body1,
                                                fontWeight = FontWeight.Medium,
                                                color = MiuixTheme.colorScheme.onSurface,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                            Text(
                                                text = app.pkg,
                                                style = MiuixTheme.textStyles.footnote1,
                                                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                    }
                                    HorizontalDivider(
                                        modifier = Modifier.padding(horizontal = 14.dp),
                                        color = MiuixTheme.colorScheme.dividerLine,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun ErrorDialog(
    message: String?,
    onDismiss: () -> Unit,
) {
    WindowDialog(
        show = message != null,
        title = "GameCube",
        summary = message.orEmpty(),
        onDismissRequest = onDismiss,
    ) {
        LiquidGlassButton(
            text = "OK",
            onClick = onDismiss,
            modifier = Modifier.fillMaxWidth(),
            primary = true,
        )
    }
}

@Composable
private fun SearchTextField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    clearDescription: String,
    enabled: Boolean = true,
) {
    TextField(
        value = value,
        onValueChange = onValueChange,
        modifier = Modifier.fillMaxWidth(),
        label = placeholder,
        useLabelAsPlaceholder = true,
        enabled = enabled,
        singleLine = true,
        keyboardOptions = KeyboardOptions(
            autoCorrectEnabled = false,
            imeAction = ImeAction.Search,
        ),
        leadingIcon = {
            Icon(
                imageVector = MiuixIcons.Regular.Search,
                contentDescription = null,
                modifier = Modifier
                    .padding(start = 12.dp, end = 4.dp)
                    .size(20.dp),
                tint = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
        },
        trailingIcon = if (value.isNotEmpty()) {
            {
                IconButton(
                    onClick = { onValueChange("") },
                    modifier = Modifier.size(36.dp),
                ) {
                    Icon(
                        imageVector = MiuixIcons.Regular.Clear,
                        contentDescription = clearDescription,
                        modifier = Modifier.size(18.dp),
                        tint = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )
                }
            }
        } else {
            null
        },
    )
}

@Composable
private fun AppIcon(
    pkg: String,
    size: Dp,
    iconCache: LruCache<String, ImageBitmap>,
) {
    val context: Context = LocalContext.current
    val sizePx = with(LocalDensity.current) { size.roundToPx().coerceAtLeast(32) }
    var bitmap by remember(pkg) { mutableStateOf(iconCache.get(pkg)) }

    LaunchedEffect(pkg, sizePx) {
        if (bitmap == null) {
            val loaded = withContext(Dispatchers.IO) {
                loadAppIconBitmap(context.packageManager, pkg, sizePx)
            }
            iconCache.put(pkg, loaded)
            bitmap = loaded
        }
    }

    val current = bitmap
    if (current != null) {
        Image(
            bitmap = current,
            contentDescription = null,
            modifier = Modifier
                .size(size)
                .clip(RoundedCornerShape(12.dp)),
        )
    } else {
        Box(
            modifier = Modifier
                .size(size)
                .clip(RoundedCornerShape(12.dp))
                .background(MiuixTheme.colorScheme.surfaceContainerHigh),
        )
    }
}
