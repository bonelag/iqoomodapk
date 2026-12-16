"""Source contract for automatic configuration, Miuix UI, and instant LSPosed detection."""
from pathlib import Path
import xml.etree.ElementTree as ET

root = Path(__file__).resolve().parents[1]
src = root / 'app/src/main/java/io/github/vivogameunlock'
assert not (src / 'MainActivity.java').exists(), 'legacy MainActivity.java must be removed'

main_kt = (src / 'MainActivity.kt').read_text(encoding='utf-8')
screens_kt = (src / 'CubeUnlockerScreens.kt').read_text(encoding='utf-8')
state_kt = (src / 'UiState.kt').read_text(encoding='utf-8')
ui = main_kt + '\n' + screens_kt + '\n' + state_kt
store = (src / 'ConfigStore.java').read_text(encoding='utf-8')
runtime = (src / 'RuntimeState.java').read_text(encoding='utf-8')
policy = (src / 'Policy.java').read_text(encoding='utf-8')
module_status = (src / 'ModuleStatus.java').read_text(encoding='utf-8')
status_bus = (src / 'RuntimeStatusBus.java').read_text(encoding='utf-8')
receiver = (src / 'ConfigRequestReceiver.java').read_text(encoding='utf-8')
hooks = (src / 'GameUnlock.java').read_text(encoding='utf-8')

# Miuix UI components and automatic configuration (no manual Save Config button).
assert 'Lưu cấu hình' not in ui
assert 'MiuixTheme(' in main_kt
assert 'Scaffold(' in main_kt
assert 'TopAppBar(' in main_kt
assert 'LiquidGlassBottomBar(' in main_kt and 'LiquidNavTab(' in main_kt
assert 'SwitchPreference(' in screens_kt
assert 'WindowDropdownPreference(' in screens_kt
assert 'RadioButtonPreference(' in screens_kt
assert 'WindowDialog(' in screens_kt and 'WindowBottomSheet(' in screens_kt
assert 'enableEdgeToEdge()' in main_kt
assert 'imePadding()' in screens_kt
assert 'ConfigStore.preferences(this)' in main_kt
assert 'prefs.getString("language", "en")' in state_kt
assert 'listOf("English", "Tiếng Việt")' in screens_kt
assert 'putString("language", language.code)' in state_kt
assert '"Cube Unlocker"' in main_kt
assert 'prefs.contains("dark_theme")' in state_kt
assert 'editor.remove("dark_theme")' in state_kt and 'editor.putBoolean("dark_theme", true)' in state_kt
assert main_kt.index('MiuixIcons.Regular.Theme') < main_kt.index('MiuixIcons.Regular.Translate')
assert 'HomeTab(' in main_kt and 'AppsTab(' in main_kt and 'SettingsTab(' in main_kt
assert '"72 → 144 FPS"' in screens_kt and '"$fps FPS"' in screens_kt

# Instant LSPosed activation detection (self-hook + foreground ping + reactive bus + boot-scoped freshness).
assert 'isXposedActive()' in module_status and 'ModuleStatus.isXposedActive()' in state_kt
assert 'markSelfActive(lp.classLoader)' in hooks
assert 'ConfigStore.ping(this)' in main_kt and 'FLAG_RECEIVER_FOREGROUND' in store
assert 'FLAG_RECEIVER_FOREGROUND' in runtime
assert 'RuntimeStatusBus.notifyUpdated()' in receiver
assert 'RuntimeStatusBus.addListener(' in main_kt
assert 'CopyOnWriteArraySet' in status_bus
assert '!intent.getBooleanExtra("ack", false)' in receiver
assert 'hb_' in receiver and 'boot_' in receiver

# Direct Boot, storage safety, and GameCube admission boundaries.
assert 'createDeviceProtectedStorageContext()' in store
assert 'createDeviceProtectedStorageContext()' in runtime
assert runtime.index('ctx.registerReceiver(receiver') < runtime.index('cache = ctx.')
assert 'Intent.ACTION_USER_UNLOCKED' in runtime
# Admission comes only from GameCube's supported-games list, never from every installed app.
assert 'content://com.vivo.gamecube.provider/support_game' in runtime
assert 'getInstalledApplications' not in runtime
assert 'all_apps' not in ui + store + runtime
assert 'allApps' not in policy
# system_server (package "android") has no data dir for SharedPreferences.
assert '!"android".equals(ctx.getPackageName())' in runtime
assert 'isUserUnlocked()' in runtime

