package io.github.vivogameunlock;

import android.content.Context;
import android.os.Handler;
import android.view.Display;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;

/**
 * System-server Vivo RMS Refresh Rate Manager (RRM) lock supporting 9 priority tiers
 * plus global and per-game refresh rate rules with instant live reconfiguration.
 */
final class RrmRefreshHooks {
    private static final String RRM_PKG = "com.vivo.services.rms.display.";
    private static final long HANDLE_A = 910401L;
    private static final long HANDLE_B = 910402L;

    // 9 RRM priority tiers matching Vivo RefreshRateAdjuster arbitration hierarchy (70015..105100).
    private static final String[] TIER_SCENE = {
            "Interaction", "AppRequest", "AppRequest", "AppRequest", "AppRequest",
            "Power", "Animation", "FixRate", "FixRate"
    };
    private static final int[] TIER_ADJ = {
            15, 8, 25, 35, 50, 40, 60, -1, 100
    };

    private final ClassLoader loader;
    private final RuntimeState state;

    private Method wrmGetInstance;
    private Method wrmGetWindowsByDisplay;
    private Field wrmHandlerField;
    private Field winRecPkgField;
    private Field winRecStartingField;
    private Method pdmGetInstance;
    private Method pdmGetPhysicalDisplay;
    private Method pdIsScreenOn;
    private Method pdGetSupportedModes;
    private Method rraGetInstance;
    private Method rraAcquire16;
    private Method rraRelease2;
    private Method rraUpdateConfig;

    private volatile Object wrmInstance;
    private volatile Handler wrmHandler;
    private volatile long activeHandle = 0L;
    private volatile int activeHz = 0;
    private volatile int activeTier = 0;
    private volatile boolean attached = false;

    private RrmRefreshHooks(ClassLoader loader, RuntimeState state) {
        this.loader = loader;
        this.state = state;
    }

    static void install(ClassLoader loader, RuntimeState state) {
        try {
            new RrmRefreshHooks(loader, state).hook();
        } catch (Throwable t) {
            GameUnlock.log("RRM_INIT_SKIPPED " + t.getClass().getSimpleName() + ": " + t.getMessage());
        }
    }

