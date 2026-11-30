package io.github.documentsuiunlocker;

import android.content.ContentProviderClient;
import android.content.ContentResolver;
import android.content.res.AssetFileDescriptor;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.CancellationSignal;
import android.os.ParcelFileDescriptor;
import android.os.StatFs;
import android.webkit.MimeTypeMap;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.InputStreamReader;
import java.net.URLDecoder;
import java.util.ArrayList;
import java.util.List;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;

/**
 * Virtual root "rootfs" implemented inside the DocumentsUI process by intercepting
 * ContentResolver / ContentProviderClient calls to authority "com.android.externalstorage.documents".
 *
 * Supported URI patterns:
 *   root:     content://<auth>/root/rootfs
 *   document: content://<auth>/document/rootfs%3A...
 *   tree doc: content://<auth>/tree/.../document/rootfs%3A...
 *   tree:     content://<auth>/tree/rootfs%3A...
 *   children: .../children
 */
public class ContentResolverHooks {

    private static final String TAG = HookEntry.TAG;
    private static final String LOGP = "[CR]";
    private static final String AUTH = "com.android.externalstorage.documents";
    private static final String ROOTFS = "rootfs";
    private static final String ROOTFS_PREFIX = "rootfs:";
    private static final String MIME_DIR = "vnd.android.document/directory";
    private static final String MIME_ROOT = "vnd.android.document/root";

    private static final int REQ_NONE = 0, REQ_ROOT = 1, REQ_DOCUMENT = 2, REQ_CHILDREN = 3;

    private static final String[] DEFAULT_DOC_COLS = {
            "document_id", "mime_type", "_display_name", "last_modified", "flags", "_size", "summary"
    };
    private static final String[] DEFAULT_ROOT_COLS = {
            "root_id", "title", "summary", "document_id", "mime_type", "flags",
            "available_bytes", "capacity_bytes", "icon", "mime_types"
    };

    static class FileEntry {
        String docId;
        String displayName;
        boolean isDirectory;
        long size;
        long lastModified;
    }

