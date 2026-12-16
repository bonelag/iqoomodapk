package io.github.vivogameunlock;

import java.io.File;
import java.lang.ref.SoftReference;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Resolves obfuscated GameCube / GameWatch / System hooks dynamically from target APK DEX bytecode
 * so features survive GameCube updates and work across Vivo/iQOO devices (Bypass / All-Device mode).
 */
public final class DynamicTargets {
    private static final ConcurrentHashMap<String, SoftReference<GameCubeTargets>> GAMECUBE_CACHE =
            new ConcurrentHashMap<>();

    private DynamicTargets() { }

    public static final class MethodTarget {
        public final String className;
        public final String methodName;
        public final String proto;

        public MethodTarget(String className, String methodName, String proto) {
            this.className = className;
            this.methodName = methodName;
            this.proto = proto;
        }

        @Override public String toString() {
            return className + "." + methodName + proto;
        }

        @Override public boolean equals(Object o) {
            if (!(o instanceof MethodTarget)) return false;
            MethodTarget other = (MethodTarget) o;
            return className.equals(other.className) && methodName.equals(other.methodName) && proto.equals(other.proto);
        }

        @Override public int hashCode() {
            return (className.hashCode() * 31 + methodName.hashCode()) * 31 + proto.hashCode();
        }
    }

    public static final class GpuTargets {
        public final MethodTarget displayGate; // static ()Z gating DISPLAY_SETTINGS feature
        public final String switchLoaderClass;
        public final String switchLoaderMethod;
        public final String switchLoaderThirdParamClass;
        public final String tileItemClass;
        public final String tileTypeGetter;
        public final String tileVisibleSetter;
        public final String switchClickClass;
        public final String switchClickMethod;
        public final String sidebarFieldOnClick;
        public final String sidebarDismissMethod;
        public final String gpuLauncherFieldOnClick;
        public final String gpuLauncherClass;
        public final String gpuLauncherShowMethod;
        public final String qcomSaveClass;
        public final String mtkSaveClass;
        public final String saveMethod;
        public final List<MethodTarget> vrsContextGates;
        public final List<MethodTarget> vrsPackageGates;

        GpuTargets(MethodTarget displayGate, String switchLoaderClass, String switchLoaderMethod,
                   String switchLoaderThirdParamClass, String tileItemClass, String tileTypeGetter,
                   String tileVisibleSetter, String switchClickClass, String switchClickMethod,
                   String sidebarFieldOnClick, String sidebarDismissMethod, String gpuLauncherFieldOnClick,
                   String gpuLauncherClass, String gpuLauncherShowMethod, String qcomSaveClass,
                   String mtkSaveClass, String saveMethod, List<MethodTarget> vrsContextGates,
                   List<MethodTarget> vrsPackageGates) {
            this.displayGate = displayGate;
            this.switchLoaderClass = switchLoaderClass;
            this.switchLoaderMethod = switchLoaderMethod;
            this.switchLoaderThirdParamClass = switchLoaderThirdParamClass;
            this.tileItemClass = tileItemClass;
            this.tileTypeGetter = tileTypeGetter;
            this.tileVisibleSetter = tileVisibleSetter;
            this.switchClickClass = switchClickClass;
            this.switchClickMethod = switchClickMethod;
            this.sidebarFieldOnClick = sidebarFieldOnClick;
            this.sidebarDismissMethod = sidebarDismissMethod;
            this.gpuLauncherFieldOnClick = gpuLauncherFieldOnClick;
            this.gpuLauncherClass = gpuLauncherClass;
            this.gpuLauncherShowMethod = gpuLauncherShowMethod;
            this.qcomSaveClass = qcomSaveClass;
            this.mtkSaveClass = mtkSaveClass;
            this.saveMethod = saveMethod;
            this.vrsContextGates = vrsContextGates;
            this.vrsPackageGates = vrsPackageGates;
        }

        public boolean isReady() {
            return (displayGate != null || (switchLoaderClass != null && tileVisibleSetter != null))
                    && (!vrsContextGates.isEmpty() || !vrsPackageGates.isEmpty() || switchClickClass != null);
        }
    }

    public static final class AppearanceTargets {
        public final String expandPageRepaintMethod; // EdgeExpandPageView repaint method ()V
        public final String dockRepaintMethod;       // EdgeDockView repaint method (View)V
        public final String baseDockThemeClass;      // BaseEdgeDockView$a
        public final String baseDockThemeField;      // View field on BaseEdgeDockView$a
        public final String baseDockThemeMethod;     // (Drawable)V on BaseEdgeDockView$a
        public final String basePanelBgClass;        // BaseEdgeGameModeView
        public final String basePanelBgMethod;       // (View, EdgeExpandPageView, int)V

        AppearanceTargets(String expandPageRepaintMethod, String dockRepaintMethod,
                          String baseDockThemeClass, String baseDockThemeField, String baseDockThemeMethod,
                          String basePanelBgClass, String basePanelBgMethod) {
            this.expandPageRepaintMethod = expandPageRepaintMethod;
            this.dockRepaintMethod = dockRepaintMethod;
            this.baseDockThemeClass = baseDockThemeClass;
            this.baseDockThemeField = baseDockThemeField;
            this.baseDockThemeMethod = baseDockThemeMethod;
            this.basePanelBgClass = basePanelBgClass;
            this.basePanelBgMethod = basePanelBgMethod;
        }
    }

    public static final class GameCenterTargets {
        public final String tipButtonField;     // TipRadioButton field on EdgeDockView / BaseEdgeDockView
        public final String tipButtonOwner;     // declaring class of tipButtonField

        GameCenterTargets(String tipButtonOwner, String tipButtonField) {
            this.tipButtonOwner = tipButtonOwner;
            this.tipButtonField = tipButtonField;
        }
    }

