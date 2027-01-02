package be.sm08p.assistant;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.IntentFilter;
import android.content.Intent;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.os.Handler;
import android.os.PowerManager;
import android.os.SystemClock;
import android.text.InputType;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.TextView;

import org.json.JSONException;
import org.json.JSONObject;

import be.sm08p.assistant.core.Assistant;
import be.sm08p.assistant.core.Assistant.Phase;
import be.sm08p.assistant.core.Rest;
import be.sm08p.assistant.core.Tile;

/** Shows the assistant on top of other apps, and the round button to open it. */
final class Overlay {
    /** WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, which the build SDK does not know. */
    private static final int TYPE_OVERLAY = 2038;

    private final Context context;
    private final WindowManager windows;
    private final Assistant assistant;
    private final Microphone microphone;
    private final Sound sound;
    private final Prefs prefs;
    private Screen screen;
    /** The closed screen of the avatar. Android keeps it ready, so that she is there at once. */
    private Screen parked;
    private View button;
    private WindowManager.LayoutParams buttonPlace;
    private final Handler handler = new Handler();
    /** Null for the Siri look. */
    private Avatar avatar;
    private final Rest rest = new Rest();
    /** The black screen, in front of everything. */
    private View black;
    /** Notices touches anywhere, without taking them. Only while waiting for the screensaver. */
    private View watcher;
    private final Runnable startSaver = new Runnable() {
        @Override
        public void run() {
            PowerManager power = (PowerManager) context.getSystemService(Context.POWER_SERVICE);
            if (!power.isInteractive() || assistant.phase != Phase.HIDDEN || assistant.isRinging()) {
                waitForSaver();
                return;
            }
            rest.expired();
            update();
        }
    };

    Overlay(Context context, Assistant assistant, Microphone microphone, Sound sound, Prefs prefs) {
        this.sound = sound;
        this.context = context;
        this.assistant = assistant;
        this.microphone = microphone;
        this.prefs = prefs;
        windows = (WindowManager) context.getSystemService(Context.WINDOW_SERVICE);
    }

    static boolean allowed(Context context) {
        return android.provider.Settings.canDrawOverlays(context);
    }

    /** What the round button shows: her, or the coloured orb for the Siri look. */
    private int face() {
        return avatar != null ? R.drawable.talk : R.drawable.orb;
    }

    /** Uses the chosen look. */
    void settingsChanged() {
        boolean wanted = prefs.avatar() && Avatar.problem.isEmpty();
        if (wanted && avatar == null) {
            avatar = new Avatar(context, assistant, microphone, sound, prefs, new Avatar.Listener() {
                @Override
                public void tapped(String what, int index) {
                    touched(what, index);
                }

                @Override
                public void broken() {
                    AssistantService.instance.uiChanged(); // Goes on with the Siri look.
                }
            });
            if (avatar.view() == null) {
                avatar = null;
            }
        } else if (!wanted && avatar != null) {
            closeScreen();
            avatar.destroy();
            avatar = null;
        } else if (avatar != null) {
            avatar.look();
        }
        if (button != null) {
            button.setBackgroundResource(face());
        }
        rest.use(prefs.rest(), avatar != null);
        rest.back();
        watch(rest.waits());
    }

    void homeChanged() {
        if (avatar != null) {
            avatar.homeChanged();
        }
    }

    private void closeScreen() {
        rest.close();
        if (parked != null) {
            parked.removeAllViews();
            windows.removeView(parked);
            parked = null;
        }
        if (screen != null) {
            Screen old = screen;
            screen = null;
            old.removeAllViews();
            windows.removeView(old);
        }
    }

