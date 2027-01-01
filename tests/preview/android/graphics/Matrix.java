package android.graphics;

import java.awt.geom.AffineTransform;

public class Matrix {
    final AffineTransform t = new AffineTransform();

    public void setRotate(float degrees, float x, float y) {
        t.setToRotation(Math.toRadians(degrees), x, y);
    }

    public void setScale(float x, float y) {
        t.setToScale(x, y);
    }

    public boolean postTranslate(float x, float y) {
        t.preConcatenate(AffineTransform.getTranslateInstance(x, y));
        return true;
    }
}