# Hook safety & feature contracts.
assert '"attach"' not in hooks
# Generic games need the BufferQueue route, not package-specific shader managers.
assert 'backend("sr", "VSR", "VSR", "vsr")' not in hooks
assert '"isVSRPostProcessingWhitelistApp"' in hooks
assert '"supportVSRPostProcessingForCurrentModel"' in hooks
assert '"SUPPORT_VSR_POST_PROCESSING"' in hooks
assert 'hook(controller, "isVSRFailedApp"' not in hooks
assert 'callMethod(controller, "w1"' not in hooks
assert 'callMethod(controller, "v1", ctx, pkg, mode == 1, false)' in hooks
assert '!Double.isFinite(temperature)' in hooks

android = '{http://schemas.android.com/apk/res/android}'
manifest = ET.parse(root / 'app/src/main/AndroidManifest.xml').getroot()
app = manifest.find('application')
for name in ('.ConfigProvider', '.ConfigRequestReceiver'):
    component = next(c for c in app if c.get(android + 'name') == name)
    assert component.get(android + 'directBootAware') == 'true', name
activity = next(c for c in app if c.get(android + 'name') == '.MainActivity')
assert activity.get(android + 'windowSoftInputMode') == 'adjustResize'

assert 'pushGames(ctx)' in runtime and '"games"' in runtime
assert 'intent.hasExtra("game_count")' in receiver
# A stale list must never gate the UI: freshness is boot-scoped / heartbeat based only.
assert 'games_boot' not in receiver and 'games_boot' not in ui
assert 'Waiting for a fresh GameCube list' not in ui and 'Waiting for GameCube' not in ui
assert 'Syncing game list' in screens_kt
assert 'ConfigContract.GAME_ACTION' in runtime
assert 'new IntentFilter(ConfigContract.GAME_ACTION), ConfigContract.PERMISSION' in runtime
assert 'delete(SUPPORT_GAMES, "package_name=?", new String[]{pkg})' in runtime
assert 'hasGame(ctx, pkg) != "add".equals(operation)' in runtime
assert 'state.policy(pkg).targetFps' in hooks
assert 'entry.optBoolean("memc", next.memc)' in runtime
assert 'entry.optBoolean("vsr", next.vsr)' in runtime
assert '"profiles"' in store and 'captureDefaults' in store
assert '"com.vivo.gamecube".equals(lp.packageName) || "com.vivo.gamewatch".equals(lp.packageName)' in hooks
assert '"com.vivo.gamecube:daemon".equals(process)' in hooks
assert 'appSession.daemonHooks()' in hooks and '"com.vivo.permissionmanager"' in hooks
assert '"com.vivo.gameassistant.changevoice.ChangeVoiceHomeView"' in hooks
assert '"c9.i"' in hooks and '"showSensorUseDialogForPackageName"' in hooks
assert '"com.vivo.gameassistant.m0"' in hooks and '" VOICE_SENSOR_BLOCKED sensor="' in hooks
voice = hooks[hooks.index('private void voiceHooks()'):hooks.index('private void guardVoice(')]
assert 'Boolean.TRUE.equals(p.getResult())' not in voice
assert '"c9.i$d"' in hooks and '"c9.i$l"' in hooks and '"c9.m"' in hooks
assert 'runOnThrowable || !p.hasThrowable()' in hooks
guard = hooks[hooks.index('private void guardVoice('):hooks.index('private void traceVoiceCollapse(')]
assert 'hookAlways(' in guard and 'hook(' not in guard
vctx = hooks[hooks.index('private Context voiceContext('):hooks.index('private void ensureVoiceDir(')]
assert 'if (obj instanceof Context) return (Context)obj;' in vctx
assert 'MediaRecorder.AudioSource.MIC' in hooks
assert '!(firstErr instanceof SecurityException)' in hooks
assert 'releaseRecorder(' in hooks
assert '"c9.i$b"' in hooks and '"c9.i$a"' in hooks and '"com.vivo.gameassistant.homegui.sideslide.controlcenter.switches.view.EdgeSlideLayout"' in hooks
# The bridge must register in every GameCube process, including the always-on :daemon.
assert 'startsWith("com.vivo.gamecube")' in runtime
settings_fn = screens_kt[screens_kt.index('fun SettingsTab('):screens_kt.index('fun ThemePickerDialog(')]
assert 'onToggleFlag("enabled"' not in settings_fn
assert 'entry.optBoolean("display", next.display)' in runtime
assert 'entry.optBoolean("tools", next.tools)' in runtime
assert 'request[3] == 72' in hooks
assert '"com.vivo.gameassistant.homegui.sideslide.panels.performance.refreshrate.RefreshRateView"' in hooks
assert 'hook("e0.b", "J"' in hooks
assert '"com.vivo.common.gamemanipulation.a"' in hooks
assert '"com.vivo.gameassistant.gamemanipulation.e"' in hooks
assert '"com.vivo.gameassistant.gamemanipulation.widget.GameManipulationView"' in hooks
assert 'hook(vsyncImd, "v"' in hooks and '"0x82f|0x82f"' in hooks
assert '"isGameGryoPromotionWhiteList"' in hooks and '"isDownLatencyGame"' in hooks
assert '"b6.n"' in hooks and '"com.originui.widget.dialog.a"' in hooks
assert '"com.originui.widget.dialog.e"' in hooks and '"com.originui.core.utils.w"' in hooks
assert '"Vigour_VDialog_Alert"' in hooks and 'showFallbackVoiceConfirmDialog' in hooks
assert '"game_confirm_record_title"' in hooks and '"record_voice"' in hooks

