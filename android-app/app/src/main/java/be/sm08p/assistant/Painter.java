package be.sm08p.assistant;

import android.graphics.Bitmap;
import android.graphics.BlurMaskFilter;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.SweepGradient;
import android.graphics.Typeface;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import be.sm08p.assistant.core.Assistant;
import be.sm08p.assistant.core.Assistant.Phase;
import be.sm08p.assistant.core.Assistant.Timer;
import be.sm08p.assistant.core.Tile;

/**
 * Draws the assistant on top of whatever is on the tablet: light that flows along the edges, an
 * orb that follows your voice, and cards with the answer, devices and timers.
 */
final class Painter {
    /** Something that can be tapped. */
    static final class Target {
        final RectF area;
        final Kind kind;
        final Object item;

        Target(RectF area, Kind kind, Object item) {
            this.area = area;
            this.kind = kind;
            this.item = item;
        }
    }

    enum Kind { ORB, KEYBOARD, CARD, TILE, STOP }

    /** Violet, blue, aqua, mint, amber, coral, rose, and violet again to close the circle. */
    private static final int[] FLOW = {0xFF7A5CFF, 0xFF2F8BFF, 0xFF22D3EE, 0xFF5EEAB5, 0xFFFFB44C,
            0xFFFF6B6B, 0xFFF45BD1, 0xFF7A5CFF};
    private static final int WHITE = 0xFFFFFFFF;
    private static final int SOFT = 0xB3FFFFFF;
    private static final int CARD_COLOR = 0xEB17181F;
    private static final int SHRINK = 8;

    final List<Target> targets = new ArrayList<Target>();
    /** How far the answer is scrolled, and how far that can go. */
    float scroll;
    float maxScroll;

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Path path = new Path();
    private final RectF rect = new RectF();
    private final Matrix matrix = new Matrix();
    private final Typeface regular = Typeface.create("sans-serif", Typeface.NORMAL);
    private final Typeface medium = Typeface.create("sans-serif-medium", Typeface.NORMAL);
    private final RadialGradient[] blobs = new RadialGradient[4];

    private int width;
    private int height;
    private float u;
    private Bitmap small;
    private Canvas smallCanvas;
    private SweepGradient sweep;
    private SweepGradient sharpSweep;
    private LinearGradient shade;
    private BlurMaskFilter wide;
    private BlurMaskFilter narrow;

    private void prepare(int w, int h) {
        if (w == width && h == height) {
            return;
        }
        width = w;
        height = h;
        u = Math.min(w, h) / 600f;
        int sw = Math.max(1, w / SHRINK);
        int sh = Math.max(1, h / SHRINK);
        small = Bitmap.createBitmap(sw, sh, Bitmap.Config.ARGB_8888);
        smallCanvas = new Canvas(small);
        sweep = new SweepGradient(sw / 2f, sh / 2f, FLOW, null);
        sharpSweep = new SweepGradient(w / 2f, h / 2f, FLOW, null);
        wide = new BlurMaskFilter(Math.max(1, 26 * u / SHRINK), BlurMaskFilter.Blur.NORMAL);
        narrow = new BlurMaskFilter(Math.max(1, 9 * u / SHRINK), BlurMaskFilter.Blur.NORMAL);
        shade = new LinearGradient(0, h * 0.35f, 0, h, 0x00000000, 0xCC05060C, Shader.TileMode.CLAMP);
        int[] colors = {0xFF2F8BFF, 0xFFF45BD1, 0xFF22D3EE, 0xFFFFB44C};
        for (int i = 0; i < blobs.length; i++) {
            blobs[i] = new RadialGradient(0, 0, 1, colors[i], colors[i] & 0xFFFFFF,
                    Shader.TileMode.CLAMP);
        }
    }

