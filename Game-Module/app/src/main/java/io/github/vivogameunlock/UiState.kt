package io.github.vivogameunlock

import android.content.Context
import android.content.SharedPreferences
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import org.json.JSONException
import org.json.JSONObject
import top.yukonga.miuix.kmp.theme.ColorSchemeMode
import java.io.File
import java.io.FileOutputStream
import java.text.Collator
import java.util.Locale

val FPS_OPTIONS = listOf(60, 90, 120, 144)
val RRM_HZ_OPTIONS = listOf(0, 60, 90, 120, 144)

fun fpsIndex(fps: Int): Int = when (fps) {
    60 -> 0
    90 -> 1
    144 -> 3
    else -> 2
}

fun rrmHzIndex(hz: Int): Int = when (hz) {
    60 -> 1
    90 -> 2
    120 -> 3
    144 -> 4
    else -> 0
}

enum class ThemeMode {
    System,
    Light,
    Dark;

    fun toColorSchemeMode(): ColorSchemeMode = when (this) {
        System -> ColorSchemeMode.System
        Light -> ColorSchemeMode.Light
        Dark -> ColorSchemeMode.Dark
    }

    companion object {
        fun fromPrefs(prefs: SharedPreferences): ThemeMode {
            if (!prefs.contains("dark_theme")) return System
            return if (prefs.getBoolean("dark_theme", false)) Dark else Light
        }

        fun saveToPrefs(prefs: SharedPreferences, mode: ThemeMode) {
            val editor = prefs.edit()
            when (mode) {
                System -> editor.remove("dark_theme")
                Light -> editor.putBoolean("dark_theme", false)
                Dark -> editor.putBoolean("dark_theme", true)
            }
            editor.apply()
        }
    }
}

enum class AppLanguage(val code: String) {
    En("en"),
    Vi("vi");

    fun tr(english: String, vietnamese: String): String =
        if (this == Vi) vietnamese else english

    companion object {
        fun fromPrefs(prefs: SharedPreferences): AppLanguage =
            if ("vi" == prefs.getString("language", "en")) Vi else En

        fun saveToPrefs(prefs: SharedPreferences, language: AppLanguage) {
            prefs.edit().putString("language", language.code).apply()
        }
    }
}

data class GameProfile(
    val memc: Boolean = true,
    val vsr: Boolean = true,
    val display: Boolean = true,
    val tools: Boolean = true,
    val gpuControl: Boolean = true,
    val monsterPlus: Boolean = true,
    val targetFps: Int = 120,
    val refreshHz: Int = 0,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("memc", memc)
        .put("vsr", vsr)
        .put("display", display)
        .put("tools", tools)
        .put("gpu_control", gpuControl)
        .put("monster_plus", monsterPlus)
        .put("target_fps", if (targetFps in FPS_OPTIONS) targetFps else 120)
        .put("refresh_hz", Policy.normalizeRefreshHz(refreshHz))

    companion object {
        fun fromJson(json: JSONObject, fallback: GameProfile): GameProfile {
            val fps = json.optInt("target_fps", fallback.targetFps)
            return GameProfile(
                memc = json.optBoolean("memc", fallback.memc),
                vsr = json.optBoolean("vsr", fallback.vsr),
                display = json.optBoolean("display", fallback.display),
                tools = json.optBoolean("tools", fallback.tools),
                gpuControl = json.optBoolean("gpu_control", fallback.gpuControl),
                monsterPlus = json.optBoolean("monster_plus", fallback.monsterPlus),
                targetFps = if (fps in FPS_OPTIONS) fps else fallback.targetFps,
                refreshHz = Policy.normalizeRefreshHz(json.optInt("refresh_hz", 0)),
            )
        }
    }
}

