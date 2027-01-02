package be.sm08p.assistant;

import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.PowerManager;
import android.os.SystemClock;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import be.sm08p.assistant.core.Account;
import be.sm08p.assistant.core.Assistant;
import be.sm08p.assistant.core.Home;
import be.sm08p.assistant.core.Assistant.Phase;
import be.sm08p.assistant.core.Loop;

/** Keeps the assistant running in the background. */
public class AssistantService extends Service {
    static final String TAG = "SM08PAssistant";
    private static final String CHANNEL = "assistant";
    private static final long RESTART_PAUSE_MS = 10 * 60000;

    /** Only used by our own screens, on the main thread. */
    static AssistantService instance;
    private static long lastRestart = -RESTART_PAUSE_MS;

    private final Handler handler = new Handler();
    private Prefs prefs;
    private volatile Assistant assistant;
    private Microphone microphone;
    private Sound sound;
    private Overlay overlay;
    private LedBar led;
    private PowerManager power;
    private PowerManager.WakeLock awake;
    private Phase lastPhase = Phase.HIDDEN;

    static void start(Context context) {
        Intent intent = new Intent(context, AssistantService.class);
        if (Build.VERSION.SDK_INT >= 26) {
            try {
                // Reflection, so the app also builds against an older SDK.
                Context.class.getMethod("startForegroundService", Intent.class).invoke(context, intent);
            } catch (ReflectiveOperationException e) {
                Log.e(TAG, "Cannot start service", e);
            }
        } else {
            context.startService(intent);
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        startForeground(1, buildNotification());
        prefs = new Prefs(this);
        power = (PowerManager) getSystemService(POWER_SERVICE);
        awake = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "sm08p:assistant");
        awake.acquire();
        sound = new Sound(this);
        led = new LedBar();
        microphone = new Microphone(getAssets(), new Microphone.Listener() {
            @Override
            public void onWake(String phrase) {
                Assistant a = assistant;
                if (a != null) {
                    a.wake(phrase);
                }
            }

            @Override
            public void onAudio(short[] samples, int count) {
                Assistant a = assistant;
                if (a != null) {
                    a.audio(samples, count);
                }
            }

            @Override
            public void onBlocked() {
                handler.post(new Runnable() {
                    @Override
                    public void run() {
                        unblock();
                    }
                });
            }
        });
        applySettings();
        connect();
        microphone.start();
        instance = this;
    }

    /** Android gives silence when it thinks that nobody sees the app. Start again, visibly. */
    private void unblock() {
        long now = SystemClock.elapsedRealtime();
        if (now - lastRestart > RESTART_PAUSE_MS) {
            lastRestart = now;
            Log.w(TAG, "The microphone is silent, starting again");
            StartActivity.launch(this);
        }
    }

    /** Starts with the login that is stored now. */
    void connect() {
        if (assistant != null) {
            assistant.stop();
            assistant.close();
            overlay.remove();
        }
        Assistant.Info info = new Assistant.Info();
        info.id = prefs.id();
        info.name = prefs.name();
        info.version = versionName();
        info.wakeWords = Arrays.asList(Prefs.WAKE_WORDS);
        info.active = prefs.activeWakeWords();
        info.muted = prefs.muted();
        info.volume = prefs.volume();
        Account account = new Account(prefs);
        assistant = new Assistant(account, new MainLoop(), new Device(), info);
        overlay = new Overlay(this, assistant, microphone, sound, prefs);
        assistant.home.store = new Home.Store() {
            @Override
            public void energy(JSONObject chosen) {
                prefs.setEnergy(chosen);
            }
        };
        if (account.loggedIn()) {
            assistant.start();
        }
        applyLook();
        refresh();
    }

    /** Uses the settings as they are stored now. */
    void applySettings() {
        sound.setVolume(prefs.volume());
        led.setKey(prefs.ledKey());
        led.setColors(prefs.ui().optJSONObject("ledc"));
        try {
            microphone.setWakeWords(prefs.activeWakeWords(), prefs.sensitivity(), prefs.muted());
        } catch (IOException e) {
            Log.e(TAG, "No wake words", e);
        }
    }

    /** After the user changed something in the app. */
    void settingsChanged() {
        applySettings();
        assistant.settingsChanged(prefs.muted(), prefs.volume(), prefs.activeWakeWords());
        applyLook();
        refresh();
    }

    /** After a change in the look or the background. */
    void uiChanged() {
        led.setColors(prefs.ui().optJSONObject("ledc"));
        applyLook();
        refresh();
    }

    /** Only shows her. The Siri look is nothing without a conversation, so that one listens. */
    void show() {
        if (!overlay.show()) {
            assistant.open();
        }
    }

