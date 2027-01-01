package be.sm08p.assistant.wake;

/**
 * Turns 16 kHz mono audio into the 40 numbers per 10 ms that microWakeWord models expect.
 *
 * Java port of TensorFlow's fixed-point "microfrontend" (Apache 2.0) with the KISS FFT
 * (BSD 3-clause). The integer maths is copied exactly, because the models were trained on it.
 */
public final class MicroFrontend {
    /** Values per 10 ms step. */
    public static final int CHANNELS = 40;
    /** Samples per 10 ms step. */
    public static final int STEP = 160;

    private static final int WINDOW = 480;
    private static final int FFT = 512;
    private static final int HALF = FFT / 2;
    private static final long U32 = 0xFFFFFFFFL;
    private static final int CORRECTION_BITS = 10 - 1 - 12 / 2;
    private static final int SNR_SHIFT = 21 - CORRECTION_BITS - 12;
    private static final int[] LOG_LUT = {
        0, 224, 442, 654, 861, 1063, 1259, 1450, 1636, 1817, 1992, 2163, 2329, 2490, 2646, 2797,
        2944, 3087, 3224, 3358, 3487, 3611, 3732, 3848, 3960, 4068, 4172, 4272, 4368, 4460, 4549,
        4633, 4714, 4791, 4864, 4934, 5001, 5063, 5123, 5178, 5231, 5280, 5326, 5368, 5408, 5444,
        5477, 5507, 5533, 5557, 5578, 5595, 5610, 5622, 5631, 5637, 5640, 5641, 5638, 5633, 5626,
        5615, 5602, 5586, 5568, 5547, 5524, 5498, 5470, 5439, 5406, 5370, 5332, 5291, 5249, 5203,
        5156, 5106, 5054, 5000, 4944, 4885, 4825, 4762, 4697, 4630, 4561, 4490, 4416, 4341, 4264,
        4184, 4103, 4020, 3935, 3848, 3759, 3668, 3575, 3481, 3384, 3286, 3186, 3084, 2981, 2875,
        2768, 2659, 2549, 2437, 2323, 2207, 2090, 1971, 1851, 1729, 1605, 1480, 1353, 1224, 1094,
        963, 830, 695, 559, 421, 282, 142, 0, 0};

    private final int[] window = new int[WINDOW];
    private final short[] input = new short[WINDOW];
    private int used;

    private final int[] twR = new int[HALF];
    private final int[] twI = new int[HALF];
    private final int[] superR = new int[HALF / 2];
    private final int[] superI = new int[HALF / 2];
    private final int[] reorder = new int[HALF];
    private final short[] time = new short[FFT];
    private final short[] re = new short[HALF];
    private final short[] im = new short[HALF];
    private final long[] energy = new long[HALF + 1];

    private int startIndex;
    private final int[] freqStart = new int[CHANNELS + 1];
    private final int[][] weights = new int[CHANNELS + 1][];
    private final int[][] unweights = new int[CHANNELS + 1][];
    private final long[] work = new long[CHANNELS + 1];
    private final long[] estimate = new long[CHANNELS];
    private final int[] gainLut = new int[125];

    public MicroFrontend() {
        initWindow();
        initFft();
        initFilterbank();
        initGain();
    }

    public void reset() {
        used = 0;
        java.util.Arrays.fill(estimate, 0);
    }

    /**
     * Takes 160 samples. Fills out with 40 values and returns true, or returns false for the first
     * calls, when there is not enough audio yet.
     */
    public boolean process(short[] samples, int offset, float[] out) {
        System.arraycopy(samples, offset, input, used, STEP);
        used += STEP;
        if (used < WINDOW) {
            return false;
        }
        int max = 0;
        for (int i = 0; i < WINDOW; i++) {
            short v = (short) ((input[i] * window[i]) >> 12);
            time[i] = v;
            max = Math.max(max, Math.abs(v));
        }
        System.arraycopy(input, STEP, input, 0, WINDOW - STEP);
        used -= STEP;

        int shift = 15 - msb(max);
        for (int i = 0; i < WINDOW; i++) {
            time[i] = (short) (time[i] << shift);
        }
        // The rest of time stays zero.
        realFft();
        filterbank();
        for (int i = 0; i < CHANNELS; i++) {
            long signal = (sqrt64(work[i + 1]) & U32) >>> shift;
            out[i] = logScale(gain(reduceNoise(signal, i), i)) * 0.0390625f;
        }
        return true;
    }

    private void initWindow() {
        float arg = (float) Math.PI * 2f / WINDOW;
        for (int i = 0; i < WINDOW; i++) {
            float v = 0.5f - (0.5f * (float) Math.cos(arg * (i + 0.5f)));
            window[i] = (int) Math.floor(v * 4096 + 0.5f);
        }
    }

