package io.github.vivogameunlock;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;

final class ConfigStore {
    static final String[] FLAGS = {"enabled", "memc", "vsr", "display", "tools", "gpu_control", "monster_plus"};
    private ConfigStore() { }

    static synchronized SharedPreferences preferences(Context ctx) {
        Context storage = ctx.createDeviceProtectedStorageContext();
        SharedPreferences p = storage.getSharedPreferences("config", 0);
        if (!p.getBoolean("direct_boot_ready", false)) {
            if (!ctx.getSystemService(android.os.UserManager.class).isUserUnlocked())
                throw new IllegalStateException("Configuration migration requires first unlock");
            SharedPreferences old = ctx.getSharedPreferences("config", 0);
            Bundle previous = read(old);
            write(p, previous);
            p.edit().putBoolean("direct_boot_ready", true).apply();
        }
        return p;
    }

    static Bundle read(Context ctx) { return read(preferences(ctx)); }

    static Bundle read(SharedPreferences p) {
        Bundle b = new Bundle();
        b.putInt("protocol", 1);
        for (String key : FLAGS) b.putBoolean(key, p.getBoolean(key, true));
        b.putBoolean("bypass_device", p.getBoolean("bypass_device", true));
        b.putBoolean("hide_game_center", p.getBoolean("hide_game_center", true));
        b.putBoolean("perf_extra_stats", p.getBoolean("perf_extra_stats", true));
        b.putInt("fps_counter_mode", Policy.normalizeFpsCounterMode(p.getInt("fps_counter_mode", 0)));
        b.putInt("rrm_global_hz", Policy.normalizeRefreshHz(p.getInt("rrm_global_hz", 0)));
        b.putInt("rrm_priority", Policy.normalizePriority(p.getInt("rrm_priority", 8)));
        b.putInt("target_fps", p.getInt("target_fps", 120));
        b.putLong("revision", p.getLong("revision", 0));
        b.putString("profiles", ConfigContract.limited(p.getString("profiles", "{}")));
        b.putString("appearance", ConfigContract.limited(p.getString("appearance", "{}")));
        return b;
    }

    static void write(SharedPreferences p, Bundle b) {
        SharedPreferences.Editor e = p.edit().putBoolean("received", true);
        for (String key : FLAGS) e.putBoolean(key, b.getBoolean(key, true));
        e.putBoolean("bypass_device", b.getBoolean("bypass_device", true));
        e.putBoolean("hide_game_center", b.getBoolean("hide_game_center", true));
        e.putBoolean("perf_extra_stats", b.getBoolean("perf_extra_stats", true));
        e.putInt("fps_counter_mode", Policy.normalizeFpsCounterMode(b.getInt("fps_counter_mode", 0)));
        e.putInt("rrm_global_hz", Policy.normalizeRefreshHz(b.getInt("rrm_global_hz", 0)));
        e.putInt("rrm_priority", Policy.normalizePriority(b.getInt("rrm_priority", 8)));
        e.putString("profiles", ConfigContract.limited(b.getString("profiles", "{}")));
        e.putString("appearance", ConfigContract.limited(b.getString("appearance", "{}")));
        e.putInt("target_fps", b.getInt("target_fps", 120))
                .putLong("revision", b.getLong("revision", 0)).apply();
    }

    static void captureDefaults(Context ctx, String games) {
        SharedPreferences prefs;
        try { prefs = preferences(ctx); }
        catch (IllegalStateException locked) { return; } // runs again after the first unlock
        try {
            org.json.JSONObject profiles = new org.json.JSONObject(prefs.getString("profiles", "{}"));
            boolean changed = false;
            for (String pkg : games.split(";")) {
                if (pkg.isEmpty() || profiles.has(pkg)) continue;
                org.json.JSONObject profile = new org.json.JSONObject();
                profile.put("memc", prefs.getBoolean("memc", true));
                profile.put("vsr", prefs.getBoolean("vsr", true));
                profile.put("display", prefs.getBoolean("display", true));
                profile.put("tools", prefs.getBoolean("tools", true));
                profile.put("gpu_control", prefs.getBoolean("gpu_control", true));
                profile.put("monster_plus", prefs.getBoolean("monster_plus", true));
                profile.put("target_fps", prefs.getInt("target_fps", 120));
                profile.put("refresh_hz", 0);
                profiles.put(pkg, profile);
                changed = true;
            }
            if (changed) prefs.edit().putString("profiles", profiles.toString()).apply();
        } catch (org.json.JSONException invalid) {
            android.util.Log.w("CubeUnlocker", "Cannot save game defaults", invalid);
        }
    }

    static void publish(Context ctx) {
        // A user UI change only writes this module's own preferences and sends configuration.
        SharedPreferences p = preferences(ctx);
        p.edit().putLong("revision", Math.max(System.currentTimeMillis(), p.getLong("revision", 0) + 1)).apply();
        for (String pkg : ConfigContract.TARGETS) send(ctx, pkg, true);
    }

    static void ping(Context ctx) {
        for (String pkg : ConfigContract.TARGETS) send(ctx, pkg, true);
    }

    static void send(Context ctx, String pkg) {
        send(ctx, pkg, false);
    }

    static void send(Context ctx, String pkg, boolean ping) {
        if (!ConfigContract.targetAllowed(pkg)) return;
        Bundle extras = read(ctx);
        if (ping) extras.putBoolean("ping", true);
        ctx.sendBroadcast(new Intent(ConfigContract.ACTION).setPackage(pkg).putExtras(extras)
                .addFlags(Intent.FLAG_RECEIVER_FOREGROUND));
    }
}
