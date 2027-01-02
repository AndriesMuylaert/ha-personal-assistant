package be.sm08p.assistant.core;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.Charset;

/** Plain requests with JSON answers. Never call this on the main thread. */
final class Http {
    private static final Charset UTF8 = Charset.forName("UTF-8");

    /** The server answered, but not with success. */
    static final class StatusException extends IOException {
        final int status;

        StatusException(int status, String body) {
            super("HTTP " + status + (body.isEmpty() ? "" : ": " + body));
            this.status = status;
        }
    }

    private Http() {
    }

    static JSONObject get(String url, String token) throws IOException {
        return json(send("GET", url, token, null, null));
    }

    static JSONArray getList(String url, String token) throws IOException {
        try {
            return new JSONArray(send("GET", url, token, null, null));
        } catch (JSONException e) {
            throw new IOException("Unexpected answer", e);
        }
    }

    /** A picture, for example from a camera. */
    static byte[] getBytes(String url, String token) throws IOException {
        return sendBytes("GET", url, token, null, null);
    }

    static JSONObject post(String url, String token, JSONObject body) throws IOException {
        return json(send("POST", url, token, "application/json", body.toString()));
    }

    static JSONObject postForm(String url, String form) throws IOException {
        return json(send("POST", url, null, "application/x-www-form-urlencoded", form));
    }

    private static JSONObject json(String text) throws IOException {
        try {
            return text.isEmpty() ? new JSONObject() : new JSONObject(text);
        } catch (JSONException e) {
            throw new IOException("Unexpected answer", e);
        }
    }

    private static String send(String method, String url, String token, String type, String body)
            throws IOException {
        return new String(sendBytes(method, url, token, type, body), UTF8);
    }

    private static byte[] sendBytes(String method, String url, String token, String type,
            String body) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        try {
            c.setRequestMethod(method);
            c.setConnectTimeout(10000);
            c.setReadTimeout(30000);
            c.setInstanceFollowRedirects(false); // Never send a password or token elsewhere.
            c.setRequestProperty("Accept", "application/json, text/event-stream");
            if (token != null) {
                c.setRequestProperty("Authorization", "Bearer " + token);
            }
            if (body != null) {
                c.setDoOutput(true);
                c.setRequestProperty("Content-Type", type);
                c.getOutputStream().write(body.getBytes(UTF8));
            }
            int status = c.getResponseCode();
            InputStream in = status < 400 ? c.getInputStream() : c.getErrorStream();
            byte[] answer = in == null ? new byte[0] : read(in);
            if (status < 200 || status > 299) {
                String text = new String(answer, UTF8);
                throw new StatusException(status, text.length() > 200 ? "" : text);
            }
            return answer;
        } finally {
            c.disconnect();
        }
    }

    private static byte[] read(InputStream in) throws IOException {
        ByteArrayOutputStream all = new ByteArrayOutputStream();
        byte[] part = new byte[8192];
        int n;
        while ((n = in.read(part)) > 0) {
            all.write(part, 0, n);
        }
        return all.toByteArray();
    }
}
