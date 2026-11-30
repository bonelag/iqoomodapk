package io.github.vivogameunlock;

import android.content.Context;
import android.view.View;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.List;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;

/**
 * Unlocks Vivo GameCube's in-game GPU Driver Control / Display Settings panel (GpuPanelView),
 * Qualcomm AutoVRS / MediaTek AIVRS toggles, and fixes blank-package GPU profile saving.
 */
final class GpuControlHooks {
    private final ClassLoader loader;
    private final RuntimeState state;
    private final DynamicTargets.CoreTargets core;
    private final DynamicTargets.GpuTargets gpu;

    private GpuControlHooks(ClassLoader loader, RuntimeState state,
                            DynamicTargets.CoreTargets core, DynamicTargets.GpuTargets gpu) {
        this.loader = loader;
        this.state = state;
        this.core = core;
        this.gpu = gpu;
    }

    static void install(ClassLoader loader, RuntimeState state, DynamicTargets.GameCubeTargets targets) {
        if (targets == null || targets.gpu == null || !targets.gpu.isReady()) {
            GameUnlock.log("GPU_HOOKS_SKIPPED targets_incomplete");
            return;
        }
        new GpuControlHooks(loader, state, targets.core, targets.gpu).apply();
    }

    private String currentGame() {
        String cls = core != null && core.currentGameClass != null ? core.currentGameClass : "com.vivo.gameassistant.o";
        String sing = core != null && core.currentGameSingleton != null ? core.currentGameSingleton : "V";
        String get = core != null && core.currentGameMethod != null ? core.currentGameMethod : "O0";
        try {
            Class<?> c = XposedHelpers.findClass(cls, loader);
            Object inst = XposedHelpers.callStaticMethod(c, sing);
            if (inst == null) return "";
            Object pkg = XposedHelpers.callMethod(inst, get);
            return pkg instanceof String ? (String) pkg : "";
        } catch (Throwable ignored) {
            return "";
        }
    }

    private boolean gpuEnabledFor(String pkg) {
        String target = (pkg != null && !pkg.isEmpty()) ? pkg : currentGame();
        if (target == null || target.isEmpty()) return false;
        Policy p = state.policy(target);
        return p.allows(target) && p.gpuControl;
    }