    private void watch(boolean on) {
        handler.removeCallbacks(startSaver);
        if (!on || !allowed(context)) {
            if (watcher != null) {
                windows.removeView(watcher);
                watcher = null;
            }
            return;
        }
        if (watcher == null) {
            watcher = new View(context) {
                @Override
                public boolean onTouchEvent(MotionEvent e) {
                    waitForSaver();
                    return false;
                }
            };
            WindowManager.LayoutParams place = new WindowManager.LayoutParams(1, 1, TYPE_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                            | WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH
                            // Android should not switch the screen off before it is time.
                            | WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON,
                    PixelFormat.TRANSLUCENT);
            place.gravity = Gravity.TOP | Gravity.LEFT;
            try {
                windows.addView(watcher, place);
            } catch (WindowManager.BadTokenException e) {
                watcher = null;
            }
        }
        waitForSaver();
    }

    private void waitForSaver() {
        handler.removeCallbacks(startSaver);
        if (watcher != null && !rest.isResting()) {
            handler.postDelayed(startSaver, 60000L * Math.max(1, prefs.ui().optInt("mins", 5)));
        }
    }

    /** A touch on the page of the avatar. */
    private void touched(String what, int index) {
        if (what.equals("settings")) {
            if (assistant.phase != Phase.HIDDEN) {
                assistant.close();
            }
            rest.close();
            MainActivity.coming(); // She makes room before it is there.
            context.startActivity(new Intent(context, MainActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            update();
        } else if (what.equals("home")) {
            if (assistant.phase != Phase.HIDDEN) {
                assistant.close();
            }
            if (HomeApp.open(context)) {
                rest.leave();
                waitForSaver();
            }
            update();
        } else if (what.equals("keep")) {
            JSONObject ui = prefs.ui();
            try {
                ui.put("keep", !ui.optBoolean("keep"));
            } catch (JSONException e) {
                throw new IllegalStateException(e);
            }
            prefs.setUi(ui);
            rest.busy();
            waitForSaver();
            update();
        } else if (what.equals("touched")) {
            assistant.touched();
        } else if (what.equals("stop")) {
            assistant.stopAlarm();
        } else if (what.equals("keyboard")) {
            assistant.setTyping(!assistant.typing);
        } else if (what.equals("talk")) {
            talk();
        } else if (what.equals("tile") && index < assistant.tiles.size()) {
            Tile tile = assistant.tiles.get(index);
            if (tile.domain.equals("camera")) {
                assistant.look(tile, new Assistant.Picture() {
                    @Override
                    public void ready(byte[] jpeg) {
                        if (avatar != null) {
                            avatar.picture(jpeg);
                        }
                    }
                });
            } else {
                assistant.toggle(tile);
            }
        } else if (what.equals("close")) {
            assistant.stopAlarm();
            if (assistant.phase != Phase.HIDDEN) {
                assistant.close();
            }
            rest.close();
            waitForSaver();
            update();
        }
    }

    private void talk() {
        if (assistant.phase == Phase.LISTENING) {
            assistant.finishSentence();
        } else {
            assistant.wake(null);
        }
    }

    /** Call after every change. */
    void update() {
        boolean busy = assistant.phase != Phase.HIDDEN || assistant.isRinging();
        if (busy) { // After a conversation, the waiting starts again.
            rest.busy();
            waitForSaver();
        }
        boolean keep = avatar != null && prefs.ui().optBoolean("keep") && !MainActivity.busy()
                && !rest.isAway();
        boolean open = !rest.isBlack() && (busy || rest.isShown() || keep);
        if (!allowed(context)) {
            return;
        }
        if (rest.waits() && watcher == null) { // The permission came later.
            watch(true);
        }
        showBlack(rest.isBlack());
        if (open && screen == null && parked != null) {
            screen = parked;
            parked = null;
            screen.again();
        }
        if (open && screen == null) {
            screen = new Screen(context);
            try {
                windows.addView(screen, screenPlace(false));
            } catch (WindowManager.BadTokenException e) {
                screen = null;
                return;
            }
        }
        if (screen != null) {
            screen.changed(open);
        }
        if (avatar != null) {
            avatar.show(screen != null && !rest.isBlack(), rest.isShown() || keep);
        }
        showButton(!open && !rest.isBlack() && prefs.button());
    }

    /** Shows her without a conversation, until a touch. Returns false for the Siri look. */
    boolean show() {
        if (avatar == null) {
            return false;
        }
        rest.show();
        waitForSaver();
        update();
        return true;
    }

    /** The power button: whoever presses it wants to see something. */
    private final BroadcastReceiver screenOn = new BroadcastReceiver() {
        @Override
        public void onReceive(Context c, Intent intent) {
            light();
        }
    };

    private void light() {
        if (rest.isBlack()) {
            rest.light();
            waitForSaver();
            update();
        }
    }

    /**
     * Nothing but black, and the light of the screen as low as it goes. The screen may also go off
     * now, which Android does after its own time.
     */
    private void showBlack(boolean show) {
        if (show == (black != null)) {
            return;
        }
        if (watcher != null) {
            WindowManager.LayoutParams place = (WindowManager.LayoutParams) watcher.getLayoutParams();
            if (show) {
                place.flags &= ~WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON;
            } else {
                place.flags |= WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON;
            }
            windows.updateViewLayout(watcher, place);
        }
        if (!show) {
            context.unregisterReceiver(screenOn);
            windows.removeView(black);
            black = null;
            return;
        }
        black = new View(context) {
            @Override
            public boolean onTouchEvent(MotionEvent e) {
                if (e.getActionMasked() == MotionEvent.ACTION_UP) { // Nothing below gets this touch.
                    light();
                }
                return true;
            }

            @Override
            public boolean dispatchKeyEvent(KeyEvent e) {
                if (e.getAction() == KeyEvent.ACTION_UP) {
                    light();
                }
                return true;
            }
        };
        black.setBackgroundColor(Color.BLACK);
        black.setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
        WindowManager.LayoutParams place = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
                TYPE_OVERLAY, WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS, PixelFormat.OPAQUE);
        place.screenBrightness = 0;
        place.buttonBrightness = 0;
        try {
            windows.addView(black, place);
            context.registerReceiver(screenOn, new IntentFilter(Intent.ACTION_SCREEN_ON));
        } catch (WindowManager.BadTokenException e) {
            black = null;
            rest.light();
        }
    }

    private static WindowManager.LayoutParams screenPlace(boolean typing) {
        int flags = WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                | WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED
                | WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON;
        if (!typing) {
            flags |= WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;
        }
        WindowManager.LayoutParams p = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
                TYPE_OVERLAY, flags, PixelFormat.TRANSLUCENT);
        p.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING;
        return p;
    }

