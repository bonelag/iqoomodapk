package io.github.vivogameunlock;

/**
 * Self-hooked by GameUnlock inside this module's own process when enabled in LSPosed.
 * Uses mutable static fields plus method hooks so neither R8 nor ART AOT can constant-fold it.
 */
public final class ModuleStatus {
    private static volatile boolean active = false;
    private static volatile int apiVersion = 0;
    private static volatile String loadedVersion = "";

    private ModuleStatus() { }

    public static boolean isXposedActive() { return active; }

    public static int xposedApiVersion() { return apiVersion; }

    public static String hookedModuleVersion() { return loadedVersion; }
}