    /**
     * Draws one frame.
     *
     * @param time  seconds, for the movement
     * @param shown 0 is hidden, 1 is fully visible
     * @param dark  0 to 1, how dark the rest of the screen gets
     * @param voice 0 to 1, how loud it is
     */
    void draw(Canvas canvas, int w, int h, Assistant a, float time, float shown,
            float dark, float voice) {
        prepare(w, h);
        targets.clear();
        boolean active = a.phase != Phase.HIDDEN;
        fill(canvas, 0, 0, w, h, 0, alpha(0xFF05060C, 0.34f * dark));
        paint.setShader(shade);
        paint.setAlpha(Math.round(255 * dark));
        canvas.drawRect(0, 0, w, h, paint);
        paint.setShader(null);

        float strength = a.phase == Phase.SHOWING || !active ? 0.45f
                : a.phase == Phase.THINKING ? 0.85f : 0.7f + 0.3f * voice;
        edge(canvas, time, shown * strength, a.phase == Phase.THINKING ? 130 : 45, voice);

        float rise = (1 - shown) * 40 * u;
        float y = timers(canvas, a, 28 * u - rise, shown);
        float bottom = h - 40 * u + rise;
        if (active) {
            bottom = orb(canvas, a, time, shown, voice, bottom);
            bottom = tiles(canvas, a, bottom, shown, y);
            answer(canvas, a, bottom, shown, y, time);
        }
    }

    // ---- Light ----

    private void edge(Canvas canvas, float time, float strength, float speed, float voice) {
        small.eraseColor(0);
        float sw = small.getWidth();
        float sh = small.getHeight();
        float round = 26 * u / SHRINK;
        matrix.setRotate((time * speed) % 360, sw / 2, sh / 2);
        sweep.setLocalMatrix(matrix);
        paint.setShader(sweep);
        paint.setStyle(Paint.Style.STROKE);
        paint.setAlpha(Math.round(235 * strength));
        paint.setMaskFilter(wide);
        paint.setStrokeWidth((34 + 26 * voice + 5 * (float) Math.sin(time * 2.1)) * u / SHRINK);
        rect.set(0, 0, sw, sh);
        smallCanvas.drawRoundRect(rect, round, round, paint);
        paint.setMaskFilter(narrow);
        paint.setStrokeWidth(12 * u / SHRINK);
        smallCanvas.drawRoundRect(rect, round, round, paint);
        paint.setMaskFilter(null);
        paint.setShader(null);
        paint.setStyle(Paint.Style.FILL);
        paint.setAlpha(255);
        rect.set(0, 0, width, height);
        canvas.drawBitmap(small, null, rect, paint);

        matrix.setRotate((time * speed) % 360, width / 2f, height / 2f);
        sharpSweep.setLocalMatrix(matrix);
        paint.setShader(sharpSweep);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(5 * u);
        paint.setAlpha(Math.round(255 * strength));
        canvas.drawRect(0, 0, width, height, paint);
        paint.setStyle(Paint.Style.FILL);
        paint.setShader(null);
        paint.setAlpha(255);
    }

    private float orb(Canvas canvas, Assistant a, float time, float shown, float voice,
            float bottom) {
        boolean idle = a.phase == Phase.SHOWING;
        float r = (idle ? 30 : 42 + 9 * voice) * u * (0.6f + 0.4f * shown);
        float cx = width / 2f;
        float cy = bottom - 48 * u;
        float fast = a.phase == Phase.THINKING ? 3.2f : 1.4f;

        blob(canvas, 0, cx, cy, r * 2f, 0.5f * shown);
        blob(canvas, 1, cx + r * 0.3f, cy + r * 0.2f, r * 1.7f, 0.35f * shown);
        canvas.save();
        path.reset();
        path.addCircle(cx, cy, r, Path.Direction.CW);
        canvas.clipPath(path);
        fill(canvas, cx - r, cy - r, cx + r, cy + r, 0, alpha(0xFF1A1446, shown));
        for (int i = 0; i < blobs.length; i++) {
            double angle = time * fast * (i % 2 == 0 ? 1 : -0.8) + i * 1.7;
            float away = r * (0.42f + 0.16f * (float) Math.sin(time * 1.3 + i));
            blob(canvas, i, cx + (float) Math.cos(angle) * away, cy + (float) Math.sin(angle) * away,
                    r * (0.95f + 0.35f * voice), 0.95f * shown);
        }
        canvas.restore();
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(1.5f * u);
        paint.setColor(alpha(WHITE, 0.55f * shown));
        canvas.drawCircle(cx, cy, r, paint);
        paint.setStyle(Paint.Style.FILL);
        if (idle) {
            microphone(canvas, cx, cy, 11 * u, shown);
        }
        targets.add(new Target(box(cx, cy, 56 * u), Kind.ORB, null));

        float kx = cx + 120 * u;
        paint.setColor(alpha(0xFFFFFFFF, 0.16f * shown));
        canvas.drawCircle(kx, cy, 26 * u, paint);
        keyboard(canvas, kx, cy, shown);
        targets.add(new Target(box(kx, cy, 36 * u), Kind.KEYBOARD, null));
        return cy - 74 * u;
    }