data class SidebarAppearanceState(
    val mode: Int = 0, // 0=default, 1=liquid glass, 2=backdrop
    val blurRadius: Int = 22,
    val bgOpacity: Int = 24,
    val buttonOpacity: Int = 28,
    val tintStyle: Int = 0, // 0=solid, 1=linear gradient
    val tintColor1: Int = 0xFF12161E.toInt(),
    val tintColor2: Int = 0xFF1F2B3E.toInt(),
    val tintAngle: Int = 135,
    val borderEnabled: Boolean = false,
    val borderWidth: Int = 3,
    val borderRgb: Boolean = true,
    val borderColor: Int = 0xFF4F9CFF.toInt(),
    val borderSpeed: Int = 50,
    val cornerRadius: Int = 22,
    val mediaName: String = "",
    val mediaVideo: Boolean = false,
    val dockMediaName: String = "",
    val dockMediaVideo: Boolean = false,
    val mainScale: Float = 1f,
    val mainOffsetX: Float = 0f,
    val mainOffsetY: Float = 0f,
    val dockScale: Float = 1f,
    val dockOffsetX: Float = 0f,
    val dockOffsetY: Float = 0f,
    val mediaMute: Boolean = true,
    val mediaLoop: Boolean = true,
    val mediaBrightness: Int = 100,
) {
    fun hasAnyMedia(): Boolean = mediaName.isNotEmpty() || dockMediaName.isNotEmpty()

    fun effectiveDockMedia(): Pair<String, Boolean> =
        if (dockMediaName.isNotEmpty()) dockMediaName to dockMediaVideo else mediaName to mediaVideo

    fun toJsonString(): String = JSONObject()
        .put("mode", mode.coerceIn(0, 2))
        .put("blur_radius", blurRadius.coerceIn(0, 100))
        .put("bg_opacity", bgOpacity.coerceIn(0, 100))
        .put("button_opacity", buttonOpacity.coerceIn(0, 100))
        .put("tint_style", if (tintStyle == 1) 1 else 0)
        .put("tint_color1", tintColor1)
        .put("tint_color2", tintColor2)
        .put("tint_angle", ((tintAngle % 360) + 360) % 360)
        .put("border_enabled", borderEnabled)
        .put("border_width", borderWidth.coerceIn(1, 8))
        .put("border_rgb", borderRgb)
        .put("border_color", borderColor)
        .put("border_speed", borderSpeed.coerceIn(10, 100))
        .put("corner_radius", cornerRadius.coerceIn(0, 32))
        .put("media_name", mediaName)
        .put("media_video", mediaVideo)
        .put("dock_media_name", dockMediaName)
        .put("dock_media_video", dockMediaVideo)
        .put("main_scale", mainScale.coerceIn(1f, 4f).toDouble())
        .put("main_offset_x", mainOffsetX.coerceIn(-1f, 1f).toDouble())
        .put("main_offset_y", mainOffsetY.coerceIn(-1f, 1f).toDouble())
        .put("dock_scale", dockScale.coerceIn(1f, 4f).toDouble())
        .put("dock_offset_x", dockOffsetX.coerceIn(-1f, 1f).toDouble())
        .put("dock_offset_y", dockOffsetY.coerceIn(-1f, 1f).toDouble())
        .put("media_mute", mediaMute)
        .put("media_loop", mediaLoop)
        .put("media_brightness", mediaBrightness.coerceIn(30, 150))
        .toString()

    fun summary(language: AppLanguage): String {
        val base = when (mode) {
            1 -> language.tr("Liquid Glass · Blur $blurRadius", "Kính Lỏng · Blur $blurRadius")
            2 -> when {
                mediaName.isNotEmpty() && dockMediaName.isNotEmpty() ->
                    language.tr("Dual backdrops (Main + Dock)", "2 nền riêng (Bảng chính + Thanh dọc)")
                mediaName.isNotEmpty() ->
                    if (mediaVideo) language.tr("Video backdrop", "Nền video")
                    else language.tr("Image backdrop", "Nền ảnh")
                dockMediaName.isNotEmpty() ->
                    language.tr("Dock backdrop", "Nền thanh dọc")
                else ->
                    language.tr("Custom backdrop (no file)", "Nền tùy chọn (chưa chọn tệp)")
            }
            else -> language.tr("Default", "Mặc định")
        }
        return if (borderEnabled) {
            val borderTag = if (borderRgb) "RGB" else language.tr("Border", "Viền")
            "$base · $borderTag"
        } else {
            base
        }
    }

    companion object {
        private fun optFloatClamped(j: JSONObject, key: String, def: Float, lo: Float, hi: Float): Float {
            val d = j.optDouble(key, def.toDouble())
            if (!d.isFinite()) return def
            return d.toFloat().coerceIn(lo, hi)
        }

        fun fromPrefs(prefs: SharedPreferences): SidebarAppearanceState {
            val raw = prefs.getString("appearance", "{}") ?: "{}"
            return try {
                val j = JSONObject(raw)
                SidebarAppearanceState(
                    mode = j.optInt("mode", 0).coerceIn(0, 2),
                    blurRadius = j.optInt("blur_radius", 36).coerceIn(0, 100),
                    bgOpacity = j.optInt("bg_opacity", 55).coerceIn(0, 100),
                    buttonOpacity = j.optInt("button_opacity", 28).coerceIn(0, 100),
                    tintStyle = if (j.optInt("tint_style", 0) == 1) 1 else 0,
                    tintColor1 = j.optInt("tint_color1", 0xFF12161E.toInt()),
                    tintColor2 = j.optInt("tint_color2", 0xFF1F2B3E.toInt()),
                    tintAngle = ((j.optInt("tint_angle", 135) % 360) + 360) % 360,
                    borderEnabled = j.optBoolean("border_enabled", false),
                    borderWidth = j.optInt("border_width", 3).coerceIn(1, 8),
                    borderRgb = j.optBoolean("border_rgb", true),
                    borderColor = j.optInt("border_color", 0xFF4F9CFF.toInt()),
                    borderSpeed = j.optInt("border_speed", 50).coerceIn(10, 100),
                    cornerRadius = j.optInt("corner_radius", 22).coerceIn(0, 32),
                    mediaName = j.optString("media_name", ""),
                    mediaVideo = j.optBoolean("media_video", false),
                    dockMediaName = j.optString("dock_media_name", ""),
                    dockMediaVideo = j.optBoolean("dock_media_video", false),
                    mainScale = optFloatClamped(j, "main_scale", 1f, 1f, 4f),
                    mainOffsetX = optFloatClamped(j, "main_offset_x", 0f, -1f, 1f),
                    mainOffsetY = optFloatClamped(j, "main_offset_y", 0f, -1f, 1f),
                    dockScale = optFloatClamped(j, "dock_scale", 1f, 1f, 4f),
                    dockOffsetX = optFloatClamped(j, "dock_offset_x", 0f, -1f, 1f),
                    dockOffsetY = optFloatClamped(j, "dock_offset_y", 0f, -1f, 1f),
                    mediaMute = j.optBoolean("media_mute", true),
                    mediaLoop = j.optBoolean("media_loop", true),
                    mediaBrightness = j.optInt("media_brightness", 100).coerceIn(30, 150),
                )
            } catch (_: JSONException) {
                SidebarAppearanceState()
            }
        }
    }
}

