package be.sm08p.assistant;

import android.content.Context;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;
import android.media.MediaPlayer;
import android.os.Handler;
import android.util.Log;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/** Speech from Home Assistant, the start and end sounds, and the timer alarm. */
final class Sound {
    private static final int RATE = 22050;
    /** When a file does not start within this time, the conversation goes on without it. */
    private static final int START_LIMIT_MS = 20000;

    private final AudioManager manager;
    private final Handler handler = new Handler();
    private final AudioManager.OnAudioFocusChangeListener focus =
            new AudioManager.OnAudioFocusChangeListener() {
        @Override
        public void onAudioFocusChange(int change) {
            // Short speech: no need to react when another app starts.
        }
    };
    private MediaPlayer player;
    private AudioTrack alarm;
    private AudioTrack chime;
    private boolean focused;
    private float volume = 1;

    Sound(Context context) {
        manager = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
    }

    void setVolume(int percent) {
        volume = percent * percent / 10000f; // Ears hear in steps of decibels.
        if (player != null) {
            player.setVolume(volume, volume);
        }
    }

    /** Makes music quieter while the assistant is open. */
    void setFocus(boolean on) {
        if (on == focused) {
            return;
        }
        focused = on;
        if (on) {
            manager.requestAudioFocus(focus, AudioManager.STREAM_MUSIC,
                    AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK);
        } else {
            manager.abandonAudioFocus(focus);
        }
    }

    /** Plays these one after the other. */
    void play(List<String> urls, final Runnable done) {
        stop();
        if (urls.isEmpty()) {
            handler.post(done);
            return;
        }
        final List<String> rest = new ArrayList<String>(urls.subList(1, urls.size()));
        final MediaPlayer p = new MediaPlayer();
        player = p;
        final Runnable next = new Runnable() {
            private boolean finished;

            @Override
            public void run() {
                if (!finished && player == p) {
                    finished = true;
                    play(rest, done);
                }
            }
        };
        p.setAudioStreamType(AudioManager.STREAM_MUSIC);
        p.setVolume(volume, volume);
        p.setOnPreparedListener(new MediaPlayer.OnPreparedListener() {
            @Override
            public void onPrepared(MediaPlayer mp) {
                handler.removeCallbacks(next);
                mp.start();
            }
        });
        p.setOnCompletionListener(new MediaPlayer.OnCompletionListener() {
            @Override
            public void onCompletion(MediaPlayer mp) {
                next.run();
            }
        });
        p.setOnErrorListener(new MediaPlayer.OnErrorListener() {
            @Override
            public boolean onError(MediaPlayer mp, int what, int extra) {
                Log.w(AssistantService.TAG, "Cannot play this file: " + what + ", " + extra);
                handler.post(next);
                return true;
            }
        });
        try {
            p.setDataSource(urls.get(0));
            p.prepareAsync();
            handler.postDelayed(next, START_LIMIT_MS);
        } catch (IOException | IllegalArgumentException | IllegalStateException e) {
            Log.w(AssistantService.TAG, "Cannot play this file", e);
            handler.post(next);
        }
    }

    void stop() {
        MediaPlayer p = player;
        player = null;
        if (p != null) {
            p.release();
        }
    }

    /** Two soft notes: going up when listening starts, going down when it ends. */
    void chime(boolean start) {
        if (chime != null) {
            chime.release();
        }
        float[][] notes = start ? new float[][] {{587, 0, 0.16f}, {880, 0.075f, 0.2f}}
                : new float[][] {{880, 0, 0.14f}, {587, 0.07f, 0.2f}};
        chime = track(notes, 0.3f, 0.35f);
        if (chime != null) {
            chime.play();
        }
    }

    void alarm(boolean on) {
        if (alarm != null) {
            alarm.release();
            alarm = null;
        }
        if (!on) {
            return;
        }
        float[][] notes = new float[6][];
        for (int i = 0; i < 6; i++) {
            notes[i] = new float[] {i % 3 == 2 ? 1175 : 880, (i / 3) * 0.55f + (i % 3) * 0.14f, 0.3f};
        }
        alarm = track(notes, 1.9f, 0.8f);
        if (alarm != null) {
            alarm.setLoopPoints(0, (int) (1.9f * RATE), -1);
            alarm.play();
        }
    }

    /** Makes a sound from notes: frequency, start and length in seconds. */
    private AudioTrack track(float[][] notes, float seconds, float loud) {
        short[] pcm = new short[(int) (seconds * RATE)];
        for (float[] n : notes) {
            int from = (int) (n[1] * RATE);
            int length = (int) (n[2] * RATE);
            for (int i = 0; i < length && from + i < pcm.length; i++) {
                double t = (double) i / RATE;
                double shape = Math.min(1, t / 0.008) * Math.pow(1 - (double) i / length, 2);
                double wave = Math.sin(2 * Math.PI * n[0] * t)
                        + 0.25 * Math.sin(4 * Math.PI * n[0] * t);
                pcm[from + i] += (short) (wave * shape * loud * 14000);
            }
        }
        AudioTrack t = new AudioTrack(AudioManager.STREAM_MUSIC, RATE, AudioFormat.CHANNEL_OUT_MONO,
                AudioFormat.ENCODING_PCM_16BIT, pcm.length * 2, AudioTrack.MODE_STATIC);
        if (t.write(pcm, 0, pcm.length) < 0) {
            t.release();
            return null;
        }
        t.setVolume(volume);
        return t;
    }

    void release() {
        stop();
        alarm(false);
        if (chime != null) {
            chime.release();
            chime = null;
        }
        setFocus(false);
        handler.removeCallbacksAndMessages(null);
    }
}