    /** Looks again whether the avatar may be in front. */
    void updateLater(long ms) {
        handler.postDelayed(new Runnable() {
            @Override
            public void run() {
                overlay.update();
            }
        }, ms);
    }

    private void applyLook() {
        JSONObject ui = prefs.ui();
        boolean avatar = prefs.avatar() && Avatar.problem.isEmpty();
        List<String> domains = new ArrayList<String>();
        JSONArray chosen = ui.optJSONArray("domains");
        for (int i = 0; ui.optBoolean("mcp", true) && chosen != null && i < chosen.length(); i++) {
            domains.add(chosen.optString(i));
        }
        assistant.setDevices(domains, avatar ? 12 : 6, avatar);
        try {
            assistant.home.use(new JSONObject(ui.toString()).put("on", avatar));
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
        overlay.settingsChanged();
    }

    Assistant assistant() {
        return assistant;
    }

    Microphone microphone() {
        return microphone;
    }

    private void refresh() {
        Phase phase = assistant.phase;
        boolean ringing = assistant.isRinging();
        microphone.setNeeded(phase == Phase.LISTENING);
        sound.setFocus(phase != Phase.HIDDEN || ringing);
        led.show(phase, ringing || phase == Phase.SHOWING
                && assistant.problem != Assistant.Problem.NONE);
        if (phase != lastPhase || ringing) {
            if ((phase != Phase.HIDDEN || ringing) && !power.isInteractive()) {
                wakeScreen();
            }
            lastPhase = phase;
        }
        overlay.update();
    }

    @SuppressWarnings("deprecation") // The newer way only works for normal screens, not overlays.
    private void wakeScreen() {
        power.newWakeLock(PowerManager.SCREEN_BRIGHT_WAKE_LOCK
                | PowerManager.ACQUIRE_CAUSES_WAKEUP, "sm08p:screen").acquire(5000);
    }

    private final class MainLoop implements Loop {
        @Override
        public void post(Runnable task) {
            handler.post(task);
        }

        @Override
        public void postDelayed(Runnable task, long ms) {
            handler.postDelayed(task, ms);
        }
    }

    private final class Device implements Assistant.Device {
        @Override
        public void changed() {
            if (assistant != null) {
                refresh();
            }
        }

        @Override
        public void homeChanged() {
            if (overlay != null) {
                overlay.homeChanged();
            }
        }

        @Override
        public void chime(boolean start) {
            if (prefs.chime()) {
                sound.chime(start);
            }
        }

        @Override
        public void play(List<String> urls, Runnable done) {
            sound.play(urls, done);
        }

        @Override
        public void stopPlaying() {
            sound.stop();
        }

        @Override
        public void alarm(boolean on) {
            sound.alarm(on);
        }

        @Override
        public void settings(Boolean muted, int volume, List<String> wakeWords) {
            if (muted != null) {
                prefs.setMuted(muted);
            }
            if (volume >= 0) {
                prefs.setVolume(volume);
            }
            if (wakeWords != null) {
                prefs.setActiveWakeWords(wakeWords);
            }
            applySettings();
        }

        @Override
        public void log(String message) {
            Log.w(TAG, message);
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        instance = null;
        handler.removeCallbacksAndMessages(null);
        microphone.stop();
        assistant.stop();
        overlay.remove();
        sound.release();
        led.show(Phase.HIDDEN, false);
        led.stop();
        awake.release();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private String versionName() {
        try {
            return getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (android.content.pm.PackageManager.NameNotFoundException e) {
            return "?";
        }
    }

    private Notification buildNotification() {
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class),
                Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0);
        Notification.Builder builder = null;
        if (Build.VERSION.SDK_INT >= 26) {
            builder = channelBuilder();
        }
        if (builder == null) {
            builder = new Notification.Builder(this);
            builder.setPriority(Notification.PRIORITY_LOW);
        }
        return builder.setContentTitle(getString(R.string.app_name))
                .setContentText("Listening for the wake words")
                .setSmallIcon(R.drawable.ic_notification)
                .setContentIntent(open)
                .setOngoing(true)
                .build();
    }

    /** Android 8 and later need a notification channel. */
    private Notification.Builder channelBuilder() {
        try {
            Class<?> channelClass = Class.forName("android.app.NotificationChannel");
            Object channel = channelClass
                    .getConstructor(String.class, CharSequence.class, int.class)
                    .newInstance(CHANNEL, "Assistant", 2 /* IMPORTANCE_LOW: no sound */);
            NotificationManager manager = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            NotificationManager.class.getMethod("createNotificationChannel", channelClass)
                    .invoke(manager, channel);
            return Notification.Builder.class.getConstructor(Context.class, String.class)
                    .newInstance(this, CHANNEL);
        } catch (ReflectiveOperationException e) {
            Log.e(TAG, "Cannot create notification channel", e);
            return null;
        }
    }
}
