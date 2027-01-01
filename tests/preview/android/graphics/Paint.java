package android.graphics;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.font.FontRenderContext;
import java.io.File;

public class Paint {
    public static final int ANTI_ALIAS_FLAG = 1;
    public static final int FILTER_BITMAP_FLAG = 2;

    public enum Style { FILL, STROKE }

    private static final Font REGULAR = load("Roboto-Regular.ttf");
    private static final Font MEDIUM = load("Roboto-Medium.ttf");

    int color = 0xFF000000;
    Style style = Style.FILL;
    float stroke = 1;
    float size = 12;
    Shader shader;
    MaskFilter mask;
    Typeface face = new Typeface(false);

    public Paint(int flags) {
    }

    private static Font load(String name) {
        try {
            return Font.createFont(Font.TRUETYPE_FONT,
                    new File("/usr/share/fonts/truetype/roboto/unhinted/RobotoTTF/" + name));
        } catch (java.awt.FontFormatException | java.io.IOException e) {
            throw new IllegalStateException("apt install fonts-roboto-unhinted", e);
        }
    }

    public void setColor(int c) {
        color = c;
    }

    public void setAlpha(int a) {
        color = (a << 24) | (color & 0xFFFFFF);
    }

    public void setStyle(Style s) {
        style = s;
    }

    public void setStrokeWidth(float w) {
        stroke = w;
    }

    public void setTextSize(float s) {
        size = s;
    }

    public Shader setShader(Shader s) {
        shader = s;
        return s;
    }

    public MaskFilter setMaskFilter(MaskFilter m) {
        mask = m;
        return m;
    }

    public Typeface setTypeface(Typeface t) {
        face = t;
        return t;
    }

    public float measureText(String s) {
        return (float) font().getStringBounds(s, new FontRenderContext(null, true, true)).getWidth();
    }

    Font font() {
        return (face.medium ? MEDIUM : REGULAR).deriveFont(size);
    }

    java.awt.Paint paint() {
        return shader != null ? shader.toPaint((color >>> 24) / 255f) : new Color(color, true);
    }

    BasicStroke stroke() {
        return new BasicStroke(stroke, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER);
    }
}
