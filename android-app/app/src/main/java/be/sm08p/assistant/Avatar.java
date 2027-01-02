package be.sm08p.assistant;

import android.content.Context;
import android.content.IntentFilter;
import android.content.Intent;
import android.os.BatteryManager;
import android.os.Handler;
import android.util.Base64;
import android.util.Log;
import android.view.ViewGroup;
import android.webkit.JavascriptInterface;
import android.webkit.WebView;

import org.json.JSONArray;
import org.json.JSONObject;

import be.sm08p.assistant.core.Assistant;
import be.sm08p.assistant.core.Assistant.Phase;
import be.sm08p.assistant.core.Tile;

/** The avatar with the house around her. It is loaded once, so that she appears at once. */
final class Avatar {
    /** What the user touches on the page. */
    interface Listener {
        void tapped(String what, int index);

        /** The avatar cannot be shown on this tablet. */
        void broken();
    }

    /** Why there is no avatar on this tablet, or empty. Until the app starts again. */
    static String problem = "";
    /** Pictures per second, for the settings. */
    static volatile int speed;

    private final Assistant assistant;
    private final Microphone microphone;
    private final Sound sound;
    private final Prefs prefs;
    private final Listener listener;
    private final Handler handler = new Handler();
    private WebView web;
    private boolean ready;
    private boolean visible;
    private boolean homeWaits;
    private String told = "";