data class AppChoice(
    val name: String,
    val pkg: String,
)

data class ScopeHealth(
    val pkg: String,
    val label: String,
    val active: Boolean,
    val version: String,
    val pid: Int,
    val ageMs: Long,
)

enum class ModuleHealthState {
    Active,
    Probing,
    NeedsScopeOrReboot,
    Disabled,
    Inactive,
}

data class ModuleDiagnostics(
    val selfHookActive: Boolean,
    val xposedApi: Int,
    val hookedVersion: String,
    val systemScope: ScopeHealth,
    val gameCubeScope: ScopeHealth,
    val gameWatchScope: ScopeHealth,
    val enabled: Boolean,
    val gamesKnown: Boolean,
    val gameCount: Int,
    val versionMismatch: Boolean,
    val mismatchedVersion: String,
    val displayChip: String,
    val dexStatus: String,
    val state: ModuleHealthState,
) {
    val anyTargetActive: Boolean
        get() = systemScope.active || gameCubeScope.active || gameWatchScope.active
}

data class DeviceSummary(
    val device: String,
    val android: String,
    val appVersion: String,
    val appVersionName: String,
    val gameCubeVersion: String,
    val gameWatchVersion: String,
)

data class PendingCommand(
    val id: String,
    val pkg: String,
    val operation: String,
    val sinceMs: Long,
)

data class GlobalDefaults(
    val enabled: Boolean,
    val memc: Boolean,
    val vsr: Boolean,
    val display: Boolean,
    val tools: Boolean,
    val gpuControl: Boolean,
    val monsterPlus: Boolean,
    val targetFps: Int,
    val bypassDevice: Boolean,
    val hideGameCenter: Boolean,
    val perfExtraStats: Boolean,
    val fpsCounterMode: Int,
    val rrmGlobalHz: Int,
    val rrmPriority: Int,
) {
    fun asProfile(): GameProfile = GameProfile(
        memc = memc,
        vsr = vsr,
        display = display,
        tools = tools,
        gpuControl = gpuControl,
        monsterPlus = monsterPlus,
        targetFps = if (targetFps in FPS_OPTIONS) targetFps else 120,
        refreshHz = 0,
    )
}