    private void initFft() {
        for (int i = 0; i < HALF; i++) {
            double phase = -2 * Math.PI * i / HALF;
            twR[i] = (int) Math.floor(.5 + 32767 * Math.cos(phase));
            twI[i] = (int) Math.floor(.5 + 32767 * Math.sin(phase));
            int r = 0;
            for (int n = i, k = 0; k < 4; k++, n >>= 2) {
                r = (r << 2) | (n & 3);
            }
            reorder[i] = r;
        }
        for (int i = 0; i < HALF / 2; i++) {
            double phase = -Math.PI * ((double) (i + 1) / HALF + .5);
            superR[i] = (int) Math.floor(.5 + 32767 * Math.cos(phase));
            superI[i] = (int) Math.floor(.5 + 32767 * Math.sin(phase));
        }
    }

    private static int round15(int x) {
        return (short) ((x + (1 << 14)) >> 15);
    }

    /** 512 real values through a 256 point complex radix-4 FFT. Leaves the energy per bin. */
    private void realFft() {
        for (int i = 0; i < HALF; i++) {
            re[i] = time[2 * reorder[i]];
            im[i] = time[2 * reorder[i] + 1];
        }
        for (int m = 1, stride = 64; m < HALF; m *= 4, stride /= 4) {
            for (int base = 0; base < HALF; base += 4 * m) {
                for (int k = 0; k < m; k++) {
                    int a = base + k;
                    int b = a + m;
                    int c = b + m;
                    int d = c + m;
                    int ar = round15(re[a] * 8191), ai = round15(im[a] * 8191);
                    int br = round15(re[b] * 8191), bi = round15(im[b] * 8191);
                    int cr = round15(re[c] * 8191), ci = round15(im[c] * 8191);
                    int dr = round15(re[d] * 8191), di = round15(im[d] * 8191);
                    int w1 = k * stride, w2 = 2 * w1, w3 = 3 * w1;
                    int s0r = round15(br * twR[w1] - bi * twI[w1]);
                    int s0i = round15(br * twI[w1] + bi * twR[w1]);
                    int s1r = round15(cr * twR[w2] - ci * twI[w2]);
                    int s1i = round15(cr * twI[w2] + ci * twR[w2]);
                    int s2r = round15(dr * twR[w3] - di * twI[w3]);
                    int s2i = round15(dr * twI[w3] + di * twR[w3]);
                    int s5r = (short) (ar - s1r), s5i = (short) (ai - s1i);
                    ar = (short) (ar + s1r);
                    ai = (short) (ai + s1i);
                    int s3r = (short) (s0r + s2r), s3i = (short) (s0i + s2i);
                    int s4r = (short) (s0r - s2r), s4i = (short) (s0i - s2i);
                    re[c] = (short) (ar - s3r);
                    im[c] = (short) (ai - s3i);
                    re[a] = (short) (ar + s3r);
                    im[a] = (short) (ai + s3i);
                    re[b] = (short) (s5r + s4i);
                    im[b] = (short) (s5i - s4r);
                    re[d] = (short) (s5r - s4i);
                    im[d] = (short) (s5i + s4r);
                }
            }
        }
        for (int k = 1; k <= HALF / 2; k++) {
            int pr = round15(re[k] * 16383), pi = round15(im[k] * 16383);
            int nr = round15(re[HALF - k] * 16383), ni = round15((short) -im[HALF - k] * 16383);
            int f1r = (short) (pr + nr), f1i = (short) (pi + ni);
            int f2r = (short) (pr - nr), f2i = (short) (pi - ni);
            int tr = round15(f2r * superR[k - 1] - f2i * superI[k - 1]);
            int ti = round15(f2r * superI[k - 1] + f2i * superR[k - 1]);
            setEnergy(k, (f1r + tr) >> 1, (f1i + ti) >> 1);
            setEnergy(HALF - k, (f1r - tr) >> 1, (ti - f1i) >> 1);
        }
    }

    private void setEnergy(int bin, int r, int i) {
        r = (short) r;
        i = (short) i;
        energy[bin] = r * r + i * i; // Sign extended, like the original.
    }

    private static float mel(float freq) {
        return 1127f * (float) Math.log1p(freq / 700f);
    }

    private void initFilterbank() {
        int n = CHANNELS + 1;
        float low = mel(125f);
        float spacing = (mel(7500f) - low) / n;
        float[] center = new float[n];
        for (int i = 0; i < n; i++) {
            center[i] = low + spacing * (i + 1);
        }
        float hzPerBin = 0.5f * 16000 / ((float) (HALF + 1) - 1);
        startIndex = (int) (1.5f + 125f / hzPerBin);
        int freq = startIndex;
        for (int c = 0; c < n; c++) {
            int end = freq;
            while (mel(end * hzPerBin) <= center[c]) {
                end++;
            }
            freqStart[c] = freq;
            weights[c] = new int[end - freq];
            unweights[c] = new int[end - freq];
            float previous = c == 0 ? low : center[c - 1];
            for (int j = 0; j < end - freq; j++) {
                float w = (center[c] - mel((freq + j) * hzPerBin)) / (center[c] - previous);
                weights[c][j] = (int) Math.floor(w * 4096 + 0.5f);
                unweights[c][j] = (int) Math.floor((1f - w) * 4096 + 0.5f);
            }
            freq = end;
        }
    }