    private void apply() {
        int installed = 0;

        // 1. Display Settings capability gate (e.g. f0.L0()Z)
        if (gpu.displayGate != null) {
            if (hookMethod(gpu.displayGate.className, gpu.displayGate.methodName, new Class<?>[0], new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    if (Boolean.TRUE.equals(p.getResult())) return;
                    if (gpuEnabledFor(null)) p.setResult(Boolean.TRUE);
                }
            })) installed++;
        }

        // 2. QuickSwitch 7-arg tile loader: force DISPLAY_SETTING tile visible
        if (gpu.switchLoaderClass != null && gpu.switchLoaderMethod != null
                && gpu.switchLoaderThirdParamClass != null && gpu.tileTypeGetter != null
                && gpu.tileVisibleSetter != null) {
            try {
                Class<?> mdm = XposedHelpers.findClass("android.multidisplay.MultiDisplayManager", loader);
                Class<?> p2 = XposedHelpers.findClass(gpu.switchLoaderThirdParamClass, loader);
                if (hookMethod(gpu.switchLoaderClass, gpu.switchLoaderMethod,
                        new Class<?>[]{Context.class, mdm, p2, boolean.class, boolean.class, List.class, List.class},
                        new XC_MethodHook() {
                            @Override protected void afterHookedMethod(MethodHookParam p) {
                                if (!gpuEnabledFor(null)) return;
                                revealDisplaySettingTile(p.args[5]);
                                revealDisplaySettingTile(p.args[6]);
                            }
                        })) installed++;
            } catch (Throwable t) {
                GameUnlock.log("GPU_LOADER_HOOK_ERR " + t);
            }
        }

        // 3. QuickSwitch click handler: bypass OEM gate and launch GpuPanelView directly
        if (gpu.switchClickClass != null && gpu.switchClickMethod != null
                && gpu.tileItemClass != null && gpu.tileTypeGetter != null
                && gpu.gpuLauncherClass != null && gpu.gpuLauncherShowMethod != null) {
            try {
                Class<?> tileCls = XposedHelpers.findClass(gpu.tileItemClass, loader);
                if (hookMethod(gpu.switchClickClass, gpu.switchClickMethod,
                        new Class<?>[]{tileCls, View.class}, new XC_MethodHook() {
                            @Override protected void beforeHookedMethod(MethodHookParam p) {
                                Object tile = p.args[0];
                                if (tile == null || !gpuEnabledFor(null)) return;
                                Object type = XposedHelpers.callMethod(tile, gpu.tileTypeGetter);
                                if (!(type instanceof Enum<?>) || !"DISPLAY_SETTING".equals(((Enum<?>) type).name())) {
                                    return;
                                }
                                Object host = p.thisObject;
                                if (host == null) return;
                                try {
                                    if (gpu.sidebarFieldOnClick != null && gpu.sidebarDismissMethod != null) {
                                        Object sidebar = XposedHelpers.getObjectField(host, gpu.sidebarFieldOnClick);
                                        if (sidebar != null) XposedHelpers.callMethod(sidebar, gpu.sidebarDismissMethod);
                                    }
                                    Object launcher = gpu.gpuLauncherFieldOnClick != null
                                            ? XposedHelpers.getObjectField(host, gpu.gpuLauncherFieldOnClick) : null;
                                    if (launcher == null) {
                                        Class<?> launcherCls = XposedHelpers.findClass(gpu.gpuLauncherClass, loader);
                                        Constructor<?> ctor = launcherCls.getDeclaredConstructor();
                                        ctor.setAccessible(true);
                                        launcher = ctor.newInstance();
                                        if (gpu.gpuLauncherFieldOnClick != null) {
                                            XposedHelpers.setObjectField(host, gpu.gpuLauncherFieldOnClick, launcher);
                                        }
                                    }
                                    XposedHelpers.callMethod(launcher, gpu.gpuLauncherShowMethod, 200L);
                                    p.setResult(null);
                                } catch (Throwable err) {
                                    GameUnlock.log("GPU_CLICK_LAUNCH_ERR " + err);
                                }
                            }
                        })) installed++;
            } catch (Throwable t) {
                GameUnlock.log("GPU_CLICK_HOOK_ERR " + t);
            }
        }

        // 4. Fix empty package name when saving Qualcomm / MediaTek GPU profiles
        if (gpu.saveMethod != null) {
            Class<?>[] saveParams = {Context.class, boolean.class, String.class, String[].class};
            XC_MethodHook saveFix = new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam p) {
                    String cur = currentGame();
                    if (!gpuEnabledFor(cur)) return;
                    String pkg = (String) p.args[2];
                    if (pkg == null || pkg.trim().isEmpty()) {
                        p.args[2] = cur;
                    }
                }
            };
            if (gpu.qcomSaveClass != null && hookMethod(gpu.qcomSaveClass, gpu.saveMethod, saveParams, saveFix)) installed++;
            if (gpu.mtkSaveClass != null && hookMethod(gpu.mtkSaveClass, gpu.saveMethod, saveParams, saveFix)) installed++;
        }

        // 5. Unlock Qualcomm AutoVRS & MediaTek AIVRS (production & per-game gates)
        for (DynamicTargets.MethodTarget target : gpu.vrsContextGates) {
            if (hookMethod(target.className, target.methodName, new Class<?>[]{Context.class}, new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    if (Boolean.TRUE.equals(p.getResult())) return;
                    if (gpuEnabledFor(null)) p.setResult(Boolean.TRUE);
                }
            })) installed++;
        }
        for (DynamicTargets.MethodTarget target : gpu.vrsPackageGates) {
            if (hookMethod(target.className, target.methodName, new Class<?>[]{String.class}, new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    if (Boolean.TRUE.equals(p.getResult())) return;
                    String argPkg = p.args.length > 0 && p.args[0] instanceof String ? (String) p.args[0] : null;
                    if (gpuEnabledFor(argPkg)) p.setResult(Boolean.TRUE);
                }
            })) installed++;
        }

        GameUnlock.log("GPU_HOOKS_READY count=" + installed
                + " gate=" + gpu.displayGate
                + " loader=" + gpu.switchLoaderClass + "." + gpu.switchLoaderMethod
                + " click=" + gpu.switchClickClass + "." + gpu.switchClickMethod);
    }

    private void revealDisplaySettingTile(Object maybeList) {
        if (!(maybeList instanceof List<?>)) return;
        for (Object item : (List<?>) maybeList) {
            if (item == null) continue;
            try {
                Object type = XposedHelpers.callMethod(item, gpu.tileTypeGetter);
                if (type instanceof Enum<?> && "DISPLAY_SETTING".equals(((Enum<?>) type).name())) {
                    XposedHelpers.callMethod(item, gpu.tileVisibleSetter, Boolean.TRUE);
                }
            } catch (Throwable ignored) { }
        }
    }

    private boolean hookMethod(String className, String methodName, Class<?>[] params, XC_MethodHook callback) {
        try {
            Class<?> cls = XposedHelpers.findClass(className, loader);
            Method m = XposedHelpers.findMethodExact(cls, methodName, params);
            XposedBridge.hookMethod(m, callback);
            return true;
        } catch (Throwable t) {
            GameUnlock.log("GPU_HOOK_MISS " + className + "." + methodName + ": " + t.getClass().getSimpleName());
            return false;
        }
    }
}