fun readGlobalDefaults(prefs: SharedPreferences): GlobalDefaults {
    val rawFps = prefs.getInt("target_fps", 120)
    return GlobalDefaults(
        enabled = prefs.getBoolean("enabled", true),
        memc = prefs.getBoolean("memc", true),
        vsr = prefs.getBoolean("vsr", true),
        display = prefs.getBoolean("display", true),
        tools = prefs.getBoolean("tools", true),
        gpuControl = prefs.getBoolean("gpu_control", true),
        monsterPlus = prefs.getBoolean("monster_plus", true),
        targetFps = if (rawFps in FPS_OPTIONS) rawFps else 120,
        bypassDevice = prefs.getBoolean("bypass_device", true),
        hideGameCenter = prefs.getBoolean("hide_game_center", true),
        perfExtraStats = prefs.getBoolean("perf_extra_stats", true),
        fpsCounterMode = Policy.normalizeFpsCounterMode(prefs.getInt("fps_counter_mode", 0)),
        rrmGlobalHz = Policy.normalizeRefreshHz(prefs.getInt("rrm_global_hz", 0)),
        rrmPriority = Policy.normalizePriority(prefs.getInt("rrm_priority", 8)),
    )
}

fun runtimePrefs(ctx: Context): SharedPreferences =
    ctx.createDeviceProtectedStorageContext().getSharedPreferences("runtime_status", 0)

private fun readLocalSysProp(key: String): String = try {
    val cls = Class.forName("android.os.SystemProperties")
    cls.getMethod("get", String::class.java, String::class.java).invoke(null, key, "") as? String ?: ""
} catch (_: Throwable) {
    ""
}

fun readDiagnostics(
    ctx: Context,
    prefs: SharedPreferences,
    runtime: SharedPreferences,
    appVersionName: String,
    probing: Boolean,
): ModuleDiagnostics {
    val selfHookActive = ModuleStatus.isXposedActive()
    val xposedApi = ModuleStatus.xposedApiVersion()
    val hookedVersion = ModuleStatus.hookedModuleVersion().orEmpty()
    val now = SystemClock.elapsedRealtime()
    val currentBoot = try {
        Settings.Global.getInt(ctx.contentResolver, "boot_count", -1)
    } catch (_: Throwable) {
        -1
    }

    fun inspectScope(pkg: String, label: String, legacyFallback: Boolean = false): ScopeHealth {
        val rawHb = runtime.getLong("hb_$pkg", if (legacyFallback) runtime.getLong("heartbeat", -1L) else -1L)
        val storedBoot = runtime.getInt("boot_$pkg", if (legacyFallback) runtime.getInt("boot", -1) else -1)
        val ver = runtime.getString("ver_$pkg", "").orEmpty()
        val pid = runtime.getInt("pid_$pkg", -1)
        val age = if (rawHb >= 0L) now - rawHb else -1L
        val sameBoot = currentBoot < 0 || storedBoot < 0 || storedBoot == currentBoot
        val alive = rawHb >= 0L && age >= 0L && sameBoot
        return ScopeHealth(
            pkg = pkg,
            label = label,
            active = alive,
            version = ver,
            pid = pid,
            ageMs = if (alive) age else -1L,
        )
    }

    val systemScope = inspectScope("android", "System", legacyFallback = true)
    val gameCubeScope = inspectScope("com.vivo.gamecube", "GameCube")
    val gameWatchScope = inspectScope("com.vivo.gamewatch", "GameWatch")
    val enabled = prefs.getBoolean("enabled", true)
    val gamesKnown = runtime.contains("games")
    val gameCount = runtime.getInt("game_count", 0)

    val observedVersions = listOf(hookedVersion, systemScope.version, gameCubeScope.version, gameWatchScope.version)
        .filter { it.isNotEmpty() }
    val mismatchedVersion = if (appVersionName.isNotEmpty()) {
        observedVersions.firstOrNull { it != appVersionName }.orEmpty()
    } else {
        ""
    }
    val versionMismatch = mismatchedVersion.isNotEmpty()

    val reportedChip = runtime.getString("display_chip", "").orEmpty()
    val displayChip = reportedChip.ifEmpty {
        DynamicTargets.detectDisplayChip(
            readLocalSysProp("persist.vivo.displayic.ver"),
            readLocalSysProp("ro.vivo.product.model"),
        )
    }
    val dexStatus = runtime.getString("dex_status_com.vivo.gamecube", "").orEmpty()

    val anyTargetActive = systemScope.active || gameCubeScope.active || gameWatchScope.active
    val connected = systemScope.active || (selfHookActive && anyTargetActive)

    val state = when {
        connected && enabled -> ModuleHealthState.Active
        connected && !enabled -> ModuleHealthState.Disabled
        probing -> ModuleHealthState.Probing
        selfHookActive -> ModuleHealthState.NeedsScopeOrReboot
        else -> ModuleHealthState.Inactive
    }

    return ModuleDiagnostics(
        selfHookActive = selfHookActive,
        xposedApi = xposedApi,
        hookedVersion = hookedVersion,
        systemScope = systemScope,
        gameCubeScope = gameCubeScope,
        gameWatchScope = gameWatchScope,
        enabled = enabled,
        gamesKnown = gamesKnown,
        gameCount = gameCount,
        versionMismatch = versionMismatch,
        mismatchedVersion = mismatchedVersion,
        displayChip = displayChip,
        dexStatus = dexStatus,
        state = state,
    )
}

