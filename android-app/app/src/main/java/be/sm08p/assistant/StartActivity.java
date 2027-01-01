package be.sm08p.assistant;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;

/**
 * An invisible screen of one second.
 *
 * Since Android 11, an app that starts in the background gets silence from the microphone. A
 * service that starts while the app has something on the screen may listen, so this starts it.
 */
public class StartActivity extends Activity {
    private static final String RESTART = "restart";

    /** Starts the service, or starts it again with access to the microphone. */
    static void launch(Context context) {
        if (!Overlay.allowed(context)) {
            AssistantService.start(context); // Android refuses screens from the background then.
            return;
        }
        context.startActivity(new Intent(context, StartActivity.class).putExtra(RESTART, true)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION));
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        final Handler handler = new Handler();
        if (getIntent().getBooleanExtra(RESTART, false)) {
            stopService(new Intent(this, AssistantService.class));
        }
        handler.postDelayed(new Runnable() {
            @Override
            public void run() {
                AssistantService.start(StartActivity.this);
            }
        }, 300);
        handler.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (Intent.ACTION_ASSIST.equals(getIntent().getAction())
                        && AssistantService.instance != null) {
                    AssistantService.instance.assistant().open();
                }
                finish();
                overridePendingTransition(0, 0);
            }
        }, 1000);
    }
}
