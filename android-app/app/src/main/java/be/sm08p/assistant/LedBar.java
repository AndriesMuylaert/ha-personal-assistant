package be.sm08p.assistant;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Scanner;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import be.sm08p.assistant.core.Assistant.Phase;

/** Shows what the assistant does on the light bar, through the SM08P LED Bridge app. */
final class LedBar {
    private static final String URL = "http://127.0.0.1:8127/api/state";

    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private String key = "";
    private JSONObject colors = new JSONObject();
    private String shown;
    /** What the light showed before the assistant used it. Only used on the worker. */
    private JSONObject before;

    void setKey(String key) {
        this.key = key;
    }

    /** A colour for each of listening, thinking, speaking and alert. */
    void setColors(JSONObject colors) {
        this.colors = colors == null ? new JSONObject() : colors;
    }

    /** Shows a colour for two seconds, to choose one in the settings. */
    static void preview(final String color, final String key) {
        new Thread() {
            @Override
            public void run() {
                try {
                    JSONObject old = request("GET", "", key);
                    request("POST", "?on=true&color=" + color, key);
                    Thread.sleep(2000);
                    request("POST", "?on=" + old.getBoolean("on") + "&color="
                            + old.getString("color"), key);
                } catch (IOException | JSONException | InterruptedException ignored) {
                    // Only a preview.
                }
            }
        }.start();
    }

    void show(Phase phase, boolean alert) {
        final String color = alert ? colors.optString("alert", "red")
                : phase == Phase.LISTENING ? colors.optString("listening", "cyan")
                : phase == Phase.THINKING ? colors.optString("thinking", "magenta")
                : phase == Phase.SPEAKING ? colors.optString("speaking", "blue") : null;
        if (key.isEmpty() || (color == null ? shown == null : color.equals(shown))) {
            return;
        }
        shown = color;
        final String used = key;
        worker.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    change(color, used);
                } catch (IOException | JSONException ignored) {
                    // The LED Bridge app is not running. The assistant works without it.
                }
            }
        });
    }

    private void change(String color, String used) throws IOException, JSONException {
        if (color != null) {
            if (before == null) {
                before = request("GET", "", used);
            }
            request("POST", "?on=true&color=" + color, used);
        } else if (before != null) {
            JSONObject old = before;
            before = null;
            request("POST", "?on=" + old.getBoolean("on") + "&color=" + old.getString("color"), used);
        }
    }

    private static JSONObject request(String method, String query, String key)
            throws IOException, JSONException {
        HttpURLConnection c = (HttpURLConnection) new URL(URL + query).openConnection();
        try {
            c.setRequestMethod(method);
            c.setConnectTimeout(1000);
            c.setReadTimeout(2000);
            c.setRequestProperty("Authorization", "Bearer " + key);
            InputStream in = c.getInputStream();
            return new JSONObject(new Scanner(in, "UTF-8").useDelimiter("\\A").next());
        } finally {
            c.disconnect();
        }
    }

    /** Returns true when the key works. Not for the main thread. */
    static boolean test(String key) {
        try {
            return request("GET", "", key).has("on");
        } catch (IOException | JSONException | RuntimeException e) {
            return false;
        }
    }

    void stop() {
        worker.shutdown();
    }
}
