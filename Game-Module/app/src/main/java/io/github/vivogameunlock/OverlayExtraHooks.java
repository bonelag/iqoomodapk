package io.github.vivogameunlock;

import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.RadioButton;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Collections;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;

/**
 * Extra GameCube sidebar & performance hooks:
 * 1) Completely remove/hide embedded Game Center tab in EdgeDockView (and recompute app-list margin cleanly).
 * 2) Force-show / force-hide FPS counter in PhoneStatusPanelLayout.
 * 3) Unlock Monster+ mode in ModeShiftBar without requiring an OEM cooling clip.
 */
final class OverlayExtraHooks {
    private static final String DOCK_CLASS = "com.vivo.gameassistant.homegui.sideslide.dock.view.EdgeDockView";

    private final ClassLoader loader;
    private final RuntimeState state;
    private final DynamicTargets.GameCubeTargets targets;
    private final Set<View> dockViews = Collections.synchronizedSet(Collections.newSetFromMap(new WeakHashMap<>()));
    private final Map<View, RemovedButton> removedButtons = Collections.synchronizedMap(new WeakHashMap<>());
    private final Handler main = new Handler(Looper.getMainLooper());

    private static final class RemovedButton {
        final View button;
        final ViewGroup parent;
        final int index;
        final ViewGroup.LayoutParams lp;
        final int originalVisibility;

        RemovedButton(View button, ViewGroup parent, int index, ViewGroup.LayoutParams lp, int originalVisibility) {
            this.button = button;
            this.parent = parent;
            this.index = index;
            this.lp = lp;
            this.originalVisibility = originalVisibility;
        }
    }

    private OverlayExtraHooks(ClassLoader loader, RuntimeState state, DynamicTargets.GameCubeTargets targets) {
        this.loader = loader;
        this.state = state;
        this.targets = targets;
    }

    static void install(ClassLoader loader, RuntimeState state, DynamicTargets.GameCubeTargets targets) {
        if (targets == null) return;
        new OverlayExtraHooks(loader, state, targets).apply();
    }

