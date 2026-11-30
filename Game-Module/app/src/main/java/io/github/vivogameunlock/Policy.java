package io.github.vivogameunlock;

import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

/** Android-independent policy, exercised by tests/PolicyTest.java. */
public final class Policy {
    public static final String MODULE = "io.github.vivogameunlock";
    public static final int GPU_ROUTE = 3;
    public final boolean enabled, memc, vsr, display, tools, gpuControl, monsterPlus;
    public final int targetFps;
    public final int refreshHz; // 0 = follow global/system, or 60/90/120/144
    private final Set<String> games;

    /** games = packages the user enabled in GameCube "Supported games". Nothing else is ever admitted. */
    public Policy(boolean enabled, boolean memc, boolean vsr, int targetFps, Set<String> games) {
        this(enabled, memc, vsr, false, false, false, false, targetFps, 0, games);
    }

    public Policy(boolean enabled, boolean memc, boolean vsr, boolean display, boolean tools,
            int targetFps, Set<String> games) {
        this(enabled, memc, vsr, display, tools, false, false, targetFps, 0, games);
    }

    public Policy(boolean enabled, boolean memc, boolean vsr, boolean display, boolean tools,
            boolean gpuControl, boolean monsterPlus, int targetFps, int refreshHz, Set<String> games) {
        this.enabled = enabled;
        this.memc = memc;
        this.vsr = vsr;
        this.display = display;
        this.tools = tools;
        this.gpuControl = gpuControl;
        this.monsterPlus = monsterPlus;
        this.targetFps = targetFps == 60 || targetFps == 90 || targetFps == 120 || targetFps == 144 ? targetFps : 120;
        this.refreshHz = normalizeRefreshHz(refreshHz);
        this.games = Collections.unmodifiableSet(new HashSet<>(games));
    }

    public static int normalizeRefreshHz(int hz) {
        return hz == 60 || hz == 90 || hz == 120 || hz == 144 ? hz : 0;
    }

    public static int normalizePriority(int tier) {
        return tier >= 1 && tier <= 9 ? tier : 8;
    }

    public static int normalizeFpsCounterMode(int mode) {
        return mode >= 0 && mode <= 2 ? mode : 0;
    }

    public boolean allows(String pkg) {
        return enabled && pkg != null && !MODULE.equals(pkg) && games.contains(pkg);
    }

    public Set<String> packages() {
        return enabled ? games : Collections.<String>emptySet();
    }

    public static boolean thermalStopped(boolean previous, double temperature) {
        if (Double.isNaN(temperature) || Double.isInfinite(temperature) || temperature <= 0 || temperature >= 47) return true;
        if (temperature <= 44) return false;
        return previous;
    }

    public boolean feature(String name) {
        if (name == null) return false;
        if (name.equals("FRAME_INTERPOLATION") || name.equals("BOOST_FRAME")
                || name.equals("OPTIMIZE_POWER") || name.equals("BOOST_FRAME_V3")
                || name.equals("OPTIMIZE_POWER_V3")) return memc;
        if (name.equals("SUPER_RESOLUTION") || name.equals("SUPER_HD_ENGINE")) return vsr;
        if (name.equals("GAME_FILTER_ORG_PIC_MODE")) return display;
        if (name.equals("DISPLAY_SETTINGS")) return gpuControl;
        if (name.equals("COMPETITION_MODE") || name.equals("CHANGE_VOICE")
                || name.equals("GAME_CUSTOM_SOUND_FOR_VERSION_1")
                || name.equals("GAME_CUSTOM_SOUND_FOR_VERSION_2")
                || name.equals("GAME_MANIPULATION_TOUCH")
                || name.equals("GAME_MANIPULATION_GYROSCOPE")) return tools;
        // Expose only a coherent pair for generic V3 profiles, not every OEM mode.
        if (name.equals("BOOST_FRAME_V3_30_60")) return memc && targetFps == 60;
        if (name.equals("BOOST_FRAME_V3_60_45_90")) return memc && targetFps == 90;
        if (name.equals("BOOST_FRAME_V3_60_120")) return memc && targetFps == 120;
        if (name.equals("BOOST_FRAME_V3_60_48_144") || name.equals("BOOST_FRAME_V3_90_72_144"))
            return memc && targetFps == 144;
        if (name.equals("OPTIMIZE_POWER_V3_60_30_60")) return memc;
        return false;
    }
}
