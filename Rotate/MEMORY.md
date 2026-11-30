# Project Memory

## 2026-11-12 — Orientation-lock installation audit

- Investigated whether installing `vn.rotate.landscapeflip` / `DaoChieuNgang.apk` could disable the device's screen-orientation lock.
- The repository has no `.codegraph/` index, so the source, build script, APK contents, and relevant local PowerShell history were inspected directly.
- `build.ps1` only compiles, tests, packages, aligns, and signs the APK. It contains no ADB install command and no command that changes Android system settings.
- `ForceRotationService` forces a temporary orientation through a 1 x 1 `TYPE_APPLICATION_OVERLAY` window by setting `WindowManager.LayoutParams.screenOrientation`. It removes that window when the service stops. It does not call `Settings.System.putInt`, `Settings.Secure.putInt`, a shell command, or any equivalent persistent-setting API.
- `MainActivity` explicitly describes the implementation as not changing the system rotation-lock or auto-rotate toggle.
- The packaged release APK (`dist/DaoChieuNgang.apk`, SHA-256 `1C0E465263259321851716EAC8D8ADA6E80B902957EE456C46003534F9DBDD34`) contains `screenOrientation` / `LandscapeFlipOrientation`, but no `accelerometer_rotation`, `user_rotation`, `WRITE_SETTINGS`, or `WRITE_SECURE_SETTINGS` strings.
- `aapt2 dump permissions` confirmed that the release APK only requests `SYSTEM_ALERT_WINDOW`, `PACKAGE_USAGE_STATS`, foreground-service permissions, and `POST_NOTIFICATIONS`; it does not request either settings-write permission.
- Relevant PowerShell command history contained no command for this package/APK and no `settings put ... rotation`, `cmd window user-rotation`, or equivalent rotation-unlock command. This history is supporting evidence, not a complete audit of every command ever executed.
- No ADB device was connected during the audit, so the live values of `settings get system accelerometer_rotation` and `settings get system user_rotation` could not be checked.
- Conclusion: there is no evidence that this project's build/install process or APK disables the system orientation lock. A command such as `adb shell settings put system accelerometer_rotation 1` or `adb shell cmd window user-rotation free` would do that, but neither exists in the project or the inspected command history. An OEM ROM may visually react to a temporary forced-orientation window, but the application itself does not persistently change the rotation setting.
