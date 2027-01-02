package be.sm08p.assistant;

import android.graphics.Bitmap;
import android.graphics.Canvas;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.io.File;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.util.List;

import javax.imageio.ImageIO;

import be.sm08p.assistant.core.Assistant;
import be.sm08p.assistant.core.Assistant.Phase;
import be.sm08p.assistant.core.Tile;

/** Draws the app's real screens to PNG files, without a tablet. Usage: Preview docs-folder brand-folder */
public class Preview {
    static File folder;

    public static void main(String[] args) throws Exception {
        folder = new File(args[0]);
        Assistant a = new Assistant(null, null, null, null);

        a.phase = Phase.LISTENING;
        icon(a, new File(args[1], "icon.png"), 256);
        icon(a, new File(args[1], "icon@2x.png"), 512);
        render("listening", "aura", a, 1280, 800, 1.3f, 0.7f);

        a.phase = Phase.LISTENING;
        for (String[] t : new String[][] {{"Kitchen light", "light", "on"}, {"Sofa lamp", "light", "on"},
                {"Ceiling fan", "fan", "on"}, {"Coffee machine", "switch", "off"},
                {"Bedroom blinds", "cover", "closed"}, {"Garden spots", "light", "off"}}) {
            a.tiles.add(tile(t[0], t[1], t[2]));
        }
        render("touch", "aura", a, 1280, 800, 4.1f, 0.2f);

        a.tiles.clear();
        a.phase = Phase.THINKING;
        a.heard = "What's the temperature upstairs?";
        render("thinking", "aura", a, 1280, 800, 2.2f, 0);

        a.phase = Phase.SPEAKING;
        a.heard = "Turn on the kitchen light";
        a.answer = "Turned on the light";
        a.tiles.add(tile("Kitchen light", "light", "on"));
        render("answer", "aura", a, 1280, 800, 5.7f, 0.3f);

        render("portrait", "home", a, 800, 1280, 5.7f, 0.3f);

        a.tiles.clear();
        a.heard = "Plan a cosy evening for four, with dinner, music and the right lighting";
        a.answer = "Here is a **plan** for tonight:\n\n- 18:30 Dim the living room to 40% and warm white\n"
                + "- 19:00 Start the oven at 180 degrees for the lasagne, it takes about 40 minutes\n"
                + "- 19:15 Play the jazz playlist in the kitchen\n- 20:00 Dinner\n"
                + "- 21:30 Close the blinds and switch on the garden spots\n\n"
                + "Shall I schedule all of this for you, or would you like to change something first?";
        timer(a, "pasta", 754, 1200, false);
        render("long", "aura", a, 1280, 800, 3.3f, 0.4f);

        a.timers.clear();
        a.phase = Phase.HIDDEN;
        timer(a, "pasta", 0, 1200, true);
        render("timer", "home_dark", a, 800, 1280, 0.4f, 0);
        a.timers.clear();
        a.phase = Phase.SHOWING;
        a.heard = "";
        a.answer = "";
        a.problem = Assistant.Problem.NOT_CONNECTED;
        render("problem", "home", a, 800, 1280, 1f, 0);
    }

    /** The orb on its own, for Home Assistant and HACS. */
    private static void icon(Assistant a, File file, int size) throws Exception {
        int full = size * 600 / 93; // The orb is 93 of the 600 units wide.
        Bitmap b = Bitmap.createBitmap(full, full, Bitmap.Config.ARGB_8888);
        new Painter().draw(new Canvas(b), full, full, a, 5.7f, 1, 0, 0.5f);
        float u = full / 600f;
        int cx = full / 2;
        int cy = Math.round(full - 88 * u);
        int r = Math.round(46.5f * u);
        java.awt.image.BufferedImage out = new java.awt.image.BufferedImage(size, size, 2);
        Graphics2D g = out.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION,
                RenderingHints.VALUE_INTERPOLATION_BICUBIC);
        g.setClip(new java.awt.geom.Ellipse2D.Float(1, 1, size - 2, size - 2));
        g.drawImage(b.image, 0, 0, size, size, cx - r, cy - r, cx + r, cy + r, null);
        g.setColor(Color.WHITE);
        float s = size / 48f;
        for (float[] bar : new float[][] {{-11, 9}, {-4, 20}, {3, 14}, {10, 7}}) {
            g.fill(new java.awt.geom.RoundRectangle2D.Float(size / 2f + (bar[0] - 1.2f) * s,
                    (size - bar[1] * s) / 2, 3.4f * s, bar[1] * s, 3.4f * s, 3.4f * s));
        }
        ImageIO.write(out, "png", file);
        // The logo: the icon with the name next to it, for light and for dark backgrounds.
        String scale = size > 256 ? "@2x" : "";
        int h = size;
        int orb = h * 9 / 10;
        for (boolean dark : new boolean[] {false, true}) {
            android.graphics.Paint p = new android.graphics.Paint(1);
            p.setTypeface(android.graphics.Typeface.create("sans-serif-medium", 0));
            p.setTextSize(h * 0.36f);
            p.setColor(dark ? 0xFFFFFFFF : 0xFF1A1446);
            int w = orb + Math.round(h * 0.18f + Math.max(p.measureText("Voice"), p.measureText("Satellite")));
            Bitmap logo = Bitmap.createBitmap(w, orb, Bitmap.Config.ARGB_8888);
            Graphics2D l = logo.image.createGraphics();
            l.setRenderingHint(RenderingHints.KEY_INTERPOLATION,
                    RenderingHints.VALUE_INTERPOLATION_BICUBIC);
            l.drawImage(out, 0, 0, orb, orb, null);
            Canvas c = new Canvas(logo);
            c.drawText("Personal", orb + h * 0.16f, orb * 0.46f, p);
            c.drawText("Assistant", orb + h * 0.16f, orb * 0.86f, p);
            java.awt.image.BufferedImage plain = new java.awt.image.BufferedImage(w, orb, 2);
            plain.createGraphics().drawImage(logo.image, 0, 0, null);
            ImageIO.write(plain, "png",
                    new File(file.getParentFile(), (dark ? "dark_logo" : "logo") + scale + ".png"));
        }
    }

    private static Tile tile(String name, String domain, String state) throws Exception {
        Constructor<?> c = Tile.class.getDeclaredConstructors()[0];
        c.setAccessible(true);
        return (Tile) c.newInstance(name, domain, state, null);
    }

    private static void timer(Assistant a, String name, int left, int total, boolean ringing)
            throws Exception {
        Constructor<?> c = Assistant.Timer.class.getDeclaredConstructors()[0];
        c.setAccessible(true);
        Assistant.Timer t = (Assistant.Timer) c.newInstance(name);
        t.name = name;
        t.total = total;
        t.ringing = ringing;
        Field f = Assistant.Timer.class.getDeclaredField("left");
        f.setAccessible(true);
        f.set(t, left);
        a.timers.add(t);
    }

    private static void render(String name, String background, Assistant a, int w, int h, float time, float voice)
            throws Exception {
        Bitmap b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        b.image.createGraphics().drawImage(ImageIO.read(new File("backgrounds", background + ".png")),
                0, 0, null);
        new Painter().draw(new Canvas(b), w, h, a, time, 1,
                a.phase == Phase.HIDDEN ? 0 : 1, voice);
        java.awt.image.BufferedImage flat = new java.awt.image.BufferedImage(w, h, 1);
        flat.createGraphics().drawImage(b.image, 0, 0, null);
        ImageIO.write(flat, "png", new File(folder, name + ".png"));
    }
}
