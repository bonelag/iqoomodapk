package io.github.vivogameunlock;

import android.annotation.TargetApi;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.RuntimeShader;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.os.SystemClock;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.animation.OvershootInterpolator;
import android.view.animation.PathInterpolator;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.SeekBar;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;

/**
 * High-performance (120 FPS) Apple iOS 26 / Kyant0-architecture interactive Liquid Glass controls for GameCube:
 * - EdgeDockView tab switcher: unclipped crystal-clear optically refracting Liquid Glass droplet gliding vertically
 *   with damped spring physics & elastic icon bounce (NO foreground shader overlay -> never obscures or blackens tabs).
 * - ModeShiftBar (Eco / Balanced / Monster+): crystal stained-glass horizontal spring-gliding & draggable droplet
 *   with smooth emerald/cyan/amber morphing, 3-tap RGB edge dispersion, velocity stretch & Fresnel rim.
 * - Feature toggle tiles (EdgeFunctionsAdapter / SwitchImageView: Super Resolution, Super Frame Rate, etc.):
 *   0-texture-fetch analytical Liquid Glass tiles with user-configurable transparency (also supported in Backdrop mode).
 * - OriginUI Seekbars (Refresh Rate / FPS, Touch Sampling / Sensitivity, etc.): hooks com.originui.widget.vgearseekbar.o
 *   and VBaseSeekbar to disable Vivo's broken vibrancy punch-hole material (eliminates ALL solid black slider circles)
 *   and style every thumb as clean translucent crystal glass.
 * - Brightness slider & tab transitions: lightweight pure-Canvas glass bead & Apple ease-out entrance transitions.
 */
final class LiquidGlassControlsHooks {
    private static final String BASE_MODE_SHIFT_CLASS =
            "com.vivo.gameassistant.gametheme.modeshift.BaseModeShiftBar";
    private static final String MODE_SHIFT_CLASS =
            "com.vivo.gameassistant.homegui.sideslide.panels.performance.modeshift.ModeShiftBar";
    private static final String BASE_FUNC_ADAPTER_CLASS =
            "com.vivo.gameassistant.gametheme.BaseEdgeFunctionsAdapter";
    private static final String FUNC_ADAPTER_CLASS =
            "com.vivo.gameassistant.homegui.sideslide.controlcenter.switches.view.EdgeFunctionsAdapter";
    private static final String SWITCH_IMAGE_CLASS =
            "com.vivo.gameassistant.homegui.sideslide.controlcenter.switches.view.SwitchImageView";
    private static final String DOCK_APP_ITEM_CLASS =
            "com.vivo.gameassistant.homegui.sideslide.dock.view.DockAppItemView";
    private static final String BRIGHTNESS_VIEW_CLASS =
            "com.vivo.gameassistant.homegui.sideslide.panels.performance.brightness.BrightnessView";
    private static final String NET_SWITCH_VIEW_CLASS =
            "com.vivo.gameassistant.homegui.sideslide.panels.performance.network.networkswitch.NetSwitchView";
    private static final String CUSTOM_RADIO_GROUP_CLASS =
            "com.vivo.gameassistant.view.CustomRadioGroup";
    private static final String VBASE_SEEKBAR_CLASS =
            "com.originui.widget.vgearseekbar.VBaseSeekbar";
    private static final String VSEEKBAR_EFFECT_CLASS =
            "com.originui.widget.vgearseekbar.o";
    private static final String VSEEKBAR_COMPAT_BASE_CLASS =
            "com.originui.widget.vgearseekbar.n";

    private static final int LIQUID_THUMB_RING = 0xEEFFFFFF;
    private static final int LIQUID_THUMB_CORE = 0x36FFFFFF;
    private static final int BACKDROP_THUMB_CORE = 0x44FFFFFF;

    private static final PathInterpolator APPLE_EASE_OUT = new PathInterpolator(0.22f, 1.0f, 0.36f, 1.0f);
    private static final OvershootInterpolator APPLE_SPRING_UP = new OvershootInterpolator(2.2f);

    private final ClassLoader loader;
    private volatile boolean active;               // Mode 1 (Liquid Glass interactive controls)
    private volatile boolean customSurfaceActive;  // Mode 1 or Mode 2 (disables OriginUI black vibrancy circle)
    private volatile int buttonOpacity = SidebarAppearanceHooks.AppearanceConfig.DEFAULT_BUTTON_OPACITY;
    private volatile SidebarAppearanceHooks.BackdropSource backdropSource;

    private final Map<View, DockTabLiquidController> dockControllers = Collections.synchronizedMap(new WeakHashMap<>());
    private final Map<View, ModeShiftLiquidController> modeControllers = Collections.synchronizedMap(new WeakHashMap<>());
    private final Map<View, LiquidGlassButtonDrawable> tileDrawables = Collections.synchronizedMap(new WeakHashMap<>());
    private final Map<View, Drawable> savedTileBackgrounds = Collections.synchronizedMap(new WeakHashMap<>());
    private final Map<View, TouchPressState> pressStates = Collections.synchronizedMap(new WeakHashMap<>());
    private final Map<View, BrightnessLiquidController> brightnessControllers = Collections.synchronizedMap(new WeakHashMap<>());

    private Class<?> seekbarEffectClass;
    private Field adapterOnDrawableField;

    LiquidGlassControlsHooks(ClassLoader loader) {
        this.loader = loader;
    }

    void installHooks() {
        hookModeShiftBar();
        hookFeatureButtons();
        hookSliders();
        GameUnlock.log("LIQUID_CONTROLS_READY");
    }

    void setState(boolean liquidMode, boolean customSurface, int btnOpacity) {
        this.active = liquidMode;
        this.customSurfaceActive = customSurface;
        this.buttonOpacity = Math.max(0, Math.min(100, btnOpacity));
        refreshTileOpacities();
    }

    void applyToRoot(View root, boolean liquidMode, boolean customSurface, int btnOpacity,
                     SidebarAppearanceHooks.BackdropSource backdrop) {
        this.active = liquidMode;
        this.customSurfaceActive = customSurface;
        this.buttonOpacity = Math.max(0, Math.min(100, btnOpacity));
        this.backdropSource = liquidMode ? backdrop : null;
        if (root == null) return;
        if (liquidMode) {
            decorateTree(root, 0);
            refreshTileOpacities();
        } else {
            restoreTree(root, 0);
            if (customSurface || buttonOpacity < 100) {
                decorateNonLiquidTree(root, 0);
            }
        }
    }

    /** Only invalidates the 2 active optical pills (Dock & ModeShiftBar) — NEVER the 12+ feature tiles! */
    void invalidateLiveRefractors() {
        if (!active) return;
        synchronized (dockControllers) {
            for (DockTabLiquidController c : dockControllers.values()) {
                if (c != null) c.invalidate();
            }
        }
        synchronized (modeControllers) {
            for (ModeShiftLiquidController c : modeControllers.values()) {
                if (c != null) c.invalidate();
            }
        }
    }

    private void refreshTileOpacities() {
        int op = this.buttonOpacity;
        synchronized (tileDrawables) {
            for (LiquidGlassButtonDrawable d : tileDrawables.values()) {
                if (d != null) d.setButtonOpacity(op);
            }
        }
        synchronized (dockControllers) {
            for (DockTabLiquidController c : dockControllers.values()) {
                if (c != null) c.invalidate();
            }
        }
        synchronized (modeControllers) {
            for (ModeShiftLiquidController c : modeControllers.values()) {
                if (c != null) c.invalidate();
            }
        }
    }

    private void notifyBackdropInteraction() {
        SidebarAppearanceHooks.BackdropSource src = this.backdropSource;
        if (src != null) src.notifyInteraction();
    }

    void onSubtreeAdded(View child) {
        if (child == null) return;
        if (active) {
            decorateTree(child, 0);
            if (child.getParent() instanceof ViewGroup) {
                ViewGroup parent = (ViewGroup) child.getParent();
                int id = parent.getId();
                if (id != View.NO_ID) {
                    try {
                        String name = parent.getResources().getResourceEntryName(id);
                        if ("edv_edge_window_panel".equals(name) || "game_cube_window_container".equals(name)) {
                            animatePageEntrance(child);
                        }
                    } catch (Throwable ignored) { }
                }
            }
        } else if (customSurfaceActive || buttonOpacity < 100) {
            decorateNonLiquidTree(child, 0);
        }
    }

    // ---- Xposed hooks on interactive GameCube controls ----

