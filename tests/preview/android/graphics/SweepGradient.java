package android.graphics;

public class SweepGradient extends Shader {
    private final float cx;
    private final float cy;
    private final int[] colors;

    public SweepGradient(float cx, float cy, int[] colors, float[] positions) {
        this.cx = cx;
        this.cy = cy;
        this.colors = colors;
    }

    @Override
    float position(double x, double y) {
        double a = Math.atan2(y - cy, x - cx) / (2 * Math.PI);
        return (float) (a < 0 ? a + 1 : a);
    }

    @Override
    int[] colors() {
        return colors;
    }
}
