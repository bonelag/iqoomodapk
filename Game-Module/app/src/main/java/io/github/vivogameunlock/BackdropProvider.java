package io.github.vivogameunlock;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.Binder;
import android.os.ParcelFileDescriptor;
import android.os.Process;
import java.io.File;
import java.io.FileNotFoundException;
import java.util.Locale;

/**
 * Read-only media provider that serves user-selected custom sidebar backdrops
 * exclusively to this module app and the Vivo GameCube system UID host.
 */
public final class BackdropProvider extends ContentProvider {
    public static final String AUTHORITY = "io.github.vivogameunlock.backdrop";

    public static File mediaDir(Context ctx) {
        Context storage = ctx.createDeviceProtectedStorageContext();
        File dir = new File(storage.getFilesDir(), "backdrop");
        if (!dir.exists()) dir.mkdirs();
        return dir;
    }

    public static Uri uriFor(String fileName) {
        return Uri.parse("content://" + AUTHORITY + "/media/" + fileName);
    }

    public static boolean isValidFileName(String name) {
        if (name == null || name.isEmpty() || name.length() > 80) return false;
        if (name.contains("..") || name.contains("/") || name.contains("\\")) return false;
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            boolean ok = (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z')
                    || (c >= '0' && c <= '9') || c == '.' || c == '_' || c == '-';
            if (!ok) return false;
        }
        return true;
    }

    @Override public boolean onCreate() { return true; }

    @Override public String getType(Uri uri) {
        String name = uri == null ? null : uri.getLastPathSegment();
        if (name == null) return "application/octet-stream";
        String lower = name.toLowerCase(Locale.US);
        if (lower.endsWith(".mp4") || lower.endsWith(".m4v")) return "video/mp4";
        if (lower.endsWith(".webm") || lower.endsWith(".mkv")) return "video/webm";
        if (lower.endsWith(".png")) return "image/png";
        if (lower.endsWith(".webp")) return "image/webp";
        if (lower.endsWith(".gif")) return "image/gif";
        return "image/jpeg";
    }

    @Override public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        if (!"r".equals(mode)) throw new SecurityException("Read-only backdrop media");
        int callingUid = Binder.getCallingUid();
        if (callingUid != Process.myUid()) {
            String caller = getCallingPackage();
            boolean allowedSystem = callingUid == 1000
                    && (caller == null || "com.vivo.gamecube".equals(caller) || "android".equals(caller));
            if (!allowedSystem) throw new SecurityException("GameCube host only");
        }
        String name = uri == null ? null : uri.getLastPathSegment();
        if (!isValidFileName(name)) throw new FileNotFoundException("Invalid media name");
        Context ctx = getContext();
        if (ctx == null) throw new FileNotFoundException("Context unavailable");
        File target = new File(mediaDir(ctx), name);
        if (!target.isFile()) throw new FileNotFoundException("Backdrop not found");
        return ParcelFileDescriptor.open(target, ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override public Cursor query(Uri u, String[] p, String s, String[] a, String o) { return null; }
    @Override public Uri insert(Uri u, ContentValues v) { throw new UnsupportedOperationException(); }
    @Override public int delete(Uri u, String s, String[] a) { throw new UnsupportedOperationException(); }
    @Override public int update(Uri u, ContentValues v, String s, String[] a) { throw new UnsupportedOperationException(); }
}