# 0.4.0 four-package port: Dynamic DEX + All-Device Bypass, GPU Control, Sidebar Appearance + Extras, RRM Refresh Lock
dex_scanner = (src / 'DexScanner.java').read_text(encoding='utf-8')
dyn_targets = (src / 'DynamicTargets.java').read_text(encoding='utf-8')
backdrop_provider = (src / 'BackdropProvider.java').read_text(encoding='utf-8')
gpu_hooks = (src / 'GpuControlHooks.java').read_text(encoding='utf-8')
overlay_hooks = (src / 'OverlayExtraHooks.java').read_text(encoding='utf-8')
perf_hooks = (src / 'PerformanceStatsHooks.java').read_text(encoding='utf-8')
appearance_hooks = (src / 'SidebarAppearanceHooks.java').read_text(encoding='utf-8')
rrm_hooks = (src / 'RrmRefreshHooks.java').read_text(encoding='utf-8')
appearance_sheet = (src / 'SidebarAppearanceSheet.kt').read_text(encoding='utf-8')
liquid_kt = (src / 'LiquidGlassComponents.kt').read_text(encoding='utf-8')
liquid_controls = (src / 'LiquidGlassControlsHooks.java').read_text(encoding='utf-8')
gradle_kts = (root / 'app/build.gradle.kts').read_text(encoding='utf-8')

