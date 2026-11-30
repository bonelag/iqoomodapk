# DocumentsUI Unlocker — LSPosed Module v1.2 (Android 15, DocumentsUI v35)

Mở khóa DocumentsUI (`com.android.documentsui`, versionCode 35): cho phép chọn mọi thư mục/file
(Android/data, Android/obb, root `/`, file hệ thống) trong file picker; luôn hiển thị
**Internal Storage (sdcard)** và **Root (/)** trên sidebar.

## v1.2 (QUAN TRỌNG): Chỉ cần scope `com.android.documentsui`
v1.1 yêu cầu scope `com.android.externalstorage` (provider-side hooks) — không hoạt động trên
một số ROM (Vivo/OriginOS đổi tên method, hoặc user quên bật scope). **v1.2 triển khai virtual
root "rootfs" HOÀN TOÀN trong process DocumentsUI bằng cách hook `ContentResolver` +
`ContentProviderClient`. KHÔNG còn cần scope externalstorage.**

Trong LSPosed → Modules → **DocumentsUI Unlocker** → Scope: chỉ cần `com.android.documentsui`.
(Vẫn có thể bật thêm `com.android.externalstorage` — các hook legacy vẫn còn, không gây hại.)

## Cài đặt
1. Cài `app-debug.apk` (versionCode 3, đã ký debug).
2. Bật module, scope `com.android.documentsui`.
3. Force-stop Files app (hoặc reboot).
4. Mở Files → sidebar có **Root (/)** → bấm vào duyệt filesystem thật.

## Debug
```bash
adb logcat -s DocsUIUnlocker
```
- Mọi query tới authority `com.android.externalstorage.documents` đều được log prefix `[CR]`
  (kể cả không phải rootfs) để xem URI thực tế DocumentsUI gửi.
- Khi bấm Root (/), phải thấy `[CR] query uri=content://com.android.externalstorage.documents/document/rootfs%3A...`
  rồi `[CR] INTERCEPT children of / -> N rows`. Nếu không thấy `[CR]` → module chưa load/scope sai.
- Mọi hook bọc try/catch; lỗi được log, không crash app.

## v1.2 mới: ContentResolverHooks (trong process com.android.documentsui)
Hook trên CẢ `ContentResolver` và `ContentProviderClient` (đều intercept được):
| Method (tất cả overloads) | Hành động với URI rootfs |
|---|---|
| `query(...)` (5-arg, 6-arg, Bundle) | `/root/rootfs` → 1 row root; `/document/rootfs:<path>` → metadata; `.../children` → listFiles() |
| `openFileDescriptor(...)` | `ParcelFileDescriptor.open(file, parseMode(mode))` |
| `openAssetFileDescriptor(...)` | `AssetFileDescriptor(pfd, 0, length)` |
| `getType(Uri)` | mime type (dir → `vnd.android.document/directory`) |

Detect rootfs: `URLDecoder.decode(lastPathSegment)` bắt đầu `rootfs:` → resolve `new File(path)`.
Projection được tôn trọng (MatrixCursor theo đúng projection; null → columns chuẩn).

## UI-side hooks (com.android.documentsui — verify từ decompile)
| Class | Method | Hành động |
|---|---|---|
| `base.Shared` | `shouldRestrictStorageAccessFramework(Activity)` | force `false` |
| `base.DocumentInfo` | `isBlockedFromTree()` | force `false` (bỏ chặn Android/data, flag `0x8000`) |
| `base.DocumentInfo` | `updateFromCursor(Cursor, UserId, String)` | strip bit `0x8000` |
| `roots.ProvidersCache` | `getMatchingRootsBlocking(State)` (+ backup `ProvidersAccess.getMatchingRoots`) | đảm bảo primary (sdcard) luôn hiện; inject `Root (/)` (rootId=`rootfs`, documentId=`rootfs:`, authority=externalstorage) — KHỚP với ContentResolver intercept |
| `picker.PickFragment` | `setPickTarget(int,int,boolean,DocumentInfo)` | ép `restrictScopeStorage=false` |

## Legacy hooks (giữ lại, chỉ chạy nếu bật scope externalstorage)
`ExternalStorageHooks`: dynamic scan boolean blockers + full virtual provider (queryRoots,
queryDocument, queryChildDocuments, openDocument, getDocumentType, isChildDocument, create/delete/rename).

## Cấu trúc
```
DocumentsUIUnlocker/
├── build.sh
├── README.md
└── app/src/main/
    ├── AndroidManifest.xml        # v3: versionCode=3
    ├── assets/xposed_init
    ├── res/values/arrays.xml
    └── java/io/github/documentsuiunlocker/
        ├── HookEntry.java             # route + đăng ký cả 3 hook set
        ├── DocumentsUIHooks.java      # 5 UI-side hooks
        ├── ContentResolverHooks.java  # v1.2: virtual root trong process DocumentsUI
        └── ExternalStorageHooks.java  # legacy provider-side (optional scope)
```

## Build
```bash
export JAVA_HOME=/home/user/jdk-17.0.13+11 && export PATH=$JAVA_HOME/bin:$PATH
bash DocumentsUIUnlocker/build.sh
# output: DocumentsUIUnlocker/app/build/outputs/apk/debug/app-debug.apk
```
Xposed API dùng stubs compileOnly, KHÔNG include vào APK.

## Lưu ý
- Ghi vào `/system`, `/data` cần quyền root ở cấp filesystem — module chỉ mở đường dẫn.
- Nếu ROM đổi structure URI, xem log `[CR]` để xác định URI thực tế rồi điều chỉnh `detect()`.