    private void filterbank() {
        long weighted = 0;
        long unweighted = 0;
        for (int c = 0; c <= CHANNELS; c++) {
            int[] w = weights[c];
            int[] u = unweights[c];
            int start = freqStart[c];
            for (int j = 0; j < w.length; j++) {
                long e = energy[start + j];
                weighted += w[j] * e;
                unweighted += u[j] * e;
            }
            work[c] = weighted;
            weighted = unweighted;
            unweighted = 0;
        }
    }

    private static int msb(int n) {
        return 32 - Integer.numberOfLeadingZeros(n);
    }

    private static long sqrt64(long num) {
        if (num == 0) {
            return 0;
        }
        boolean small = (num >>> 32) == 0;
        int top = (63 - Long.numberOfLeadingZeros(num)) & ~1;
        long bit = 1L << top;
        long res = 0;
        for (int i = top / 2 + 1; i > 0; i--) {
            if (num >= res + bit) {
                num -= res + bit;
                res = (res >> 1) + bit;
            } else {
                res >>= 1;
            }
            bit >>>= 2;
        }
        if (num > res && res != (small ? 0xFFFFL : U32)) {
            res++;
        }
        return res;
    }

    private long reduceNoise(long signal, int channel) {
        // 0.025 and 0.06 of 16384 for the even and odd channels, and 0.05 for the minimum.
        int smoothing = (channel & 1) == 0 ? 409 : 983;
        long scaled = (signal << 10) & U32;
        long est = ((scaled * smoothing + estimate[channel] * (16384 - smoothing)) >>> 14) & U32;
        estimate[channel] = est;
        long floor = (signal * 819) >>> 14;
        long subtracted = (scaled - Math.min(est, scaled)) >>> 10;
        return Math.max(subtracted, floor);
    }

    private static int gainAt(long x) {
        float value = (float) x / (1 << (10 - CORRECTION_BITS));
        float gain = (1 << 21) * (float) Math.pow(value + 80f, -0.95f);
        return gain > 32767 ? 32767 : (int) (gain + 0.5f);
    }

    private void initGain() {
        gainLut[0] = gainAt(0);
        gainLut[1] = gainAt(1);
        for (int i = 2; i <= 32; i++) {
            long x0 = 1L << (i - 1);
            int y0 = gainAt(x0);
            int d1 = gainAt(x0 + (x0 >> 1)) - y0;
            int d2 = gainAt(i == 32 ? x0 + (x0 - 1) : 2 * x0) - y0;
            int a1 = 4 * d1 - d2;
            gainLut[4 * i - 6] = y0;
            gainLut[4 * i - 5] = (short) a1;
            gainLut[4 * i - 4] = (short) (d2 - a1);
        }
    }

    private long gain(long signal, int channel) {
        int x = (int) estimate[channel];
        int g;
        if (x >= 0 && x <= 2) {
            g = gainLut[x];
        } else {
            int interval = msb(x);
            int at = 4 * interval - 6;
            int frac = (interval < 11 ? x << (11 - interval) : x >>> (interval - 11)) & 0x3FF;
            int r = (gainLut[at + 2] * frac) >> 5;
            r += gainLut[at + 1] << 5;
            r *= frac;
            r = (r + (1 << 14)) >> 15;
            g = (short) (r + gainLut[at]);
        }
        long snr = ((signal * (g & U32)) >>> SNR_SHIFT) & U32;
        if (snr < (2 << 12)) {
            return (snr * snr) >>> 20;
        }
        return (snr >>> 6) - 64;
    }

    private static int logScale(long signal) {
        int x = (int) (signal << CORRECTION_BITS);
        if (x == 0 || x == 1) {
            return 0;
        }
        int log2x = msb(x) - 1;
        int frac = (int) ((x & U32) - (1L << log2x));
        frac = log2x < 16 ? frac << (16 - log2x) : frac >> (log2x - 16);
        int seg = frac >>> 9;
        int c0 = LOG_LUT[seg];
        int fraction = frac + c0 + (((LOG_LUT[seg + 1] - c0) * (frac - 512 * seg)) >> 16);
        long log2 = ((long) log2x << 16) + fraction;
        long loge = (45426L * log2 + 32768) >>> 16;
        long scaled = ((loge << 6) + 32768) >>> 16;
        return (int) Math.min(scaled, 0xFFFF);
    }
}
