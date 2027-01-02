package be.sm08p.assistant;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.PowerManager;
import android.os.SystemClock;
import android.provider.Settings;
import android.text.InputType;
import android.util.Log;
import android.webkit.JavascriptInterface;
import android.webkit.WebView;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import be.sm08p.assistant.core.Account;
import be.sm08p.assistant.core.Assistant;
import be.sm08p.assistant.core.Home;

/** The configuration, with the avatar in the middle. The page itself is assets/web/config.html. */
public class MainActivity extends Activity {
    private static final String MY = "https://my.home-assistant.io/redirect/";

    /** Until when the avatar leaves room, because this or an Android screen it opened is in front. */
    private static long busyUntil;
    private static final long FOREVER = Long.MAX_VALUE;

    /** True while the user is busy here. The avatar then does not stay in front. */
    static boolean busy() {
        return SystemClock.elapsedRealtime() < busyUntil;
    }

    /** This screen opens in a moment. */
    static void coming() {
        busyUntil = SystemClock.elapsedRealtime() + 5000;
    }

    private boolean opens;

    private final Handler handler = new Handler();
    private Prefs prefs;
    private Account account;
    private WebView web;
    private PowerManager power;
    private float meter;
    private Boolean ledWorks;
    /** An old WebView cannot read the page, and then nothing appears. */
    private final Runnable tooOld = new Runnable() {
        @Override
        public void run() {
            simple();
        }
    };

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        prefs = new Prefs(this);
        account = new Account(prefs);
        power = (PowerManager) getSystemService(POWER_SERVICE);
        AssistantService.start(this);
        testLed();
        try {
            web = Web.open(this, "config.html", new Tablet(), new Runnable() {
                @Override
                public void run() {
                    simple();
                }
            });
            setContentView(web);
            handler.postDelayed(tooOld, 20000);
        } catch (RuntimeException e) {
            Log.e(AssistantService.TAG, "No WebView", e);
            simple();
        }
    }

    /** The plain settings, for a tablet that cannot show this page. */
    private void simple() {
        startActivity(new Intent(this, PlainActivity.class));
        finish();
    }

    @Override
    protected void onResume() {
        super.onResume();
        busyUntil = FOREVER;
        opens = false;
        updateOverlay();
        if (web != null) {
            web.onResume();
            // Home Assistant can have changed these, and the login can be new.
            Web.call(web, "settings", settings().toString());
        }
    }

    @Override
    protected void onPause() {
        // Two minutes for a permission or a login. Otherwise she may come back now.
        long room = opens ? 120000 : 0;
        busyUntil = SystemClock.elapsedRealtime() + room;
        updateOverlay();
        if (room > 0 && AssistantService.instance != null) {
            AssistantService.instance.updateLater(room + 500);
        }
        if (web != null) {
            web.onPause();
        }
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        if (web != null) {
            ((FrameLayout) findViewById(android.R.id.content)).removeAllViews();
            web.destroy();
            web = null;
        }
        super.onDestroy();
    }

    private static void updateOverlay() {
        if (AssistantService.instance != null) {
            AssistantService.instance.updateLater(0);
        }
    }

    // ---- What the page shows ----

    private JSONObject settings() {
        JSONArray words = new JSONArray();
        List<String> active = prefs.activeWakeWords();
        for (String[] w : Prefs.WAKE_WORDS) {
            words.put(Avatar.json("id", w[0], "n", w[1], "on", active.contains(w[0])));
        }
        String version = "";
        try {
            version = getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (PackageManager.NameNotFoundException ignored) {
            // This app always exists.
        }
        return Avatar.json("name", prefs.name(), "version", version, "words", words,
                "sens", prefs.sensitivity(), "vol", prefs.volume(), "chime", prefs.chime(),
                "mute", prefs.muted(), "button", prefs.button(), "led", !prefs.ledKey().isEmpty(),
                "ui", prefs.ui(), "status", status());
    }

    private JSONObject status() {
        AssistantService service = AssistantService.instance;
        Assistant a = service == null ? null : service.assistant();
        String url = account.url();
        return Avatar.json(
                "mic", checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                        == PackageManager.PERMISSION_GRANTED,
                "top", Overlay.allowed(this),
                "bg", power.isIgnoringBatteryOptimizations(getPackageName()),
                "login", account.loggedIn(), "url", url == null ? "" : url,
                "connected", a != null && a.isConnected(), "satellite", a != null && a.isSatellite(),
                "loggedOut", a != null && a.loggedOut,
                "led", ledWorks == null ? JSONObject.NULL : ledWorks,
                "avatar", Avatar.problem, "fps", Avatar.speed, "battery", Avatar.battery(this));
    }

    /** What the page can call. This runs on a thread of the WebView. */
    private final class Tablet {
        @JavascriptInterface
        public void ready() {
            handler.removeCallbacks(tooOld);
        }

        @JavascriptInterface
        public int quality() {
            return prefs.prefs.getInt("quality", 1);
        }

        @JavascriptInterface
        public String get() {
            return settings().toString();
        }

        @JavascriptInterface
        public String status() {
            return MainActivity.this.status().toString();
        }

        /** How well the last sound fits a wake word, and whether there is any sound. */
        @JavascriptInterface
        public String meter() {
            AssistantService service = AssistantService.instance;
            if (service == null) {
                return "[0,true]";
            }
            meter = Math.max(service.microphone().takePeak(), meter - 0.05f);
            return "[" + Math.round(100 * meter) + "," + service.microphone().isWorking() + "]";
        }

        @JavascriptInterface
        public void set(final String key, final String json) {
            handler.post(new Runnable() {
                @Override
                public void run() {
                    try {
                        change(key, new JSONArray("[" + json + "]"));
                    } catch (JSONException e) {
                        Log.e(AssistantService.TAG, "Setting " + key, e);
                    }
                }
            });
        }

        @JavascriptInterface
        public void act(final String what, final String detail) {
            handler.post(new Runnable() {
                @Override
                public void run() {
                    if (!isFinishing()) {
                        act0(what, detail);
                    }
                }
            });
        }
    }

    private void change(String key, JSONArray value) throws JSONException {
        AssistantService service = AssistantService.instance;
        if (key.equals("ui")) {
            prefs.setUi(value.getJSONObject(0));
            if (service != null) {
                service.uiChanged();
            }
            return;
        }
        if (key.equals("words")) {
            List<String> active = new ArrayList<String>();
            for (int i = 0; i < value.getJSONArray(0).length(); i++) {
                active.add(value.getJSONArray(0).getString(i));
            }
            prefs.setActiveWakeWords(active);
        } else if (key.equals("sens")) {
            prefs.setSensitivity(value.getInt(0));
        } else if (key.equals("vol")) {
            prefs.setVolume(value.getInt(0));
        } else if (key.equals("chime")) {
            prefs.setChime(value.getBoolean(0));
        } else if (key.equals("mute")) {
            prefs.setMuted(value.getBoolean(0));
        } else if (key.equals("button")) {
            prefs.setButton(value.getBoolean(0));
        }
        if (service != null) {
            service.settingsChanged();
        }
    }

    // ---- What the page asks for ----

    private void act0(String what, String detail) {
        if (what.equals("browse")) {
            open(new Intent(Intent.ACTION_VIEW, Uri.parse(MY + detail)));
        } else if (what.equals("login")) {
            open(new Intent(this, PlainActivity.class).putExtra(PlainActivity.LOGIN, true));
        } else if (what.equals("logout")) {
            logout();
        } else if (what.equals("allow")) {
            allow(detail);
        } else if (what.equals("lists")) {
            loadLists();
        } else if (what.equals("find")) {
            if (AssistantService.instance != null) {
                prefs.forgetEnergy();
                AssistantService.instance.assistant().home.findAgain(new Home.Choices() {
                    @Override
                    public void ready(JSONObject lists) {
                        tell("lists", lists);
                    }
                });
            }
        } else if (what.equals("name")) {
            askName();
        } else if (what.equals("led")) {
            LedBar.preview(detail, prefs.ledKey());
        } else if (what.equals("ledkey")) {
            askLedKey();
        } else if (what.equals("ledapp")) {
            Intent app = getPackageManager().getLaunchIntentForPackage("be.sm08p.ledbridge");
            if (app == null) {
                toast("The SM08P LED Bridge app is not on this tablet");
            } else {
                open(app);
            }
        } else if (what.equals("front")) {
            if (!Overlay.allowed(this)) {
                toast("First allow showing on top of other apps");
            } else {
                moveTaskToBack(true);
            }
        } else if (what.equals("show")) {
            if (!Overlay.allowed(this)) {
                toast("First allow showing on top of other apps");
            } else if (AssistantService.instance != null) {
                AssistantService.instance.show();
            }
        }
    }

    private void allow(String what) {
        Uri me = Uri.parse("package:" + getPackageName());
        if (what.equals("top")) {
            open(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, me));
        } else if (what.equals("bg")) {
            open(new Intent("android.settings.REQUEST_IGNORE_BATTERY_OPTIMIZATIONS", me));
        } else if (prefs.prefs.getBoolean("asked", false)
                && !shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO)) {
            // Android does not ask again after two refusals.
            open(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, me));
        } else {
            prefs.prefs.edit().putBoolean("asked", true).apply();
            opens = true;
            requestPermissions(new String[] {Manifest.permission.RECORD_AUDIO}, 1);
        }
    }

    /** The sensors, calendars and devices to choose from. */
    private void loadLists() {
        if (AssistantService.instance == null) {
            return;
        }
        final Assistant a = AssistantService.instance.assistant();
        a.home.loadEntities(new Runnable() {
            @Override
            public void run() {
                a.home.choices(new Home.Choices() {
                    @Override
                    public void ready(JSONObject lists) {
                        tell("lists", lists);
                    }
                });
            }
        });
        a.countDevices(new Home.Choices() {
            @Override
            public void ready(JSONObject counts) {
                tell("counts", counts);
            }
        });
    }

    private void tell(String function, JSONObject value) {
        if (web != null) {
            Web.call(web, function, value.toString());
        }
    }

    private void logout() {
        new Thread() {
            @Override
            public void run() {
                account.logout();
                handler.post(new Runnable() {
                    @Override
                    public void run() {
                        if (AssistantService.instance != null) {
                            AssistantService.instance.connect();
                        }
                    }
                });
            }
        }.start();
    }

    private void askName() {
        final EditText input = field(prefs.name(), InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        ask("Name of this tablet", "Home Assistant uses this name for a new tablet.", input,
                new Runnable() {
            @Override
            public void run() {
                String name = input.getText().toString().trim();
                if (name.isEmpty()) {
                    return;
                }
                prefs.setName(name.length() > 100 ? name.substring(0, 100) : name);
                if (AssistantService.instance != null) {
                    AssistantService.instance.connect();
                }
                tell("settings", settings());
            }
        });
    }

    private void askLedKey() {
        // Like a password: never shown, also not the one that is stored.
        final EditText input = field("", InputType.TYPE_TEXT_VARIATION_PASSWORD);
        final boolean had = !prefs.ledKey().isEmpty();
        ask("Light bar", "Enter the access key from the SM08P LED Bridge app."
                + (had ? " Save it empty to switch the light bar off." : ""), input, new Runnable() {
            @Override
            public void run() {
                prefs.setLedKey(input.getText().toString().trim().toUpperCase(Locale.ROOT));
                ledWorks = null;
                if (AssistantService.instance != null) {
                    AssistantService.instance.settingsChanged();
                }
                tell("settings", settings());
                testLed();
            }
        });
    }

    private void testLed() {
        final String key = prefs.ledKey();
        if (key.isEmpty()) {
            return;
        }
        new Thread() {
            @Override
            public void run() {
                final boolean works = LedBar.test(key);
                handler.post(new Runnable() {
                    @Override
                    public void run() {
                        ledWorks = works;
                    }
                });
            }
        }.start();
    }

    private EditText field(String value, int type) {
        EditText input = new EditText(this);
        input.setInputType(InputType.TYPE_CLASS_TEXT | type);
        input.setSingleLine(true);
        input.setText(value);
        input.setSelectAllOnFocus(true);
        return input;
    }

    private void ask(String title, String message, EditText input, final Runnable save) {
        FrameLayout box = new FrameLayout(this);
        int edge = Math.round(20 * getResources().getDisplayMetrics().density);
        box.setPadding(edge, 0, edge, 0);
        box.addView(input);
        new AlertDialog.Builder(this).setTitle(title).setMessage(message).setView(box)
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Save", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        save.run();
                    }
                }).show();
    }

    private void toast(String message) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show();
    }

    private void open(Intent intent) {
        opens = true;
        try {
            startActivity(intent);
        } catch (ActivityNotFoundException e) {
            toast("This tablet does not have that screen");
        }
    }
}