    private void hook() throws Throwable {
        Class<?> rmsCls = XposedHelpers.findClass("com.vivo.services.rms.RmsInjectorImpl", loader);
        Class<?> wrmCls = XposedHelpers.findClass(RRM_PKG + "WindowRequestManager", loader);
        Class<?> winRecCls = XposedHelpers.findClass(RRM_PKG + "WindowRequestManager$WindowRecord", loader);
        Class<?> pdmCls = XposedHelpers.findClass(RRM_PKG + "PhysicalDisplayManager", loader);
        Class<?> pdCls = XposedHelpers.findClass(RRM_PKG + "PhysicalDisplay", loader);
        Class<?> rraCls = XposedHelpers.findClass(RRM_PKG + "RefreshRateAdjuster", loader);

        wrmGetInstance = XposedHelpers.findMethodExact(wrmCls, "getInstance");
        wrmGetWindowsByDisplay = XposedHelpers.findMethodExact(wrmCls, "getWindowsByDisplay", int.class);
        wrmHandlerField = XposedHelpers.findFieldIfExists(wrmCls, "mHander");
        if (wrmHandlerField == null) wrmHandlerField = XposedHelpers.findFieldIfExists(wrmCls, "mHandler");
        if (wrmHandlerField != null) wrmHandlerField.setAccessible(true);

        winRecPkgField = XposedHelpers.findField(winRecCls, "pkgName");
        winRecPkgField.setAccessible(true);
        winRecStartingField = XposedHelpers.findFieldIfExists(winRecCls, "startingWindow");
        if (winRecStartingField != null) winRecStartingField.setAccessible(true);

        pdmGetInstance = XposedHelpers.findMethodExact(pdmCls, "getInstance");
        pdmGetPhysicalDisplay = XposedHelpers.findMethodExact(pdmCls, "getPhysicalDisplay", int.class);
        pdIsScreenOn = XposedHelpers.findMethodExact(pdCls, "isScreenOn");
        pdGetSupportedModes = XposedHelpers.findMethodExact(pdCls, "getSupportedModes");

        rraGetInstance = XposedHelpers.findMethodExact(rraCls, "getInstance");
        rraAcquire16 = XposedHelpers.findMethodExact(rraCls, "acquireRefreshRate",
                long.class, String.class, String.class,
                int.class, int.class, int.class, int.class, int.class, int.class,
                int.class, int.class, int.class, int.class, int.class, int.class, int.class);
        rraRelease2 = XposedHelpers.findMethodExact(rraCls, "releaseRefreshRate", int.class, long.class);
        rraUpdateConfig = XposedHelpers.findMethodExactIfExists(rraCls, "requestUpdateActiveConfig");

        // Hook RmsInjectorImpl.initialize(Context) to attach after RMS boots.
        XposedHelpers.findAndHookMethod(rmsCls, "initialize", Context.class, new XC_MethodHook() {
            @Override protected void afterHookedMethod(MethodHookParam p) {
                attachToWrm();
            }
        });

        // Hook WindowRequestManager.applyRequest(int) so foreground window switches immediately re-evaluate per-game Hz.
        XposedHelpers.findAndHookMethod(wrmCls, "applyRequest", int.class, new XC_MethodHook() {
            @Override protected void afterHookedMethod(MethodHookParam p) {
                if (wrmInstance == null) wrmInstance = p.thisObject;
                if (!attached) attachToWrm();
                syncVote();
            }
        });

        // If tier 9 is selected, also let RefreshRateRequest.isAlwaysRespectAppRequest() recognize our handle.
        try {
            Class<?> reqCls = XposedHelpers.findClass(RRM_PKG + "RefreshRateRequest", loader);
            final Field handleField = XposedHelpers.findFieldIfExists(reqCls, "handle");
            if (handleField != null) {
                handleField.setAccessible(true);
                XposedHelpers.findAndHookMethod(reqCls, "isAlwaysRespectAppRequest", new XC_MethodHook() {
                    @Override protected void afterHookedMethod(MethodHookParam p) {
                        if (Boolean.TRUE.equals(p.getResult())) return;
                        long h = activeHandle;
                        if (h <= 0 || state.rrmPriority() < 8) return;
                        try {
                            Object raw = handleField.get(p.thisObject);
                            if (raw instanceof String && ((String) raw).endsWith("_" + h)) {
                                p.setResult(Boolean.TRUE);
                            }
                        } catch (Throwable ignored) { }
                    }
                });
            }
        } catch (Throwable ignored) { }

        state.addChangeListener(this::postSync);
        GameUnlock.log("RRM_HOOKS_READY");
    }

    private synchronized void attachToWrm() {
        if (attached) return;
        try {
            Object wrm = wrmInstance != null ? wrmInstance : wrmGetInstance.invoke(null);
            if (wrm == null) return;
            wrmInstance = wrm;
            if (wrmHandlerField != null) {
                Object h = wrmHandlerField.get(wrm);
                if (h instanceof Handler) wrmHandler = (Handler) h;
            }
            attached = true;
            postSync();
        } catch (Throwable ignored) { }
    }

    private void postSync() {
        Handler h = wrmHandler;
        if (h != null) {
            h.post(() -> {
                syncVote();
                requestArbitrationRefresh();
            });
        }
    }

