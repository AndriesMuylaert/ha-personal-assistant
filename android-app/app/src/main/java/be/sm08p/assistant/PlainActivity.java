package be.sm08p.assistant;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.os.Bundle;
import android.os.Handler;
import android.os.PowerManager;
import android.provider.Settings;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.InputMethodManager;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.io.IOException;
import java.net.Inet4Address;
import java.util.ArrayList;
import java.util.List;

import be.sm08p.assistant.core.Account;
import be.sm08p.assistant.core.Assistant;

/**
 * The login, and all settings on a plain page for a tablet that cannot show {@link MainActivity}.
 * The login is never on a web page, so that a password only passes through Android's own fields.
 */
public class PlainActivity extends Activity {
    /** Extra to only log in. */
    static final String LOGIN = "login";

    private static final String MY = "https://my.home-assistant.io/redirect/";
    private static final String LINK_HACS = MY + "hacs_repository/?owner=AndriesMuylaert"
            + "&repository=voice-satellite-android&category=integration";
    private static final String LINK_ADD = MY + "config_flow_start/?domain=voice_satellite_android";
    private static final String LINK_MCP = MY + "config_flow_start/?domain=mcp_server";
    private static final String LINK_VOICE = MY + "voice_assistants/";

    private static final int INK = 0xFF1B1B2B;
    private static final int GREY = 0xFF5F6175;
    private static final int ACCENT = 0xFF0B6FC0;
    private static final int GREEN = 0xFF1F7A3D;
    private static final int ORANGE = 0xFF9A4B00;

    private final Handler handler = new Handler();
    private final Runnable refresher = new Runnable() {
        @Override
        public void run() {
            refresh();
            handler.postDelayed(this, 250);
        }
    };