fun parseGames(runtime: SharedPreferences): Set<String> {
    val result = LinkedHashSet<String>()
    val raw = runtime.getString("games", "").orEmpty()
    for (part in raw.split(';')) {
        val pkg = part.trim()
        if (pkg.isNotEmpty()) result.add(pkg)
    }
    return result
}

fun parseAllProfiles(prefs: SharedPreferences): Map<String, GameProfile> {
    val fallback = readGlobalDefaults(prefs).asProfile()
    val raw = prefs.getString("profiles", "{}") ?: "{}"
    return try {
        val root = JSONObject(raw)
        val map = LinkedHashMap<String, GameProfile>()
        val keys = root.keys()
        while (keys.hasNext()) {
            val pkg = keys.next()
            val obj = root.optJSONObject(pkg) ?: continue
            map[pkg] = GameProfile.fromJson(obj, fallback)
        }
        map
    } catch (_: JSONException) {
        emptyMap()
    }
}

fun saveGameProfile(
    ctx: Context,
    prefs: SharedPreferences,
    pkg: String,
    profile: GameProfile,
    language: AppLanguage,
) {
    val profiles = JSONObject(prefs.getString("profiles", "{}") ?: "{}")
    profiles.put(pkg, profile.toJson())
    val encoded = profiles.toString()
    if (encoded != ConfigContract.limited(encoded)) {
        throw IllegalStateException(
            language.tr(
                "Profile storage is full. No changes saved.",
                "Bộ nhớ profile đã đầy. Chưa lưu thay đổi.",
            ),
        )
    }
    prefs.edit().putString("profiles", encoded).apply()
    ConfigStore.publish(ctx)
}

fun importBackdropMedia(ctx: Context, uri: Uri, slotPrefix: String = "main"): Pair<String, Boolean> {
    val cr = ctx.contentResolver
    val mime = cr.getType(uri).orEmpty().lowercase(Locale.US)
    val isVideo = mime.startsWith("video/")
    val ext = when {
        mime.contains("mp4") -> ".mp4"
        mime.contains("webm") -> ".webm"
        mime.contains("mkv") -> ".mkv"
        mime.contains("png") -> ".png"
        mime.contains("webp") -> ".webp"
        mime.contains("gif") -> ".gif"
        isVideo -> ".mp4"
        else -> ".jpg"
    }
    val prefix = if (slotPrefix == "dock") "dock_" else "main_"
    val dir = BackdropProvider.mediaDir(ctx)
    dir.listFiles()?.forEach { old ->
        if (old.isFile && (old.name.startsWith(prefix) || (prefix == "main_" && old.name.startsWith("backdrop_")))) {
            old.delete()
        }
    }
    val fileName = "${prefix}${System.currentTimeMillis()}$ext"
    val dest = File(dir, fileName)
    val maxBytes = 40L * 1024L * 1024L
    var total = 0L
    cr.openInputStream(uri)?.use { input ->
        FileOutputStream(dest).use { output ->
            val buf = ByteArray(16384)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                total += n
                if (total > maxBytes) {
                    dest.delete()
                    throw IllegalStateException("Media exceeds 40 MB limit")
                }
                output.write(buf, 0, n)
            }
        }
    } ?: throw IllegalStateException("Cannot read selected file")
    return fileName to isVideo
}