    Avatar(Context context, Assistant assistant, Microphone microphone, Sound sound, Prefs prefs,
            Listener listener) {
        this.sound = sound;
        this.assistant = assistant;
        this.microphone = microphone;
        this.prefs = prefs;
        this.listener = listener;
        try {
            web = Web.open(context, "assistant.html", new Tablet(), new Runnable() {
                @Override
                public void run() {
                    fail("out of memory");
                }
            });
        } catch (RuntimeException e) { // For example while Android updates its WebView.
            Log.e(AssistantService.TAG, "No WebView", e);
            problem = "no WebView";
            return;
        }
        handler.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (!ready && web != null) {
                    fail("Android System WebView is too old");
                }
            }
        }, 30000);
    }

    private void fail(String why) {
        Log.w(AssistantService.TAG, "No avatar: " + why);
        problem = why;
        listener.broken();
    }

    WebView view() {
        return web;
    }

    private String homeIcon = "";
    /**
     * Fills the battery in her chest, and looks for the Home Assistant app, every half minute while
     * she is on the screen.
     */
    private final Runnable charge = new Runnable() {
        @Override
        public void run() {
            if (visible && web != null) {
                if (ready) {
                    Web.call(web, "battery", String.valueOf(battery(web.getContext())));
                    String icon = HomeApp.icon(web.getContext());
                    if (!icon.equals(homeIcon)) {
                        homeIcon = icon;
                        Web.call(web, "homeApp", JSONObject.quote(icon));
                    }
                }
                handler.postDelayed(this, ready ? 30000 : 1000);
            }
        }
    };

    /** How full the battery of the tablet is, from 0 to 100, or -1 without a battery. */
    static int battery(Context context) {
        Intent now = context.getApplicationContext().registerReceiver(null,
                new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        if (now == null || !now.getBooleanExtra(BatteryManager.EXTRA_PRESENT, true)) {
            return -1;
        }
        int level = now.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
        int full = now.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
        return level < 0 || full <= 0 ? -1 : Math.min(100, Math.round(level * 100f / full));
    }

    /** Starts or stops drawing. */
    void show(boolean show, boolean saver) {
        if (web == null) {
            return;
        }
        if (show != visible) {
            visible = show;
            if (show) {
                web.onResume();
                homeWaits = false;
                homeChanged(); // A moment later: first her face.
                handler.removeCallbacks(charge);
                handler.post(charge);
            } else {
                web.onPause();
                handler.removeCallbacks(charge);
            }
        }
        if (show) {
            tell(saver);
        }
    }

    /** Settings that only change how the page looks. */
    void look() {
        if (ready) {
            JSONObject ui = prefs.ui();
            Web.call(web, "look", json("rain", ui.optBoolean("rain", true),
                    "busy", ui.optInt("busy", 1), "privacy", ui.optInt("privacy"),
                    "log", ui.optInt("log", 1), "high", ui.optDouble("high", 3),
                    "swap", ui.optBoolean("swap")).toString());
        }
    }

    private void tell(boolean saver) {
        if (!ready) {
            return;
        }
        JSONArray tiles = new JSONArray();
        for (Tile t : assistant.tiles) {
            tiles.put(json("name", t.name, "state", Painter.words(t), "on", t.isOn(), "busy", t.busy,
                    "tap", t.canToggle() || t.domain.equals("camera")));
        }
        JSONArray timers = new JSONArray();
        long now = System.currentTimeMillis();
        for (Assistant.Timer t : assistant.timers) {
            timers.put(json("name", t.name, "ringing", t.ringing,
                    // Whole seconds, so that it does not look changed all the time.
                    "ends", (now / 1000 + t.secondsLeft()) * 1000));
        }
        String problem = assistant.problem == Assistant.Problem.NONE ? ""
                : Painter.explain(assistant.problem);
        String state = json("phase", assistant.phase.toString(), "heard", assistant.heard,
                "answer", Painter.plain(assistant.answer), "problem", problem, "tiles", tiles, "timers", timers,
                "saver", saver,
                "keep", prefs.ui().optBoolean("keep")).toString();
        if (!state.equals(told)) {
            told = state;
            Web.call(web, "state", state);
        }
    }

    /** News from the house. At most twice a second, and only while somebody can see it. */
    void homeChanged() {
        if (homeWaits || !visible) {
            return;
        }
        homeWaits = true;
        handler.postDelayed(new Runnable() {
            @Override
            public void run() {
                homeWaits = false;
                tellHome();
            }
        }, 500);
    }

    private void tellHome() {
        if (ready && visible && web != null) {
            Web.call(web, "home", assistant.home.snapshot().toString());
        }
    }

    void picture(byte[] jpeg) {
        if (ready && web != null) {
            Web.call(web, "camera", jpeg == null ? "null" : JSONObject.quote("data:image/jpeg;base64,"
                    + Base64.encodeToString(jpeg, Base64.NO_WRAP)));
        }
    }

    void destroy() {
        handler.removeCallbacksAndMessages(null);
        if (web != null) {
            if (web.getParent() != null) {
                ((ViewGroup) web.getParent()).removeView(web);
            }
            web.destroy();
            web = null;
        }
        ready = false;
    }

    static JSONObject json(Object... pairs) {
        try {
            JSONObject o = new JSONObject();
            for (int i = 0; i < pairs.length; i += 2) {
                o.put((String) pairs[i], pairs[i + 1]);
            }
            return o;
        } catch (org.json.JSONException e) {
            throw new IllegalArgumentException(e);
        }
    }

    /** What the page can call. This runs on a thread of the WebView. */
    private final class Tablet {
        @JavascriptInterface
        public void ready(final String why) {
            handler.post(new Runnable() {
                @Override
                public void run() {
                    if (web == null) {
                        return;
                    }
                    if (!why.isEmpty()) {
                        fail(why);
                        return;
                    }
                    ready = true;
                    told = "";
                    look();
                    tellHome();
                    tell(assistant.phase == Phase.HIDDEN);
                    if (!visible) {
                        web.onPause();
                    }
                }
            });
        }

        @JavascriptInterface
        public void tap(final String what, final int index) {
            handler.post(new Runnable() {
                @Override
                public void run() {
                    listener.tapped(what, index);
                }
            });
        }

        /** How loud the assistant speaks at this moment. */
        @JavascriptInterface
        public float voice() {
            return sound.voice();
        }

        /** Where the drawing ended last time: 0 is the finest, 3 the fastest. */
        @JavascriptInterface
        public int quality() {
            return prefs.prefs.getInt("quality", 1);
        }

        @JavascriptInterface
        public float level() {
            return microphone.level();
        }

        @JavascriptInterface
        public void speed(float pictures, int quality) {
            speed = Math.round(pictures);
            if (quality != prefs.prefs.getInt("quality", 1)) {
                prefs.prefs.edit().putInt("quality", quality).apply();
            }
        }
    }
}
