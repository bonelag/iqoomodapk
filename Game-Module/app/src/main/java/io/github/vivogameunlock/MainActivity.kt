package io.github.vivogameunlock

import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.util.LruCache
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SnackbarHost
import top.yukonga.miuix.kmp.basic.SnackbarHostState
import top.yukonga.miuix.kmp.basic.TopAppBar
import top.yukonga.miuix.kmp.basic.rememberTopAppBarState
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Add
import top.yukonga.miuix.kmp.icon.extended.GridView
import top.yukonga.miuix.kmp.icon.extended.Home
import top.yukonga.miuix.kmp.icon.extended.Refresh
import top.yukonga.miuix.kmp.icon.extended.Settings
import top.yukonga.miuix.kmp.icon.extended.Theme
import top.yukonga.miuix.kmp.icon.extended.Translate
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.ThemeController
import java.util.UUID

class MainActivity : ComponentActivity() {
    private lateinit var prefs: SharedPreferences
    private lateinit var runtime: SharedPreferences
    private val iconCache = LruCache<String, ImageBitmap>(100)

    private var themeModeState by mutableStateOf(ThemeMode.System)
    private var languageState by mutableStateOf(AppLanguage.En)
    private var defaultsState by mutableStateOf(
        GlobalDefaults(
            enabled = true,
            memc = true,
            vsr = true,
            display = true,
            tools = true,
            gpuControl = true,
            monsterPlus = true,
            targetFps = 120,
            bypassDevice = true,
            hideGameCenter = true,
            perfExtraStats = true,
            fpsCounterMode = 0,
            rrmGlobalHz = 0,
            rrmPriority = 8,
        ),
    )
    private var appearanceState by mutableStateOf(SidebarAppearanceState())
    private var profilesState by mutableStateOf<Map<String, GameProfile>>(emptyMap())
    private var gameMembersState by mutableStateOf<Set<String>>(emptySet())
    private var runtimeTickState by mutableLongStateOf(0L)
    private var probeSequenceState by mutableIntStateOf(0)
    private var probingState by mutableStateOf(false)
    private var pendingCommandState by mutableStateOf<PendingCommand?>(null)
    private var errorDialogMessage by mutableStateOf<String?>(null)
    private var snackbarMessage by mutableStateOf<Pair<Long, String>?>(null)

    private var pendingBackdropSlot: String = "main"