fun clearBackdropFiles(ctx: Context, slotPrefix: String? = null) {
    val dir = BackdropProvider.mediaDir(ctx)
    dir.listFiles()?.forEach { f ->
        if (!f.isFile) return@forEach
        val match = when (slotPrefix) {
            "main" -> f.name.startsWith("main_") || f.name.startsWith("backdrop_")
            "dock" -> f.name.startsWith("dock_")
            else -> f.name.startsWith("main_") || f.name.startsWith("dock_") || f.name.startsWith("backdrop_")
        }
        if (match) f.delete()
    }
}

fun loadDeviceSummary(ctx: Context, language: AppLanguage): DeviceSummary {
    val pm = ctx.packageManager
    val notInstalled = language.tr("Not installed", "Chưa cài đặt")
    fun versionString(pkg: String): String = try {
        val info = pm.getPackageInfo(pkg, 0)
        "${info.versionName} (${info.longVersionCode})"
    } catch (_: PackageManager.NameNotFoundException) {
        notInstalled
    }
    val appVerName = try {
        pm.getPackageInfo(ctx.packageName, 0).versionName.orEmpty()
    } catch (_: PackageManager.NameNotFoundException) {
        ""
    }
    return DeviceSummary(
        device = "${Build.MODEL} · ${Build.DEVICE}",
        android = "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
        appVersion = versionString(ctx.packageName),
        appVersionName = appVerName,
        gameCubeVersion = versionString("com.vivo.gamecube"),
        gameWatchVersion = versionString("com.vivo.gamewatch"),
    )
}

fun loadAppLabel(pm: PackageManager, pkg: String): String = try {
    pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
} catch (_: PackageManager.NameNotFoundException) {
    pkg
} catch (_: SecurityException) {
    pkg
}

fun loadAppIconBitmap(pm: PackageManager, pkg: String, sizePx: Int): ImageBitmap {
    val icon = try {
        pm.getApplicationIcon(pkg)
    } catch (_: PackageManager.NameNotFoundException) {
        pm.defaultActivityIcon
    } catch (_: RuntimeException) {
        pm.defaultActivityIcon
    }
    val bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
    icon.setBounds(0, 0, sizePx, sizePx)
    icon.draw(Canvas(bitmap))
    return bitmap.asImageBitmap()
}

fun loadManagedAppChoices(pm: PackageManager, members: Set<String>): List<AppChoice> =
    members.map { pkg -> AppChoice(loadAppLabel(pm, pkg), pkg) }

fun loadInstallableUserApps(
    ctx: Context,
    existingMembers: Set<String>,
    language: AppLanguage,
): List<AppChoice> {
    val pm = ctx.packageManager
    val selfPkg = ctx.packageName
    val loaded = ArrayList<AppChoice>()
    for (app in pm.getInstalledApplications(0)) {
        val isSystem = (app.flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) != 0
        if (!app.enabled || isSystem || app.packageName == selfPkg || existingMembers.contains(app.packageName)) {
            continue
        }
        if (pm.getLaunchIntentForPackage(app.packageName) == null) continue
        loaded.add(AppChoice(pm.getApplicationLabel(app).toString(), app.packageName))
    }
    val collator = Collator.getInstance(if (language == AppLanguage.Vi) Locale.forLanguageTag("vi") else Locale.ENGLISH)
    loaded.sortWith { a, b ->
        val order = collator.compare(a.name, b.name)
        if (order != 0) order else a.pkg.compareTo(b.pkg)
    }
    return loaded
}

fun matchesAppQuery(app: AppChoice, query: String): Boolean {
    val key = query.trim().lowercase(Locale.ROOT)
    if (key.isEmpty()) return true
    return app.name.lowercase(Locale.ROOT).contains(key) ||
        app.pkg.lowercase(Locale.ROOT).contains(key)
}
