package io.github.vivogameunlock;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.SystemClock;
import android.provider.Settings;

/** Manifest permission DUMP restricts requests to privileged callers, including the system UID hosts. */
public final class ConfigRequestReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context ctx, Intent intent) {
        if (intent == null) return;
        String pkg = intent.getStringExtra("target");
        if (!ConfigContract.targetAllowed(pkg)) return;

        long now = SystemClock.elapsedRealtime();
        int boot = Settings.Global.getInt(ctx.getContentResolver(), "boot_count", -1);
        SharedPreferences.Editor editor = ctx.createDeviceProtectedStorageContext()
                .getSharedPreferences("runtime_status", 0).edit()
                .putLong("hb_" + pkg, now)
                .putInt("boot_" + pkg, boot);
        if (intent.hasExtra("hook_version")) {
            editor.putString("ver_" + pkg, ConfigContract.limited(intent.getStringExtra("hook_version")));
        }
        if (intent.hasExtra("pid")) {
            editor.putInt("pid_" + pkg, intent.getIntExtra("pid", -1));
        }
        if (intent.hasExtra("display_chip")) {
            editor.putString("display_chip", ConfigContract.limited(intent.getStringExtra("display_chip")));
        }
        if (intent.hasExtra("dex_status")) {
            editor.putString("dex_status_" + pkg, ConfigContract.limited(intent.getStringExtra("dex_status")));
        }
        if ("android".equals(pkg)) {
            editor.putLong("heartbeat", now).putInt("boot", boot);
        }
        if ("com.vivo.gamecube".equals(pkg) && intent.hasExtra("game_count")) {
            String games = ConfigContract.limited(intent.getStringExtra("games"));
            ConfigStore.captureDefaults(ctx, games);
            editor.putString("games", games)
                    .putInt("game_count", Math.max(0, intent.getIntExtra("game_count", 0)))
                    .putLong("games_heartbeat", now);
        }
        if ("com.vivo.gamecube".equals(pkg) && intent.hasExtra("game_result_id")) {
            editor.putString("game_result_id", ConfigContract.limited(intent.getStringExtra("game_result_id")))
                    .putString("game_error", ConfigContract.limited(intent.getStringExtra("game_error")));
        }
        editor.apply();
        RuntimeStatusBus.notifyUpdated();

        if (!intent.getBooleanExtra("ack", false)) {
            try { ConfigStore.send(ctx, pkg); }
            catch (IllegalStateException e) { android.util.Log.w("VivoGameUnlock", "Config waits for first unlock", e); }
        }
    }
}
