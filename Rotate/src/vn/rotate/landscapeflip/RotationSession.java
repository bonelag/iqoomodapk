package vn.rotate.landscapeflip;

public final class RotationSession {
    private final String owner;
    private String activity;
    private long stoppedAt;

    public RotationSession(String owner, String activity) {
        this.owner = owner;
        this.activity = activity;
    }

    public void event(String name, String screen, int type, long time) {
        if (!owner.equals(name)) return;
        if (type == 1) {
            activity = screen;
            stoppedAt = 0;
        } else if (type == 23 && java.util.Objects.equals(activity, screen)) {
            stoppedAt = time;
        }
    }

    public boolean ended(long now) {
        return stoppedAt > 0 && now - stoppedAt >= 800;
    }
}
