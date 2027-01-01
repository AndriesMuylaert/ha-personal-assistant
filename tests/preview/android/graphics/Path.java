package android.graphics;

import java.awt.geom.Ellipse2D;
import java.awt.geom.Path2D;

public class Path {
    public enum Direction { CW }

    final Path2D.Float p = new Path2D.Float();

    public void reset() {
        p.reset();
    }

    public void addCircle(float x, float y, float r, Direction d) {
        p.append(new Ellipse2D.Float(x - r, y - r, 2 * r, 2 * r), false);
    }
}