    public static final class FpsTargets {
        public final String fpsManagerClass;
        public final String statusPanelClass;
        public final String fpsSupportMethod;       // (Z)Z on FpsManager
        public final String fpsReadMethod;          // (Z)F on FpsManager
        public final List<MethodTarget> fpsGates;   // ()Z gates on com.vivo.common.a / framedisplay

        FpsTargets(String fpsManagerClass, String statusPanelClass, String fpsSupportMethod,
                   String fpsReadMethod, List<MethodTarget> fpsGates) {
            this.fpsManagerClass = fpsManagerClass;
            this.statusPanelClass = statusPanelClass;
            this.fpsSupportMethod = fpsSupportMethod;
            this.fpsReadMethod = fpsReadMethod;
            this.fpsGates = fpsGates;
        }
    }

    public static final class MonsterPlusTargets {
        public final String modeShiftBarClass;
        public final MethodTarget backClipGate;      // modeshift.a.a()Z (OEM cooler connected check)
        public final List<MethodTarget> supportGates; // com.vivo.common.a ()Z Monster+ support gates

        MonsterPlusTargets(String modeShiftBarClass, MethodTarget backClipGate,
                           List<MethodTarget> supportGates) {
            this.modeShiftBarClass = modeShiftBarClass;
            this.backClipGate = backClipGate;
            this.supportGates = supportGates;
        }
    }

    public static final class PerfStatsTargets {
        public final String statusPanelClass;
        public final String cpuHelperClass;
        public final String cpuSingleton;
        public final String cpuCurFreqMethod;
        public final String cpuMaxFreqMethod;
        public final String cpuFallbackUsageMethod;
        public final String gpuHelperClass;
        public final String gpuSingleton;
        public final String gpuUsageMethod;
        public final String tempHelperClass;
        public final String tempPathField;
        public final String tempReadLineMethod;
        public final String tempBoardMethod;
        public final String tempShellMethod;

        PerfStatsTargets(String statusPanelClass,
                         String cpuHelperClass, String cpuSingleton,
                         String cpuCurFreqMethod, String cpuMaxFreqMethod, String cpuFallbackUsageMethod,
                         String gpuHelperClass, String gpuSingleton, String gpuUsageMethod,
                         String tempHelperClass, String tempPathField, String tempReadLineMethod,
                         String tempBoardMethod, String tempShellMethod) {
            this.statusPanelClass = statusPanelClass;
            this.cpuHelperClass = cpuHelperClass;
            this.cpuSingleton = cpuSingleton;
            this.cpuCurFreqMethod = cpuCurFreqMethod;
            this.cpuMaxFreqMethod = cpuMaxFreqMethod;
            this.cpuFallbackUsageMethod = cpuFallbackUsageMethod;
            this.gpuHelperClass = gpuHelperClass;
            this.gpuSingleton = gpuSingleton;
            this.gpuUsageMethod = gpuUsageMethod;
            this.tempHelperClass = tempHelperClass;
            this.tempPathField = tempPathField;
            this.tempReadLineMethod = tempReadLineMethod;
            this.tempBoardMethod = tempBoardMethod;
            this.tempShellMethod = tempShellMethod;
        }
    }

    public static final class CoreTargets {
        public final String currentGameClass;
        public final String currentGameSingleton;
        public final String currentGameMethod;
        public final String featureGateClass;
        public final String featureGateMethod;
        public final String vsrUtilClass;
        public final String soundHelperClass;
        public final String gyroHelperClass;
        public final String voiceHelperClass;
        public final String voiceRecorderClass;
        public final String displayChip; // e.g. Q1/Q2/Q3/X5/Standard
        public final List<MethodTarget> configuredFunctionGates; // static (ConfiguredFunction, String)Z in utils.*
        public final List<MethodTarget> quickSwitchGates;        // static (QuickSwitchItemType, String)Z in utils.*

        CoreTargets(String currentGameClass, String currentGameSingleton, String currentGameMethod,
                    String featureGateClass, String featureGateMethod, String vsrUtilClass,
                    String soundHelperClass, String gyroHelperClass, String voiceHelperClass,
                    String voiceRecorderClass, String displayChip,
                    List<MethodTarget> configuredFunctionGates, List<MethodTarget> quickSwitchGates) {
            this.currentGameClass = currentGameClass;
            this.currentGameSingleton = currentGameSingleton;
            this.currentGameMethod = currentGameMethod;
            this.featureGateClass = featureGateClass;
            this.featureGateMethod = featureGateMethod;
            this.vsrUtilClass = vsrUtilClass;
            this.soundHelperClass = soundHelperClass;
            this.gyroHelperClass = gyroHelperClass;
            this.voiceHelperClass = voiceHelperClass;
            this.voiceRecorderClass = voiceRecorderClass;
            this.displayChip = displayChip;
            this.configuredFunctionGates = configuredFunctionGates;
            this.quickSwitchGates = quickSwitchGates;
        }
    }

    public static final class GameCubeTargets {
        public final CoreTargets core;
        public final GpuTargets gpu;
        public final AppearanceTargets appearance;
        public final GameCenterTargets gameCenter;
        public final FpsTargets fps;
        public final MonsterPlusTargets monsterPlus;
        public final PerfStatsTargets perfStats;
        public final long scanTimeMs;

        GameCubeTargets(CoreTargets core, GpuTargets gpu, AppearanceTargets appearance,
                        GameCenterTargets gameCenter, FpsTargets fps, MonsterPlusTargets monsterPlus,
                        PerfStatsTargets perfStats, long scanTimeMs) {
            this.core = core;
            this.gpu = gpu;
            this.appearance = appearance;
            this.gameCenter = gameCenter;
            this.fps = fps;
            this.monsterPlus = monsterPlus;
            this.perfStats = perfStats;
            this.scanTimeMs = scanTimeMs;
        }

