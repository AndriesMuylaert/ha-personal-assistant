package android.graphics;

import java.awt.AlphaComposite;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.Shape;
import java.awt.geom.AffineTransform;
import java.awt.geom.Arc2D;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Line2D;
import java.awt.geom.Rectangle2D;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.util.ArrayDeque;
import java.util.Deque;

/** Android's canvas on top of Java2D, with only what the painter needs. */
public class Canvas {
    private final BufferedImage image;
    private final Graphics2D g;
    private final Deque<Object[]> saved = new ArrayDeque<Object[]>();

    public Canvas(Bitmap b) {
        image = b.image;
        g = smooth(image);
    }

    private static Graphics2D smooth(BufferedImage image) {
        Graphics2D g = image.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING,
                RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_FRACTIONALMETRICS,
                RenderingHints.VALUE_FRACTIONALMETRICS_ON);
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION,
                RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        return g;
    }

    private void shape(Shape s, Paint p) {
        Shape filled = p.style == Paint.Style.STROKE ? p.stroke().createStrokedShape(s) : s;
        if (p.mask == null) {
            g.setPaint(p.paint());
            g.fill(filled);
            return;
        }
        // Blur the shape, then colour it, like a mask filter does.
        float sigma = ((BlurMaskFilter) p.mask).sigma;
        int w = image.getWidth();
        int h = image.getHeight();
        int pad = (int) Math.ceil(3 * sigma);
        BufferedImage mask = new BufferedImage(w + 2 * pad, h + 2 * pad, BufferedImage.TYPE_INT_ARGB);
        Graphics2D m = smooth(mask);
        m.translate(pad, pad);
        m.fill(filled);
        float[] a = new float[mask.getWidth() * mask.getHeight()];
        for (int i = 0; i < a.length; i++) {
            a[i] = mask.getRGB(i % mask.getWidth(), i / mask.getWidth()) >>> 24;
        }
        a = blur(blur(a, mask.getWidth(), mask.getHeight(), sigma, pad, 1, 0), mask.getWidth(),
                mask.getHeight(), sigma, pad, 0, 1);
        BufferedImage layer = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
        Graphics2D l = smooth(layer);
        l.setPaint(p.paint());
        l.fillRect(0, 0, w, h);
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int c = layer.getRGB(x, y);
                float v = a[(y + pad) * mask.getWidth() + x + pad] / 255;
                layer.setRGB(x, y, Math.round((c >>> 24) * v) << 24 | c & 0xFFFFFF);
            }
        }
        g.drawImage(layer, 0, 0, null);
    }

    private static float[] blur(float[] a, int w, int h, float sigma, int reach, int dx, int dy) {
        float[] out = new float[a.length];
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                float sum = 0;
                float weight = 0;
                for (int k = -reach; k <= reach; k++) {
                    float f = (float) Math.exp(-k * k / (2 * sigma * sigma));
                    weight += f;
                    int px = x + k * dx;
                    int py = y + k * dy;
                    if (px >= 0 && py >= 0 && px < w && py < h) {
                        sum += f * a[py * w + px];
                    }
                }
                out[y * w + x] = sum / weight;
            }
        }
        return out;
    }

    public void drawRect(float l, float t, float r, float b, Paint p) {
        shape(new Rectangle2D.Float(l, t, r - l, b - t), p);
    }

    public void drawRect(RectF r, Paint p) {
        drawRect(r.left, r.top, r.right, r.bottom, p);
    }

    public void drawRoundRect(RectF r, float rx, float ry, Paint p) {
        shape(new RoundRectangle2D.Float(r.left, r.top, r.right - r.left, r.bottom - r.top,
                2 * rx, 2 * ry), p);
    }

    public void drawOval(RectF r, Paint p) {
        shape(new Ellipse2D.Float(r.left, r.top, r.right - r.left, r.bottom - r.top), p);
    }

    public void drawCircle(float x, float y, float r, Paint p) {
        shape(new Ellipse2D.Float(x - r, y - r, 2 * r, 2 * r), p);
    }

    public void drawArc(RectF r, float start, float sweep, boolean center, Paint p) {
        shape(new Arc2D.Float(r.left, r.top, r.right - r.left, r.bottom - r.top, -start, -sweep,
                center ? Arc2D.PIE : Arc2D.OPEN), p);
    }

    public void drawLine(float x0, float y0, float x1, float y1, Paint p) {
        g.setPaint(p.paint());
        g.fill(p.stroke().createStrokedShape(new Line2D.Float(x0, y0, x1, y1)));
    }

    public void drawText(String s, float x, float y, Paint p) {
        g.setPaint(p.paint());
        g.setFont(p.font());
        g.drawString(s, x, y);
    }

    public void drawBitmap(Bitmap b, Rect from, RectF to, Paint p) {
        g.setComposite(AlphaComposite.SrcOver.derive((p.color >>> 24) / 255f));
        g.drawImage(b.image, Math.round(to.left), Math.round(to.top), Math.round(to.right - to.left),
                Math.round(to.bottom - to.top), null);
        g.setComposite(AlphaComposite.SrcOver);
    }

    public int save() {
        saved.push(new Object[] {g.getTransform(), g.getClip()});
        return saved.size();
    }

    public void restore() {
        Object[] s = saved.pop();
        g.setTransform((AffineTransform) s[0]);
        g.setClip((Shape) s[1]);
    }

    public void rotate(float degrees, float x, float y) {
        g.rotate(Math.toRadians(degrees), x, y);
    }

    public boolean clipPath(Path p) {
        g.clip(p.p);
        return true;
    }

    public boolean clipRect(float l, float t, float r, float b) {
        g.clip(new Rectangle2D.Float(l, t, r - l, b - t));
        return true;
    }
}
