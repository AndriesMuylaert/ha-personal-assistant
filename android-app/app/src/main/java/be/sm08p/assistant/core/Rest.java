package be.sm08p.assistant.core;

/**
 * What is on the screen when nobody talks: the dashboard, the avatar, or nothing at all. It knows
 * nothing about windows, so that it can be tested without a tablet.
 */
public final class Rest {
    public static final int NEVER = 0;
    public static final int AVATAR = 1;
    public static final int BLACK = 2;

    private int mode;
    /** She was asked to come with the button in the configuration, and stays until a touch. */
    private boolean shown;
    private boolean saver;
    private boolean black;
    /** The user went to the Home Assistant app, so she does not stay in front of it. */
    private boolean away;

    /** What happens after a while without a touch. The Siri look has nothing to show. */
    public void use(int wanted, boolean avatar) {
        mode = wanted == AVATAR && !avatar ? NEVER : wanted;
        saver &= mode == AVATAR;
        black &= mode == BLACK;
        shown &= avatar;
    }

    public boolean waits() {
        return mode != NEVER;
    }

    public void show() {
        away = false;
        shown = true;
        saver = false;
        black = false;
    }

    /** Nobody touched the screen for a while. */
    public void expired() {
        saver = mode == AVATAR;
        black = mode == BLACK;
        away &= !saver;
    }

    /** A conversation, a message or an alarm. Afterwards the waiting starts again. */
    public void busy() {
        away = false;
        saver = false;
        black = false;
    }

    /** A touch on the black screen, or the power button: back to what was there. */
    public void light() {
        black = false;
    }

    /** A touch on the avatar. */
    public void close() {
        shown = false;
        saver = false;
        black = false;
    }

    /** Makes room for another app, until somebody talks to her or asks for her again. */
    public void leave() {
        close();
        away = true;
    }

    /** The settings changed: she may be in front again. */
    public void back() {
        away = false;
    }

    public boolean isAway() {
        return away;
    }

    public boolean isBlack() {
        return black;
    }

    public boolean isResting() {
        return saver || black;
    }

    /** Whether she is there without a conversation. */
    public boolean isShown() {
        return !black && (saver || shown);
    }
}
