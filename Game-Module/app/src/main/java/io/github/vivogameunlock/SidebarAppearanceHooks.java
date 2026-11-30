package io.github.vivogameunlock;

import android.annotation.TargetApi;
import android.content.Context;
import android.content.res.Resources;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.RenderEffect;
import android.graphics.RuntimeShader;
import android.graphics.Shader;
import android.graphics.SurfaceTexture;
import android.graphics.SweepGradient;
import android.graphics.drawable.Drawable;
import android.hardware.HardwareBuffer;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.view.Display;
import android.view.Gravity;
import android.view.Surface;
import android.view.SurfaceControl;
import android.view.TextureView;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.ViewTreeObserver;
import android.view.WindowManager;
import android.widget.FrameLayout;
import org.json.JSONObject;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;

/**
 * Customizes Vivo GameCube's in-game sidebar surface appearance:
 * - Mode 0: Default stock appearance (restores saved background, foreground, outline, elevation & visibility cleanly).
 * - Mode 1: Apple-inspired Liquid Glass combining hardware Window BackgroundBlurDrawable (G2 curvature)
 *           with an API 33+ AGSL RuntimeShader (convex glass bevel, directional Fresnel specular rim,
 *           bottom-right caustics bounce, subtle chromatic edge dispersion, dome sheen & tint).
 * - Mode 2: True background replacement via BackdropImageDrawable (BitmapShader) or local cached Video layer,
 *           supporting independent Main Panel & Side Dock images with exact 1:1 pan/zoom framing and a
 *           local mirror cache inside GameCube storage so backdrops survive app switches & freezes.
 * - Optional solid or smoothly animated RGB cycling border overlay on dock & main panel.
 */
final class SidebarAppearanceHooks {
    private static final String EDGE_VIEW_CLASS =
            "com.vivo.gameassistant.homegui.sideslide.controlcenter.switches.view.NewEdgeGameModeView";
    private static final String EDGE_SLIDE_CLASS =
            "com.vivo.gameassistant.homegui.sideslide.controlcenter.switches.view.EdgeSlideLayout";
    private static final String EDGE_EXPAND_CLASS =
            "com.vivo.gameassistant.homegui.sideslide.expandpage.window.EdgeExpandPageView";
    private static final String EDGE_DOCK_CLASS =
            "com.vivo.gameassistant.homegui.sideslide.dock.view.EdgeDockView";

    private static final String[] DOCK_IDS = {"edv_edge_dock", "cl_edge_dock"};
    private static final String[] PANEL_IDS = {"fl_decor", "edv_edge_window_panel", "window_panel_root_layout"};
    private static final String[] HIDE_OVERLAY_IDS = {
            "background_non_blur_expand_page", "hotseat_gradient_top", "hotseat_gradient_bottom"
    };
    private static final String[] CLEAR_SURFACE_IDS = {
            "edv_edge_window_panel", "window_panel_root_layout", "game_cube_window_container",
            "title_bar_parent", "layout_dock_view_container", "cl_edge_dock", "edge_dock_scroll"
    };
    private static final String BACKDROP_TAG = "cube_unlocker_video_backdrop";
    private static final long MAX_SYNC_LOCAL_DECODE_BYTES = 8L * 1024L * 1024L;