        public String summary() {
            return "scanMs=" + scanTimeMs
                    + " chip=" + (core != null ? core.displayChip : "?")
                    + " curGame=" + (core != null && core.currentGameClass != null)
                    + " cfGates=" + (core != null ? core.configuredFunctionGates.size() : 0)
                    + " qsGates=" + (core != null ? core.quickSwitchGates.size() : 0)
                    + " gpu=" + (gpu != null && gpu.isReady())
                    + " vrsCtx=" + (gpu != null ? gpu.vrsContextGates.size() : 0)
                    + " vrsPkg=" + (gpu != null ? gpu.vrsPackageGates.size() : 0)
                    + " appear=" + (appearance != null && appearance.basePanelBgMethod != null)
                    + " gcHide=" + (gameCenter != null && gameCenter.tipButtonField != null)
                    + " fps=" + (fps != null && (!fps.fpsGates.isEmpty() || fps.fpsManagerClass != null))
                    + " monsterPlus=" + (monsterPlus != null && monsterPlus.backClipGate != null)
                    + " perf=" + (perfStats != null && perfStats.gpuHelperClass != null);
        }
    }

    public static String detectDisplayChip(String displayIcProp, String productModel) {
        if (displayIcProp != null && !displayIcProp.trim().isEmpty()) {
            String upper = displayIcProp.trim().toUpperCase(java.util.Locale.ROOT);
            String[] parts = upper.split("_");
            if (parts.length >= 3 && parts[1].startsWith("DPIC")) {
                if (parts[2].startsWith("Q3")) return "Q3";
                if (parts[2].startsWith("Q2")) return "Q2";
                if (parts[2].startsWith("Q1")) return "Q1";
            }
            if (upper.contains("Q3")) return "Q3";
            if (upper.contains("Q2")) return "Q2";
            if (upper.contains("Q1")) return "Q1";
            if (upper.contains("X7")) return "Pixelworks X7";
            if (upper.contains("X5")) return "Pixelworks X5";
        }
        if ("PD2352".equals(productModel)) return "Pixelworks X5";
        return "Standard";
    }

