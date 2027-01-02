package be.sm08p.assistant;

import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.util.Base64;
import android.util.Log;
import android.widget.Toast;

import java.io.ByteArrayOutputStream;

/** The official Home Assistant app on this tablet: its icon, and opening it. */
final class HomeApp {
    private static final String NAME = "io.homeassistant.companion.android";
    /** From the Play Store, from F-Droid or GitHub, and the test version. */
    private static final String[] NAMES = {NAME, NAME + ".minimal", NAME + ".debug"};

    private HomeApp() {
    }

    /** The way to start the app, or null when it is not on this tablet. */
    private static Intent find(Context context) {
        for (String name : NAMES) {
            Intent app = context.getPackageManager().getLaunchIntentForPackage(name);
            if (app != null) {
                return app;
            }
        }
        return null;
    }

    /** The icon that the app itself has, as a picture for the page. Empty without the app. */
    static String icon(Context context) {
        Intent app = find(context);
        if (app == null) {
            return "";
        }
        try {
            Drawable icon = context.getPackageManager().getApplicationIcon(app.getPackage() != null
                    ? app.getPackage() : app.getComponent().getPackageName());
            Bitmap picture = Bitmap.createBitmap(128, 128, Bitmap.Config.ARGB_8888);
            icon.setBounds(0, 0, 128, 128);
            icon.draw(new Canvas(picture));
            ByteArrayOutputStream png = new ByteArrayOutputStream();
            picture.compress(Bitmap.CompressFormat.PNG, 100, png);
            picture.recycle();
            return "data:image/png;base64," + Base64.encodeToString(png.toByteArray(), Base64.NO_WRAP);
        } catch (PackageManager.NameNotFoundException e) {
            return ""; // Removed in the meantime.
        }
    }

    /** Brings the app to the front, or its page in the store. Returns false when neither works. */
    static boolean open(Context context) {
        Intent app = find(context);
        if (app == null) {
            app = new Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=" + NAME));
        }
        try {
            // Opens it where the user left it, or starts it.
            context.startActivity(app.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            return true;
        } catch (ActivityNotFoundException e) {
            Log.w(AssistantService.TAG, "No Home Assistant app, and no store");
            Toast.makeText(context, "The Home Assistant app is not on this tablet",
                    Toast.LENGTH_LONG).show();
            return false;
        }
    }
}
