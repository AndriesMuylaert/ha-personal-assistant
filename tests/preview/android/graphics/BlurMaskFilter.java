package android.graphics;

public class BlurMaskFilter extends MaskFilter {
    public enum Blur { NORMAL }

    final float sigma;

    public BlurMaskFilter(float radius, Blur style) {
        sigma = 0.57735f * radius + 0.5f; // The same formula as Skia.
    }
}
