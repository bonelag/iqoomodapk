package io.github.documentsuiunlocker;

import android.database.Cursor;
import android.database.MatrixCursor;
import android.os.CancellationSignal;
import android.os.ParcelFileDescriptor;
import android.os.StatFs;
import android.webkit.MimeTypeMap;

import java.io.File;
import java.io.FileNotFoundException;
import java.lang.reflect.Method;
import java.util.regex.Pattern;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;

/**
 * Hooks targeting com.android.externalstorage (ExternalStorageProvider).
 *
 * Implements virtual root "rootfs" and hooks FileSystemProvider methods so that calls to
 * authority "com.android.externalstorage.documents" for rootfs succeed.
 */
public class ExternalStorageHooks {

    private static final String TAG = HookEntry.TAG;
    private static final String ESP_CLASS = "com.android.externalstorage.ExternalStorageProvider";

    private static final String ROOTFS = "rootfs";
    private static final String ROOTFS_PREFIX = "rootfs:";
    private static final String MIME_DIR = "vnd.android.document/directory";

    private static final int ROOTFS_ROOT_FLAGS = 0x1 | 0x2 | 0x8 | 0x10 | 0x20;

    private static final String[] DEFAULT_DOC_COLS = {
            "_id", "document_id", "mime_type", "_display_name",
            "last_modified", "flags", "_size", "summary"
    };
    private static final String[] DEFAULT_ROOT_COLS = {
            "root_id", "title", "summary", "document_id", "flags",
            "available_bytes", "capacity_bytes", "mime_types", "icon"
    };

    private static final Pattern BLOCKER_NAME =
            Pattern.compile("(?i)(block|hide|restrict|forbid|deny|disallow|cannot|notallow|escape|underroot)");
    private static final Pattern RESOLVER_NAME =
            Pattern.compile("(?i)(docid|file|path|resolve|fordoc)");

    public static void start(ClassLoader cl) {
        Class<?> esp;
        try {
            esp = XposedHelpers.findClass(ESP_CLASS, cl);
        } catch (Throwable t) {
            XposedBridge.log(TAG + ": ESP class not found (scope com.android.externalstorage off?): " + t);
            return;
        }

        hookBooleanBlockers(esp);
        hookDocIdResolverForRootfs(esp);

        hookQueryRoots(esp, cl);
        hookQueryDocument(esp, cl);
        hookQueryChildDocuments(esp, cl);
        hookOpenDocument(esp, cl);
        hookGetDocumentType(esp, cl);
        hookIsChildDocument(esp, cl);
        hookCreateDocument(esp, cl);
        hookDeleteDocument(esp, cl);
        hookRenameDocument(esp, cl);

        XposedBridge.log(TAG + ": ESP hooks registered for virtual root 'rootfs'");
    }

    // ============================================================ helpers

    private static void hookMethod(Class<?> target, String methodName, Object... parameterTypesAndCallback) {
        try {
            XposedHelpers.findAndHookMethod(target, methodName, parameterTypesAndCallback);
            log("hooked " + target.getSimpleName() + "." + methodName);
        } catch (NoSuchMethodError e) {
            Class<?> sup = target.getSuperclass();
            if (sup != null && sup != Object.class) {
                try {
                    XposedHelpers.findAndHookMethod(sup, methodName, parameterTypesAndCallback);
                    log("hooked " + sup.getSimpleName() + "." + methodName + " (inherited)");
                    return;
                } catch (Throwable t) {
                    log("FAILED hook superclass " + sup.getSimpleName() + "." + methodName + ": " + t);
                }
            }
            log("FAILED hook " + target.getSimpleName() + "." + methodName + ": " + e);
        } catch (Throwable t) {
            log("FAILED hook " + target.getSimpleName() + "." + methodName + ": " + t);
        }
    }

    private static boolean isRootfs(String docId) {
        return docId != null && (docId.equals(ROOTFS) || docId.equals(ROOTFS_PREFIX) || docId.startsWith(ROOTFS_PREFIX));
    }

    private static File resolveRootfs(String docId) {
        if (docId == null || docId.equals(ROOTFS) || docId.equals(ROOTFS_PREFIX)) {
            return new File("/");
        }
        String path = docId.startsWith(ROOTFS_PREFIX) ? docId.substring(ROOTFS_PREFIX.length()) : docId;
        if (path.isEmpty()) path = "/";
        return new File(path);
    }