    private final ClassLoader loader;
    private final RuntimeState state;
    private final DynamicTargets.AppearanceTargets targets;
    private final LiquidGlassControlsHooks liquidControls;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService mediaExecutor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "CubeUnlockerBackdropIO");
        t.setDaemon(true);
        return t;
    });
    private final ExecutorService captureExecutor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "CubeUnlockerLiquidCap");
        t.setDaemon(true);
        return t;
    });
    private final Object mediaLock = new Object();

    private final Set<View> trackedRoots = Collections.synchronizedSet(Collections.newSetFromMap(new WeakHashMap<>()));
    private final Map<View, SavedVisual> savedVisuals = Collections.synchronizedMap(new WeakHashMap<>());
    private final Map<View, BorderOverlayDrawable> borders = Collections.synchronizedMap(new WeakHashMap<>());
    private final Map<View, GlassBlurDrawable> glasses = Collections.synchronizedMap(new WeakHashMap<>());
    private final Map<View, LiquidGlassHighlightOverlay> glassOverlays = Collections.synchronizedMap(new WeakHashMap<>());
    private final Map<View, LiveBackdropCapturer> capturers = Collections.synchronizedMap(new WeakHashMap<>());
    private final Map<View, BackdropImageDrawable> imageDrawables = Collections.synchronizedMap(new WeakHashMap<>());
    private final Map<View, BackdropVideoLayer> videoLayers = Collections.synchronizedMap(new WeakHashMap<>());
    private final Map<View, RoundedOutlineProvider> outlines = Collections.synchronizedMap(new WeakHashMap<>());
    private final Set<ViewGroup> observedContainers = Collections.synchronizedSet(Collections.newSetFromMap(new WeakHashMap<>()));

    private final Set<String> syncingNames = new HashSet<>();
    private final Map<String, Bitmap> rawBitmaps = new HashMap<>();
    private final Map<String, Bitmap> blurredBitmaps = new HashMap<>();

    private volatile AppearanceConfig cachedConfig = AppearanceConfig.DEFAULT;
    private volatile String lastRawJson = "{}";

    private volatile Set<Integer> hideIdSet;
    private volatile Set<Integer> clearIdSet;
    private Method getEdgeStateMethod;

    private static final class SavedVisual {
        final Drawable background;
        final Drawable foreground;
        final int visibility;
        final ViewOutlineProvider outlineProvider;
        final boolean clipToOutline;
        final float elevation;
        boolean hidVisibility;
        boolean changedOutline;
        boolean changedElevation;

        SavedVisual(Drawable background, Drawable foreground, int visibility,
                    ViewOutlineProvider outlineProvider, boolean clipToOutline, float elevation) {
            this.background = background;
            this.foreground = foreground;
            this.visibility = visibility;
            this.outlineProvider = outlineProvider;
            this.clipToOutline = clipToOutline;
            this.elevation = elevation;
        }
    }

    private static final class RoundedOutlineProvider extends ViewOutlineProvider {
        private final float density;
        private volatile int cornerRadiusDp;

        RoundedOutlineProvider(float density, int cornerRadiusDp) {
            this.density = density;
            this.cornerRadiusDp = cornerRadiusDp;
        }

        void setCornerRadiusDp(int dp) {
            this.cornerRadiusDp = dp;
        }

        @Override public void getOutline(View view, Outline outline) {
            int w = view.getWidth();
            int h = view.getHeight();
            if (w <= 0 || h <= 0) return;
            float r = resolveCornerRadius(w, h, density, cornerRadiusDp);
            outline.setRoundRect(0, 0, w, h, r);
        }
    }

    static final class AppearanceConfig {
        static final int DEFAULT_CORNER_RADIUS_DP = 22;
        static final int DEFAULT_BUTTON_OPACITY = 28;
        static final AppearanceConfig DEFAULT = new AppearanceConfig(
                0, 22, 24, DEFAULT_BUTTON_OPACITY, 0, 0xFF12161E, 0xFF1F2B3E, 135,
                false, 3, true, 0xFF4F9CFF, 50, DEFAULT_CORNER_RADIUS_DP,
                "", false, "", false,
                1f, 0f, 0f, 1f, 0f, 0f,
                true, true, 100);

        final int mode;            // 0=default, 1=glass, 2=backdrop
        final int blurRadius;      // 0..100
        final int bgOpacity;       // 0..100
        final int buttonOpacity;   // 0..100 (feature button fill opacity; 0=completely transparent)
        final int tintStyle;       // 0=solid, 1=linear gradient
        final int tintColor1;
        final int tintColor2;
        final int tintAngle;       // 0..360
        final boolean borderEnabled;
        final int borderWidth;     // 1..8
        final boolean borderRgb;
        final int borderColor;
        final int borderSpeed;     // 10..100
        final int cornerRadius;    // 0..32 dp (shared by main panel & side dock)
        final String mediaName;
        final boolean mediaVideo;
        final String dockMediaName;
        final boolean dockMediaVideo;
        final float mainScale;     // 1.0..4.0
        final float mainOffsetX;   // -1.0..1.0
        final float mainOffsetY;   // -1.0..1.0
        final float dockScale;     // 1.0..4.0
        final float dockOffsetX;   // -1.0..1.0
        final float dockOffsetY;   // -1.0..1.0
        final boolean mediaMute;
        final boolean mediaLoop;
        final int mediaBrightness; // 30..150

        AppearanceConfig(int mode, int blurRadius, int bgOpacity, int buttonOpacity, int tintStyle, int tintColor1, int tintColor2,
                         int tintAngle, boolean borderEnabled, int borderWidth, boolean borderRgb, int borderColor,
                         int borderSpeed, int cornerRadius, String mediaName, boolean mediaVideo, String dockMediaName,
                         boolean dockMediaVideo, float mainScale, float mainOffsetX, float mainOffsetY,
                         float dockScale, float dockOffsetX, float dockOffsetY,
                         boolean mediaMute, boolean mediaLoop, int mediaBrightness) {
            this.mode = mode;
            this.blurRadius = clamp(blurRadius, 0, 100);
            this.bgOpacity = clamp(bgOpacity, 0, 100);
            this.buttonOpacity = clamp(buttonOpacity, 0, 100);
            this.tintStyle = tintStyle == 1 ? 1 : 0;
            this.tintColor1 = tintColor1;
            this.tintColor2 = tintColor2;
            this.tintAngle = ((tintAngle % 360) + 360) % 360;
            this.borderEnabled = borderEnabled;
            this.borderWidth = clamp(borderWidth, 1, 8);
            this.borderRgb = borderRgb;
            this.borderColor = borderColor;
            this.borderSpeed = clamp(borderSpeed, 10, 100);
            this.cornerRadius = clamp(cornerRadius, 0, 32);
            this.mediaName = mediaName == null ? "" : mediaName;
            this.mediaVideo = mediaVideo;
            this.dockMediaName = dockMediaName == null ? "" : dockMediaName;
            this.dockMediaVideo = dockMediaVideo;
            this.mainScale = clampF(mainScale, 1f, 4f);
            this.mainOffsetX = clampF(mainOffsetX, -1f, 1f);
            this.mainOffsetY = clampF(mainOffsetY, -1f, 1f);
            this.dockScale = clampF(dockScale, 1f, 4f);
            this.dockOffsetX = clampF(dockOffsetX, -1f, 1f);
            this.dockOffsetY = clampF(dockOffsetY, -1f, 1f);
            this.mediaMute = mediaMute;
            this.mediaLoop = mediaLoop;
            this.mediaBrightness = clamp(mediaBrightness, 30, 150);
        }

        String mediaNameFor(boolean isDock) {
            if (isDock && BackdropProvider.isValidFileName(dockMediaName)) return dockMediaName;
            return mediaName;
        }

        boolean isVideoFor(boolean isDock) {
            if (isDock && BackdropProvider.isValidFileName(dockMediaName)) return dockMediaVideo;
            return mediaVideo;
        }

        float scaleFor(boolean isDock) { return isDock ? dockScale : mainScale; }
        float offsetXFor(boolean isDock) { return isDock ? dockOffsetX : mainOffsetX; }
        float offsetYFor(boolean isDock) { return isDock ? dockOffsetY : mainOffsetY; }

        boolean hasAnyValidMedia() {
            return BackdropProvider.isValidFileName(mediaName) || BackdropProvider.isValidFileName(dockMediaName);
        }

        boolean usesCustomSurface() {
            return mode == 1 || (mode == 2 && hasAnyValidMedia());
        }

        boolean usesCustomSurfaceFor(boolean isDock) {
            return mode == 1 || (mode == 2 && BackdropProvider.isValidFileName(mediaNameFor(isDock)));
        }

        boolean isActive() {
            return usesCustomSurface() || borderEnabled
                    || cornerRadius != DEFAULT_CORNER_RADIUS_DP
                    || buttonOpacity != DEFAULT_BUTTON_OPACITY;
        }

        static AppearanceConfig parse(String raw) {
            if (raw == null || raw.isEmpty() || "{}".equals(raw)) return DEFAULT;
            try {
                JSONObject j = new JSONObject(raw);
                return new AppearanceConfig(
                        clamp(j.optInt("mode", 0), 0, 2),
                        j.optInt("blur_radius", 36),
                        j.optInt("bg_opacity", 55),
                        j.optInt("button_opacity", DEFAULT_BUTTON_OPACITY),
                        j.optInt("tint_style", 0),
                        j.optInt("tint_color1", 0xFF12161E),
                        j.optInt("tint_color2", 0xFF1F2B3E),
                        j.optInt("tint_angle", 135),
                        j.optBoolean("border_enabled", false),
                        j.optInt("border_width", 3),
                        j.optBoolean("border_rgb", true),
                        j.optInt("border_color", 0xFF4F9CFF),
                        j.optInt("border_speed", 50),
                        j.optInt("corner_radius", DEFAULT_CORNER_RADIUS_DP),
                        j.optString("media_name", ""),
                        j.optBoolean("media_video", false),
                        j.optString("dock_media_name", ""),
                        j.optBoolean("dock_media_video", false),
                        optFloat(j, "main_scale", 1f),
                        optFloat(j, "main_offset_x", 0f),
                        optFloat(j, "main_offset_y", 0f),
                        optFloat(j, "dock_scale", 1f),
                        optFloat(j, "dock_offset_x", 0f),
                        optFloat(j, "dock_offset_y", 0f),
                        j.optBoolean("media_mute", true),
                        j.optBoolean("media_loop", true),
                        j.optInt("media_brightness", 100));
            } catch (Throwable ignored) {
                return DEFAULT;
            }
        }

        private static float optFloat(JSONObject j, String key, float def) {
            double d = j.optDouble(key, def);
            return Double.isFinite(d) ? (float) d : def;
        }

        private static int clamp(int v, int lo, int hi) {
            return Math.max(lo, Math.min(hi, v));
        }

        private static float clampF(float v, float lo, float hi) {
            return Float.isFinite(v) ? Math.max(lo, Math.min(hi, v)) : lo;
        }
    }

    private SidebarAppearanceHooks(ClassLoader loader, RuntimeState state, DynamicTargets.AppearanceTargets targets) {
        this.loader = loader;
        this.state = state;
        this.targets = targets;
        this.liquidControls = new LiquidGlassControlsHooks(loader);
    }

    static void install(ClassLoader loader, RuntimeState state, DynamicTargets.GameCubeTargets targets) {
        DynamicTargets.AppearanceTargets appear = targets != null ? targets.appearance : null;
        new SidebarAppearanceHooks(loader, state, appear).applyHooks();
    }

    private AppearanceConfig config() {
        String raw = state.appearanceJson();
        if (!raw.equals(lastRawJson)) {
            lastRawJson = raw;
            cachedConfig = AppearanceConfig.parse(raw);
        }
        return cachedConfig;
    }

    private void applyHooks() {
        try {
            Class<?> slideCls = XposedHelpers.findClass(EDGE_SLIDE_CLASS, loader);
            getEdgeStateMethod = XposedHelpers.findMethodExactIfExists(slideCls, "getState");
        } catch (Throwable ignored) { }

        // Ensure hardware acceleration on GameCube sidebar window when glass blur or backdrop is active.
        try {
            Class<?> wmg = Class.forName("android.view.WindowManagerGlobal", false, null);
            for (Method m : wmg.getDeclaredMethods()) {
                String name = m.getName();
                if (("addView".equals(name) || "updateViewLayout".equals(name)) && m.getParameterTypes().length >= 2) {
                    XposedBridge.hookMethod(m, new XC_MethodHook() {
                        @Override protected void beforeHookedMethod(MethodHookParam p) {
                            AppearanceConfig cfg = config();
                            if (!cfg.isActive()) return;
                            if (p.args[0] instanceof View && EDGE_VIEW_CLASS.equals(p.args[0].getClass().getName())
                                    && p.args[1] instanceof WindowManager.LayoutParams) {
                                WindowManager.LayoutParams lp = (WindowManager.LayoutParams) p.args[1];
                                lp.flags |= WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED;
                                if (cfg.mode == 1) {
                                    lp.format = PixelFormat.TRANSLUCENT;
                                }
                            }
                        }
                    });
                }
            }
        } catch (Throwable ignored) { }

        // Hook NewEdgeGameModeView lifecycle, layout rebuilds (mode/orientation), expand, and bg resets.
        try {
            Class<?> edgeCls = XposedHelpers.findClass(EDGE_VIEW_CLASS, loader);
            XposedHelpers.findAndHookMethod(edgeCls, "onAttachedToWindow", new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    if (p.thisObject instanceof View) {
                        View root = (View) p.thisObject;
                        trackedRoots.add(root);
                        if (config().isActive()) applyToRoot(root);
                    }
                }
            });
            XposedHelpers.findAndHookMethod(edgeCls, "onDetachedFromWindow", new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam p) {
                    if (p.thisObject instanceof View) {
                        View root = (View) p.thisObject;
                        setRootExpanded(root, false);
                        trackedRoots.remove(root);
                    }
                }
            });
            hookQuiet(edgeCls, "setContainerBgColor", new Class<?>[]{int.class}, new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    if (config().isActive() && p.thisObject instanceof View) {
                        applyToRoot((View) p.thisObject);
                    }
                }
            });
            // Hook orientation/mode rebuild (j(EdgeMode, boolean) calls removeAllViews(); S();)
            try {
                Class<?> edgeModeCls = XposedHelpers.findClass(EDGE_SLIDE_CLASS + "$EdgeMode", loader);
                hookQuiet(edgeCls, "j", new Class<?>[]{edgeModeCls, boolean.class}, new XC_MethodHook() {
                    @Override protected void afterHookedMethod(MethodHookParam p) {
                        if (config().isActive() && p.thisObject instanceof View) {
                            View root = (View) p.thisObject;
                            trackedRoots.add(root);
                            applyToRoot(root);
                        }
                    }
                });
            } catch (Throwable ignored) { }
            // Hook onExpanded(int) to re-strip any newly inflated panels after swipe-out.
            hookQuiet(edgeCls, "u", new Class<?>[]{int.class}, new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    if (config().isActive() && p.thisObject instanceof View) {
                        View root = (View) p.thisObject;
                        applyToRoot(root);
                        root.post(() -> {
                            if (root.isAttachedToWindow() && config().isActive()) applyToRoot(root);
                        });
                    }
                }
            });
        } catch (Throwable t) {
            GameUnlock.log("APPEARANCE_EDGE_MISS " + t.getClass().getSimpleName());
            return;
        }

        // Hook EdgeExpandPageView constructors & repaint method directly so newly pushed sub-panels
        // (Performance, Tools, Voice, GPU, etc.) have their #F2202020 foreground stripped BEFORE first draw!
        try {
            Class<?> expandCls = XposedHelpers.findClass(EDGE_EXPAND_CLASS, loader);
            XposedBridge.hookAllConstructors(expandCls, new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    if (p.thisObject instanceof View && config().usesCustomSurfaceFor(false)) {
                        stripSubtree((View) p.thisObject, null);
                    }
                }
            });
            if (targets != null && targets.expandPageRepaintMethod != null) {
                hookQuiet(expandCls, targets.expandPageRepaintMethod, new Class<?>[0], new XC_MethodHook() {
                    @Override protected void afterHookedMethod(MethodHookParam p) {
                        if (p.thisObject instanceof View && config().usesCustomSurfaceFor(false)) {
                            View expandView = (View) p.thisObject;
                            stripSubtree(expandView, null);
                            View root = findEdgeRoot(expandView);
                            if (root != null) applyToRoot(root);
                        }
                    }
                });
            }
        } catch (Throwable ignored) { }

        // Hook EdgeSlideLayout.setState to pause/resume video backdrop & RGB border when collapsed.
        try {
            Class<?> slideCls = XposedHelpers.findClass(EDGE_SLIDE_CLASS, loader);
            Class<?> stateEnum = XposedHelpers.findClass(EDGE_SLIDE_CLASS + "$EdgeState", loader);
            XposedHelpers.findAndHookMethod(slideCls, "setState", stateEnum, new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    if (!config().isActive() || !(p.thisObject instanceof View)) return;
                    View root = findEdgeRoot((View) p.thisObject);
                    if (root == null) return;
                    boolean expanded = isExpanded(p.args[0]);
                    setRootExpanded(root, expanded);
                    if (expanded) {
                        applyToRoot(root);
                        root.post(() -> {
                            if (root.isAttachedToWindow() && config().isActive()) applyToRoot(root);
                        });
                    }
                }
            });
        } catch (Throwable ignored) { }

        // Hook dynamic repaint methods so GameCube themes cannot paint solid backgrounds back over ours.
        if (targets != null) {
            if (targets.dockRepaintMethod != null) {
                hookRepaint(EDGE_DOCK_CLASS, targets.dockRepaintMethod, View.class);
            }
            if (targets.basePanelBgClass != null && targets.basePanelBgMethod != null) {
                try {
                    Class<?> expandCls = XposedHelpers.findClass(EDGE_EXPAND_CLASS, loader);
                    hookRepaint(targets.basePanelBgClass, targets.basePanelBgMethod, View.class, expandCls, int.class);
                } catch (Throwable ignored) { }
            }
            if (targets.baseDockThemeClass != null && targets.baseDockThemeField != null && targets.baseDockThemeMethod != null) {
                try {
                    Class<?> cls = XposedHelpers.findClass(targets.baseDockThemeClass, loader);
                    final Field viewField = XposedHelpers.findField(cls, targets.baseDockThemeField);
                    viewField.setAccessible(true);
                    XposedHelpers.findAndHookMethod(cls, targets.baseDockThemeMethod, Drawable.class, new XC_MethodHook() {
                        @Override protected void afterHookedMethod(MethodHookParam p) {
                            if (!config().isActive()) return;
                            try {
                                Object v = viewField.get(p.thisObject);
                                if (v instanceof View) {
                                    View root = findEdgeRoot((View) v);
                                    if (root != null) applyToRoot(root);
                                }
                            } catch (Throwable ignored) { }
                        }
                    });
                } catch (Throwable ignored) { }
            }
        }

        // Prefetch both main & dock backdrops into GameCube's local cache immediately when config arrives!
        state.addChangeListener(() -> {
            AppearanceConfig cfg = config();
            liquidControls.setState(cfg.mode == 1, cfg.usesCustomSurface(), cfg.buttonOpacity);
            Context ctx = state.appContext();
            if (ctx != null && cfg.mode == 2 && cfg.hasAnyValidMedia()) {
                pruneMemoryCaches(cfg);
                if (BackdropProvider.isValidFileName(cfg.mediaName)) {
                    scheduleMediaSync(ctx, cfg.mediaName, cfg.mediaVideo, cfg);
                }
                if (BackdropProvider.isValidFileName(cfg.dockMediaName)
                        && !cfg.dockMediaName.equals(cfg.mediaName)) {
                    scheduleMediaSync(ctx, cfg.dockMediaName, cfg.dockMediaVideo, cfg);
                }
            } else if (cfg.mode != 2) {
                clearInMemoryBitmaps();
            }
            main.post(this::reapplyAll);
        });
        AppearanceConfig initCfg = config();
        liquidControls.setState(initCfg.mode == 1, initCfg.usesCustomSurface(), initCfg.buttonOpacity);
        liquidControls.installHooks();
        GameUnlock.log("APPEARANCE_HOOKS_READY");
    }

    private void hookQuiet(Class<?> cls, String methodName, Class<?>[] params, XC_MethodHook cb) {
        try {
            Method m = XposedHelpers.findMethodExactIfExists(cls, methodName, (Object[]) params);
            if (m != null) XposedBridge.hookMethod(m, cb);
        } catch (Throwable ignored) { }
    }

    private void hookRepaint(String clsName, String methodName, Class<?>... params) {
        try {
            Class<?> cls = XposedHelpers.findClass(clsName, loader);
            Method m = XposedHelpers.findMethodExact(cls, methodName, params);
            XposedBridge.hookMethod(m, new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    if (!config().isActive()) return;
                    View v = p.thisObject instanceof View ? (View) p.thisObject : null;
                    if (v == null && p.args.length > 0 && p.args[0] instanceof View) v = (View) p.args[0];
                    if (v != null) {
                        View root = findEdgeRoot(v);
                        if (root != null) applyToRoot(root);
                    }
                }
            });
        } catch (Throwable ignored) { }
    }

    private void reapplyAll() {
        AppearanceConfig cfg = config();
        View[] roots;
        synchronized (trackedRoots) {
            roots = trackedRoots.toArray(new View[0]);
        }
        for (View root : roots) {
            if (root == null) continue;
            if (cfg.isActive()) {
                if (root.isAttachedToWindow()) applyToRoot(root);
            } else {
                restoreRoot(root);
            }
        }
    }

    private void applyToRoot(View root) {
        AppearanceConfig cfg = config();
        if (!cfg.isActive()) {
            restoreRoot(root);
            return;
        }
        boolean expanded = isRootExpanded(root);
        View dock = findFirstByIds(root, DOCK_IDS);
        View panel = findFirstByIds(root, PANEL_IDS);
        LiveBackdropCapturer capturer = null;
        if (cfg.mode == 1 && Build.VERSION.SDK_INT >= 33) {
            capturer = ensureCapturer(root);
            capturer.setSurfaces(dock, panel);
            capturer.setActive(expanded && root.isAttachedToWindow());
        } else {
            stopCapturer(root);
        }
        if (dock != null) applySurface(dock, true, cfg, expanded, capturer);
        if (panel != null) applySurface(panel, false, cfg, expanded, capturer);
        liquidControls.applyToRoot(root, cfg.mode == 1, cfg.usesCustomSurface(), cfg.buttonOpacity, capturer);
    }

    private LiveBackdropCapturer ensureCapturer(View root) {
        LiveBackdropCapturer cap = capturers.get(root);
        if (cap == null) {
            cap = new LiveBackdropCapturer(root, main, captureExecutor, () -> {
                View dock = findFirstByIds(root, DOCK_IDS);
                View panel = findFirstByIds(root, PANEL_IDS);
                if (dock != null) {
                    GlassBlurDrawable g = glasses.get(dock);
                    if (g != null) g.invalidateSelf();
                }
                if (panel != null) {
                    GlassBlurDrawable g = glasses.get(panel);
                    if (g != null) g.invalidateSelf();
                }
                liquidControls.invalidateLiveRefractors();
            });
            capturers.put(root, cap);
        }
        return cap;
    }

    private void stopCapturer(View root) {
        LiveBackdropCapturer cap = capturers.remove(root);
        if (cap != null) cap.release();
    }

    private void applySurface(View surface, boolean isDock, AppearanceConfig cfg, boolean expanded, LiveBackdropCapturer capturer) {
        if (surface instanceof ViewGroup) {
            ensureHierarchyObserver((ViewGroup) surface, isDock);
            if (!isDock) {
                int expandId = surface.getResources().getIdentifier("edv_edge_window_panel", "id", "com.vivo.gamecube");
                if (expandId != 0) {
                    View expand = surface.findViewById(expandId);
                    if (expand instanceof ViewGroup) ensureHierarchyObserver((ViewGroup) expand, false);
                }
            }
        }

        String slotMedia = cfg.mediaNameFor(isDock);
        boolean slotVideo = cfg.isVideoFor(isDock);

        // 1. Hardware rounded outline clipping so scrolling app icons & subviews NEVER poke outside the border!
        applySurfaceOutline(surface, cfg);

        // 2. Liquid Glass / Blur / Backdrop background
        if (cfg.mode == 1) {
            removeVideoBackdrop(surface);
            removeImageBackdrop(surface);
            stripSubtree(surface, surface);
            SavedVisual saved = rememberOriginalVisual(surface);
            saved.changedElevation = true;
            surface.setElevation(12f * surface.getResources().getDisplayMetrics().density);
            GlassBlurDrawable glass = glasses.get(surface);
            if (glass == null) {
                glass = new GlassBlurDrawable(surface, isDock);
                glasses.put(surface, glass);
            }
            glass.setCapturer(capturer);
            glass.update(cfg);
            if (surface.getBackground() != glass) {
                surface.setBackground(glass);
            }
            surface.setForeground(null);

            // Foreground Apple Fresnel specular highlight + inner glass bevel in surface.getOverlay() (above all children!)
            LiquidGlassHighlightOverlay highlight = glassOverlays.get(surface);
            if (highlight == null) {
                highlight = new LiquidGlassHighlightOverlay(surface);
                glassOverlays.put(surface, highlight);
                surface.getOverlay().add(highlight);
                surface.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
                    LiquidGlassHighlightOverlay ov = glassOverlays.get(v);
                    if (ov != null) ov.setBounds(0, 0, r - l, b - t);
                });
            }
            highlight.setBounds(0, 0, surface.getWidth(), surface.getHeight());
            highlight.update(cfg);
        } else if (cfg.mode == 2 && BackdropProvider.isValidFileName(slotMedia)) {
            removeGlass(surface);
            if (!slotVideo) {
                removeVideoBackdrop(surface);
                Bitmap bmp = resolveBackdropBitmap(surface.getContext(), slotMedia, cfg);
                if (bmp != null) {
                    stripSubtree(surface, surface);
                    BackdropImageDrawable bg = imageDrawables.get(surface);
                    if (bg == null) {
                        bg = new BackdropImageDrawable(surface);
                        imageDrawables.put(surface, bg);
                    }
                    bg.update(bmp, cfg, cfg.scaleFor(isDock), cfg.offsetXFor(isDock), cfg.offsetYFor(isDock));
                    if (surface.getBackground() != bg) {
                        rememberOriginalVisual(surface);
                        surface.setBackground(bg);
                    }
                    surface.setForeground(null);
                }
                // If bmp == null (still mirroring asynchronously), keep existing background instead of turning transparent!
            } else {
                removeImageBackdrop(surface);
                File localVideo = resolveLocalMediaIfReady(surface.getContext(), slotMedia, true, cfg);
                if (localVideo != null && localVideo.isFile() && localVideo.length() > 0) {
                    stripSubtree(surface, surface);
                    rememberOriginalVisual(surface);
                    surface.setBackgroundColor(Color.TRANSPARENT);
                    surface.setForeground(null);
                    applyVideoBackdrop(surface, localVideo, cfg, expanded);
                }
            }
        } else {
            removeGlass(surface);
            removeImageBackdrop(surface);
            removeVideoBackdrop(surface);
            restoreBackgroundOnlyUnder(surface);
        }

        // 3. Border overlay
        if (cfg.borderEnabled) {
            BorderOverlayDrawable border = borders.get(surface);
            if (border == null) {
                border = new BorderOverlayDrawable(surface);
                borders.put(surface, border);
                surface.getOverlay().add(border);
                surface.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
                    BorderOverlayDrawable bd = borders.get(v);
                    if (bd != null) bd.setBounds(0, 0, r - l, b - t);
                });
            }
            border.setBounds(0, 0, surface.getWidth(), surface.getHeight());
            border.update(cfg, expanded);
        } else {
            removeBorder(surface);
        }
    }

    private void applySurfaceOutline(View surface, AppearanceConfig cfg) {
        SavedVisual saved = rememberOriginalVisual(surface);
        saved.changedOutline = true;
        RoundedOutlineProvider provider = outlines.get(surface);
        if (provider == null) {
            provider = new RoundedOutlineProvider(surface.getResources().getDisplayMetrics().density, cfg.cornerRadius);
            outlines.put(surface, provider);
        } else {
            provider.setCornerRadiusDp(cfg.cornerRadius);
        }
        if (surface.getOutlineProvider() != provider) {
            surface.setOutlineProvider(provider);
        }
        if (!surface.getClipToOutline()) {
            surface.setClipToOutline(true);
        }
        if (surface instanceof ViewGroup) {
            ((ViewGroup) surface).setClipChildren(true);
        }
        surface.invalidateOutline();
    }

    private void restoreBackgroundOnlyUnder(View surface) {
        SavedVisual saved = savedVisuals.get(surface);
        if (saved != null) {
            Drawable cur = surface.getBackground();
            if (!(cur instanceof GlassBlurDrawable) && !(cur instanceof BackdropImageDrawable)) {
                surface.setBackground(saved.background);
            }
            surface.setForeground(saved.foreground);
        }
        if (surface instanceof ViewGroup) {
            ViewGroup vg = (ViewGroup) surface;
            for (int i = 0; i < vg.getChildCount(); i++) {
                restoreVisualsRecursive(vg.getChildAt(i), 1);
            }
        }
    }

    private void ensureHierarchyObserver(ViewGroup vg, final boolean isDock) {
        if (!observedContainers.add(vg)) return;
        vg.setOnHierarchyChangeListener(new ViewGroup.OnHierarchyChangeListener() {
            @Override public void onChildViewAdded(View parent, View child) {
                if (child == null || BACKDROP_TAG.equals(child.getTag())) return;
                AppearanceConfig cfg = config();
                if (cfg.usesCustomSurfaceFor(isDock)) {
                    stripSubtree(child, null);
                }
                if (cfg.mode == 1 || cfg.usesCustomSurface() || cfg.buttonOpacity != AppearanceConfig.DEFAULT_BUTTON_OPACITY) {
                    liquidControls.onSubtreeAdded(child);
                }
            }

            @Override public void onChildViewRemoved(View parent, View child) { }
        });
    }

    private void applyVideoBackdrop(View surface, File localFile, AppearanceConfig cfg, boolean expanded) {
        if (!(surface instanceof ViewGroup)) return;
        ViewGroup vg = (ViewGroup) surface;
        BackdropVideoLayer layer = videoLayers.get(surface);
        if (layer == null || layer.getParent() != vg) {
            removeVideoBackdrop(surface);
            layer = new BackdropVideoLayer(vg.getContext());
            layer.setTag(BACKDROP_TAG);
            videoLayers.put(surface, layer);
            ViewGroup.LayoutParams lp = vg instanceof FrameLayout
                    ? new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                    : new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
            vg.addView(layer, 0, lp);
        } else if (vg.indexOfChild(layer) > 0) {
            vg.removeView(layer);
            vg.addView(layer, 0);
        }
        layer.bind(localFile, cfg, expanded);
    }

    private void removeVideoBackdrop(View surface) {
        BackdropVideoLayer layer = videoLayers.remove(surface);
        if (layer != null) {
            layer.release();
            if (layer.getParent() instanceof ViewGroup) {
                ((ViewGroup) layer.getParent()).removeView(layer);
            }
        }
    }

    private void removeImageBackdrop(View surface) {
        BackdropImageDrawable bg = imageDrawables.remove(surface);
        if (bg != null && surface.getBackground() == bg) {
            SavedVisual saved = savedVisuals.get(surface);
            if (saved != null) {
                surface.setBackground(saved.background);
                surface.setForeground(saved.foreground);
            } else {
                surface.setBackground(null);
            }
        }
    }

    private void removeGlass(View surface) {
        LiquidGlassHighlightOverlay highlight = glassOverlays.remove(surface);
        if (highlight != null) {
            surface.getOverlay().remove(highlight);
        }
        GlassBlurDrawable glass = glasses.remove(surface);
        if (glass != null) {
            glass.release();
            SavedVisual saved = savedVisuals.get(surface);
            if (saved != null && saved.changedElevation) {
                surface.setElevation(saved.elevation);
                saved.changedElevation = false;
            }
            if (surface.getBackground() == glass) {
                if (saved != null) {
                    surface.setBackground(saved.background);
                    surface.setForeground(saved.foreground);
                } else {
                    surface.setBackground(null);
                }
            }
        }
    }

    private void removeBorder(View surface) {
        BorderOverlayDrawable border = borders.remove(surface);
        if (border != null) {
            border.stop();
            surface.getOverlay().remove(border);
        }
    }

    private void restoreRoot(View root) {
        stopCapturer(root);
        liquidControls.applyToRoot(root, false, false, 100, null);
        View dock = findFirstByIds(root, DOCK_IDS);
        View panel = findFirstByIds(root, PANEL_IDS);
        if (dock != null) {
            removeGlass(dock);
            removeImageBackdrop(dock);
            removeVideoBackdrop(dock);
            removeBorder(dock);
            restoreVisualsRecursive(dock, 0);
        }
        if (panel != null) {
            removeGlass(panel);
            removeImageBackdrop(panel);
            removeVideoBackdrop(panel);
            removeBorder(panel);
            restoreVisualsRecursive(panel, 0);
        }
    }

    private void setRootExpanded(View root, boolean expanded) {
        LiveBackdropCapturer cap = capturers.get(root);
        if (cap != null) {
            cap.setActive(expanded && config().mode == 1 && root.isAttachedToWindow());
        }
        View dock = findFirstByIds(root, DOCK_IDS);
        View panel = findFirstByIds(root, PANEL_IDS);
        for (View s : new View[]{dock, panel}) {
            if (s == null) continue;
            BorderOverlayDrawable b = borders.get(s);
            if (b != null) b.setActive(expanded);
            BackdropVideoLayer v = videoLayers.get(s);
            if (v != null) v.setPlaying(expanded);
        }
    }

    private SavedVisual rememberOriginalVisual(View v) {
        SavedVisual existing = savedVisuals.get(v);
        if (existing != null) return existing;
        Drawable bg = v.getBackground();
        if (bg instanceof GlassBlurDrawable || bg instanceof BackdropImageDrawable) bg = null;
        SavedVisual saved = new SavedVisual(bg, v.getForeground(), v.getVisibility(),
                v.getOutlineProvider(), v.getClipToOutline(), v.getElevation());
        savedVisuals.put(v, saved);
        return saved;
    }

    private void ensureIdSets(Resources res) {
        if (hideIdSet != null && clearIdSet != null) return;
        Set<Integer> hides = new HashSet<>();
        for (String name : HIDE_OVERLAY_IDS) {
            int id = res.getIdentifier(name, "id", "com.vivo.gamecube");
            if (id != 0) hides.add(id);
        }
        Set<Integer> clears = new HashSet<>();
        for (String name : CLEAR_SURFACE_IDS) {
            int id = res.getIdentifier(name, "id", "com.vivo.gamecube");
            if (id != 0) clears.add(id);
        }
        hideIdSet = hides;
        clearIdSet = clears;
    }

    private void stripSubtree(View root, View skipSelf) {
        if (root == null) return;
        ensureIdSets(root.getResources());
        stripSubtreeDfs(root, skipSelf, 0);
    }

    private void stripSubtreeDfs(View v, View skipSelf, int depth) {
        if (v == null || depth > 16 || BACKDROP_TAG.equals(v.getTag())) return;
        if (v != skipSelf) {
            int id = v.getId();
            String clsName = v.getClass().getName();
            boolean shouldHide = (hideIdSet != null && hideIdSet.contains(id))
                    || "GradientMaskView".equals(v.getClass().getSimpleName());
            boolean shouldClear = shouldHide
                    || (clearIdSet != null && clearIdSet.contains(id))
                    || EDGE_EXPAND_CLASS.equals(clsName);
            if (shouldClear) {
                SavedVisual saved = rememberOriginalVisual(v);
                if (v.getBackground() != null) v.setBackground(null);
                if (v.getForeground() != null) v.setForeground(null);
                if (shouldHide && v.getVisibility() != View.GONE) {
                    saved.hidVisibility = true;
                    v.setVisibility(View.GONE);
                }
            }
        }
        if (v instanceof ViewGroup) {
            ViewGroup vg = (ViewGroup) v;
            int count = vg.getChildCount();
            for (int i = 0; i < count; i++) {
                stripSubtreeDfs(vg.getChildAt(i), skipSelf, depth + 1);
            }
        }
    }

    private void restoreVisualsRecursive(View v, int depth) {
        if (v == null || depth > 16 || BACKDROP_TAG.equals(v.getTag())) return;
        SavedVisual saved = savedVisuals.remove(v);
        outlines.remove(v);
        if (saved != null) {
            Drawable cur = v.getBackground();
            if (!(cur instanceof GlassBlurDrawable) && !(cur instanceof BackdropImageDrawable)) {
                v.setBackground(saved.background);
            }
            v.setForeground(saved.foreground);
            if (saved.hidVisibility) {
                v.setVisibility(saved.visibility);
            }
            if (saved.changedOutline) {
                v.setOutlineProvider(saved.outlineProvider);
                v.setClipToOutline(saved.clipToOutline);
                v.invalidateOutline();
            }
            if (saved.changedElevation) {
                v.setElevation(saved.elevation);
            }
        }
        if (v instanceof ViewGroup) {
            ViewGroup vg = (ViewGroup) v;
            int count = vg.getChildCount();
            for (int i = 0; i < count; i++) {
                restoreVisualsRecursive(vg.getChildAt(i), depth + 1);
            }
        }
    }

    // ---- Dual-slot local media cache inside GameCube storage + in-memory Bitmap cache ----

    private File localMediaDir(Context ctx) {
        Context base = ctx.getApplicationContext();
        if (base == null) base = ctx;
        File dir = new File(base.createDeviceProtectedStorageContext().getCacheDir(), "vgu_backdrop");
        if (!dir.exists()) dir.mkdirs();
        return dir;
    }

    private File localMediaFile(Context ctx, String fileName) {
        return new File(localMediaDir(ctx), fileName);
    }

    private File resolveLocalMediaIfReady(Context ctx, String fileName, boolean isVideo, AppearanceConfig cfg) {
        if (!BackdropProvider.isValidFileName(fileName)) return null;
        File local = localMediaFile(ctx, fileName);
        if (local.isFile() && local.length() > 0) return local;
        scheduleMediaSync(ctx, fileName, isVideo, cfg);
        return null;
    }

    private Bitmap resolveBackdropBitmap(Context ctx, String fileName, AppearanceConfig cfg) {
        if (!BackdropProvider.isValidFileName(fileName)) return null;
        String blurKey = fileName + ":" + cfg.blurRadius;
        synchronized (mediaLock) {
            Bitmap cached = blurredBitmaps.get(blurKey);
            if (cached != null) return cached;
        }
        Bitmap raw;
        synchronized (mediaLock) {
            raw = rawBitmaps.get(fileName);
        }
        if (raw == null) {
            File local = localMediaFile(ctx, fileName);
            if (local.isFile() && local.length() > 0 && local.length() <= MAX_SYNC_LOCAL_DECODE_BYTES) {
                raw = decodeBitmapFromFile(local);
                if (raw != null) {
                    synchronized (mediaLock) {
                        rawBitmaps.put(fileName, raw);
                    }
                }
            }
        }
        if (raw == null) {
            scheduleMediaSync(ctx, fileName, false, cfg);
            return null;
        }
        Bitmap out = cfg.blurRadius > 0 ? blurBitmap(raw, cfg.blurRadius) : raw;
        synchronized (mediaLock) {
            blurredBitmaps.put(blurKey, out);
        }
        return out;
    }

    private void pruneMemoryCaches(AppearanceConfig cfg) {
        synchronized (mediaLock) {
            Iterator<String> rawIt = rawBitmaps.keySet().iterator();
            while (rawIt.hasNext()) {
                String k = rawIt.next();
                if (!k.equals(cfg.mediaName) && !k.equals(cfg.dockMediaName)) rawIt.remove();
            }
            String keepMainBlur = cfg.mediaName + ":" + cfg.blurRadius;
            String keepDockBlur = cfg.dockMediaName + ":" + cfg.blurRadius;
            Iterator<String> blurIt = blurredBitmaps.keySet().iterator();
            while (blurIt.hasNext()) {
                String k = blurIt.next();
                if (!k.equals(keepMainBlur) && !k.equals(keepDockBlur)) blurIt.remove();
            }
        }
    }

    private void clearInMemoryBitmaps() {
        synchronized (mediaLock) {
            rawBitmaps.clear();
            blurredBitmaps.clear();
        }
    }

    private void scheduleMediaSync(Context ctx, String fileName, boolean isVideo, AppearanceConfig cfg) {
        if (ctx == null || !BackdropProvider.isValidFileName(fileName)) return;
        final Context appCtx = ctx.getApplicationContext() != null ? ctx.getApplicationContext() : ctx;
        final int blur = cfg.blurRadius;
        final String keepMain = cfg.mediaName;
        final String keepDock = cfg.dockMediaName;
        synchronized (mediaLock) {
            if (!syncingNames.add(fileName)) return;
        }
        mediaExecutor.execute(() -> {
            try {
                File local = mirrorFromProvider(appCtx, fileName, keepMain, keepDock);
                if (local != null && local.isFile() && local.length() > 0) {
                    if (!isVideo) {
                        Bitmap decoded = decodeBitmapFromFile(local);
                        if (decoded != null) {
                            Bitmap out = blur > 0 ? blurBitmap(decoded, blur) : decoded;
                            synchronized (mediaLock) {
                                rawBitmaps.put(fileName, decoded);
                                blurredBitmaps.put(fileName + ":" + blur, out);
                            }
                        }
                    }
                    main.post(this::reapplyAll);
                }
            } catch (Throwable t) {
                GameUnlock.log("BACKDROP_SYNC_ERR " + t.getClass().getSimpleName() + ": " + t.getMessage());
            } finally {
                synchronized (mediaLock) {
                    syncingNames.remove(fileName);
                }
            }
        });
    }

    private File mirrorFromProvider(Context ctx, String fileName, String keepMain, String keepDock) {
        File dir = localMediaDir(ctx);
        File target = new File(dir, fileName);
        if (target.isFile() && target.length() > 0) return target;
        File tmp = new File(dir, fileName + ".tmp");
        Uri uri = BackdropProvider.uriFor(fileName);
        try (ParcelFileDescriptor pfd = ctx.getContentResolver().openFileDescriptor(uri, "r")) {
            if (pfd == null) return null;
            try (FileInputStream in = new FileInputStream(pfd.getFileDescriptor());
                 FileOutputStream out = new FileOutputStream(tmp)) {
                byte[] buf = new byte[32768];
                int n;
                long total = 0;
                while ((n = in.read(buf)) >= 0) {
                    if (n == 0) continue;
                    total += n;
                    if (total > 42L * 1024L * 1024L) {
                        tmp.delete();
                        return null;
                    }
                    out.write(buf, 0, n);
                }
                out.flush();
            }
            if (!tmp.renameTo(target)) {
                tmp.delete();
                return null;
            }
            // Keep both active slot files (main + dock), clean up older stale files.
            File[] siblings = dir.listFiles();
            if (siblings != null) {
                for (File f : siblings) {
                    String name = f.getName();
                    if (!name.equals(fileName) && !name.equals(keepMain) && !name.equals(keepDock)
                            && !name.endsWith(".tmp")) {
                        f.delete();
                    }
                }
            }
            return target;
        } catch (Throwable t) {
            tmp.delete();
            GameUnlock.log("BACKDROP_MIRROR_ERR " + t.getClass().getSimpleName());
            return null;
        }
    }

    private static Bitmap decodeBitmapFromFile(File file) {
        try {
            String path = file.getAbsolutePath();
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(path, opts);
            int maxDim = Math.max(opts.outWidth, opts.outHeight);
            if (maxDim <= 0) return null;
            int sample = 1;
            while (maxDim / sample > 1440) sample *= 2;
            opts.inJustDecodeBounds = false;
            opts.inSampleSize = sample;
            opts.inPreferredConfig = Bitmap.Config.ARGB_8888;
            return BitmapFactory.decodeFile(path, opts);
        } catch (Throwable ignored) {
            return null;
        }
    }

    /** Fast pure-Java separable box blur on downscaled bitmap (blurs only background, never UI text). */
    private static Bitmap blurBitmap(Bitmap src, int blurPercent) {
        int radius = Math.max(1, Math.round(blurPercent * 0.22f));
        int srcW = src.getWidth();
        int srcH = src.getHeight();
        if (srcW <= 0 || srcH <= 0) return src;
        float scale = Math.min(1f, 360f / Math.max(srcW, srcH));
        int w = Math.max(8, Math.round(srcW * scale));
        int h = Math.max(8, Math.round(srcH * scale));
        Bitmap scaled = Bitmap.createScaledBitmap(src, w, h, true);
        int[] pix = new int[w * h];
        int[] tmp = new int[w * h];
        scaled.getPixels(pix, 0, w, 0, 0, w, h);
        for (int pass = 0; pass < 2; pass++) {
            boxBlurHorizontal(pix, tmp, w, h, radius);
            boxBlurVertical(tmp, pix, w, h, radius);
        }
        Bitmap out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        out.setPixels(pix, 0, w, 0, 0, w, h);
        return out;
    }

    private static void boxBlurHorizontal(int[] in, int[] out, int w, int h, int r) {
        int div = r * 2 + 1;
        for (int y = 0; y < h; y++) {
            int row = y * w;
            int aSum = 0, rSum = 0, gSum = 0, bSum = 0;
            for (int i = -r; i <= r; i++) {
                int c = in[row + clampIdx(i, w)];
                aSum += (c >>> 24) & 0xFF;
                rSum += (c >>> 16) & 0xFF;
                gSum += (c >>> 8) & 0xFF;
                bSum += c & 0xFF;
            }
            for (int x = 0; x < w; x++) {
                out[row + x] = ((aSum / div) << 24) | ((rSum / div) << 16) | ((gSum / div) << 8) | (bSum / div);
                int sub = in[row + clampIdx(x - r, w)];
                int add = in[row + clampIdx(x + r + 1, w)];
                aSum += ((add >>> 24) & 0xFF) - ((sub >>> 24) & 0xFF);
                rSum += ((add >>> 16) & 0xFF) - ((sub >>> 16) & 0xFF);
                gSum += ((add >>> 8) & 0xFF) - ((sub >>> 8) & 0xFF);
                bSum += (add & 0xFF) - (sub & 0xFF);
            }
        }
    }

    private static void boxBlurVertical(int[] in, int[] out, int w, int h, int r) {
        int div = r * 2 + 1;
        for (int x = 0; x < w; x++) {
            int aSum = 0, rSum = 0, gSum = 0, bSum = 0;
            for (int i = -r; i <= r; i++) {
                int c = in[clampIdx(i, h) * w + x];
                aSum += (c >>> 24) & 0xFF;
                rSum += (c >>> 16) & 0xFF;
                gSum += (c >>> 8) & 0xFF;
                bSum += c & 0xFF;
            }
            for (int y = 0; y < h; y++) {
                out[y * w + x] = ((aSum / div) << 24) | ((rSum / div) << 16) | ((gSum / div) << 8) | (bSum / div);
                int sub = in[clampIdx(y - r, h) * w + x];
                int add = in[clampIdx(y + r + 1, h) * w + x];
                aSum += ((add >>> 24) & 0xFF) - ((sub >>> 24) & 0xFF);
                rSum += ((add >>> 16) & 0xFF) - ((sub >>> 16) & 0xFF);
                gSum += ((add >>> 8) & 0xFF) - ((sub >>> 8) & 0xFF);
                bSum += (add & 0xFF) - (sub & 0xFF);
            }
        }
    }

    private static int clampIdx(int v, int len) {
        return v < 0 ? 0 : (v >= len ? len - 1 : v);
    }

    private static float resolveCornerRadius(int width, int height, float density, int cornerRadiusDp) {
        float maxHalf = Math.min(width, height) / 2f;
        float desired = Math.max(0, cornerRadiusDp) * density;
        return Math.min(desired, maxHalf);
    }

    private static float resolveCornerRadius(Rect bounds, float density, int cornerRadiusDp) {
        return resolveCornerRadius(bounds.width(), bounds.height(), density, cornerRadiusDp);
    }

    private View findFirstByIds(View root, String[] ids) {
        for (String idName : ids) {
            int id = root.getResources().getIdentifier(idName, "id", "com.vivo.gamecube");
            if (id != 0) {
                View v = root.findViewById(id);
                if (v != null) return v;
            }
        }
        return null;
    }

    private View findEdgeRoot(View v) {
        for (int i = 0; v != null && i < 40; i++) {
            if (EDGE_VIEW_CLASS.equals(v.getClass().getName())) return v;
            v = v.getParent() instanceof View ? (View) v.getParent() : null;
        }
        return null;
    }

    private boolean isRootExpanded(View root) {
        if (getEdgeStateMethod == null) return true;
        try {
            return isExpanded(getEdgeStateMethod.invoke(root));
        } catch (Throwable ignored) {
            return true;
        }
    }

    private static boolean isExpanded(Object enumState) {
        return !(enumState instanceof Enum<?>) || !"STATE_COLLAPSED".equals(((Enum<?>) enumState).name());
    }

    /** True Drawable background rendering the user's backdrop image directly with 1:1 pan/zoom & rounded corners. */
    private static final class BackdropImageDrawable extends Drawable {
        private final float density;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        private final Matrix matrix = new Matrix();
        private final RectF rectF = new RectF();
        private Bitmap bitmap;
        private BitmapShader shader;
        private int cornerRadiusDp = AppearanceConfig.DEFAULT_CORNER_RADIUS_DP;
        private float zoom = 1f;
        private float offsetX = 0f;
        private float offsetY = 0f;

        BackdropImageDrawable(View host) {
            this.density = host.getResources().getDisplayMetrics().density;
        }

        void update(Bitmap bmp, AppearanceConfig cfg, float zoom, float offsetX, float offsetY) {
            if (bmp != this.bitmap) {
                this.bitmap = bmp;
                this.shader = new BitmapShader(bmp, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
                paint.setShader(this.shader);
            }
            this.cornerRadiusDp = cfg.cornerRadius;
            this.zoom = Math.max(1f, Math.min(4f, zoom));
            this.offsetX = Math.max(-1f, Math.min(1f, offsetX));
            this.offsetY = Math.max(-1f, Math.min(1f, offsetY));
            paint.setAlpha(Math.max(12, Math.round(255f * cfg.bgOpacity / 100f)));
            float br = cfg.mediaBrightness / 100f;
            if (Math.abs(br - 1f) < 0.01f) {
                paint.setColorFilter(null);
            } else {
                ColorMatrix cm = new ColorMatrix(new float[]{
                        br, 0, 0, 0, 0,
                        0, br, 0, 0, 0,
                        0, 0, br, 0, 0,
                        0, 0, 0, 1, 0
                });
                paint.setColorFilter(new ColorMatrixColorFilter(cm));
            }
            rebuildMatrix(getBounds());
            invalidateSelf();
        }

        private void rebuildMatrix(Rect bounds) {
            if (shader == null || bitmap == null || bounds.isEmpty()) return;
            int bw = bounds.width();
            int bh = bounds.height();
            int iw = bitmap.getWidth();
            int ih = bitmap.getHeight();
            if (iw <= 0 || ih <= 0) return;
            // Exact same mathematical transform as SidebarRealSizePreview in SidebarAppearanceSheet.kt
            float baseScale = Math.max((float) bw / iw, (float) bh / ih);
            float totalScale = baseScale * zoom;
            float scaledW = iw * totalScale;
            float scaledH = ih * totalScale;
            float maxDx = Math.max(0f, (scaledW - bw) * 0.5f);
            float maxDy = Math.max(0f, (scaledH - bh) * 0.5f);
            float dx = bounds.left + (bw - scaledW) * 0.5f + offsetX * maxDx;
            float dy = bounds.top + (bh - scaledH) * 0.5f + offsetY * maxDy;
            matrix.reset();
            matrix.setScale(totalScale, totalScale);
            matrix.postTranslate(dx, dy);
            shader.setLocalMatrix(matrix);
        }

        @Override protected void onBoundsChange(Rect bounds) {
            super.onBoundsChange(bounds);
            rebuildMatrix(bounds);
        }

        @Override public void draw(Canvas canvas) {
            Rect bounds = getBounds();
            if (shader == null || bounds.isEmpty()) return;
            float corner = resolveCornerRadius(bounds, density, cornerRadiusDp);
            rectF.set(bounds);
            canvas.drawRoundRect(rectF, corner, corner, paint);
        }

        @Override public void setAlpha(int alpha) { paint.setAlpha(alpha); }
        @Override public void setColorFilter(ColorFilter colorFilter) { paint.setColorFilter(colorFilter); }
        @SuppressWarnings("deprecation")
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    /**
     * Zero-copy GPU display backdrop capturer for GameCube's Liquid Glass mode (API 33+).
     * Runs inside com.vivo.gamecube:assistantui (UID 1000 / system), excluding EdgeGameModeView via
     * Vivo's IWindowManager.captureDisplayExcludeLayers (fallback: captureDisplay + SurfaceControl[]).
     * Refreshes at ~25 FPS ONLY while the sidebar is expanded & attached; stops immediately on collapse,
     * and tracks 120 FPS swipe/slide translation via ViewTreeObserver.OnPreDrawListener.
     */
    /** Read-only handle exposing the latest live GPU display frame to interactive Liquid Glass controls. */
    interface BackdropSource {
        Bitmap currentFrame();
        int displayWidth();
        int displayHeight();
        void notifyInteraction();
    }

    @TargetApi(33)
    private static final class LiveBackdropCapturer implements ViewTreeObserver.OnPreDrawListener, BackdropSource {
        // Low-overhead capture scale & interval so 120 FPS games & sidebar UI stay butter-smooth.
        private static final float CAPTURE_SCALE = 0.22f;
        private static final long FRAME_INTERVAL_MS = 125L;
        private static final long INTERACTION_PAUSE_MS = 260L;

        private static volatile boolean sReflectInit;
        private static Object sIwm;
        private static Method sCaptureExclude;
        private static Method sCaptureDisplay;
        private static Method sCreateSyncListener;
        private static Method sGetBuffer;
        private static Method sAsBitmap;
        private static Method sGetHardwareBuffer;
        private static Constructor<?> sArgsBuilderCtor;
        private static Method sSetFrameScale;
        private static Method sSetCaptureSecure;
        private static Method sSetExcludeSc;
        private static Method sBuildArgs;

        private final View root;
        private final Handler ui;
        private final ExecutorService executor;
        private final Runnable onFrameReady;

        private View dockSurface;
        private View panelSurface;
        private final int[] tmpLoc = new int[2];
        private int lastDockX = Integer.MIN_VALUE, lastDockY = Integer.MIN_VALUE;
        private int lastPanelX = Integer.MIN_VALUE, lastPanelY = Integer.MIN_VALUE;
        private boolean preDrawRegistered;

        volatile Bitmap currentFrame;
        @SuppressWarnings("unused")
        private volatile Bitmap previousFrame; // Retains previous GPU buffer across one swap for RenderThread safety
        volatile int displayW;
        volatile int displayH;
        private volatile boolean active;
        private volatile boolean inFlight;
        private volatile long pauseUntilUptimeMs;
        private boolean loggedOk;
        private boolean loggedErr;

        private final Runnable tick = new Runnable() {
            @Override public void run() {
                if (!active || !root.isAttachedToWindow()) return;
                long now = SystemClock.uptimeMillis();
                long waitMs = pauseUntilUptimeMs - now;
                if (waitMs > 0L) {
                    ui.removeCallbacks(this);
                    ui.postDelayed(this, waitMs);
                    return;
                }
                triggerCapture();
            }
        };

        LiveBackdropCapturer(View root, Handler ui, ExecutorService executor, Runnable onFrameReady) {
            this.root = root;
            this.ui = ui;
            this.executor = executor;
            this.onFrameReady = onFrameReady;
        }

        @Override public Bitmap currentFrame() { return currentFrame; }
        @Override public int displayWidth() { return displayW; }
        @Override public int displayHeight() { return displayH; }
        @Override public void notifyInteraction() {
            pauseUntilUptimeMs = SystemClock.uptimeMillis() + INTERACTION_PAUSE_MS;
        }

        void setSurfaces(View dock, View panel) {
            this.dockSurface = dock;
            this.panelSurface = panel;
        }

        void setActive(boolean next) {
            if (this.active == next) {
                if (next && currentFrame == null && !inFlight) triggerCapture();
                return;
            }
            this.active = next;
            ui.removeCallbacks(tick);
            if (next) {
                registerPreDraw(true);
                triggerCapture();
            } else {
                registerPreDraw(false);
            }
        }

        void release() {
            this.active = false;
            ui.removeCallbacks(tick);
            registerPreDraw(false);
            currentFrame = null;
            previousFrame = null;
        }

        private void registerPreDraw(boolean enable) {
            try {
                ViewTreeObserver vto = root.getViewTreeObserver();
                if (enable && !preDrawRegistered && vto != null && vto.isAlive()) {
                    vto.addOnPreDrawListener(this);
                    preDrawRegistered = true;
                } else if (!enable && preDrawRegistered && vto != null && vto.isAlive()) {
                    vto.removeOnPreDrawListener(this);
                    preDrawRegistered = false;
                }
            } catch (Throwable ignored) { }
        }

        @Override public boolean onPreDraw() {
            if (!active || currentFrame == null) return true;
            boolean moved = false;
            if (dockSurface != null && dockSurface.isShown()) {
                dockSurface.getLocationOnScreen(tmpLoc);
                if (tmpLoc[0] != lastDockX || tmpLoc[1] != lastDockY) {
                    lastDockX = tmpLoc[0];
                    lastDockY = tmpLoc[1];
                    moved = true;
                }
            }
            if (panelSurface != null && panelSurface.isShown()) {
                panelSurface.getLocationOnScreen(tmpLoc);
                if (tmpLoc[0] != lastPanelX || tmpLoc[1] != lastPanelY) {
                    lastPanelX = tmpLoc[0];
                    lastPanelY = tmpLoc[1];
                    moved = true;
                }
            }
            if (moved) onFrameReady.run();
            return true;
        }

        private void triggerCapture() {
            if (inFlight || !active || !root.isAttachedToWindow()) return;
            inFlight = true;
            // Snapshot UI-thread view metadata safely before hopping to background capture thread
            Display display = root.getDisplay();
            final int displayId = display != null ? display.getDisplayId() : Display.DEFAULT_DISPLAY;
            int dw = 0, dh = 0;
            try {
                WindowManager wm = (WindowManager) root.getContext().getSystemService(Context.WINDOW_SERVICE);
                if (wm != null) {
                    Rect b = wm.getCurrentWindowMetrics().getBounds();
                    dw = b.width();
                    dh = b.height();
                }
            } catch (Throwable ignored) { }
            if (dw <= 0 || dh <= 0) {
                dw = root.getResources().getDisplayMetrics().widthPixels;
                dh = root.getResources().getDisplayMetrics().heightPixels;
            }
            final int capDw = dw;
            final int capDh = dh;

            Set<String> ex = new LinkedHashSet<>();
            ex.add("EdgeGameModeView");
            ex.add("GameCubeSideSlideCustomView");
            ViewGroup.LayoutParams rootLp = root.getLayoutParams();
            if (rootLp instanceof WindowManager.LayoutParams) {
                CharSequence title = ((WindowManager.LayoutParams) rootLp).getTitle();
                if (title != null && title.length() > 0) ex.add(title.toString());
            }
            final String[] excludeNames = ex.toArray(new String[0]);

            SurfaceControl sc = null;
            if (sCaptureExclude == null) {
                Object vr = GlassBlurDrawable.invokeQuiet(root, "getViewRootImpl", new Class<?>[0]);
                if (vr != null) {
                    Object scObj = GlassBlurDrawable.invokeQuiet(vr, "getSurfaceControl", new Class<?>[0]);
                    if (scObj instanceof SurfaceControl) sc = (SurfaceControl) scObj;
                }
            }
            final SurfaceControl fallbackSc = sc;

            executor.execute(() -> {
                Bitmap captured = null;
                try {
                    captured = captureOnce(displayId, excludeNames, fallbackSc);
                } catch (Throwable t) {
                    if (!loggedErr) {
                        loggedErr = true;
                        GameUnlock.log("LIQUID_CAPTURE_ERR " + t.getClass().getSimpleName() + ": " + t.getMessage());
                    }
                } finally {
                    final Bitmap frame = captured;
                    ui.post(() -> {
                        inFlight = false;
                        if (frame != null && frame.getWidth() > 0 && frame.getHeight() > 0 && active) {
                            int fw = capDw;
                            int fh = capDh;
                            if ((frame.getWidth() > frame.getHeight()) != (fw > fh)) {
                                int tmp = fw;
                                fw = fh;
                                fh = tmp;
                            }
                            previousFrame = currentFrame;
                            currentFrame = frame;
                            displayW = fw;
                            displayH = fh;
                            if (!loggedOk) {
                                loggedOk = true;
                                GameUnlock.log("LIQUID_CAPTURE_OK " + frame.getWidth() + "x" + frame.getHeight()
                                        + " display=" + fw + "x" + fh);
                            }
                            onFrameReady.run();
                        }
                        if (active && root.isAttachedToWindow()) {
                            ui.removeCallbacks(tick);
                            ui.postDelayed(tick, FRAME_INTERVAL_MS);
                        }
                    });
                }
            });
        }

        private static void ensureReflection() {
            if (sReflectInit) return;
            synchronized (LiveBackdropCapturer.class) {
                if (sReflectInit) return;
                try {
                    Class<?> wmGlobalCls = Class.forName("android.view.WindowManagerGlobal");
                    sIwm = wmGlobalCls.getMethod("getWindowManagerService").invoke(null);
                    Class<?> scCls = Class.forName("android.window.ScreenCapture");
                    Class<?> argsCls = Class.forName("android.window.ScreenCapture$CaptureArgs");
                    Class<?> builderCls = Class.forName("android.window.ScreenCapture$CaptureArgs$Builder");
                    Class<?> listenerCls = Class.forName("android.window.ScreenCapture$ScreenCaptureListener");
                    Class<?> syncCls = Class.forName("android.window.ScreenCapture$SynchronousScreenCaptureListener");
                    Class<?> shbCls = Class.forName("android.window.ScreenCapture$ScreenshotHardwareBuffer");

                    sCreateSyncListener = scCls.getMethod("createSyncCaptureListener");
                    sGetBuffer = syncCls.getMethod("getBuffer");
                    sAsBitmap = shbCls.getMethod("asBitmap");
                    sGetHardwareBuffer = shbCls.getMethod("getHardwareBuffer");
                    sArgsBuilderCtor = builderCls.getDeclaredConstructor();
                    sArgsBuilderCtor.setAccessible(true);
                    sSetFrameScale = builderCls.getMethod("setFrameScale", float.class);
                    try { sSetCaptureSecure = builderCls.getMethod("setCaptureSecureLayers", boolean.class); }
                    catch (Throwable ignored) { }
                    try { sSetExcludeSc = builderCls.getMethod("setExcludeLayers", SurfaceControl[].class); }
                    catch (Throwable ignored) { }
                    sBuildArgs = builderCls.getMethod("build");

                    if (sIwm != null) {
                        try {
                            sCaptureExclude = sIwm.getClass().getMethod(
                                    "captureDisplayExcludeLayers", int.class, argsCls, listenerCls, String[].class);
                        } catch (Throwable ignored) { }
                        try {
                            sCaptureDisplay = sIwm.getClass().getMethod(
                                    "captureDisplay", int.class, argsCls, listenerCls);
                        } catch (Throwable ignored) { }
                    }
                } catch (Throwable t) {
                    GameUnlock.log("LIQUID_CAPTURE_INIT_ERR " + t.getClass().getSimpleName());
                } finally {
                    sReflectInit = true;
                }
            }
        }

        private static Bitmap captureOnce(int displayId, String[] excludeNames, SurfaceControl fallbackSc) throws Throwable {
            ensureReflection();
            if (sIwm == null || sArgsBuilderCtor == null || sCreateSyncListener == null) return null;
            Object builder = sArgsBuilderCtor.newInstance();
            sSetFrameScale.invoke(builder, CAPTURE_SCALE);
            if (sSetCaptureSecure != null) {
                try { sSetCaptureSecure.invoke(builder, true); } catch (Throwable ignored) { }
            }
            Object syncListener = sCreateSyncListener.invoke(null);
            if (sCaptureExclude != null) {
                Object args = sBuildArgs.invoke(builder);
                sCaptureExclude.invoke(sIwm, displayId, args, syncListener, excludeNames);
            } else if (sCaptureDisplay != null) {
                if (sSetExcludeSc != null && fallbackSc != null && fallbackSc.isValid()) {
                    sSetExcludeSc.invoke(builder, (Object) new SurfaceControl[]{fallbackSc});
                }
                Object args = sBuildArgs.invoke(builder);
                sCaptureDisplay.invoke(sIwm, displayId, args, syncListener);
            } else {
                return null;
            }
            Object shb = sGetBuffer.invoke(syncListener);
            if (shb == null) return null;
            Bitmap bmp = (Bitmap) sAsBitmap.invoke(shb);
            try {
                Object hb = sGetHardwareBuffer.invoke(shb);
                if (hb instanceof HardwareBuffer) ((HardwareBuffer) hb).close();
            } catch (Throwable ignored) { }
            return bmp;
        }
    }

    /**
     * Apple iOS 26 / Kyant0-architecture Liquid Glass background drawable for GameCube dock & main panel.
     * - Primary (API 33+): Real GPU-captured live game frame fed into Kyant0's RoundedRectRefractionWithDispersion
     *   AGSL shader (curved optical lens edge bending, 7-spectrum prismatic chromatic aberration, 13-tap Gaussian
     *   blur, vibrancy color boost, solid/gradient glass tint & specular dome sheen).
     * - Seamless Fallback: Hardware window BackgroundBlurDrawable (G2 corners) + glass tint/bevel shader.
     */
    private static final class GlassBlurDrawable extends Drawable implements Drawable.Callback, View.OnAttachStateChangeListener {
        private static final String LIQUID_REFRACT_AGSL = ""
                + "uniform shader uBackdrop;\n"
                + "uniform float2 uSize;\n"
                + "uniform float uCornerRadius;\n"
                + "uniform float uDensity;\n"
                + "uniform float uRefractionHeight;\n"
                + "uniform float uRefractionAmount;\n"
                + "uniform float uBlurPx;\n"
                + "uniform float4 uColor1;\n"
                + "uniform float4 uColor2;\n"
                + "uniform float2 uGradDir;\n"
                + "uniform float uIsGradient;\n"
                + "float sdRoundedRect(float2 p, float2 halfSize, float r) {\n"
                + "    float2 q = abs(p) - (halfSize - float2(r));\n"
                + "    return length(max(q, float2(0.0))) - r + min(max(q.x, q.y), 0.0);\n"
                + "}\n"
                + "float2 gradSdRoundedRect(float2 p, float2 halfSize, float r) {\n"
                + "    float2 q = abs(p) - (halfSize - float2(r));\n"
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
                + "half4 sampleBlur(float2 pos, float blurR) {\n"
                + "    if (blurR < 0.75) {\n"
                + "        return uBackdrop.eval(pos);\n"
                + "    }\n"
                + "    // Fast 5-tap Kawase diagonal blur over 0.22x hardware-bilinear backdrop (~2.6x faster at 120Hz)\n"
                + "    float d = blurR * 0.72;\n"
                + "    half4 sum = uBackdrop.eval(pos) * 0.32;\n"
                + "    sum += uBackdrop.eval(pos + float2( d,  d)) * 0.17;\n"
                + "    sum += uBackdrop.eval(pos + float2(-d,  d)) * 0.17;\n"
                + "    sum += uBackdrop.eval(pos + float2( d, -d)) * 0.17;\n"
                + "    sum += uBackdrop.eval(pos + float2(-d, -d)) * 0.17;\n"
                + "    return sum;\n"
                + "}\n"
                + "half4 main(float2 coord) {\n"
                + "    float2 halfSize = max(uSize * 0.5, float2(1.0));\n"
                + "    float r = clamp(uCornerRadius, 0.0, min(halfSize.x, halfSize.y));\n"
                + "    float2 c = coord - halfSize;\n"
                + "    float sd = sdRoundedRect(c, halfSize, r);\n"
                + "    float inside = 1.0 - smoothstep(-0.75, 0.75, sd);\n"
                + "    if (inside <= 0.001) return half4(0.0);\n"
                + "    float edgeDist = max(-sd, 0.0);\n"
                + "    float refH = max(uRefractionHeight, 1.0);\n"
                + "    float edgeFactor = clamp(1.0 - edgeDist / refH, 0.0, 1.0);\n"
                + "    half4 sampled;\n"
                + "    if (edgeDist < refH) {\n"
                + "        float d = circleMap(edgeFactor) * uRefractionAmount;\n"
                + "        float gradR = min(r * 1.5, min(halfSize.x, halfSize.y));\n"
                + "        float cLen = length(c);\n"
                + "        float2 cDir = cLen > 1e-4 ? (c / cLen) : float2(0.0, -1.0);\n"
                + "        float2 gRaw = gradSdRoundedRect(c, halfSize, gradR) + 0.35 * cDir;\n"
                + "        float gLen = length(gRaw);\n"
                + "        float2 grad = gLen > 1e-4 ? (gRaw / gLen) : float2(0.0, -1.0);\n"
                + "        float2 refracted = coord + d * grad;\n"
                + "        float cornerQuad = (c.x * c.y) / max(halfSize.x * halfSize.y, 1.0);\n"
                + "        float dispSign = cornerQuad >= 0.0 ? 1.0 : -1.0;\n"
                + "        float dispMag = 0.24 + 0.44 * abs(cornerQuad);\n"
                + "        float2 disp = d * grad * (dispSign * dispMag);\n"
                + "        // Fast 3-tap RGB prismatic dispersion (30x fewer fetches than 7x13, crisp glass rim)\n"
                + "        half4 red   = uBackdrop.eval(refracted + disp);\n"
                + "        half4 green = uBackdrop.eval(refracted);\n"
                + "        half4 blue  = uBackdrop.eval(refracted - disp);\n"
                + "        sampled = half4(red.r, green.g, blue.b, 1.0);\n"
                + "    } else {\n"
                + "        sampled = sampleBlur(coord, uBlurPx);\n"
                + "    }\n"
                + "    float3 rgb = float3(sampled.rgb);\n"
                + "    float luma = dot(rgb, float3(0.2126, 0.7152, 0.0722));\n"
                + "    rgb = clamp(mix(float3(luma), rgb, 1.45) * 1.06 + float3(0.025), float3(0.0), float3(1.0));\n"
                + "    float halfDiag = max(length(halfSize), 1.0);\n"
                + "    float gradT = clamp(dot(c, uGradDir) / halfDiag * 0.5 + 0.5, 0.0, 1.0);\n"
                + "    float4 tint = mix(uColor1, mix(uColor1, uColor2, gradT), uIsGradient);\n"
                + "    rgb = mix(rgb, tint.rgb, clamp(tint.a, 0.0, 0.72));\n"
                + "    float2 uv = coord / max(uSize, float2(1.0));\n"
                + "    float dome = (1.0 - smoothstep(0.0, 0.45, uv.y)) * 0.11;\n"
                + "    float lensLift = edgeFactor * edgeFactor * 0.16;\n"
                + "    rgb = clamp(rgb + float3(dome + lensLift), float3(0.0), float3(1.0));\n"
                + "    return half4(half3(rgb * inside), half(inside));\n"
                + "}\n";

        private final View host;
        private final boolean isDock;
        private final float density;
        private final Paint tintPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint sheenPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint refractPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rectF = new RectF();
        private final Matrix frameMatrix = new Matrix();
        private final int[] screenLoc = new int[2];

        private AppearanceConfig cfg = AppearanceConfig.DEFAULT;
        private LiveBackdropCapturer capturer;
        private Object lastViewRoot;
        private Drawable blurDrawable;
        private Object refractShaderObj; // android.graphics.RuntimeShader on API 33+
        private Bitmap boundFrameBmp;
        private BitmapShader boundFrameShader;

        GlassBlurDrawable(View host, boolean isDock) {
            this.host = host;
            this.isDock = isDock;
            this.density = host.getResources().getDisplayMetrics().density;
            if (Build.VERSION.SDK_INT >= 33) {
                refractShaderObj = createShaderApi33(LIQUID_REFRACT_AGSL, "LIQUID_REFRACT");
            }
            host.addOnAttachStateChangeListener(this);
        }

        void setCapturer(LiveBackdropCapturer cap) {
            this.capturer = cap;
        }

        @TargetApi(33)
        static RuntimeShader createShaderApi33(String agsl, String tag) {
            try {
                return new RuntimeShader(agsl);
            } catch (Throwable t) {
                GameUnlock.log(tag + "_SHADER_ERR " + t.getClass().getSimpleName() + ": " + t.getMessage());
                return null;
            }
        }

        void update(AppearanceConfig next) {
            this.cfg = next;
            rebuildFallbackPaints(getBounds());
            syncBlurParams(getBounds());
            invalidateSelf();
        }

        void release() {
            host.removeOnAttachStateChangeListener(this);
            releaseBlur();
            boundFrameBmp = null;
            boundFrameShader = null;
        }

        private void releaseBlur() {
            if (blurDrawable != null) {
                try { blurDrawable.setCallback(null); } catch (Throwable ignored) { }
                blurDrawable = null;
            }
            lastViewRoot = null;
        }

        private float effectiveTintAlpha() {
            // Keep Liquid Glass visibly translucent even if user drags tint opacity to 100%
            return (cfg.bgOpacity / 100f) * 0.72f;
        }

        private void rebuildFallbackPaints(Rect bounds) {
            int alpha = Math.round(255f * effectiveTintAlpha());
            int c1 = (cfg.tintColor1 & 0x00FFFFFF) | (alpha << 24);
            if (cfg.tintStyle == 1 && bounds.width() > 0 && bounds.height() > 0) {
                int c2 = (cfg.tintColor2 & 0x00FFFFFF) | (alpha << 24);
                double rad = Math.toRadians(cfg.tintAngle);
                float cx = bounds.exactCenterX();
                float cy = bounds.exactCenterY();
                float half = (float) (Math.hypot(bounds.width(), bounds.height()) / 2.0);
                float dx = (float) Math.cos(rad) * half;
                float dy = (float) Math.sin(rad) * half;
                tintPaint.setShader(new LinearGradient(cx - dx, cy - dy, cx + dx, cy + dy, c1, c2, Shader.TileMode.CLAMP));
            } else {
                tintPaint.setShader(null);
                tintPaint.setColor(c1);
            }
            if (bounds.width() > 0 && bounds.height() > 0) {
                sheenPaint.setShader(new LinearGradient(
                        bounds.left, bounds.top, bounds.left, bounds.top + bounds.height() * 0.45f,
                        0x26FFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP));
            }
        }

        private void syncBlurParams(Rect bounds) {
            if (blurDrawable == null) return;
            blurDrawable.setBounds(bounds);
            float corner = resolveCornerRadius(bounds, density, cfg.cornerRadius);
            int radiusPx = Math.round(cfg.blurRadius * density * 0.9f);
            invokeQuiet(blurDrawable, "setBlurRadius", new Class<?>[]{int.class}, radiusPx);
            invokeQuiet(blurDrawable, "setCornerRadius", new Class<?>[]{float.class}, corner);
            invokeQuiet(blurDrawable, "setColor", new Class<?>[]{int.class}, Color.TRANSPARENT);
            invokeQuiet(blurDrawable, "enableWindowBlurG2Style", new Class<?>[]{boolean.class}, true);
        }

        @TargetApi(33)
        private boolean drawLiveRefractedGlassApi33(Canvas canvas, Rect bounds, float corner) {
            if (!(refractShaderObj instanceof RuntimeShader) || capturer == null) return false;
            Bitmap frame = capturer.currentFrame;
            int dw = capturer.displayW;
            int dh = capturer.displayH;
            if (frame == null || frame.isRecycled() || dw <= 0 || dh <= 0) return false;

            if (frame != boundFrameBmp) {
                boundFrameBmp = frame;
                boundFrameShader = new BitmapShader(frame, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
            }
            if (boundFrameShader == null) return false;

            host.getLocationOnScreen(screenLoc);
            float scaleX = (float) dw / frame.getWidth();
            float scaleY = (float) dh / frame.getHeight();
            frameMatrix.reset();
            frameMatrix.setScale(scaleX, scaleY);
            frameMatrix.postTranslate(-(screenLoc[0] + bounds.left), -(screenLoc[1] + bounds.top));
            boundFrameShader.setLocalMatrix(frameMatrix);

            int w = bounds.width();
            int h = bounds.height();
            float refH = Math.min((isDock ? 15f : 22f) * density, Math.min(w, h) * 0.44f);
            float refAmt = (isDock ? 26f : 42f) * density;
            float blurPx = cfg.blurRadius * 0.28f * density;
            float opacity = effectiveTintAlpha();
            double rad = Math.toRadians(cfg.tintAngle);

            RuntimeShader rs = (RuntimeShader) refractShaderObj;
            rs.setInputShader("uBackdrop", boundFrameShader);
            rs.setFloatUniform("uSize", (float) w, (float) h);
            rs.setFloatUniform("uCornerRadius", corner);
            rs.setFloatUniform("uDensity", density);
            rs.setFloatUniform("uRefractionHeight", refH);
            rs.setFloatUniform("uRefractionAmount", refAmt);
            rs.setFloatUniform("uBlurPx", blurPx);
            rs.setFloatUniform("uColor1",
                    Color.red(cfg.tintColor1) / 255f,
                    Color.green(cfg.tintColor1) / 255f,
                    Color.blue(cfg.tintColor1) / 255f,
                    opacity);
            rs.setFloatUniform("uColor2",
                    Color.red(cfg.tintColor2) / 255f,
                    Color.green(cfg.tintColor2) / 255f,
                    Color.blue(cfg.tintColor2) / 255f,
                    opacity);
            rs.setFloatUniform("uGradDir", (float) Math.cos(rad), (float) Math.sin(rad));
            rs.setFloatUniform("uIsGradient", cfg.tintStyle == 1 ? 1f : 0f);
            refractPaint.setShader(rs);

            int save = canvas.save();
            canvas.translate(bounds.left, bounds.top);
            rectF.set(0f, 0f, w, h);
            canvas.drawRoundRect(rectF, corner, corner, refractPaint);
            canvas.restoreToCount(save);
            return true;
        }

        @Override protected void onBoundsChange(Rect bounds) {
            super.onBoundsChange(bounds);
            rebuildFallbackPaints(bounds);
            syncBlurParams(bounds);
        }

        @Override public void draw(Canvas canvas) {
            Rect bounds = getBounds();
            if (bounds.isEmpty()) return;
            float corner = resolveCornerRadius(bounds, density, cfg.cornerRadius);
            if (Build.VERSION.SDK_INT >= 33 && canvas.isHardwareAccelerated()
                    && drawLiveRefractedGlassApi33(canvas, bounds, corner)) {
                return;
            }
            // Fallback path (first frame before capture finishes, software canvas, or API 28-32)
            if (cfg.blurRadius > 0 && host.isAttachedToWindow()) {
                Object vr = invokeQuiet(host, "getViewRootImpl", new Class<?>[0]);
                if (vr != null && vr != lastViewRoot) {
                    releaseBlur();
                    lastViewRoot = vr;
                    Object created = invokeQuiet(vr, "createBackgroundBlurDrawable", new Class<?>[0]);
                    if (created instanceof Drawable) {
                        blurDrawable = (Drawable) created;
                        blurDrawable.setCallback(this);
                        syncBlurParams(bounds);
                    }
                }
                if (blurDrawable != null) {
                    blurDrawable.draw(canvas);
                }
            }
            rectF.set(bounds);
            canvas.drawRoundRect(rectF, corner, corner, tintPaint);
            canvas.drawRoundRect(rectF, corner, corner, sheenPaint);
        }

        @Override public void setAlpha(int alpha) { }
        @Override public void setColorFilter(ColorFilter colorFilter) { }
        @SuppressWarnings("deprecation")
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
        @Override public void invalidateDrawable(Drawable who) { invalidateSelf(); }
        @Override public void scheduleDrawable(Drawable who, Runnable what, long when) { scheduleSelf(what, when); }
        @Override public void unscheduleDrawable(Drawable who, Runnable what) { unscheduleSelf(what); }
        @Override public void onViewAttachedToWindow(View v) { lastViewRoot = null; invalidateSelf(); }
        @Override public void onViewDetachedFromWindow(View v) { releaseBlur(); }

        static Object invokeQuiet(Object target, String name, Class<?>[] types, Object... args) {
            try {
                Class<?> c = target.getClass();
                while (c != null) {
                    try {
                        Method m = c.getDeclaredMethod(name, types);
                        m.setAccessible(true);
                        return m.invoke(target, args);
                    } catch (NoSuchMethodException next) {
                        c = c.getSuperclass();
                    }
                }
            } catch (Throwable ignored) { }
            return null;
        }
    }

    /**
     * Foreground Apple iOS 26 / Kyant0 Fresnel specular rim + inner glass depth overlay, drawn via
     * surface.getOverlay() ABOVE all child views so icons/cards never hide the luminous Liquid Glass rim.
     */
    private static final class LiquidGlassHighlightOverlay extends Drawable {
        private static final String LIQUID_HIGHLIGHT_AGSL = ""
                + "uniform float2 uSize;\n"
                + "uniform float uCornerRadius;\n"
                + "uniform float uDensity;\n"
                + "uniform float uHasBorder;\n"
                + "float sdRoundedRect(float2 p, float2 halfSize, float r) {\n"
                + "    float2 q = abs(p) - (halfSize - float2(r));\n"
                + "    return length(max(q, float2(0.0))) - r + min(max(q.x, q.y), 0.0);\n"
                + "}\n"
                + "float2 gradSdRoundedRect(float2 p, float2 halfSize, float r) {\n"
                + "    float2 q = abs(p) - (halfSize - float2(r));\n"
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
                + "    float r = clamp(uCornerRadius, 0.0, min(halfSize.x, halfSize.y));\n"
                + "    float2 c = coord - halfSize;\n"
                + "    float sd = sdRoundedRect(c, halfSize, r);\n"
                + "    float inside = 1.0 - smoothstep(-0.75, 0.75, sd);\n"
                + "    if (inside <= 0.001) return half4(0.0);\n"
                + "    float edgeDist = max(-sd, 0.0);\n"
                + "    float gradR = min(r * 1.5, min(halfSize.x, halfSize.y));\n"
                + "    float2 grad = gradSdRoundedRect(c, halfSize, gradR);\n"
                + "    float2 lightDir = float2(0.7071, 0.7071);\n"
                + "    float d = dot(grad, lightDir);\n"
                + "    float dirIntensity = abs(d);\n"
                + "    float topLeft = max(-d, 0.0);\n"
                + "    float botRight = max(d, 0.0);\n"
                + "    // Sharp Apple outer specular glass rim (matches Kyant0 Highlight.Default)\n"
                + "    float rimBand = exp(-edgeDist / max(1.45 * uDensity, 1.8));\n"
                + "    float rimScale = mix(1.0, 0.28, uHasBorder);\n"
                + "    float rimSpec = (0.20 + 0.72 * dirIntensity + 0.16 * topLeft) * rimBand * rimScale;\n"
                + "    // Soft inner bevel crystal glow right behind the rim\n"
                + "    float bevelBand = exp(-edgeDist / max(7.0 * uDensity, 8.0));\n"
                + "    float innerGlow = (0.16 * topLeft + 0.11 * botRight) * bevelBand;\n"
                + "    // Delicate prismatic edge sparkle along outer bevel\n"
                + "    float prismBand = smoothstep(0.0, 2.2 * uDensity, edgeDist) * (1.0 - smoothstep(2.2 * uDensity, 8.5 * uDensity, edgeDist));\n"
                + "    float3 prism = (float3(0.20, 0.08, 0.28) * topLeft + float3(0.06, 0.22, 0.26) * botRight) * prismBand * 0.42;\n"
                + "    float3 light = float3(rimSpec + innerGlow) + prism;\n"
                + "    float a = clamp(max(light.r, max(light.g, light.b)), 0.0, 1.0) * inside;\n"
                + "    float3 premul = min(light * inside, float3(a));\n"
                + "    return half4(half3(premul), half(a));\n"
                + "}\n";

        private final float density;
        private final Paint shaderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint fallbackStroke = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rectF = new RectF();
        private AppearanceConfig cfg = AppearanceConfig.DEFAULT;
        private Object highlightShaderObj;

        LiquidGlassHighlightOverlay(View host) {
            this.density = host.getResources().getDisplayMetrics().density;
            fallbackStroke.setStyle(Paint.Style.STROKE);
            fallbackStroke.setStrokeWidth(1.5f * density);
            if (Build.VERSION.SDK_INT >= 33) {
                highlightShaderObj = GlassBlurDrawable.createShaderApi33(LIQUID_HIGHLIGHT_AGSL, "LIQUID_HIGHLIGHT");
            }
        }

        void update(AppearanceConfig next) {
            this.cfg = next;
            syncShader(getBounds());
            invalidateSelf();
        }

        @TargetApi(33)
        private void syncShaderApi33(Rect b) {
            if (!(highlightShaderObj instanceof RuntimeShader) || b.isEmpty()) return;
            int w = b.width();
            int h = b.height();
            float corner = resolveCornerRadius(w, h, density, cfg.cornerRadius);
            RuntimeShader rs = (RuntimeShader) highlightShaderObj;
            rs.setFloatUniform("uSize", (float) w, (float) h);
            rs.setFloatUniform("uCornerRadius", corner);
            rs.setFloatUniform("uDensity", density);
            rs.setFloatUniform("uHasBorder", cfg.borderEnabled ? 1f : 0f);
            shaderPaint.setShader(rs);
        }

        private void syncShader(Rect b) {
            if (b.isEmpty()) return;
            if (Build.VERSION.SDK_INT >= 33 && highlightShaderObj != null) {
                syncShaderApi33(b);
            }
            fallbackStroke.setShader(new LinearGradient(
                    b.left, b.top, b.right, b.bottom,
                    new int[]{0xCCFFFFFF, 0x33FFFFFF, 0x88FFFFFF},
                    new float[]{0f, 0.5f, 1f},
                    Shader.TileMode.CLAMP));
        }

        @Override protected void onBoundsChange(Rect bounds) {
            super.onBoundsChange(bounds);
            syncShader(bounds);
        }

        @Override public void draw(Canvas canvas) {
            Rect b = getBounds();
            if (b.isEmpty()) return;
            float corner = resolveCornerRadius(b, density, cfg.cornerRadius);
            if (Build.VERSION.SDK_INT >= 33 && highlightShaderObj != null && canvas.isHardwareAccelerated()) {
                if (shaderPaint.getShader() == null) syncShaderApi33(b);
                int save = canvas.save();
                canvas.translate(b.left, b.top);
                rectF.set(0f, 0f, b.width(), b.height());
                canvas.drawRoundRect(rectF, corner, corner, shaderPaint);
                canvas.restoreToCount(save);
            } else if (!cfg.borderEnabled) {
                float inset = fallbackStroke.getStrokeWidth() * 0.5f;
                rectF.set(b.left + inset, b.top + inset, b.right - inset, b.bottom - inset);
                canvas.drawRoundRect(rectF, Math.max(0f, corner - inset), Math.max(0f, corner - inset), fallbackStroke);
            }
        }

        @Override public void setAlpha(int alpha) { }
        @Override public void setColorFilter(ColorFilter colorFilter) { }
        @SuppressWarnings("deprecation")
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    /** Custom video backdrop view backed by GameCube's local cached file (survives app switches/freezes). */
    private static final class BackdropVideoLayer extends FrameLayout implements TextureView.SurfaceTextureListener {
        private final TextureView textureView;
        private final float density;
        private String loadedPath = "";
        private boolean playing = true;
        private MediaPlayer player;
        private Surface surface;
        private AppearanceConfig cfg = AppearanceConfig.DEFAULT;

        BackdropVideoLayer(Context ctx) {
            super(ctx);
            this.density = ctx.getResources().getDisplayMetrics().density;
            setClipChildren(true);
            setClipToOutline(true);
            setOutlineProvider(new ViewOutlineProvider() {
                @Override public void getOutline(View view, Outline outline) {
                    int w = view.getWidth();
                    int h = view.getHeight();
                    if (w <= 0 || h <= 0) return;
                    float r = resolveCornerRadius(w, h, density, cfg.cornerRadius);
                    outline.setRoundRect(0, 0, w, h, r);
                }
            });
            textureView = new TextureView(ctx);
            textureView.setOpaque(false);
            textureView.setSurfaceTextureListener(this);
            addView(textureView, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT, Gravity.CENTER));
        }

        void bind(File localFile, AppearanceConfig next, boolean expanded) {
            this.cfg = next;
            this.playing = expanded;
            invalidateOutline();
            setAlpha(Math.max(0.05f, next.bgOpacity / 100f));
            if (Build.VERSION.SDK_INT >= 31) {
                float blur = next.blurRadius * density * 0.35f;
                setRenderEffect(blur >= 1f
                        ? RenderEffect.createBlurEffect(blur, blur, Shader.TileMode.CLAMP)
                        : null);
            }
            String path = localFile.getAbsolutePath();
            if (!path.equals(loadedPath)) {
                loadedPath = path;
                releasePlayer();
                if (textureView.isAvailable()) startVideo(textureView.getSurfaceTexture());
            } else if (player != null) {
                try {
                    float vol = next.mediaMute ? 0f : 1f;
                    player.setVolume(vol, vol);
                    player.setLooping(next.mediaLoop);
                    setPlaying(expanded);
                } catch (Throwable ignored) { }
            }
        }

        private void startVideo(SurfaceTexture st) {
            if (loadedPath.isEmpty()) return;
            releasePlayer();
            try {
                MediaPlayer mp = new MediaPlayer();
                mp.setDataSource(loadedPath);
                surface = new Surface(st);
                mp.setSurface(surface);
                mp.setLooping(cfg.mediaLoop);
                float vol = cfg.mediaMute ? 0f : 1f;
                mp.setVolume(vol, vol);
                mp.setOnPreparedListener(ready -> {
                    if (playing) {
                        try { ready.start(); } catch (Throwable ignored) { }
                    }
                });
                mp.prepareAsync();
                player = mp;
            } catch (Throwable t) {
                GameUnlock.log("BACKDROP_VIDEO_ERR " + t.getClass().getSimpleName());
                releasePlayer();
            }
        }

        void setPlaying(boolean active) {
            this.playing = active;
            if (player == null) return;
            try {
                if (active && !player.isPlaying()) player.start();
                else if (!active && player.isPlaying()) player.pause();
            } catch (Throwable ignored) { }
        }

        private void releasePlayer() {
            if (player != null) {
                try { player.setSurface(null); } catch (Throwable ignored) { }
                try { player.stop(); } catch (Throwable ignored) { }
                try { player.release(); } catch (Throwable ignored) { }
                player = null;
            }
            if (surface != null) {
                try { surface.release(); } catch (Throwable ignored) { }
                surface = null;
            }
        }

        void release() {
            releasePlayer();
            loadedPath = "";
        }

        @Override public void onSurfaceTextureAvailable(SurfaceTexture st, int w, int h) {
            if (!loadedPath.isEmpty()) startVideo(st);
        }
        @Override public void onSurfaceTextureSizeChanged(SurfaceTexture st, int w, int h) { }
        @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture st) {
            releasePlayer();
            return true;
        }
        @Override public void onSurfaceTextureUpdated(SurfaceTexture st) { }
    }

    /** Crisp rounded border overlay supporting solid color or smoothly rotating RGB gradient. */
    private static final class BorderOverlayDrawable extends Drawable {
        private static final int[] RGB_COLORS = {
                0xFFFF4D6D, 0xFFFFB703, 0xFF06D6A0, 0xFF00BBF9, 0xFF9B5DE5, 0xFFFF4D6D
        };
        private final View host;
        private final float density;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rectF = new RectF();
        private final Matrix shaderMatrix = new Matrix();
        private SweepGradient rgbGradient;
        private AppearanceConfig cfg = AppearanceConfig.DEFAULT;
        private boolean active = true;
        private float phaseDeg = 0f;
        private long lastFrameMs = 0L;
        private final Runnable tick = new Runnable() {
            @Override public void run() {
                if (!active || !cfg.borderEnabled || !cfg.borderRgb || !host.isAttachedToWindow()) return;
                long now = SystemClock.uptimeMillis();
                long dt = lastFrameMs == 0L ? 16L : Math.min(80L, now - lastFrameMs);
                lastFrameMs = now;
                float degPerSec = 30f + cfg.borderSpeed * 2.4f;
                phaseDeg = (phaseDeg + degPerSec * (dt / 1000f)) % 360f;
                invalidateSelf();
                host.postDelayed(this, 24L);
            }
        };

        BorderOverlayDrawable(View host) {
            this.host = host;
            this.density = host.getResources().getDisplayMetrics().density;
            paint.setStyle(Paint.Style.STROKE);
        }

        void update(AppearanceConfig next, boolean expanded) {
            this.cfg = next;
            paint.setStrokeWidth(next.borderWidth * density);
            rebuildShader(getBounds());
            setActive(expanded);
            invalidateSelf();
        }

        void setActive(boolean expanded) {
            this.active = expanded;
            host.removeCallbacks(tick);
            lastFrameMs = 0L;
            if (expanded && cfg.borderEnabled && cfg.borderRgb && host.isAttachedToWindow()) {
                host.post(tick);
            }
        }

        void stop() {
            this.active = false;
            host.removeCallbacks(tick);
        }

        private void rebuildShader(Rect b) {
            if (b.isEmpty()) return;
            if (cfg.borderRgb) {
                rgbGradient = new SweepGradient(b.exactCenterX(), b.exactCenterY(), RGB_COLORS, null);
                paint.setShader(rgbGradient);
            } else {
                rgbGradient = null;
                paint.setShader(null);
                paint.setColor(cfg.borderColor);
            }
        }

        @Override protected void onBoundsChange(Rect bounds) {
            super.onBoundsChange(bounds);
            rebuildShader(bounds);
        }

        @Override public void draw(Canvas canvas) {
            Rect b = getBounds();
            if (!cfg.borderEnabled || b.isEmpty()) return;
            float stroke = paint.getStrokeWidth();
            float inset = stroke / 2f;
            rectF.set(b.left + inset, b.top + inset, b.right - inset, b.bottom - inset);
            float corner = Math.max(0f, resolveCornerRadius(b, density, cfg.cornerRadius) - inset);
            if (cfg.borderRgb && rgbGradient != null) {
                shaderMatrix.setRotate(phaseDeg, b.exactCenterX(), b.exactCenterY());
                rgbGradient.setLocalMatrix(shaderMatrix);
                paint.setShader(rgbGradient);
            }
            canvas.drawRoundRect(rectF, corner, corner, paint);
        }

        @Override public void setAlpha(int alpha) { paint.setAlpha(alpha); }
        @Override public void setColorFilter(ColorFilter colorFilter) { paint.setColorFilter(colorFilter); }
        @SuppressWarnings("deprecation")
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }
}
