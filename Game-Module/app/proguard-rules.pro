# Keep Xposed module entry point and all hook/config/IPC classes untouched.
-keep class io.github.vivogameunlock.GameUnlock { *; }
-keep class io.github.vivogameunlock.GameUnlock$* { *; }
-keep class io.github.vivogameunlock.ModuleStatus { *; }
-keep class io.github.vivogameunlock.RuntimeState { *; }
-keep class io.github.vivogameunlock.RuntimeState$* { *; }
-keep class io.github.vivogameunlock.Policy { *; }
-keep class io.github.vivogameunlock.ConfigContract { *; }
-keep class io.github.vivogameunlock.ConfigStore { *; }
-keep class io.github.vivogameunlock.ConfigProvider { *; }
-keep class io.github.vivogameunlock.BackdropProvider { *; }
-keep class io.github.vivogameunlock.ConfigRequestReceiver { *; }
-keep class io.github.vivogameunlock.RuntimeStatusBus { *; }
-keep class io.github.vivogameunlock.DexScanner { *; }
-keep class io.github.vivogameunlock.DexScanner$* { *; }
-keep class io.github.vivogameunlock.DynamicTargets { *; }
-keep class io.github.vivogameunlock.DynamicTargets$* { *; }
-keep class io.github.vivogameunlock.GpuControlHooks { *; }
-keep class io.github.vivogameunlock.GpuControlHooks$* { *; }
-keep class io.github.vivogameunlock.SidebarAppearanceHooks { *; }
-keep class io.github.vivogameunlock.SidebarAppearanceHooks$* { *; }
-keep class io.github.vivogameunlock.OverlayExtraHooks { *; }
-keep class io.github.vivogameunlock.OverlayExtraHooks$* { *; }
-keep class io.github.vivogameunlock.PerformanceStatsHooks { *; }
-keep class io.github.vivogameunlock.PerformanceStatsHooks$* { *; }
-keep class io.github.vivogameunlock.RrmRefreshHooks { *; }
-keep class io.github.vivogameunlock.RrmRefreshHooks$* { *; }
-keep class io.github.vivogameunlock.MainActivity { *; }

# Never inline or optimize away the LSPosed self-hook check.
-keepclassmembers class io.github.vivogameunlock.ModuleStatus { *; }

# Xposed API is compileOnly (provided at runtime by LSPosed).
-dontwarn de.robv.android.xposed.**
-dontwarn android.os.**