    private static String docIdOf(File f) {
        String p = f.getAbsolutePath();
        if (p.equals("/")) return ROOTFS_PREFIX;
        return ROOTFS_PREFIX + p;
    }

    private static String guessMime(String name) {
        String ext = null;
        int dot = name.lastIndexOf('.');
        if (dot > 0 && dot < name.length() - 1) ext = name.substring(dot + 1).toLowerCase();
        if (ext != null) {
            try {
                String mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext);
                if (mime != null) return mime;
            } catch (Throwable ignored) {
            }
        }
        return "application/octet-stream";
    }

    private static String[] colsOrDefault(String[] projection, String[] def) {
        if (projection != null && projection.length > 0) return projection;
        return def;
    }

    private static Object[] docRow(String[] cols, String docId, File f, String displayName) {
        Object[] row = new Object[cols.length];
        boolean isDir = f.isDirectory();
        String mime = isDir ? MIME_DIR : guessMime(f.getName());
        int flags = isDir ? (0x8 | 0x40) : (0x1 | 0x2 | 0x40);
        long size = isDir ? 0 : f.length();
        long modified = f.lastModified();
        for (int i = 0; i < cols.length; i++) {
            String c = cols[i] == null ? "" : cols[i].toLowerCase();
            if (c.equals("_id") || c.equals("document_id")) row[i] = docId;
            else if (c.equals("mime_type")) row[i] = mime;
            else if (c.equals("_display_name")) row[i] = displayName;
            else if (c.equals("last_modified")) row[i] = modified;
            else if (c.equals("flags")) row[i] = flags;
            else if (c.equals("_size")) row[i] = size;
            else row[i] = null;
        }
        return row;
    }

    private static MatrixCursor docCursor(String[] cols, String docId, File f, String displayName) {
        MatrixCursor mc = new MatrixCursor(cols);
        mc.addRow(docRow(cols, docId, f, displayName));
        return mc;
    }

    private static void log(String msg) {
        XposedBridge.log(TAG + ": [ESP] " + msg);
    }

    // ============================================================ provider hooks

    private static void hookQueryRoots(Class<?> esp, ClassLoader cl) {
        try {
            XposedHelpers.findAndHookMethod(esp, "queryRoots", String[].class, new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    try {
                        Cursor original = (Cursor) param.getResult();
                        String[] cols = (original != null) ? original.getColumnNames() : DEFAULT_ROOT_COLS;
                        MatrixCursor mc = new MatrixCursor(cols);
                        if (original != null) {
                            original.moveToPosition(-1);
                            while (original.moveToNext()) {
                                Object[] row = new Object[cols.length];
                                for (int i = 0; i < cols.length; i++) {
                                    switch (original.getType(i)) {
                                        case Cursor.FIELD_TYPE_NULL: row[i] = null; break;
                                        case Cursor.FIELD_TYPE_INTEGER: row[i] = original.getLong(i); break;
                                        case Cursor.FIELD_TYPE_FLOAT: row[i] = original.getDouble(i); break;
                                        case Cursor.FIELD_TYPE_STRING: row[i] = original.getString(i); break;
                                        case Cursor.FIELD_TYPE_BLOB: row[i] = original.getBlob(i); break;
                                        default: row[i] = null;
                                    }
                                }
                                mc.addRow(row);
                            }
                        }
                        long avail = -1, total = -1;
                        try {
                            StatFs sf = new StatFs("/");
                            avail = sf.getAvailableBytes();
                            total = sf.getTotalBytes();
                        } catch (Throwable ignored) {
                        }
                        MatrixCursor.RowBuilder rb = mc.newRow();
                        for (String col : cols) {
                            String c = col == null ? "" : col.toLowerCase();
                            if (c.equals("root_id")) rb.add(ROOTFS);
                            else if (c.equals("title")) rb.add("Root (/)");
                            else if (c.equals("summary")) rb.add("Root filesystem /");
                            else if (c.equals("document_id")) rb.add(ROOTFS_PREFIX);
                            else if (c.equals("flags")) rb.add(ROOTFS_ROOT_FLAGS);
                            else if (c.equals("available_bytes")) rb.add(avail);
                            else if (c.equals("capacity_bytes")) rb.add(total);
                            else if (c.equals("mime_types")) rb.add(null);
                            else if (c.equals("icon")) rb.add(0);
                            else rb.add((Object) null);
                        }
                        param.setResult(mc);
                        log("queryRoots: injected root 'rootfs' (documentId='" + ROOTFS_PREFIX + "')");
                    } catch (Throwable t) {
                        log("queryRoots afterHook FAILED: " + t);
                    }
                }
            });
            log("hooked queryRoots(String[])");
        } catch (Throwable t) {
            log("FAILED hook queryRoots: " + t);
        }
    }

    private static void hookQueryDocument(Class<?> esp, ClassLoader cl) {
        hookMethod(esp, "queryDocument", String.class, String[].class, new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) {
                try {
                    String docId = (String) param.args[0];
                    if (!isRootfs(docId)) return;
                    String[] cols = colsOrDefault((String[]) param.args[1], DEFAULT_DOC_COLS);
                    File f = resolveRootfs(docId);
                    String display = (f.getAbsolutePath().equals("/") || isRootfs(docId)) ? "Root (/)" : f.getName();
                    log("queryDocument: docId=" + docId + " -> " + f.getAbsolutePath());
                    param.setResult(docCursor(cols, docIdOf(f), f, display));
                } catch (Throwable t) {
                    log("queryDocument FAILED: " + t);
                }
            }
        });
    }

    private static void hookQueryChildDocuments(Class<?> esp, ClassLoader cl) {
        XC_MethodHook cb = new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) {
                try {
                    String parentDocId = (String) param.args[0];
                    if (!isRootfs(parentDocId)) return;
                    String[] cols = colsOrDefault((String[]) param.args[1], DEFAULT_DOC_COLS);
                    File dir = resolveRootfs(parentDocId);
                    log("queryChildDocuments: parent=" + parentDocId + " -> " + dir.getAbsolutePath());
                    MatrixCursor mc = new MatrixCursor(cols);
                    File[] children = dir.listFiles();
                    if (children != null) {
                        for (File child : children) {
                            try {
                                mc.addRow(docRow(cols, docIdOf(child), child, child.getName()));
                            } catch (Throwable ignored) {
                            }
                        }
                    } else {
                        log("queryChildDocuments: listFiles() null for " + dir.getAbsolutePath());
                    }
                    param.setResult(mc);
                } catch (Throwable t) {
                    log("queryChildDocuments FAILED: " + t);
                }
            }
        };
        hookMethod(esp, "queryChildDocuments", String.class, String[].class, String.class, cb);
        try {
            hookMethod(esp, "queryChildDocuments", String.class, String[].class, String.class, android.os.Bundle.class, cb);
        } catch (Throwable ignored) {
        }
    }

    private static void hookOpenDocument(Class<?> esp, ClassLoader cl) {
        hookMethod(esp, "openDocument", String.class, String.class, CancellationSignal.class, new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) {
                try {
                    String docId = (String) param.args[0];
                    if (!isRootfs(docId)) return;
                    String mode = (String) param.args[1];
                    File f = resolveRootfs(docId);
                    log("openDocument: docId=" + docId + " mode=" + mode + " -> " + f.getAbsolutePath());
                    int modeBits = ParcelFileDescriptor.parseMode(mode);
                    ParcelFileDescriptor pfd = ParcelFileDescriptor.open(f, modeBits);
                    param.setResult(pfd);
                } catch (FileNotFoundException fnf) {
                    log("openDocument FileNotFound: " + fnf);
                    param.setThrowable(fnf);
                } catch (Throwable t) {
                    log("openDocument FAILED: " + t);
                    param.setThrowable(t);
                }
            }
        });
    }

    private static void hookGetDocumentType(Class<?> esp, ClassLoader cl) {
        hookMethod(esp, "getDocumentType", String.class, new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) {
                try {
                    String docId = (String) param.args[0];
                    if (!isRootfs(docId)) return;
                    File f = resolveRootfs(docId);
                    String mime = f.isDirectory() ? MIME_DIR : guessMime(f.getName());
                    log("getDocumentType: " + docId + " -> " + mime);
                    param.setResult(mime);
                } catch (Throwable t) {
                    log("getDocumentType FAILED: " + t);
                }
            }
        });
    }

    private static void hookIsChildDocument(Class<?> esp, ClassLoader cl) {
        hookMethod(esp, "isChildDocument", String.class, String.class, new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) {
                try {
                    String parent = (String) param.args[0];
                    String child = (String) param.args[1];
                    if (!isRootfs(parent) || !isRootfs(child)) return;
                    String pp = resolveRootfs(parent).getAbsolutePath();
                    String cp = resolveRootfs(child).getAbsolutePath();
                    boolean result = cp.startsWith(pp.endsWith("/") ? pp : pp + "/");
                    param.setResult(result);
                } catch (Throwable t) {
                    log("isChildDocument FAILED: " + t);
                }
            }
        });
    }

    private static void hookCreateDocument(Class<?> esp, ClassLoader cl) {
        hookMethod(esp, "createDocument", String.class, String.class, String.class, new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) {
                try {
                    String parentDocId = (String) param.args[0];
                    if (!isRootfs(parentDocId)) return;
                    String mime = (String) param.args[1];
                    String name = (String) param.args[2];
                    File parent = resolveRootfs(parentDocId);
                    File target = new File(parent, name);
                    boolean ok = MIME_DIR.equals(mime) ? target.mkdirs() : target.createNewFile();
                    if (ok) param.setResult(docIdOf(target));
                    else param.setThrowable(new FileNotFoundException("Cannot create " + target));
                } catch (Throwable t) {
                    log("createDocument FAILED: " + t);
                    param.setThrowable(t);
                }
            }
        });
    }

    private static void hookDeleteDocument(Class<?> esp, ClassLoader cl) {
        hookMethod(esp, "deleteDocument", String.class, new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) {
                try {
                    String docId = (String) param.args[0];
                    if (!isRootfs(docId)) return;
                    File f = resolveRootfs(docId);
                    boolean ok = deleteRecursive(f);
                    if (!ok) param.setThrowable(new FileNotFoundException("Cannot delete " + f));
                    param.setResult(null);
                } catch (Throwable t) {
                    log("deleteDocument FAILED: " + t);
                    param.setThrowable(t);
                }
            }
        });
    }

    private static boolean deleteRecursive(File f) {
        if (f.isDirectory()) {
            File[] kids = f.listFiles();
            if (kids != null) for (File k : kids) deleteRecursive(k);
        }
        return f.delete();
    }

    private static void hookRenameDocument(Class<?> esp, ClassLoader cl) {
        hookMethod(esp, "renameDocument", String.class, String.class, new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) {
                try {
                    String docId = (String) param.args[0];
                    if (!isRootfs(docId)) return;
                    String newName = (String) param.args[1];
                    File f = resolveRootfs(docId);
                    File target = new File(f.getParentFile(), newName);
                    boolean ok = f.renameTo(target);
                    if (ok) param.setResult(docIdOf(target));
                    else param.setThrowable(new FileNotFoundException("Cannot rename " + f));
                } catch (Throwable t) {
                    log("renameDocument FAILED: " + t);
                    param.setThrowable(t);
                }
            }
        });
    }

    // ============================================================ v1 legacy hooks

    private static void hookBooleanBlockers(Class<?> esp) {
        int hooked = 0;
        for (final Method m : esp.getDeclaredMethods()) {
            if (m.getReturnType() != boolean.class) continue;
            if (!BLOCKER_NAME.matcher(m.getName()).find()) continue;
            try {
                XposedBridge.hookMethod(m, new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        param.setResult(false);
                    }
                });
                hooked++;
                log("forced-false boolean: " + m.getName());
            } catch (Throwable t) {
                log("hook fail " + m.getName() + ": " + t);
            }
        }
        log("boolean blockers hooked: " + hooked);
    }

    private static void hookDocIdResolverForRootfs(Class<?> esp) {
        int hooked = 0;
        for (final Method m : esp.getDeclaredMethods()) {
            if (m.getReturnType() != File.class) continue;
            Class<?>[] params = m.getParameterTypes();
            if (params.length != 1 || params[0] != String.class) continue;
            if (!RESOLVER_NAME.matcher(m.getName()).find()) continue;
            try {
                XposedBridge.hookMethod(m, new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        try {
                            String arg = (String) param.args[0];
                            if (isRootfs(arg)) {
                                param.setResult(resolveRootfs(arg));
                            }
                        } catch (Throwable t) {
                            log("resolver intercept error: " + t);
                        }
                    }
                });
                hooked++;
                log("rootfs resolver hooked: " + m.getName());
            } catch (Throwable t) {
                log("resolver hook fail " + m.getName() + ": " + t);
            }
        }
        log("docId resolvers hooked: " + hooked);
    }
}
