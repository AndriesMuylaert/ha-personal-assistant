package be.sm08p.assistant.wake;

import java.util.ArrayList;
import java.util.List;

/** Listens for several wake words at once. Feed it audio, it tells you which one was said. */
public final class WakeDetector {
    /** One wake word. */
    public static final class Word {
        public final String phrase;
        final TinyModel model;
        final float[] recent;
        final float[] features;
        volatile float cutoff;
        int filled;
        int next;
        int seen;

        public Word(String phrase, byte[] model, float cutoff, int window) {
            this.phrase = phrase;
            this.model = new TinyModel(model);
            this.cutoff = cutoff;
            recent = new float[window];
            features = new float[this.model.stride() * MicroFrontend.CHANNELS];
        }

        public void setCutoff(float cutoff) {
            this.cutoff = cutoff;
        }

        void reset() {
            model.reset();
            filled = 0;
            next = 0;
            seen = 0;
        }

        /** Average of the last results, 0 until there are enough. */
        float add(float[] step) {
            System.arraycopy(step, 0, features, filled, step.length);
            filled += step.length;
            if (filled < features.length) {
                return -1;
            }
            filled = 0;
            recent[next] = model.invoke(features);
            next = (next + 1) % recent.length;
            seen++;
            if (seen < recent.length) {
                return 0;
            }
            float sum = 0;
            for (float p : recent) {
                sum += p;
            }
            return sum / recent.length;
        }
    }

    /** The first steps after a reset are unreliable, because noise reduction has to settle. */
    private static final int WARM_UP = 74;

    private final MicroFrontend frontend = new MicroFrontend();
    private final float[] step = new float[MicroFrontend.CHANNELS];
    private final List<Word> words = new ArrayList<Word>();
    private int warm;
    private float peak;

    public synchronized void setWords(List<Word> newWords) {
        words.clear();
        words.addAll(newWords);
        reset();
    }

    public synchronized void reset() {
        frontend.reset();
        warm = 0;
        for (Word w : words) {
            w.reset();
        }
    }

    /** Highest probability since the last call. Used by the sensitivity test in the settings. */
    public synchronized float takePeak() {
        float p = peak;
        peak = 0;
        return p;
    }

    /** Takes exactly 160 samples (10 ms at 16 kHz). Returns the wake word, or null. */
    public synchronized Word process(short[] samples, int offset) {
        if (!frontend.process(samples, offset, step)) {
            return null;
        }
        warm = Math.min(warm + 1, WARM_UP);
        Word hit = null;
        for (Word w : words) {
            float p = w.add(step);
            if (warm >= WARM_UP) {
                peak = Math.max(peak, p);
                if (p > w.cutoff) {
                    hit = w;
                }
            }
        }
        if (hit != null) {
            for (Word w : words) {
                w.reset();
            }
        }
        return hit;
    }
}