    private val mediaPickerLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        if (uri != null) handlePickedBackdrop(uri, pendingBackdropSlot)
    }

    private val statusListener = Runnable {
        if (!isFinishing && !isDestroyed) {
            syncFromStorage(allowClearProbing = true)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)

        prefs = ConfigStore.preferences(this)
        runtime = runtimePrefs(this)
        themeModeState = ThemeMode.fromPrefs(prefs)
        languageState = AppLanguage.fromPrefs(prefs)
        syncFromStorage(allowClearProbing = false)

        // Publish current config with foreground ping so hooked scopes acknowledge immediately.
        ConfigStore.publish(this)

        setContent {
            CubeUnlockerApp()
        }
    }

    override fun onStart() {
        super.onStart()
        RuntimeStatusBus.addListener(statusListener)
    }

    override fun onResume() {
        super.onResume()
        triggerActiveProbe(showFeedback = false)
    }

    override fun onStop() {
        RuntimeStatusBus.removeListener(statusListener)
        super.onStop()
    }

    private fun triggerActiveProbe(showFeedback: Boolean) {
        syncFromStorage(allowClearProbing = false)
        val deviceSummary = loadDeviceSummary(this, languageState)
        val snapshot = readDiagnostics(this, prefs, runtime, deviceSummary.appVersionName, probing = false)
        val alreadyConnected = snapshot.systemScope.active || (snapshot.selfHookActive && snapshot.anyTargetActive)
        if (!alreadyConnected || showFeedback) {
            probingState = true
            probeSequenceState += 1
        }
        ConfigStore.ping(this)
        sendGameCommand("list", "", feedback = false)
        if (showFeedback) {
            emitSnackbar(
                languageState.tr(
                    "Checking LSPosed & GameCube status…",
                    "Đang kiểm tra kết nối LSPosed & GameCube…",
                ),
            )
        }
    }

    private fun syncFromStorage(allowClearProbing: Boolean) {
        defaultsState = readGlobalDefaults(prefs)
        appearanceState = SidebarAppearanceState.fromPrefs(prefs)
        profilesState = parseAllProfiles(prefs)
        gameMembersState = parseGames(runtime)
        runtimeTickState += 1L
        checkPendingCommand()
        if (allowClearProbing && probingState) {
            val snap = readDiagnostics(this, prefs, runtime, "", probing = false)
            if (snap.systemScope.active || (snap.selfHookActive && snap.anyTargetActive)) {
                probingState = false
            }
        }
    }

    private fun emitSnackbar(message: String) {
        snackbarMessage = SystemClock.elapsedRealtimeNanos() to message
    }

    private fun updateFlag(key: String, checked: Boolean) {
        prefs.edit().putBoolean(key, checked).apply()
        ConfigStore.publish(this)
        syncFromStorage(allowClearProbing = false)
    }

    private fun updateIntPref(key: String, value: Int) {
        if (prefs.getInt(key, Int.MIN_VALUE) == value) return
        prefs.edit().putInt(key, value).apply()
        ConfigStore.publish(this)
        syncFromStorage(allowClearProbing = false)
    }

    private fun updateTargetFps(targetFps: Int) {
        val safeFps = if (targetFps in FPS_OPTIONS) targetFps else 120
        updateIntPref("target_fps", safeFps)
    }

    private fun updateSidebarAppearance(next: SidebarAppearanceState) {
        prefs.edit().putString("appearance", next.toJsonString()).apply()
        appearanceState = next
        ConfigStore.publish(this)
    }

    private fun handlePickedBackdrop(uri: Uri, slot: String) {
        lifecycleScope.launch {
            try {
                val (fileName, isVideo) = withContext(Dispatchers.IO) {
                    importBackdropMedia(this@MainActivity, uri, slot)
                }
                val enteringBackdrop = appearanceState.mode != 2
                val base = appearanceState.copy(
                    mode = 2,
                    bgOpacity = if (enteringBackdrop) 100 else appearanceState.bgOpacity,
                    blurRadius = if (enteringBackdrop) 0 else appearanceState.blurRadius,
                )
                val updated = if (slot == "dock") {
                    base.copy(
                        dockMediaName = fileName,
                        dockMediaVideo = isVideo,
                        dockScale = 1f,
                        dockOffsetX = 0f,
                        dockOffsetY = 0f,
                    )
                } else {
                    base.copy(
                        mediaName = fileName,
                        mediaVideo = isVideo,
                        mainScale = 1f,
                        mainOffsetX = 0f,
                        mainOffsetY = 0f,
                    )
                }
                updateSidebarAppearance(updated)
                emitSnackbar(
                    if (slot == "dock") {
                        languageState.tr("Dock backdrop updated", "Đã cập nhật nền Thanh dọc")
                    } else {
                        languageState.tr("Main panel backdrop updated", "Đã cập nhật nền Bảng chính")
                    },
                )
            } catch (error: Throwable) {
                errorDialogMessage = "${languageState.tr("Cannot read file: ", "Không đọc được tệp: ")}${error.message}"
            }
        }
    }

    private fun updateThemeMode(mode: ThemeMode) {
        ThemeMode.saveToPrefs(prefs, mode)
        themeModeState = mode
    }

    private fun updateLanguage(language: AppLanguage) {
        AppLanguage.saveToPrefs(prefs, language)
        languageState = language
    }

    private fun handleAddGame(choice: AppChoice): Boolean {
        val pkg = choice.pkg
        if (parseGames(runtime).contains(pkg)) {
            errorDialogMessage = languageState.tr(
                "Game is already in the list.",
                "Trò chơi đã có trong danh sách.",
            )
            return false
        }
        return try {
            val app = packageManager.getApplicationInfo(pkg, 0)
            val isSystem = (app.flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) != 0
            if (!app.enabled || isSystem || packageManager.getLaunchIntentForPackage(pkg) == null) {
                throw IllegalStateException(
                    languageState.tr("App is no longer available.", "Ứng dụng không còn khả dụng."),
                )
            }
            saveGameProfile(this, prefs, pkg, defaultsState.asProfile(), languageState)
            syncFromStorage(allowClearProbing = false)
            sendGameCommand("add", pkg, feedback = true)
            true
        } catch (error: PackageManager.NameNotFoundException) {
            errorDialogMessage = "${languageState.tr("Could not add game: ", "Không thêm được trò chơi: ")}${error.message}"
            false
        } catch (error: RuntimeException) {
            errorDialogMessage = "${languageState.tr("Could not add game: ", "Không thêm được trò chơi: ")}${error.message}"
            false
        }
    }

    private fun sendGameCommand(operation: String, pkg: String, feedback: Boolean) {
        val id = UUID.randomUUID().toString()
        if (feedback) {
            pendingCommandState = PendingCommand(
                id = id,
                pkg = pkg,
                operation = operation,
                sinceMs = SystemClock.elapsedRealtime(),
            )
        }
        try {
            sendBroadcast(
                Intent(ConfigContract.GAME_ACTION)
                    .setPackage("com.vivo.gamecube")
                    .putExtra("protocol", 1)
                    .putExtra("operation", operation)
                    .putExtra("package", pkg)
                    .putExtra("request_id", id)
                    .addFlags(Intent.FLAG_RECEIVER_FOREGROUND),
            )
        } catch (error: RuntimeException) {
            if (feedback) {
                pendingCommandState = null
                errorDialogMessage = "${languageState.tr("Could not contact GameCube: ", "Không liên hệ được GameCube: ")}${error.message}"
            }
        }
    }

    private fun handleRestartGameCube() {
        lifecycleScope.launch {
            ConfigStore.publish(this@MainActivity)
            emitSnackbar(languageState.tr("Restarting GameCube…", "Đang khởi động lại GameCube…"))
            delay(250L)
            sendGameCommand("restart", "", feedback = true)
            delay(1600L)
            if (!isFinishing && !isDestroyed) {
                ConfigStore.ping(this@MainActivity)
                syncFromStorage(allowClearProbing = false)
            }
        }
    }

    private fun checkPendingCommand() {
        val pending = pendingCommandState ?: return
        val matched = pending.id == runtime.getString("game_result_id", "")
        val error = if (matched) runtime.getString("game_error", "").orEmpty() else ""
        val members = parseGames(runtime)
        val membershipConfirmed = (pending.operation == "add" || pending.operation == "remove") &&
            ((pending.operation == "add") == members.contains(pending.pkg))
        val age = SystemClock.elapsedRealtime() - pending.sinceMs

        when {
            matched && error.isNotEmpty() -> {
                pendingCommandState = null
                errorDialogMessage = error
            }

            matched && pending.operation == "restart" -> {
                pendingCommandState = null
                emitSnackbar(languageState.tr("GameCube restarted", "Đã khởi động lại GameCube"))
            }

            (matched && pending.operation == "list") || membershipConfirmed -> {
                pendingCommandState = null
                emitSnackbar(languageState.tr("GameCube synced", "Đã đồng bộ GameCube"))
            }

            age < 0L || age > 8000L -> {
                val op = pending.operation
                pendingCommandState = null
                if (op == "restart") {
                    emitSnackbar(
                        languageState.tr(
                            "Restart sent (GameCube may already be stopped)",
                            "Đã gửi lệnh khởi động lại (GameCube có thể đang tắt)",
                        ),
                    )
                } else if (op != "list") {
                    errorDialogMessage = languageState.tr(
                        "GameCube did not confirm the change. Press refresh to see the current list.",
                        "GameCube chưa xác nhận thay đổi. Nhấn làm mới để xem danh sách hiện tại.",
                    )
                }
            }
        }
    }

    @Composable
    private fun CubeUnlockerApp() {
        val systemDark = isSystemInDarkTheme()
        val isDark = when (themeModeState) {
            ThemeMode.System -> systemDark
            ThemeMode.Light -> false
            ThemeMode.Dark -> true
        }
        val controller = remember(themeModeState) {
            ThemeController(colorSchemeMode = themeModeState.toColorSchemeMode())
        }
        val view = LocalView.current
        SideEffect {
            WindowInsetsControllerCompat(window, view).apply {
                isAppearanceLightStatusBars = !isDark
                isAppearanceLightNavigationBars = !isDark
            }
        }

        val language = languageState
        val deviceSummary = remember(language) { loadDeviceSummary(this@MainActivity, language) }
        val diagnostics = remember(
            runtimeTickState,
            defaultsState.enabled,
            probingState,
            deviceSummary.appVersionName,
        ) {
            readDiagnostics(
                ctx = this@MainActivity,
                prefs = prefs,
                runtime = runtime,
                appVersionName = deviceSummary.appVersionName,
                probing = probingState,
            )
        }

        LaunchedEffect(probeSequenceState) {
            if (probingState) {
                delay(1400L)
                probingState = false
                syncFromStorage(allowClearProbing = true)
            }
        }

        LaunchedEffect(pendingCommandState) {
            val pending = pendingCommandState ?: return@LaunchedEffect
            delay(8100L)
            if (pendingCommandState?.id == pending.id) {
                checkPendingCommand()
            }
        }

        var selectedTab by rememberSaveable { mutableIntStateOf(0) }
        var gamesQuery by rememberSaveable { mutableStateOf("") }
        var managedApps by remember { mutableStateOf<List<AppChoice>>(emptyList()) }
        var showThemeDialog by remember { mutableStateOf(false) }
        var showLanguageDialog by remember { mutableStateOf(false) }
        var showSidebarSheet by remember { mutableStateOf(false) }
        var showAppPicker by remember { mutableStateOf(false) }
        var editingApp by remember { mutableStateOf<AppChoice?>(null) }
        var removingApp by remember { mutableStateOf<AppChoice?>(null) }

        val snackbarHostState = remember { SnackbarHostState() }
        val scope = rememberCoroutineScope()

        LaunchedEffect(snackbarMessage) {
            val msg = snackbarMessage?.second ?: return@LaunchedEffect
            scope.launch { snackbarHostState.showSnackbar(msg) }
        }

        LaunchedEffect(gameMembersState) {
            val members = gameMembersState
            managedApps = if (members.isEmpty()) {
                emptyList()
            } else {
                withContext(Dispatchers.IO) {
                    loadManagedAppChoices(packageManager, members)
                }
            }
        }

        MiuixTheme(controller = controller) {
            val homeScrollBehavior = MiuixScrollBehavior(rememberTopAppBarState())
            val appsScrollBehavior = MiuixScrollBehavior(rememberTopAppBarState())
            val settingsScrollBehavior = MiuixScrollBehavior(rememberTopAppBarState())
            val activeScrollBehavior = when (selectedTab) {
                0 -> homeScrollBehavior
                1 -> appsScrollBehavior
                else -> settingsScrollBehavior
            }

            val topTitle = when (selectedTab) {
                0 -> "Cube Unlocker"
                1 -> language.tr("Your games", "Trò chơi của bạn")
                else -> language.tr("Settings", "Cài đặt")
            }

            val surfaceColor = MiuixTheme.colorScheme.surface
            val appBackdrop = rememberLayerBackdrop {
                drawRect(surfaceColor)
                drawContent()
            }
            val navTabs = remember(language) {
                listOf(
                    LiquidNavTab(language.tr("Home", "Trang chủ"), MiuixIcons.Regular.Home),
                    LiquidNavTab(language.tr("Apps", "Ứng dụng"), MiuixIcons.Regular.GridView),
                    LiquidNavTab(language.tr("Settings", "Cài đặt"), MiuixIcons.Regular.Settings),
                )
            }

            CompositionLocalProvider(LocalAppDarkTheme provides isDark) {
                CompositionLocalProvider(LocalAppBackdrop provides appBackdrop) {
                    Scaffold(
                        modifier = Modifier.fillMaxSize(),
                        topBar = {
                            TopAppBar(
                                title = topTitle,
                                scrollBehavior = activeScrollBehavior,
                                actions = {
                                    when (selectedTab) {
                                        0 -> {
                                            LiquidGlassIconButton(
                                                icon = MiuixIcons.Regular.Theme,
                                                contentDescription = language.tr(
                                                    "Appearance: system, light or dark",
                                                    "Giao diện: hệ thống, sáng hoặc tối",
                                                ),
                                                onClick = { showThemeDialog = true },
                                                modifier = Modifier.padding(end = 8.dp),
                                            )
                                            LiquidGlassIconButton(
                                                icon = MiuixIcons.Regular.Translate,
                                                contentDescription = language.tr("Choose language", "Chọn ngôn ngữ"),
                                                onClick = { showLanguageDialog = true },
                                                modifier = Modifier.padding(end = 12.dp),
                                            )
                                        }

                                        1 -> {
                                            LiquidGlassIconButton(
                                                icon = MiuixIcons.Regular.Refresh,
                                                contentDescription = language.tr(
                                                    "Refresh from GameCube",
                                                    "Đồng bộ từ GameCube",
                                                ),
                                                onClick = {
                                                    sendGameCommand("list", "", feedback = true)
                                                    ConfigStore.ping(this@MainActivity)
                                                },
                                                modifier = Modifier.padding(end = 8.dp),
                                            )
                                            LiquidGlassIconButton(
                                                icon = MiuixIcons.Regular.Add,
                                                contentDescription = language.tr("Add game", "Thêm trò chơi"),
                                                tint = MiuixTheme.colorScheme.primary,
                                                onClick = { showAppPicker = true },
                                                modifier = Modifier.padding(end = 12.dp),
                                            )
                                        }
                                    }
                                },
                            )
                        },
                        snackbarHost = {
                            SnackbarHost(
                                state = snackbarHostState,
                                modifier = Modifier.padding(bottom = 86.dp),
                            )
                        },
                    ) { contentPadding ->
                        val tabContentPadding = PaddingValues(
                            top = contentPadding.calculateTopPadding(),
                            bottom = contentPadding.calculateBottomPadding() + 92.dp,
                        )
                        Box(modifier = Modifier.fillMaxSize()) {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .layerBackdrop(appBackdrop),
                            ) {
                                // Clear LocalAppBackdrop inside the backdrop source itself to prevent self-sampling cycles.
                                CompositionLocalProvider(LocalAppBackdrop provides null) {
                                    AnimatedContent(
                                        targetState = selectedTab,
                                        transitionSpec = {
                                            val dir = if (targetState > initialState) 1 else -1
                                            (fadeIn(tween(240)) + slideInHorizontally(tween(280)) { it / 8 * dir })
                                                .togetherWith(
                                                    fadeOut(tween(170)) + slideOutHorizontally(tween(230)) { -it / 10 * dir },
                                                )
                                        },
                                        label = "liquidTabContent",
                                    ) { tab ->
                                        when (tab) {
                                            0 -> HomeTab(
                                                diagnostics = diagnostics,
                                                device = deviceSummary,
                                                enabled = defaultsState.enabled,
                                                bypassDevice = defaultsState.bypassDevice,
                                                isDark = isDark,
                                                language = language,
                                                contentPadding = tabContentPadding,
                                                scrollBehavior = homeScrollBehavior,
                                                onToggleEnabled = { updateFlag("enabled", it) },
                                                onRecheck = { triggerActiveProbe(showFeedback = true) },
                                                onRestartGameCube = { handleRestartGameCube() },
                                            )

                                            1 -> AppsTab(
                                                managedApps = managedApps,
                                                gameMembers = gameMembersState,
                                                profiles = profilesState,
                                                defaults = defaultsState.asProfile(),
                                                query = gamesQuery,
                                                language = language,
                                                iconCache = iconCache,
                                                contentPadding = tabContentPadding,
                                                scrollBehavior = appsScrollBehavior,
                                                onQueryChange = { gamesQuery = it },
                                                onEditProfile = { editingApp = it },
                                                onRequestRemove = { removingApp = it },
                                            )

                                            else -> SettingsTab(
                                                defaults = defaultsState,
                                                appearance = appearanceState,
                                                themeMode = themeModeState,
                                                language = language,
                                                contentPadding = tabContentPadding,
                                                scrollBehavior = settingsScrollBehavior,
                                                onToggleFlag = { key, checked -> updateFlag(key, checked) },
                                                onSelectTargetFps = { updateTargetFps(it) },
                                                onOpenSidebarAppearance = { showSidebarSheet = true },
                                                onSelectFpsCounterMode = { updateIntPref("fps_counter_mode", Policy.normalizeFpsCounterMode(it)) },
                                                onSelectRrmGlobalHz = { updateIntPref("rrm_global_hz", Policy.normalizeRefreshHz(it)) },
                                                onSelectRrmPriority = { updateIntPref("rrm_priority", Policy.normalizePriority(it)) },
                                                onSelectThemeMode = { updateThemeMode(it) },
                                                onSelectLanguage = { updateLanguage(it) },
                                                onRestartGameCube = { handleRestartGameCube() },
                                            )
                                        }
                                    }
                                }
                            }

                            LiquidGlassBottomBar(
                                tabs = navTabs,
                                selectedIndex = selectedTab,
                                onSelect = { selectedTab = it },
                                backdrop = appBackdrop,
                                isDark = isDark,
                                modifier = Modifier.align(Alignment.BottomCenter),
                            )
                        }
                    }
                }

                ThemePickerDialog(
                    show = showThemeDialog,
                    currentMode = themeModeState,
                    language = language,
                    onSelect = { updateThemeMode(it) },
                    onDismiss = { showThemeDialog = false },
                )

                LanguagePickerDialog(
                    show = showLanguageDialog,
                    currentLanguage = language,
                    onSelect = { updateLanguage(it) },
                    onDismiss = { showLanguageDialog = false },
                )

                SidebarAppearanceSheet(
                    show = showSidebarSheet,
                    initial = appearanceState,
                    hideGameCenter = defaultsState.hideGameCenter,
                    perfExtraStats = defaultsState.perfExtraStats,
                    language = language,
                    onPickMedia = { slot ->
                        pendingBackdropSlot = slot
                        mediaPickerLauncher.launch(arrayOf("image/*", "video/*"))
                    },
                    onClearMedia = { slot ->
                        clearBackdropFiles(this@MainActivity, slot)
                        val cleared = if (slot == "dock") {
                            appearanceState.copy(
                                dockMediaName = "",
                                dockMediaVideo = false,
                                dockScale = 1f,
                                dockOffsetX = 0f,
                                dockOffsetY = 0f,
                            )
                        } else {
                            appearanceState.copy(
                                mediaName = "",
                                mediaVideo = false,
                                mainScale = 1f,
                                mainOffsetX = 0f,
                                mainOffsetY = 0f,
                            )
                        }
                        updateSidebarAppearance(cleared)
                    },
                    onSave = { next ->
                        updateSidebarAppearance(next)
                        emitSnackbar(language.tr("Sidebar appearance applied", "Đã áp dụng giao diện Sidebar"))
                    },
                    onReset = {
                        clearBackdropFiles(this@MainActivity)
                        updateSidebarAppearance(SidebarAppearanceState())
                        emitSnackbar(language.tr("Sidebar appearance reset", "Đã đặt lại giao diện Sidebar"))
                    },
                    onDismiss = { showSidebarSheet = false },
                )

                ProfileEditorSheet(
                    app = editingApp,
                    initialProfile = editingApp?.let { profilesState[it.pkg] ?: defaultsState.asProfile() }
                        ?: defaultsState.asProfile(),
                    language = language,
                    onSave = { pkg, profile ->
                        try {
                            saveGameProfile(this@MainActivity, prefs, pkg, profile, language)
                            syncFromStorage(allowClearProbing = false)
                            editingApp = null
                            emitSnackbar(language.tr("Profile saved", "Đã lưu profile"))
                        } catch (error: RuntimeException) {
                            errorDialogMessage = "${languageState.tr("Could not save profile: ", "Không lưu được profile: ")}${error.message}"
                        }
                    },
                    onDismiss = { editingApp = null },
                )

                RemoveGameDialog(
                    app = removingApp,
                    language = language,
                    onConfirm = { pkg -> sendGameCommand("remove", pkg, feedback = true) },
                    onDismiss = { removingApp = null },
                )

                AppPickerSheet(
                    show = showAppPicker,
                    existingMembers = gameMembersState,
                    language = language,
                    iconCache = iconCache,
                    onPick = { choice ->
                        if (handleAddGame(choice)) {
                            showAppPicker = false
                        }
                    },
                    onDismiss = { showAppPicker = false },
                )

                ErrorDialog(
                    message = errorDialogMessage,
                    onDismiss = { errorDialogMessage = null },
                )
            }
        }
    }
}
