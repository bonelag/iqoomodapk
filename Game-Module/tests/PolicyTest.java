import io.github.vivogameunlock.Policy;
import java.util.*;

public final class PolicyTest {
    private static int checks;
    private static void check(boolean value, String name) {
        checks++; if (!value) throw new AssertionError(name);
    }
    private static final Set<String> GAMES = new HashSet<>(Arrays.asList("com.garena.game.kgvn", "com.miHoYo.GenshinImpact"));
    private static Policy config(boolean enabled, boolean memc, boolean vsr, int fps) {
        return new Policy(enabled, memc, vsr, fps, GAMES);
    }
    public static void main(String[] args) {
        Policy p = config(true, true, true, 120);
        check(p.allows("com.garena.game.kgvn"), "listed game admitted");
        check(p.allows("com.miHoYo.GenshinImpact"), "listed international game admitted");
        check(!p.allows("com.facebook.katana"), "non-game app never admitted");
        check(!p.allows("com.google.android.apps.maps"), "unlisted app rejected");
        check(!p.allows("android"), "system package rejected");
        check(!new Policy(true, true, true, 120, new HashSet<>(Arrays.asList(Policy.MODULE))).allows(Policy.MODULE), "module excluded");
        check(!p.allows(null), "null rejected");
        check(!p.allows(""), "empty rejected");
        check(new Policy(true, true, true, 120, Collections.<String>emptySet()).packages().isEmpty(), "empty game list admits nothing");
        check(RuntimeStateClosed.admitsNothing(), "closed policy admits nothing");
        check(config(false, true, true, 120).packages().isEmpty(), "master off");
        check(!config(false, true, true, 120).allows("com.garena.game.kgvn"), "master off rejects");
        check(p.feature("BOOST_FRAME_V3_60_120"), "120 FPS mode");
        check(!p.feature("BOOST_FRAME_V3_30_120"), "do not expose incompatible pair");
        check(config(true, true, true, 60).feature("BOOST_FRAME_V3_30_60"), "60 FPS mode");
        check(config(true, true, true, 90).feature("BOOST_FRAME_V3_60_45_90"), "90 FPS mode");
        Policy full144 = new Policy(true, true, true, true, true, 144, GAMES);
        check(full144.targetFps == 144, "144 FPS target accepted");
        check(full144.feature("BOOST_FRAME_V3_60_48_144"), "144 FPS 60->144 mode");
        check(full144.feature("BOOST_FRAME_V3_90_72_144"), "144 FPS 90->144 mode");
        check(!full144.feature("BOOST_FRAME_V3_60_120"), "144 FPS excludes 120-only mode");
        check(full144.feature("GAME_FILTER_ORG_PIC_MODE"), "display unlock enables PQ enhance");
        check(full144.feature("COMPETITION_MODE"), "tools unlock enables competition mode");
        check(full144.feature("CHANGE_VOICE"), "tools unlock enables AI voice changer");
        check(full144.feature("GAME_CUSTOM_SOUND_FOR_VERSION_2"), "tools unlock enables sound EQ/enhance");
        check(full144.feature("GAME_MANIPULATION_TOUCH") && full144.feature("GAME_MANIPULATION_GYROSCOPE"), "tools unlock enables touch/gyro tuning");
        check(!full144.feature("GAME_FILTER_HIGH_FPS_LIMIT") && !full144.feature("GAME_FILTER_PLANB_BLACK_LIST"), "filter blacklists stay false");
        check(!full144.feature("DISPLAY_SETTINGS") && !full144.feature("SUPER_TOUCH") && !full144.feature("GAME_WATCH_HOOK") && !full144.feature("DOUBLE_PLAY"), "unsafe/dead backends stay false");
        Policy gpuAndRrm = new Policy(true, true, true, true, true, true, true, 120, 144, GAMES);
        check(gpuAndRrm.gpuControl && gpuAndRrm.monsterPlus && gpuAndRrm.refreshHz == 144, "10-arg policy fields preserved");
        check(gpuAndRrm.feature("DISPLAY_SETTINGS"), "gpuControl enables DISPLAY_SETTINGS");
        check(!gpuAndRrm.feature("SUPER_TOUCH") && !gpuAndRrm.feature("GAME_WATCH_HOOK") && !gpuAndRrm.feature("DOUBLE_PLAY"), "dead backends stay false even with gpuControl");
        check(Policy.normalizeRefreshHz(60) == 60 && Policy.normalizeRefreshHz(90) == 90
                && Policy.normalizeRefreshHz(120) == 120 && Policy.normalizeRefreshHz(144) == 144, "valid refresh Hz accepted");
        check(Policy.normalizeRefreshHz(0) == 0 && Policy.normalizeRefreshHz(75) == 0 && Policy.normalizeRefreshHz(-1) == 0, "invalid refresh Hz normalized to 0");
        check(Policy.normalizePriority(1) == 1 && Policy.normalizePriority(9) == 9
                && Policy.normalizePriority(0) == 8 && Policy.normalizePriority(10) == 8, "RRM priority normalized to 1..9 default 8");
        check(Policy.normalizeFpsCounterMode(0) == 0 && Policy.normalizeFpsCounterMode(1) == 1
                && Policy.normalizeFpsCounterMode(2) == 2 && Policy.normalizeFpsCounterMode(3) == 0, "FPS counter mode normalized");
        check(!config(true, false, true, 120).feature("FRAME_INTERPOLATION"), "MEMC disabled");
        check(!config(true, true, false, 120).feature("SUPER_RESOLUTION"), "VSR disabled");
        check(!p.feature("COMPETITION_MODE"), "unrelated OEM feature unchanged");
        check(!p.feature(null), "null feature");
        check(config(true, true, true, 999).targetFps == 120, "invalid FPS normalized");
        check(Policy.GPU_ROUTE == 3, "ROM MEMC GPU route");
        check(Policy.thermalStopped(false, 47), "stop at 47");
        check(Policy.thermalStopped(true, 45), "stay stopped in hysteresis band");
        check(!Policy.thermalStopped(true, 44), "recover at 44");
        check(!Policy.thermalStopped(false, 46), "remain on below stop threshold");
        check(Policy.thermalStopped(false, 0), "unknown temperature does not enable generic native profile");
        check(Policy.thermalStopped(false, Double.NaN), "NaN temperature rejected");
        check(Policy.thermalStopped(false, Double.POSITIVE_INFINITY), "infinite temperature rejected");
        System.out.println("PolicyTest: " + checks + " checks passed");
    }

    private static final class RuntimeStateClosed {
        static boolean admitsNothing() {
            Policy closed = new Policy(false, false, false, 120, Collections.<String>emptySet());
            return !closed.allows("com.garena.game.kgvn") && closed.packages().isEmpty();
        }
    }
}