    private Prefs prefs;
    private Account account;
    private boolean showsLogin;
    private TextView status;
    private TextView hint;
    private View addIntegration;
    private View addMcp;
    private ProgressBar meter;
    private TextView meterHint;
    private float meterValue;
    private View allowMicrophone;
    private View allowOverlay;
    private View allowBackground;
    private View permissions;
    private EditText address;
    private LinearLayout found;
    private View loginButton;
    private NsdManager discovery;
    private NsdManager.DiscoveryListener searching;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        prefs = new Prefs(this);
        account = new Account(prefs);
        discovery = (NsdManager) getSystemService(NSD_SERVICE);
        AssistantService.start(this);
        build();
    }

    @Override
    protected void onResume() {
        super.onResume();
        handler.post(refresher);
        if (showsLogin) {
            search();
        }
    }

    @Override
    protected void onPause() {
        handler.removeCallbacks(refresher);
        stopSearching();
        super.onPause();
    }

    // ---- The page ----

    private void build() {
        LinearLayout page = column();
        page.setPadding(dp(20), dp(28), dp(20), dp(28));
        page.setGravity(Gravity.CENTER_HORIZONTAL);

        TextView title = text(30, 0xFFFFFFFF);
        title.setText(R.string.app_name);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        page.addView(title, wide());

        boolean onlyLogin = getIntent().getBooleanExtra(LOGIN, false);
        showsLogin = onlyLogin || !account.loggedIn();
        permissions = permissionCard();
        if (!onlyLogin) {
            page.addView(permissions, card());
        }
        page.addView(showsLogin ? loginCard() : connectionCard(), card());
        View wake = wakeCard();
        if (!onlyLogin) {
            page.addView(wake, card());
            page.addView(soundCard(), card());
            page.addView(moreCard(), card());
        }

        ScrollView scroll = new ScrollView(this);
        scroll.setBackground(new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[] {0xFF03112C, 0xFF07427F, 0xFF0B7FD6}));
        scroll.addView(page);
        setContentView(scroll);
        refresh();
    }

    private View permissionCard() {
        LinearLayout card = box();
        card.addView(heading("Allow these first"));
        allowMicrophone = button("Use the microphone", true, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                askMicrophone();
            }
        });
        allowOverlay = button("Show on top of other apps", true, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                open(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:" + getPackageName())));
            }
        });
        allowBackground = button("Keep running in the background", true, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                open(new Intent("android.settings.REQUEST_IGNORE_BATTERY_OPTIMIZATIONS",
                        Uri.parse("package:" + getPackageName())));
            }
        });
        card.addView(allowMicrophone);
        card.addView(allowOverlay);
        card.addView(allowBackground);
        return card;
    }

    private View loginCard() {
        LinearLayout card = box();
        card.addView(heading("Log in to Home Assistant"));
        address = field("Address, like 192.168.1.10", InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_VARIATION_URI);
        String known = account.url();
        if (known != null) {
            address.setText(known);
        }
        card.addView(address);
        found = column();
        card.addView(found);
        final EditText user = field("Username", InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        card.addView(user);
        final EditText password = field("Password", InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        card.addView(password);
        loginButton = button("Log in", true, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                login(user.getText().toString().trim(), password.getText().toString());
            }
        });
        card.addView(loginButton);
        card.addView(note("The password goes only to Home Assistant, and is not stored here. A "
                + "separate user without administrator rights is enough."));
        card.addView(button("Use an access token instead", false, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                askToken();
            }
        }));
        return card;
    }

    private View connectionCard() {
        LinearLayout card = box();
        status = text(18, 0xFFFFFFFF);
        status.setTypeface(Typeface.DEFAULT_BOLD);
        status.setGravity(Gravity.CENTER);
        status.setPadding(dp(12), dp(12), dp(12), dp(12));
        card.addView(status);
        hint = note("");
        card.addView(hint);
        card.addView(button("Show the assistant", true, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (!Overlay.allowed(PlainActivity.this)) {
                    toast("First allow showing on top of other apps");
                } else if (AssistantService.instance != null) {
                    AssistantService.instance.assistant().open();
                }
            }
        }));
        card.addView(note("This page is only for the settings. The assistant itself appears on top "
                + "of any screen, when you say a wake word or tap the round button."));
        LinearLayout steps = column();
        steps.addView(button("1.  Get the integration from HACS", true, browse(LINK_HACS)));
        steps.addView(button("2.  Add to Home Assistant", true, browse(LINK_ADD)));
        addIntegration = steps;
        card.addView(steps);
        addMcp = button("Show my devices: add the MCP server", true, browse(LINK_MCP));
        card.addView(addMcp);
        card.addView(button("Choose the assistant and its voice", false, browse(LINK_VOICE)));
        card.addView(button("Log out", false, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                logout();
            }
        }));
        return card;
    }

    private View wakeCard() {
        LinearLayout card = box();
        card.addView(heading("Wake words"));
        List<String> active = prefs.activeWakeWords();
        for (final String[] w : Prefs.WAKE_WORDS) {
            card.addView(toggle(w[1], active.contains(w[0]), new CompoundButton.OnCheckedChangeListener() {
                @Override
                public void onCheckedChanged(CompoundButton b, boolean on) {
                    List<String> now = prefs.activeWakeWords();
                    now.remove(w[0]);
                    if (on) {
                        now.add(w[0]);
                    }
                    prefs.setActiveWakeWords(now);
                    settingsChanged();
                }
            }));
        }
        card.addView(toggle("Microphone off", prefs.muted(), new CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(CompoundButton b, boolean on) {
                prefs.setMuted(on);
                settingsChanged();
            }
        }));
        card.addView(label("How easily it wakes up"));
        final TextView value = note("");
        SeekBar bar = new SeekBar(this);
        bar.setMax(2);
        bar.setProgress(prefs.sensitivity());
        showSensitivity(value);
        bar.setOnSeekBarChangeListener(new Changed() {
            @Override
            void changed(int progress, boolean done) {
                prefs.setSensitivity(progress);
                showSensitivity(value);
                if (done) {
                    settingsChanged();
                }
            }
        });
        card.addView(bar);
        card.addView(value);
        card.addView(label("Test: say a wake word"));
        meter = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        meter.setMax(100);
        card.addView(meter);
        meterHint = note("");
        card.addView(meterHint);
        return card;
    }

    private void showSensitivity(TextView value) {
        value.setText(prefs.sensitivity() == 0 ? "Strict: fewest mistakes"
                : prefs.sensitivity() == 1 ? "Normal" : "Eager: hears you better, but makes more mistakes");
    }

    private View soundCard() {
        LinearLayout card = box();
        card.addView(heading("Sound"));
        card.addView(label("Volume of the assistant"));
        SeekBar bar = new SeekBar(this);
        bar.setMax(100);
        bar.setProgress(prefs.volume());
        bar.setOnSeekBarChangeListener(new Changed() {
            @Override
            void changed(int progress, boolean done) {
                prefs.setVolume(progress);
                if (done) {
                    settingsChanged();
                }
            }
        });
        card.addView(bar);
        card.addView(toggle("Sound when it starts and stops listening", prefs.chime(),
                new CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(CompoundButton b, boolean on) {
                prefs.setChime(on);
            }
        }));
        return card;
    }

    private View moreCard() {
        LinearLayout card = box();
        card.addView(heading("More"));
        card.addView(toggle("Round button on top of other apps", prefs.button(),
                new CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(CompoundButton b, boolean on) {
                prefs.setButton(on);
                settingsChanged();
            }
        }));
        card.addView(button("Name of this tablet", false, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                askName();
            }
        }));
        card.addView(button("Light bar (SM08P LED Bridge)", false, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                askLedKey();
            }
        }));
        return card;
    }

    // ---- Keeping it up to date ----

    private void refresh() {
        boolean microphone = checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                == PackageManager.PERMISSION_GRANTED;
        boolean overlay = Overlay.allowed(this);
        boolean background = ((PowerManager) getSystemService(POWER_SERVICE))
                .isIgnoringBatteryOptimizations(getPackageName());
        show(allowMicrophone, !microphone);
        show(allowOverlay, !overlay);
        show(allowBackground, !background);
        show(permissions, !(microphone && overlay && background));

        AssistantService service = AssistantService.instance;
        if (service == null) {
            return;
        }
        showMeter(service.microphone());
        if (showsLogin) {
            return;
        }
        Assistant a = service.assistant();
        boolean missingMcp = a.mcpMissing;
        if (a.loggedOut) {
            showStatus("Please log in again", ORANGE, "Home Assistant no longer accepts this login. "
                    + "Choose Log out, and then log in.");
        } else if (!a.isConnected()) {
            showStatus("Connecting…", ORANGE, "Home Assistant: " + account.url());
        } else if (a.isSatellite()) {
            showStatus("✓  Connected", GREEN, "This tablet is a voice satellite in Home Assistant.");
        } else {
            showStatus("✓  Connected", GREEN, "The assistant works. Add the integration too, for "
                    + "announcements, timers and a different assistant for each wake word.");
        }
        show(addIntegration, a.isConnected() && !a.isSatellite());
        show(addMcp, a.isConnected() && missingMcp);
    }

    private void showMeter(Microphone microphone) {
        float peak = microphone.takePeak();
        meterValue = Math.max(peak, meterValue - 0.06f);
        meter.setProgress(Math.round(100 * meterValue));
        setText(meterHint, prefs.muted() ? "The microphone is off."
                : microphone.isWorking() ? "The bar moves when it recognises something."
                : "No sound from the microphone. Is another app using it?");
    }

    private void showStatus(String title, int color, String details) {
        if (!title.contentEquals(status.getText())) {
            status.setText(title);
            status.setBackground(rounded(color, 14));
        }
        setText(hint, details);
    }

    private static void show(View view, boolean visible) {
        int wanted = visible ? View.VISIBLE : View.GONE;
        if (view.getVisibility() != wanted) {
            view.setVisibility(wanted);
        }
    }

    /** Leaves the view alone when nothing changed, so it is not laid out again all the time. */
    private static void setText(TextView view, String value) {
        if (!value.contentEquals(view.getText())) {
            view.setText(value);
        }
    }

    private void settingsChanged() {
        if (AssistantService.instance != null) {
            AssistantService.instance.settingsChanged();
        }
    }

    private void askMicrophone() {
        boolean asked = prefs.prefs.getBoolean("asked", false);
        if (asked && !shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO)) {
            // Android does not ask again after two refusals.
            open(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:" + getPackageName())));
            return;
        }
        prefs.prefs.edit().putBoolean("asked", true).apply();
        requestPermissions(new String[] {Manifest.permission.RECORD_AUDIO}, 1);
    }

    // ---- Login ----

    /** Finds Home Assistant on the network. */
    private void search() {
        if (searching != null || discovery == null) {
            return;
        }
        searching = new NsdManager.DiscoveryListener() {
            @Override
            public void onServiceFound(NsdServiceInfo info) {
                try {
                    discovery.resolveService(info, new NsdManager.ResolveListener() {
                        @Override
                        public void onResolveFailed(NsdServiceInfo i, int code) {
                        }

                        @Override
                        public void onServiceResolved(final NsdServiceInfo i) {
                            handler.post(new Runnable() {
                                @Override
                                public void run() {
                                    offer(i);
                                }
                            });
                        }
                    });
                } catch (IllegalArgumentException ignored) {
                    // Busy with another one.
                }
            }

            @Override
            public void onServiceLost(NsdServiceInfo info) {
            }

            @Override
            public void onDiscoveryStarted(String type) {
            }

            @Override
            public void onDiscoveryStopped(String type) {
            }

            @Override
            public void onStartDiscoveryFailed(String type, int code) {
                searching = null;
            }

            @Override
            public void onStopDiscoveryFailed(String type, int code) {
            }
        };
        discovery.discoverServices("_home-assistant._tcp", NsdManager.PROTOCOL_DNS_SD, searching);
    }

    private void stopSearching() {
        if (searching != null) {
            try {
                discovery.stopServiceDiscovery(searching);
            } catch (IllegalArgumentException ignored) {
                // It had not started.
            }
            searching = null;
        }
    }

    private void offer(NsdServiceInfo info) {
        if (!showsLogin || !(info.getHost() instanceof Inet4Address)) {
            return;
        }
        final String url = "http://" + info.getHost().getHostAddress() + ":" + info.getPort();
        for (int i = 0; i < found.getChildCount(); i++) {
            if (url.equals(found.getChildAt(i).getTag())) {
                return;
            }
        }
        View use = button("Found: " + info.getServiceName() + " (" + url + ")", false,
                new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                address.setText(url);
            }
        });
        use.setTag(url);
        found.addView(use);
        if (address.getText().length() == 0) {
            address.setText(url);
        }
    }

    private String typedUrl() {
        String url = Account.cleanUrl(address.getText().toString());
        if (url == null) {
            toast("Enter the address of Home Assistant, like 192.168.1.10");
        }
        return url;
    }

    /** One step of the login, away from the main thread. */
    private abstract class LoginTask extends Thread {
        abstract Account.Step work() throws IOException;

        @Override
        public void run() {
            Account.Step result = null;
            String problem = null;
            try {
                result = work();
            } catch (IOException e) {
                problem = e.getMessage();
            }
            final Account.Step step = result;
            final String message = problem;
            handler.post(new Runnable() {
                @Override
                public void run() {
                    if (isFinishing()) {
                        return;
                    }
                    loginButton.setEnabled(true);
                    if (step == null) {
                        tell("Cannot log in", "Home Assistant did not answer as expected. Check "
                                + "the address, and that the tablet is on the same network.\n\n"
                                + message);
                    } else {
                        loginResult(step);
                    }
                }
            });
        }
    }

    private void login(final String user, final String password) {
        final String url = typedUrl();
        if (url == null) {
            return;
        }
        loginButton.setEnabled(false);
        new LoginTask() {
            @Override
            Account.Step work() throws IOException {
                return account.login(url, user, password);
            }
        }.start();
    }

    private void loginResult(Account.Step step) {
        switch (step) {
            case DONE:
                ((InputMethodManager) getSystemService(INPUT_METHOD_SERVICE))
                        .hideSoftInputFromWindow(address.getWindowToken(), 0);
                stopSearching();
                if (AssistantService.instance != null) {
                    AssistantService.instance.connect();
                }
                if (getIntent().getBooleanExtra(LOGIN, false)) {
                    finish();
                    return;
                }
                build();
                break;
            case CODE_NEEDED:
                askCode("Enter the code from your authenticator app.");
                break;
            case WRONG_CODE:
                askCode("That code is wrong. Try the next one.");
                break;
            default:
                tell("Cannot log in", "The username or password is wrong.");
                break;
        }
    }

    private void askCode(String message) {
        final EditText input = plainField("", InputType.TYPE_CLASS_NUMBER);
        ask("Two-factor login", message, input, "Log in", new Runnable() {
            @Override
            public void run() {
                final String code = input.getText().toString().trim();
                new LoginTask() {
                    @Override
                    Account.Step work() throws IOException {
                        return account.code(code);
                    }
                }.start();
            }
        });
    }

    private void askToken() {
        final String url = typedUrl();
        if (url == null) {
            return;
        }
        final EditText input = plainField("", InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        ask("Access token", "In Home Assistant: your profile > Security > Long-lived access tokens.",
                input, "Use", new Runnable() {
            @Override
            public void run() {
                final String token = input.getText().toString().trim();
                new LoginTask() {
                    @Override
                    Account.Step work() throws IOException {
                        if (!account.useToken(url, token)) {
                            throw new IOException("Home Assistant refused this token.");
                        }
                        return Account.Step.DONE;
                    }
                }.start();
            }
        });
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
                        build();
                        search();
                    }
                });
            }
        }.start();
    }

    // ---- Questions ----

    private void askName() {
        final EditText input = plainField(prefs.name(), InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        ask("Name of this tablet", "Home Assistant uses this name for a new tablet.", input, "Save",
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
            }
        });
    }

    private void askLedKey() {
        final EditText input = plainField(prefs.ledKey(), InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        ask("Light bar", "Cyan while listening, magenta while thinking, blue while speaking, red for "
                + "a timer. Enter the access key from the SM08P LED Bridge app, or leave it empty to "
                + "switch this off.", input, "Save", new Runnable() {
            @Override
            public void run() {
                final String key = input.getText().toString().trim().toUpperCase(java.util.Locale.ROOT);
                prefs.setLedKey(key);
                settingsChanged();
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
                                toast(works ? "The light bar is connected"
                                        : "The LED Bridge app did not accept this key");
                            }
                        });
                    }
                }.start();
            }
        });
    }

    private void ask(String title, String message, EditText input, String yes, final Runnable done) {
        LinearLayout box = column();
        box.setPadding(dp(20), 0, dp(20), 0);
        box.addView(input);
        new AlertDialog.Builder(this).setTitle(title).setMessage(message).setView(box)
                .setNegativeButton("Cancel", null)
                .setPositiveButton(yes, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        done.run();
                    }
                }).show();
    }

    private void tell(String title, String message) {
        new AlertDialog.Builder(this).setTitle(title).setMessage(message)
                .setPositiveButton("OK", null).show();
    }

    private void toast(String message) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show();
    }

    private void open(Intent intent) {
        try {
            startActivity(intent);
        } catch (ActivityNotFoundException e) {
            toast("This tablet does not have that screen");
        }
    }

    private View.OnClickListener browse(final String url) {
        return new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                open(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
            }
        };
    }

    // ---- Small building blocks ----

    private abstract static class Changed implements SeekBar.OnSeekBarChangeListener {
        abstract void changed(int progress, boolean done);

        @Override
        public void onProgressChanged(SeekBar bar, int progress, boolean byUser) {
            if (byUser) {
                changed(progress, false);
            }
        }

        @Override
        public void onStartTrackingTouch(SeekBar bar) {
        }

        @Override
        public void onStopTrackingTouch(SeekBar bar) {
            changed(bar.getProgress(), true);
        }
    }

    private LinearLayout column() {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        return c;
    }

    private LinearLayout.LayoutParams wide() {
        return new LinearLayout.LayoutParams(Math.min(dp(600),
                getResources().getDisplayMetrics().widthPixels - dp(40)),
                ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private LinearLayout box() {
        LinearLayout c = column();
        c.setBackground(rounded(0xF7FFFFFF, 24));
        c.setPadding(dp(22), dp(18), dp(22), dp(18));
        return c;
    }

    private LinearLayout.LayoutParams card() {
        LinearLayout.LayoutParams p = wide();
        p.topMargin = dp(16);
        return p;
    }

    private TextView heading(String label) {
        TextView t = text(20, INK);
        t.setText(label);
        t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        t.setPadding(0, 0, 0, dp(8));
        return t;
    }

    private TextView label(String label) {
        TextView t = text(16, INK);
        t.setText(label);
        t.setPadding(0, dp(12), 0, dp(6));
        return t;
    }

    private TextView note(String label) {
        TextView t = text(14, GREY);
        t.setText(label);
        t.setPadding(0, dp(8), 0, dp(4));
        return t;
    }

    private EditText plainField(String value, int type) {
        EditText e = new EditText(this);
        e.setInputType(type);
        e.setText(value);
        e.setSelection(value.length());
        return e;
    }

    private EditText field(String hint, int type) {
        EditText e = plainField("", type);
        e.setHint(hint);
        e.setTextSize(18);
        e.setSingleLine(true);
        e.setInputType(type); // setSingleLine changes the type.
        e.setMinHeight(dp(52));
        return e;
    }

    private Switch toggle(String label, boolean on, CompoundButton.OnCheckedChangeListener changed) {
        Switch s = new Switch(this);
        s.setText(label);
        s.setTextSize(17);
        s.setTextColor(INK);
        s.setMinHeight(dp(52));
        s.setChecked(on);
        s.setOnCheckedChangeListener(changed);
        return s;
    }

    private View button(String label, boolean main, View.OnClickListener click) {
        TextView b = text(16, main ? 0xFFFFFFFF : ACCENT);
        b.setText(label);
        b.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        b.setGravity(Gravity.CENTER);
        b.setMinHeight(dp(50));
        b.setPadding(dp(12), dp(8), dp(12), dp(8));
        if (main) {
            b.setBackground(rounded(ACCENT, 25));
        }
        b.setOnClickListener(click);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        p.topMargin = dp(8);
        b.setLayoutParams(p);
        return b;
    }

    private Drawable rounded(int color, int radius) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(color);
        shape.setCornerRadius(dp(radius));
        return shape;
    }

    private TextView text(int size, int color) {
        TextView view = new TextView(this);
        view.setTextSize(size);
        view.setTextColor(color);
        return view;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
