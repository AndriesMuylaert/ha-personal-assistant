import be.sm08p.assistant.core.Rest;

/** What is on the screen when nobody talks. Prints "ok", or stops at the first mistake. */
public class TestRest {
    static void check(String what, boolean good) {
        if (!good) {
            throw new AssertionError(what);
        }
    }

    public static void main(String[] args) {
        Rest r = new Rest();
        r.use(Rest.NEVER, true);
        check("nothing by itself", !r.waits() && !r.isShown() && !r.isBlack());
        r.show();
        check("the button shows her", r.isShown());
        r.busy();
        check("she stays after a conversation", r.isShown());

        r.use(Rest.BLACK, true);
        check("she stays when the choice changes", r.isShown() && r.waits());
        r.expired();
        check("black after a while, also when she was there", r.isBlack() && !r.isShown());
        r.busy(); // The wake word.
        check("the wake word ends the black", !r.isBlack() && r.isShown());
        r.expired();
        check("and it comes again", r.isBlack());
        r.light();
        check("a touch brings back what was there", !r.isBlack() && r.isShown());
        r.close();
        check("a touch on her closes her", !r.isShown() && !r.isResting());
        r.expired();
        r.light();
        check("without her: back to the dashboard", !r.isShown() && !r.isBlack());

        r.use(Rest.AVATAR, true);
        r.expired();
        check("the avatar as screensaver", r.isShown() && !r.isBlack());
        r.busy();
        check("the dashboard after a conversation", !r.isShown());
        r.expired();
        r.use(Rest.NEVER, true);
        check("switched off while she is there", !r.isShown());

        r.use(Rest.AVATAR, false);
        check("the Siri look has no avatar to show", !r.waits());
        r.use(Rest.BLACK, false);
        r.expired();
        check("but it can go black", r.isBlack());

        r.use(Rest.AVATAR, true);
        r.show();
        r.leave();
        check("room for the Home Assistant app", r.isAway() && !r.isShown());
        r.expired();
        check("the screensaver brings her back", !r.isAway() && r.isShown());
        r.leave();
        r.busy();
        check("and so does a conversation", !r.isAway());
        r.use(Rest.BLACK, true);
        r.leave();
        r.expired();
        r.light();
        check("after the black screen the app is still there", r.isAway() && !r.isShown());
        System.out.println("ok");
    }
}
