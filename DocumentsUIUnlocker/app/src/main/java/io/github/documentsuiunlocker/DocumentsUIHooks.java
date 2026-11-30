package io.github.documentsuiunlocker;

import android.app.Activity;
import android.database.Cursor;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Iterator;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;

/**
 * Hooks targeting com.android.documentsui (DocumentsUI, Android 15 / versionCode 35).
 *
 * Verified hook points (from jadx decompile of Files_15.apk):
 *  1. base/Shared.shouldRestrictStorageAccessFramework(Activity) -> force false.
 *  2. base/DocumentInfo.isBlockedFromTree() -> force false (unblocks Android/data, Android/obb).
 *  3. base/DocumentInfo.updateFromCursor(Cursor, UserId, String) -> strip FLAG_BLOCKED (0x8000).
 *  4. roots/ProvidersCache.getMatchingRootsBlocking(State) -> ensure primary root always present,
 *     inject a "Root (/)" entry. Also hooks static ProvidersAccess.getMatchingRoots as backup.
 *  5. picker/PickFragment.setPickTarget(int,int,boolean,DocumentInfo) -> force restrictScopeStorage=false.
 */
public class DocumentsUIHooks {

    private static final String TAG = HookEntry.TAG;

    private static final int FLAG_BLOCKED_FROM_TREE = 0x8000; // 32768, from DocumentInfo.isBlockedFromTree
    private static final int FLAG_SUPPORTS_CREATE = 0x1;
    private static final int FLAG_LOCAL_ONLY = 0x2;
    private static final int FLAG_SUPPORTS_RECENTS = 0x4;
    private static final int FLAG_SUPPORTS_SEARCH = 0x8;
    private static final int FLAG_SUPPORTS_CHILDREN = 0x10;

    private static final String ESP_AUTHORITY = "com.android.externalstorage.documents";
    private static final String PRIMARY_ROOT_ID = "primary";
    private static final String ROOTFS_ROOT_ID = "rootfs"; // matches ExternalStorageHooks resolver
    private static final int DERIVED_TYPE_STORAGE = 7; // RootInfo.deriveFields(): isExternalStorage -> 7

    public static void start(final ClassLoader cl) {
        hookShouldRestrictStorageAccessFramework(cl);
        hookIsBlockedFromTree(cl);
        hookUpdateFromCursorStripBlocked(cl);
        hookGetMatchingRoots(cl);
        hookSetPickTarget(cl);
    }