    public static void start() {
        final XC_MethodHook queryHook = new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) {
                handleQuery(param);
            }
        };
        final XC_MethodHook openFdHook = new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) {
                handleOpenFileDescriptor(param);
            }
        };
        final XC_MethodHook openAssetFdHook = new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) {
                handleOpenAssetFileDescriptor(param);
            }
        };
        final XC_MethodHook getTypeHook = new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) {
                handleGetType(param);
            }
        };

        Class<?>[] targets = { ContentResolver.class, ContentProviderClient.class };

        for (Class<?> cls : targets) {
            String cn = cls.getSimpleName();
            // ---- query overloads ----
            try { // 5-arg: uri, projection, selection, selectionArgs, sortOrder
                XposedHelpers.findAndHookMethod(cls, "query",
                        Uri.class, String[].class, String.class, String[].class, String.class, queryHook);
                log("hooked " + cn + ".query(5-arg)");
            } catch (Throwable t) { log("skip " + cn + ".query(5-arg): " + t); }
            try { // 6-arg: + CancellationSignal
                XposedHelpers.findAndHookMethod(cls, "query",
                        Uri.class, String[].class, String.class, String[].class, String.class,
                        CancellationSignal.class, queryHook);
                log("hooked " + cn + ".query(6-arg)");
            } catch (Throwable t) { log("skip " + cn + ".query(6-arg): " + t); }
            try { // 4-arg Bundle: uri, projection, queryArgs, cancellationSignal
                XposedHelpers.findAndHookMethod(cls, "query",
                        Uri.class, String[].class, android.os.Bundle.class,
                        CancellationSignal.class, queryHook);
                log("hooked " + cn + ".query(Bundle)");
            } catch (Throwable t) { log("skip " + cn + ".query(Bundle): " + t); }

            // ---- openFileDescriptor ----
            try {
                XposedHelpers.findAndHookMethod(cls, "openFileDescriptor",
                        Uri.class, String.class, openFdHook);
                log("hooked " + cn + ".openFileDescriptor(2-arg)");
            } catch (Throwable t) { log("skip " + cn + ".openFileDescriptor(2-arg): " + t); }
            try {
                XposedHelpers.findAndHookMethod(cls, "openFileDescriptor",
                        Uri.class, String.class, CancellationSignal.class, openFdHook);
                log("hooked " + cn + ".openFileDescriptor(3-arg)");
            } catch (Throwable t) { log("skip " + cn + ".openFileDescriptor(3-arg): " + t); }

            // ---- openAssetFileDescriptor ----
            try {
                XposedHelpers.findAndHookMethod(cls, "openAssetFileDescriptor",
                        Uri.class, String.class, openAssetFdHook);
                log("hooked " + cn + ".openAssetFileDescriptor(2-arg)");
            } catch (Throwable t) { log("skip " + cn + ".openAssetFileDescriptor(2-arg): " + t); }
            try {
                XposedHelpers.findAndHookMethod(cls, "openAssetFileDescriptor",
                        Uri.class, String.class, CancellationSignal.class, openAssetFdHook);
                log("hooked " + cn + ".openAssetFileDescriptor(3-arg)");
            } catch (Throwable t) { log("skip " + cn + ".openAssetFileDescriptor(3-arg): " + t); }

            // ---- getType ----
            try {
                XposedHelpers.findAndHookMethod(cls, "getType", Uri.class, getTypeHook);
                log("hooked " + cn + ".getType");
            } catch (Throwable t) { log("skip " + cn + ".getType: " + t); }
        }

        log("ContentResolver/ContentProviderClient hooks registered (virtual root 'rootfs')");
    }

    // ============================================================ query

    private static void handleQuery(XC_MethodHook.MethodHookParam param) {
        try {
            Uri uri = (Uri) param.args[0];
            if (uri == null || !AUTH.equals(uri.getAuthority())) return;

            log("query uri=" + uri);

            String[] projection = (String[]) param.args[1];
            String[] cols = (projection != null && projection.length > 0) ? projection : DEFAULT_DOC_COLS;

            int[] typeOut = { REQ_NONE };
            String docId = detect(uri, typeOut);
            if (docId == null) return; // not rootfs -> original provider

            if (typeOut[0] == REQ_ROOT) {
                MatrixCursor mc = new MatrixCursor(
                        (projection != null && projection.length > 0) ? projection : DEFAULT_ROOT_COLS);
                mc.addRow(rootRow(mc.getColumnNames()));
                log("INTERCEPT root query -> 1 row");
                param.setResult(mc);
                return;
            }

            File file = resolveRootfs(docId);
            if (typeOut[0] == REQ_DOCUMENT) {
                MatrixCursor mc = new MatrixCursor(cols);
                String display = isRootDoc(docId, file) ? "Root (/)" : file.getName();
                mc.addRow(docRow(cols, docIdOf(file), display, file.isDirectory(), file.length(), file.lastModified()));
                log("INTERCEPT document docId=" + docId + " -> " + file.getAbsolutePath()
                        + " exists=" + file.exists() + " rows=" + mc.getCount());
                param.setResult(mc);
                return;
            }

            if (typeOut[0] == REQ_CHILDREN) {
                MatrixCursor mc = new MatrixCursor(cols);
                List<FileEntry> entries = listEntries(file);
                for (FileEntry entry : entries) {
                    try {
                        mc.addRow(docRow(cols, entry.docId, entry.displayName, entry.isDirectory, entry.size, entry.lastModified));
                    } catch (Throwable ignored) {
                    }
                }
                log("INTERCEPT children of " + file.getAbsolutePath() + " -> " + mc.getCount() + " rows");
                param.setResult(mc);
            }
        } catch (Throwable t) {
            log("handleQuery FAILED: " + t);
            try {
                String[] projection = (String[]) param.args[1];
                param.setResult(new MatrixCursor(
                        (projection != null && projection.length > 0) ? projection : DEFAULT_DOC_COLS));
            } catch (Throwable ignored) {
            }
        }
    }

    // ============================================================ open

    private static void handleOpenFileDescriptor(XC_MethodHook.MethodHookParam param) {
        try {
            Uri uri = (Uri) param.args[0];
            if (uri == null || !AUTH.equals(uri.getAuthority())) return;
            int[] typeOut = { REQ_NONE };
            String docId = detect(uri, typeOut);
            if (docId == null || typeOut[0] == REQ_ROOT) return;
            String mode = (String) param.args[1];
            File f = resolveRootfs(docId);
            log("openFileDescriptor docId=" + docId + " mode=" + mode + " -> " + f.getAbsolutePath());
            int modeBits = ParcelFileDescriptor.parseMode(mode);
            try {
                param.setResult(ParcelFileDescriptor.open(f, modeBits));
            } catch (FileNotFoundException fnf) {
                ParcelFileDescriptor rootPfd = openRootFile(f, modeBits);
                if (rootPfd != null) {
                    param.setResult(rootPfd);
                } else {
                    param.setThrowable(fnf);
                }
            }
        } catch (Throwable t) {
            log("handleOpenFileDescriptor FAILED: " + t);
        }
    }

    private static void handleOpenAssetFileDescriptor(XC_MethodHook.MethodHookParam param) {
        try {
            Uri uri = (Uri) param.args[0];
            if (uri == null || !AUTH.equals(uri.getAuthority())) return;
            int[] typeOut = { REQ_NONE };
            String docId = detect(uri, typeOut);
            if (docId == null || typeOut[0] == REQ_ROOT) return;
            String mode = (String) param.args[1];
            File f = resolveRootfs(docId);
            log("openAssetFileDescriptor docId=" + docId + " mode=" + mode + " -> " + f.getAbsolutePath());
            int modeBits = ParcelFileDescriptor.parseMode(mode);
            ParcelFileDescriptor pfd;
            try {
                pfd = ParcelFileDescriptor.open(f, modeBits);
            } catch (FileNotFoundException fnf) {
                pfd = openRootFile(f, modeBits);
                if (pfd == null) {
                    param.setThrowable(fnf);
                    return;
                }
            }
            long length = f.isDirectory() ? AssetFileDescriptor.UNKNOWN_LENGTH : f.length();
            param.setResult(new AssetFileDescriptor(pfd, 0, length));
        } catch (Throwable t) {
            log("handleOpenAssetFileDescriptor FAILED: " + t);
        }
    }

    private static void handleGetType(XC_MethodHook.MethodHookParam param) {
        try {
            Uri uri = (Uri) param.args[0];
            if (uri == null || !AUTH.equals(uri.getAuthority())) return;
            int[] typeOut = { REQ_NONE };
            String docId = detect(uri, typeOut);
            if (docId == null) return;
            if (typeOut[0] == REQ_ROOT) {
                param.setResult(MIME_ROOT);
                return;
            }
            File f = resolveRootfs(docId);
            String mime;
            if (isRootDoc(docId, f) || f.isDirectory()) {
                mime = MIME_DIR;
            } else {
                mime = guessMime(f.getName());
            }
            log("getType docId=" + docId + " -> " + mime);
            param.setResult(mime);
        } catch (Throwable t) {
            log("handleGetType FAILED: " + t);
        }
    }

    // ============================================================ helpers

    private static boolean isRootfsDocId(String s) {
        return s != null && (s.equals(ROOTFS) || s.equals(ROOTFS_PREFIX) || s.startsWith(ROOTFS_PREFIX));
    }

    private static boolean isRootDoc(String docId, File file) {
        return file.getAbsolutePath().equals("/") || ROOTFS.equals(docId) || ROOTFS_PREFIX.equals(docId);
    }

    /** Returns decoded docId if uri targets rootfs, else null. Sets typeOut[0]. */
    private static String detect(Uri uri, int[] typeOut) {
        List<String> segs = uri.getPathSegments();
        if (segs == null || segs.isEmpty()) return null;

        // 1. Root query: e.g. /root/rootfs
        for (int i = 0; i < segs.size() - 1; i++) {
            if ("root".equals(segs.get(i)) && ROOTFS.equals(segs.get(i + 1))) {
                typeOut[0] = REQ_ROOT;
                return ROOTFS_PREFIX;
            }
        }

        // 2. Children query: ends with /children
        if ("children".equals(segs.get(segs.size() - 1))) {
            if (segs.size() >= 2) {
                String candidate = decode(segs.get(segs.size() - 2));
                if (isRootfsDocId(candidate)) {
                    typeOut[0] = REQ_CHILDREN;
                    return candidate;
                }
            }
        }

        // 3. Document query: segment following "document"
        for (int i = 0; i < segs.size() - 1; i++) {
            if ("document".equals(segs.get(i))) {
                String candidate = decode(segs.get(i + 1));
                if (isRootfsDocId(candidate)) {
                    typeOut[0] = REQ_DOCUMENT;
                    return candidate;
                }
            }
        }

        // 4. Tree query without "document": segment following "tree"
        for (int i = 0; i < segs.size() - 1; i++) {
            if ("tree".equals(segs.get(i))) {
                String candidate = decode(segs.get(i + 1));
                if (isRootfsDocId(candidate)) {
                    typeOut[0] = REQ_DOCUMENT;
                    return candidate;
                }
            }
        }

        return null;
    }

    private static String decode(String s) {
        if (s == null) return null;
        try {
            return URLDecoder.decode(s, "UTF-8");
        } catch (Throwable t) {
            return s;
        }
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

    private static List<FileEntry> listEntries(File dir) {
        List<FileEntry> list = new ArrayList<>();
        File[] files = dir.listFiles();
        if (files != null) {
            for (File f : files) {
                FileEntry e = new FileEntry();
                e.docId = docIdOf(f);
                e.displayName = f.getName();
                e.isDirectory = f.isDirectory();
                e.size = e.isDirectory ? 0 : f.length();
                e.lastModified = f.lastModified();
                list.add(e);
            }
            return list;
        }

        // Java listFiles() was null (permission denied or restricted dir like /data).
        // Try root shell since Files app has been granted root!
        listEntriesRoot(dir, list);
        return list;
    }

    private static void listEntriesRoot(File dir, List<FileEntry> list) {
        try {
            String path = dir.getAbsolutePath();
            Process p = Runtime.getRuntime().exec(new String[] {
                    "su", "-c", "ls -1ap '" + path.replace("'", "'\\''") + "'"
            });
            BufferedReader reader = new BufferedReader(new InputStreamReader(p.getInputStream()));
            String line;
            while ((line = reader.readLine()) != null) {
                line = line.trim();
                if (line.isEmpty() || line.equals("./") || line.equals("../") || line.equals(".") || line.equals("..")) {
                    continue;
                }
                boolean isDir = line.endsWith("/");
                String name = isDir ? line.substring(0, line.length() - 1) : line;
                String childPath = path.endsWith("/") ? (path + name) : (path + "/" + name);
                FileEntry e = new FileEntry();
                e.docId = ROOTFS_PREFIX + childPath;
                e.displayName = name;
                e.isDirectory = isDir;
                e.size = isDir ? 0 : 4096;
                e.lastModified = System.currentTimeMillis();
                list.add(e);
            }
            reader.close();
            p.waitFor();
            log("listEntriesRoot: found " + list.size() + " items for " + path);
        } catch (Throwable t) {
            log("listEntriesRoot error for " + dir.getAbsolutePath() + ": " + t);
        }
    }

    private static ParcelFileDescriptor openRootFile(File f, int modeBits) {
        try {
            File cacheDir = new File("/data/user/0/com.android.documentsui/cache");
            if (!cacheDir.exists()) cacheDir.mkdirs();
            File temp = new File(cacheDir, "rootfs_tmp_" + System.currentTimeMillis() + "_" + f.getName());
            Process p = Runtime.getRuntime().exec(new String[] {
                    "su", "-c", "cp '" + f.getAbsolutePath().replace("'", "'\\''") + "' '" + temp.getAbsolutePath() + "' && chmod 666 '" + temp.getAbsolutePath() + "'"
            });
            p.waitFor();
            if (temp.exists() && temp.length() > 0) {
                temp.deleteOnExit();
                return ParcelFileDescriptor.open(temp, modeBits);
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static String guessMime(String name) {
        int dot = name.lastIndexOf('.');
        if (dot > 0 && dot < name.length() - 1) {
            String ext = name.substring(dot + 1).toLowerCase();
            try {
                String mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext);
                if (mime != null) return mime;
            } catch (Throwable ignored) {
            }
        }
        return "application/octet-stream";
    }

    private static Object[] docRow(String[] cols, String docId, String displayName, boolean isDir, long size, long lastModified) {
        Object[] row = new Object[cols.length];
        String mime = isDir ? MIME_DIR : guessMime(displayName);
        int flags = isDir ? (0x8 | 0x40) : (0x2 | 0x4 | 0x40); // create|rename for dir; write|delete|rename for file
        for (int i = 0; i < cols.length; i++) {
            String c = cols[i] == null ? "" : cols[i].toLowerCase();
            if (c.equals("document_id") || c.equals("_id")) row[i] = docId;
            else if (c.equals("mime_type")) row[i] = mime;
            else if (c.equals("_display_name")) row[i] = displayName;
            else if (c.equals("last_modified")) row[i] = lastModified;
            else if (c.equals("flags")) row[i] = flags;
            else if (c.equals("_size")) row[i] = isDir ? 0 : size;
            else row[i] = null;
        }
        return row;
    }

    private static Object[] rootRow(String[] cols) {
        Object[] row = new Object[cols.length];
        long avail = -1, total = -1;
        try {
            StatFs sf = new StatFs("/");
            avail = sf.getAvailableBytes();
            total = sf.getTotalBytes();
        } catch (Throwable ignored) {
        }
        for (int i = 0; i < cols.length; i++) {
            String c = cols[i] == null ? "" : cols[i].toLowerCase();
            if (c.equals("root_id")) row[i] = ROOTFS;
            else if (c.equals("title")) row[i] = "Root (/)";
            else if (c.equals("summary")) row[i] = "Root filesystem /";
            else if (c.equals("document_id")) row[i] = ROOTFS_PREFIX;
            else if (c.equals("mime_type")) row[i] = MIME_ROOT;
            else if (c.equals("flags")) row[i] = 0x1 | 0x2 | 0x8 | 0x10 | 0x20; // create, localOnly, search, isChild, advanced
            else if (c.equals("available_bytes")) row[i] = avail;
            else if (c.equals("capacity_bytes")) row[i] = total;
            else if (c.equals("icon")) row[i] = 0;
            else if (c.equals("mime_types")) row[i] = null;
            else row[i] = null;
        }
        return row;
    }

    private static void log(String msg) {
        XposedBridge.log(TAG + ": " + LOGP + " " + msg);
    }
}
