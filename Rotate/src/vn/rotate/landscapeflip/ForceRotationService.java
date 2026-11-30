package vn.rotate.landscapeflip;

import android.app.*;
import android.content.*;
import android.content.pm.ActivityInfo;
import android.graphics.PixelFormat;
import android.graphics.Point;
import android.hardware.display.DisplayManager;
import android.os.*;
import android.provider.Settings;
import android.view.*;
import android.widget.Toast;

public final class ForceRotationService extends Service {
    private WindowManager windows;
    private View overlay;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private long lastEvent;
    private boolean watching;
    private RotationSession session;
    private final java.util.Set<String> launchers = new java.util.HashSet<>();
    private final BroadcastReceiver homeReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            String reason = intent.getStringExtra("reason");
            if ("homekey".equals(reason) || "recentapps".equals(reason)) stopSelf();
        }
    };
    private final Runnable watchApp = new Runnable() {
        @Override public void run() {
            long now = System.currentTimeMillis();
            android.app.usage.UsageEvents events = getSystemService(android.app.usage.UsageStatsManager.class)
                    .queryEvents(lastEvent, now);
            android.app.usage.UsageEvents.Event event = new android.app.usage.UsageEvents.Event();
            while (events.hasNextEvent()) {
                events.getNextEvent(event);
                if (event.getEventType() == android.app.usage.UsageEvents.Event.ACTIVITY_RESUMED
                        && launchers.contains(event.getPackageName())) {
                    stopSelf();
                    return;
                }
                session.event(event.getPackageName(), event.getClassName(), event.getEventType(), event.getTimeStamp());
            }
            lastEvent = now + 1;
            if (session.ended(now) || !getSystemService(PowerManager.class).isInteractive()) { stopSelf(); return; }
            handler.postDelayed(this, 350);
        }
    };

    @Override public IBinder onBind(Intent intent) { return null; }

    @Override public void onCreate() {
        super.onCreate();
        windows = getSystemService(WindowManager.class);
        Intent home = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME);
        for (android.content.pm.ResolveInfo info : getPackageManager().queryIntentActivities(home, 0)) {
            launchers.add(info.activityInfo.packageName);
        }
        IntentFilter filter = new IntentFilter(Intent.ACTION_CLOSE_SYSTEM_DIALOGS);
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(homeReceiver, filter, Context.RECEIVER_EXPORTED);
        else registerReceiver(homeReceiver, filter);
        NotificationManager manager = getSystemService(NotificationManager.class);
        manager.createNotificationChannel(new NotificationChannel("rotation", "Ép xoay màn hình", NotificationManager.IMPORTANCE_LOW));
        PendingIntent stop = PendingIntent.getService(this, 0, new Intent(this, ForceRotationService.class).setAction("stop"), PendingIntent.FLAG_IMMUTABLE);
        Notification notification = new Notification.Builder(this, "rotation")
                .setSmallIcon(getResources().getIdentifier("ic_rotate", "drawable", getPackageName()))
                .setContentTitle("Đảo chiều ngang")
                .setContentText("Đang giữ hướng. Bấm Dừng để trả hướng cho ứng dụng.")
                .addAction(new Notification.Action.Builder(null, "Dừng ép xoay", stop).build())
                .setOngoing(true).build();
        startForeground(1, notification);
    }

    @SuppressWarnings("deprecation")
    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null || "stop".equals(intent.getAction())) { stopSelf(); return START_NOT_STICKY; }
        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "Cần quyền hiển thị trên ứng dụng khác", Toast.LENGTH_LONG).show();
            stopSelf(); return START_NOT_STICKY;
        }
        Display display = getSystemService(DisplayManager.class).getDisplay(Display.DEFAULT_DISPLAY);
        Point size = new Point();
        display.getRealSize(size);
        int next = RotationLogic.oppositeLandscape(size.x, size.y, display.getRotation());
        if (next < 0) {
            Toast.makeText(this, "Chỉ đảo khi màn hình đang ngang", Toast.LENGTH_SHORT).show();
            if (overlay == null) stopSelf();
            return START_NOT_STICKY;
        }
        if (session == null) {
            long now = System.currentTimeMillis();
            android.app.usage.UsageEvents events = getSystemService(android.app.usage.UsageStatsManager.class)
                    .queryEvents(now - 86400000L, now);
            android.app.usage.UsageEvents.Event event = new android.app.usage.UsageEvents.Event();
            String owner = null;
            String activity = null;
            while (events.hasNextEvent()) {
                events.getNextEvent(event);
                if (event.getEventType() != android.app.usage.UsageEvents.Event.ACTIVITY_RESUMED
                        || getPackageName().equals(event.getPackageName())
                        || "com.android.systemui".equals(event.getPackageName())) continue;
                owner = event.getPackageName();
                activity = event.getClassName();
            }
            if (owner == null || activity == null) {
                Toast.makeText(this, "Cần quyền truy cập sử dụng để nhận diện ứng dụng chính", Toast.LENGTH_LONG).show();
                stopSelf();
                return START_NOT_STICKY;
            }
            session = new RotationSession(owner, activity);
            android.util.Log.i("LandscapeFlip", "Lock owner=" + owner + " activity=" + activity);
        }
        WindowManager.LayoutParams params = new WindowManager.LayoutParams(1, 1,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
                PixelFormat.TRANSLUCENT);
        params.gravity = Gravity.TOP | Gravity.LEFT;
        params.screenOrientation = next == 3 ? ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE
                : next == 1 ? ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
                : next == 2 ? ActivityInfo.SCREEN_ORIENTATION_REVERSE_PORTRAIT : ActivityInfo.SCREEN_ORIENTATION_PORTRAIT;
        params.setTitle("LandscapeFlipOrientation");
        try {
            if (overlay == null) {
                overlay = new View(this);
                windows.addView(overlay, params);
            } else windows.updateViewLayout(overlay, params);
            if (!watching) {
                watching = true;
                lastEvent = System.currentTimeMillis();
                handler.postDelayed(watchApp, 350);
            }
        } catch (RuntimeException error) {
            Toast.makeText(this, "ROM từ chối cửa sổ ép xoay: " + error.getClass().getSimpleName(), Toast.LENGTH_LONG).show();
            stopSelf();
        }
        return START_NOT_STICKY;
    }

    @Override public void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        unregisterReceiver(homeReceiver);
        if (overlay != null) {
            try { windows.removeView(overlay); } catch (RuntimeException ignored) { }
        }
        super.onDestroy();
    }
}