    private void hookModeShiftBar() {
        try {
            Class<?> baseCls = XposedHelpers.findClass(BASE_MODE_SHIFT_CLASS, loader);
            XposedHelpers.findAndHookMethod(baseCls, "d", int.class, new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    if (!(p.thisObject instanceof View)) return;
                    View v = (View) p.thisObject;
                    if (active) {
                        ModeShiftLiquidController ctrl = ensureModeController(v);
                        if (ctrl != null) ctrl.enforceLiquidStyle();
                    } else if (buttonOpacity < 100) {
                        applyBackdropModeBarOpacity(v);
                    }
                }
            });
            XposedHelpers.findAndHookMethod(baseCls, "b", int.class, new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    if (!(p.thisObject instanceof View)) return;
                    View v = (View) p.thisObject;
                    if (active) {
                        ModeShiftLiquidController ctrl = ensureModeController(v);
                        if (ctrl != null) ctrl.enforceLiquidStyle();
                    } else if (buttonOpacity < 100) {
                        applyBackdropModeBarOpacity(v);
                    }
                }
            });
        } catch (Throwable ignored) { }

        try {
            Class<?> modeCls = XposedHelpers.findClass(MODE_SHIFT_CLASS, loader);
            XposedBridge.hookAllConstructors(modeCls, new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    if (active && p.thisObject instanceof View) {
                        View v = (View) p.thisObject;
                        v.post(() -> {
                            if (active) ensureModeController(v);
                        });
                    }
                }
            });
            XposedHelpers.findAndHookMethod(ViewGroup.class, "dispatchTouchEvent", MotionEvent.class, new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam p) {
                    if (!active || !(p.thisObject instanceof View)) return;
                    View v = (View) p.thisObject;
                    String clsName = v.getClass().getName();
                    if (MODE_SHIFT_CLASS.equals(clsName)) {
                        ModeShiftLiquidController ctrl = ensureModeController(v);
                        if (ctrl != null && ctrl.onDispatchTouch((MotionEvent) p.args[0])) {
                            p.setResult(true);
                        }
                    } else if (BRIGHTNESS_VIEW_CLASS.equals(clsName)) {
                        BrightnessLiquidController ctrl = ensureBrightnessController(v);
                        if (ctrl != null) ctrl.onHostTouch((MotionEvent) p.args[0]);
                    } else if (DOCK_APP_ITEM_CLASS.equals(clsName)) {
                        handleSpringTouch(v, (MotionEvent) p.args[0], 0.88f);
                    }
                }
            });
        } catch (Throwable ignored) { }
    }

    private void hookFeatureButtons() {
        try {
            Class<?> baseAdapterCls = XposedHelpers.findClass(BASE_FUNC_ADAPTER_CLASS, loader);
            List<Field> drawableFields = new ArrayList<>();
            for (Field f : baseAdapterCls.getDeclaredFields()) {
                if (Drawable.class.isAssignableFrom(f.getType())) {
                    f.setAccessible(true);
                    drawableFields.add(f);
                }
            }
            if (!drawableFields.isEmpty()) {
                adapterOnDrawableField = drawableFields.get(0);
            }
        } catch (Throwable ignored) { }

        try {
            Class<?> adapterCls = XposedHelpers.findClass(FUNC_ADAPTER_CLASS, loader);
            for (Method m : adapterCls.getDeclaredMethods()) {
                Class<?>[] pt = m.getParameterTypes();
                if (pt.length == 2 && pt[0].getName().contains("BaseViewHolder") && m.getReturnType() == void.class) {
                    XposedBridge.hookMethod(m, new XC_MethodHook() {
                        @Override protected void afterHookedMethod(MethodHookParam p) {
                            if (!active && buttonOpacity >= 100) return;
                            try {
                                Object vh = p.args[0];
                                Object item = p.args[1];
                                if (vh == null) return;
                                Field itemViewField = XposedHelpers.findFieldIfExists(vh.getClass(), "itemView");
                                if (itemViewField == null) return;
                                View itemView = (View) itemViewField.get(vh);
                                if (itemView == null) return;
                                int iconId = itemView.getResources().getIdentifier("iv_edge_func_icon", "id", "com.vivo.gamecube");
                                View iconView = iconId != 0 ? itemView.findViewById(iconId) : null;
                                if (iconView == null) return;
                                if (active) {
                                    boolean isOn = resolveItemActiveState(p.thisObject, item, iconView);
                                    applyLiquidTile(iconView, isOn);
                                } else {
                                    applyBackdropTileOpacity(iconView);
                                }
                            } catch (Throwable ignored) { }
                        }
                    });
                }
            }
        } catch (Throwable ignored) { }

        try {
            Class<?> switchImgCls = XposedHelpers.findClass(SWITCH_IMAGE_CLASS, loader);
            XposedHelpers.findAndHookMethod(switchImgCls, "onTouchEvent", MotionEvent.class, new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam p) {
                    if (active && p.thisObject instanceof View) {
                        handleTileTouch((View) p.thisObject, (MotionEvent) p.args[0]);
                    }
                }
            });
        } catch (Throwable ignored) { }

        // Keep performance panel Wi-Fi / Mobile network buttons synchronized with buttonOpacity after state toggles.
        try {
            Class<?> netCls = XposedHelpers.findClass(NET_SWITCH_VIEW_CLASS, loader);
            XC_MethodHook netHook = new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    if ((active || buttonOpacity < 100) && p.thisObject instanceof View) {
                        applyNetButtonsOpacity((View) p.thisObject);
                    }
                }
            };
            XposedHelpers.findAndHookMethod(netCls, "d0", boolean.class, boolean.class, netHook);
            XposedHelpers.findAndHookMethod(netCls, "e0", boolean.class, boolean.class, netHook);
        } catch (Throwable ignored) { }
    }

    /**
     * Hooks OriginUI's VSeekbarColorEffect (`com.originui.widget.vgearseekbar.o`), `VBaseSeekbar`,
     * and `VSeekbarBaseCompat` (`n`) across EVERY slider in GameCube (Refresh Rate / FPS, Touch Sampling / Sensitivity,
     * GPU control, Barrage settings, etc.) to kill Vivo's black vibrancy punch-hole circle permanently!
     */
    private void hookSliders() {
        try {
            seekbarEffectClass = XposedHelpers.findClass(VSEEKBAR_EFFECT_CLASS, loader);
            // 1. n1() gates both canvas.clipPath(DIFFERENCE) and canvas.drawCircle(..., H2) — returning false stops the black circle!
            XposedHelpers.findAndHookMethod(seekbarEffectClass, "n1", new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam p) {
                    if (active || customSurfaceActive) {
                        p.setResult(false);
                    }
                }
            });
            // 2. j1() calls View.setMaterial(0, 3) & setVibrancyEffect(0, 1) — skip and clear material when custom glass/backdrop is active.
            XposedHelpers.findAndHookMethod(seekbarEffectClass, "j1", new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam p) {
                    if (active || customSurfaceActive) {
                        clearOriginUiMaterial(p.thisObject);
                        p.setResult(null);
                    }
                }
            });
            // 3. o1() calls Paint.setVibrancyEffect(true) on H2 — skip so the thumb never turns black.
            XposedHelpers.findAndHookMethod(seekbarEffectClass, "o1", new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam p) {
                    if (active || customSurfaceActive) {
                        p.setResult(null);
                    }
                }
            });
            // 4. Prevent stock code from re-enabling dark thumb vibrancy material.
            XposedHelpers.findAndHookMethod(seekbarEffectClass, "setShowThumbMaterial", boolean.class, new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam p) {
                    if (active || customSurfaceActive) {
                        p.args[0] = false;
                        clearOriginUiMaterial(p.thisObject);
                    }
                }
            });
            // 5. Neutralize newly constructed seekbars immediately.
            XposedBridge.hookAllConstructors(seekbarEffectClass, new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    if ((active || customSurfaceActive) && p.thisObject instanceof View) {
                        neutralizeSeekbarEffect((View) p.thisObject);
                    }
                }
            });
        } catch (Throwable ignored) { }

        // 6. Hook VBaseSeekbar.F0(outer, ring, inner) so stock GameCube never paints a solid #FF000000 inner thumb!
        try {
            Class<?> baseSeekCls = XposedHelpers.findClass(VBASE_SEEKBAR_CLASS, loader);
            XposedHelpers.findAndHookMethod(baseSeekCls, "F0", int.class, int.class, int.class, new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam p) {
                    if (active) {
                        p.args[0] = LIQUID_THUMB_RING;
                        p.args[1] = LIQUID_THUMB_RING;
                        p.args[2] = LIQUID_THUMB_CORE;
                    } else if (customSurfaceActive && isNearBlack((Integer) p.args[2])) {
                        p.args[2] = BACKDROP_THUMB_CORE;
                    }
                }
            });
        } catch (Throwable ignored) { }

        // 7. Belt-and-suspenders hook on VSeekbarBaseCompat.A(int, int) (`n.java`) for all Compat wrappers.
        try {
            Class<?> compatBaseCls = XposedHelpers.findClass(VSEEKBAR_COMPAT_BASE_CLASS, loader);
            XposedHelpers.findAndHookMethod(compatBaseCls, "A", int.class, int.class, new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam p) {
                    if (active) {
                        p.args[0] = LIQUID_THUMB_RING;
                        p.args[1] = LIQUID_THUMB_CORE;
                    } else if (customSurfaceActive && isNearBlack((Integer) p.args[1])) {
                        p.args[1] = BACKDROP_THUMB_CORE;
                    }
                }
            });
        } catch (Throwable ignored) { }
    }

    private static boolean isNearBlack(int argb) {
        if (Color.alpha(argb) < 32) return false;
        int r = Color.red(argb);
        int g = Color.green(argb);
        int b = Color.blue(argb);
        return r < 36 && g < 36 && b < 36;
    }

    private void clearOriginUiMaterial(Object seekbarObj) {
        if (seekbarObj == null) return;
        try { XposedHelpers.setBooleanField(seekbarObj, "L2", false); } catch (Throwable ignored) { }
        try { XposedHelpers.setBooleanField(seekbarObj, "M2", false); } catch (Throwable ignored) { }
        invokeVoidQuiet(seekbarObj, "clearMaterial", new Class<?>[0]);
        invokeVoidQuiet(seekbarObj, "X0", new Class<?>[0]);
    }

    private void neutralizeSeekbarEffect(View seekbar) {
        clearOriginUiMaterial(seekbar);
        if (active) {
            invokeVoidQuiet(seekbar, "F0", new Class<?>[]{int.class, int.class, int.class},
                    LIQUID_THUMB_RING, LIQUID_THUMB_RING, LIQUID_THUMB_CORE);
        } else {
            try {
                int inner = XposedHelpers.getIntField(seekbar, "d0");
                int outer = XposedHelpers.getIntField(seekbar, "D");
                int ring = XposedHelpers.getIntField(seekbar, "E");
                if (isNearBlack(inner)) {
                    invokeVoidQuiet(seekbar, "F0", new Class<?>[]{int.class, int.class, int.class},
                            outer, ring, BACKDROP_THUMB_CORE);
                }
            } catch (Throwable ignored) { }
        }
        seekbar.invalidate();
    }

    private boolean resolveItemActiveState(Object adapter, Object item, View iconView) {
        if (item != null) {
            try {
                Method m = XposedHelpers.findMethodExactIfExists(item.getClass(), "m");
                if (m != null && m.getReturnType() == boolean.class) {
                    Object r = m.invoke(item);
                    if (r instanceof Boolean) return (Boolean) r;
                }
            } catch (Throwable ignored) { }
        }
        try {
            if (adapter != null && adapterOnDrawableField != null) {
                Drawable bg = iconView.getBackground();
                Drawable onBg = (Drawable) adapterOnDrawableField.get(adapter);
                if (bg != null && bg == onBg) return true;
            }
        } catch (Throwable ignored) { }
        return false;
    }

    // ---- Recursive View Tree Decorator & Clean Restorer ----

    private void decorateTree(View v, int depth) {
        if (v == null || depth > 18) return;
        String cls = v.getClass().getName();
        int id = v.getId();
        String entryName = null;
        if (id != View.NO_ID) {
            try { entryName = v.getResources().getResourceEntryName(id); } catch (Throwable ignored) { }
        }

        if ("main_radiogroup".equals(entryName) && v instanceof RadioGroup) {
            ensureDockController((RadioGroup) v);
        } else if (MODE_SHIFT_CLASS.equals(cls)) {
            ModeShiftLiquidController ctrl = ensureModeController(v);
            if (ctrl != null) ctrl.enforceLiquidStyle();
        } else if (BRIGHTNESS_VIEW_CLASS.equals(cls)) {
            ensureBrightnessController(v);
        } else if (seekbarEffectClass != null && seekbarEffectClass.isInstance(v)) {
            neutralizeSeekbarEffect(v);
        } else if (SWITCH_IMAGE_CLASS.equals(cls)) {
            LiquidGlassButtonDrawable existing = tileDrawables.get(v);
            if (existing == null) {
                applyLiquidTile(v, false);
            } else {
                existing.setButtonOpacity(buttonOpacity);
                if (v.getBackground() != existing) {
                    v.setBackground(existing);
                }
            }
        } else if ("game_cube_window_title_img".equals(entryName) || "bottom_edit_btn".equals(entryName)) {
            decorateBackButton(v);
        } else if (NET_SWITCH_VIEW_CLASS.equals(cls)) {
            applyNetButtonsOpacity(v);
        } else if (CUSTOM_RADIO_GROUP_CLASS.equals(cls)) {
            applyCustomRadioGroupOpacity(v);
        }

        if (v instanceof ViewGroup) {
            ViewGroup vg = (ViewGroup) v;
            int count = vg.getChildCount();
            for (int i = 0; i < count; i++) {
                decorateTree(vg.getChildAt(i), depth + 1);
            }
        }
    }

    /** Mode 2 / Backdrop helper: neutralizes black OriginUI slider thumbs & applies button/bar opacity. */
    private void decorateNonLiquidTree(View v, int depth) {
        if (v == null || depth > 18) return;
        String cls = v.getClass().getName();
        int id = v.getId();
        String entryName = null;
        if (id != View.NO_ID) {
            try { entryName = v.getResources().getResourceEntryName(id); } catch (Throwable ignored) { }
        }
        if (customSurfaceActive && seekbarEffectClass != null && seekbarEffectClass.isInstance(v)) {
            neutralizeSeekbarEffect(v);
        } else if (SWITCH_IMAGE_CLASS.equals(cls)
                || "bottom_edit_btn".equals(entryName)
                || "game_cube_window_title_img".equals(entryName)) {
            applyBackdropTileOpacity(v);
        } else if (MODE_SHIFT_CLASS.equals(cls)) {
            applyBackdropModeBarOpacity(v);
        } else if (NET_SWITCH_VIEW_CLASS.equals(cls)) {
            applyNetButtonsOpacity(v);
        } else if (CUSTOM_RADIO_GROUP_CLASS.equals(cls)) {
            applyCustomRadioGroupOpacity(v);
        }
        if (v instanceof ViewGroup) {
            ViewGroup vg = (ViewGroup) v;
            int count = vg.getChildCount();
            for (int i = 0; i < count; i++) {
                decorateNonLiquidTree(vg.getChildAt(i), depth + 1);
            }
        }
    }

    private void applyBackdropTileOpacity(View view) {
        if (view == null) return;
        Drawable bg = view.getBackground();
        if (bg == null || bg instanceof LiquidGlassButtonDrawable) return;
        try {
            Drawable mutated = bg.mutate();
            mutated.setAlpha(Math.max(0, Math.min(255, Math.round(255f * buttonOpacity / 100f))));
            view.invalidate();
        } catch (Throwable ignored) { }
    }

    private static void restoreBgAlpha(View view) {
        if (view == null) return;
        Drawable bg = view.getBackground();
        if (bg == null || bg instanceof LiquidGlassButtonDrawable) return;
        try {
            bg.mutate().setAlpha(255);
            view.invalidate();
        } catch (Throwable ignored) { }
    }

    private void applyBackdropModeBarOpacity(View modeBar) {
        if (modeBar == null) return;
        applyBackdropTileOpacity(findByName(modeBar, "cl_mode_shift_bar"));
        applyBackdropTileOpacity(findByName(modeBar, "tv_power_saving_on"));
        applyBackdropTileOpacity(findByName(modeBar, "tv_normal_on"));
        applyBackdropTileOpacity(findByName(modeBar, "tv_enhanced_on"));
    }

    private void applyNetButtonsOpacity(View netView) {
        if (netView == null) return;
        applyBackdropTileOpacity(findByName(netView, "wifi_switch_layout"));
        applyBackdropTileOpacity(findByName(netView, "mobile_switch_layout"));
        applyBackdropTileOpacity(findByName(netView, "network_opt"));
    }

    private void applyCustomRadioGroupOpacity(View rgView) {
        if (!(rgView instanceof ViewGroup)) return;
        applyBackdropTileOpacity(rgView);
        ViewGroup vg = (ViewGroup) rgView;
        for (int i = 0; i < vg.getChildCount(); i++) {
            View child = vg.getChildAt(i);
            if (child == null) continue;
            applyBackdropTileOpacity(child);
            if (child instanceof ViewGroup) {
                ViewGroup inner = (ViewGroup) child;
                for (int j = 0; j < inner.getChildCount(); j++) {
                    applyBackdropTileOpacity(inner.getChildAt(j));
                }
            }
        }
    }

    private void restoreTree(View v, int depth) {
        if (v == null || depth > 18) return;
        DockTabLiquidController dock = dockControllers.remove(v);
        if (dock != null) dock.release();

        ModeShiftLiquidController mode = modeControllers.remove(v);
        if (mode != null) mode.release();

        BrightnessLiquidController bright = brightnessControllers.remove(v);
        if (bright != null) bright.release();

        LiquidGlassButtonDrawable tile = tileDrawables.remove(v);
        if (tile != null) {
            Drawable orig = savedTileBackgrounds.remove(v);
            if (v.getBackground() == tile) {
                v.setBackground(orig);
            }
        } else if (buttonOpacity >= 100) {
            String cls = v.getClass().getName();
            if (SWITCH_IMAGE_CLASS.equals(cls)) {
                restoreBgAlpha(v);
            } else if (MODE_SHIFT_CLASS.equals(cls)) {
                restoreBgAlpha(findByName(v, "cl_mode_shift_bar"));
                restoreBgAlpha(findByName(v, "tv_power_saving_on"));
                restoreBgAlpha(findByName(v, "tv_normal_on"));
                restoreBgAlpha(findByName(v, "tv_enhanced_on"));
            } else if (NET_SWITCH_VIEW_CLASS.equals(cls)) {
                restoreBgAlpha(findByName(v, "wifi_switch_layout"));
                restoreBgAlpha(findByName(v, "mobile_switch_layout"));
                restoreBgAlpha(findByName(v, "network_opt"));
            } else if (CUSTOM_RADIO_GROUP_CLASS.equals(cls)) {
                restoreBgAlpha(v);
                if (v instanceof ViewGroup) {
                    ViewGroup vg = (ViewGroup) v;
                    for (int i = 0; i < vg.getChildCount(); i++) {
                        View c = vg.getChildAt(i);
                        restoreBgAlpha(c);
                        if (c instanceof ViewGroup) {
                            ViewGroup inner = (ViewGroup) c;
                            for (int j = 0; j < inner.getChildCount(); j++) restoreBgAlpha(inner.getChildAt(j));
                        }
                    }
                }
            } else {
                int id = v.getId();
                if (id != View.NO_ID) {
                    try {
                        String entry = v.getResources().getResourceEntryName(id);
                        if ("bottom_edit_btn".equals(entry) || "game_cube_window_title_img".equals(entry)) {
                            restoreBgAlpha(v);
                        }
                    } catch (Throwable ignored) { }
                }
            }
        }
        v.setScaleX(1f);
        v.setScaleY(1f);

        if (v instanceof ViewGroup) {
            ViewGroup vg = (ViewGroup) v;
            int count = vg.getChildCount();
            for (int i = 0; i < count; i++) {
                restoreTree(vg.getChildAt(i), depth + 1);
            }
        }
    }

    private DockTabLiquidController ensureDockController(RadioGroup rg) {
        DockTabLiquidController ctrl = dockControllers.get(rg);
        if (ctrl == null) {
            ctrl = new DockTabLiquidController(rg);
            dockControllers.put(rg, ctrl);
        }
        ctrl.syncChecked(false);
        return ctrl;
    }

    private ModeShiftLiquidController ensureModeController(View modeBar) {
        ModeShiftLiquidController ctrl = modeControllers.get(modeBar);
        if (ctrl == null) {
            ctrl = new ModeShiftLiquidController(modeBar);
            if (!ctrl.isValid()) return null;
            modeControllers.put(modeBar, ctrl);
        }
        return ctrl;
    }

    private BrightnessLiquidController ensureBrightnessController(View host) {
        BrightnessLiquidController ctrl = brightnessControllers.get(host);
        if (ctrl == null) {
            int sbId = host.getResources().getIdentifier("brightness_seekbar", "id", "com.vivo.gamecube");
            View sb = sbId != 0 ? host.findViewById(sbId) : null;
            if (!(sb instanceof SeekBar)) return null;
            ctrl = new BrightnessLiquidController((SeekBar) sb);
            brightnessControllers.put(host, ctrl);
        }
        return ctrl;
    }

    private void applyLiquidTile(View iconView, boolean isOn) {
        LiquidGlassButtonDrawable tile = tileDrawables.get(iconView);
        if (tile == null) {
            Drawable orig = iconView.getBackground();
            if (!(orig instanceof LiquidGlassButtonDrawable)) {
                savedTileBackgrounds.put(iconView, orig);
            }
            tile = new LiquidGlassButtonDrawable(iconView, 16f, buttonOpacity);
            tileDrawables.put(iconView, tile);
        }
        tile.setButtonOpacity(buttonOpacity);
        tile.setActive(isOn);
        if (iconView.getBackground() != tile) {
            iconView.setBackground(tile);
        }
    }

    private void decorateBackButton(View backBtn) {
        LiquidGlassButtonDrawable tile = tileDrawables.get(backBtn);
        if (tile == null) {
            Drawable orig = backBtn.getBackground();
            if (!(orig instanceof LiquidGlassButtonDrawable)) {
                savedTileBackgrounds.put(backBtn, orig);
            }
            tile = new LiquidGlassButtonDrawable(backBtn, 999f, buttonOpacity);
            tile.setActive(false);
            tileDrawables.put(backBtn, tile);
            backBtn.setBackground(tile);
        } else {
            tile.setButtonOpacity(buttonOpacity);
        }
    }

    private void handleTileTouch(View tileView, MotionEvent ev) {
        notifyBackdropInteraction();
        handleSpringTouch(tileView, ev, 0.87f);
        LiquidGlassButtonDrawable tile = tileDrawables.get(tileView);
        if (tile != null) {
            int act = ev.getActionMasked();
            if (act == MotionEvent.ACTION_DOWN || act == MotionEvent.ACTION_MOVE) {
                tile.setTouchGlow(ev.getX(), ev.getY(), true);
            } else if (act == MotionEvent.ACTION_UP || act == MotionEvent.ACTION_CANCEL) {
                tile.setTouchGlow(ev.getX(), ev.getY(), false);
            }
        }
    }

    private void handleSpringTouch(View v, MotionEvent ev, float pressedScale) {
        if (ev == null) return;
        TouchPressState st = pressStates.get(v);
        if (st == null) {
            st = new TouchPressState();
            pressStates.put(v, st);
        }
        int act = ev.getActionMasked();
        if (act == MotionEvent.ACTION_DOWN && !st.pressed) {
            st.pressed = true;
            notifyBackdropInteraction();
            v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            v.animate().cancel();
            v.animate()
                    .scaleX(pressedScale)
                    .scaleY(pressedScale)
                    .setDuration(110L)
                    .setInterpolator(APPLE_EASE_OUT)
                    .start();
        } else if ((act == MotionEvent.ACTION_UP || act == MotionEvent.ACTION_CANCEL) && st.pressed) {
            st.pressed = false;
            notifyBackdropInteraction();
            v.animate().cancel();
            v.animate()
                    .scaleX(1f)
                    .scaleY(1f)
                    .setDuration(260L)
                    .setInterpolator(APPLE_SPRING_UP)
                    .start();
        }
    }

    private void animatePageEntrance(View page) {
        notifyBackdropInteraction();
        float density = page.getResources().getDisplayMetrics().density;
        page.animate().cancel();
        page.setAlpha(0f);
        page.setScaleX(0.96f);
        page.setScaleY(0.96f);
        page.setTranslationY(8f * density);
        page.animate()
                .alpha(1f)
                .scaleX(1f)
                .scaleY(1f)
                .translationY(0f)
                .setDuration(220L)
                .setInterpolator(APPLE_EASE_OUT)
                .start();
    }

    private static final class TouchPressState {
        boolean pressed;
    }

    // ---- Damped Harmonic Spring Physics (Unconditionally Stable at 60/90/120/144Hz) ----

    private static final class Spring1D {
        float value;
        float target;
        float velocity;
        final float stiffness;
        final float dampingRatio;

        Spring1D(float initial, float stiffness, float dampingRatio) {
            this.value = initial;
            this.target = initial;
            this.stiffness = stiffness;
            this.dampingRatio = dampingRatio;
        }

        void snap(float v) {
            this.value = v;
            this.target = v;
            this.velocity = 0f;
        }

        boolean step(float dtSec) {
            float remaining = Math.min(dtSec, 0.05f);
            float c = 2f * dampingRatio * (float) Math.sqrt(stiffness);
            while (remaining > 0f) {
                float step = Math.min(remaining, 0.008f);
                float force = -stiffness * (value - target) - c * velocity;
                velocity += force * step;
                value += velocity * step;
                remaining -= step;
            }
            if (Math.abs(value - target) < 0.002f && Math.abs(velocity) < 0.01f) {
                value = target;
                velocity = 0f;
                return false;
            }
            return true;
        }

        boolean isMoving() {
            return Math.abs(value - target) >= 0.002f || Math.abs(velocity) >= 0.01f;
        }
    }

    // ---- Adreno-Safe Crystal-Clear Apple iOS 26 AGSL Shaders (Zero Reversed Smoothsteps!) ----

    /**
     * Zero-texture-fetch analytical crystal Liquid Glass shader for feature buttons & fallback pills:
     * - Strictly monotonic smoothstep(edge0 < edge1) & guarded pow() for 100% Adreno/Vulkan safety.
     * - Transparent glass interior directly honoring uTint.a (0..1) + razor-sharp 1.05dp 45° Fresnel rim.
     */
    private static final String LIQUID_PILL_AGSL = ""
            + "uniform float2 uSize;\n"
            + "uniform float uRadius;\n"
            + "uniform float uDensity;\n"
            + "uniform float4 uTint;\n"
            + "uniform float uLensBoost;\n"
            + "uniform float uRimStrength;\n"
            + "uniform float2 uTouch;\n"
            + "uniform float uTouchAlpha;\n"
            + "float sdRoundedRect(float2 p, float2 b, float r) {\n"
            + "    float2 q = abs(p) - (b - float2(r));\n"
            + "    return length(max(q, float2(0.0))) - r + min(max(q.x, q.y), 0.0);\n"
            + "}\n"
            + "float2 gradSdRoundedRect(float2 p, float2 b, float r) {\n"
            + "    float2 q = abs(p) - (b - float2(r));\n"
            + "    if (q.x >= 0.0 || q.y >= 0.0) {\n"
            + "        float2 mq = max(q, float2(0.0));\n"
            + "        float mLen = length(mq);\n"
            + "        float2 dir = mLen > 1e-4 ? (mq / mLen) : float2(0.7071, 0.7071);\n"
            + "        return sign(p) * dir;\n"
            + "    } else {\n"
            + "        float gx = step(q.y, q.x);\n"
            + "        return sign(p) * float2(gx, 1.0 - gx);\n"
            + "    }\n"
            + "}\n"
            + "half4 main(float2 coord) {\n"
            + "    float2 halfSize = max(uSize * 0.5, float2(1.0));\n"
            + "    float r = clamp(uRadius, 0.0, min(halfSize.x, halfSize.y));\n"
            + "    float2 c = coord - halfSize;\n"
            + "    float sd = sdRoundedRect(c, halfSize, r);\n"
            + "    float inside = 1.0 - smoothstep(-0.75, 0.75, sd);\n"
            + "    if (inside <= 0.001) return half4(0.0);\n"
            + "    float edgeDist = max(-sd, 0.0);\n"
            + "    float2 uv = coord / max(uSize, float2(1.0));\n"
            + "    float gradR = min(r * 1.4, min(halfSize.x, halfSize.y));\n"
            + "    float2 grad = gradSdRoundedRect(c, halfSize, gradR);\n"
            + "    float2 lightDir = float2(0.7071, 0.7071);\n"
            + "    float d = dot(grad, lightDir);\n"
            + "    float dirLit = abs(d);\n"
            + "    float dirPow = dirLit > 1e-4 ? pow(dirLit, 1.35) : 0.0;\n"
            + "    float topLeft = max(-d, 0.0);\n"
            + "    float botRight = max(d, 0.0);\n"
            + "    float rimHair = exp(-edgeDist / max(1.05 * uDensity, 1.25));\n"
            + "    float innerBevel = exp(-edgeDist / max(3.0 * uDensity, 3.4));\n"
            + "    float dome = (1.0 - smoothstep(0.0, 0.26, uv.y)) * (0.045 + 0.045 * uLensBoost) * uRimStrength;\n"
            + "    float rimSpec = (0.10 + 0.78 * dirPow + 0.14 * topLeft) * rimHair * uRimStrength;\n"
            + "    float caustic = (0.065 * topLeft + 0.045 * botRight) * innerBevel * uRimStrength;\n"
            + "    float prismBand = smoothstep(0.0, 1.6 * uDensity, edgeDist) * (1.0 - smoothstep(1.6 * uDensity, 4.8 * uDensity, edgeDist));\n"
            + "    float3 prism = (float3(0.20, 0.08, 0.30) * topLeft + float3(0.06, 0.24, 0.28) * botRight) * prismBand * (0.22 + 0.55 * uLensBoost) * uRimStrength;\n"
            + "    float touchDist = length(coord - uTouch) / max(max(uSize.x, uSize.y) * 0.65, 1.0);\n"
            + "    float touchGlow = (1.0 - smoothstep(0.0, 1.0, touchDist)) * uTouchAlpha * 0.34;\n"
            + "    float3 lightRgb = max(float3(rimSpec + caustic + dome + touchGlow) + prism, float3(0.0));\n"
            + "    float baseA = clamp(uTint.a, 0.0, 1.0);\n"
            + "    float lightA = clamp(max(lightRgb.r, max(lightRgb.g, lightRgb.b)), 0.0, 1.0);\n"
            + "    float outA = clamp(baseA + lightA * (1.0 - baseA), 0.0, 1.0);\n"
            + "    float3 outPremul = clamp(uTint.rgb * baseA * (1.0 - lightA * 0.22) + lightRgb, float3(0.0), float3(outA));\n"
            + "    return half4(half3(outPremul * inside), half(outA * inside));\n"
            + "}\n";

    /**
     * Fast 3-tap RGB optical-refraction Liquid Glass droplet shader for the 2 active pills (Dock tab & ModeShiftBar):
     * - Samples real live GPU backdrop behind the pill with curved optical edge refraction, 3-band RGB chromatic
     *   dispersion, slight droplet magnification, vibrancy boost & razor-sharp 45° Apple Fresnel rim.
     * - Strictly monotonic smoothstep(edge0 < edge1) for 100% Adreno stability at 120Hz.
     */
    private static final String LIQUID_REFRACT_PILL_AGSL = ""
            + "uniform shader uBackdrop;\n"
            + "uniform float2 uSize;\n"
            + "uniform float uRadius;\n"
            + "uniform float uDensity;\n"
            + "uniform float4 uTint;\n"
            + "uniform float uLensBoost;\n"
            + "uniform float uBodyAlpha;\n"
            + "uniform float uRimStrength;\n"
            + "uniform float2 uTouch;\n"
            + "uniform float uTouchAlpha;\n"
            + "float sdRoundedRect(float2 p, float2 b, float r) {\n"
            + "    float2 q = abs(p) - (b - float2(r));\n"
            + "    return length(max(q, float2(0.0))) - r + min(max(q.x, q.y), 0.0);\n"
            + "}\n"
            + "float2 gradSdRoundedRect(float2 p, float2 b, float r) {\n"
            + "    float2 q = abs(p) - (b - float2(r));\n"
            + "    if (q.x >= 0.0 || q.y >= 0.0) {\n"
            + "        float2 mq = max(q, float2(0.0));\n"
            + "        float mLen = length(mq);\n"
            + "        float2 dir = mLen > 1e-4 ? (mq / mLen) : float2(0.7071, 0.7071);\n"
            + "        return sign(p) * dir;\n"
            + "    } else {\n"
            + "        float gx = step(q.y, q.x);\n"
            + "        return sign(p) * float2(gx, 1.0 - gx);\n"
            + "    }\n"
            + "}\n"
            + "float circleMap(float x) {\n"
            + "    float cx = clamp(x, 0.0, 0.999);\n"
            + "    return 1.0 - sqrt(max(1.0 - cx * cx, 1e-4));\n"
            + "}\n"
            + "half4 main(float2 coord) {\n"
            + "    float2 halfSize = max(uSize * 0.5, float2(1.0));\n"
            + "    float r = clamp(uRadius, 0.0, min(halfSize.x, halfSize.y));\n"
            + "    float2 c = coord - halfSize;\n"
            + "    float sd = sdRoundedRect(c, halfSize, r);\n"
            + "    float inside = 1.0 - smoothstep(-0.75, 0.75, sd);\n"
            + "    if (inside <= 0.001) return half4(0.0);\n"
            + "    float edgeDist = max(-sd, 0.0);\n"
            + "    float refH = min((9.5 + 4.5 * uLensBoost) * uDensity, min(halfSize.x, halfSize.y) * 0.62);\n"
            + "    float refAmt = (14.0 + 12.0 * uLensBoost) * uDensity;\n"
            + "    float gradR = min(r * 1.4, min(halfSize.x, halfSize.y));\n"
            + "    float2 grad = gradSdRoundedRect(c, halfSize, gradR);\n"
            + "    half4 sampled;\n"
            + "    if (edgeDist < refH) {\n"
            + "        float edgeF = clamp(1.0 - edgeDist / max(refH, 1.0), 0.0, 1.0);\n"
            + "        float d = circleMap(edgeF) * refAmt;\n"
            + "        float cLen = length(c);\n"
            + "        float2 cDir = cLen > 1e-4 ? (c / cLen) : float2(0.0, -1.0);\n"
            + "        float2 gRaw = grad + 0.35 * cDir;\n"
            + "        float gLen = length(gRaw);\n"
            + "        float2 g = gLen > 1e-4 ? (gRaw / gLen) : float2(0.0, -1.0);\n"
            + "        float2 refracted = coord + d * g;\n"
            + "        float quad = (c.x * c.y) / max(halfSize.x * halfSize.y, 1.0);\n"
            + "        float dispSign = quad >= 0.0 ? 1.0 : -1.0;\n"
            + "        float2 disp = d * g * (dispSign * (0.20 + 0.42 * abs(quad) + 0.20 * uLensBoost));\n"
            + "        half4 red   = uBackdrop.eval(refracted + disp);\n"
            + "        half4 green = uBackdrop.eval(refracted);\n"
            + "        half4 blue  = uBackdrop.eval(refracted - disp);\n"
            + "        sampled = half4(red.r, green.g, blue.b, 1.0);\n"
            + "    } else {\n"
            + "        float2 magCoord = halfSize + c * (0.975 - 0.025 * uLensBoost);\n"
            + "        sampled = uBackdrop.eval(magCoord);\n"
            + "    }\n"
            + "    float3 rgb = float3(sampled.rgb);\n"
            + "    float luma = dot(rgb, float3(0.2126, 0.7152, 0.0722));\n"
            + "    rgb = clamp(mix(float3(luma), rgb, 1.48) * 1.12 + float3(0.02), float3(0.0), float3(1.0));\n"
            + "    float tintA = clamp(uTint.a * (1.0 - 0.20 * uLensBoost), 0.0, 0.72);\n"
            + "    rgb = mix(rgb, uTint.rgb, tintA);\n"
            + "    float2 lightDir = float2(0.7071, 0.7071);\n"
            + "    float d = dot(grad, lightDir);\n"
            + "    float dirLit = abs(d);\n"
            + "    float dirPow = dirLit > 1e-4 ? pow(dirLit, 1.35) : 0.0;\n"
            + "    float topLeft = max(-d, 0.0);\n"
            + "    float botRight = max(d, 0.0);\n"
            + "    float rimHair = exp(-edgeDist / max(1.1 * uDensity, 1.3));\n"
            + "    float innerBevel = exp(-edgeDist / max(3.5 * uDensity, 4.0));\n"
            + "    float2 uv = coord / max(uSize, float2(1.0));\n"
            + "    float dome = (1.0 - smoothstep(0.0, 0.25, uv.y)) * (0.065 + 0.05 * uLensBoost) * uRimStrength;\n"
            + "    float rimSpec = (0.14 + 0.84 * dirPow + 0.16 * topLeft) * rimHair * (0.92 + 0.25 * uLensBoost) * uRimStrength;\n"
            + "    float caustic = (0.075 * topLeft + 0.055 * botRight) * innerBevel * uRimStrength;\n"
            + "    float touchDist = length(coord - uTouch) / max(max(uSize.x, uSize.y) * 0.65, 1.0);\n"
            + "    float touchGlow = (1.0 - smoothstep(0.0, 1.0, touchDist)) * uTouchAlpha * 0.34;\n"
            + "    float3 spec = max(float3(rimSpec + caustic + dome + touchGlow), float3(0.0));\n"
            + "    float bodyA = clamp(uBodyAlpha, 0.0, 1.0);\n"
            + "    float specA = clamp(max(spec.r, max(spec.g, spec.b)), 0.0, 1.0);\n"
            + "    float outA = clamp(bodyA + specA * (1.0 - bodyA), 0.0, 1.0);\n"
            + "    float3 outPremul = clamp(rgb * bodyA + spec, float3(0.0), float3(outA));\n"
            + "    return half4(half3(outPremul * inside), half(outA * inside));\n"
            + "}\n";

    @TargetApi(33)
    private static RuntimeShader compileShader(String agsl, String tag) {
        try {
            return new RuntimeShader(agsl);
        } catch (Throwable t) {
            GameUnlock.log(tag + "_ERR " + t.getClass().getSimpleName());
            return null;
        }
    }

    private static final class LiquidPillRenderer {
        private final float density;
        private final Paint shaderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint sheenPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint rimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint glowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF localRect = new RectF();
        private final Matrix frameMatrix = new Matrix();
        private final int[] screenLoc = new int[2];
        private final Object clearShaderObj;
        private final Object refractShaderObj;
        private Bitmap boundFrameBmp;
        private BitmapShader boundFrameShader;

        LiquidPillRenderer(float density, boolean supportRefraction) {
            this.density = density;
            rimPaint.setStyle(Paint.Style.STROKE);
            rimPaint.setStrokeWidth(1.1f * density);
            if (Build.VERSION.SDK_INT >= 33) {
                this.clearShaderObj = compileShader(LIQUID_PILL_AGSL, "LIQUID_PILL");
                this.refractShaderObj = supportRefraction
                        ? compileShader(LIQUID_REFRACT_PILL_AGSL, "LIQUID_REFRACT_PILL")
                        : null;
            } else {
                this.clearShaderObj = null;
                this.refractShaderObj = null;
            }
        }

        void drawPill(Canvas canvas, View host, RectF rect, float radius, int tintArgb, float lensBoost,
                      float bodyAlpha, float rimStrength, float touchX, float touchY, float touchAlpha,
                      SidebarAppearanceHooks.BackdropSource backdrop) {
            float w = rect.width();
            float h = rect.height();
            if (w <= 1f || h <= 1f) return;
            float r = Math.min(radius, Math.min(w, h) * 0.5f);
            float clampedBoost = Math.max(0f, Math.min(1f, lensBoost));
            float clampedBody = Math.max(0f, Math.min(1f, bodyAlpha));
            float clampedRim = Math.max(0.15f, Math.min(1.25f, rimStrength));
            float clampedTouchA = Math.max(0f, Math.min(1f, touchAlpha));
            if (Build.VERSION.SDK_INT >= 33 && canvas.isHardwareAccelerated()) {
                if (backdrop != null && host != null && clampedBody > 0.01f && refractShaderObj instanceof RuntimeShader
                        && drawRefractApi33(canvas, host, rect, w, h, r, tintArgb, clampedBoost, clampedBody,
                        clampedRim, touchX - rect.left, touchY - rect.top, clampedTouchA, backdrop)) {
                    return;
                }
                if (clearShaderObj instanceof RuntimeShader) {
                    drawClearApi33(canvas, rect, w, h, r, tintArgb, clampedBoost, clampedRim,
                            touchX - rect.left, touchY - rect.top, clampedTouchA);
                    return;
                }
            }
            drawFallback(canvas, rect, r, tintArgb, clampedBoost, clampedRim, touchX, touchY, clampedTouchA);
        }

        @TargetApi(33)
        private boolean drawRefractApi33(Canvas canvas, View host, RectF rect, float w, float h, float r,
                                         int tintArgb, float lensBoost, float bodyAlpha, float rimStrength,
                                         float tx, float ty, float touchAlpha,
                                         SidebarAppearanceHooks.BackdropSource backdrop) {
            Bitmap frame = backdrop.currentFrame();
            int dw = backdrop.displayWidth();
            int dh = backdrop.displayHeight();
            if (frame == null || frame.isRecycled() || dw <= 0 || dh <= 0) return false;
            if (frame != boundFrameBmp) {
                boundFrameBmp = frame;
                boundFrameShader = new BitmapShader(frame, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
            }
            if (boundFrameShader == null) return false;

            host.getLocationOnScreen(screenLoc);
            float sx = (float) dw / frame.getWidth();
            float sy = (float) dh / frame.getHeight();
            frameMatrix.reset();
            frameMatrix.setScale(sx, sy);
            frameMatrix.postTranslate(-(screenLoc[0] + rect.left), -(screenLoc[1] + rect.top));
            boundFrameShader.setLocalMatrix(frameMatrix);

            RuntimeShader rs = (RuntimeShader) refractShaderObj;
            rs.setInputShader("uBackdrop", boundFrameShader);
            rs.setFloatUniform("uSize", w, h);
            rs.setFloatUniform("uRadius", r);
            rs.setFloatUniform("uDensity", density);
            rs.setFloatUniform("uTint",
                    Color.red(tintArgb) / 255f,
                    Color.green(tintArgb) / 255f,
                    Color.blue(tintArgb) / 255f,
                    Color.alpha(tintArgb) / 255f);
            rs.setFloatUniform("uLensBoost", lensBoost);
            rs.setFloatUniform("uBodyAlpha", bodyAlpha);
            rs.setFloatUniform("uRimStrength", rimStrength);
            rs.setFloatUniform("uTouch", tx, ty);
            rs.setFloatUniform("uTouchAlpha", touchAlpha);
            shaderPaint.setShader(rs);

            int save = canvas.save();
            canvas.translate(rect.left, rect.top);
            localRect.set(0f, 0f, w, h);
            canvas.drawRoundRect(localRect, r, r, shaderPaint);
            canvas.restoreToCount(save);
            return true;
        }

        @TargetApi(33)
        private void drawClearApi33(Canvas canvas, RectF rect, float w, float h, float r, int tintArgb,
                                    float lensBoost, float rimStrength, float tx, float ty, float touchAlpha) {
            RuntimeShader rs = (RuntimeShader) clearShaderObj;
            rs.setFloatUniform("uSize", w, h);
            rs.setFloatUniform("uRadius", r);
            rs.setFloatUniform("uDensity", density);
            rs.setFloatUniform("uTint",
                    Color.red(tintArgb) / 255f,
                    Color.green(tintArgb) / 255f,
                    Color.blue(tintArgb) / 255f,
                    Color.alpha(tintArgb) / 255f);
            rs.setFloatUniform("uLensBoost", lensBoost);
            rs.setFloatUniform("uRimStrength", rimStrength);
            rs.setFloatUniform("uTouch", tx, ty);
            rs.setFloatUniform("uTouchAlpha", touchAlpha);
            shaderPaint.setShader(rs);
            int save = canvas.save();
            canvas.translate(rect.left, rect.top);
            localRect.set(0f, 0f, w, h);
            canvas.drawRoundRect(localRect, r, r, shaderPaint);
            canvas.restoreToCount(save);
        }

        private void drawFallback(Canvas canvas, RectF rect, float r, int tintArgb, float lensBoost,
                                  float rimStrength, float touchX, float touchY, float touchAlpha) {
            fillPaint.setColor(tintArgb);
            canvas.drawRoundRect(rect, r, r, fillPaint);
            sheenPaint.setShader(new LinearGradient(
                    rect.left, rect.top, rect.left, rect.top + rect.height() * 0.28f,
                    Color.argb(Math.round((20 + 22 * lensBoost) * rimStrength), 255, 255, 255),
                    0x00FFFFFF, Shader.TileMode.CLAMP));
            canvas.drawRoundRect(rect, r, r, sheenPaint);
            if (touchAlpha > 0.02f) {
                float rad = Math.max(rect.width(), rect.height()) * 0.65f;
                glowPaint.setShader(new RadialGradient(
                        touchX, touchY, Math.max(rad, 1f),
                        Color.argb(Math.round(85 * touchAlpha), 255, 255, 255),
                        0x00FFFFFF, Shader.TileMode.CLAMP));
                canvas.drawRoundRect(rect, r, r, glowPaint);
            }
            int topA = Math.min(255, Math.round((195 + 45 * lensBoost) * rimStrength));
            int botA = Math.min(255, Math.round((125 + 50 * lensBoost) * rimStrength));
            rimPaint.setShader(new LinearGradient(
                    rect.left, rect.top, rect.right, rect.bottom,
                    new int[]{Color.argb(topA, 255, 255, 255), 0x1AFFFFFF, Color.argb(botA, 255, 255, 255)},
                    new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP));
            float inset = rimPaint.getStrokeWidth() * 0.5f;
            localRect.set(rect.left + inset, rect.top + inset, rect.right - inset, rect.bottom - inset);
            canvas.drawRoundRect(localRect, Math.max(0f, r - inset), Math.max(0f, r - inset), rimPaint);
        }
    }

    // ---- 1. ModeShiftBar Liquid Glass Controller (Eco / Balanced / MONSTER+) ----

    private final class ModeShiftLiquidController implements ViewTreeObserver.OnPreDrawListener {
        private static final int COLOR_ECO = 0x9E2CE596;      // Crystal Emerald Liquid Glass
        private static final int COLOR_BALANCED = 0x9438BDF8; // Crystal Ice-Cyan Liquid Glass
        private static final int COLOR_MONSTER = 0xA8F97316;  // Crystal Solar-Amber Liquid Glass

        private final View rootBar;
        private final float density;
        private final float touchSlop;
        private final View trackContainer;
        private final RadioGroup radioGroup;
        private final RadioButton rbEco, rbBal, rbMonster;
        private final View tvEcoOn, tvBalOn, tvMonsterOn;

        private final Drawable origRootBg;
        private final Drawable origTrackBg;
        private final Drawable origEcoBg, origBalBg, origMonBg;

        private final Spring1D posSpring = new Spring1D(1f, 360f, 0.62f);
        private final Spring1D lensSpring = new Spring1D(0f, 440f, 0.76f);
        private final Spring1D touchGlowSpring = new Spring1D(0f, 520f, 0.82f);
        private final ModeTrackDrawable trackDrawable;

        private int lastSlot = -1;
        private int lastCheckedId = View.NO_ID;
        private boolean pressed;
        private boolean dragging;
        private float downX, downY;
        private float touchX, touchY;
        private int lastDragHapticSlot = -1;
        private long lastFrameMs;
        private boolean animating;
        private boolean preDrawAttached;

        private final Runnable animTick = new Runnable() {
            @Override public void run() {
                if (!rootBar.isAttachedToWindow()) {
                    animating = false;
                    return;
                }
                notifyBackdropInteraction();
                long now = SystemClock.uptimeMillis();
                float dt = lastFrameMs == 0L ? 0.016f : Math.min(0.04f, (now - lastFrameMs) / 1000f);
                lastFrameMs = now;
                boolean moving = false;
                if (!dragging) moving |= posSpring.step(dt);
                boolean wantLens = pressed || dragging || posSpring.isMoving();
                lensSpring.target = wantLens ? 1f : 0f;
                moving |= lensSpring.step(dt);
                touchGlowSpring.target = (pressed || dragging) ? 1f : 0f;
                moving |= touchGlowSpring.step(dt);
                trackDrawable.invalidateSelf();
                if (moving || pressed || dragging) {
                    rootBar.postOnAnimation(this);
                } else {
                    animating = false;
                }
            }
        };

        ModeShiftLiquidController(View modeBar) {
            this.rootBar = modeBar;
            this.density = modeBar.getResources().getDisplayMetrics().density;
            this.touchSlop = ViewConfiguration.get(modeBar.getContext()).getScaledTouchSlop();
            int clId = resId(modeBar, "cl_mode_shift_bar");
            int rgId = resId(modeBar, "rg_mode_shift");
            this.trackContainer = clId != 0 ? modeBar.findViewById(clId) : null;
            View rgView = rgId != 0 ? modeBar.findViewById(rgId) : null;
            this.radioGroup = rgView instanceof RadioGroup ? (RadioGroup) rgView : null;
            this.rbEco = findRb(modeBar, "rb_power_saving");
            this.rbBal = findRb(modeBar, "rb_normal");
            this.rbMonster = findRb(modeBar, "rb_enhanced");
            this.tvEcoOn = findByName(modeBar, "tv_power_saving_on");
            this.tvBalOn = findByName(modeBar, "tv_normal_on");
            this.tvMonsterOn = findByName(modeBar, "tv_enhanced_on");

            this.origRootBg = modeBar.getBackground();
            this.origTrackBg = trackContainer != null ? trackContainer.getBackground() : null;
            this.origEcoBg = tvEcoOn != null ? tvEcoOn.getBackground() : null;
            this.origBalBg = tvBalOn != null ? tvBalOn.getBackground() : null;
            this.origMonBg = tvMonsterOn != null ? tvMonsterOn.getBackground() : null;

            this.trackDrawable = new ModeTrackDrawable();

            if (isValid()) {
                enforceLiquidStyle();
                trackContainer.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> trackDrawable.invalidateSelf());
                attachPreDraw(true);
                syncSlot(false);
            }
        }

        boolean isValid() {
            return trackContainer != null && radioGroup != null;
        }

        void invalidate() {
            trackDrawable.invalidateSelf();
        }

        void enforceLiquidStyle() {
            if (!isValid()) return;
            if (rootBar.getBackground() != null) rootBar.setBackground(null);
            if (trackContainer.getBackground() != trackDrawable) {
                trackContainer.setBackground(trackDrawable);
            }
            if (tvEcoOn != null && tvEcoOn.getBackground() != null) tvEcoOn.setBackground(null);
            if (tvBalOn != null && tvBalOn.getBackground() != null) tvBalOn.setBackground(null);
            if (tvMonsterOn != null && tvMonsterOn.getBackground() != null) tvMonsterOn.setBackground(null);
        }

        void release() {
            attachPreDraw(false);
            animating = false;
            rootBar.removeCallbacks(animTick);
            if (trackContainer != null && trackContainer.getBackground() == trackDrawable) {
                trackContainer.setBackground(origTrackBg);
            }
            rootBar.setBackground(origRootBg);
            if (tvEcoOn != null) tvEcoOn.setBackground(origEcoBg);
            if (tvBalOn != null) tvBalOn.setBackground(origBalBg);
            if (tvMonsterOn != null) tvMonsterOn.setBackground(origMonBg);
        }

        private void attachPreDraw(boolean enable) {
            try {
                ViewTreeObserver vto = rootBar.getViewTreeObserver();
                if (enable && !preDrawAttached && vto != null && vto.isAlive()) {
                    vto.addOnPreDrawListener(this);
                    preDrawAttached = true;
                } else if (!enable && preDrawAttached && vto != null && vto.isAlive()) {
                    vto.removeOnPreDrawListener(this);
                    preDrawAttached = false;
                }
            } catch (Throwable ignored) { }
        }

        @Override public boolean onPreDraw() {
            if (!active) return true;
            if (trackContainer.getBackground() != trackDrawable) enforceLiquidStyle();
            if (!dragging) {
                int cid = radioGroup.getCheckedRadioButtonId();
                if (cid != lastCheckedId || lastSlot < 0) {
                    lastCheckedId = cid;
                    syncSlot(true);
                }
            }
            return true;
        }

        private int currentCheckedSlot() {
            if (rbEco != null && rbEco.isChecked()) return 0;
            if (rbBal != null && rbBal.isChecked()) return 1;
            if (rbMonster != null && rbMonster.isChecked()) return 2;
            int checked = radioGroup.getCheckedRadioButtonId();
            if (rbEco != null && checked == rbEco.getId()) return 0;
            if (rbBal != null && checked == rbBal.getId()) return 1;
            if (rbMonster != null && checked == rbMonster.getId()) return 2;
            return 1;
        }

        private void syncSlot(boolean animate) {
            int slot = currentCheckedSlot();
            if (slot == lastSlot) return;
            boolean first = lastSlot < 0;
            lastSlot = slot;
            if (!animate || first) {
                posSpring.snap(slot);
                trackDrawable.invalidateSelf();
            } else {
                posSpring.target = slot;
                lensSpring.target = 1f;
                notifyBackdropInteraction();
                rootBar.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                startAnim();
            }
        }

        boolean onDispatchTouch(MotionEvent ev) {
            if (!isValid() || ev == null) return false;
            notifyBackdropInteraction();
            float trackW = Math.max(trackContainer.getWidth(), 1f);
            float localX = ev.getX() - trackContainer.getLeft();
            float localY = ev.getY() - trackContainer.getTop();
            touchX = localX;
            touchY = localY;
            int act = ev.getActionMasked();
            if (act == MotionEvent.ACTION_DOWN) {
                pressed = true;
                dragging = false;
                downX = localX;
                downY = localY;
                lastDragHapticSlot = currentCheckedSlot();
                startAnim();
                return false;
            } else if (act == MotionEvent.ACTION_MOVE) {
                float dx = localX - downX;
                float dy = localY - downY;
                if (!dragging && Math.abs(dx) > touchSlop && Math.abs(dx) > Math.abs(dy)) {
                    dragging = true;
                    if (rootBar.getParent() != null) {
                        rootBar.getParent().requestDisallowInterceptTouchEvent(true);
                    }
                }
                if (dragging) {
                    float slotW = trackW / 3f;
                    float targetPos = Math.max(0f, Math.min(2f, localX / slotW - 0.5f));
                    posSpring.velocity = (targetPos - posSpring.value) * 35f;
                    posSpring.value = targetPos;
                    posSpring.target = targetPos;
                    int snapped = Math.max(0, Math.min(2, Math.round(targetPos)));
                    if (snapped != lastDragHapticSlot) {
                        lastDragHapticSlot = snapped;
                        rootBar.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                    }
                    startAnim();
                    return true;
                }
                return false;
            } else if (act == MotionEvent.ACTION_UP || act == MotionEvent.ACTION_CANCEL) {
                boolean wasDragging = dragging;
                pressed = false;
                dragging = false;
                if (wasDragging) {
                    int target = Math.max(0, Math.min(2, Math.round(posSpring.value)));
                    posSpring.target = target;
                    lastSlot = target;
                    if (act == MotionEvent.ACTION_UP) {
                        RadioButton rb = target == 0 ? rbEco : (target == 1 ? rbBal : rbMonster);
                        if (rb != null && !rb.isChecked()) {
                            rb.setPressed(true);
                            rb.setChecked(true);
                            rb.setPressed(false);
                        }
                    }
                    startAnim();
                    return true;
                }
                startAnim();
                return false;
            }
            return false;
        }

        private void startAnim() {
            if (!animating) {
                animating = true;
                lastFrameMs = 0L;
                rootBar.postOnAnimation(animTick);
            }
        }

        private int interpolateSlotColor(float pos) {
            if (pos <= 1f) {
                return blendArgb(COLOR_ECO, COLOR_BALANCED, Math.max(0f, pos));
            }
            return blendArgb(COLOR_BALANCED, COLOR_MONSTER, Math.min(1f, pos - 1f));
        }

        private void computePillRect(Rect bounds, RectF out) {
            float inset = 2.5f * density;
            float innerW = Math.max(1f, bounds.width() - inset * 2f);
            float innerH = Math.max(1f, bounds.height() - inset * 2f);
            float slotW = innerW / 3f;
            float left = bounds.left + inset + posSpring.value * slotW;
            float top = bounds.top + inset;
            float cx = left + slotW * 0.5f;
            float cy = top + innerH * 0.5f;
            float lens = Math.max(0f, Math.min(1f, lensSpring.value));
            float stretch = Math.min(0.12f, Math.abs(posSpring.velocity) * 0.016f);
            float hw = slotW * 0.5f * (1f + 0.025f * lens + stretch * 0.4f);
            float hh = innerH * 0.5f * (1f + 0.025f * lens - stretch * 0.2f);
            float l = Math.max(bounds.left + 1.5f * density, cx - hw);
            float r = Math.min(bounds.right - 1.5f * density, cx + hw);
            float t = Math.max(bounds.top + 1.5f * density, cy - hh);
            float b = Math.min(bounds.bottom - 1.5f * density, cy + hh);
            out.set(l, t, Math.max(l + 1f, r), Math.max(t + 1f, b));
        }

        private final class ModeTrackDrawable extends Drawable {
            private final LiquidPillRenderer renderer = new LiquidPillRenderer(density, true);
            private final Paint trackFill = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final Paint trackRim = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final RectF trackRect = new RectF();
            private final RectF pillRect = new RectF();

            ModeTrackDrawable() {
                trackFill.setColor(0x360C111C);
                trackRim.setStyle(Paint.Style.STROKE);
                trackRim.setStrokeWidth(0.9f * density);
                trackRim.setColor(0x30FFFFFF);
            }

            @Override public void draw(Canvas canvas) {
                Rect b = getBounds();
                if (b.isEmpty()) return;
                float frac = buttonOpacity / 100f;
                trackFill.setColor(Color.argb(Math.round(frac * 92f), 0x0C, 0x11, 0x1C));
                trackRim.setColor(Color.argb(Math.round((0.10f + 0.36f * frac) * 255f), 255, 255, 255));
                float r = b.height() * 0.5f;
                trackRect.set(b);
                if (frac > 0.01f) {
                    canvas.drawRoundRect(trackRect, r, r, trackFill);
                }
                float rimIn = trackRim.getStrokeWidth() * 0.5f;
                trackRect.inset(rimIn, rimIn);
                canvas.drawRoundRect(trackRect, Math.max(0f, r - rimIn), Math.max(0f, r - rimIn), trackRim);

                computePillRect(b, pillRect);
                int slotRgb = interpolateSlotColor(posSpring.value);
                int tintAlpha = Math.round((0.08f + 0.68f * frac) * 255f);
                int tint = Color.argb(Math.max(12, Math.min(200, tintAlpha)),
                        Color.red(slotRgb), Color.green(slotRgb), Color.blue(slotRgb));
                float bodyAlpha = Math.max(0f, Math.min(1f, 0.08f + 0.92f * frac));
                float rimStrength = 0.32f + 0.78f * frac;
                renderer.drawPill(canvas, trackContainer, pillRect, pillRect.height() * 0.5f, tint,
                        lensSpring.value, bodyAlpha, rimStrength, touchX, touchY, touchGlowSpring.value, backdropSource);
            }

            @Override public void setAlpha(int alpha) { }
            @Override public void setColorFilter(ColorFilter colorFilter) { }
            @SuppressWarnings("deprecation")
            @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
        }
    }

    // ---- 2. EdgeDockView Vertical Tab Switcher Crystal Liquid Glass Droplet (Zero Black Overlay!) ----

    private final class DockTabLiquidController implements ViewTreeObserver.OnPreDrawListener {
        private final RadioGroup group;
        private final float density;
        private final Drawable origBg;
        private final Spring1D topSpring = new Spring1D(0f, 380f, 0.66f);
        private final Spring1D heightSpring = new Spring1D(0f, 380f, 0.74f);
        private final Spring1D lensSpring = new Spring1D(0f, 440f, 0.76f);
        private final DockBgDrawable bgDrawable;

        private int lastCheckedId = View.NO_ID;
        private boolean initialized;
        private boolean animating;
        private long lastFrameMs;
        private boolean preDrawAttached;

        private final Runnable animTick = new Runnable() {
            @Override public void run() {
                if (!group.isAttachedToWindow()) {
                    animating = false;
                    return;
                }
                notifyBackdropInteraction();
                long now = SystemClock.uptimeMillis();
                float dt = lastFrameMs == 0L ? 0.016f : Math.min(0.04f, (now - lastFrameMs) / 1000f);
                lastFrameMs = now;
                boolean moving = topSpring.step(dt) | heightSpring.step(dt);
                lensSpring.target = moving ? 1f : 0f;
                moving |= lensSpring.step(dt);
                bgDrawable.invalidateSelf();
                if (moving) {
                    group.postOnAnimation(this);
                } else {
                    animating = false;
                }
            }
        };

        DockTabLiquidController(RadioGroup rg) {
            this.group = rg;
            this.density = rg.getResources().getDisplayMetrics().density;
            this.origBg = rg.getBackground();
            this.bgDrawable = new DockBgDrawable();
            rg.setBackground(bgDrawable);
            rg.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> syncChecked(false));
            attachPreDraw(true);
        }

        void invalidate() {
            bgDrawable.invalidateSelf();
        }

        void release() {
            attachPreDraw(false);
            animating = false;
            group.removeCallbacks(animTick);
            if (group.getBackground() == bgDrawable) {
                group.setBackground(origBg);
            }
        }

        private void attachPreDraw(boolean enable) {
            try {
                ViewTreeObserver vto = group.getViewTreeObserver();
                if (enable && !preDrawAttached && vto != null && vto.isAlive()) {
                    vto.addOnPreDrawListener(this);
                    preDrawAttached = true;
                } else if (!enable && preDrawAttached && vto != null && vto.isAlive()) {
                    vto.removeOnPreDrawListener(this);
                    preDrawAttached = false;
                }
            } catch (Throwable ignored) { }
        }

        @Override public boolean onPreDraw() {
            if (!active) return true;
            if (group.getBackground() != bgDrawable) group.setBackground(bgDrawable);
            int checkedId = group.getCheckedRadioButtonId();
            if (!initialized || checkedId != lastCheckedId) {
                syncChecked(true);
            }
            return true;
        }

        void syncChecked(boolean animate) {
            View checkedView = findCheckedVisibleChild();
            if (checkedView == null || checkedView.getHeight() <= 0) return;
            float targetTop = checkedView.getTop();
            float targetH = checkedView.getHeight();
            int cid = checkedView.getId();
            if (!initialized) {
                initialized = true;
                lastCheckedId = cid;
                topSpring.snap(targetTop);
                heightSpring.snap(targetH);
                bgDrawable.invalidateSelf();
                return;
            }
            if (cid != lastCheckedId) {
                lastCheckedId = cid;
                if (animate) {
                    topSpring.target = targetTop;
                    heightSpring.target = targetH;
                    lensSpring.target = 1f;
                    notifyBackdropInteraction();
                    checkedView.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                    checkedView.animate().cancel();
                    checkedView.setScaleX(0.91f);
                    checkedView.setScaleY(0.91f);
                    checkedView.animate()
                            .scaleX(1f)
                            .scaleY(1f)
                            .setDuration(260L)
                            .setInterpolator(APPLE_SPRING_UP)
                            .start();
                    startAnim();
                } else {
                    topSpring.snap(targetTop);
                    heightSpring.snap(targetH);
                    bgDrawable.invalidateSelf();
                }
            } else if (!animating && (Math.abs(topSpring.value - targetTop) > 1f || Math.abs(heightSpring.value - targetH) > 1f)) {
                topSpring.snap(targetTop);
                heightSpring.snap(targetH);
                bgDrawable.invalidateSelf();
            }
        }

        private View findCheckedVisibleChild() {
            int checkedId = group.getCheckedRadioButtonId();
            View firstVis = null;
            for (int i = 0; i < group.getChildCount(); i++) {
                View child = group.getChildAt(i);
                if (child == null || child.getVisibility() != View.VISIBLE) continue;
                if (firstVis == null) firstVis = child;
                if (child instanceof RadioButton && (((RadioButton) child).isChecked() || child.getId() == checkedId)) {
                    return child;
                }
            }
            return firstVis;
        }

        private void startAnim() {
            if (!animating) {
                animating = true;
                lastFrameMs = 0L;
                group.postOnAnimation(animTick);
            }
        }

        /** Computes pill rect cleanly INSIDE main_radiogroup bounds so all 4 rounded corners stay 100% unclipped. */
        private void computeBgPillRect(Rect b, RectF out) {
            float padX = 4.0f * density;
            float padY = 1.5f * density;
            float w = Math.max(1f, b.width() - padX * 2f);
            float h = Math.max(1f, heightSpring.value - padY * 2f);
            float cx = b.left + b.width() * 0.5f;
            float cy = topSpring.value + heightSpring.value * 0.5f;
            float stretch = Math.min(0.10f, Math.abs(topSpring.velocity) * 0.00032f);
            float hw = w * 0.5f * (1f - stretch * 0.25f);
            float hh = h * 0.5f * (1f + stretch * 0.35f);
            float l = Math.max(b.left + 2.5f * density, cx - hw);
            float r = Math.min(b.right - 2.5f * density, cx + hw);
            float t = Math.max(b.top + 1.0f * density, cy - hh);
            float bot = Math.min(b.bottom - 1.0f * density, cy + hh);
            out.set(l, t, Math.max(l + 1f, r), Math.max(t + 1f, bot));
        }

        private final class DockBgDrawable extends Drawable {
            private final LiquidPillRenderer renderer = new LiquidPillRenderer(density, true);
            private final RectF pill = new RectF();

            @Override public void draw(Canvas canvas) {
                if (!initialized) return;
                Rect b = getBounds();
                if (b.isEmpty() || heightSpring.value <= 1f) return;
                computeBgPillRect(b, pill);
                float frac = buttonOpacity / 100f;
                int tint = Color.argb(Math.round(frac * 64f), 255, 255, 255);
                float bodyAlpha = Math.max(0f, Math.min(1f, frac * 1.10f));
                float rimStrength = 0.24f + 0.88f * frac;
                renderer.drawPill(canvas, group, pill, 16f * density, tint,
                        lensSpring.value, bodyAlpha, rimStrength, pill.centerX(), pill.centerY(), 0f, backdropSource);
            }

            @Override public void setAlpha(int alpha) { }
            @Override public void setColorFilter(ColorFilter colorFilter) { }
            @SuppressWarnings("deprecation")
            @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
        }
    }

    // ---- 3. Zero-Texture-Fetch Feature Button Liquid Glass Drawable (Honors User Button Opacity) ----

    private final class LiquidGlassButtonDrawable extends Drawable {
        private final View host;
        private final float density;
        private final float cornerDp;
        private final LiquidPillRenderer renderer;
        private final RectF rect = new RectF();
        private final Spring1D glowSpring = new Spring1D(0f, 520f, 0.80f);

        private boolean isOn;
        private int opacityPct; // 0..100 (0 = fully transparent, 100 = richest frosted glass)
        private float touchX, touchY;
        private boolean animating;
        private long lastFrameMs;

        private final Runnable tick = new Runnable() {
            @Override public void run() {
                if (!host.isAttachedToWindow()) {
                    animating = false;
                    return;
                }
                long now = SystemClock.uptimeMillis();
                float dt = lastFrameMs == 0L ? 0.016f : Math.min(0.04f, (now - lastFrameMs) / 1000f);
                lastFrameMs = now;
                boolean moving = glowSpring.step(dt);
                invalidateSelf();
                if (moving) {
                    host.postOnAnimation(this);
                } else {
                    animating = false;
                }
            }
        };

        LiquidGlassButtonDrawable(View host, float cornerDp, int initialOpacityPct) {
            this.host = host;
            this.density = host.getResources().getDisplayMetrics().density;
            this.cornerDp = cornerDp;
            this.opacityPct = Math.max(0, Math.min(100, initialOpacityPct));
            // supportRefraction = false -> 0 texture fetches per button -> butter-smooth 120 FPS Tools scrolling!
            this.renderer = new LiquidPillRenderer(density, false);
        }

        void setActive(boolean on) {
            if (this.isOn != on) {
                this.isOn = on;
                invalidateSelf();
            }
        }

        void setButtonOpacity(int pct) {
            int clamped = Math.max(0, Math.min(100, pct));
            if (this.opacityPct != clamped) {
                this.opacityPct = clamped;
                invalidateSelf();
            }
        }

        void setTouchGlow(float x, float y, boolean down) {
            this.touchX = x;
            this.touchY = y;
            glowSpring.target = down ? 1f : 0f;
            if (!animating) {
                animating = true;
                lastFrameMs = 0L;
                host.postOnAnimation(tick);
            }
            invalidateSelf();
        }

        @Override public void draw(Canvas canvas) {
            Rect b = getBounds();
            if (b.isEmpty()) return;
            rect.set(b);
            float radius = Math.min(cornerDp * density, Math.min(rect.width(), rect.height()) * 0.5f);
            float frac = opacityPct / 100f;
            int tint;
            float rimStrength;
            if (isOn) {
                int alpha = Math.round((0.10f + 0.72f * frac) * 255f);
                tint = Color.argb(Math.max(18, Math.min(220, alpha)), 0x2D, 0x9C, 0xFF);
                rimStrength = 0.45f + 0.65f * frac;
            } else {
                int alpha = Math.round(frac * 108f);
                tint = Color.argb(Math.max(0, Math.min(120, alpha)), 255, 255, 255);
                rimStrength = 0.22f + 0.78f * frac;
            }
            float boost = (isOn ? 0.25f : 0.06f) + glowSpring.value * 0.72f;
            renderer.drawPill(canvas, host, rect, radius, tint, boost, frac, rimStrength,
                    touchX, touchY, glowSpring.value, null);
        }

        @Override public void setAlpha(int alpha) { }
        @Override public void setColorFilter(ColorFilter colorFilter) { }
        @SuppressWarnings("deprecation")
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    // ---- 4. Brightness Slider Lightweight Pure-Canvas Crystal Glass Bead ----

    private final class BrightnessLiquidController {
        private final SeekBar seekBar;
        private final float density;
        private final Spring1D lensSpring = new Spring1D(0f, 440f, 0.72f);
        private final Spring1D posSpring = new Spring1D(0.5f, 520f, 0.80f);
        private final SliderDropletOverlay overlay;

        private boolean dragging;
        private boolean animating;
        private long lastFrameMs;

        private final Runnable tick = new Runnable() {
            @Override public void run() {
                if (!seekBar.isAttachedToWindow()) {
                    animating = false;
                    return;
                }
                notifyBackdropInteraction();
                long now = SystemClock.uptimeMillis();
                float dt = lastFrameMs == 0L ? 0.016f : Math.min(0.04f, (now - lastFrameMs) / 1000f);
                lastFrameMs = now;
                posSpring.target = currentFraction();
                lensSpring.target = dragging ? 1f : 0f;
                boolean moving = posSpring.step(dt) | lensSpring.step(dt);
                overlay.invalidateSelf();
                if (moving || dragging) {
                    seekBar.postOnAnimation(this);
                } else {
                    animating = false;
                }
            }
        };

        BrightnessLiquidController(SeekBar sb) {
            this.seekBar = sb;
            this.density = sb.getResources().getDisplayMetrics().density;
            this.overlay = new SliderDropletOverlay();
            posSpring.snap(currentFraction());
            if (sb.getParent() instanceof ViewGroup) {
                ViewGroup parent = (ViewGroup) sb.getParent();
                parent.setClipChildren(false);
                parent.setClipToPadding(false);
            }
            sb.getOverlay().add(overlay);
            sb.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
                overlay.setBounds(0, 0, r - l, b - t);
                posSpring.snap(currentFraction());
                overlay.invalidateSelf();
            });
            overlay.setBounds(0, 0, sb.getWidth(), sb.getHeight());
        }

        void release() {
            animating = false;
            seekBar.removeCallbacks(tick);
            seekBar.getOverlay().remove(overlay);
        }

        private float currentFraction() {
            int max = Math.max(1, seekBar.getMax());
            return Math.max(0f, Math.min(1f, seekBar.getProgress() / (float) max));
        }

        void onHostTouch(MotionEvent ev) {
            if (ev == null) return;
            notifyBackdropInteraction();
            int act = ev.getActionMasked();
            if (act == MotionEvent.ACTION_DOWN) {
                dragging = true;
                seekBar.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                startAnim();
            } else if (act == MotionEvent.ACTION_MOVE) {
                dragging = true;
                posSpring.target = currentFraction();
                startAnim();
            } else if (act == MotionEvent.ACTION_UP || act == MotionEvent.ACTION_CANCEL) {
                dragging = false;
                startAnim();
            }
        }

        private void startAnim() {
            if (!animating) {
                animating = true;
                lastFrameMs = 0L;
                seekBar.postOnAnimation(tick);
            }
        }

        /** Pure-Canvas crystal glass bead (zero shader overhead, 100% immune to driver quirks). */
        private final class SliderDropletOverlay extends Drawable {
            private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final Paint sheenPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final Paint rimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final RectF thumbRect = new RectF();
            private final RectF rimRect = new RectF();

            SliderDropletOverlay() {
                rimPaint.setStyle(Paint.Style.STROKE);
                rimPaint.setStrokeWidth(1.15f * density);
            }

            @Override public void draw(Canvas canvas) {
                Rect b = getBounds();
                if (b.isEmpty()) return;
                float lens = Math.max(0f, Math.min(1f, lensSpring.value));
                float padL = seekBar.getPaddingLeft();
                float padR = seekBar.getPaddingRight();
                float trackW = Math.max(1f, b.width() - padL - padR);
                float cx = b.left + padL + posSpring.value * trackW;
                float cy = b.exactCenterY();
                float stretch = Math.min(0.16f, Math.abs(posSpring.velocity) * 0.04f);
                float w = (15f + 15f * lens) * density * (1f + stretch);
                float h = (13f + 8f * lens) * density * (1f - stretch * 0.35f);
                float r = h * 0.5f;
                thumbRect.set(cx - w * 0.5f, cy - h * 0.5f, cx + w * 0.5f, cy + h * 0.5f);

                fillPaint.setColor(Color.argb(Math.round(40 - 14 * lens), 255, 255, 255));
                canvas.drawRoundRect(thumbRect, r, r, fillPaint);

                sheenPaint.setShader(new LinearGradient(
                        thumbRect.left, thumbRect.top, thumbRect.left, thumbRect.top + h * 0.48f,
                        Color.argb(Math.round(78 + 42 * lens), 255, 255, 255),
                        0x00FFFFFF, Shader.TileMode.CLAMP));
                canvas.drawRoundRect(thumbRect, r, r, sheenPaint);

                rimPaint.setShader(new LinearGradient(
                        thumbRect.left, thumbRect.top, thumbRect.right, thumbRect.bottom,
                        new int[]{Color.argb(Math.round(220 + 35 * lens), 255, 255, 255),
                                0x33FFFFFF,
                                Color.argb(Math.round(150 + 55 * lens), 255, 255, 255)},
                        new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP));
                float inset = rimPaint.getStrokeWidth() * 0.5f;
                rimRect.set(thumbRect.left + inset, thumbRect.top + inset,
                        thumbRect.right - inset, thumbRect.bottom - inset);
                canvas.drawRoundRect(rimRect, Math.max(0f, r - inset), Math.max(0f, r - inset), rimPaint);
            }

            @Override public void setAlpha(int alpha) { }
            @Override public void setColorFilter(ColorFilter colorFilter) { }
            @SuppressWarnings("deprecation")
            @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
        }
    }

    // ---- Utilities ----

    private static int resId(View v, String name) {
        return v.getResources().getIdentifier(name, "id", "com.vivo.gamecube");
    }

    private static View findByName(View root, String name) {
        int id = resId(root, name);
        return id != 0 ? root.findViewById(id) : null;
    }

    private static RadioButton findRb(View root, String name) {
        View v = findByName(root, name);
        return v instanceof RadioButton ? (RadioButton) v : null;
    }

    private static void invokeVoidQuiet(Object target, String name, Class<?>[] types, Object... args) {
        try {
            Class<?> c = target.getClass();
            while (c != null) {
                try {
                    Method m = c.getDeclaredMethod(name, types);
                    m.setAccessible(true);
                    m.invoke(target, args);
                    return;
                } catch (NoSuchMethodException next) {
                    c = c.getSuperclass();
                }
            }
        } catch (Throwable ignored) { }
    }

    private static int blendArgb(int c0, int c1, float t) {
        float k = Math.max(0f, Math.min(1f, t));
        int a = Math.round(Color.alpha(c0) + (Color.alpha(c1) - Color.alpha(c0)) * k);
        int r = Math.round(Color.red(c0) + (Color.red(c1) - Color.red(c0)) * k);
        int g = Math.round(Color.green(c0) + (Color.green(c1) - Color.green(c0)) * k);
        int b = Math.round(Color.blue(c0) + (Color.blue(c1) - Color.blue(c0)) * k);
        return Color.argb(a, r, g, b);
    }
}
