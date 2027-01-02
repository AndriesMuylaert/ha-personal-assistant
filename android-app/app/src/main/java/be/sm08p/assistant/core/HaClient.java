package be.sm08p.assistant.core;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.net.URI;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Keeps a connection with Home Assistant, and connects again when it is lost. */
public final class HaClient {
    /** Connection changes. Called on the loop given to the constructor. */
    public interface Listener {
        void onConnected(String version);

        /** problem is null while it simply tries again. */
        void onDisconnected(IOException problem);
    }

    /** Answers to a command. */
    public abstract static class Reply {
        void onResult(JSONObject result) {
        }

        void onEvent(JSONObject event) {
        }

        void onError(String code, String message) {
        }
    }

    private static final int PING_MS = 30000;

    private final Account account;
    private final Loop loop;
    private final Listener listener;
    private final ExecutorService writer = Executors.newSingleThreadExecutor();
    private final Map<Integer, Reply> replies = new HashMap<Integer, Reply>();
    private volatile WebSocket socket;
    /** Only used by the thread that reads. */
    private boolean opened;
    private volatile boolean stopped;
    private volatile long heard;
    private int nextId = 1;
    private Thread thread;

    public HaClient(Account account, Loop loop, Listener listener) {
        this.account = account;
        this.loop = loop;
        this.listener = listener;
    }

    public void start() {
        thread = new Thread("home-assistant") {
            @Override
            public void run() {
                keepConnected();
            }
        };
        thread.start();
        ping();
    }

    public void stop() {
        stopped = true;
        thread.interrupt();
        WebSocket s = socket;
        if (s != null) {
            s.close();
        }
        writer.shutdown();
    }

    private void keepConnected() {
        int wait = 1000;
        while (!stopped) {
            IOException problem;
            try {
                connectAndRead();
                problem = new IOException("Connection closed");
            } catch (IOException e) {
                problem = e;
            } catch (JSONException e) {
                problem = new IOException("Unexpected answer", e);
            }
            if (opened) {
                opened = false;
                wait = 1000;
            }
            if (stopped) {
                return;
            }
            final IOException reason = problem;
            loop.post(new Runnable() {
                @Override
                public void run() {
                    lost(reason);
                }
            });
            if (reason instanceof Account.LoggedOutException) {
                return;
            }
            try {
                Thread.sleep(wait);
            } catch (InterruptedException e) {
                continue; // Stopped, or somebody asked for a retry.
            }
            wait = Math.min(wait * 2, 30000);
        }
    }

    private void lost(IOException reason) {
        socket = null;
        Map<Integer, Reply> open = new HashMap<Integer, Reply>(replies);
        replies.clear();
        for (Reply r : open.values()) {
            r.onError("disconnected", "Home Assistant is not connected");
        }
        listener.onDisconnected(reason);
    }

    private void connectAndRead() throws IOException, JSONException {
        String token = account.accessToken();
        final WebSocket s = new WebSocket(URI.create(account.url() + "/api/websocket"));
        try {
            JSONObject hello = new JSONObject(s.read());
            s.sendText(Account.json("type", "auth", "access_token", token).toString());
            if (!"auth_ok".equals(new JSONObject(s.read()).optString("type"))) {
                throw new Account.LoggedOutException();
            }
            final String version = hello.optString("ha_version");
            heard = System.nanoTime();
            opened = true;
            loop.post(new Runnable() {
                @Override
                public void run() {
                    socket = s; // Together with the numbering, or an early command gets a wrong number.
                    nextId = 1;
                    listener.onConnected(version);
                }
            });
            while (true) {
                String text = s.read();
                heard = System.nanoTime();
                final JSONObject message = new JSONObject(text);
                loop.post(new Runnable() {
                    @Override
                    public void run() {
                        receive(message);
                    }
                });
            }
        } finally {
            s.close();
        }
    }

    private void receive(JSONObject m) {
        int id = m.optInt("id");
        Reply reply = replies.get(id);
        if (reply == null) {
            return;
        }
        if ("event".equals(m.optString("type"))) {
            JSONObject event = m.optJSONObject("event");
            reply.onEvent(event == null ? new JSONObject() : event);
        } else if (m.optBoolean("success", true)) {
            JSONObject result = m.optJSONObject("result");
            if (m.optJSONArray("result") != null) { // Some answers are a list.
                result = Account.json("list", m.optJSONArray("result"));
            }
            reply.onResult(result == null ? new JSONObject() : result);
        } else {
            replies.remove(id);
            JSONObject error = m.optJSONObject("error");
            reply.onError(error == null ? "" : error.optString("code"),
                    error == null ? "" : error.optString("message"));
        }
    }

    public boolean isConnected() {
        return socket != null;
    }

    /** Sends a command. Call this on the loop. Returns its number, for {@link #forget}. */
    int send(JSONObject command, Reply reply) {
        if (socket == null) {
            if (reply != null) {
                reply.onError("disconnected", "Home Assistant is not connected");
            }
            return 0;
        }
        int id = nextId++;
        Account.put(command, "id", id);
        if (reply != null) {
            replies.put(id, reply);
        }
        write(command.toString(), null);
        return id;
    }

    /** Ignores everything else that arrives for a command. */
    void forget(int id) {
        replies.remove(id);
    }

    /** Sends audio. Can be called from any thread. */
    void sendBinary(int handler, byte[] audio) {
        byte[] message = new byte[audio.length + 1];
        message[0] = (byte) handler;
        System.arraycopy(audio, 0, message, 1, audio.length);
        write(null, message);
    }

    private void write(final String text, final byte[] binary) {
        final WebSocket s = socket;
        if (s == null || stopped) {
            return;
        }
        writer.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    if (text != null) {
                        s.sendText(text);
                    } else {
                        s.sendBinary(binary);
                    }
                } catch (IOException e) {
                    s.close(); // The reading side notices, and connects again.
                }
            }
        });
    }

    /** Finds out within a minute when the network silently went away. */
    private void ping() {
        loop.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (stopped) {
                    return;
                }
                WebSocket s = socket;
                if (s != null && System.nanoTime() - heard > 2L * PING_MS * 1_000_000L) {
                    s.close();
                } else if (s != null) {
                    send(Account.json("type", "ping"), null);
                }
                ping();
            }
        }, PING_MS);
    }
}
