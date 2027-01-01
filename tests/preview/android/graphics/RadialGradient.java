package android.graphics;

public class RadialGradient extends Shader {
    private final float cx;
    private final float cy;
    private final float r;
    private final int[] colors;

    public RadialGradient(float cx, float cy, float r, int from, int to, TileMode mode) {
        this.cx = cx;
        this.cy = cy;
        this.r = r;
        colors = new int[] {from, to};
    }

    @Override
    float position(double x, double y) {
        return (float) (Math.hypot(x - cx, y - cy) / r);
    }

    @Override
    int[] colors() {
        return colors;
    }
}
