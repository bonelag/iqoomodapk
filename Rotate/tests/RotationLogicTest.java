import vn.rotate.landscapeflip.RotationLogic;

public final class RotationLogicTest {
    public static void main(String[] args) {
        check(RotationLogic.oppositeLandscape(2400, 1080, 1) == 3);
        check(RotationLogic.oppositeLandscape(2400, 1080, 3) == 1);
        check(RotationLogic.oppositeLandscape(1080, 2400, 0) == -1);
        check(RotationLogic.oppositeLandscape(1080, 2400, 2) == -1);
        check(RotationLogic.oppositeLandscape(1080, 1080, 1) == -1);
        check(RotationLogic.oppositeLandscape(2560, 1600, 0) == 2);
        check(RotationLogic.oppositeLandscape(2560, 1600, 2) == 0);
        vn.rotate.landscapeflip.RotationSession session = new vn.rotate.landscapeflip.RotationSession("game", "Main");
        session.event("game", "Main", 2, 1000);
        session.event("tiktok", "Floating", 1, 1100);
        check(!session.ended(5000));
        session.event("game", "Main", 1, 5100);
        check(!session.ended(6000));
        session.event("game", "Main", 23, 6100);
        session.event("game", "Next", 1, 6200);
        check(!session.ended(8000));
        session.event("game", "Main", 23, 8100);
        check(!session.ended(9000));
        session.event("game", "Next", 23, 9100);
        check(!session.ended(9500));
        check(session.ended(10000));
        System.out.println("PASS: rotation and session lifecycle (floating app, pause, activity switch, exit)");
    }

    private static void check(boolean result) {
        if (!result) throw new AssertionError("Incorrect rotation");
    }
}
