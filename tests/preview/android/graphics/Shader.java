package android.graphics;

import java.awt.PaintContext;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.Transparency;
import java.awt.geom.AffineTransform;
import java.awt.geom.Point2D;
import java.awt.geom.Rectangle2D;
import java.awt.image.ColorModel;
import java.awt.image.Raster;
import java.awt.image.WritableRaster;

/** Colours that depend on the position. */
public abstract class Shader {
    public enum TileMode { CLAMP }

    private AffineTransform local = new AffineTransform();

    public void setLocalMatrix(Matrix m) {
        local = new AffineTransform(m.t);
    }

    /** Position on the colour line, 0 to 1. */
    abstract float position(double x, double y);

    abstract int[] colors();

    java.awt.Paint toPaint(final float opacity) {
        final AffineTransform mine = local;
        return new java.awt.Paint() {
            @Override
            public int getTransparency() {
                return Transparency.TRANSLUCENT;
            }

            @Override
            public PaintContext createContext(ColorModel cm, Rectangle d, Rectangle2D u,
                    AffineTransform x, RenderingHints h) {
                final AffineTransform inverse = new AffineTransform(x);
                inverse.concatenate(mine);
                try {
                    inverse.invert();
                } catch (java.awt.geom.NoninvertibleTransformException e) {
                    throw new IllegalStateException(e);
                }
                return new PaintContext() {
                    @Override
                    public void dispose() {
                    }

                    @Override
                    public ColorModel getColorModel() {
                        return ColorModel.getRGBdefault();
                    }

                    @Override
                    public Raster getRaster(int x0, int y0, int w, int h) {
                        WritableRaster r = getColorModel().createCompatibleWritableRaster(w, h);
                        int[] px = new int[4];
                        int[] c = colors();
                        for (int y = 0; y < h; y++) {
                            for (int x = 0; x < w; x++) {
                                Point2D p = inverse.transform(
                                        new Point2D.Double(x0 + x + .5, y0 + y + .5), null);
                                float at = Math.max(0, Math.min(1, position(p.getX(), p.getY())))
                                        * (c.length - 1);
                                int i = Math.min((int) at, c.length - 2);
                                float f = at - i;
                                for (int k = 0; k < 4; k++) {
                                    int shift = k == 3 ? 24 : 16 - 8 * k;
                                    float v = (c[i] >>> shift & 255) * (1 - f)
                                            + (c[i + 1] >>> shift & 255) * f;
                                    px[k] = Math.round(k == 3 ? v * opacity : v);
                                }
                                r.setPixel(x, y, px);
                            }
                        }
                        return r;
                    }
                };
            }
        };
    }
}
