package io.github.vivogameunlock;

import android.app.AlertDialog;
import android.app.Application;
import android.content.ContentResolver;
import android.content.Context;
import android.media.MediaRecorder;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.Toast;
import java.io.File;
import java.lang.reflect.Method;
import java.util.*;
import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XC_MethodReplacement;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

/** Version-specific hooks for the artifacts documented in research/HOOKS.md. */
public final class GameUnlock implements IXposedHookLoadPackage {
    static final String VERSION = "0.5.6";
    private static final String TARGET_FINGERPRINT = "vivo/PD2507/PD2507:15/AP3A.240905.015.A2_V000L1/compiler251024223111:user/release-keys";
    private static final boolean EXACT_PINNED_ROM = "PD2507".equals(Build.DEVICE)
            && Build.VERSION.SDK_INT == 35 && TARGET_FINGERPRINT.equals(Build.FINGERPRINT);
    private static final ThreadLocal<Boolean> superTouchListQuery = new ThreadLocal<>();
    private final RuntimeState state = new RuntimeState();
    private final Set<String> logged = Collections.synchronizedSet(new HashSet<>());
    private final Set<Object> syntheticResolution = Collections.synchronizedSet(Collections.newSetFromMap(new WeakHashMap<>()));
    private final Set<Object> syntheticFrames = Collections.synchronizedSet(Collections.newSetFromMap(new WeakHashMap<>()));
    private final Map<String, Integer> frameTargets = new HashMap<>();
    private final Set<String> genericOverheat = Collections.synchronizedSet(new HashSet<>());
    private final Set<String> genericTouchGames = Collections.synchronizedSet(new HashSet<>());
    private final Set<String> syntheticGyro = Collections.synchronizedSet(new HashSet<>());
    private final Map<Object, Object> resolutionStrategies = Collections.synchronizedMap(new WeakHashMap<>());
    private volatile int cachedVDialogAlertStyle;
    private final ClassLoader loader;
    private final String process;

    public GameUnlock() { this(null, "module-entry"); }
    private GameUnlock(ClassLoader loader, String process) {
        this.loader = loader;
        this.process = process;
    }

    interface Action { void run(XC_MethodHook.MethodHookParam p) throws Throwable; }

    static void log(String message) {
        try { XposedBridge.log("[VivoGameUnlock] " + message); } catch (Throwable ignored) { }
    }
    private void once(String key, String message) { if (logged.size() < 2048 && logged.add(key)) log(process + " " + message); }

