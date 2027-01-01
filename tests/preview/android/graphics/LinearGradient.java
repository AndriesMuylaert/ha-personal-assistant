package android.graphics;

public class LinearGradient extends Shader {
    private final float x0;
    private final float y0;
    private final float dx;
    private final float dy;
    private final int[] colors;

    public LinearGradient(float x0, float y0, float x1, float y1, int from, int to, TileMode mode) {
        this.x0 = x0;
        this.y0 = y0;
        dx = x1 - x0;
        dy = y1 - y0;
        colors = new int[] {from, to};
    }

    @Override
    float position(double x, double y) {
        return (float) (((x - x0) * dx + (y - y0) * dy) / (dx * dx + dy * dy));
    }

    @Override
    int[] colors() {
        return colors;
    }
}
