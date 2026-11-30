package io.github.documentsuiunlocker;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

/**
 * LSPosed / Xposed module entry point.
 * Scope: com.android.documentsui (DocumentsUI) + com.android.externalstorage (ExternalStorageProvider).
 *
 * Goals:
 *  - Allow selecting every folder/file, including Android/data, Android/obb, root /, system files.
 *  - Always show the user storage (sdcard / Internal Storage) and a Root (/) entry on the sidebar
 *    in every mode (including restricted picker modes).
 */
public class HookEntry implements IXposedHookLoadPackage {

    public static final String TAG = "DocsUIUnlocker";

    @Override
    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lpparam) throws Throwable {
        try {
            if (lpparam == null || lpparam.packageName == null) return;

            if ("com.android.documentsui".equals(lpparam.packageName)) {
                XposedBridge.log(TAG + ": hooking DocumentsUI (com.android.documentsui)");
                DocumentsUIHooks.start(lpparam.classLoader);
                ContentResolverHooks.start();
            } else if ("com.android.externalstorage".equals(lpparam.packageName)) {
                XposedBridge.log(TAG + ": hooking ExternalStorageProvider (com.android.externalstorage)");
                ExternalStorageHooks.start(lpparam.classLoader);
            }
        } catch (Throwable t) {
            XposedBridge.log(TAG + ": fatal error in handleLoadPackage: " + t);
        }
    }
}