assert 'VERSION = "0.5.6"' in hooks and 'versionName = "0.5.6"' in gradle_kts
assert 'io.github.kyant0:backdrop:' in gradle_kts
assert 'drawBackdrop(' in liquid_kt and 'rememberCombinedBackdrop(' in liquid_kt and 'LiquidGlassButton(' in liquid_kt
assert 'LiquidGlassSegmentedBar(' in appearance_sheet and 'drawBackdrop(' in appearance_sheet
assert 'Kính Lỏng' in appearance_sheet and 'Kính Lỏng' in state_kt
assert 'Kính mờ' not in appearance_sheet and 'Kính mờ' not in state_kt and 'Kính mờ' not in screens_kt
assert 'RuntimeShader' in appearance_hooks and 'LIQUID_REFRACT_AGSL' in appearance_hooks
assert 'LiquidGlassHighlightOverlay' in appearance_hooks and 'captureDisplayExcludeLayers' in appearance_hooks
assert 'ModeShiftLiquidController' in liquid_controls and 'DockTabLiquidController' in liquid_controls
assert 'LiquidGlassButtonDrawable' in liquid_controls and 'BrightnessLiquidController' in liquid_controls
assert 'LIQUID_PILL_AGSL' in liquid_controls and 'LIQUID_REFRACT_PILL_AGSL' in liquid_controls and 'LiquidGlassControlsHooks' in appearance_hooks
assert 'com.originui.widget.vgearseekbar.o' in liquid_controls and 'clearOriginUiMaterial' in liquid_controls
assert 'smoothstep(0.26, 0.0' not in liquid_controls and 'smoothstep(1.0, 0.0' not in liquid_controls
assert 'smoothstep(0.45, 0.0' not in appearance_hooks
assert 'button_opacity' in appearance_hooks and 'button_opacity' in state_kt
assert 'uBodyAlpha' in liquid_controls and 'bottom_edit_btn' in liquid_controls and 'applyBackdropModeBarOpacity' in liquid_controls
assert 'buttonOpacity' in appearance_sheet and 'Độ trong suốt nút & thanh bar' in appearance_sheet
assert 'corner_radius' in appearance_hooks and 'setClipToOutline' in appearance_hooks and 'invalidateOutline' in appearance_hooks
assert 'cornerRadius' in appearance_sheet and 'Độ bo góc' in appearance_sheet
assert 'BlurredEdgeTreatment.Rectangle' in appearance_sheet and '.blur(' in appearance_sheet
assert '"restart".equals(operation)' in runtime and 'killProcess' in runtime
assert 'handleRestartGameCube()' in main_kt and 'Khởi động lại GameCube' in screens_kt
assert 'findEnumFieldInClinit' in dex_scanner and 'resolveGameCube' in dyn_targets
assert 'detectDisplayChip' in dyn_targets and 'bypassDevice()' in hooks
assert 'GpuControlHooks.install(' in hooks and 'OverlayExtraHooks.install(' in hooks and 'PerformanceStatsHooks.install(' in hooks
assert 'PerfStatsTargets' in dyn_targets and 'perf_extra_stats' in store and 'perfExtraStats' in runtime
assert 'perf_extra_stats' in screens_kt and 'Thông số hiệu suất mở rộng' in screens_kt
assert 'EXTRA_TEMPERATURE' in perf_hooks and 'getMemoryInfo' in perf_hooks and 'com.vivo.common.e' in perf_hooks
assert 'SidebarAppearanceHooks.install(' in hooks and 'RrmRefreshHooks.install(' in hooks
assert 'DISPLAY_SETTING' in hooks and 'DISPLAY_SETTINGS' in policy
assert 'GpuPanelView' in gpu_hooks and 'AutoVRS' in gpu_hooks
assert 'backClipConnectState' in dyn_targets and 'monsterPlus' in overlay_hooks
assert 'hideGameCenter' in overlay_hooks and 'fpsCounterMode' in overlay_hooks
assert 'parent.removeView(btn)' in overlay_hooks and 'relayoutDockAppsList' in overlay_hooks
assert 'createBackgroundBlurDrawable' in appearance_hooks and 'BorderOverlayDrawable' in appearance_hooks
assert 'BackdropImageDrawable' in appearance_hooks and 'mirrorFromProvider' in appearance_hooks
assert 'setForeground(null)' in appearance_hooks and 'hookAllConstructors' in appearance_hooks
assert 'OnHierarchyChangeListener' in appearance_hooks and 'vgu_backdrop' in appearance_hooks
assert 'dock_media_name' in appearance_hooks and 'main_offset_x' in appearance_hooks and 'dock_scale' in appearance_hooks
assert 'REAL_DOCK_WIDTH_DP = 62f' in appearance_sheet and 'REAL_MAIN_WIDTH_DP = 250f' in appearance_sheet
assert 'detectTransformGestures' in appearance_sheet and 'SidebarRealSizePreview' in appearance_sheet
assert 'io.github.vivogameunlock.backdrop' in backdrop_provider
assert 'callingUid == 1000' in backdrop_provider and 'isValidFileName' in backdrop_provider
backdrop_comp = next(c for c in app if c.get(android + 'name') == '.BackdropProvider')
assert backdrop_comp.get(android + 'directBootAware') == 'true'
assert 'acquireRefreshRate' in rrm_hooks and 'WindowRequestManager' in rrm_hooks
assert 'Slider(' in appearance_sheet and 'SidebarAppearanceSheet(' in main_kt
assert 'OpenDocument()' in main_kt
print('AutoConfigTest: source contract passed (not runtime delivery)')