    public static GameCubeTargets resolveGameCube(File apkFile, String displayChip) {
        if (apkFile == null || !apkFile.isFile() || !apkFile.canRead()) return null;
        String key;
        try {
            key = apkFile.getCanonicalPath() + "|" + apkFile.length() + "|" + apkFile.lastModified() + "|" + displayChip;
        } catch (Throwable ignored) {
            key = apkFile.getAbsolutePath() + "|" + apkFile.length() + "|" + apkFile.lastModified() + "|" + displayChip;
        }
        SoftReference<GameCubeTargets> cachedRef = GAMECUBE_CACHE.get(key);
        GameCubeTargets cached = cachedRef != null ? cachedRef.get() : null;
        if (cached != null) return cached;

        long t0 = System.currentTimeMillis();
        try {
            DexScanner.DexIndex index = DexScanner.openApk(apkFile);
            CoreTargets core = resolveCore(index, displayChip);
            GpuTargets gpu = resolveGpu(index);
            AppearanceTargets appearance = resolveAppearance(index);
            GameCenterTargets gameCenter = resolveGameCenter(index);
            FpsTargets fps = resolveFps(index);
            MonsterPlusTargets monsterPlus = resolveMonsterPlus(index);
            PerfStatsTargets perfStats = resolvePerfStats(index);
            GameCubeTargets result = new GameCubeTargets(core, gpu, appearance, gameCenter, fps, monsterPlus,
                    perfStats, Math.max(0L, System.currentTimeMillis() - t0));
            GAMECUBE_CACHE.put(key, new SoftReference<>(result));
            return result;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static CoreTargets resolveCore(DexScanner.DexIndex index, String displayChip) {
        String curGameClass = null, curGameSingleton = null, curGameMethod = null;
        // Look inside GpuPanelView.<init>(Context) or known singleton for current foreground game package getter.
        DexScanner.DexClass gpuPanel = index.findClass("com.vivo.gameassistant.controlpanel.GpuPanelView");
        if (gpuPanel != null) {
            for (DexScanner.DexMethod m : gpuPanel.methods()) {
                if ("<init>".equals(m.name) && m.hasParams("Landroid/content/Context;")) {
                    List<DexScanner.CallRef> calls = m.body().calls;
                    for (int i = 0; i + 1 < calls.size(); i++) {
                        DexScanner.CallRef c1 = calls.get(i);
                        DexScanner.CallRef c2 = calls.get(i + 1);
                        if (c1.ownerDescriptor.equals(c2.ownerDescriptor)
                                && c1.proto.equals("()" + c1.ownerDescriptor)
                                && c2.proto.equals("()Ljava/lang/String;")
                                && c1.ownerClassName.startsWith("com.vivo.gameassistant.")) {
                            curGameClass = c1.ownerClassName;
                            curGameSingleton = c1.name;
                            curGameMethod = c2.name;
                            break;
                        }
                    }
                }
            }
        }

        // Feature & quick-switch gates in com.vivo.gameassistant.utils.* (survives ProGuard renames across OEM updates)
        String featClass = null, featMethod = null;
        String cfDesc = "Lcom/vivo/common/supportlist/pojo/ConfiguredFunction;";
        String qsitDesc = "Lcom/vivo/gameassistant/homegui/sideslide/controlcenter/switches/model/QuickSwitchItemType;";
        Set<MethodTarget> cfGates = new LinkedHashSet<>();
        Set<MethodTarget> qsGates = new LinkedHashSet<>();
        for (DexScanner.DexClass c : index.classesWithPrefix("com.vivo.gameassistant.utils.")) {
            for (DexScanner.DexMethod m : c.methods()) {
                if (!Modifier.isStatic(m.accessFlags) || !"Z".equals(m.returnType)) continue;
                if (m.hasParams(cfDesc, "Ljava/lang/String;")) {
                    cfGates.add(new MethodTarget(c.className, m.name, m.proto));
                } else if (m.hasParams(qsitDesc, "Ljava/lang/String;")) {
                    qsGates.add(new MethodTarget(c.className, m.name, m.proto));
                } else if (featClass == null && m.hasParams(cfDesc)) {
                    featClass = c.className;
                    featMethod = m.name;
                }
            }
        }

        String vsrUtil = findSingleClassByString(index, "isVSRPostProcessingWhitelistApp");
        String soundHelper = findSingleClassByString(index, "isSupportGameCustomSound:");
        String gyroHelper = findSingleClassByString(index, "registerGestureSensor 100HZ");
        String voiceHelper = findSingleClassByString(index, "showSensorUseDialogForPackageName");
        String voiceRecorder = findSingleClassByString(index, "record_voice");
        return new CoreTargets(curGameClass, curGameSingleton, curGameMethod,
                featClass, featMethod, vsrUtil, soundHelper, gyroHelper, voiceHelper, voiceRecorder, displayChip,
                Collections.unmodifiableList(new ArrayList<>(cfGates)),
                Collections.unmodifiableList(new ArrayList<>(qsGates)));
    }

    private static GpuTargets resolveGpu(DexScanner.DexIndex index) {
        String cfDesc = "Lcom/vivo/common/supportlist/pojo/ConfiguredFunction;";
        String qsitDesc = "Lcom/vivo/gameassistant/homegui/sideslide/controlcenter/switches/model/QuickSwitchItemType;";

        DexScanner.DexClass cfClass = index.findClass("com.vivo.common.supportlist.pojo.ConfiguredFunction");
        String displaySettingsField = cfClass != null ? cfClass.findEnumFieldName("DISPLAY_SETTINGS") : "DISPLAY_SETTINGS";
        if (displaySettingsField == null) displaySettingsField = "DISPLAY_SETTINGS";

        DexScanner.DexClass qsitClass = index.findClass("com.vivo.gameassistant.homegui.sideslide.controlcenter.switches.model.QuickSwitchItemType");
        String displaySettingTileField = qsitClass != null ? qsitClass.findEnumFieldName("DISPLAY_SETTING") : "DISPLAY_SETTING";
        if (displaySettingTileField == null) displaySettingTileField = "DISPLAY_SETTING";

        // 1. Display settings gate: static ()Z in com.vivo.gameassistant.utils.* referencing ConfiguredFunction.DISPLAY_SETTINGS (even if obfuscated!)
        MethodTarget displayGate = null;
        for (DexScanner.DexClass c : index.classesWithPrefix("com.vivo.gameassistant.utils.")) {
            for (DexScanner.DexMethod m : c.methods()) {
                if (Modifier.isStatic(m.accessFlags) && m.paramTypes.isEmpty() && "Z".equals(m.returnType)) {
                    DexScanner.MethodBody body = m.body();
                    if (body.accessesField(cfDesc, displaySettingsField, cfDesc)
                            || body.hasString("display_settings")) {
                        displayGate = new MethodTarget(c.className, m.name, m.proto);
                        break;
                    }
                }
            }
            if (displayGate != null) break;
        }

        // 2. VRS gates inside GpuPanelView.<init>(Context)
        Set<MethodTarget> vrsContext = new LinkedHashSet<>();
        Set<MethodTarget> vrsPackage = new LinkedHashSet<>();
        DexScanner.DexClass gpuPanel = index.findClass("com.vivo.gameassistant.controlpanel.GpuPanelView");
        if (gpuPanel != null) {
            for (DexScanner.DexMethod m : gpuPanel.methods()) {
                if ("<init>".equals(m.name) && m.hasParams("Landroid/content/Context;")) {
                    DexScanner.MethodBody body = m.body();
                    if (body.hasStringContaining("isCurrentProductionSupportAutoVRS=")
                            || body.hasStringContaining("isCurrentProductionSupportAIVRS=")) {
                        for (DexScanner.CallRef call : body.calls) {
                            if (!call.ownerClassName.startsWith("com.vivo.")) continue;
                            if ("(Landroid/content/Context;)Z".equals(call.proto)) {
                                vrsContext.add(new MethodTarget(call.ownerClassName, call.name, call.proto));
                            } else if ("(Ljava/lang/String;)Z".equals(call.proto)) {
                                vrsPackage.add(new MethodTarget(call.ownerClassName, call.name, call.proto));
                            }
                        }
                    }
                }
            }
        }

        // 3. QualcommSaveStrategy & MTKSaveStrategy save method (Context, Z, String, [String)V
        String qcomSaveClass = null, mtkSaveClass = null, saveMethod = null;
        for (DexScanner.DexClass c : index.classesReferencingString("QualcommSaveStrategy", false)) {
            for (DexScanner.DexMethod m : c.methods()) {
                if ("V".equals(m.returnType) && m.hasParams("Landroid/content/Context;", "Z", "Ljava/lang/String;", "[Ljava/lang/String;")) {
                    qcomSaveClass = c.className;
                    saveMethod = m.name;
                    break;
                }
            }
            if (qcomSaveClass != null) break;
        }
        for (DexScanner.DexClass c : index.classesReferencingString("MTKSaveStrategy", false)) {
            for (DexScanner.DexMethod m : c.methods()) {
                if ("V".equals(m.returnType) && m.hasParams("Landroid/content/Context;", "Z", "Ljava/lang/String;", "[Ljava/lang/String;")) {
                    mtkSaveClass = c.className;
                    if (saveMethod == null) saveMethod = m.name;
                    break;
                }
            }
            if (mtkSaveClass != null) break;
        }

        // 4. QuickSwitch sidebar tile loader: unique 7-arg (Context, MultiDisplayManager, *, Z, Z, List, List)V
        String switchLoaderClass = null, switchLoaderMethod = null, switchLoaderThirdParam = null;
        String tileItemClass = null, tileTypeGetter = null, tileVisibleSetter = null;
        String switchClickClass = null, switchClickMethod = null;
        String sidebarField = null, sidebarDismiss = null;
        String gpuLauncherField = null, gpuLauncherClass = null, gpuLauncherShow = null;

        for (DexScanner.DexClass c : index.allClasses()) {
            for (DexScanner.DexMethod cand : c.methods()) {
                if ("V".equals(cand.returnType) && cand.paramTypes.size() == 7
                        && "Landroid/content/Context;".equals(cand.paramTypes.get(0))
                        && "Landroid/multidisplay/MultiDisplayManager;".equals(cand.paramTypes.get(1))
                        && "Z".equals(cand.paramTypes.get(3))
                        && "Z".equals(cand.paramTypes.get(4))
                        && "Ljava/util/List;".equals(cand.paramTypes.get(5))
                        && "Ljava/util/List;".equals(cand.paramTypes.get(6))) {
                    switchLoaderClass = c.className;
                    switchLoaderMethod = cand.name;
                    switchLoaderThirdParam = DexScanner.toClassName(cand.paramTypes.get(2));
                    break;
                }
            }
            if (switchLoaderClass != null) break;
        }

        // Find TileItem class: has non-static ()QuickSwitchItemType getter and (Z)V visibility setter
        for (DexScanner.DexClass c : index.allClasses()) {
            if (!c.className.startsWith("com.vivo.gameassistant.homegui.sideslide.")) continue;
            String getter = null;
            List<String> boolSetters = new ArrayList<>();
            for (DexScanner.DexMethod m : c.methods()) {
                if (Modifier.isStatic(m.accessFlags)) continue;
                if (m.paramTypes.isEmpty() && qsitDesc.equals(m.returnType)) {
                    getter = m.name;
                } else if ("V".equals(m.returnType) && m.hasParams("Z")) {
                    boolSetters.add(m.name);
                }
            }
            if (getter != null && !boolSetters.isEmpty()) {
                tileItemClass = c.className;
                tileTypeGetter = getter;
                // Identify the most frequently called (Z)V setter on TileItem inside the 7-arg switch loader (setVisible/setShow)
                if (switchLoaderClass != null) {
                    DexScanner.DexClass loaderCls = index.findClass(switchLoaderClass);
                    if (loaderCls != null) {
                        Map<String, Integer> counts = new LinkedHashMap<>();
                        for (DexScanner.DexMethod lm : loaderCls.methods()) {
                            if (lm.name.equals(switchLoaderMethod)) {
                                for (DexScanner.CallRef call : lm.body().calls) {
                                    if (c.descriptor.equals(call.ownerDescriptor) && "(Z)V".equals(call.proto)) {
                                        counts.put(call.name, counts.getOrDefault(call.name, 0) + 1);
                                    }
                                }
                            }
                        }
                        int best = 0;
                        for (Map.Entry<String, Integer> entry : counts.entrySet()) {
                            if (entry.getValue() > best) {
                                best = entry.getValue();
                                tileVisibleSetter = entry.getKey();
                            }
                        }
                    }
                }
                break;
            }
        }

        // Find click handler taking (TileItem, View)V that launches the GpuPanelView wrapper (works even when switchClickClass is obfuscated like fb.d0!)
        if (tileItemClass != null) {
            String tileDesc = DexScanner.toDescriptor(tileItemClass);
            for (DexScanner.DexClass c : index.allClasses()) {
                for (DexScanner.DexMethod m : c.methods()) {
                    if (!Modifier.isStatic(m.accessFlags) && "V".equals(m.returnType)
                            && m.hasParams(tileDesc, "Landroid/view/View;")) {
                        DexScanner.MethodBody body = m.body();
                        if (!body.accessesField(qsitDesc, displaySettingTileField, qsitDesc)
                                && !body.accessesField(qsitDesc, "DISPLAY_SETTING", qsitDesc)) {
                            // Also check if this method directly invokes a (J)V method on a GpuPanelView launcher class
                            boolean hasLauncherCall = false;
                            for (DexScanner.CallRef call : body.calls) {
                                if ("(J)V".equals(call.proto)) {
                                    DexScanner.DexClass target = index.findClass(call.ownerClassName);
                                    if (target != null && classUsesGpuPanel(target)) {
                                        hasLauncherCall = true;
                                        break;
                                    }
                                }
                            }
                            if (!hasLauncherCall) continue;
                        }
                        switchClickClass = c.className;
                        switchClickMethod = m.name;
                        for (DexScanner.CallRef call : body.calls) {
                            if ("(J)V".equals(call.proto) && !call.ownerClassName.startsWith("android.")
                                    && !call.ownerClassName.startsWith("java.")) {
                                DexScanner.DexClass target = index.findClass(call.ownerClassName);
                                if (target != null && classUsesGpuPanel(target)) {
                                    gpuLauncherClass = target.className;
                                    gpuLauncherShow = call.name;
                                    for (DexScanner.DexField f : c.fields()) {
                                        if (target.descriptor.equals(f.typeDescriptor)) {
                                            gpuLauncherField = f.name;
                                            break;
                                        }
                                    }
                                    break;
                                }
                            }
                        }
                        // Find sidebar dismiss helper field & ()V method (most frequently called field.method()V in switch click handler)
                        Map<String, Integer> dismissCounts = new LinkedHashMap<>();
                        Map<String, String> dismissMethodMap = new LinkedHashMap<>();
                        for (DexScanner.DexField f : c.fields()) {
                            if (Modifier.isStatic(f.accessFlags)) continue;
                            if (gpuLauncherClass != null && DexScanner.toDescriptor(gpuLauncherClass).equals(f.typeDescriptor)) continue;
                            if (f.typeDescriptor.startsWith("Landroid/") || f.typeDescriptor.startsWith("Ljava/")) continue;
                            for (DexScanner.CallRef call : body.calls) {
                                if (f.typeDescriptor.equals(call.ownerDescriptor) && "()V".equals(call.proto)) {
                                    dismissCounts.put(f.name, dismissCounts.getOrDefault(f.name, 0) + 1);
                                    dismissMethodMap.put(f.name, call.name);
                                }
                            }
                        }
                        int bestDismiss = 0;
                        for (Map.Entry<String, Integer> entry : dismissCounts.entrySet()) {
                            if (entry.getValue() > bestDismiss) {
                                bestDismiss = entry.getValue();
                                sidebarField = entry.getKey();
                                sidebarDismiss = dismissMethodMap.get(entry.getKey());
                            }
                        }
                        break;
                    }
                }
                if (switchClickClass != null) break;
            }
        }

        return new GpuTargets(
                displayGate, switchLoaderClass, switchLoaderMethod, switchLoaderThirdParam,
                tileItemClass, tileTypeGetter, tileVisibleSetter,
                switchClickClass, switchClickMethod, sidebarField, sidebarDismiss,
                gpuLauncherField, gpuLauncherClass, gpuLauncherShow,
                qcomSaveClass, mtkSaveClass, saveMethod,
                new ArrayList<>(vrsContext), new ArrayList<>(vrsPackage));
    }

    private static boolean classUsesGpuPanel(DexScanner.DexClass cls) {
        String gpuDesc = "Lcom/vivo/gameassistant/controlpanel/GpuPanelView;";
        for (DexScanner.DexField f : cls.fields()) {
            if (gpuDesc.equals(f.typeDescriptor)) return true;
        }
        for (DexScanner.DexMethod m : cls.methods()) {
            for (DexScanner.CallRef c : m.body().calls) {
                if (gpuDesc.equals(c.ownerDescriptor)) return true;
            }
        }
        return false;
    }

    private static AppearanceTargets resolveAppearance(DexScanner.DexIndex index) {
        String expandRepaint = null;
        DexScanner.DexClass expand = index.findClass("com.vivo.gameassistant.homegui.sideslide.expandpage.window.EdgeExpandPageView");
        if (expand != null) {
            for (DexScanner.DexMethod m : expand.methods()) {
                if (!Modifier.isStatic(m.accessFlags) && "V".equals(m.returnType) && m.paramTypes.isEmpty()
                        && !"<init>".equals(m.name)) {
                    expandRepaint = m.name;
                    break;
                }
            }
        }

        String dockRepaint = null;
        DexScanner.DexClass dock = index.findClass("com.vivo.gameassistant.homegui.sideslide.dock.view.EdgeDockView");
        if (dock != null) {
            for (DexScanner.DexMethod m : dock.methods()) {
                if (!Modifier.isStatic(m.accessFlags) && "V".equals(m.returnType) && m.hasParams("Landroid/view/View;")) {
                    if (m.body().callsMethod(null, "setBackground", "(Landroid/graphics/drawable/Drawable;)V")
                            || m.body().callsMethod(null, "setBackgroundDrawable", "(Landroid/graphics/drawable/Drawable;)V")) {
                        dockRepaint = m.name;
                        break;
                    }
                }
            }
        }

        String baseDockThemeClass = null, baseDockThemeField = null, baseDockThemeMethod = null;
        for (DexScanner.DexClass c : index.classesWithPrefix("com.vivo.gameassistant.gametheme.BaseEdgeDockView$")) {
            for (DexScanner.DexMethod m : c.methods()) {
                if (!Modifier.isStatic(m.accessFlags) && "V".equals(m.returnType)
                        && m.hasParams("Landroid/graphics/drawable/Drawable;")
                        && m.body().callsMethod("Landroid/view/View;", "setBackground", "(Landroid/graphics/drawable/Drawable;)V")) {
                    for (DexScanner.DexField f : c.fields()) {
                        if ("Landroid/view/View;".equals(f.typeDescriptor)) {
                            baseDockThemeClass = c.className;
                            baseDockThemeField = f.name;
                            baseDockThemeMethod = m.name;
                            break;
                        }
                    }
                }
                if (baseDockThemeClass != null) break;
            }
            if (baseDockThemeClass != null) break;
        }

        String basePanelBgClass = null, basePanelBgMethod = null;
        DexScanner.DexClass basePanel = index.findClass("com.vivo.gameassistant.gametheme.BaseEdgeGameModeView");
        String expandDesc = "Lcom/vivo/gameassistant/homegui/sideslide/expandpage/window/EdgeExpandPageView;";
        if (basePanel != null) {
            for (DexScanner.DexMethod m : basePanel.methods()) {
                if (!Modifier.isStatic(m.accessFlags) && "V".equals(m.returnType)
                        && m.hasParams("Landroid/view/View;", expandDesc, "I")) {
                    basePanelBgClass = basePanel.className;
                    basePanelBgMethod = m.name;
                    break;
                }
            }
        }

        return new AppearanceTargets(expandRepaint, dockRepaint,
                baseDockThemeClass, baseDockThemeField, baseDockThemeMethod,
                basePanelBgClass, basePanelBgMethod);
    }

    private static GameCenterTargets resolveGameCenter(DexScanner.DexIndex index) {
        String tipDesc = "Lcom/vivo/gameassistant/view/TipRadioButton;";
        for (String clsName : new String[]{
                "com.vivo.gameassistant.homegui.sideslide.dock.view.EdgeDockView",
                "com.vivo.gameassistant.gametheme.BaseEdgeDockView"}) {
            DexScanner.DexClass cls = index.findClass(clsName);
            if (cls == null) continue;
            for (DexScanner.DexField f : cls.fields()) {
                if (!Modifier.isStatic(f.accessFlags) && tipDesc.equals(f.typeDescriptor)) {
                    return new GameCenterTargets(cls.className, f.name);
                }
            }
        }
        return new GameCenterTargets(null, null);
    }

    private static FpsTargets resolveFps(DexScanner.DexIndex index) {
        String mgrClass = null, supportMethod = null, readMethod = null;
        DexScanner.DexClass fpsMgr = index.findClass("com.vivo.gameassistant.framedisplay.FpsManager");
        if (fpsMgr != null) {
            mgrClass = fpsMgr.className;
            for (DexScanner.DexMethod m : fpsMgr.methods()) {
                if (Modifier.isStatic(m.accessFlags)) continue;
                if ("Z".equals(m.returnType) && m.hasParams("Z") && supportMethod == null) {
                    supportMethod = m.name;
                } else if ("F".equals(m.returnType) && m.hasParams("Z") && readMethod == null) {
                    readMethod = m.name;
                }
            }
        }
        Set<MethodTarget> gates = new LinkedHashSet<>();
        String statusPanelClass = "com.vivo.gameassistant.homegui.sideslide.controlcenter.statuspanel.PhoneStatusPanelLayout";
        DexScanner.DexClass statusPanel = index.findClass(statusPanelClass);
        if (statusPanel != null) {
            for (DexScanner.DexMethod m : statusPanel.methods()) {
                if ("onEdgeStateChanged".equals(m.name)
                        || ("V".equals(m.returnType) && m.hasParams("Landroid/content/Context;"))) {
                    for (DexScanner.CallRef call : m.body().calls) {
                        if ("com.vivo.common.a".equals(call.ownerClassName) && "()Z".equals(call.proto)) {
                            gates.add(new MethodTarget(call.ownerClassName, call.name, call.proto));
                        }
                    }
                }
            }
        } else {
            statusPanelClass = null;
        }
        for (DexScanner.DexMethod m : index.methodsReferencingString("isSupportFrameRateDisplay", false)) {
            if ("Z".equals(m.returnType) && m.paramTypes.isEmpty()) {
                gates.add(new MethodTarget(m.ownerClassName, m.name, m.proto));
            }
        }
        return new FpsTargets(mgrClass, statusPanelClass, supportMethod, readMethod, new ArrayList<>(gates));
    }

    private static MonsterPlusTargets resolveMonsterPlus(DexScanner.DexIndex index) {
        String barClass = "com.vivo.gameassistant.homegui.sideslide.panels.performance.modeshift.ModeShiftBar";
        MethodTarget backClipGate = null;
        Set<MethodTarget> supportGates = new LinkedHashSet<>();

        // Locate OEM cooler check ("backClipConnectState") and ModeShiftHelper Monster+ support checks.
        for (DexScanner.DexMethod m : index.methodsReferencingString("backClipConnectState", false)) {
            for (DexScanner.CallRef call : m.body().calls) {
                if (call.ownerClassName.contains("modeshift") && "()Z".equals(call.proto)) {
                    backClipGate = new MethodTarget(call.ownerClassName, call.name, call.proto);
                    break;
                }
            }
            DexScanner.DexClass helper = index.findClass(m.ownerClassName);
            if (helper != null) {
                for (DexScanner.DexMethod hm : helper.methods()) {
                    if (Modifier.isStatic(hm.accessFlags)) continue;
                    DexScanner.MethodBody body = hm.body();
                    // Check the ()Z method that calls com.vivo.common.a.<isSupportMonsterPlus>()Z alongside isPlusEnabled()
                    if ("Z".equals(hm.returnType) && hm.paramTypes.isEmpty() && body.calls.size() <= 4) {
                        for (DexScanner.CallRef call : body.calls) {
                            if ("com.vivo.common.a".equals(call.ownerClassName) && "()Z".equals(call.proto)) {
                                supportGates.add(new MethodTarget(call.ownerClassName, call.name, call.proto));
                            }
                        }
                    }
                    // Also capture the backClip support gate in telemetry method referencing "A325|10189" or "connect"
                    if (body.hasString("A325|10189") || body.hasString("connect")) {
                        for (DexScanner.CallRef call : body.calls) {
                            if ("com.vivo.common.a".equals(call.ownerClassName) && "()Z".equals(call.proto)) {
                                supportGates.add(new MethodTarget(call.ownerClassName, call.name, call.proto));
                            }
                        }
                    }
                }
            }
            if (backClipGate != null) break;
        }
        return new MonsterPlusTargets(barClass, backClipGate, new ArrayList<>(supportGates));
    }

    private static PerfStatsTargets resolvePerfStats(DexScanner.DexIndex index) {
        String statusPanelClass = "com.vivo.gameassistant.homegui.sideslide.controlcenter.statuspanel.PhoneStatusPanelLayout";
        if (index.findClass(statusPanelClass) == null) {
            statusPanelClass = findSingleClassByString(index, "PhoneStatusPanelLayout");
            if (statusPanelClass == null) {
                statusPanelClass = "com.vivo.gameassistant.homegui.sideslide.controlcenter.statuspanel.PhoneStatusPanelLayout";
            }
        }

        String cpuHelperClass = null, cpuSingleton = null, cpuCurFreqMethod = null, cpuMaxFreqMethod = null, cpuFallbackUsageMethod = null;
        String gpuHelperClass = null, gpuSingleton = null, gpuUsageMethod = null;

        // 1. Resolve CpuHelper (ja.b) & GpuHelper (ja.c) by log tags and singleton signature.
        List<DexScanner.DexClass> cpuHits = index.classesReferencingString("CpuHelper", true);
        DexScanner.DexClass cpuClass = null;
        for (DexScanner.DexClass c : cpuHits) {
            for (DexScanner.DexMethod m : c.methods()) {
                if (Modifier.isStatic(m.accessFlags) && m.paramTypes.isEmpty() && c.descriptor.equals(m.returnType)) {
                    cpuClass = c;
                    cpuHelperClass = c.className;
                    cpuSingleton = m.name;
                    break;
                }
            }
            if (cpuClass != null) break;
        }
        if (cpuClass != null) {
            // Find proc/stat method n() and fallback usage method o() called by n().
            for (DexScanner.DexMethod m : cpuClass.methods()) {
                if (!Modifier.isStatic(m.accessFlags) && "F".equals(m.returnType) && m.paramTypes.isEmpty()
                        && m.body().hasStringContaining("proc/stat")) {
                    for (DexScanner.CallRef call : m.body().calls) {
                        if (cpuClass.descriptor.equals(call.ownerDescriptor) && "()F".equals(call.proto)) {
                            cpuFallbackUsageMethod = call.name;
                            break;
                        }
                    }
                    break;
                }
            }
        }

        List<DexScanner.DexClass> gpuHits = index.classesReferencingString("GpuHelper", true);
        DexScanner.DexClass gpuClass = null;
        for (DexScanner.DexClass c : gpuHits) {
            for (DexScanner.DexMethod m : c.methods()) {
                if (Modifier.isStatic(m.accessFlags) && m.paramTypes.isEmpty() && c.descriptor.equals(m.returnType)) {
                    gpuClass = c;
                    gpuHelperClass = c.className;
                    gpuSingleton = m.name;
                    break;
                }
            }
            if (gpuClass != null) break;
        }
        if (gpuClass != null) {
            for (DexScanner.DexMethod m : gpuClass.methods()) {
                if (!Modifier.isStatic(m.accessFlags) && "F".equals(m.returnType) && m.paramTypes.isEmpty()
                        && m.body().hasStringContaining("getUsage:")) {
                    gpuUsageMethod = m.name;
                    break;
                }
            }
        }

        // 2. Confirm exact curFreq / maxFreq / gpuUsage call sequence in PhoneStatusPresenter.i(boolean).
        List<DexScanner.DexClass> presenterHits = index.classesReferencingString("PhoneStatusPresenter", true);
        for (DexScanner.DexClass pCls : presenterHits) {
            for (DexScanner.DexMethod m : pCls.methods()) {
                if (!Modifier.isStatic(m.accessFlags) && m.hasParams("Z")
                        && m.returnType.startsWith("Lcom/vivo/gameassistant/homegui/sideslide/controlcenter/statuspanel/")) {
                    List<String> cpuFloatCalls = new ArrayList<>();
                    for (DexScanner.CallRef call : m.body().calls) {
                        if (cpuHelperClass != null && cpuHelperClass.equals(call.ownerClassName)
                                && "()F".equals(call.proto)) {
                            cpuFloatCalls.add(call.name);
                        } else if (gpuHelperClass != null && gpuHelperClass.equals(call.ownerClassName)
                                && "()F".equals(call.proto) && gpuUsageMethod == null) {
                            gpuUsageMethod = call.name;
                        }
                    }
                    if (cpuFloatCalls.size() >= 2) {
                        cpuCurFreqMethod = cpuFloatCalls.get(0);
                        cpuMaxFreqMethod = cpuFloatCalls.get(1);
                    }
                    break;
                }
            }
            if (cpuCurFreqMethod != null) break;
        }

        // Fallbacks to known PD2507 GameCube symbols.
        if (cpuHelperClass == null) cpuHelperClass = "ja.b";
        if (cpuSingleton == null) cpuSingleton = "l";
        if (cpuCurFreqMethod == null) cpuCurFreqMethod = "j";
        if (cpuMaxFreqMethod == null) cpuMaxFreqMethod = "m";
        if (cpuFallbackUsageMethod == null) cpuFallbackUsageMethod = "o";
        if (gpuHelperClass == null) gpuHelperClass = "ja.c";
        if (gpuSingleton == null) gpuSingleton = "b";
        if (gpuUsageMethod == null) gpuUsageMethod = "c";

        // 3. Resolve board temperature helper (com.vivo.common.e).
        String tempHelperClass = null, tempPathField = null, tempReadLineMethod = null, tempBoardMethod = null, tempShellMethod = null;
        List<DexScanner.DexClass> tempHits = index.classesReferencingString("getBoardTempure", true);
        for (DexScanner.DexClass tc : tempHits) {
            tempHelperClass = tc.className;
            for (DexScanner.DexField f : tc.fields()) {
                if (Modifier.isStatic(f.accessFlags) && "Ljava/lang/String;".equals(f.typeDescriptor)) {
                    tempPathField = f.name;
                    break;
                }
            }
            for (DexScanner.DexMethod m : tc.methods()) {
                if (!Modifier.isStatic(m.accessFlags)) continue;
                if ("Ljava/lang/String;".equals(m.returnType) && m.hasParams("Ljava/lang/String;")) {
                    tempReadLineMethod = m.name;
                } else if ("I".equals(m.returnType) && m.paramTypes.isEmpty() && m.body().hasString("getBoardTempure")) {
                    tempBoardMethod = m.name;
                } else if ("D".equals(m.returnType) && m.paramTypes.isEmpty() && m.body().hasStringContaining("tshell_game")) {
                    tempShellMethod = m.name;
                }
            }
            break;
        }
        if (tempHelperClass == null) tempHelperClass = "com.vivo.common.e";
        if (tempPathField == null) tempPathField = "a";
        if (tempReadLineMethod == null) tempReadLineMethod = "f";
        if (tempBoardMethod == null) tempBoardMethod = "a";
        if (tempShellMethod == null) tempShellMethod = "b";

        return new PerfStatsTargets(
                statusPanelClass,
                cpuHelperClass, cpuSingleton, cpuCurFreqMethod, cpuMaxFreqMethod, cpuFallbackUsageMethod,
                gpuHelperClass, gpuSingleton, gpuUsageMethod,
                tempHelperClass, tempPathField, tempReadLineMethod, tempBoardMethod, tempShellMethod);
    }

    private static String findSingleClassByString(DexScanner.DexIndex index, String marker) {
        List<DexScanner.DexClass> hits = index.classesReferencingString(marker, false);
        for (DexScanner.DexClass c : hits) {
            if (c.className.startsWith("com.vivo.") || !c.className.contains("$")) {
                return c.className;
            }
        }
        return hits.isEmpty() ? null : hits.get(0).className;
    }
}