    @Override public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lp) {
        if (Policy.MODULE.equals(lp.packageName)) {
            markSelfActive(lp.classLoader);
            return;
        }
        // Xposed reuses the entry object for unrelated package callbacks. Never replace an
        // installed hook's class loader with a loader from a later handleLoadPackage call.
        if (!"android".equals(lp.packageName) && !"system".equals(lp.packageName)
                && !"com.vivo.gamecube".equals(lp.packageName) && !"com.vivo.gamewatch".equals(lp.packageName)) return;
        new GameUnlock(lp.classLoader, lp.processName).install(lp);
    }

    private static void markSelfActive(ClassLoader appLoader) {
        try {
            Class<?> status = XposedHelpers.findClass("io.github.vivogameunlock.ModuleStatus", appLoader);
            int api = XposedBridge.getXposedVersion();
            XposedHelpers.setStaticBooleanField(status, "active", true);
            XposedHelpers.setStaticIntField(status, "apiVersion", api);
            XposedHelpers.setStaticObjectField(status, "loadedVersion", VERSION);
            XposedHelpers.findAndHookMethod(status, "isXposedActive", XC_MethodReplacement.returnConstant(Boolean.TRUE));
            XposedHelpers.findAndHookMethod(status, "xposedApiVersion", XC_MethodReplacement.returnConstant(api));
            XposedHelpers.findAndHookMethod(status, "hookedModuleVersion", XC_MethodReplacement.returnConstant(VERSION));
        } catch (Throwable t) {
            log("SELF_HOOK_ERROR " + t);
        }
    }

    private volatile DynamicTargets.GameCubeTargets dynamicTargets;

    private static String sysProp(String key) {
        try {
            Class<?> sp = Class.forName("android.os.SystemProperties");
            Object v = sp.getMethod("get", String.class, String.class).invoke(null, key, "");
            return v instanceof String ? (String) v : "";
        } catch (Throwable ignored) {
            return "";
        }
    }

    private void install(XC_LoadPackage.LoadPackageParam lp) {
        if (Build.VERSION.SDK_INT < 34) return;
        String chip = DynamicTargets.detectDisplayChip(
                sysProp("persist.vivo.displayic.ver"), sysProp("ro.vivo.product.model"));
        if (!EXACT_PINNED_ROM) {
            once("rom", "BYPASS_MODE_ROM device=" + Build.DEVICE + " sdk=" + Build.VERSION.SDK_INT
                    + " chip=" + chip + " fp=" + Build.FINGERPRINT);
        }
        log("LOAD version=" + VERSION + " package=" + lp.packageName + " process=" + process
                + " pinned=" + EXACT_PINNED_ROM + " chip=" + chip);
        if (("android".equals(lp.packageName) || "system".equals(lp.packageName))
                && ("android".equals(process) || "system".equals(process) || "system_server".equals(process))) {
            state.setDiagnosticsInfo(chip, EXACT_PINNED_ROM ? "pinned" : "bypass");
            systemHooks();
        } else if ("com.vivo.gamecube".equals(lp.packageName) || "com.vivo.gamewatch".equals(lp.packageName)) {
            // Registered for every GameCube process including :daemon (the always-on provider host),
            // so the game bridge stays reachable when the UI process is killed.
            hook(Application.class, "onCreate", new Object[]{}, null, p -> {
                Context ctx = (Context)p.thisObject;
                if (!lp.packageName.equals(ctx.getPackageName())) return;
                long code = ctx.getPackageManager().getPackageInfo(lp.packageName, 0).getLongVersionCode();
                long expected = "com.vivo.gamecube".equals(lp.packageName) ? 1401000 : 250003;
                boolean versionMatched = EXACT_PINNED_ROM && code == expected;
                if (!versionMatched) {
                    once("version", "DYNAMIC_BYPASS_VERSION pkg=" + lp.packageName + " code=" + code);
                }
                GameUnlock appSession = new GameUnlock(ctx.getClassLoader(), process);
                if ("com.vivo.gamecube:daemon".equals(process)) {
                    appSession.state.setDiagnosticsInfo(chip, versionMatched ? "pinned:daemon" : "bypass:daemon");
                    appSession.daemonHooks();
                    appSession.state.start(ctx);
                    return;
                }
                if ("com.vivo.gamecube".equals(lp.packageName)) {
                    DynamicTargets.GameCubeTargets targets = DynamicTargets.resolveGameCube(
                            new File(ctx.getApplicationInfo().sourceDir), chip);
                    appSession.dynamicTargets = targets;
                    appSession.state.setDiagnosticsInfo(chip, targets != null ? targets.summary() : "scan_failed");
                    appSession.cubeHooks();
                    appSession.dynamicFeatureHooks(targets);
                } else {
                    appSession.state.setDiagnosticsInfo(chip, versionMatched ? "pinned:watch" : "bypass:watch");
                    appSession.watchHooks();
                }
                appSession.state.start(ctx);
            });
        }
    }

    private void hookAlways(String type, String method, Object[] args, Action before, Action after) {
        try { hook(XposedHelpers.findClass(type, loader), method, args, before, after, true); }
        catch (Throwable t) { once(type + "." + method, "HOOK_MISSING " + type + "." + method + " " + t); }
    }
    private void hook(String type, String method, Object[] args, Action before, Action after) {
        try { hook(XposedHelpers.findClass(type, loader), method, args, before, after, false); }
        catch (Throwable t) { once(type + "." + method, "HOOK_MISSING " + type + "." + method + " " + t); }
    }
    private void hook(Class<?> type, String method, Object[] args, Action before, Action after) {
        hook(type, method, args, before, after, false);
    }
    private void hook(Class<?> type, String method, Object[] args, Action before, Action after, boolean runOnThrowable) {
        try {
            Object[] signature = Arrays.copyOf(args, args.length + 1);
            signature[args.length] = new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam p) {
                    if (before != null) guarded(type.getName() + "." + method, before, p);
                }
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    if (after != null && (runOnThrowable || !p.hasThrowable())) guarded(type.getName() + "." + method, after, p);
                }
            };
            if ("<init>".equals(method)) XposedHelpers.findAndHookConstructor(type, signature);
            else XposedHelpers.findAndHookMethod(type, method, signature);
            log(process + " HOOK_OK " + type.getName() + "." + method);
        } catch (Throwable t) { once(type.getName() + "." + method, "HOOK_MISSING " + type.getName() + "." + method + " " + t); }
    }
    private void guarded(String name, Action action, XC_MethodHook.MethodHookParam p) {
        Object original = p.getResult();
        try { action.run(p); }
        catch (Throwable t) {
            // Callbacks never throw into OEM processes, especially system_server.
            if (!p.hasThrowable() && p.getResult() != original) p.setResult(original);
            once("error:" + name, "HOOK_ERROR " + name + " " + t);
        }
    }
    private boolean deviceAdmitted() {
        return EXACT_PINNED_ROM || state.bypassDevice();
    }

    private boolean allowed(String pkg, String feature) {
        if (!deviceAdmitted()) return false;
        Policy cfg = state.policy(pkg);
        if (!cfg.allows(pkg)) return false;
        if ("memc".equals(feature)) return cfg.memc;
        if ("vsr".equals(feature)) return cfg.vsr;
        if ("display".equals(feature)) return cfg.display;
        if ("gpu".equals(feature)) return cfg.gpuControl;
        if ("monster_plus".equals(feature)) return cfg.monsterPlus;
        return "tools".equals(feature) && cfg.tools;
    }
    private boolean uiAllowed(String feature) {
        if (!deviceAdmitted()) return false;
        String pkg = foreground();
        if (pkg != null && !pkg.isEmpty()) return allowed(pkg, feature);
        Policy cfg = state.policy();
        if (!cfg.enabled) return false;
        return "display".equals(feature) ? cfg.display
                : "gpu".equals(feature) ? cfg.gpuControl
                : "monster_plus".equals(feature) ? cfg.monsterPlus
                : "tools".equals(feature) && cfg.tools;
    }
    private String foreground() {
        DynamicTargets.CoreTargets core = dynamicTargets != null ? dynamicTargets.core : null;
        String cls = core != null && core.currentGameClass != null ? core.currentGameClass : "com.vivo.gameassistant.o";
        String sing = core != null && core.currentGameSingleton != null ? core.currentGameSingleton : "V";
        String getter = core != null && core.currentGameMethod != null ? core.currentGameMethod : "O0";
        try {
            Object controller = XposedHelpers.callStaticMethod(XposedHelpers.findClass(cls, loader), sing);
            return (String)XposedHelpers.callMethod(controller, getter);
        } catch (Throwable ignored) { return null; }
    }

    private void dynamicFeatureHooks(DynamicTargets.GameCubeTargets targets) {
        GpuControlHooks.install(loader, state, targets);
        SidebarAppearanceHooks.install(loader, state, targets);
        OverlayExtraHooks.install(loader, state, targets);
        PerformanceStatsHooks.install(loader, state, targets);
        // Dynamic fallback feature & quick-switch gates for non-PD2507 devices / updated GameCube versions
        if (targets != null && targets.core != null) {
            try {
                Class<?> fnCls = XposedHelpers.findClass("com.vivo.common.supportlist.pojo.ConfiguredFunction", loader);
                for (DynamicTargets.MethodTarget gate : targets.core.configuredFunctionGates) {
                    if ("com.vivo.gameassistant.utils.f0".equals(gate.className)
                            && ("d0".equals(gate.methodName) || "F0".equals(gate.methodName))) continue;
                    hook(gate.className, gate.methodName, new Object[]{fnCls, String.class}, null, p -> {
                        if (Boolean.TRUE.equals(p.getResult()) || p.args[0] == null || !deviceAdmitted()) return;
                        String pkg = (String) p.args[1];
                        Policy cfg = state.policy(pkg);
                        if (cfg.allows(pkg) && cfg.feature(((Enum<?>) p.args[0]).name())) p.setResult(true);
                    });
                }
                Class<?> qsCls = XposedHelpers.findClass(
                        "com.vivo.gameassistant.homegui.sideslide.controlcenter.switches.model.QuickSwitchItemType", loader);
                for (DynamicTargets.MethodTarget gate : targets.core.quickSwitchGates) {
                    if ("com.vivo.gameassistant.utils.f0".equals(gate.className) && "G0".equals(gate.methodName)) continue;
                    hook(gate.className, gate.methodName, new Object[]{qsCls, String.class}, null, p -> {
                        if (p.args[0] == null || !deviceAdmitted()) return;
                        String name = ((Enum<?>) p.args[0]).name();
                        String pkg = (String) p.args[1];
                        if (("GAME_SUPER_RESOLUTION".equals(name) && allowed(pkg, "vsr"))
                                || ("FRAME_INTERPOLATION".equals(name) && allowed(pkg, "memc"))
                                || ("VISUAL_ENHANCEMENT".equals(name) && allowed(pkg, "display"))
                                || ("DISPLAY_SETTING".equals(name) && allowed(pkg, "gpu"))
                                || (("ESPORTS_MODE".equals(name) || "VOICE_CHANGER".equals(name)
                                || "SOUND_ENHANCEMENT".equals(name) || "VIBRATION_4D".equals(name)
                                || "TOUCH_CONTROL".equals(name)) && allowed(pkg, "tools"))) {
                            p.setResult(true);
                        }
                    });
                }
                if (!EXACT_PINNED_ROM && targets.core.featureGateClass != null && targets.core.featureGateMethod != null) {
                    hook(targets.core.featureGateClass, targets.core.featureGateMethod, new Object[]{fnCls}, null, p -> {
                        if (Boolean.TRUE.equals(p.getResult()) || p.args[0] == null || !deviceAdmitted()) return;
                        String pkg = foreground();
                        Policy cfg = state.policy(pkg);
                        if (cfg.allows(pkg) && cfg.feature(((Enum<?>) p.args[0]).name())) p.setResult(true);
                    });
                }
            } catch (Throwable ignored) { }
        }
    }

    private void cubeHooks() {
        Class<?> function = XposedHelpers.findClass("com.vivo.common.supportlist.pojo.ConfiguredFunction", loader);
        String util = "com.vivo.gameassistant.utils.f0";
        for (String method : new String[]{"d0", "F0"}) {
            hook(util, method, new Object[]{function, String.class}, null, p -> {
                if (Boolean.TRUE.equals(p.getResult()) || p.args[0] == null) return;
                Policy cfg = state.policy((String)p.args[1]);
                if (cfg.allows((String)p.args[1]) && cfg.feature(((Enum<?>)p.args[0]).name())) p.setResult(true);
            });
        }
        // G0 is the quick-switch availability gate, with different names from ConfiguredFunction.
        hook(util, "G0", new Object[]{"com.vivo.gameassistant.homegui.sideslide.controlcenter.switches.model.QuickSwitchItemType", String.class}, null, p -> {
            if (p.args[0] == null) return;
            String name = ((Enum<?>)p.args[0]).name();
            String pkg = (String)p.args[1];
            if (("GAME_SUPER_RESOLUTION".equals(name) && allowed(pkg, "vsr"))
                    || ("FRAME_INTERPOLATION".equals(name) && allowed(pkg, "memc"))
                    || ("VISUAL_ENHANCEMENT".equals(name) && allowed(pkg, "display"))
                    || ("DISPLAY_SETTING".equals(name) && allowed(pkg, "gpu"))
                    || (("ESPORTS_MODE".equals(name) || "VOICE_CHANGER".equals(name)
                    || "GAME_CUSTOM_SOUND".equals(name) || "GAME_MANIPULATION".equals(name))
                    && allowed(pkg, "tools"))) p.setResult(true);
        });
        hook(util, "k0", new Object[]{String.class}, null, p -> {
            if (allowed((String)p.args[0], "memc")) p.setResult(true);
        });
        hook("com.vivo.gameassistant.frameinterpolation.h", "a1", new Object[]{}, p -> {
            ensureFrameProfile(foreground());
        }, null);
        hook("com.vivo.gameassistant.frameinterpolation.h", "f0", new Object[]{
                "com.vivo.gameassistant.frameinterpolation.FrameInterpolationState", String.class}, p -> {
            ensureFrameProfile((String)p.args[1]);
        }, p -> {
            if ((Integer)p.getResult() > 0 || p.args[0] == null || !allowed((String)p.args[1], "memc")) return;
            String mode = ((Enum<?>)p.args[0]).name();
            if ("BOOST_FRAME".equals(mode)) p.setResult(state.policy((String)p.args[1]).targetFps);
            else if ("OPTIMIZE_POWER_CONSUMPTION".equals(mode)) p.setResult(60);
        });
        hook("com.vivo.gameassistant.frameinterpolation.h", "J0", new Object[]{}, p -> {
            if (allowed(foreground(), "memc")) XposedHelpers.setIntField(p.thisObject, "F", 0);
        }, null);
        hook("l9.b", "g", new Object[]{}, null, p -> {
            if (Boolean.TRUE.equals(p.getResult()) || !allowed(foreground(), "memc")) return;
            XposedHelpers.callMethod(p.thisObject, "l", -1);
            if ((Integer)XposedHelpers.callMethod(p.thisObject, "c") > 0) p.setResult(true);
        });
        hook("l9.b", "f", new Object[]{boolean.class}, null, p -> {
            if (!allowed(foreground(), "memc")) return;
            XposedHelpers.callMethod(p.thisObject, "l", -1);
            int fps = (Integer)XposedHelpers.callMethod(p.thisObject, "c");
            if (fps > 0) {
                Float value = (float)fps;
                XposedHelpers.setObjectField(p.thisObject, "e", value);
                p.setResult(value);
            }
        });
        hook(util, "S0", new Object[]{Context.class, String.class}, p -> {
            ensureResolutionProfile((String)p.args[1]);
        }, null);
        hook("com.vivo.gameassistant.superresolution.i", "K0", new Object[]{String.class, boolean.class}, p -> {
            ensureResolutionProfile((String)p.args[0]);
            bindResolutionStrategy(p.thisObject, (String)p.args[0]);
        }, null);
        graphicsHooks();
        displayHooks();
        toolHooks();
        dialogHooks();
        hook("com.vivo.gameassistant.superresolution.m", "f", new Object[]{String.class}, null, p -> {
            if (allowed((String)p.args[0], "vsr")) p.setResult(true);
        });
        hook("com.vivo.common.utils.f0", "j", new Object[]{Context.class, String.class}, null, p -> p.setResult(false));

        // Virtual read results only: never overwrite system whitelist Settings.
        hook(Settings.Global.class, "getString", new Object[]{ContentResolver.class, String.class}, null, p -> {
            String key = (String)p.args[1];
            if (!state.policy().enabled || key == null || state.packages().isEmpty()) return;
            String additions = VSR_KEYS.contains(key) ? state.packages("vsr")
                    : MEMC_KEYS.contains(key) ? state.packages("memc") : "";
            if (!additions.isEmpty()) {
                String original = (String)p.getResult();
                p.setResult(original == null || original.isEmpty() ? additions : original + ";" + additions);
            }
        });
        hook("m9.j", "s", new Object[]{String.class}, null, p -> {
            String pkg = (String)p.args[0]; if (pkg == null || pkg.isEmpty()) pkg = foreground();
            if (p.getResult() == null && allowed(pkg, "memc")) p.setResult(frameProfile(pkg));
        });
        // Both legacy and V3 dimensions get real package/PID; GPU route 3 is required by this ROM.
        for (String method : new String[]{"k", "l"}) {
            hook("com.vivo.gameassistant.frameinterpolation.k", method, new Object[]{String.class}, null, p -> {
                String pkg = (String)p.args[0];
                if (p.getResult() == null && allowed(pkg, "memc")) {
                    Object dimension = XposedHelpers.newInstance(XposedHelpers.findClass("q8.b", loader));
                    XposedHelpers.callMethod(dimension, "l", Policy.GPU_ROUTE);
                    XposedHelpers.callMethod(dimension, "m", false);
                    p.setResult(dimension);
                }
            });
        }
        // The legacy strategy otherwise hardcodes half/target=60/120 for every generic game.
        hook("m9.d", "l", new Object[]{int.class, int.class, int.class, int.class,
                "com.vivo.gameassistant.frameinterpolation.FrameInterpolationState"}, p -> {
            String pkg = foreground();
            if (!allowed(pkg, "memc") || hasStockFrameProfile(pkg)) return;
            String mode = ((Enum<?>)p.args[4]).name();
            if ((!"OPTIMIZE_POWER_CONSUMPTION".equals(mode) && !"BOOST_FRAME".equals(mode)) || (Integer)p.args[2] <= 0) return;
            int target = "OPTIMIZE_POWER_CONSUMPTION".equals(mode) ? 60 : state.policy(pkg).targetFps;
            Object helper = XposedHelpers.callStaticMethod(XposedHelpers.findClass(
                    "com.vivo.gameassistant.frameinterpolation.i", loader), "e");
            XposedHelpers.callMethod(helper, "h", Policy.GPU_ROUTE, (Integer)p.args[2], target / 2, target);
            once("generic:" + pkg, "MEMC_REQUEST pkg=" + pkg + " pid=" + p.args[2] + " " + target/2 + "->" + target);
            p.setResult(null);
        }, null);
        // Audit only; no request or success result is fabricated here.
        hook("com.vivo.common.utils.j0", "b", new Object[]{Context.class, boolean.class, int.class, int.class, int.class, int.class}, null, p -> {
            once("request:" + Arrays.toString(Arrays.copyOfRange(p.args, 1, p.args.length)),
                    "SIDEBAR_MEMC_REQUEST " + Arrays.toString(Arrays.copyOfRange(p.args, 1, p.args.length)));
        });
    }

    private Object preferences() {
        return XposedHelpers.callStaticMethod(XposedHelpers.findClass("com.vivo.common.utils.f0", loader), "h");
    }

    @SuppressWarnings("unchecked")
    private Object genericResolution(String pkg) {
        if (!allowed(pkg, "vsr")) return null;
        List<Object> list = (List<Object>)XposedHelpers.getStaticObjectField(XposedHelpers.findClass(
                "com.vivo.gameassistant.AssistantUIService", loader), "i");
        if (list != null) for (Object entry : list)
            if (pkg.equals(XposedHelpers.callMethod(entry, "p")))
                return syntheticResolution.contains(entry) ? entry : null;
        return null;
    }

    private void bindResolutionStrategy(Object controller, String pkg) {
        Object record = genericResolution(pkg);
        Object saved = resolutionStrategies.remove(controller);
        if (saved != null) XposedHelpers.setObjectField(controller, "z", saved);
        if (record == null) return;
        Object original = XposedHelpers.getObjectField(controller, "z");
        Object strategy = XposedHelpers.newInstance(XposedHelpers.findClass(
                "com.vivo.gameassistant.superresolution.o", loader));
        XposedHelpers.callMethod(strategy, "p", record);
        resolutionStrategies.put(controller, original);
        XposedHelpers.setObjectField(controller, "z", strategy);
    }

    private boolean algorithmBlocked(Context ctx, String pkg, String feature) {
        return Boolean.TRUE.equals(XposedHelpers.callStaticMethod(XposedHelpers.findClass(
                "com.vivo.common.algorithem.b", loader), "f", ctx, pkg, feature));
    }

    private boolean directResolution(String pkg) {
        return genericResolution(pkg) != null || (allowed(pkg, "vsr") && "com.miHoYo.GenshinImpact".equals(pkg));
    }

    private void graphicsHooks() {
        String sr = "com.vivo.gameassistant.superresolution.i";
        hook(sr, "l1", new Object[]{int.class}, p -> {
            Object controller = p.thisObject;
            Context ctx = (Context)XposedHelpers.getObjectField(controller, "a");
            String pkg = foreground();
            if (pkg == null || !allowed(pkg, "vsr")) return;

            ensureResolutionProfile(pkg);
            if (!directResolution(pkg)) return;
            bindResolutionStrategy(controller, pkg);

            int mode = (Integer)p.args[0];
            int previous = (Integer)XposedHelpers.callMethod(preferences(), "e", ctx, pkg);

            String reason = null;
            if (!pkg.equals(XposedHelpers.getObjectField(controller, "k"))) reason = "foreground_mismatch";
            else if (mode != 0 && mode != 1) reason = "unsupported_mode";
            else if (algorithmBlocked(ctx, pkg, "vsr_controlled")) reason = "algorithm_pending";
            else if (!Boolean.TRUE.equals(XposedHelpers.callStaticMethod(XposedHelpers.findClass(
                    "com.vivo.gameassistant.utils.f0", loader), "S0", ctx, pkg))) reason = "hardware_gate";
            else {
                XposedHelpers.callMethod(controller, "P0");
                XposedHelpers.callMethod(controller, "O0");
                boolean hot = Boolean.TRUE.equals(XposedHelpers.callMethod(controller, "a1", mode));
                double temperature = XposedHelpers.getDoubleField(controller, "C");
                if (mode > 0 && (hot || !Double.isFinite(temperature) || temperature <= 0)) reason = "thermal_gate";
            }

            boolean success = false;
            if (reason == null) {
                // w1 also sends an interpolation request; keep VSR independent of MEMC.
                success = Boolean.TRUE.equals(XposedHelpers.callMethod(controller, "v1", ctx, pkg, mode == 1, false));
                if (success) {
                    XposedHelpers.callMethod(preferences(), "l", ctx, pkg, mode);
                    XposedHelpers.setBooleanField(controller, "b", mode > 0);
                    XposedHelpers.setBooleanField(controller, "l", false);
                    XposedHelpers.callMethod(controller, "J1", mode, pkg);
                    XposedHelpers.callMethod(controller, "n1", mode);
                } else {
                    reason = "command_rejected";
                }
            }

            int stored = (Integer)XposedHelpers.callMethod(preferences(), "e", ctx, pkg);
            log(process + " VSR_SELECTION pkg=" + pkg + " mode=" + mode + " previous=" + previous
                    + " accepted=" + success + " stored=" + stored + " reason=" + reason
                    + " setting=" + Settings.Global.getInt(ctx.getContentResolver(), "vsr_value_from_gamecube", -1));

            if (!success) {
                Object panel = XposedHelpers.getObjectField(controller, "q");
                if (panel != null) XposedHelpers.callMethod(panel, "g", stored);
                android.widget.Toast.makeText(ctx, "VSR: chưa gửi được lệnh (" + reason + ")", android.widget.Toast.LENGTH_LONG).show();
            }
            p.setResult(success);
        }, null);
        hook("com.vivo.gameassistant.homegui.sideslide.panels.qchip.CommonSuperResolutionFrameView", "c",
                new Object[]{Context.class}, null, p -> hideVaaControl((android.view.View)p.thisObject));
        hook(sr, "v1", new Object[]{Context.class, String.class, boolean.class, boolean.class}, null, p -> {
            if (directResolution((String)p.args[1]))
                log(process + " VSR_COMMAND pkg=" + p.args[1] + " enabled=" + p.args[2] + " accepted=" + p.getResult());
        });
    }

    @SuppressWarnings("unchecked")
    private void displayHooks() {
        hook("com.vivo.gameassistant.homegui.sideslide.panels.performance.refreshrate.RefreshRateView", "d",
                new Object[]{}, p -> {
            String[] initial = (String[])XposedHelpers.getObjectField(p.thisObject, "d");
            if (initial != null && initial.length == 5)
                XposedHelpers.setAdditionalInstanceField(p.thisObject, "vguFullGears", Arrays.copyOf(initial, 5));
        }, p -> {
            if (XposedHelpers.getBooleanField(p.thisObject, "i") || !uiAllowed("display")) return;
            String[] full = (String[])XposedHelpers.getAdditionalInstanceField(p.thisObject, "vguFullGears");
            Map<String, Integer> map = (Map<String, Integer>)XposedHelpers.getObjectField(p.thisObject, "c");
            if (full == null || full.length != 5 || map == null) return;
            int[] rates = {1, 60, 90, 120, 144};
            String[] gears = Arrays.copyOf(full, 5);
            for (int idx = 0; idx < 5; idx++) {
                if (gears[idx] == null) return;
                map.put(gears[idx], rates[idx]);
            }
            XposedHelpers.setObjectField(p.thisObject, "d", gears);
            once("refreshrate:" + foreground(), "REFRESH_RATE_GEARS unlocked=[Auto,60,90,120,144]");
        });
        hook("com.vivo.common.a", "X0", new Object[]{}, null, p -> {
            if (uiAllowed("display")) p.setResult(true);
        });
        hook("v9.d", "i", new Object[]{String.class}, null, p -> {
            String pkg = (String)p.args[0];
            if (!allowed(pkg, "display")) return;
            int[] neutral = (int[])XposedHelpers.getStaticObjectField(XposedHelpers.findClass("y7.a", loader), "w");
            if (Arrays.equals((int[])p.getResult(), neutral))
                p.setResult(new int[]{61073, 128, 608, 512, 128, 80, 80, 512, 512, 512});
        });
    }

    @SuppressWarnings("unchecked")
    private void toolHooks() {
        String common = "com.vivo.common.a";
        for (String method : new String[]{"O", "E1", "G1", "t1"}) {
            hook(common, method, new Object[]{}, null, p -> {
                if (uiAllowed("tools")) p.setResult(true);
            });
        }
        hook(common, "C1", new Object[]{Context.class}, null, p -> {
            if (uiAllowed("tools")) p.setResult(true);
        });
        hook(common, "c0", new Object[]{}, null, p -> {
            if (Boolean.TRUE.equals(superTouchListQuery.get())) p.setResult(true);
        });
        hook("com.vivo.common.utils.o", "j", new Object[]{}, null, p -> {
            if (uiAllowed("tools")) p.setResult("1");
        });
        String manipUtil = "com.vivo.common.gamemanipulation.a";
        hook(manipUtil, "b", new Object[]{String.class}, null, p -> {
            if (allowed((String)p.args[0], "tools")) p.setResult(true);
        });
        hook(manipUtil, "a", new Object[]{}, null, p -> {
            if (!uiAllowed("tools")) return;
            Set<String> merged = new LinkedHashSet<>();
            String[] stock = (String[])p.getResult();
            if (stock != null) Collections.addAll(merged, stock);
            merged.addAll(state.packageList("tools"));
            p.setResult(merged.toArray(new String[0]));
        });
        String commUtil = "com.vivo.common.utils.l";
        hook(commUtil, "E2", new Object[]{}, null, p -> {
            if (uiAllowed("tools")) p.setResult(true);
        });
        hook(commUtil, "N0", new Object[]{}, null, p -> {
            if (!uiAllowed("tools")) return;
            Set<String> merged = new LinkedHashSet<>();
            List<String> stock = (List<String>)p.getResult();
            if (stock != null) merged.addAll(stock);
            merged.addAll(state.packageList("tools"));
            p.setResult(new ArrayList<>(merged));
        });
        hook("com.vivo.gameassistant.gamemanipulation.e", "h", new Object[]{String.class}, null, p -> {
            if (allowed((String)p.args[0], "tools")) p.setResult(true);
        });
        hook("com.vivo.gameassistant.gamemanipulation.widget.GameManipulationView", "getTabData",
                new Object[]{}, null, p -> {
            String pkg = (String)XposedHelpers.getObjectField(p.thisObject, "h");
            List<Object> tabs = (List<Object>)p.getResult();
            if (tabs == null || tabs.isEmpty() || !allowed(pkg, "tools")
                    || XposedHelpers.getObjectField(p.thisObject, "d") == null) return;
            for (Object tab : tabs)
                if (Integer.valueOf(1).equals(XposedHelpers.callMethod(tab, "b"))) return;
            Context ctx = (Context)XposedHelpers.getObjectField(p.thisObject, "a");
            int labelId = ctx.getResources().getIdentifier("manipulation_match_parameter", "string", ctx.getPackageName());
            if (labelId == 0) return;
            List<Object> updated = new ArrayList<>(tabs);
            updated.add(XposedHelpers.newInstance(XposedHelpers.findClass(
                    "com.vivo.gameassistant.gamemanipulation.widget.e", loader), ctx.getString(labelId), 1));
            p.setResult(updated);
        });
        hook("com.vivo.gameassistant.gamemanipulation.widget.TouchAdjustmentView", "n",
                new Object[]{int.class}, p -> {
            if ((Integer)p.args[0] > 1) {
                Object bean = XposedHelpers.getObjectField(p.thisObject, "H");
                if (bean != null && Boolean.TRUE.equals(XposedHelpers.callMethod(bean, "isCDMType")))
                    p.args[0] = 1;
            }
        }, null);
        hook("com.vivo.gamecube.bussiness.manipulation.SuperTouchFragment", "l", new Object[]{}, p -> {
            if (uiAllowed("tools")) superTouchListQuery.set(Boolean.TRUE);
        }, p -> superTouchListQuery.remove());
        hook("com.vivo.gamecube.bussiness.manipulation.TouchAdjustmentFragment", "m",
                new Object[]{List.class, List.class}, null, p -> {
            if (!uiAllowed("tools")) return;
            List<Object> current = (List<Object>)p.getResult();
            List<Object> updated = current == null ? new ArrayList<>() : new ArrayList<>(current);
            Set<String> seen = new HashSet<>();
            for (Object entry : updated) {
                String pkg = (String)XposedHelpers.callMethod(entry, "D");
                if (pkg != null) seen.add(pkg);
            }
            List<Object> extra = (List<Object>)XposedHelpers.callMethod(p.thisObject, "h", state.packageList("tools"));
            Context ctx = (Context)XposedHelpers.getObjectField(p.thisObject, "a");
            int descId = ctx == null ? 0 : ctx.getResources().getIdentifier(
                    "game_manipulation_support_touch_and_gyroscope_des", "string", ctx.getPackageName());
            String subtitle = descId != 0 ? ctx.getString(descId) : "";
            Class<?> itemType = XposedHelpers.findClass("com.vivo.gamecube.entity.GameManipulationSupportItem", loader);
            if (extra != null) for (Object src : extra) {
                String pkg = (String)XposedHelpers.callMethod(src, "D");
                if (pkg == null || pkg.isEmpty() || !seen.add(pkg)) continue;
                Object item = XposedHelpers.newInstance(itemType);
                XposedHelpers.callMethod(item, "R", pkg);
                XposedHelpers.callMethod(item, "O", XposedHelpers.callMethod(src, "A"));
                XposedHelpers.callMethod(item, "Q", XposedHelpers.callMethod(src, "G"));
                XposedHelpers.callMethod(item, "K", XposedHelpers.callMethod(src, "F"));
                XposedHelpers.callMethod(item, "M", XposedHelpers.callMethod(src, "z"));
                XposedHelpers.callMethod(item, "V", subtitle);
                updated.add(item);
            }
            p.setResult(updated);
        });
        String sampling = "com.vivo.gameassistant.homegui.sideslide.panels.performance.samplingrate.e";
        hook(sampling, "e", new Object[]{String.class}, null, p -> {
            String pkg = (String)p.args[0];
            if (pkg == null) return;
            if (Boolean.TRUE.equals(p.getResult())) {
                genericTouchGames.remove(pkg);
            } else if (allowed(pkg, "tools")) {
                genericTouchGames.add(pkg);
                p.setResult(true);
            }
        });
        hook(sampling, "a", new Object[]{String.class}, null, p -> {
            String pkg = (String)p.args[0];
            if (Boolean.TRUE.equals(p.getResult()) && genericTouchGames.contains(pkg) && allowed(pkg, "tools"))
                p.setResult(false);
        });
        hook(sampling, "c", new Object[]{String.class}, null, p -> {
            String pkg = (String)p.args[0];
            if (!allowed(pkg, "tools")) return;
            int best = (Integer)p.getResult();
            Map<?, ?> levels = (Map<?, ?>)XposedHelpers.getObjectField(p.thisObject, "d");
            if (levels != null) for (Object level : levels.values())
                if (level instanceof Integer && (Integer)level > best) best = (Integer)level;
            if (best > (Integer)p.getResult()) p.setResult(best);
        });
        String esports = "com.vivo.gameassistant.electronic.a";
        hook(esports, "e", new Object[]{}, null, p -> {
            if (!Boolean.TRUE.equals(p.getResult()) && allowed(foreground(), "tools")
                    && Boolean.TRUE.equals(XposedHelpers.callMethod(p.thisObject, "d")))
                p.setResult(true);
        });
        hook(esports, "b", new Object[]{}, null, p -> {
            if (Boolean.TRUE.equals(p.getResult()) || !allowed(foreground(), "tools")
                    || !Boolean.TRUE.equals(XposedHelpers.callMethod(p.thisObject, "e"))) return;
            Object settings = XposedHelpers.callStaticMethod(
                    XposedHelpers.findClass("com.vivo.gameassistant.utils.a", loader), "c");
            if (Integer.valueOf(1).equals(XposedHelpers.callMethod(settings, "b", "gamecube_competition_mode_state")))
                p.setResult(true);
        });
        hook("com.vivo.gameassistant.gamecustomsound.e", "a", new Object[]{String.class}, null, p -> {
            if (p.getResult() != null || !allowed((String)p.args[0], "tools")) return;
            Object[] modes = (Object[])XposedHelpers.callStaticMethod(XposedHelpers.findClass(
                    "com.vivo.gameassistant.gamecustomsound.GameSoundDomesticGame", loader), "values");
            if (modes != null && modes.length > 0) p.setResult(modes[0]);
        });
        voiceHooks();
    }

    private void daemonHooks() {
        Class<?> h0 = XposedHelpers.findClassIfExists("com.vivo.gamedaemon.h0", loader);
        if (h0 == null) return;
        // GameDaemon collapses the sidebar when any non-whitelisted package (e.g. Vivo's
        // permission/sensor-privacy dialog activity) enters the foreground.
        hook("com.vivo.gamedaemon.f", "M0", new Object[]{String.class}, p -> {
            Object raw = XposedHelpers.getStaticObjectField(h0, "l");
            if (!(raw instanceof List)) return;
            @SuppressWarnings("unchecked")
            List<String> list = (List<String>)raw;
            Policy cfg = state.policy();
            boolean active = cfg.enabled && cfg.tools;
            synchronized (list) {
                if (active) {
                    if (!list.contains("com.vivo.permissionmanager")) list.add("com.vivo.permissionmanager");
                } else {
                    list.remove("com.vivo.permissionmanager");
                }
            }
        }, null);
    }

    private void dialogHooks() {
        // vdialog_ex hardcodes isOverSea=true, inflating Fos14 layouts missing attrs in CN GameDialogTheme.
        hook("b6.n", "s", new Object[]{}, null, p -> {
            if (state.policy().enabled && !isOriginUiOverseas()) p.setResult(Boolean.FALSE);
        });
        hook("b6.n", "l", new Object[]{}, null, p -> {
            if (state.policy().enabled && !isOriginUiOverseas()) p.setResult(Boolean.TRUE);
        });
        hook("com.originui.widget.dialog.a", "e", new Object[]{Context.class}, null, p -> {
            if (!state.policy().enabled || isOriginUiOverseas()) return;
            int id = vDialogAlertStyleId(p.args[0] instanceof Context ? (Context)p.args[0] : null);
            if (id != 0) p.setResult(id);
        });
        hook("com.originui.widget.dialog.e", "C", new Object[]{}, null, p -> {
            if (!state.policy().enabled || isOriginUiOverseas()) return;
            int id = vDialogAlertStyleId(null);
            if (id != 0) p.setResult(id);
        });
    }

    private volatile long voiceTapAt;

    private void voiceHooks() {
        Class<?> voiceCb = XposedHelpers.findClassIfExists("c9.l", loader);
        if (voiceCb != null) {
            hook("c9.i", "<init>", new Object[]{Context.class, voiceCb, String.class}, null, p -> {
                if (!uiAllowed("tools")) return;
                ensureVoiceDir(p.thisObject, p.args[0] instanceof Context ? (Context)p.args[0] : null);
            });
        }
        guardVoice("c9.i", "L", new Object[]{Context.class, boolean.class}, null, false, "VOICE_4D_ERR");
        guardVoice("c9.i", "P", new Object[]{int.class}, null, false, "VOICE_VOL_ERR");
        guardVoice("c9.i", "f", new Object[]{}, null, true, "VOICE_F_ERR");
        hookAlways("c9.i", "O", new Object[]{}, null, p -> {
            if (!uiAllowed("tools")) return;
            if (p.hasThrowable()) {
                log(process + " VOICE_STOP_ERR " + android.util.Log.getStackTraceString(p.getThrowable()));
                p.setResult(null);
            }
            releaseRecorder(p.thisObject);
        });
        Class<?> emitterCls = XposedHelpers.findClassIfExists("io.reactivex.m", loader);
        if (emitterCls != null) {
            hookAlways("c9.i$f", "a", new Object[]{emitterCls}, p -> {
                if (!uiAllowed("tools")) return;
                Object owner = XposedHelpers.getObjectField(p.thisObject, "a");
                if (owner == null) return;
                ensureVoiceDir(owner, null);
                if (XposedHelpers.getObjectField(owner, "j") != null) {
                    releaseRecorder(owner);
                    log(process + " VOICE_REC_CLEANED_STALE");
                }
            }, p -> {
                if (!uiAllowed("tools")) return;
                Object owner = XposedHelpers.getObjectField(p.thisObject, "a");
                if (!p.hasThrowable()) {
                    Object dir = owner != null ? XposedHelpers.getObjectField(owner, "e") : null;
                    once("voiceWorkerOk", "VOICE_REC_WORKER_OK dir=" + dir);
                    return;
                }
                Throwable firstErr = p.getThrowable();
                log(process + " VOICE_REC_WORKER_THROW " + android.util.Log.getStackTraceString(firstErr));
                releaseRecorder(owner);
                if (owner != null && !(firstErr instanceof SecurityException)) {
                    String dir = (String)XposedHelpers.getObjectField(owner, "e");
                    String pkg = (String)XposedHelpers.getObjectField(owner, "m");
                    if (dir != null && !dir.isEmpty() && pkg != null) {
                        MediaRecorder mr = null;
                        try {
                            File dirFile = new File(dir);
                            if (!dirFile.exists()) dirFile.mkdirs();
                            String outPath = dir + pkg + ".m4a";
                            File outFile = new File(outPath);
                            if (outFile.exists()) outFile.delete();
                            Context c = voiceContext(owner);
                            mr = c != null ? new MediaRecorder(c) : null;
                            if (mr != null) {
                                mr.setAudioSource(MediaRecorder.AudioSource.MIC);
                                mr.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4);
                                mr.setAudioEncoder(MediaRecorder.AudioEncoder.AAC);
                                mr.setAudioSamplingRate(44100);
                                mr.setAudioEncodingBitRate(128000);
                                mr.setOutputFile(outPath);
                                mr.prepare();
                                mr.start();
                                XposedHelpers.setObjectField(owner, "j", mr);
                                Handler h = (Handler)XposedHelpers.getObjectField(owner, "d");
                                if (h != null) {
                                    if (h.hasMessages(2021)) h.removeMessages(2021);
                                    h.sendMessageDelayed(h.obtainMessage(2021), 60000L);
                                }
                                XposedHelpers.callMethod(p.args[0], "onNext", Boolean.TRUE);
                                XposedHelpers.callMethod(p.args[0], "onComplete");
                                p.setResult(null);
                                log(process + " VOICE_REC_FALLBACK_OK source=MIC path=" + outPath);
                                return;
                            }
                        } catch (Throwable retryErr) {
                            if (mr != null) {
                                try { mr.reset(); } catch (Throwable ignored) { }
                                try { mr.release(); } catch (Throwable ignored) { }
                            }
                            releaseRecorder(owner);
                            log(process + " VOICE_REC_FALLBACK_ERR " + android.util.Log.getStackTraceString(retryErr));
                        }
                    }
                }
            });
            hookAlways("c9.i$b", "a", new Object[]{emitterCls}, p -> {
                if (!uiAllowed("tools")) return;
                Object owner = XposedHelpers.getObjectField(p.thisObject, "b");
                if (owner != null && android.os.SystemClock.uptimeMillis() - voiceTapAt < 60000L) {
                    String dir = (String)XposedHelpers.getObjectField(owner, "e");
                    String pkg = (String)XposedHelpers.getObjectField(owner, "m");
                    if (dir != null && pkg != null) {
                        File recFile = new File(dir + pkg + ".m4a");
                        if (!recFile.exists()) {
                            log(process + " VOICE_PLAY_NOFILE path=" + recFile.getAbsolutePath());
                        }
                    }
                }
            }, p -> {
                if (!uiAllowed("tools") || !p.hasThrowable()) return;
                log(process + " VOICE_PLAY_WORKER_THROW " + android.util.Log.getStackTraceString(p.getThrowable()));
            });
        }
        guardVoice("c9.i$d", "accept", new Object[]{Object.class}, null, true, "VOICE_UI_SHOW_ERR");
        guardVoice("c9.i$l", "handleMessage", new Object[]{android.os.Message.class}, null, true, "VOICE_HANDLER_ERR");
        guardVoice("c9.m", "e", new Object[]{android.view.ViewGroup.class, android.view.ViewGroup.LayoutParams.class}, null, true, "VOICE_WAVE_ERR");
        hookAlways("c9.i$e", "a", new Object[]{Throwable.class}, null, p -> {
            if (!uiAllowed("tools")) return;
            if (p.hasThrowable()) {
                log(process + " VOICE_ERR_HANDLER_THROW " + android.util.Log.getStackTraceString(p.getThrowable()));
                p.setResult(null);
            }
            Object presenter = XposedHelpers.getObjectField(p.thisObject, "a");
            if (presenter == null) return;
            releaseRecorder(presenter);
            Throwable err = (Throwable)p.args[0];
            log(process + " VOICE_RECORD_ERROR " + android.util.Log.getStackTraceString(err));
            // Restore STREAM_MUSIC volume captured before MediaRecorder.prepare() if recording threw early.
            try {
                if (XposedHelpers.getIntField(presenter, "p") >= 0) XposedHelpers.callMethod(presenter, "O");
            } catch (Throwable ignored) { }
            Context c = voiceContext(presenter);
            if (c != null) toast(c, "Không thể ghi âm thử giọng: " + shortErr(err));
        });
        hookAlways("c9.i$a", "a", new Object[]{Throwable.class}, null, p -> {
            if (!uiAllowed("tools")) return;
            if (p.hasThrowable()) {
                log(process + " VOICE_PLAY_ERR_HANDLER_THROW " + android.util.Log.getStackTraceString(p.getThrowable()));
                p.setResult(null);
            }
            Throwable err = (Throwable)p.args[0];
            log(process + " VOICE_PLAY_ERROR " + android.util.Log.getStackTraceString(err));
            Object presenter = XposedHelpers.getObjectField(p.thisObject, "a");
            Context c = voiceContext(presenter);
            if (c != null) toast(c, "Không thể phát thử giọng: " + shortErr(err));
        });
        String voiceHome = "com.vivo.gameassistant.changevoice.ChangeVoiceHomeView";
        hookAlways(voiceHome, "onClick", new Object[]{View.class}, p -> {
            if (!uiAllowed("tools")) return;
            if (p.args[0] == XposedHelpers.getObjectField(p.thisObject, "d")) {
                voiceTapAt = android.os.SystemClock.uptimeMillis();
                Object sVal = XposedHelpers.getObjectField(p.thisObject, "s");
                Object presenter = XposedHelpers.getObjectField(p.thisObject, "f");
                int recState = presenter != null ? (int)XposedHelpers.callMethod(presenter, "a") : -1;
                log(process + " VOICE_TAP_PRE s=" + sVal + " recState=" + recState);
            }
        }, p -> {
            if (!uiAllowed("tools") || !p.hasThrowable()) return;
            Throwable err = p.getThrowable();
            log(process + " VOICE_CLICK_ERR " + android.util.Log.getStackTraceString(err));
            p.setResult(null);
            Context c = voiceContext(p.thisObject);
            if (c != null) toast(c, "Lỗi thử giọng: " + shortErr(err));
        });
        hookAlways(voiceHome, "m", new Object[]{}, null, p -> {
            if (!uiAllowed("tools")) return;
            if (p.hasThrowable()) {
                log(process + " VOICE_STEALTH_ERR " + p.getThrowable());
                p.setResult(Boolean.FALSE);
            }
            if (XposedHelpers.getObjectField(p.thisObject, "s") == null) {
                XposedHelpers.setObjectField(p.thisObject, "s", Boolean.TRUE);
            }
            if (android.os.SystemClock.uptimeMillis() - voiceTapAt < 1000L) {
                log(process + " VOICE_STEALTH_RES s=" + XposedHelpers.getObjectField(p.thisObject, "s") + " res=" + p.getResult());
            }
        });
        // ChangeVoiceHomeView.w(int) unconditionally returns false in GameCube; notify directly after it runs.
        hookAlways(voiceHome, "w", new Object[]{int.class}, null, p -> {
            if (!uiAllowed("tools")) return;
            if (p.hasThrowable()) {
                log(process + " VOICE_W_ERR " + p.getThrowable());
                p.setResult(Boolean.FALSE);
            }
            log(process + " VOICE_SENSOR_BLOCKED sensor=" + p.args[0]);
            Context c = voiceContext(p.thisObject);
            if (c != null) toast(c, "Micrô hệ thống đang tắt hoặc Chế độ ẩn danh đang bật; hãy bật lại micrô để thử giọng.");
        });
        guardVoice(voiceHome, "o", new Object[]{}, null, true, "VOICE_O_ERR");
        guardVoice(voiceHome, "p", new Object[]{}, null, true, "VOICE_P_ERR");
        hookAlways(voiceHome, "u", new Object[]{}, null, p -> {
            if (!uiAllowed("tools") || !p.hasThrowable()) return;
            Throwable err = p.getThrowable();
            log(process + " VOICE_U_ERR " + android.util.Log.getStackTraceString(err));
            p.setResult(null);
            showFallbackVoiceConfirmDialog(p.thisObject, err);
        });
        guardVoice(voiceHome, "v", new Object[]{}, null, true, "VOICE_V_ERR");
        guardVoice(voiceHome, "t", new Object[]{}, null, true, "VOICE_T_ERR");
        guardVoice(voiceHome, "d", new Object[]{}, null, true, "VOICE_D_ERR");
        guardVoice(voiceHome, "b", new Object[]{int.class}, null, true, "VOICE_B_ERR");
        guardVoice(voiceHome, "s", new Object[]{}, null, true, "VOICE_S_ERR");
        traceVoiceCollapse("com.vivo.gameassistant.homegui.sideslide.controlcenter.switches.view.NewEdgeGameModeView", "L", new Object[]{}, "NewEdgeGameModeView.L");
        traceVoiceCollapse("com.vivo.gameassistant.homegui.sideslide.controlcenter.switches.view.EdgeSlideLayout", "z", new Object[]{}, "EdgeSlideLayout.z");
        traceVoiceCollapse("ha.e", "Q", new Object[]{}, "ha.e.Q");
        traceVoiceCollapse("com.vivo.gameassistant.o", "O", new Object[]{int.class, String.class, String.class}, "o.O");
        traceVoiceCollapse("com.vivo.gameassistant.o", "P", new Object[]{int.class, String.class, String.class}, "o.P");
        traceVoiceCollapse("com.vivo.gameassistant.y", "u", new Object[]{}, "y.u");
        hook("android.hardware.SensorPrivacyManager", "showSensorUseDialog", new Object[]{int.class}, p -> {
            if (!uiAllowed("tools") || !(p.args[0] instanceof Integer) || (Integer)p.args[0] != 1) return;
            // AOSP showSensorUseDialog hardcodes packageName="android" and taskId=-1;
            // route to showSensorUseDialogForPackageName so Vivo's prompt targets GameCube.
            try {
                XposedHelpers.callMethod(p.thisObject, "showSensorUseDialogForPackageName", 1, "com.vivo.gamecube");
                log(process + " SENSOR_DIALOG_REDIRECT com.vivo.gamecube");
                p.setResult(null);
            } catch (Throwable t) {
                once("sensorDialogErr", "SENSOR_DIALOG_FALLBACK " + t);
            }
        }, null);
    }

    /** Guard voice-preview callbacks so an unhandled exception logs and toasts instead of killing :assistantui. */
    private void guardVoice(String clsName, String method, Object[] sig, Object fallback, boolean showToast, String tag) {
        hookAlways(clsName, method, sig, null, p -> {
            if (!uiAllowed("tools") || !p.hasThrowable()) return;
            Throwable err = p.getThrowable();
            log(process + " " + tag + " " + android.util.Log.getStackTraceString(err));
            p.setResult(fallback);
            if (showToast) {
                Context c = voiceContext(p.thisObject);
                if (c != null) toast(c, "Lỗi thử giọng (" + tag + "): " + shortErr(err));
            }
        });
    }

    /** Log explicit sidebar collapse calls within 2.5s of tapping recording preview without altering behavior. */
    private void traceVoiceCollapse(String clsName, String method, Object[] sig, String tag) {
        hook(clsName, method, sig, p -> {
            if (!uiAllowed("tools") || android.os.SystemClock.uptimeMillis() - voiceTapAt >= 2500L) return;
            String trace = android.util.Log.getStackTraceString(new Throwable()).replace('\n', '|');
            if (trace.length() > 600) trace = trace.substring(0, 600);
            log(process + " VOICE_COLLAPSE_AFTER_TAP " + tag + " " + trace);
        }, null);
    }

    private Context voiceContext(Object obj) {
        if (obj instanceof Context) return (Context)obj;
        if (obj instanceof View) return ((View)obj).getContext();
        if (obj == null) return null;
        for (String name : new String[]{"e", "r", "a", "b"}) {
            try {
                Object v = XposedHelpers.getObjectField(obj, name);
                if (v instanceof Context) return (Context)v;
                if (v != null && ("a".equals(name) || "b".equals(name))) {
                    for (String sub : new String[]{"r", "e"}) {
                        try {
                            Object cv = XposedHelpers.getObjectField(v, sub);
                            if (cv instanceof Context) return (Context)cv;
                        } catch (Throwable ignored) { }
                    }
                }
            } catch (Throwable ignored) { }
        }
        try {
            Class<?> svc = XposedHelpers.findClassIfExists("com.vivo.gameassistant.AssistantUIService", loader);
            if (svc != null) {
                Object ctx = XposedHelpers.getStaticObjectField(svc, "f");
                if (ctx instanceof Context) return (Context)ctx;
            }
        } catch (Throwable ignored) { }
        return null;
    }

    private void ensureVoiceDir(Object presenter, Context hint) {
        if (presenter == null) return;
        String dir = (String)XposedHelpers.getObjectField(presenter, "e");
        File current = dir == null ? null : new File(dir);
        if (isWritableDir(current)) return;
        Context c = hint != null ? hint : voiceContext(presenter);
        if (c == null) return;
        // GameCube runs as android.uid.system, which cannot open files for write under FUSE /storage/emulated/0.
        File safe = new File(c.getFilesDir(), "vgu_voice");
        if (isWritableDir(safe)) {
            String target = safe.getAbsolutePath() + File.separator;
            XposedHelpers.setObjectField(presenter, "e", target);
            once("voiceDir", "VOICE_DIR_REDIRECT " + dir + " -> " + target);
        }
    }

    private void releaseRecorder(Object presenter) {
        if (presenter == null) return;
        Object rec = XposedHelpers.getObjectField(presenter, "j");
        if (rec instanceof MediaRecorder) {
            try { ((MediaRecorder)rec).reset(); } catch (Throwable ignored) { }
            try { ((MediaRecorder)rec).release(); } catch (Throwable ignored) { }
            XposedHelpers.setObjectField(presenter, "j", null);
        }
    }

    private boolean isOriginUiOverseas() {
        try {
            return Boolean.TRUE.equals(XposedHelpers.callStaticMethod(
                    XposedHelpers.findClass("com.originui.core.utils.w", loader), "u"));
        } catch (Throwable ignored) {
            return false;
        }
    }

    private int vDialogAlertStyleId(Context hint) {
        int id = cachedVDialogAlertStyle;
        if (id != 0) return id;
        try {
            id = XposedHelpers.getStaticIntField(
                    XposedHelpers.findClass("com.originui.widget.dialog.R$style", loader), "Vigour_VDialog_Alert");
        } catch (Throwable ignored) { }
        if (id == 0 && hint != null) {
            try {
                id = hint.getResources().getIdentifier("Vigour.VDialog.Alert", "style", "com.vivo.gamecube");
            } catch (Throwable ignored) { }
        }
        if (id != 0) cachedVDialogAlertStyle = id;
        return id;
    }

    private String resString(Context ctx, String name, String fallback) {
        if (ctx == null) return fallback;
        try {
            int id = ctx.getResources().getIdentifier(name, "string", ctx.getPackageName());
            if (id != 0) return ctx.getString(id);
        } catch (Throwable ignored) { }
        return fallback;
    }

    private static String shortErr(Throwable err) {
        if (err == null) return "error";
        String top = err.getClass().getSimpleName();
        Throwable root = err;
        for (int i = 0; i < 6 && root.getCause() != null && root.getCause() != root; i++) {
            root = root.getCause();
        }
        String cause = root.getClass().getSimpleName();
        return root != err && !cause.equals(top) ? top + "/" + cause : top;
    }

    private void showFallbackVoiceConfirmDialog(Object homeView, Throwable originalErr) {
        Context ctx = voiceContext(homeView);
        if (ctx == null) return;
        Runnable show = () -> {
            try {
                AlertDialog.Builder builder = new AlertDialog.Builder(ctx, android.R.style.Theme_DeviceDefault_Dialog_Alert);
                Context dlgCtx = builder.getContext();
                LinearLayout container = new LinearLayout(dlgCtx);
                container.setOrientation(LinearLayout.VERTICAL);
                float density = dlgCtx.getResources().getDisplayMetrics().density;
                container.setPadding(Math.round(24 * density), Math.round(8 * density), Math.round(24 * density), 0);
                CheckBox cb = new CheckBox(dlgCtx);
                cb.setText(resString(ctx, "game_no_longer_tips", "Không nhắc lại"));
                container.addView(cb, new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
                AlertDialog dialog = builder
                        .setTitle(resString(ctx, "game_confirm_record_title", "Ghi âm và xác nhận hiệu ứng âm thanh đã chọn"))
                        .setMessage(resString(ctx, "game_confirm_record_message",
                                "Nếu micrô đang bật, những gì bạn nói sẽ được truyền cho đồng đội của bạn qua micrô. Bạn có chắc chắn muốn tiếp tục chọn không?"))
                        .setView(container)
                        .setNegativeButton(resString(ctx, "game_cancle_record", "Hủy"), (d, which) -> d.dismiss())
                        .setPositiveButton(resString(ctx, "game_continue_record", "Tiếp tục chọn"), (d, which) -> {
                            if (cb.isChecked()) {
                                try {
                                    XposedHelpers.callStaticMethod(
                                            XposedHelpers.findClass("com.vivo.gameassistant.utils.f0", loader),
                                            "k1", ctx, "record_voice", 1, "gamemode_preferences");
                                } catch (Throwable ignored) { }
                            }
                            d.dismiss();
                            try {
                                XposedHelpers.callMethod(homeView, "p");
                            } catch (Throwable t) {
                                log(process + " VOICE_U_FALLBACK_P_ERR " + android.util.Log.getStackTraceString(t));
                                toast(ctx, "Lỗi thử giọng (VOICE_P_ERR): " + shortErr(t));
                            }
                        })
                        .create();
                dialog.setCanceledOnTouchOutside(false);
                Window window = dialog.getWindow();
                if (window != null) window.setType(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY);
                dialog.show();
                log(process + " VOICE_U_FALLBACK_SHOWN");
            } catch (Throwable fallbackErr) {
                log(process + " VOICE_U_FALLBACK_ERR " + android.util.Log.getStackTraceString(fallbackErr));
                toast(ctx, "Lỗi thử giọng (VOICE_U_ERR): " + shortErr(originalErr));
            }
        };
        if (Looper.myLooper() == Looper.getMainLooper()) show.run();
        else new Handler(Looper.getMainLooper()).post(show);
    }

    private static boolean isWritableDir(File dir) {
        if (dir == null) return false;
        if (!dir.exists() && !dir.mkdirs()) return false;
        if (!dir.isDirectory()) return false;
        try {
            File probe = File.createTempFile(".vgu_rw", null, dir);
            probe.delete();
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    /** Show feedback via GameCube's native in-game overlay toast so Vivo's game notification blocker does not suppress it. */
    private void toast(Context ctx, String text) {
        if (text == null || text.isEmpty()) return;
        Context appCtx = ctx != null ? ctx.getApplicationContext() : null;
        Context target = appCtx != null ? appCtx : ctx;
        Runnable show = () -> {
            try {
                Class<?> m0Cls = XposedHelpers.findClassIfExists("com.vivo.gameassistant.m0", loader);
                if (m0Cls != null) {
                    Object helper = XposedHelpers.callStaticMethod(m0Cls, "b");
                    if (helper != null) {
                        if (XposedHelpers.getObjectField(helper, "a") == null && target != null
                                && "com.vivo.gamecube".equals(target.getPackageName())) {
                            XposedHelpers.setObjectField(helper, "a", target);
                        }
                        if (XposedHelpers.getObjectField(helper, "a") != null) {
                            XposedHelpers.callMethod(helper, "g", text);
                            return;
                        }
                    }
                }
            } catch (Throwable t) {
                once("toastM0Err", "VOICE_TOAST_M0_ERR " + t);
            }
            if (target != null) {
                try { Toast.makeText(target, text, Toast.LENGTH_SHORT).show(); }
                catch (Throwable ignored) { }
            }
        };
        if (Looper.myLooper() == Looper.getMainLooper()) show.run();
        else new Handler(Looper.getMainLooper()).post(show);
    }

    private void hideVaaControl(android.view.View panel) throws Throwable {
        int rowId = panel.getResources().getIdentifier("cl_vaa", "id", panel.getContext().getPackageName());
        android.view.View row = rowId == 0 ? null : panel.findViewById(rowId);
        if (row != null) row.setVisibility(android.view.View.GONE);
    }

    private static final Set<String> MEMC_KEYS = new HashSet<>(Arrays.asList(
            "gpu_memc_whitelist_apps", "gpu_memc_gles_whitelist_apps", "gpu_memc_vulkan_whitelist_apps",
            "gpu_memc_dynamic_whitelist_apps", "gpu_memc_gles_dynamic_whitelist_apps", "gpu_memc_vulkan_dynamic_whitelist_apps"));
    private static final Set<String> VSR_KEYS = new HashSet<>(Arrays.asList(
            "vsr_whitelist_apps", "vsr_all_whitelist_apps", "vsr_gles_whitelist_apps", "vsr_vulkan_whitelist_apps"));
    private Object frameProfile(String pkg) {
        int target = state.policy(pkg).targetFps;
        int gameFps = target == 90 ? 60 : target == 144 ? 90 : target / 2;
        List<Object> boost = Collections.singletonList(XposedHelpers.newInstance(
                XposedHelpers.findClass("s7.b", loader), gameFps, target / 2, target));
        List<Object> power = Collections.singletonList(XposedHelpers.newInstance(
                XposedHelpers.findClass("s7.b", loader), 60, 30, 60));
        Map<Integer, Map<String, String>> tips = new HashMap<>();
        for (int fps : new int[]{30, 60, 90, 120, 144}) {
            Map<String, String> tip = new HashMap<>(); tip.put("tipStringName", ""); tip.put("tipString", fps + " FPS");
            tips.put(fps, tip);
        }
        return XposedHelpers.newInstance(XposedHelpers.findClass(
                "com.vivo.common.frameintersupportlist.entity.a", loader),
                pkg, pkg, "#", Policy.GPU_ROUTE, false, boost, power, tips, 47.0d, 44.0d, 0, 0);
    }

    private boolean hasStockFrameProfile(String pkg) {
        // Ask the unhooked lookup; do not guess from gameIndex or spoof game identity.
        try {
            Class<?> type = XposedHelpers.findClass("m9.j", loader);
            Method method = XposedHelpers.findMethodExact(type, "s", String.class);
            Object result = XposedBridge.invokeOriginalMethod(method, XposedHelpers.newInstance(type), new Object[]{pkg});
            return result != null && !syntheticFrames.contains(result);
        } catch (Throwable ignored) { return true; } // Unknown => preserve stock behavior.
    }

    @SuppressWarnings("unchecked")
    private synchronized void ensureFrameProfile(String pkg) {
        Class<?> service = XposedHelpers.findClass("com.vivo.gameassistant.AssistantUIService", loader);
        List<Object> original = (List<Object>)XposedHelpers.getStaticObjectField(service, "h");
        List<Object> list = original == null ? new ArrayList<>() : new ArrayList<>(original);
        int target = state.policy(pkg).targetFps;
        list.removeIf(item -> {
            if (!syntheticFrames.contains(item)) return false;
            String name = (String)XposedHelpers.callMethod(item, "k");
            return !allowed(name, "memc") || !Integer.valueOf(state.policy(name).targetFps).equals(frameTargets.get(name));
        });
        if (allowed(pkg, "memc")) {
            boolean present = false;
            for (Object entry : list) if (pkg.equals(XposedHelpers.callMethod(entry, "k"))) { present = true; break; }
            if (!present) {
                Object entry = frameProfile(pkg);
                list.add(entry); syntheticFrames.add(entry); frameTargets.put(pkg, target);
                once("frameprofile:" + pkg, "MEMC_PROFILE pkg=" + pkg + " GPU route=3 source=" + target/2 + " target=" + target);
            }
        }
        if (original == null || !list.equals(original)) XposedHelpers.setStaticObjectField(service, "h",
                new java.util.concurrent.CopyOnWriteArrayList<>(list));
    }

    @SuppressWarnings("unchecked")
    private synchronized void ensureResolutionProfile(String pkg) {
        Class<?> service = XposedHelpers.findClass("com.vivo.gameassistant.AssistantUIService", loader);
        // 'i' is the original DEX field name; JADX displays it as f17704i.
        List<Object> original = (List<Object>)XposedHelpers.getStaticObjectField(service, "i");
        List<Object> list = original == null ? new ArrayList<>() : new ArrayList<>(original);
        list.removeIf(item -> syntheticResolution.contains(item)
                && !allowed((String)XposedHelpers.callMethod(item, "p"), "vsr"));
        if (allowed(pkg, "vsr")) {
            boolean present = false;
            for (Object entry : list) if (pkg.equals(XposedHelpers.callMethod(entry, "p"))) { present = true; break; }
            if (!present) {
                Object entry = XposedHelpers.newInstance(XposedHelpers.findClass("n8.e", loader),
                        pkg, pkg, "#", 1, 30, 60, 0, 0, 47.0d, 44.0d, 47.0d, 44.0d,
                        Policy.GPU_ROUTE, 0, 0, 0, "");
                list.add(entry); syntheticResolution.add(entry);
                once("vsrprofile:" + pkg, "VSR_PROFILE pkg=" + pkg + " high-mode only");
            }
        }
        if (original == null || !list.equals(original)) XposedHelpers.setStaticObjectField(service, "i",
                new java.util.concurrent.CopyOnWriteArrayList<>(list));
    }

    private void registerVsyncImd(Object vsyncImd, String pkg) {
        if (vsyncImd == null || pkg == null || pkg.isEmpty()) return;
        if (!Boolean.TRUE.equals(XposedHelpers.callMethod(vsyncImd, "p", pkg)))
            XposedHelpers.callStaticMethod(vsyncImd.getClass(), "h", pkg, "0x82f|0x82f");
    }

    @SuppressWarnings("unchecked")
    private void watchHooks() {
        // z(String) controls Genshin SDK interpretation, not general admission. Keep it stock.
        hook("e0.a", "o", new Object[]{int.class, int[].class}, null, p -> {
            int[] values = (int[])p.args[1];
            if ((Integer)p.args[0] == 258 && values != null)
                once("vgpu:" + Arrays.toString(values), "WATCH_VGPU_REQUEST " + Arrays.toString(values)
                        + " apiReturn=" + p.getResult());
        });
        hook("e0.b", "J", new Object[]{String.class, int.class}, null, p -> {
            if (Boolean.TRUE.equals(p.getResult())) return;
            String pkg = (String)p.args[0];
            int fps = (Integer)p.args[1];
            if (fps > 0 && allowed(pkg, "display") && Boolean.TRUE.equals(
                    XposedHelpers.callStaticMethod(p.method.getDeclaringClass(), "O", fps))) {
                p.setResult(true);
                once("privfps:" + pkg + ":" + fps, "PRIVATE_FPS_ALLOWED pkg=" + pkg + " fps=" + fps);
            }
        });
        String vsyncImd = "e0.v";
        hook(vsyncImd, "n", new Object[]{}, p -> {
            if (!state.policy().enabled) return;
            for (String pkg : state.packageList("tools")) registerVsyncImd(p.thisObject, pkg);
        }, null);
        for (String syncMethod : new String[]{"y", "z"}) {
            hook(vsyncImd, syncMethod, new Object[]{boolean.class}, p -> {
                if (!state.policy().enabled) return;
                for (String pkg : state.packageList("tools")) registerVsyncImd(p.thisObject, pkg);
            }, null);
        }
        hook(vsyncImd, "v", new Object[]{String.class}, null, p -> {
            if (Boolean.TRUE.equals(p.getResult())) return;
            String pkg = (String)p.args[0];
            if (!allowed(pkg, "tools")) return;
            registerVsyncImd(p.thisObject, pkg);
            boolean prev = XposedHelpers.getBooleanField(p.thisObject, "c");
            try {
                XposedHelpers.setBooleanField(p.thisObject, "c", true);
                boolean active = Boolean.TRUE.equals(XposedBridge.invokeOriginalMethod(p.method, p.thisObject, p.args));
                p.setResult(active);
                if (active) once("vsyncimd:" + pkg, "VSYNC_IMD_ACTIVE pkg=" + pkg);
            } finally {
                XposedHelpers.setBooleanField(p.thisObject, "c", prev);
            }
        });
        hook("s0.a", "f", new Object[]{}, p -> {
            String pkg = (String)XposedHelpers.getObjectField(p.thisObject, "b");
            Set<String> supported = (Set<String>)XposedHelpers.getObjectField(p.thisObject, "g");
            if (supported == null || pkg == null || pkg.isEmpty()) return;
            if (allowed(pkg, "tools")) {
                if (!supported.contains(pkg)) { supported.add(pkg); syntheticGyro.add(pkg); }
            } else if (syntheticGyro.remove(pkg)) {
                supported.remove(pkg);
            }
        }, null);
    }

    private void systemHooks() {
        String service = "com.vivo.services.game.GameManagerService";
        // systemReady runs after provider services are available; all polling is asynchronous.
        hook(service, "systemReady", new Object[]{}, null, p -> {
            state.start((Context)XposedHelpers.getObjectField(p.thisObject, "mContext"));
        });
        backend("memc", "MEMC", "MEMC", "memc");
        genericMemcBackend();
        genericVsrBackend();
        hook("com.vivo.sensor.brightness.info.AutoList", "isGameGryoPromotionWhiteList",
                new Object[]{String.class}, null, p -> {
            if (!Boolean.TRUE.equals(p.getResult()) && allowed((String)p.args[0], "tools")) p.setResult(true);
        });
        hook("com.vivo.services.touchscreen.TouchScreenService", "isDownLatencyGame",
                new Object[]{String.class}, null, p -> {
            String pkg = (String)p.args[0];
            Class<?> svc = p.method.getDeclaringClass();
            String[] configured = (String[])XposedHelpers.getStaticObjectField(svc, "mDownLatencyGameName");
            if (configured != null && configured.length > 0
                    && !XposedHelpers.getStaticBooleanField(svc, "mreduceBufTxActDown")
                    && allowed(pkg, "tools")) {
                XposedHelpers.setStaticBooleanField(svc, "mreduceBufTxActDown", true);
                once("downlatency:" + pkg, "TOUCH_DOWN_LATENCY_ENABLED pkg=" + pkg);
            }
        });
        auditDispatch(service, "dispatchMEMCEnabled", "memc");
        auditDispatch(service, "dispatchVSREnabled", "vsr");
        RrmRefreshHooks.install(loader, state);
    }

    private void genericVsrBackend() {
        String controller = "com.vivo.services.game.sr.VSRController";
        hook(controller, "isVSRPostProcessingWhitelistApp", new Object[]{String.class}, null, p -> {
            if (allowed((String)p.args[0], "vsr")
                    && XposedHelpers.getStaticBooleanField(p.thisObject.getClass(), "SUPPORT_VSR_POST_PROCESSING"))
                p.setResult(true);
        });
        hook("com.vivo.services.game.sr.VSRConfigParser", "supportVSRPostProcessingForCurrentModel",
                new Object[]{String.class}, null, p -> {
            if (allowed((String)p.args[0], "vsr") && Boolean.TRUE.equals(XposedHelpers.callStaticMethod(
                    p.method.getDeclaringClass(), "supportVSRPostProcessing"))) p.setResult(true);
        });
    }

    private void genericMemcBackend() {
        String controller = "com.vivo.services.game.memc.MEMCController";
        // For unknown games no vendor SDK event arrives. Use only the real sidebar request's
        // declared source rate, not an invented measurement or a spoofed Genshin SDK event.
        hook(controller, "getSdkGameTargetFps", new Object[]{String.class, int.class}, null, p -> {
            String pkg = (String)p.args[0];
            if ((Integer)p.getResult() > 0 || !allowed(pkg, "memc")) return;
            String active = (String)XposedHelpers.getObjectField(p.thisObject, "mCurMEMCPackage");
            if (!pkg.equals(active)) return;
            int[] request = (int[])XposedHelpers.getObjectField(p.thisObject, "mValues");
            if (request != null && request.length >= 5 && request[0] == 1
                    && request[1] == Policy.GPU_ROUTE
                    && (request[3] == 30 || request[3] == 45 || request[3] == 60 || request[3] == 72))
                p.setResult(request[3]);
        });
        hook(controller, "updateNoErrorState", new Object[]{}, null, p -> {
            if (XposedHelpers.getBooleanField(p.thisObject, "mNoError")) return;
            if (XposedHelpers.getIntField(p.thisObject, "mMEMCGlesRunning") <= 0
                    && XposedHelpers.getIntField(p.thisObject, "mMEMCVulkanRunning") <= 0) return;
            String pkg = (String)XposedHelpers.getObjectField(p.thisObject, "mCurMEMCPackage");
            if (!allowed(pkg, "memc")) return;
            if (XposedHelpers.getIntField(p.thisObject, "mCurMEMCPid") <= 0) {
                int[] request = (int[])XposedHelpers.getObjectField(p.thisObject, "mValues");
                if (request != null && request.length >= 3 && request[0] == 1 && request[2] > 0)
                    XposedHelpers.setIntField(p.thisObject, "mCurMEMCPid", request[2]);
            }
            XposedHelpers.setBooleanField(p.thisObject, "mNoError", true);
        });
        hook("com.vivo.services.game.memc.MEMCConfigParser", "getMEMCFpsForPackage",
                new Object[]{String.class, int.class, int.class, double.class, boolean.class}, null, p -> {
            String pkg = (String)p.args[0];
            int mode = (Integer)p.args[2];
            if (p.getResult() != null || !allowed(pkg, "memc") || (mode != 1 && mode != 2)) return;
            double temp = (Double)p.args[3];
            int target = mode == 2 ? 60 : state.policy(pkg).targetFps;
            if (Policy.thermalStopped(genericOverheat.contains(pkg), temp)) genericOverheat.add(pkg);
            else genericOverheat.remove(pkg);
            boolean stopped = genericOverheat.contains(pkg);
            p.setResult(XposedHelpers.newInstance(XposedHelpers.findClass(
                    "com.vivo.services.game.memc.MEMCConfigParser$MEMCFps", loader),
                    stopped ? 0 : target, stopped ? 0 : target));
            once("genericbackend:" + pkg + stopped, "MEMC_BACKEND_PROFILE pkg=" + pkg
                    + " source=" + target/2 + " target=" + target + " thermalStopped=" + stopped);
        });
    }

    private void backend(String path, String stem, String flagStem, String feature) {
        String base = "com.vivo.services.game." + path + ".";
        String controller = base + stem + "Controller";
        String parser = base + stem + "ConfigParser";
        for (String api : new String[]{"Gles", "Vulkan"}) {
            String flag = "SUPPORT_" + flagStem + "_" + api.toUpperCase(Locale.ROOT);
            hook(controller, "is" + stem + api + "WhitelistApp", new Object[]{String.class}, null, p -> {
                String pkg = (String)p.args[0];
                if (allowed(pkg, feature) && XposedHelpers.getStaticBooleanField(p.thisObject.getClass(), flag)) {
                    p.setResult(true);
                    once("backend:" + feature + api + pkg, "BACKEND_ALLOWED " + feature + "/" + api + " pkg=" + pkg);
                }
            });
            hook(parser, "support" + stem + api + "ForCurrentModel", new Object[]{String.class}, null, p -> {
                if (allowed((String)p.args[0], feature)
                        && Boolean.TRUE.equals(XposedHelpers.callStaticMethod((Class<?>)p.method.getDeclaringClass(), "support" + stem + api)))
                    p.setResult(true);
            });
        }
        // Post-processing VSR stays on its OEM profile list; no forced GLES/Vulkan hardware flags.
    }

    private void auditDispatch(String service, String method, String feature) {
        hook(service, method, new Object[]{String.class, int.class, int.class, int.class, int.class}, null, p -> {
            if (allowed((String)p.args[0], feature))
                once("dispatch:" + method + Arrays.toString(p.args), "NATIVE_DISPATCH " + method + " " + Arrays.toString(p.args));
        });
    }
}