    private synchronized void syncVote() {
        try {
            if (!state.hasAnyRrmRule()) {
                releaseVote();
                return;
            }
            Object pdm = pdmGetInstance.invoke(null);
            Object pd = pdm != null ? pdmGetPhysicalDisplay.invoke(pdm, 0) : null;
            if (pd == null) return;
            if (!Boolean.TRUE.equals(pdIsScreenOn.invoke(pd))) {
                releaseVote();
                return;
            }
            String fgPkg = detectForegroundPackage();
            int targetHz = state.effectiveRefreshHz(fgPkg);
            if (targetHz <= 0 || !displaySupportsHz(pd, targetHz)) {
                releaseVote();
                return;
            }
            int tier = Policy.normalizePriority(state.rrmPriority());
            if (activeHandle > 0 && activeHz == targetHz && activeTier == tier) return;

            Object rra = rraGetInstance.invoke(null);
            if (rra == null) return;
            long prev = activeHandle;
            long next = prev == HANDLE_A ? HANDLE_B : HANDLE_A;
            String scene = TIER_SCENE[tier - 1];
            int adj = TIER_ADJ[tier - 1];
            Object res = rraAcquire16.invoke(rra,
                    next, scene, "CubeUnlocker_" + targetHz,
                    -1, 0, targetHz, 0, 0, 0,
                    adj, 0, 0, 0, 14, 0, 0);
            if (res instanceof Long && ((Long) res) > 0L) {
                activeHandle = next;
                activeHz = targetHz;
                activeTier = tier;
                if (prev > 0L && prev != next) {
                    try { rraRelease2.invoke(rra, 0, prev); } catch (Throwable ignored) { }
                }
                GameUnlock.log("RRM_VOTE_APPLIED pkg=" + fgPkg + " hz=" + targetHz + " tier=" + tier + " scene=" + scene);
            }
        } catch (Throwable t) {
            GameUnlock.log("RRM_SYNC_ERR " + t.getClass().getSimpleName());
        }
    }

    private void releaseVote() {
        long h = activeHandle;
        if (h <= 0L) return;
        activeHandle = 0L;
        activeHz = 0;
        activeTier = 0;
        try {
            Object rra = rraGetInstance.invoke(null);
            if (rra != null) rraRelease2.invoke(rra, 0, h);
            GameUnlock.log("RRM_VOTE_RELEASED handle=" + h);
        } catch (Throwable ignored) { }
    }

    private void requestArbitrationRefresh() {
        if (rraUpdateConfig == null) return;
        try {
            Object rra = rraGetInstance.invoke(null);
            if (rra != null) rraUpdateConfig.invoke(rra);
        } catch (Throwable ignored) { }
    }

    private String detectForegroundPackage() {
        try {
            Object wrm = wrmInstance != null ? wrmInstance : wrmGetInstance.invoke(null);
            if (wrm == null) return "";
            Object listObj = wrmGetWindowsByDisplay.invoke(wrm, 0);
            if (!(listObj instanceof ArrayList<?>)) return "";
            ArrayList<?> windows = (ArrayList<?>) listObj;
            for (int i = windows.size() - 1; i >= 0; i--) {
                Object rec = windows.get(i);
                if (rec == null) continue;
                if (winRecStartingField != null && Boolean.TRUE.equals(winRecStartingField.get(rec))) continue;
                Object pkg = winRecPkgField.get(rec);
                if (pkg instanceof String && !((String) pkg).isEmpty()) {
                    String name = (String) pkg;
                    if (!"com.android.systemui".equals(name) && !"com.vivo.gamecube".equals(name)) {
                        return name;
                    }
                }
            }
        } catch (Throwable ignored) { }
        return "";
    }

    private boolean displaySupportsHz(Object pd, int targetHz) {
        try {
            Object modesObj = pdGetSupportedModes.invoke(pd);
            if (!(modesObj instanceof ArrayList<?>)) return true;
            for (Object item : (ArrayList<?>) modesObj) {
                if (item instanceof Display.Mode) {
                    int hz = Math.round(((Display.Mode) item).getRefreshRate());
                    if (Math.abs(hz - targetHz) <= 2) return true;
                }
            }
            return false;
        } catch (Throwable ignored) {
            return true;
        }
    }
}
