package vn.rotate.landscapeflip;

public final class RotationLogic {
    public static int oppositeLandscape(int width, int height, int rotation) {
        return width > height ? (rotation + 2) % 4 : -1;
    }
}
