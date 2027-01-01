package be.sm08p.assistant.core;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;

/** The Home Assistant address and login. The password itself is never stored. */
public final class Account {
    /** Keeps the login between restarts. */
    public interface Store {
        String get(String key);

        void put(String key, String value);
    }

    /** What a login step came back with. */
    public enum Step { DONE, CODE_NEEDED, WRONG_PASSWORD, WRONG_CODE }

    /** Home Assistant no longer accepts this login. */
    public static final class LoggedOutException extends IOException {
        LoggedOutException() {
            super("Log in again");
        }
    }

    private final Store store;
    private String access;
    private long accessUntil;
    private String flow;
    private String flowUrl;

    public Account(Store store) {
        this.store = store;
    }

    /** Makes "192.168.1.10" into "http://192.168.1.10:8123". Returns null if it makes no sense. */
    public static String cleanUrl(String typed) {
        String url = typed.trim();
        boolean bare = !url.contains("://");
        try {
            URI uri = new URI(bare ? "http://" + url : url);
            String scheme = uri.getScheme().toLowerCase(java.util.Locale.ROOT);
            if (uri.getHost() == null || !(scheme.equals("http") || scheme.equals("https"))) {
                return null;
            }
            int port = uri.getPort() < 0 && bare ? 8123 : uri.getPort();
            return scheme + "://" + uri.getHost() + (port < 0 ? "" : ":" + port);
        } catch (java.net.URISyntaxException e) {
            return null;
        }
    }

    public String url() {
        return store.get("url");
    }

    public synchronized boolean loggedIn() {
        return url() != null && (store.get("token") != null || store.get("refresh") != null);
    }

    /** First step of the login. */
    public synchronized Step login(String url, String user, String password) throws IOException {
        JSONObject start = json("client_id", url + "/", "redirect_uri", url + "/");
        put(start, "handler", new JSONArray().put("homeassistant").put(JSONObject.NULL));
        flowUrl = url;
        flow = Http.post(url + "/auth/login_flow", null, start).optString("flow_id");
        return next(json("client_id", url + "/", "username", user, "password", password),
                Step.WRONG_PASSWORD);
    }

    /** Second step, for accounts with two-factor login. */
    public synchronized Step code(String code) throws IOException {
        return next(json("client_id", flowUrl + "/", "code", code), Step.WRONG_CODE);
    }

    private Step next(JSONObject body, Step wrong) throws IOException {
        JSONObject r;
        try {
            r = Http.post(flowUrl + "/auth/login_flow/" + flow, null, body);
        } catch (Http.StatusException e) {
            if (e.status == 404) { // Too many wrong codes ends the login.
                return Step.WRONG_PASSWORD;
            }
            throw e;
        }
        if ("create_entry".equals(r.optString("type"))) {
            JSONObject t = Http.postForm(flowUrl + "/auth/token", "grant_type=authorization_code"
                    + "&code=" + encode(r.optString("result")) + "&client_id=" + encode(flowUrl + "/"));
            store.put("token", null);
            store.put("url", flowUrl);
            store.put("refresh", t.optString("refresh_token"));
            keep(t);
            return Step.DONE;
        }
        JSONObject errors = r.optJSONObject("errors");
        if (errors != null && errors.length() > 0) {
            return wrong;
        }
        return "mfa".equals(r.optString("step_id")) ? Step.CODE_NEEDED : wrong;
    }

    /** Logs in with a long-lived access token instead. */
    public synchronized boolean useToken(String url, String token) throws IOException {
        try {
            Http.get(url + "/api/", token);
        } catch (Http.StatusException e) {
            if (e.status == 401) {
                return false;
            }
            throw e;
        }
        store.put("refresh", null);
        store.put("url", url);
        store.put("token", token);
        access = null;
        return true;
    }

    /** Forgets the login here, and tells Home Assistant when it is reachable. */
    public synchronized void logout() {
        String refresh = store.get("refresh");
        if (refresh != null) {
            try {
                Http.postForm(url() + "/auth/revoke", "token=" + encode(refresh));
            } catch (IOException ignored) {
                // It stays visible under Security in the user's profile.
            }
        }
        store.put("refresh", null);
        store.put("token", null);
        access = null;
    }

    /** A token that is valid for at least another minute. */
    public synchronized String accessToken() throws IOException {
        String fixed = store.get("token");
        if (fixed != null) {
            return fixed;
        }
        String refresh = store.get("refresh");
        if (refresh == null) {
            throw new LoggedOutException();
        }
        if (access == null || System.nanoTime() - accessUntil > 0) {
            try {
                keep(Http.postForm(url() + "/auth/token", "grant_type=refresh_token"
                        + "&refresh_token=" + encode(refresh) + "&client_id=" + encode(url() + "/")));
            } catch (Http.StatusException e) {
                if (e.status == 400 || e.status == 403) {
                    throw new LoggedOutException();
                }
                throw e;
            }
        }
        return access;
    }

    private void keep(JSONObject token) {
        access = token.optString("access_token");
        accessUntil = System.nanoTime() + (token.optLong("expires_in", 1800) - 60) * 1_000_000_000L;
    }

    private static String encode(String s) throws IOException {
        return URLEncoder.encode(s, "UTF-8");
    }

    static JSONObject json(Object... pairs) {
        JSONObject o = new JSONObject();
        for (int i = 0; i < pairs.length; i += 2) {
            put(o, (String) pairs[i], pairs[i + 1]);
        }
        return o;
    }

    static void put(JSONObject o, String key, Object value) {
        try {
            o.put(key, value);
        } catch (JSONException e) {
            throw new IllegalArgumentException(e);
        }
    }
}
