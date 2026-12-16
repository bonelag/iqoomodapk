package io.github.vivogameunlock;

import android.app.ActivityManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.BatteryManager;
import android.os.Handler;
import android.os.Looper;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.style.RelativeSizeSpan;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.RelativeLayout;
import android.widget.TextView;
import java.io.FileInputStream;
import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Collections;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;

/**
 * Extends GameCube's native sidebar PhoneStatusPanelLayout with two lightweight, native-styled
 * telemetry rows directly under Row 1 (Play time | FPS | Battery %):
 * - Row 2: %CPU (left) | %GPU (center) | RAM used/total/free e.g. "3GB/16GB/13GB" (right)
 * - Row 3: Board temp (left) | Battery temp (right)
 *
 * Reuses GameCube's native CpuHelper, GpuHelper, thermal helper (com.vivo.common.e), and
 * PhoneStatusPanelLayout's own ACTION_BATTERY_CHANGED receiver, and pauses all polling immediately
 * when collapsed or detached so gameplay overhead stays near zero.
 */
final class PerformanceStatsHooks {
    private static final String DEFAULT_PANEL_CLASS =
            "com.vivo.gameassistant.homegui.sideslide.controlcenter.statuspanel.PhoneStatusPanelLayout";
    private static final String CONTAINER_TAG = "vgu_perf_extra_stats";
    private static final long SAMPLE_INTERVAL_MS = 2000L;