    private String currentGame() {
        String cls = targets.core != null && targets.core.currentGameClass != null
                ? targets.core.currentGameClass : "com.vivo.gameassistant.o";
        String sing = targets.core != null && targets.core.currentGameSingleton != null
                ? targets.core.currentGameSingleton : "V";
        String get = targets.core != null && targets.core.currentGameMethod != null
                ? targets.core.currentGameMethod : "O0";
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

    private boolean monsterPlusEnabled() {
        String pkg = currentGame();
        if (pkg == null || pkg.isEmpty()) return false;
        Policy p = state.policy(pkg);
        return p.allows(pkg) && p.monsterPlus;
    }

    private void apply() {
        installHideGameCenter();
        installFpsCounter();
        installMonsterPlus();
        state.addChangeListener(() -> main.post(this::refreshAllDockViews));
    }

    private void installHideGameCenter() {
        try {
            Class<?> dockCls = XposedHelpers.findClass(DOCK_CLASS, loader);
            XposedBridge.hookAllConstructors(dockCls, new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    if (p.thisObject instanceof View) {
                        View v = (View) p.thisObject;
                        dockViews.add(v);
                        applyGameCenterVisibility(v);
                    }
                }
            });
            XposedHelpers.findAndHookMethod(dockCls, "onAttachedToWindow", new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    if (p.thisObject instanceof View) {
                        View v = (View) p.thisObject;
                        dockViews.add(v);
                        applyGameCenterVisibility(v);
                    }
                }
            });
            // Guard getGameCenterIsChecked() when hidden so dock never thinks Game Center is active
            try {
                XposedHelpers.findAndHookMethod(dockCls, "getGameCenterIsChecked", new XC_MethodHook() {
                    @Override protected void beforeHookedMethod(MethodHookParam p) {
                        if (state.hideGameCenter()) p.setResult(Boolean.FALSE);
                    }
                });
            } catch (Throwable ignored) { }

            // Prevent dock expand (b(int)) from redirecting into Game Center when hidden.
            try {
                Method expandDock = XposedHelpers.findMethodExactIfExists(dockCls, "b", int.class);
                if (expandDock != null) {
                    XposedBridge.hookMethod(expandDock, new XC_MethodHook() {
                        @Override protected void beforeHookedMethod(MethodHookParam p) {
                            if (!state.hideGameCenter()) return;
                            if (p.args[0] instanceof Integer && ((Integer) p.args[0]) == 2) {
                                p.args[0] = 0;
                            }
                            try {
                                Class<?> stateEnumCls = XposedHelpers.findClass(DOCK_CLASS + "$DockClickState", loader);
                                Object gcState = null, swState = null;
                                Object[] constants = stateEnumCls.getEnumConstants();
                                if (constants != null) {
                                    for (Object c : constants) {
                                        if (c instanceof Enum<?>) {
                                            String n = ((Enum<?>) c).name();
                                            if ("STATE_GAME_CENTER".equals(n)) gcState = c;
                                            else if ("STATE_SWITCH_VIEW".equals(n)) swState = c;
                                        }
                                    }
                                }
                                if (gcState != null && swState != null) {
                                    for (Field f : dockCls.getDeclaredFields()) {
                                        if (f.getType() == stateEnumCls) {
                                            f.setAccessible(true);
                                            if (f.get(p.thisObject) == gcState) {
                                                f.set(p.thisObject, swState);
                                            }
                                            break;
                                        }
                                    }
                                }
                            } catch (Throwable ignored) { }
                        }
                    });
                }
            } catch (Throwable ignored) { }

            GameUnlock.log("OVERLAY_GC_HIDE_READY");
        } catch (Throwable t) {
            GameUnlock.log("OVERLAY_GC_HIDE_MISS " + t.getClass().getSimpleName());
        }
    }

    private void refreshAllDockViews() {
        View[] snapshot;
        synchronized (dockViews) {
            snapshot = dockViews.toArray(new View[0]);
        }
        for (View v : snapshot) {
            if (v != null && v.isAttachedToWindow()) {
                applyGameCenterVisibility(v);
            }
        }
    }

    private void applyGameCenterVisibility(View dockView) {
        try {
            boolean hide = state.hideGameCenter();
            if (hide) {
                View btn = findGameCenterButton(dockView);
                if (btn == null) return;
                if (btn instanceof RadioButton) {
                    ((RadioButton) btn).setChecked(false);
                }
                int origVis = btn.getVisibility();
                btn.setVisibility(View.GONE);
                btn.setClickable(false);
                if (btn.getParent() instanceof ViewGroup) {
                    ViewGroup parent = (ViewGroup) btn.getParent();
                    int idx = parent.indexOfChild(btn);
                    if (idx >= 0) {
                        if (!removedButtons.containsKey(dockView)) {
                            removedButtons.put(dockView, new RemovedButton(btn, parent, idx, btn.getLayoutParams(), origVis));
                        }
                        parent.removeView(btn);
                    }
                }
                relayoutDockAppsList(dockView);
            } else {
                // Only restore if WE previously removed it — never force-show on ROMs where stock GameCube hides it!
                RemovedButton saved = removedButtons.remove(dockView);
                if (saved != null) {
                    if (saved.button.getParent() == null && saved.parent != null) {
                        int safeIdx = Math.min(saved.index, saved.parent.getChildCount());
                        saved.parent.addView(saved.button, safeIdx, saved.lp);
                    }
                    saved.button.setClickable(true);
                    saved.button.setVisibility(saved.originalVisibility);
                    relayoutDockAppsList(dockView);
                }
            }
        } catch (Throwable ignored) { }
    }

    private void relayoutDockAppsList(final View dockView) {
        dockView.post(() -> {
            try {
                int hotseatId = dockView.getResources().getIdentifier("hotseat_container", "id", "com.vivo.gamecube");
                if (hotseatId == 0) return;
                View hotseat = dockView.findViewById(hotseatId);
                if (hotseat == null || !(hotseat.getLayoutParams() instanceof ViewGroup.MarginLayoutParams)) return;
                // Call BaseEdgeDockView.m() (public int computeAppListMarginTop) if available
                Method computeMargin = findNoArgIntMethod(dockView.getClass(), "m");
                if (computeMargin != null) {
                    Object res = computeMargin.invoke(dockView);
                    if (res instanceof Integer) {
                        int top = (Integer) res;
                        if (top >= 0) {
                            ViewGroup.MarginLayoutParams lp = (ViewGroup.MarginLayoutParams) hotseat.getLayoutParams();
                            if (lp.topMargin != top) {
                                lp.topMargin = top;
                                hotseat.setLayoutParams(lp);
                            }
                        }
                    }
                }
                dockView.requestLayout();
            } catch (Throwable ignored) { }
        });
    }

    private static Method findNoArgIntMethod(Class<?> cls, String name) {
        Class<?> c = cls;
        while (c != null && c != Object.class) {
            try {
                Method m = c.getDeclaredMethod(name);
                if (m.getReturnType() == int.class) {
                    m.setAccessible(true);
                    return m;
                }
            } catch (NoSuchMethodException ignored) { }
            c = c.getSuperclass();
        }
        return null;
    }

    private View findGameCenterButton(View dockView) {
        RemovedButton saved = removedButtons.get(dockView);
        if (saved != null) return saved.button;
        if (targets.gameCenter != null && targets.gameCenter.tipButtonField != null) {
            try {
                Class<?> owner = targets.gameCenter.tipButtonOwner != null
                        ? XposedHelpers.findClass(targets.gameCenter.tipButtonOwner, loader)
                        : dockView.getClass();
                Field f = XposedHelpers.findFieldIfExists(owner, targets.gameCenter.tipButtonField);
                if (f != null) {
                    f.setAccessible(true);
                    Object obj = f.get(dockView);
                    if (obj instanceof View) return (View) obj;
                }
            } catch (Throwable ignored) { }
        }
        try {
            int id = dockView.getResources().getIdentifier("cl_service_area", "id", "com.vivo.gamecube");
            if (id != 0) return dockView.findViewById(id);
        } catch (Throwable ignored) { }
        return null;
    }

    private void installFpsCounter() {
        if (targets.fps == null || targets.fps.fpsGates.isEmpty()) return;
        int count = 0;
        for (DynamicTargets.MethodTarget gate : targets.fps.fpsGates) {
            try {
                Class<?> cls = XposedHelpers.findClass(gate.className, loader);
                Method m = XposedHelpers.findMethodExact(cls, gate.methodName);
                XposedBridge.hookMethod(m, new XC_MethodHook() {
                    @Override protected void afterHookedMethod(MethodHookParam p) {
                        int mode = state.fpsCounterMode();
                        if (mode == 1) p.setResult(Boolean.TRUE);
                        else if (mode == 2) p.setResult(Boolean.FALSE);
                    }
                });
                count++;
            } catch (Throwable t) {
                GameUnlock.log("OVERLAY_FPS_MISS " + gate + ": " + t.getClass().getSimpleName());
            }
        }
        GameUnlock.log("OVERLAY_FPS_READY gates=" + count);
    }

    private void installMonsterPlus() {
        if (targets.monsterPlus == null) return;
        int count = 0;
        DynamicTargets.MethodTarget clip = targets.monsterPlus.backClipGate;
        if (clip != null) {
            try {
                Class<?> cls = XposedHelpers.findClass(clip.className, loader);
                Method m = XposedHelpers.findMethodExact(cls, clip.methodName);
                XposedBridge.hookMethod(m, new XC_MethodHook() {
                    @Override protected void afterHookedMethod(MethodHookParam p) {
                        if (Boolean.TRUE.equals(p.getResult())) return;
                        if (monsterPlusEnabled()) p.setResult(Boolean.TRUE);
                    }
                });
                count++;
            } catch (Throwable t) {
                GameUnlock.log("MONSTER_PLUS_CLIP_MISS " + clip + ": " + t.getClass().getSimpleName());
            }
        }
        for (DynamicTargets.MethodTarget gate : targets.monsterPlus.supportGates) {
            try {
                Class<?> cls = XposedHelpers.findClass(gate.className, loader);
                Method m = XposedHelpers.findMethodExact(cls, gate.methodName);
                XposedBridge.hookMethod(m, new XC_MethodHook() {
                    @Override protected void afterHookedMethod(MethodHookParam p) {
                        if (Boolean.TRUE.equals(p.getResult())) return;
                        if (monsterPlusEnabled()) p.setResult(Boolean.TRUE);
                    }
                });
                count++;
            } catch (Throwable t) {
                GameUnlock.log("MONSTER_PLUS_SUPPORT_MISS " + gate + ": " + t.getClass().getSimpleName());
            }
        }
        GameUnlock.log("MONSTER_PLUS_READY hooks=" + count);
    }
}
