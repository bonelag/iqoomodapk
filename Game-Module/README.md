# Cube Unlocker (Vivo Game Unlock) — LSPosed module

**Bản hiện tại: 0.5.6 (version code 27).** APK: `dist/VivoGameUnlock-0.5.6.apk` · Phát hành: [Cube_Unlocker_0.5.6](https://github.com/bonelag/iqoomodapk/releases/tag/Cube_Unlocker_0.5.6).

Module LSPosed (`io.github.vivogameunlock`) cho vivo / iQOO GameCube (`com.vivo.gamecube`), GameWatch (`com.vivo.gamewatch`) và `system_server`. Tham chiếu chính được thử nghiệm trên **vivo PD2507 / V2507A, Android 15 (SDK 35)**, đồng thời hỗ trợ tự dò đích hook trên các ROM Vivo / iQOO khác qua quét DEX động.

## Tính năng chính

1. **Mở khóa tính năng GameCube & backend (`GameUnlock`, `GpuControlHooks`, `OverlayExtraHooks`, `PerformanceStatsHooks`, `RrmRefreshHooks`):**
   - Quản lý game theo danh sách `content://com.vivo.gamecube.provider/support_game`, hỗ trợ thêm/xóa game trực tiếp trong tab **Ứng dụng** và tùy chỉnh profile riêng từng game.
   - Mở **MEMC** (Siêu tốc độ khung hình `60 / 90 / 120 / 144 FPS`, GPU route `3`), **VSR** (Siêu độ phân giải), **Display**, **Tools**, **GPU Control** (AutoVRS), **MONSTER+**, khóa tần số quét **RRM** (`60 / 90 / 120 / 144 Hz` kèm mức ưu tiên) và chế độ đếm FPS trên overlay.
   - Mở rộng **Bảng hiệu suất** (`PerformanceStatsHooks`) thêm 2 dòng thông số thời gian thực ngay dưới dòng FPS (`%CPU` · `RAM đã dùng/tổng/dư` hiển thị 1 chữ số thập phân làm tròn nửa lên · `%GPU`, và `Nhiệt độ bo` · `Nhiệt độ pin`), tận dụng nguồn đo gốc của GameCube (`CpuHelper`, `GpuHelper`, `com.vivo.common.e`, receiver pin gốc), tự dừng lấy mẫu khi thu gọn sidebar để tránh giật lag và có công tắc bật/tắt `perf_extra_stats`.
   - Tùy chọn vượt kiểm tra thiết bị (`bypass_device`), ẩn hoàn toàn tab **Game Center** khỏi thanh sidebar (`hide_game_center`), và sửa lỗi hộp thoại ghi thử đổi giọng nói trong GameCube.
   - Quét DEX động (`DexScanner` / `DynamicTargets`) tự phân giải lớp/hàm trên các phiên bản ROM hoặc GameCube/GameWatch khác nhau ngoài PD2507.

2. **Ứng dụng cấu hình Miuix + AndroidLiquidGlass (`MainActivity.kt`, `CubeUnlockerScreens.kt`, `LiquidGlassComponents.kt`):**
   - Giao diện Jetpack Compose + Miuix kết hợp `io.github.kyant0:backdrop:2.0.1` và `io.github.kyant0:shapes:1.2.1` (0 tệp `.so`).
   - Hỗ trợ song ngữ Anh / Việt, giao diện Sáng / Tối / Theo hệ thống, đồng bộ cấu hình tự động không cần nút Lưu, Direct Boot (`createDeviceProtectedStorageContext`), và nút **Khởi động lại GameCube** để nhận cấu hình sidebar ngay lập tức.

3. **Tùy biến giao diện Sidebar 1:1 (`SidebarAppearanceSheet.kt`, `SidebarAppearanceHooks.java`, `LiquidGlassControlsHooks.java`, `BackdropProvider.java`):**
   - **Xem trước kích thước thật 1:1 (`62 + 250 × 335 dp`):** xem trước trực tiếp mọi thay đổi ngay trong app trước khi áp dụng.
   - **Chế độ Kính Lỏng (Liquid Glass):** khúc xạ nền trực tiếp bằng AGSL (`LIQUID_REFRACT_AGSL`, `LIQUID_REFRACT_PILL_AGSL`) kết hợp `LiveBackdropCapturer`, hiệu ứng lò xo chuyển tab / thanh chế độ (`Tiết kiệm pin` / `Cân bằng` / `MONSTER+`) / nút tính năng mượt 120 FPS, và khử hoàn toàn nút đen vibrancy OriginOS (`VSeekbarColorEffect`) trên các thanh trượt (Tốc độ làm mới/FPS, Độ nhạy...).
   - **Chế độ Ảnh/Video (`BackdropProvider`):** chọn ảnh hoặc video riêng cho **Bảng chính** và **Thanh dọc**, kéo 1 ngón / chụm 2 ngón chọn góc 1:1, chỉnh độ mờ nền, độ sáng, và đồng bộ cache cục bộ trong GameCube để không mất nền khi chuyển app.
   - **Độ trong suốt nút & thanh bar (`button_opacity`) & Độ bo góc (`corner_radius`):** chỉnh độ trong suốt đồng bộ cho các nút trên thanh bar, thanh chế độ và nút tính năng (Siêu độ phân giải, Siêu FPS...), chỉnh bo góc chung cho bảng chính và thanh dọc, cùng viền phát sáng màu đơn hoặc chạy màu RGB.

## Cách dùng

1. Cài `VivoGameUnlock-0.5.6.apk` (từ `dist/` hoặc trang Releases).
2. Trong LSPosed, bật **Cube Unlocker**, chọn đủ 3 scope:
   - **System Framework** (bắt buộc cho backend MEMC/VSR/RRM).
   - **GameCube** — `com.vivo.gamecube`.
   - **GameWatch** — `com.vivo.gamewatch`.
3. Thêm game vào **Chế độ siêu trò chơi → Các trò chơi được hỗ trợ** (hoặc thêm ngay trong tab **Ứng dụng** của Cube Unlocker).
4. Mở ứng dụng Cube Unlocker để cấu hình tính năng, profile từng game và giao diện sidebar. Thay đổi được phát broadcast tự động ngay lập tức:
   - Với các thay đổi trên **System Framework** sau khi cài mới hoặc nâng cấp module, cần khởi động lại thiết bị / framework để nạp code mới.
   - Với **GameCube** (chế độ sidebar, ẩn Game Center, v.v.), có thể bấm nút **Khởi động lại GameCube** trong ứng dụng để áp dụng ngay.

## Giới hạn thực tế

- Mở nút trên sidebar, gửi yêu cầu hợp lệ và backend dispatch **không chứng minh mọi game đều cho ra khung hình nội suy hoặc siêu độ phân giải ở đầu ra**; engine native của game hoặc driver vẫn có thể không tương thích đường render.
- Module không sửa thư viện `.so` trong GameLib, driver GPU hay HAL.
- Profile OEM có sẵn được ưu tiên; không tắt các giới hạn nhiệt / phần cứng / lỗi pipeline gốc (profile MEMC bổ sung vẫn dừng khi nhiệt độ đạt ngưỡng bảo vệ nhiệt).
- Game không nằm trong danh sách hỗ trợ của GameCube sẽ không được mở whitelist.
- Chưa nhận được cấu hình hợp lệ từ broadcast, provider hoặc cache thì policy mặc định đóng.
- Trong `deviceAdmitted()`: khi tắt **Vượt kiểm tra thiết bị (`bypass_device`)**, các hook trên ROM khác fingerprint tham chiếu của PD2507 sẽ không kích hoạt whitelist.

## Kiểm tra log LSPosed

Trong log LSPosed, lọc `[VivoGameUnlock]`:

| Dấu log | Ý nghĩa |
|---|---|
| `LOAD version=0.5.6 ...` | Scope đã nạp phiên bản mới nhất của module |
| `HOOK_OK`, `HOOK_MISSING`, `HOOK_ERROR` | Trạng thái gắn hook và ngoại lệ runtime (callback luôn bắt lỗi để giữ an toàn hệ thống) |
| `CONFIG_RECEIVER_READY`, `CONFIG_RECEIVED`, `CONFIG_READY ...` | Kênh cấu hình đã sẵn sàng, vừa nhận bản mới hoặc cập nhật policy/game |
| `PERF_STATS_READY ...` | Hook thông số hiệu suất mở rộng trong Bảng hiệu suất đã sẵn sàng |
| `MEMC_PROFILE`, `VSR_PROFILE` | Đã bổ sung profile trong bộ nhớ cho game chưa có profile gốc |
| `BACKEND_ALLOWED`, `MEMC_BACKEND_PROFILE`, `NATIVE_DISPATCH` | Backend `system_server` đã chấp nhận package, cấp profile nguồn/đích hoặc đi qua hàm dispatch |
| `APPEARANCE_HOOKS_READY`, `LIQUID_CONTROLS_READY` | Hook giao diện sidebar và điều khiển Kính Lỏng trong GameCube đã sẵn sàng |
| `LIQUID_CAPTURE_OK ...` | Đường chụp nền trực tiếp cho Kính Lỏng đã lấy được khung hình GPU thực tế |

## Build & kiểm thử trên máy tính

```powershell
# Kiểm tra hợp đồng mã nguồn (Direct Boot, UI, cấu hình, shader)
python tests/AutoConfigTest.py

# Build Release APK + chạy PolicyTest, ConfigContractTest, apksigner, zipalign, verify_apk và verify_targets
powershell -ExecutionPolicy Bypass -File build.ps1
```

Có thể truyền `-Sdk` và `-JavaHome` cho `build.ps1` (mặc định dùng JDK 21 và Android SDK 35+). `tools/build.py` hỗ trợ thêm `--offline` cho Gradle. Xposed API 82 chỉ dùng khi compile (`compileOnly`). Keystore phát triển nằm trong `.local/`, không đưa vào Git; cần giữ file này để ký các bản cập nhật cùng chữ ký.

- `tools/build.py`: điều phối kiểm thử Java, build `:app:assembleRelease`, ký, nén căn lề và xác minh APK/target.
- `tools/verify_apk.py`, `tools/verify_targets.py`: kiểm tra an toàn APK đầu ra (0 `.so`, không quyền mạng/cài đặt hệ thống trái phép, chữ ký v2) và đối chiếu khai báo DEX đích.
- `tests/PolicyTest.java`, `tests/ConfigContractTest.java`, `tests/AutoConfigTest.py`: kiểm thử đơn vị chính sách, hợp đồng truyền cấu hình và hợp đồng mã nguồn.
- `dist/SHA256SUMS`, `dist/build-report.json`, `dist/target-verification.json`: checksum và báo cáo xác minh bản build.
- `research/`: tài liệu điều tra gốc (`HOOKS.md`, `FIX-0.1.1.md` → `FIX-0.1.4.md`) từ giai đoạn 0.1.x.

Kết quả kiểm tra offline không thay cho thử nghiệm runtime trên thiết bị thực.
