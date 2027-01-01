package android.graphics;

public class Typeface {
    public static final int NORMAL = 0;
    final boolean medium;

    Typeface(boolean medium) {
        this.medium = medium;
    }

    public static Typeface create(String family, int style) {
        return new Typeface(family.endsWith("medium"));
    }
}