    // ------------------------------------------------------------------ 1
    private static void hookShouldRestrictStorageAccessFramework(final ClassLoader cl) {
        try {
            XposedHelpers.findAndHookMethod(
                    "com.android.documentsui.base.Shared", cl,
                    "shouldRestrictStorageAccessFramework", Activity.class,
                    new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            param.setResult(false);
                        }
                    });
            XposedBridge.log(TAG + ": hooked Shared.shouldRestrictStorageAccessFramework -> false");
        } catch (Throwable t) {
            XposedBridge.log(TAG + ": FAILED hookShouldRestrictStorageAccessFramework: " + t);
        }
    }

    // ------------------------------------------------------------------ 2
    private static void hookIsBlockedFromTree(final ClassLoader cl) {
        try {
            XposedHelpers.findAndHookMethod(
                    "com.android.documentsui.base.DocumentInfo", cl,
                    "isBlockedFromTree",
                    new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            param.setResult(false);
                        }
                    });
            XposedBridge.log(TAG + ": hooked DocumentInfo.isBlockedFromTree -> false");
        } catch (Throwable t) {
            XposedBridge.log(TAG + ": FAILED hookIsBlockedFromTree: " + t);
        }
    }

    // ------------------------------------------------------------------ 3
    private static void hookUpdateFromCursorStripBlocked(final ClassLoader cl) {
        try {
            XposedHelpers.findAndHookMethod(
                    "com.android.documentsui.base.DocumentInfo", cl,
                    "updateFromCursor", Cursor.class,
                    "com.android.documentsui.base.UserId", String.class,
                    new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            try {
                                Object doc = param.thisObject;
                                if (doc == null) return;
                                int flags = XposedHelpers.getIntField(doc, "flags");
                                if ((flags & FLAG_BLOCKED_FROM_TREE) != 0) {
                                    XposedHelpers.setIntField(doc, "flags", flags & ~FLAG_BLOCKED_FROM_TREE);
                                }
                            } catch (Throwable t) {
                                XposedBridge.log(TAG + ": updateFromCursor strip error: " + t);
                            }
                        }
                    });
            XposedBridge.log(TAG + ": hooked DocumentInfo.updateFromCursor (strip FLAG_BLOCKED)");
        } catch (Throwable t) {
            XposedBridge.log(TAG + ": FAILED hookUpdateFromCursorStripBlocked: " + t);
        }
    }

    // ------------------------------------------------------------------ 5
    private static void hookSetPickTarget(final ClassLoader cl) {
        try {
            XposedHelpers.findAndHookMethod(
                    "com.android.documentsui.picker.PickFragment", cl,
                    "setPickTarget", int.class, int.class, boolean.class,
                    "com.android.documentsui.base.DocumentInfo",
                    new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            // arg index 2 = boolean restrictScopeStorage; force it off
                            if (param.args != null && param.args.length > 2) {
                                param.args[2] = false;
                            }
                        }
                    });
            XposedBridge.log(TAG + ": hooked PickFragment.setPickTarget (restrictScopeStorage=false)");
        } catch (Throwable t) {
            XposedBridge.log(TAG + ": FAILED hookSetPickTarget: " + t);
        }
    }

    // ------------------------------------------------------------------ 4
    private static void hookGetMatchingRoots(final ClassLoader cl) {
        final XC_MethodHook rootsHook = new XC_MethodHook() {
            @Override
            @SuppressWarnings("unchecked")
            protected void afterHookedMethod(MethodHookParam param) {
                try {
                    Object result = param.getResult();
                    if (!(result instanceof Collection)) {
                        return;
                    }
                    Collection<Object> original = (Collection<Object>) result;
                    ArrayList<Object> list = new ArrayList<>(original);

                    Class<?> rootInfoCls = XposedHelpers.findClass("com.android.documentsui.base.RootInfo", cl);
                    Class<?> userIdCls = XposedHelpers.findClass("com.android.documentsui.base.UserId", cl);
                    Object currentUser = userIdCls.getField("CURRENT_USER").get(null);

                    boolean hasPrimary = false;
                    boolean hasRootfs = false;
                    for (Object o : list) {
                        if (o == null) continue;
                        String auth = (String) readField(o, "authority");
                        String rid = (String) readField(o, "rootId");
                        if (ESP_AUTHORITY.equals(auth) && PRIMARY_ROOT_ID.equals(rid)) hasPrimary = true;
                        if (ROOTFS_ROOT_ID.equals(rid)) hasRootfs = true;
                    }

                    if (!hasPrimary) {
                        Object primary = buildRoot(rootInfoCls, currentUser,
                                ESP_AUTHORITY, PRIMARY_ROOT_ID, PRIMARY_ROOT_ID + ":",
                                "Internal storage", null,
                                FLAG_SUPPORTS_CREATE | FLAG_LOCAL_ONLY | FLAG_SUPPORTS_RECENTS
                                        | FLAG_SUPPORTS_SEARCH | FLAG_SUPPORTS_CHILDREN);
                        list.add(primary);
                        XposedBridge.log(TAG + ": injected missing primary (sdcard) root into sidebar");
                    }

                    if (!hasRootfs) {
                        Object rootfs = buildRoot(rootInfoCls, currentUser,
                                ESP_AUTHORITY, ROOTFS_ROOT_ID, ROOTFS_ROOT_ID + ":",
                                "Root (/)", "Root filesystem /",
                                FLAG_SUPPORTS_CREATE | FLAG_LOCAL_ONLY | FLAG_SUPPORTS_SEARCH
                                        | FLAG_SUPPORTS_CHILDREN);
                        list.add(rootfs);
                        XposedBridge.log(TAG + ": injected Root (/) root into sidebar");
                    }

                    param.setResult(list);
                } catch (Throwable t) {
                    XposedBridge.log(TAG + ": getMatchingRoots afterHook error: " + t);
                }
            }
        };

        // Primary entry point for the sidebar (RootsLoader) and pickers.
        try {
            XposedHelpers.findAndHookMethod(
                    "com.android.documentsui.roots.ProvidersCache", cl,
                    "getMatchingRootsBlocking", "com.android.documentsui.base.State", rootsHook);
            XposedBridge.log(TAG + ": hooked ProvidersCache.getMatchingRootsBlocking");
        } catch (Throwable t) {
            XposedBridge.log(TAG + ": FAILED hook ProvidersCache.getMatchingRootsBlocking: " + t);
        }

        // Backup: static filter used internally. Dedup checks above prevent duplicates.
        try {
            XposedHelpers.findAndHookMethod(
                    "com.android.documentsui.roots.ProvidersAccess", cl,
                    "getMatchingRoots", Collection.class, "com.android.documentsui.base.State", rootsHook);
            XposedBridge.log(TAG + ": hooked ProvidersAccess.getMatchingRoots (backup)");
        } catch (Throwable t) {
            XposedBridge.log(TAG + ": (backup) ProvidersAccess.getMatchingRoots not hooked: " + t);
        }
    }

    // ------------------------------------------------------------ helpers

    private static Object readField(Object obj, String name) {
        try {
            Field f = obj.getClass().getField(name);
            return f.get(obj);
        } catch (Throwable t) {
            return null;
        }
    }

    /**
     * Build a RootInfo instance via reflection. RootInfo fields are public (verified in decompile).
     */
    private static Object buildRoot(Class<?> rootInfoCls, Object userId,
                                    String authority, String rootId, String documentId,
                                    String title, String summary, int flags) throws Exception {
        Object root = rootInfoCls.getDeclaredConstructor().newInstance();
        set(root, "userId", userId);
        set(root, "authority", authority);
        set(root, "rootId", rootId);
        set(root, "documentId", documentId);
        set(root, "title", title);
        if (summary != null) set(root, "summary", summary);
        setInt(root, "flags", flags);
        setInt(root, "icon", 0);
        setLong(root, "availableBytes", -1L);
        set(root, "mimeTypes", null);
        set(root, "queryArgs", null);
        setInt(root, "derivedType", DERIVED_TYPE_STORAGE); // groups with storage entries
        setInt(root, "derivedIcon", 0); // 0 -> loadPackageIcon(authority) at runtime
        return root;
    }

    private static void set(Object obj, String name, Object value) {
        try {
            Field f = obj.getClass().getField(name);
            f.set(obj, value);
        } catch (Throwable ignored) {
        }
    }

    private static void setInt(Object obj, String name, int value) {
        try {
            Field f = obj.getClass().getField(name);
            f.setInt(obj, value);
        } catch (Throwable ignored) {
        }
    }

    private static void setLong(Object obj, String name, long value) {
        try {
            Field f = obj.getClass().getField(name);
            f.setLong(obj, value);
        } catch (Throwable ignored) {
        }
    }
}