    private void blob(Canvas canvas, int i, float x, float y, float r, float opacity) {
        matrix.setScale(r, r);
        matrix.postTranslate(x, y);
        blobs[i].setLocalMatrix(matrix);
        paint.setShader(blobs[i]);
        paint.setAlpha(Math.round(255 * opacity));
        canvas.drawCircle(x, y, r, paint);
        paint.setShader(null);
        paint.setAlpha(255);
    }

    private void microphone(Canvas canvas, float x, float y, float s, float shown) {
        paint.setColor(alpha(WHITE, shown));
        rect.set(x - s * 0.42f, y - s, x + s * 0.42f, y + s * 0.3f);
        canvas.drawRoundRect(rect, s * 0.42f, s * 0.42f, paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(s * 0.2f);
        rect.set(x - s * 0.75f, y - s * 0.75f, x + s * 0.75f, y + s * 0.68f);
        canvas.drawArc(rect, 15, 150, false, paint);
        canvas.drawLine(x, y + s * 0.68f, x, y + s * 1.05f, paint);
        paint.setStyle(Paint.Style.FILL);
    }

    private void keyboard(Canvas canvas, float x, float y, float shown) {
        paint.setColor(alpha(WHITE, 0.9f * shown));
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(1.8f * u);
        rect.set(x - 13 * u, y - 9 * u, x + 13 * u, y + 9 * u);
        canvas.drawRoundRect(rect, 3 * u, 3 * u, paint);
        paint.setStyle(Paint.Style.FILL);
        for (int row = 0; row < 2; row++) {
            for (int k = 0; k < 4; k++) {
                canvas.drawCircle(x + (k * 5.6f - 8.4f) * u, y + (row * 5 - 4) * u, 1.3f * u, paint);
            }
        }
        rect.set(x - 6 * u, y + 4.4f * u, x + 6 * u, y + 6.2f * u);
        canvas.drawRect(rect, paint);
    }

    // ---- Cards ----

    private float cardWidth() {
        return Math.min(width - 56 * u, 640 * u);
    }

    private void answer(Canvas canvas, Assistant a, float bottom, float shown, float top,
            float time) {
        String heard = a.heard;
        String text = a.problem != Assistant.Problem.NONE ? explain(a.problem) : plain(a.answer);
        if (a.phase == Phase.LISTENING && a.tiles.isEmpty()) {
            centered(canvas, "Listening…", bottom - 8 * u, shown);
            return;
        }
        if (heard.isEmpty() && text.isEmpty()) {
            maxScroll = 0;
            return;
        }
        float left = (width - cardWidth()) / 2;
        float pad = 24 * u;
        float inner = cardWidth() - 2 * pad;
        paint.setTypeface(regular);
        paint.setTextSize(19 * u);
        List<String> question = heard.isEmpty() ? new ArrayList<String>() : wrap(heard, inner);
        float size = text.length() > 220 ? 22 * u : 27 * u;
        paint.setTypeface(medium);
        paint.setTextSize(size);
        List<String> lines = text.isEmpty() ? new ArrayList<String>() : wrap(text, inner);
        float line = size * 1.32f;
        float head = question.size() * 25 * u + (question.isEmpty() || lines.isEmpty() ? 0 : 10 * u);
        boolean dots = lines.isEmpty() && a.phase == Phase.THINKING;
        float body = dots ? 30 * u : lines.size() * line;
        float room = Math.max(line * 2, bottom - top - 24 * u - 2 * pad - head);
        float visible = Math.min(body, room);
        maxScroll = Math.max(0, body - visible);
        scroll = Math.max(0, Math.min(scroll, maxScroll));
        float y = bottom - 2 * pad - head - visible;

        fill(canvas, left, y, left + cardWidth(), bottom, 28 * u, alpha(CARD_COLOR, shown));
        outline(canvas, 0.12f * shown);
        targets.add(new Target(new RectF(left, y, left + cardWidth(), bottom), Kind.CARD, null));
        y += pad;
        paint.setTypeface(regular);
        paint.setTextSize(19 * u);
        paint.setColor(alpha(SOFT, shown));
        for (String s : question) {
            canvas.drawText(s, left + pad, y + 18 * u, paint);
            y += 25 * u;
        }
        if (!question.isEmpty() && !lines.isEmpty()) {
            y += 10 * u;
        }
        if (dots) {
            for (int i = 0; i < 3; i++) {
                float beat = (float) Math.max(0, Math.sin(time * 5 - i * 0.8));
                paint.setColor(alpha(WHITE, (0.35f + 0.65f * beat) * shown));
                canvas.drawCircle(left + pad + (5 + i * 18) * u, y + 18 * u, 5 * u, paint);
            }
            return;
        }
        canvas.save();
        canvas.clipRect(left, y, left + cardWidth(), y + visible + 4 * u);
        paint.setTypeface(medium);
        paint.setTextSize(size);
        paint.setColor(alpha(WHITE, shown));
        for (int i = 0; i < lines.size(); i++) {
            float at = y + i * line + size - scroll;
            if (at > y - line && at < y + visible + line) {
                canvas.drawText(lines.get(i), left + pad, at, paint);
            }
        }
        canvas.restore();
        if (maxScroll > 0) {
            float track = visible * visible / body;
            float at = y + (visible - track) * scroll / maxScroll;
            fill(canvas, left + cardWidth() - 10 * u, at, left + cardWidth() - 6 * u, at + track,
                    2 * u, alpha(WHITE, 0.35f * shown));
        }
    }

    private static String explain(Assistant.Problem p) {
        switch (p) {
            case NOT_LOGGED_IN:
                return "Open the SM08P Assistant app and log in to Home Assistant.";
            case NOT_CONNECTED:
                return "I can't reach Home Assistant right now.";
            case NO_SPEECH_TO_TEXT:
                return "Home Assistant can't understand speech yet. Choose a speech-to-text engine "
                        + "under Settings > Voice assistants.";
            case NO_TEXT_TO_SPEECH:
                return "Home Assistant can't speak yet. Choose a text-to-speech engine under "
                        + "Settings > Voice assistants.";
            case AGENT:
                return "The assistant in Home Assistant gave an error. Its log has the details.";
            default:
                return "Something went wrong. Please try again.";
        }
    }

    /** Assistants like to answer in Markdown. */
    private static String plain(String text) {
        return text.replace("**", "").replace("__", "").replace("`", "")
                .replaceAll("(?m)^#+\\s*", "").replaceAll("(?m)^\\s*[*-]\\s+", "•  ").trim();
    }

    private void centered(Canvas canvas, String text, float y, float shown) {
        paint.setTypeface(medium);
        paint.setTextSize(24 * u);
        paint.setColor(alpha(WHITE, shown));
        canvas.drawText(text, (width - paint.measureText(text)) / 2, y, paint);
    }

    private float tiles(Canvas canvas, Assistant a, float bottom, float shown, float top) {
        int n = a.tiles.size();
        if (n == 0) {
            return bottom;
        }
        int columns = n == 1 ? 1 : n == 2 || n == 4 ? 2 : 3;
        float gap = 12 * u;
        float w = (cardWidth() - gap * (columns - 1)) / columns;
        float h = 92 * u;
        int rows = (n + columns - 1) / columns;
        float y = bottom - rows * h - (rows - 1) * gap;
        for (int i = 0; i < n; i++) {
            Tile t = a.tiles.get(i);
            float x = (width - cardWidth()) / 2 + (i % columns) * (w + gap);
            float ty = y + (i / columns) * (h + gap);
            boolean on = t.isOn();
            float opacity = shown * (t.busy ? 0.6f : 1);
            fill(canvas, x, ty, x + w, ty + h, 22 * u, alpha(on ? 0xF7FFFFFF : CARD_COLOR, opacity));
            if (!on) {
                outline(canvas, 0.12f * shown);
            }
            int tint = on ? color(t.domain) : 0x33FFFFFF;
            paint.setColor(alpha(tint, opacity));
            float ix = x + 36 * u;
            float iy = ty + h / 2;
            canvas.drawCircle(ix, iy, 22 * u, paint);
            icon(canvas, t.domain, ix, iy, 10 * u, alpha(WHITE, opacity));
            float textLeft = ix + 34 * u;
            float room = x + w - 14 * u - textLeft;
            paint.setTypeface(medium);
            paint.setTextSize(18 * u);
            paint.setColor(alpha(on ? 0xFF14151B : WHITE, opacity));
            List<String> name = wrap(t.name, room);
            boolean two = name.size() > 1;
            canvas.drawText(name.get(0), textLeft, iy - (two ? 13 : 4) * u, paint);
            if (two) {
                String rest = t.name.substring(name.get(0).length()).trim();
                canvas.drawText(shorten(rest, room), textLeft, iy + 8 * u, paint);
            }
            paint.setTypeface(regular);
            paint.setTextSize(15 * u);
            paint.setColor(alpha(on ? 0x9914151B : SOFT, opacity));
            canvas.drawText(shorten(state(t), room), textLeft, iy + (two ? 29 : 19) * u, paint);
            targets.add(new Target(new RectF(x, ty, x + w, ty + h), Kind.TILE, t));
        }
        return y - gap - 4 * u;
    }

    private static String state(Tile t) {
        String s = t.state.replace('_', ' ');
        return s.isEmpty() ? s : s.substring(0, 1).toUpperCase(Locale.ROOT) + s.substring(1);
    }

    private static int color(String domain) {
        return domain.equals("light") ? 0xFFF5A623 : domain.equals("fan") ? 0xFF22B8CF
                : domain.equals("cover") ? 0xFF7A5CFF : 0xFF34A96B;
    }

    private void icon(Canvas canvas, String domain, float x, float y, float s, int color) {
        paint.setColor(color);
        if (domain.equals("light")) {
            canvas.drawCircle(x, y - s * 0.25f, s * 0.72f, paint);
            rect.set(x - s * 0.36f, y + s * 0.25f, x + s * 0.36f, y + s * 0.66f);
            canvas.drawRect(rect, paint);
            rect.set(x - s * 0.3f, y + s * 0.78f, x + s * 0.3f, y + s);
            canvas.drawRoundRect(rect, s * 0.1f, s * 0.1f, paint);
        } else if (domain.equals("fan")) {
            for (int i = 0; i < 3; i++) {
                canvas.save();
                canvas.rotate(120 * i, x, y);
                rect.set(x - s * 0.34f, y - s, x + s * 0.34f, y - s * 0.12f);
                canvas.drawOval(rect, paint);
                canvas.restore();
            }
        } else if (domain.equals("cover")) {
            for (int i = 0; i < 4; i++) {
                rect.set(x - s * 0.8f, y + (i * 0.5f - 0.9f) * s, x + s * 0.8f,
                        y + (i * 0.5f - 0.62f) * s);
                canvas.drawRect(rect, paint);
            }
        } else {
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(s * 0.24f);
            rect.set(x - s * 0.75f, y - s * 0.68f, x + s * 0.75f, y + s * 0.82f);
            canvas.drawArc(rect, -58, 296, false, paint);
            canvas.drawLine(x, y - s, x, y - s * 0.05f, paint);
            paint.setStyle(Paint.Style.FILL);
        }
    }

    private float timers(Canvas canvas, Assistant a, float y, float shown) {
        for (Timer t : a.timers) {
            float w = Math.min(cardWidth(), 440 * u);
            float x = (width - w) / 2;
            float h = 84 * u;
            fill(canvas, x, y, x + w, y + h, 26 * u, alpha(CARD_COLOR, shown));
            outline(canvas, 0.12f * shown);
            float cx = x + 44 * u;
            float cy = y + h / 2;
            int left = t.secondsLeft();
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(5 * u);
            paint.setColor(alpha(WHITE, 0.18f * shown));
            canvas.drawCircle(cx, cy, 22 * u, paint);
            paint.setColor(alpha(0xFFFFB44C, shown));
            rect.set(cx - 22 * u, cy - 22 * u, cx + 22 * u, cy + 22 * u);
            canvas.drawArc(rect, -90, t.ringing ? 360 : 360f * left / t.total, false, paint);
            paint.setStyle(Paint.Style.FILL);
            String name = t.name == null || t.name.isEmpty() ? "Timer"
                    : t.name.substring(0, 1).toUpperCase(Locale.ROOT) + t.name.substring(1);
            float room = w - (t.ringing ? 196 : 104) * u;
            paint.setTypeface(regular);
            paint.setTextSize(16 * u);
            paint.setColor(alpha(SOFT, shown));
            canvas.drawText(shorten(name, room), x + 84 * u, cy - 11 * u, paint);
            paint.setTypeface(medium);
            paint.setTextSize(30 * u);
            paint.setColor(alpha(WHITE, shown));
            canvas.drawText(t.ringing ? "Time's up" : clock(left), x + 84 * u, cy + 21 * u, paint);
            RectF all = new RectF(x, y, x + w, y + h);
            if (t.ringing) {
                float sx = x + w - 104 * u;
                fill(canvas, sx, cy - 22 * u, x + w - 18 * u, cy + 22 * u, 22 * u,
                        alpha(0xFFFF9F2E, shown));
                paint.setTextSize(19 * u);
                paint.setColor(alpha(0xFF1A1205, shown));
                canvas.drawText("Stop", sx + (86 * u - paint.measureText("Stop")) / 2, cy + 7 * u, paint);
                targets.add(new Target(all, Kind.STOP, null));
            } else {
                targets.add(new Target(all, Kind.CARD, null));
            }
            y += h + 12 * u;
        }
        return y;
    }

    static String clock(int seconds) {
        int h = seconds / 3600;
        return h > 0 ? String.format(Locale.ROOT, "%d:%02d:%02d", h, seconds / 60 % 60, seconds % 60)
                : String.format(Locale.ROOT, "%d:%02d", seconds / 60, seconds % 60);
    }

    // ---- Small helpers ----

    Target at(float x, float y) {
        for (int i = targets.size() - 1; i >= 0; i--) {
            if (targets.get(i).area.contains(x, y)) {
                return targets.get(i);
            }
        }
        return null;
    }

    private static RectF box(float x, float y, float r) {
        return new RectF(x - r, y - r, x + r, y + r);
    }

    private static int alpha(int color, float factor) {
        int a = Math.round((color >>> 24) * Math.max(0, Math.min(1, factor)));
        return (a << 24) | (color & 0xFFFFFF);
    }

    private void fill(Canvas canvas, float l, float t, float r, float b, float round, int color) {
        paint.setColor(color);
        rect.set(l, t, r, b);
        canvas.drawRoundRect(rect, round, round, paint);
        corner = round;
    }

    private float corner;

    /** A thin light line around the last filled card. */
    private void outline(Canvas canvas, float opacity) {
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(Math.max(1, u));
        paint.setColor(alpha(WHITE, opacity));
        canvas.drawRoundRect(rect, corner, corner, paint);
        paint.setStyle(Paint.Style.FILL);
    }

    private String shorten(String text, float room) {
        if (paint.measureText(text) <= room) {
            return text;
        }
        int n = text.length();
        while (n > 1 && paint.measureText(text.substring(0, n).trim() + "…") > room) {
            n--;
        }
        return text.substring(0, n).trim() + "…";
    }

    /** Breaks text into lines. Uses the text size that is set now. */
    private List<String> wrap(String text, float room) {
        List<String> lines = new ArrayList<String>();
        for (String paragraph : text.split("\n")) {
            String line = "";
            for (String word : paragraph.split(" ")) {
                String longer = line.isEmpty() ? word : line + " " + word;
                if (line.isEmpty() || paint.measureText(longer) <= room) {
                    line = longer;
                } else {
                    lines.add(line);
                    line = word;
                }
                while (paint.measureText(line) > room && line.length() > 1) { // Very long words.
                    int n = line.length() - 1;
                    while (n > 1 && paint.measureText(line.substring(0, n)) > room) {
                        n--;
                    }
                    lines.add(line.substring(0, n));
                    line = line.substring(n);
                }
            }
            lines.add(line);
        }
        return lines;
    }
}
