package be.sm08p.assistant;

import android.graphics.Bitmap;
import android.graphics.Canvas;

import java.awt.Color;
import java.awt.GradientPaint;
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
        render("listening", a, 800, 1280, 1.3f, 0.7f);

        a.phase = Phase.LISTENING;
        for (String[] t : new String[][] {{"Kitchen light", "light", "on"}, {"Sofa lamp", "light", "on"},
                {"Ceiling fan", "fan", "on"}, {"Coffee machine", "switch", "off"},
                {"Bedroom blinds", "cover", "closed"}, {"Garden spots on the big terrace", "light", "off"}}) {
            a.tiles.add(tile(t[0], t[1], t[2]));
        }
        render("touch", a, 800, 1280, 4.1f, 0.2f);

        a.tiles.clear();
        a.phase = Phase.THINKING;
        a.heard = "What's the temperature upstairs?";
        render("thinking", a, 800, 1280, 2.2f, 0);

        a.phase = Phase.SPEAKING;
        a.heard = "Turn on the kitchen light";
        a.answer = "Turned on the light";
        a.tiles.add(tile("Kitchen light", "light", "on"));
        render("answer", a, 800, 1280, 5.7f, 0.3f);

        a.tiles.clear();
        a.heard = "Plan a cosy evening for four, with dinner, music and the right lighting";
        a.answer = "Here is a **plan** for tonight:\n\n- 18:30 Dim the living room to 40% and warm white\n"
                + "- 19:00 Start the oven at 180 degrees for the lasagne, it takes about 40 minutes\n"
                + "- 19:15 Play the jazz playlist in the kitchen\n- 20:00 Dinner\n"
                + "- 21:30 Close the blinds and switch on the garden spots\n\n"
                + "Shall I schedule all of this for you, or would you like to change something first?";
        timer(a, "pasta", 754, 1200, false);
        render("long", a, 1280, 800, 3.3f, 0.4f);

        a.timers.clear();
        a.phase = Phase.HIDDEN;
        timer(a, "pasta", 0, 1200, true);
        render("timer", a, 800, 1280, 0.4f, 0);
        a.timers.clear();
        a.phase = Phase.SHOWING;
        a.heard = "";
        a.answer = "";
        a.problem = Assistant.Problem.NOT_CONNECTED;
        render("problem", a, 800, 1280, 1f, 0);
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
            c.drawText("Voice", orb + h * 0.16f, orb * 0.46f, p);
            c.drawText("Satellite", orb + h * 0.16f, orb * 0.86f, p);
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

    private static void render(String name, Assistant a, int w, int h, float time, float voice)
            throws Exception {
        Bitmap b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        dashboard(b.image.createGraphics(), w, h);
        new Painter().draw(new Canvas(b), w, h, a, time, 1,
                a.phase == Phase.HIDDEN ? 0 : 1, voice);
        java.awt.image.BufferedImage flat = new java.awt.image.BufferedImage(w, h, 1);
        flat.createGraphics().drawImage(b.image, 0, 0, null);
        ImageIO.write(flat, "png", new File(folder, name + ".png"));
    }

    /** An example dashboard, to show that the assistant appears on top of it. */
    private static void dashboard(Graphics2D g, int w, int h) {
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setPaint(new GradientPaint(0, 0, new Color(0xE8EDF3), w, h, new Color(0xCBD8E6)));
        g.fillRect(0, 0, w, h);
        text(g, "Your dashboard", 40, 92, 44, 0x1F2733);
        text(g, "21:14", w - 150, 92, 44, 0x1F2733);
        String[][] cards = {{"Living room", "21.4 °C"}, {"Kitchen", "Light on"}, {"Front door", "Locked"},
                {"Garage", "Closed"}, {"Solar panels", "1.8 kW"}, {"Washing machine", "12 min left"},
                {"Bedroom", "19.0 °C"}, {"Garden", "Lights off"}};
        int columns = w > h ? 4 : 2;
        int size = (w - 32 * (columns + 1)) / columns;
        int n = 0;
        for (int y = 140; y < h; y += 180) {
            for (int i = 0; i < columns; i++) {
                String[] card = cards[n++ % cards.length];
                int x = 32 + i * (size + 32);
                g.setColor(new Color(0xFFFFFF));
                g.fillRoundRect(x, y, size, 148, 28, 28);
                g.setColor(new Color(n % 3 == 2 ? 0xF5C26B : 0xC9D3DE));
                g.fillOval(x + 24, y + 46, 56, 56);
                text(g, card[0], x + 98, y + 70, 24, 0x1F2733);
                text(g, card[1], x + 98, y + 100, 20, 0x6B7685);
            }
        }
    }

    private static void text(Graphics2D g, String s, int x, int y, float size, int color) {
        android.graphics.Bitmap b = Bitmap.createBitmap(900, 120, Bitmap.Config.ARGB_8888);
        android.graphics.Paint p = new android.graphics.Paint(1);
        p.setTextSize(size);
        p.setColor(0xFF000000 | color);
        new Canvas(b).drawText(s, 0, 80, p);
        g.drawImage(b.image, x, y - 80, null);
    }
}