    private int dp(float value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }

    private void showButton(boolean show) {
        if (!show) {
            if (button != null) {
                windows.removeView(button);
                button = null;
            }
            return;
        }
        if (button != null) {
            return;
        }
        buttonPlace = new WindowManager.LayoutParams(dp(56), dp(56), TYPE_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
                PixelFormat.TRANSLUCENT);
        buttonPlace.gravity = Gravity.BOTTOM | Gravity.RIGHT;
        buttonPlace.x = prefs.prefs.getInt("button_x", dp(16));
        buttonPlace.y = prefs.prefs.getInt("button_y", dp(16));
        button = new RoundButton(context);
        try {
            windows.addView(button, buttonPlace);
        } catch (WindowManager.BadTokenException e) {
            button = null;
        }
    }

    void remove() {
        showButton(false);
        watch(false);
        closeScreen();
        showBlack(false);
        if (avatar != null) {
            avatar.destroy();
            avatar = null;
        }
    }

    /** The button. Drag it anywhere, tap it to talk. */
    private final class RoundButton extends View {
        private float downX;
        private float downY;
        private int startX;
        private int startY;
        private boolean moved;

        RoundButton(Context context) {
            super(context);
            setBackgroundResource(face());
            setContentDescription("Talk to the assistant");
            setAlpha(0.9f);
        }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    downX = e.getRawX();
                    downY = e.getRawY();
                    startX = buttonPlace.x;
                    startY = buttonPlace.y;
                    moved = false;
                    return true;
                case MotionEvent.ACTION_MOVE:
                    float dx = e.getRawX() - downX;
                    float dy = e.getRawY() - downY;
                    moved |= Math.hypot(dx, dy) > ViewConfiguration.get(context).getScaledTouchSlop();
                    if (moved) {
                        buttonPlace.x = Math.max(0, startX - Math.round(dx));
                        buttonPlace.y = Math.max(0, startY - Math.round(dy));
                        windows.updateViewLayout(this, buttonPlace);
                    }
                    return true;
                case MotionEvent.ACTION_UP:
                    if (moved) {
                        prefs.prefs.edit().putInt("button_x", buttonPlace.x)
                                .putInt("button_y", buttonPlace.y).apply();
                    } else {
                        performClick();
                    }
                    return true;
                default:
                    return true;
            }
        }

        @Override
        public boolean performClick() {
            super.performClick();
            assistant.open();
            return true;
        }
    }

    /** The whole screen while the assistant is open. */
    private final class Screen extends FrameLayout {
        private final Painter painter = new Painter();
        private long born = SystemClock.uptimeMillis();
        private boolean open = true;
        private boolean removed;
        private EditText input;
        private float shown;
        private float dark;
        private float voice;
        private long last = born;
        private String scrolledAnswer = "";
        private float downX;
        private float downY;
        private float downScroll;
        private boolean dragging;
        /** The page with the avatar. Null for the Siri look, which is drawn here. */
        private View page;

        Screen(Context context) {
            super(context);
            setWillNotDraw(false);
            if (avatar != null) {
                page = avatar.view();
                page.setAlpha(0);
                addView(page, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
            }
        }

        /** Opens it once more. */
        void again() {
            born = SystemClock.uptimeMillis();
            last = born;
            shown = 0;
            open = true;
            removed = false;
            page.setAlpha(0);
            setVisibility(VISIBLE);
        }

        void changed(boolean nowOpen) {
            open = nowOpen;
            if (!assistant.answer.startsWith(scrolledAnswer)) {
                painter.scroll = 0;
            }
            scrolledAnswer = assistant.answer;
            if (input != null && !assistant.typing) {
                endTyping();
            } else if (input == null && assistant.typing) {
                startTyping();
            }
            invalidate();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            long now = SystemClock.uptimeMillis();
            float step = Math.min(0.1f, (now - last) / 1000f);
            last = now;
            shown = move(shown, open ? 1 : 0, step / (page == null ? 0.28f : 0.14f));
            dark = move(dark, assistant.phase != Phase.HIDDEN ? 1 : 0, step / 0.28f);
            float loud = assistant.phase == Phase.LISTENING ? microphone.level()
                    : assistant.phase == Phase.SPEAKING
                    ? 0.35f + 0.25f * (float) Math.sin((now - born) / 130.0)
                            * (float) Math.sin((now - born) / 310.0) : 0;
            voice += (loud - voice) * Math.min(1, step * 12);
            float smooth = shown * shown * (3 - 2 * shown);
            if (page != null) {
                page.setAlpha(smooth);
            } else {
                painter.draw(canvas, getWidth(), getHeight(), assistant, (now - born) / 1000f,
                        smooth, dark, voice);
            }
            if (!open && shown <= 0) {
                if (!removed) {
                    removed = true;
                    post(new Runnable() {
                        @Override
                        public void run() {
                            close();
                        }
                    });
                }
                return;
            }
            // About 30 frames per second is smooth enough, and keeps the tablet cool.
            if (page == null || shown < 1 || !open) {
                postInvalidateDelayed(shown < 1 || dragging ? 0 : 33);
            }
        }

        private float move(float from, float to, float by) {
            return from < to ? Math.min(to, from + by) : Math.max(to, from - by);
        }

        private void close() {
            if (screen != this) {
                return;
            }
            if (open) { // Opened again in the meantime.
                removed = false;
                invalidate();
                return;
            }
            screen = null;
            if (page == null) {
                windows.removeView(this);
                return;
            }
            setVisibility(GONE); // Then it also no longer keeps the tablet awake.
            parked = this;
            if (avatar != null) {
                avatar.show(false, false);
            }
        }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            float x = e.getX();
            float y = e.getY();
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    downX = x;
                    downY = y;
                    downScroll = painter.scroll;
                    dragging = false;
                    assistant.touched();
                    break;
                case MotionEvent.ACTION_MOVE:
                    if (Math.hypot(x - downX, y - downY)
                            > ViewConfiguration.get(context).getScaledTouchSlop()) {
                        dragging = true;
                    }
                    if (dragging) {
                        painter.scroll = Math.max(0, Math.min(painter.maxScroll,
                                downScroll + downY - y));
                        invalidate();
                    }
                    break;
                case MotionEvent.ACTION_UP:
                    if (!dragging) {
                        tap(painter.at(x, y));
                    }
                    dragging = false;
                    assistant.touched();
                    break;
                default:
                    dragging = false;
                    break;
            }
            return true;
        }

        private void tap(Painter.Target target) {
            if (target == null) {
                if (assistant.isRinging()) {
                    assistant.stopAlarm();
                }
                if (assistant.phase != Phase.HIDDEN) {
                    assistant.close();
                }
                return;
            }
            switch (target.kind) {
                case ORB:
                    talk();
                    break;
                case KEYBOARD:
                    assistant.setTyping(!assistant.typing);
                    break;
                case TILE:
                    assistant.toggle((Tile) target.item);
                    break;
                case STOP:
                    assistant.stopAlarm();
                    break;
                default:
                    break;
            }
        }

        private InputMethodManager keyboard() {
            return (InputMethodManager) context.getSystemService(Context.INPUT_METHOD_SERVICE);
        }

        private void startTyping() {
            windows.updateViewLayout(this, screenPlace(true));
            input = new EditText(context) {
                @Override
                public boolean onKeyPreIme(int key, KeyEvent e) {
                    if (key == KeyEvent.KEYCODE_BACK && e.getAction() == KeyEvent.ACTION_UP) {
                        assistant.close();
                        return true;
                    }
                    return super.onKeyPreIme(key, e);
                }
            };
            input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
            // Without this, the keyboard covers the screen with its own field in landscape.
            input.setImeOptions(EditorInfo.IME_ACTION_SEND | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
            input.setHint("Ask your home…");
            input.setHintTextColor(0x99FFFFFF);
            input.setTextColor(0xFFFFFFFF);
            input.setTextSize(20);
            input.setBackgroundResource(R.drawable.field);
            input.setPadding(dp(22), dp(14), dp(22), dp(14));
            input.setOnEditorActionListener(new TextView.OnEditorActionListener() {
                @Override
                public boolean onEditorAction(TextView v, int action, KeyEvent e) {
                    String text = v.getText().toString().trim();
                    if (!text.isEmpty() && (e == null || e.getAction() == KeyEvent.ACTION_DOWN)) {
                        assistant.ask(text);
                    }
                    return true;
                }
            });
            LayoutParams place = new LayoutParams(
                    Math.min(getResources().getDisplayMetrics().widthPixels - dp(40), dp(560)), LayoutParams.WRAP_CONTENT,
                    Gravity.TOP | Gravity.CENTER_HORIZONTAL); // The keyboard is at the bottom.
            place.topMargin = dp(96);
            addView(input, place);
            input.requestFocus();
            input.postDelayed(new Runnable() {
                @Override
                public void run() {
                    if (input != null) {
                        keyboard().showSoftInput(input, 0);
                    }
                }
            }, 200);
        }

        private void endTyping() {
            keyboard().hideSoftInputFromWindow(getWindowToken(), 0);
            removeView(input);
            input = null;
            windows.updateViewLayout(this, screenPlace(false));
        }
    }
}
