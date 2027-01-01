package be.sm08p.assistant;

import android.content.res.AssetManager;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.media.audiofx.AcousticEchoCanceler;
import android.media.audiofx.NoiseSuppressor;
import android.os.Process;
import android.util.Log;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

import be.sm08p.assistant.wake.WakeDetector;

/** Reads the microphone all the time, and looks for the wake words on the tablet itself. */
final class Microphone {
    interface Listener {
        /** Called on the microphone thread. */
        void onWake(String phrase);

        /** Called on the microphone thread for every 20 ms. */
        void onAudio(short[] samples, int count);

        /** The microphone gives nothing. Called on the microphone thread. */
        void onBlocked();
    }

    private static final int RATE = 16000;
    private static final int CHUNK = 320;
    /** Exactly zero for this many chunks (5 seconds) only happens when Android blocks access. */
    private static final int SILENT_CHUNKS = 250;

    private final AssetManager assets;
    private final Listener listener;
    private final WakeDetector detector = new WakeDetector();
    private final Thread thread;
    private volatile boolean stopped;
    private volatile boolean wakeWords;
    private volatile boolean needed;
    private volatile float level;
    private volatile boolean working;

    Microphone(AssetManager assets, Listener listener) {
        this.assets = assets;
        this.listener = listener;
        thread = new Thread("microphone") {
            @Override
            public void run() {
                Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO);
                loop();
            }
        };
    }

    void start() {
        thread.start();
    }

    void stop() {
        stopped = true;
        wakeUp();
    }

    /** Chooses the wake words. Without any, the microphone stays off until it is needed. */
    void setWakeWords(List<String> active, int sensitivity, boolean muted) throws IOException {
        List<WakeDetector.Word> words = new ArrayList<WakeDetector.Word>();
        for (String[] w : Prefs.WAKE_WORDS) {
            if (active.contains(w[0])) {
                words.add(load(w[0], w[1], sensitivity));
            }
        }
        detector.setWords(words);
        wakeWords = !muted && !words.isEmpty();
        wakeUp();
    }

    private WakeDetector.Word load(String id, String phrase, int sensitivity) throws IOException {
        try {
            // The same kind of file as ESPHome uses.
            JSONObject micro = new JSONObject(new String(read("wake/" + id + ".json"), "UTF-8"))
                    .getJSONObject("micro");
            float cutoff = (float) micro.getDouble("probability_cutoff");
            return new WakeDetector.Word(phrase, read("wake/" + id + ".tflite"),
                    cutoffFor(cutoff, sensitivity), micro.getInt("sliding_window_size"));
        } catch (JSONException | IllegalArgumentException e) {
            throw new IOException("Cannot load the wake word " + phrase, e);
        }
    }

    /** Strict halves the distance to 1, eager doubles it a few times. */
    static float cutoffFor(float normal, int sensitivity) {
        float room = 1 - normal;
        return sensitivity == 0 ? 1 - room * 0.5f
                : sensitivity == 1 ? normal : Math.max(0.5f, 1 - room * 4);
    }

    private byte[] read(String name) throws IOException {
        InputStream in = assets.open(name);
        try {
            ByteArrayOutputStream all = new ByteArrayOutputStream();
            byte[] part = new byte[8192];
            int n;
            while ((n = in.read(part)) > 0) {
                all.write(part, 0, n);
            }
            return all.toByteArray();
        } finally {
            in.close();
        }
    }

    /** True while the assistant listens, also when the wake words are off. */
    void setNeeded(boolean on) {
        if (needed != on) {
            needed = on;
            wakeUp();
        }
    }

    private synchronized void wakeUp() {
        notifyAll();
    }

    /** How loud it is now, 0 to 1. */
    float level() {
        return level;
    }

    float takePeak() {
        return detector.takePeak();
    }

    boolean isWorking() {
        return working;
    }

    private synchronized void pause(long ms) {
        if (stopped) {
            return;
        }
        try {
            wait(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private void loop() {
        while (!stopped) {
            if (!wakeWords && !needed) {
                level = 0;
                working = false;
                pause(0);
                continue;
            }
            try {
                record();
            } catch (RuntimeException e) { // No permission, or another app uses the microphone.
                Log.w(AssistantService.TAG, "The microphone stopped", e);
            }
            working = false;
            if (wakeWords || needed) {
                pause(3000);
            }
        }
    }

    private void record() {
        int minimum = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT);
        AudioRecord recorder = new AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, RATE,
                AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
                Math.max(minimum, RATE)); // Half a second of room.
        AcousticEchoCanceler echo = null;
        NoiseSuppressor noise = null;
        try {
            if (recorder.getState() != AudioRecord.STATE_INITIALIZED) {
                throw new IllegalStateException("The microphone is not available");
            }
            if (AcousticEchoCanceler.isAvailable()) {
                echo = AcousticEchoCanceler.create(recorder.getAudioSessionId());
                if (echo != null) {
                    echo.setEnabled(true);
                }
            }
            if (NoiseSuppressor.isAvailable()) {
                noise = NoiseSuppressor.create(recorder.getAudioSessionId());
                if (noise != null) {
                    noise.setEnabled(false); // The wake word models do this themselves.
                }
            }
            recorder.startRecording();
            detector.reset();
            listen(recorder);
        } finally {
            if (echo != null) {
                echo.release();
            }
            if (noise != null) {
                noise.release();
            }
            recorder.release();
        }
    }

    private void listen(AudioRecord recorder) {
        short[] samples = new short[CHUNK];
        int silent = 0;
        float smooth = 0;
        while (!stopped && (wakeWords || needed)) {
            int filled = 0;
            while (filled < CHUNK) {
                int n = recorder.read(samples, filled, CHUNK - filled);
                if (n <= 0) {
                    throw new IllegalStateException("Cannot read the microphone: " + n);
                }
                filled += n;
            }
            double sum = 0;
            boolean zero = true;
            for (short s : samples) {
                sum += s * s;
                zero &= s == 0;
            }
            silent = zero ? silent + 1 : 0;
            working = silent < SILENT_CHUNKS;
            if (silent == SILENT_CHUNKS) {
                listener.onBlocked();
            }
            // From about -50 dB (quiet room) to -14 dB (loud speech).
            double db = 20 * Math.log10(Math.sqrt(sum / CHUNK) / 32768 + 1e-6);
            float now = (float) Math.max(0, Math.min(1, (db + 50) / 36));
            smooth += (now - smooth) * (now > smooth ? 0.5f : 0.15f);
            level = smooth;
            if (wakeWords) {
                for (int i = 0; i < CHUNK; i += 160) {
                    WakeDetector.Word word = detector.process(samples, i);
                    if (word != null) {
                        listener.onWake(word.phrase);
                    }
                }
            }
            listener.onAudio(samples, CHUNK);
        }
        level = 0;
    }
}