    private final ClassLoader loader;
    private final RuntimeState state;
    private final DynamicTargets.PerfStatsTargets targets;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ScheduledExecutorService executor = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "VguPerfStats");
        t.setDaemon(true);
        t.setPriority(Thread.MIN_PRIORITY + 1);
        return t;
    });

    private final Map<ViewGroup, PanelController> controllers =
            Collections.synchronizedMap(new WeakHashMap<>());
    private final Set<Class<?>> hookedReceiverClasses =
            Collections.synchronizedSet(new HashSet<>());

    private volatile Class<?> statusPanelCls;
    private volatile Field lpTopToBottomField;
    private volatile Field lpTopToTopField;
    private volatile Field lpStartToStartField;
    private volatile Field lpEndToEndField;
    private volatile boolean lpFieldsResolved;

    // Cached reflection handles for GameCube's native status helpers
    private volatile Method statusModelCpuRatioMethod;
    private volatile Method statusModelGpuRatioMethod;
    private volatile Class<?> cpuHelperCls;
    private volatile Method cpuSingletonMethod;
    private volatile Method cpuCurFreqMethod;
    private volatile Method cpuMaxFreqMethod;
    private volatile Method cpuFallbackUsageMethod;
    private volatile Class<?> gpuHelperCls;
    private volatile Method gpuSingletonMethod;
    private volatile Method gpuUsageMethod;
    private volatile Class<?> tempHelperCls;
    private volatile Field tempPathField;
    private volatile Method tempReadLineMethod;
    private volatile Method tempBoardMethod;
    private volatile Method tempShellMethod;
    private volatile boolean nativeHelpersResolved;

    private PerformanceStatsHooks(ClassLoader loader, RuntimeState state, DynamicTargets.GameCubeTargets gameCubeTargets) {
        this.loader = loader;
        this.state = state;
        this.targets = gameCubeTargets != null ? gameCubeTargets.perfStats : null;
    }

    static void install(ClassLoader loader, RuntimeState state, DynamicTargets.GameCubeTargets targets) {
        if (loader == null || state == null) return;
        new PerformanceStatsHooks(loader, state, targets).apply();
    }

    private void apply() {
        String panelClassName = (targets != null && targets.statusPanelClass != null)
                ? targets.statusPanelClass : DEFAULT_PANEL_CLASS;
        try {
            statusPanelCls = XposedHelpers.findClass(panelClassName, loader);
        } catch (Throwable t) {
            GameUnlock.log("PERF_STATS_PANEL_MISS " + panelClassName + ": " + t.getClass().getSimpleName());
            return;
        }

        XposedBridge.hookAllConstructors(statusPanelCls, new XC_MethodHook() {
            @Override protected void afterHookedMethod(MethodHookParam p) {
                if (p.thisObject instanceof ViewGroup) {
                    onPanelConstructed((ViewGroup) p.thisObject);
                }
            }
        });

        hookLifecycleMethods();
        hookStatusModelCallback();
        state.addChangeListener(() -> main.post(this::refreshAllPanels));
        GameUnlock.log("PERF_STATS_READY class=" + panelClassName);
    }

    private void onPanelConstructed(ViewGroup panel) {
        if (panel == null) return;
        synchronized (controllers) {
            if (controllers.containsKey(panel) || panel.findViewWithTag(CONTAINER_TAG) != null) {
                return;
            }
        }
        PanelController controller = createAndAttachController(panel);
        if (controller != null) {
            controllers.put(panel, controller);
            hookBatteryReceiver(panel);
            seedBatteryFromStickyIntent(panel, controller);
            controller.applyVisibility(state.perfExtraStats());
        }
    }

    private PanelController createAndAttachController(ViewGroup panel) {
        Context ctx = panel.getContext();
        if (ctx == null) return null;

        int idPlayParent = resId(ctx, "play_game_parent");
        int idFpsParent = resId(ctx, "real_fps_parent");
        int idElecParent = resId(ctx, "electricity_parent");
        int idPlayVal = resId(ctx, "tv_play_game_value");
        int idFpsLabel = resId(ctx, "tv_remaining_real_fps");
        int idElecVal = resId(ctx, "tv_electricity_value");

        View playParent = idPlayParent != 0 ? panel.findViewById(idPlayParent) : null;
        View fpsParent = idFpsParent != 0 ? panel.findViewById(idFpsParent) : null;
        View elecParent = idElecParent != 0 ? panel.findViewById(idElecParent) : null;

        TextView sampleValTv = idPlayVal != 0 ? panel.findViewById(idPlayVal) : null;
        if (sampleValTv == null && idElecVal != 0) sampleValTv = panel.findViewById(idElecVal);
        TextView sampleLabelTv = findSampleLabelTextView(panel, playParent, idFpsLabel, idPlayVal, ctx);

        Typeface valTypeface = sampleValTv != null && sampleValTv.getTypeface() != null
                ? sampleValTv.getTypeface() : Typeface.create("sans-serif", Typeface.ITALIC);
        float valTextSizePx = sampleValTv != null && sampleValTv.getTextSize() > 0f
                ? sampleValTv.getTextSize() : dpFloat(ctx, 12f);
        ColorStateList valColors = sampleValTv != null && sampleValTv.getTextColors() != null
                ? sampleValTv.getTextColors() : ColorStateList.valueOf(Color.WHITE);
        float valLetterSpacing = sampleValTv != null ? sampleValTv.getLetterSpacing() : 0f;

        Typeface labelTypeface = sampleLabelTv != null && sampleLabelTv.getTypeface() != null
                ? sampleLabelTv.getTypeface() : Typeface.create("sans-serif", Typeface.NORMAL);
        float labelTextSizePx = sampleLabelTv != null && sampleLabelTv.getTextSize() > 0f
                ? sampleLabelTv.getTextSize() : dpFloat(ctx, 7f);
        ColorStateList labelColors = sampleLabelTv != null && sampleLabelTv.getTextColors() != null
                ? sampleLabelTv.getTextColors() : ColorStateList.valueOf(0x99FFFFFF);
        float labelLetterSpacing = sampleLabelTv != null ? sampleLabelTv.getLetterSpacing() : 0f;

        LinearLayout container = new LinearLayout(ctx);
        container.setId(View.generateViewId());
        container.setTag(CONTAINER_TAG);
        container.setOrientation(LinearLayout.VERTICAL);
        container.setClipChildren(false);
        container.setClipToPadding(false);

        boolean vi = isVietnamese(ctx);

        // Row 2: %CPU (left) | RAM used/total/free (center) | %GPU (right)
        RelativeLayout row2 = new RelativeLayout(ctx);
        row2.setClipChildren(false);
        row2.setClipToPadding(false);

        ColumnViews cpuCol = buildColumn(ctx, Gravity.START,
                vi ? "T\u1ea3i CPU" : "CPU Load",
                valTypeface, valTextSizePx, valColors, valLetterSpacing,
                labelTypeface, labelTextSizePx, labelColors, labelLetterSpacing);
        RelativeLayout.LayoutParams cpuLp = new RelativeLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cpuLp.addRule(RelativeLayout.ALIGN_PARENT_START);
        row2.addView(cpuCol.column, cpuLp);

        ColumnViews ramCol = buildColumn(ctx, Gravity.CENTER_HORIZONTAL,
                vi ? "RAM (d\u00f9ng/t\u1ed5ng/d\u01b0)" : "RAM (Used/Tot/Free)",
                valTypeface, valTextSizePx, valColors, valLetterSpacing,
                labelTypeface, labelTextSizePx, labelColors, labelLetterSpacing);
        RelativeLayout.LayoutParams ramLp = new RelativeLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ramLp.addRule(RelativeLayout.CENTER_HORIZONTAL);
        row2.addView(ramCol.column, ramLp);

        ColumnViews gpuCol = buildColumn(ctx, Gravity.END,
                vi ? "T\u1ea3i GPU" : "GPU Load",
                valTypeface, valTextSizePx, valColors, valLetterSpacing,
                labelTypeface, labelTextSizePx, labelColors, labelLetterSpacing);
        RelativeLayout.LayoutParams gpuLp = new RelativeLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        gpuLp.addRule(RelativeLayout.ALIGN_PARENT_END);
        row2.addView(gpuCol.column, gpuLp);

        // Row 3: Board temp (left) | Battery temp (right)
        RelativeLayout row3 = new RelativeLayout(ctx);
        row3.setClipChildren(false);
        row3.setClipToPadding(false);
        LinearLayout.LayoutParams row3Lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        row3Lp.topMargin = dp(ctx, 8);

        ColumnViews boardTempCol = buildColumn(ctx, Gravity.START,
                vi ? "Nhi\u1ec7t \u0111\u1ed9 bo" : "Board temp",
                valTypeface, valTextSizePx, valColors, valLetterSpacing,
                labelTypeface, labelTextSizePx, labelColors, labelLetterSpacing);
        RelativeLayout.LayoutParams boardLp = new RelativeLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        boardLp.addRule(RelativeLayout.ALIGN_PARENT_START);
        row3.addView(boardTempCol.column, boardLp);

        ColumnViews battTempCol = buildColumn(ctx, Gravity.END,
                vi ? "Nhi\u1ec7t \u0111\u1ed9 pin" : "Battery temp",
                valTypeface, valTextSizePx, valColors, valLetterSpacing,
                labelTypeface, labelTextSizePx, labelColors, labelLetterSpacing);
        RelativeLayout.LayoutParams battLp = new RelativeLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        battLp.addRule(RelativeLayout.ALIGN_PARENT_END);
        row3.addView(battTempCol.column, battLp);

        container.addView(row2, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        container.addView(row3, row3Lp);

        ViewGroup host = (playParent != null && playParent.getParent() instanceof ViewGroup)
                ? (ViewGroup) playParent.getParent()
                : panel;
        ViewGroup.MarginLayoutParams lp = createAnchoredLayoutParams(
                host, ctx, container, playParent, fpsParent, elecParent, sampleValTv);
        host.addView(container, lp);

        installSiblingBottomGuard(container, playParent, fpsParent, elecParent, ctx);

        return new PanelController(
                panel,
                container,
                cpuCol.valueView,
                gpuCol.valueView,
                ramCol.valueView,
                boardTempCol.valueView,
                battTempCol.valueView);
    }

    private TextView findSampleLabelTextView(ViewGroup panel, View playParent,
                                             int idFpsLabel, int idPlayVal, Context ctx) {
        if (idFpsLabel != 0) {
            View v = panel.findViewById(idFpsLabel);
            if (v instanceof TextView) return (TextView) v;
        }
        int idGameTimeUnit = resId(ctx, "game_time_percent");
        if (playParent instanceof ViewGroup) {
            ViewGroup pg = (ViewGroup) playParent;
            for (int i = 0; i < pg.getChildCount(); i++) {
                View child = pg.getChildAt(i);
                if (child instanceof TextView && child.getId() != idPlayVal && child.getId() != idGameTimeUnit) {
                    return (TextView) child;
                }
            }
        }
        return null;
    }

    private static final class ColumnViews {
        final LinearLayout column;
        final TextView valueView;

        ColumnViews(LinearLayout column, TextView valueView) {
            this.column = column;
            this.valueView = valueView;
        }
    }

    private ColumnViews buildColumn(Context ctx, int horizontalGravity, String label,
                                    Typeface valTf, float valSizePx, ColorStateList valColors, float valLs,
                                    Typeface lblTf, float lblSizePx, ColorStateList lblColors, float lblLs) {
        LinearLayout col = new LinearLayout(ctx);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(horizontalGravity);

        TextView valTv = new TextView(ctx);
        valTv.setTypeface(valTf);
        valTv.setTextSize(TypedValue.COMPLEX_UNIT_PX, valSizePx);
        valTv.setTextColor(valColors);
        valTv.setLetterSpacing(valLs);
        valTv.setMaxLines(1);
        valTv.setIncludeFontPadding(false);
        valTv.setGravity(horizontalGravity);
        valTv.setText("--");

        TextView lblTv = new TextView(ctx);
        lblTv.setTypeface(lblTf);
        lblTv.setTextSize(TypedValue.COMPLEX_UNIT_PX, lblSizePx);
        lblTv.setTextColor(lblColors);
        lblTv.setLetterSpacing(lblLs);
        lblTv.setMaxLines(1);
        lblTv.setEllipsize(TextUtils.TruncateAt.END);
        lblTv.setIncludeFontPadding(false);
        lblTv.setGravity(horizontalGravity);
        lblTv.setText(label);
        LinearLayout.LayoutParams lblLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lblLp.topMargin = dp(ctx, 1);

        LinearLayout.LayoutParams valLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        col.addView(valTv, valLp);
        col.addView(lblTv, lblLp);
        return new ColumnViews(col, valTv);
    }

    private ViewGroup.MarginLayoutParams createAnchoredLayoutParams(
            ViewGroup host, Context ctx, View container,
            View playParent, View fpsParent, View elecParent, TextView sampleValTv) {
        ViewGroup.LayoutParams rawLp = (ViewGroup.LayoutParams)
                XposedHelpers.callMethod(host, "generateDefaultLayoutParams");
        ViewGroup.MarginLayoutParams lp = rawLp instanceof ViewGroup.MarginLayoutParams
                ? (ViewGroup.MarginLayoutParams) rawLp
                : new ViewGroup.MarginLayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);

        resolveConstraintLayoutFields(ctx, lp, playParent, elecParent, sampleValTv);

        int baseTopGap = dp(ctx, 10);
        lp.height = ViewGroup.LayoutParams.WRAP_CONTENT;
        lp.bottomMargin = dp(ctx, 4);

        if (lpTopToBottomField != null && playParent != null && playParent.getId() != View.NO_ID) {
            try {
                lpTopToBottomField.setInt(lp, playParent.getId());
                lp.topMargin = baseTopGap;
                if (lpStartToStartField != null && lpEndToEndField != null) {
                    lpStartToStartField.setInt(lp, 0); // ConstraintSet.PARENT_ID
                    lpEndToEndField.setInt(lp, 0);
                    lp.width = 0; // MATCH_CONSTRAINT
                } else {
                    lp.width = ViewGroup.LayoutParams.MATCH_PARENT;
                }
                return lp;
            } catch (Throwable ignored) { }
        }

        // Ultimate fallback if topToBottom could not be bound
        lp.width = ViewGroup.LayoutParams.MATCH_PARENT;
        lp.topMargin = dp(ctx, 108);
        if (lpTopToTopField != null) {
            try { lpTopToTopField.setInt(lp, 0); } catch (Throwable ignored) { }
        }
        return lp;
    }

    private void resolveConstraintLayoutFields(Context ctx, ViewGroup.MarginLayoutParams sampleLp,
                                               View playParent, View elecParent, TextView sampleValTv) {
        if (lpFieldsResolved) return;
        lpFieldsResolved = true;
        Class<?> lpCls = sampleLp.getClass();

        lpTopToBottomField = findIntFieldIfExists(lpCls, "topToBottom");
        lpTopToTopField = findIntFieldIfExists(lpCls, "topToTop");
        lpStartToStartField = findIntFieldIfExists(lpCls, "startToStart");
        lpEndToEndField = findIntFieldIfExists(lpCls, "endToEnd");

        // Discover topToBottom dynamically from label TextView inside play_game_parent (skip unit/value TextViews)
        int idGameTimeUnit = resId(ctx, "game_time_percent");
        if (lpTopToBottomField == null && playParent instanceof ViewGroup && sampleValTv != null
                && sampleValTv.getId() != View.NO_ID) {
            int anchorId = sampleValTv.getId();
            ViewGroup pg = (ViewGroup) playParent;
            for (int i = 0; i < pg.getChildCount(); i++) {
                View child = pg.getChildAt(i);
                if (child == sampleValTv || (idGameTimeUnit != 0 && child.getId() == idGameTimeUnit)) {
                    continue;
                }
                ViewGroup.LayoutParams clp = child.getLayoutParams();
                if (clp != null && clp.getClass() == lpCls) {
                    java.util.List<Field> matches = new java.util.ArrayList<>();
                    for (Field f : lpCls.getFields()) {
                        if (f.getType() != int.class) continue;
                        try {
                            if (f.getInt(clp) == anchorId && f.getInt(sampleLp) == -1) {
                                matches.add(f);
                            }
                        } catch (Throwable ignored) { }
                    }
                    if (matches.size() == 1) {
                        lpTopToBottomField = matches.get(0);
                        break;
                    }
                }
            }
        }

        // Discover startToStart / endToEnd / topToTop by diffing playParent vs elecParent ConstraintLayout$b fields
        if (playParent != null && elecParent != null) {
            ViewGroup.LayoutParams pLp = playParent.getLayoutParams();
            ViewGroup.LayoutParams eLp = elecParent.getLayoutParams();
            if (pLp != null && eLp != null && pLp.getClass() == lpCls && eLp.getClass() == lpCls) {
                for (Field f : lpCls.getFields()) {
                    if (f.getType() != int.class) continue;
                    try {
                        int def = f.getInt(sampleLp);
                        if (def != -1) continue;
                        int pv = f.getInt(pLp);
                        int ev = f.getInt(eLp);
                        if (lpStartToStartField == null && pv == 0 && ev == -1) {
                            lpStartToStartField = f;
                        } else if (lpEndToEndField == null && pv == -1 && ev == 0) {
                            lpEndToEndField = f;
                        } else if (lpTopToTopField == null && pv == 0 && ev == 0
                                && !f.equals(lpStartToStartField) && !f.equals(lpEndToEndField)
                                && "i".equals(f.getName())) {
                            lpTopToTopField = f;
                        }
                    } catch (Throwable ignored) { }
                }
            }
        }

        // Known R8 field fallback for androidx.constraintlayout.widget.ConstraintLayout$b (verified on GameCube)
        if (lpTopToBottomField == null) {
            Field candI = findIntFieldIfExists(lpCls, "i");
            Field candJ = findIntFieldIfExists(lpCls, "j");
            try {
                if (candI != null && candJ != null
                        && candI.getInt(sampleLp) == -1 && candJ.getInt(sampleLp) == -1) {
                    lpTopToBottomField = candJ;
                    if (lpTopToTopField == null) lpTopToTopField = candI;
                }
            } catch (Throwable ignored) { }
        }
    }

    private static Field findIntFieldIfExists(Class<?> cls, String name) {
        try {
            Field f = cls.getField(name);
            return f.getType() == int.class ? f : null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private void installSiblingBottomGuard(final View container, final View playParent,
                                           final View fpsParent, final View elecParent, final Context ctx) {
        if (playParent == null && fpsParent == null && elecParent == null) return;
        final int baseGap = dp(ctx, 10);
        final boolean usingConstraintAnchor = lpTopToBottomField != null && playParent != null && playParent.getId() != View.NO_ID;
        View.OnLayoutChangeListener listener = (v, l, t, r, b, ol, ot, or, ob) -> {
            if (b == ob && t == ot) return;
            int playBottom = playParent != null ? playParent.getBottom() : 0;
            if (usingConstraintAnchor && playBottom <= 0) return;
            int fpsBottom = (fpsParent != null && fpsParent.getVisibility() != View.GONE) ? fpsParent.getBottom() : 0;
            int elecBottom = elecParent != null ? elecParent.getBottom() : 0;
            int maxBottom = Math.max(playBottom, Math.max(fpsBottom, elecBottom));
            if (maxBottom <= 0) return;

            int desiredMargin = usingConstraintAnchor
                    ? baseGap + Math.max(0, maxBottom - playBottom)
                    : maxBottom + baseGap;
            ViewGroup.LayoutParams cur = container.getLayoutParams();
            if (cur instanceof ViewGroup.MarginLayoutParams) {
                ViewGroup.MarginLayoutParams mlp = (ViewGroup.MarginLayoutParams) cur;
                if (Math.abs(mlp.topMargin - desiredMargin) > 1) {
                    mlp.topMargin = desiredMargin;
                    container.post(() -> {
                        if (container.isAttachedToWindow()) {
                            container.setLayoutParams(mlp);
                        }
                    });
                }
            }
        };
        if (playParent != null) playParent.addOnLayoutChangeListener(listener);
        if (fpsParent != null) fpsParent.addOnLayoutChangeListener(listener);
        if (elecParent != null) elecParent.addOnLayoutChangeListener(listener);
    }

    private void hookLifecycleMethods() {
        try {
            XposedHelpers.findAndHookMethod(statusPanelCls, "onAttachedToWindow", new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    if (!(p.thisObject instanceof ViewGroup)) return;
                    ViewGroup panel = (ViewGroup) p.thisObject;
                    PanelController c = controllers.get(panel);
                    if (c == null) return;
                    hookBatteryReceiver(panel);
                    seedBatteryFromStickyIntent(panel, c);
                    seedStatusModelFromField(panel, c);
                    c.setExpandedAndAttached(true);
                }
            });
        } catch (Throwable ignored) { }

        try {
            XposedHelpers.findAndHookMethod(statusPanelCls, "onDetachedFromWindow", new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    if (!(p.thisObject instanceof ViewGroup)) return;
                    PanelController c = controllers.get(p.thisObject);
                    if (c != null) c.setExpandedAndAttached(false);
                }
            });
        } catch (Throwable ignored) { }

        try {
            Method m = findSingleParamMethod(statusPanelCls, "onEdgeStateChanged");
            if (m != null) {
                XposedBridge.hookMethod(m, new XC_MethodHook() {
                    @Override protected void afterHookedMethod(MethodHookParam p) {
                        if (!(p.thisObject instanceof ViewGroup) || p.args == null || p.args.length == 0 || p.args[0] == null) {
                            return;
                        }
                        PanelController c = controllers.get(p.thisObject);
                        if (c == null) return;
                        String typeName = extractEnumName(p.args[0]);
                        if ("COLLAPSED".equals(typeName)) {
                            c.setCollecting(false);
                        } else if ("EXPANDED".equals(typeName) || "START_CONSUME_GLOBAL_EVENT".equals(typeName)) {
                            c.setCollecting(true);
                        }
                    }
                });
            }
        } catch (Throwable ignored) { }

        try {
            Method m = findSingleParamMethod(statusPanelCls, "onShowStateChanged");
            if (m != null) {
                XposedBridge.hookMethod(m, new XC_MethodHook() {
                    @Override protected void afterHookedMethod(MethodHookParam p) {
                        if (!(p.thisObject instanceof ViewGroup) || p.args == null || p.args.length == 0 || p.args[0] == null) {
                            return;
                        }
                        PanelController c = controllers.get(p.thisObject);
                        if (c == null) return;
                        Boolean collecting = extractBooleanGetter(p.args[0], "isStartCollectStatusData");
                        if (collecting != null) {
                            c.setCollecting(collecting);
                        }
                    }
                });
            }
        } catch (Throwable ignored) { }
    }

    private void hookStatusModelCallback() {
        try {
            Method target = null;
            for (Method m : statusPanelCls.getDeclaredMethods()) {
                Class<?>[] pt = m.getParameterTypes();
                if (pt.length == 2 && pt[1] == boolean.class && pt[0].getName().contains(".statuspanel.")) {
                    target = m;
                    break;
                }
            }
            if (target == null) return;
            target.setAccessible(true);
            XposedBridge.hookMethod(target, new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    if (!(p.thisObject instanceof ViewGroup) || p.args == null || p.args.length == 0 || p.args[0] == null) {
                        return;
                    }
                    PanelController c = controllers.get(p.thisObject);
                    if (c == null) return;
                    applyStatusModelObject(p.args[0], c);
                }
            });
        } catch (Throwable ignored) { }
    }

    private void seedStatusModelFromField(ViewGroup panel, PanelController controller) {
        try {
            for (Field f : statusPanelCls.getDeclaredFields()) {
                if (f.getType().getName().contains(".statuspanel.")
                        && !f.getType().isInterface()
                        && !View.class.isAssignableFrom(f.getType())
                        && !"com.vivo.gameassistant.homegui.sideslide.controlcenter.statuspanel.e".equals(f.getType().getName())
                        && hasAtLeastTwoNoArgFloatMethods(f.getType())) {
                    f.setAccessible(true);
                    Object model = f.get(panel);
                    if (model != null) {
                        applyStatusModelObject(model, controller);
                        break;
                    }
                }
            }
        } catch (Throwable ignored) { }
    }

    private void applyStatusModelObject(Object model, PanelController controller) {
        if (model == null || controller == null) return;
        try {
            resolveStatusModelAccessors(model.getClass());
            float cpuRatio = statusModelCpuRatioMethod != null
                    ? ((Float) statusModelCpuRatioMethod.invoke(model)).floatValue() : -1f;
            float gpuRatio = statusModelGpuRatioMethod != null
                    ? ((Float) statusModelGpuRatioMethod.invoke(model)).floatValue() : -1f;
            controller.onNativeStatusModel(cpuRatio, gpuRatio);
        } catch (Throwable ignored) { }
    }

    private static boolean hasAtLeastTwoNoArgFloatMethods(Class<?> cls) {
        int count = 0;
        for (Method m : cls.getDeclaredMethods()) {
            if (m.getParameterTypes().length == 0 && m.getReturnType() == float.class) {
                count++;
                if (count >= 2) return true;
            }
        }
        return false;
    }

    private void resolveStatusModelAccessors(Class<?> modelCls) {
        if (statusModelCpuRatioMethod != null && statusModelGpuRatioMethod != null) return;
        // PhoneStatusModel methods: b()=cpuFreq, c()=cpuRatio, d()=gpuFreq(int), e()=gpuRatio
        Method mC = findDeclaredNoArgMethod(modelCls, "c", float.class);
        Method mE = findDeclaredNoArgMethod(modelCls, "e", float.class);
        if (mC != null && mE != null) {
            statusModelCpuRatioMethod = mC;
            statusModelGpuRatioMethod = mE;
            return;
        }
        java.util.List<Method> floatGetters = new java.util.ArrayList<>();
        for (Method m : modelCls.getDeclaredMethods()) {
            if (m.getParameterTypes().length == 0 && m.getReturnType() == float.class) {
                m.setAccessible(true);
                floatGetters.add(m);
            }
        }
        floatGetters.sort((a, b) -> a.getName().compareTo(b.getName()));
        if (floatGetters.size() >= 3) {
            statusModelCpuRatioMethod = floatGetters.get(1);
            statusModelGpuRatioMethod = floatGetters.get(2);
        } else if (floatGetters.size() == 2) {
            statusModelCpuRatioMethod = floatGetters.get(0);
            statusModelGpuRatioMethod = floatGetters.get(1);
        }
    }

    private void hookBatteryReceiver(ViewGroup panel) {
        try {
            for (Field f : statusPanelCls.getDeclaredFields()) {
                if (android.content.BroadcastReceiver.class.isAssignableFrom(f.getType())) {
                    f.setAccessible(true);
                    Object recv = f.get(panel);
                    if (recv == null) continue;
                    final Class<?> recvCls = recv.getClass();
                    if (!hookedReceiverClasses.add(recvCls)) return;

                    Method onReceive = recvCls.getDeclaredMethod("onReceive", Context.class, Intent.class);
                    onReceive.setAccessible(true);
                    XposedBridge.hookMethod(onReceive, new XC_MethodHook() {
                        @Override protected void afterHookedMethod(MethodHookParam p) {
                            if (p.thisObject == null || p.args == null || p.args.length < 2
                                    || !(p.args[1] instanceof Intent)) {
                                return;
                            }
                            Intent intent = (Intent) p.args[1];
                            if (!Intent.ACTION_BATTERY_CHANGED.equals(intent.getAction())) return;
                            int tenths = intent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Integer.MIN_VALUE);
                            if (tenths <= 0 || tenths >= 1200) return;

                            ViewGroup owner = resolveOuterPanel(p.thisObject);
                            if (owner == null) return;
                            PanelController controller = controllers.get(owner);
                            if (controller != null) {
                                controller.updateBatteryTempTenths(tenths);
                            }
                        }
                    });
                    return;
                }
            }
        } catch (Throwable ignored) { }
    }

    private ViewGroup resolveOuterPanel(Object receiverObj) {
        try {
            for (Field f : receiverObj.getClass().getDeclaredFields()) {
                if (statusPanelCls != null && statusPanelCls.isAssignableFrom(f.getType())) {
                    f.setAccessible(true);
                    Object val = f.get(receiverObj);
                    if (val instanceof ViewGroup) return (ViewGroup) val;
                }
            }
        } catch (Throwable ignored) { }
        return null;
    }

    private void seedBatteryFromStickyIntent(ViewGroup panel, PanelController controller) {
        try {
            Context ctx = panel.getContext();
            if (ctx == null) return;
            Intent sticky = ctx.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            if (sticky == null) return;
            int tenths = sticky.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Integer.MIN_VALUE);
            if (tenths > 0 && tenths < 1200) {
                controller.updateBatteryTempTenths(tenths);
            }
        } catch (Throwable ignored) { }
    }

    private void refreshAllPanels() {
        PanelController[] snapshot;
        synchronized (controllers) {
            snapshot = controllers.values().toArray(new PanelController[0]);
        }
        boolean show = state.perfExtraStats();
        for (PanelController c : snapshot) {
            if (c != null) c.applyVisibility(show);
        }
    }

    private synchronized void ensureNativeHelpersResolved() {
        if (nativeHelpersResolved) return;
        nativeHelpersResolved = true;

        String cpuClsName = targets != null && targets.cpuHelperClass != null ? targets.cpuHelperClass : "ja.b";
        String cpuSing = targets != null && targets.cpuSingleton != null ? targets.cpuSingleton : "l";
        String cpuCur = targets != null && targets.cpuCurFreqMethod != null ? targets.cpuCurFreqMethod : "j";
        String cpuMax = targets != null && targets.cpuMaxFreqMethod != null ? targets.cpuMaxFreqMethod : "m";
        String cpuFb = targets != null && targets.cpuFallbackUsageMethod != null ? targets.cpuFallbackUsageMethod : "o";
        try {
            cpuHelperCls = XposedHelpers.findClass(cpuClsName, loader);
            cpuSingletonMethod = findDeclaredNoArgMethod(cpuHelperCls, cpuSing, null);
            cpuCurFreqMethod = findDeclaredNoArgMethod(cpuHelperCls, cpuCur, float.class);
            cpuMaxFreqMethod = findDeclaredNoArgMethod(cpuHelperCls, cpuMax, float.class);
            cpuFallbackUsageMethod = findDeclaredNoArgMethod(cpuHelperCls, cpuFb, float.class);
        } catch (Throwable ignored) { }

        String gpuClsName = targets != null && targets.gpuHelperClass != null ? targets.gpuHelperClass : "ja.c";
        String gpuSing = targets != null && targets.gpuSingleton != null ? targets.gpuSingleton : "b";
        String gpuUse = targets != null && targets.gpuUsageMethod != null ? targets.gpuUsageMethod : "c";
        try {
            gpuHelperCls = XposedHelpers.findClass(gpuClsName, loader);
            gpuSingletonMethod = findDeclaredNoArgMethod(gpuHelperCls, gpuSing, null);
            gpuUsageMethod = findDeclaredNoArgMethod(gpuHelperCls, gpuUse, float.class);
        } catch (Throwable ignored) { }

        String tempClsName = targets != null && targets.tempHelperClass != null ? targets.tempHelperClass : "com.vivo.common.e";
        String pathFld = targets != null && targets.tempPathField != null ? targets.tempPathField : "a";
        String readMeth = targets != null && targets.tempReadLineMethod != null ? targets.tempReadLineMethod : "f";
        String boardMeth = targets != null && targets.tempBoardMethod != null ? targets.tempBoardMethod : "a";
        String shellMeth = targets != null && targets.tempShellMethod != null ? targets.tempShellMethod : "b";
        try {
            tempHelperCls = XposedHelpers.findClass(tempClsName, loader);
            try {
                tempPathField = tempHelperCls.getDeclaredField(pathFld);
                tempPathField.setAccessible(true);
            } catch (Throwable ignored) { }
            try {
                tempReadLineMethod = tempHelperCls.getDeclaredMethod(readMeth, String.class);
                tempReadLineMethod.setAccessible(true);
            } catch (Throwable ignored) { }
            tempBoardMethod = findDeclaredNoArgMethod(tempHelperCls, boardMeth, int.class);
            tempShellMethod = findDeclaredNoArgMethod(tempHelperCls, shellMeth, double.class);
        } catch (Throwable ignored) { }
    }

    private final class PanelController {
        private final WeakReference<ViewGroup> panelRef;
        private final View container;
        private final TextView cpuValView;
        private final TextView gpuValView;
        private final TextView ramValView;
        private final TextView boardTempView;
        private final TextView battTempView;

        private final ActivityManager.MemoryInfo memInfo = new ActivityManager.MemoryInfo();
        private final byte[] procBuf = new byte[256];

        private volatile boolean attachedAndExpanded;
        private volatile boolean collecting = true;
        private volatile float lastNativeCpuRatio = -1f;
        private volatile float lastNativeGpuRatio = -1f;

        private ScheduledFuture<?> future;
        private boolean procStatDenied;
        private long prevProcTotal;
        private long prevProcIdle;
        private int tickCount;

        private String lastCpuStr = "";
        private String lastGpuStr = "";
        private String lastRamStr = "";
        private String lastBoardStr = "";
        private String lastBattStr = "";

        PanelController(ViewGroup panel, View container,
                        TextView cpuValView, TextView gpuValView, TextView ramValView,
                        TextView boardTempView, TextView battTempView) {
            this.panelRef = new WeakReference<>(panel);
            this.container = container;
            this.cpuValView = cpuValView;
            this.gpuValView = gpuValView;
            this.ramValView = ramValView;
            this.boardTempView = boardTempView;
            this.battTempView = battTempView;
        }

        void applyVisibility(boolean enabled) {
            container.setVisibility(enabled ? View.VISIBLE : View.GONE);
            updateTicker();
        }

        void setExpandedAndAttached(boolean attached) {
            this.attachedAndExpanded = attached;
            if (attached) {
                this.collecting = true;
            }
            applyVisibility(state.perfExtraStats());
        }

        void setCollecting(boolean collecting) {
            this.collecting = collecting;
            if (collecting) {
                this.attachedAndExpanded = true;
            }
            updateTicker();
        }

        void onNativeStatusModel(float cpuRatio, float gpuRatio) {
            if (cpuRatio >= 0f) this.lastNativeCpuRatio = cpuRatio;
            if (gpuRatio >= 0f) this.lastNativeGpuRatio = gpuRatio;
            // Provide instant frame-0 readout before the first background tick completes
            if (lastCpuStr.isEmpty() && cpuRatio >= 0f) {
                String cpuStr = clampPct(Math.round(cpuRatio * 100f)) + "%";
                setTextIfChanged(cpuValView, cpuStr, true, false, false, false);
            }
            if (gpuRatio >= 0f) {
                int pct = gpuRatio <= 1.05f ? Math.round(gpuRatio * 100f) : Math.round(gpuRatio);
                String gpuStr = clampPct(pct) + "%";
                setTextIfChanged(gpuValView, gpuStr, false, true, false, false);
            }
        }

        void updateBatteryTempTenths(final int tenths) {
            final String formatted = String.format(Locale.ROOT, "%.1f\u00b0C", tenths / 10.0f);
            if (Looper.myLooper() == Looper.getMainLooper()) {
                if (!formatted.equals(lastBattStr)) {
                    lastBattStr = formatted;
                    battTempView.setText(formatUnits(formatted));
                }
            } else {
                main.post(() -> {
                    if (!formatted.equals(lastBattStr)) {
                        lastBattStr = formatted;
                        battTempView.setText(formatUnits(formatted));
                    }
                });
            }
        }

        private synchronized void updateTicker() {
            boolean shouldRun = attachedAndExpanded && collecting && state.perfExtraStats() && panelRef.get() != null;
            if (shouldRun) {
                if (future == null || future.isCancelled() || future.isDone()) {
                    tickCount = 0;
                    future = executor.scheduleWithFixedDelay(this::sampleBackground, 0L, SAMPLE_INTERVAL_MS, TimeUnit.MILLISECONDS);
                }
            } else {
                if (future != null) {
                    future.cancel(false);
                    future = null;
                }
            }
        }

        private void sampleBackground() {
            ViewGroup panel = panelRef.get();
            if (panel == null || !attachedAndExpanded || !collecting || !state.perfExtraStats()) {
                return;
            }
            Context ctx = panel.getContext();
            if (ctx == null) return;

            ensureNativeHelpersResolved();

            final String cpuStr = readCpuPercentText();
            final String gpuStr = readGpuPercentText();
            final String ramStr = readRamText(ctx);
            final String boardStr = (tickCount % 2 == 0 || lastBoardStr.isEmpty()) ? readBoardTempText() : null;
            tickCount++;

            main.post(() -> {
                ViewGroup attachedPanel = panelRef.get();
                if (attachedPanel == null || !attachedPanel.isAttachedToWindow()
                        || !attachedAndExpanded || !collecting || !state.perfExtraStats()) {
                    return;
                }
                if (cpuStr != null) setTextIfChanged(cpuValView, cpuStr, true, false, false, false);
                if (gpuStr != null) setTextIfChanged(gpuValView, gpuStr, false, true, false, false);
                if (ramStr != null) setTextIfChanged(ramValView, ramStr, false, false, true, false);
                if (boardStr != null) setTextIfChanged(boardTempView, boardStr, false, false, false, true);
            });
        }

        private void setTextIfChanged(TextView tv, String text, boolean isCpu, boolean isGpu, boolean isRam, boolean isBoard) {
            if (isCpu) {
                if (text.equals(lastCpuStr)) return;
                lastCpuStr = text;
            } else if (isGpu) {
                if (text.equals(lastGpuStr)) return;
                lastGpuStr = text;
            } else if (isRam) {
                if (text.equals(lastRamStr)) return;
                lastRamStr = text;
            } else if (isBoard) {
                if (text.equals(lastBoardStr)) return;
                lastBoardStr = text;
            }
            tv.setText(formatUnits(text));
        }

        private String readCpuPercentText() {
            int pct = -1;
            if (!procStatDenied) {
                pct = sampleProcStatCpuPercent();
            }
            if (pct < 0) {
                pct = sampleGameCubeCpuHelperPercent();
            }
            if (pct < 0 && lastNativeCpuRatio >= 0f) {
                pct = clampPct(Math.round(lastNativeCpuRatio * 100f));
            }
            return pct >= 0 ? (pct + "%") : "--";
        }

        private int sampleProcStatCpuPercent() {
            try (FileInputStream fis = new FileInputStream("/proc/stat")) {
                int len = fis.read(procBuf);
                if (len < 10) return -1;
                if (procBuf[0] != 'c' || procBuf[1] != 'p' || procBuf[2] != 'u' || procBuf[3] != ' ') {
                    return -1;
                }
                int end = 0;
                while (end < len && procBuf[end] != '\n' && procBuf[end] != '\r') end++;

                long total = 0L;
                long idle = 0L;
                int col = 0;
                int i = 4;
                while (i < end && col <= 7) {
                    while (i < end && procBuf[i] == ' ') i++;
                    if (i >= end) break;
                    long val = 0L;
                    boolean hasDigits = false;
                    while (i < end) {
                        byte b = procBuf[i];
                        if (b >= '0' && b <= '9') {
                            val = val * 10L + (b - '0');
                            hasDigits = true;
                            i++;
                        } else {
                            break;
                        }
                    }
                    if (!hasDigits) break;
                    total += val;
                    if (col == 3) idle = val;
                    col++;
                }
                if (col < 4 || total <= 0L) return -1;

                long prevT = prevProcTotal;
                long prevI = prevProcIdle;
                prevProcTotal = total;
                prevProcIdle = idle;

                if (prevT > 0L && total > prevT) {
                    long dTotal = total - prevT;
                    long dIdle = Math.max(0L, idle - prevI);
                    long busy = Math.max(0L, dTotal - dIdle);
                    return clampPct((int) Math.round((busy * 100.0) / dTotal));
                }
                return -1;
            } catch (SecurityException se) {
                procStatDenied = true;
                return -1;
            } catch (Throwable t) {
                if (t instanceof java.io.FileNotFoundException) {
                    procStatDenied = true;
                }
                return -1;
            }
        }

        private int sampleGameCubeCpuHelperPercent() {
            if (cpuSingletonMethod == null) return -1;
            try {
                Object helper = cpuSingletonMethod.invoke(null);
                if (helper == null) return -1;
                if (cpuCurFreqMethod != null && cpuMaxFreqMethod != null) {
                    float cur = ((Float) cpuCurFreqMethod.invoke(helper)).floatValue();
                    float max = ((Float) cpuMaxFreqMethod.invoke(helper)).floatValue();
                    if (cur > 0f && max > 0f) {
                        return clampPct(Math.round((cur / max) * 100f));
                    }
                }
                if (cpuFallbackUsageMethod != null) {
                    float ratio = ((Float) cpuFallbackUsageMethod.invoke(helper)).floatValue();
                    if (ratio >= 0f) {
                        return clampPct(Math.round(ratio * 100f));
                    }
                }
            } catch (Throwable ignored) { }
            return -1;
        }

        private String readGpuPercentText() {
            float ratio = -1f;
            if (gpuSingletonMethod != null && gpuUsageMethod != null) {
                try {
                    Object helper = gpuSingletonMethod.invoke(null);
                    if (helper != null) {
                        ratio = ((Float) gpuUsageMethod.invoke(helper)).floatValue();
                    }
                } catch (Throwable ignored) { }
            }
            if (ratio <= 0f && lastNativeGpuRatio > 0f) {
                ratio = lastNativeGpuRatio;
            }
            if (ratio < 0f) return "--";
            int pct = ratio <= 1.05f ? Math.round(ratio * 100f) : Math.round(ratio);
            return clampPct(pct) + "%";
        }

        private String readRamText(Context ctx) {
            try {
                ActivityManager am = (ActivityManager) ctx.getSystemService(Context.ACTIVITY_SERVICE);
                if (am == null) return "--";
                am.getMemoryInfo(memInfo);
                long totalMem = memInfo.totalMem;
                if (totalMem <= 0L) return "--";
                long availMem = Math.max(0L, Math.min(totalMem, memInfo.availMem));
                long usedMem = totalMem - availMem;
                int totalGb = Math.max(1, (int) ((totalMem + 500_000_000L) / 1_000_000_000L));
                int totalTenths = totalGb * 10;
                // Exact HALF_UP to 0.1 GB (e.g. 3.55 -> 3.6, 3.67 -> 3.7) while keeping used + free == total.
                int usedTenths = (int) ((usedMem * totalTenths * 2L + totalMem) / (2L * totalMem));
                if (usedTenths < 0) usedTenths = 0;
                else if (usedTenths > totalTenths) usedTenths = totalTenths;
                int freeTenths = totalTenths - usedTenths;
                return formatGbTenths(usedTenths) + "/" + formatGbTenths(totalTenths) + "/" + formatGbTenths(freeTenths);
            } catch (Throwable ignored) {
                return "--";
            }
        }

        private String readBoardTempText() {
            if (tempHelperCls == null) return "--";
            // 1. Read GameCube's already-resolved board thermal file directly via com.vivo.common.e.f(e.a)
            try {
                if (tempPathField != null && tempReadLineMethod != null) {
                    Object pathObj = tempPathField.get(null);
                    if (pathObj instanceof String && !((String) pathObj).isEmpty()) {
                        Object lineObj = tempReadLineMethod.invoke(null, pathObj);
                        if (lineObj instanceof String) {
                            double val = normalizeTempC(Double.parseDouble(((String) lineObj).trim()));
                            if (val > 0.0 && val < 120.0) {
                                return String.format(Locale.ROOT, "%.1f\u00b0C", val);
                            }
                        }
                    }
                }
            } catch (Throwable ignored) { }

            // 2. Fallback to FtDeviceInfo.getBoardTempure() via com.vivo.common.e.a()
            try {
                if (tempBoardMethod != null) {
                    int raw = ((Integer) tempBoardMethod.invoke(null)).intValue();
                    if (raw > 0) {
                        double val = normalizeTempC(raw);
                        if (val > 0.0 && val < 120.0) {
                            return Math.round(val) == val
                                    ? (((int) val) + "\u00b0C")
                                    : String.format(Locale.ROOT, "%.1f\u00b0C", val);
                        }
                    }
                }
            } catch (Throwable ignored) { }

            // 3. Fallback to GameCube shell thermal helper com.vivo.common.e.b()
            try {
                if (tempShellMethod != null) {
                    double shell = ((Double) tempShellMethod.invoke(null)).doubleValue();
                    if (Double.isFinite(shell)) {
                        double val = normalizeTempC(shell);
                        if (val > 0.0 && val < 120.0) {
                            return String.format(Locale.ROOT, "%.1f\u00b0C", val);
                        }
                    }
                }
            } catch (Throwable ignored) { }

            return "--";
        }
    }

    private static String formatGbTenths(int tenths) {
        int whole = tenths / 10;
        int frac = tenths % 10;
        return frac == 0 ? (whole + "GB") : (whole + "." + frac + "GB");
    }

    private static double normalizeTempC(double raw) {
        if (raw >= 1000.0) return raw / 1000.0;
        if (raw >= 150.0) return raw / 10.0;
        return raw;
    }

    private static int clampPct(int v) {
        return Math.max(0, Math.min(100, v));
    }

    private static CharSequence formatUnits(String text) {
        if (text == null || text.isEmpty() || "--".equals(text)) return text;
        SpannableString span = null;
        int i = 0;
        int len = text.length();
        while (i < len) {
            int start = -1;
            int end = -1;
            char ch = text.charAt(i);
            if (ch == '%' || ch == '/') {
                start = i;
                end = i + 1;
            } else if (ch == 'G' && i + 1 < len && text.charAt(i + 1) == 'B') {
                start = i;
                end = (i + 2 < len && text.charAt(i + 2) == '/') ? (i + 3) : (i + 2);
            } else if (ch == '\u00b0' && i + 1 < len && text.charAt(i + 1) == 'C') {
                start = i;
                end = i + 2;
            }
            if (start >= 0) {
                if (span == null) span = new SpannableString(text);
                span.setSpan(new RelativeSizeSpan(0.75f), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                i = end;
            } else {
                i++;
            }
        }
        return span != null ? span : text;
    }

    private static Method findSingleParamMethod(Class<?> cls, String name) {
        for (Method m : cls.getDeclaredMethods()) {
            if (name.equals(m.getName()) && m.getParameterTypes().length == 1) {
                m.setAccessible(true);
                return m;
            }
        }
        return null;
    }

    private static Method findDeclaredNoArgMethod(Class<?> cls, String name, Class<?> expectedRet) {
        try {
            Method m = cls.getDeclaredMethod(name);
            if (expectedRet == null || m.getReturnType() == expectedRet) {
                m.setAccessible(true);
                return m;
            }
        } catch (Throwable ignored) { }
        return null;
    }

    private static String extractEnumName(Object eventObj) {
        try {
            Method m = eventObj.getClass().getDeclaredMethod("a");
            m.setAccessible(true);
            Object res = m.invoke(eventObj);
            if (res instanceof Enum<?>) return ((Enum<?>) res).name();
        } catch (Throwable ignored) { }
        for (Method m : eventObj.getClass().getDeclaredMethods()) {
            if (m.getParameterTypes().length == 0 && Enum.class.isAssignableFrom(m.getReturnType())) {
                try {
                    m.setAccessible(true);
                    Object res = m.invoke(eventObj);
                    if (res instanceof Enum<?>) return ((Enum<?>) res).name();
                } catch (Throwable ignored) { }
            }
        }
        return null;
    }

    private static Boolean extractBooleanGetter(Object eventObj, String preferredName) {
        try {
            Method m = eventObj.getClass().getDeclaredMethod(preferredName);
            m.setAccessible(true);
            Object res = m.invoke(eventObj);
            if (res instanceof Boolean) return (Boolean) res;
        } catch (Throwable ignored) { }
        for (Method m : eventObj.getClass().getDeclaredMethods()) {
            if (m.getParameterTypes().length == 0 && m.getReturnType() == boolean.class) {
                try {
                    m.setAccessible(true);
                    Object res = m.invoke(eventObj);
                    if (res instanceof Boolean) return (Boolean) res;
                } catch (Throwable ignored) { }
            }
        }
        return null;
    }

    private static int resId(Context ctx, String name) {
        try {
            return ctx.getResources().getIdentifier(name, "id", "com.vivo.gamecube");
        } catch (Throwable ignored) {
            return 0;
        }
    }

    private static int dp(Context ctx, float dp) {
        return Math.max(1, Math.round(dpFloat(ctx, dp)));
    }

    private static float dpFloat(Context ctx, float dp) {
        return TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, dp, ctx.getResources().getDisplayMetrics());
    }

    private static boolean isVietnamese(Context ctx) {
        try {
            Configuration cfg = ctx.getResources().getConfiguration();
            if (!cfg.getLocales().isEmpty()) {
                return "vi".equalsIgnoreCase(cfg.getLocales().get(0).getLanguage());
            }
        } catch (Throwable ignored) { }
        return "vi".equalsIgnoreCase(Locale.getDefault().getLanguage());
    }
}
