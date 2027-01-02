package be.sm08p.assistant.core;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * One conversation after another: listens, asks Home Assistant, and shows and speaks the answer.
 *
 * With the integration installed, the tablet is a voice satellite in Home Assistant. Without it,
 * the app starts the preferred assistant directly. Everything runs on one {@link Loop}, except
 * {@link #wake} and {@link #audio}, which come from the microphone thread.
 */
public final class Assistant implements HaClient.Listener {
    public enum Phase { HIDDEN, LISTENING, THINKING, SPEAKING, SHOWING }

    /** What went wrong, for the screen. */
    public enum Problem {
        NONE, NOT_LOGGED_IN, NOT_CONNECTED, NO_SPEECH_TO_TEXT, NO_TEXT_TO_SPEECH, AGENT, OTHER
    }

    /** A kitchen timer. */
    public static final class Timer {
        public final String id;
        public String name;
        public int total;
        public boolean ringing;
        boolean active;
        long endsAt;
        int left;

        Timer(String id) {
            this.id = id;
        }

        public int secondsLeft() {
            return active ? (int) Math.max(0, (endsAt - System.nanoTime() + 999_999_999L)
                    / 1_000_000_000L) : left;
        }
    }

    /** The parts that need Android. */
    public interface Device {
        /** The screen has to be drawn again. */
        void changed();

        /** A short sound: true when listening starts, false when it ends. */
        void chime(boolean start);

        /** Plays these addresses one after the other, then calls done. Replaces what played. */
        void play(List<String> urls, Runnable done);

        void stopPlaying();

        void alarm(boolean on);

        /** Home Assistant changed a setting. Null or -1 means no change. */
        void settings(Boolean muted, int volume, List<String> wakeWords);

        /** There is news from the house. */
        void homeChanged();

        void log(String message);
    }

    /** What the integration wants to know about this tablet. */
    public static final class Info {
        public String id;
        public String name;
        public String version;
        public List<String[]> wakeWords; // id and phrase
        public List<String> active;
        public boolean muted;
        public int volume;
        /** The kinds of devices to show as buttons. Null means everything that can be switched. */
        public List<String> domains;
        /** How many devices fit on the screen. */
        public int maxTiles = 6;
        /** Also show devices that cannot be switched, like cameras. */
        public boolean showAll;
    }

    private static final int LINGER_MS = 6000;
    private static final int LISTEN_LIMIT_MS = 20000;
    private static final int THINK_LIMIT_MS = 90000;
    private static final int RING_LIMIT_MS = 10 * 60000;

    private final Account account;
    private final Loop loop;
    private final Device device;
    private final HaClient client;
    private final Mcp mcp;
    private final ExecutorService background = Executors.newSingleThreadExecutor();
    /** What happens in the house, for the background. */
    public final Home home;
    private final Object audioLock = new Object();

    private Info info;
    private boolean satellite;
    private int run;
    private int command;
    private String conversation;
    private String speechUrl;
    private boolean speaking;
    private boolean listenAgain;
    private int announcement;
    private int closing;
    /** The devices that were switched in this conversation: entity and name. */
    private final Map<String, String> switched = new LinkedHashMap<String, String>();
    private int tileRound;
    private long lastWake;

    // Guarded by audioLock.
    private boolean streaming;
    private int handler;
    private ByteArrayOutputStream early;
    /** Calls of wake that are not handled yet. Until then, audio belongs to those. */
    private int waking;

    // What the screen shows. Only used on the loop.
    public Phase phase = Phase.HIDDEN;
    public Problem problem = Problem.NONE;
    public String heard = "";
    public String answer = "";
    /** True while a keyboard is open, so the screen stays. */
    public boolean typing;
    public List<Tile> tiles = new ArrayList<Tile>();
    public final List<Timer> timers = new ArrayList<Timer>();
    public boolean mcpMissing;
    /** Home Assistant no longer accepts the login. */
    public boolean loggedOut;

    public Assistant(Account account, Loop loop, Device device, Info info) {
        this.account = account;
        this.loop = loop;
        this.device = device;
        this.info = info;
        client = new HaClient(account, loop, this);
        mcp = new Mcp(account);
        home = new Home(client, account, loop, background, new Runnable() {
            @Override
            public void run() {
                Assistant.this.device.homeChanged();
            }
        });
    }

    public void start() {
        client.start();
    }

    public void stop() {
        endAudio(false);
        client.stop();
        background.shutdownNow();
    }

    public boolean isConnected() {
        return client.isConnected();
    }

    /** True when the HACS integration runs this tablet. */
    public boolean isSatellite() {
        return satellite;
    }

    // ---- Connection ----

    @Override
    public void onConnected(String version) {
        if (problem == Problem.NOT_CONNECTED) {
            problem = Problem.NONE;
        }
        register();
        home.connected();
        device.changed();
    }

    private void register() {
        JSONArray words = new JSONArray();
        for (String[] w : info.wakeWords) {
            words.put(Account.json("id", w[0], "phrase", w[1]));
        }
        client.send(Account.json("type", "voice_satellite_android/connect", "tablet", info.id,
                "name", info.name, "version", info.version, "wake_words", words,
                "active_wake_words", new JSONArray(info.active), "muted", info.muted,
                "volume", info.volume), new HaClient.Reply() {
            @Override
            void onResult(JSONObject result) {
                satellite = true;
                device.changed();
            }

            @Override
            void onEvent(JSONObject event) {
                fromHome(event);
            }

            @Override
            void onError(String code, String message) {
                satellite = false;
                device.changed();
                if (!code.equals("disconnected")) {
                    registerLater(); // The integration can be added while the app runs.
                }
            }
        });
    }

    private void registerLater() {
        loop.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (!satellite && client.isConnected()) {
                    register();
                }
            }
        }, 30000);
    }

    @Override
    public void onDisconnected(IOException reason) {
        satellite = false;
        home.disconnected();
        timers.clear();
        device.alarm(false);
        if (reason instanceof Account.LoggedOutException) {
            loggedOut = true;
        }
        if (announcement != 0 && phase == Phase.SPEAKING) {
            announcement = 0;
        }
        device.changed();
    }

    /** Messages that the integration sends by itself. */
    private void fromHome(JSONObject m) {
        String type = m.optString("type");
        if (type.equals("pipeline")) {
            if (m.optInt("run") == run) {
                pipeline(m.optJSONObject("event"));
            }
        } else if (type.equals("announce")) {
            announce(m);
        } else if (type.equals("stop")) {
            if (announcement != 0 && announcement == m.optInt("announcement")) {
                close();
            }
        } else if (type.equals("timer")) {
            timer(m.optString("event"), m.optJSONObject("timer"));
        } else if (type.equals("listen")) {
            if (!info.muted) { // Only a touch on the tablet itself may use the microphone then.
                wake(null);
            }
        } else if (type.equals("settings")) {
            List<String> words = null;
            JSONArray active = m.optJSONArray("active_wake_words");
            if (active != null) {
                words = new ArrayList<String>();
                for (int i = 0; i < active.length(); i++) {
                    words.add(active.optString(i));
                }
                info.active = words;
            }
            Boolean muted = m.has("muted") ? m.optBoolean("muted") : null;
            info.muted = muted == null ? info.muted : muted;
            info.volume = m.optInt("volume", info.volume);
            device.settings(muted, m.optInt("volume", -1), words);
        } else if (type.equals("bye")) {
            satellite = false;
            registerLater();
            device.changed();
        }
    }

    private void report(Object... pairs) {
        if (satellite) {
            JSONObject m = Account.json(pairs);
            Account.put(m, "type", "voice_satellite_android/report");
            Account.put(m, "tablet", info.id);
            client.send(m, null);
        }
    }

    /** The user changed a setting on the tablet. */
    public void settingsChanged(boolean muted, int volume, List<String> wakeWords) {
        info.muted = muted;
        info.volume = volume;
        info.active = wakeWords;
        report("muted", muted, "volume", volume, "active_wake_words", new JSONArray(wakeWords));
    }

    /** Which kinds of devices become buttons, how many, and also those without a switch. */
    public void setDevices(List<String> domains, int most, boolean showAll) {
        info.domains = domains;
        info.maxTiles = most;
        info.showAll = showAll;
    }

    // ---- Listening ----

    /** Starts listening. Null means a button instead of a wake word. Any thread. */
    public void wake(final String phrase) {
        synchronized (audioLock) {
            streaming = true; // Keep what is said from now on, also before the line is open.
            waking++;
            handler = 0;
            early = new ByteArrayOutputStream();
        }
        loop.post(new Runnable() {
            @Override
            public void run() {
                synchronized (audioLock) {
                    waking--;
                }
                boolean ringing = stopAlarm();
                if (ringing && phrase != null) {
                    endAudio(false); // A wake word during an alarm only stops the alarm.
                    return;
                }
                interrupt(satellite); // A new run replaces the old one there.
                conversation = null;
                listen(phrase);
            }
        });
    }

    private void listen(String heardPhrase) {
        // Home Assistant ignores the same wake word twice within seconds, because two devices can
        // hear it. Here it means that the user starts again, so leave it out the second time.
        long now = System.nanoTime();
        boolean again = lastWake != 0 && now - lastWake < 5_000_000_000L;
        lastWake = heardPhrase == null ? lastWake : now;
        final String phrase = again ? null : heardPhrase;
        final int mine = begin(Phase.LISTENING);
        if (!ready()) {
            return;
        }
        device.chime(true);
        limit(mine, LISTEN_LIMIT_MS, Phase.LISTENING);
        if (satellite) {
            client.send(Account.json("type", "voice_satellite_android/run", "tablet", info.id, "run", mine,
                    "wake_word", phrase == null ? JSONObject.NULL : phrase), new HaClient.Reply() {
                @Override
                void onResult(JSONObject result) {
                    if (mine == run) {
                        openAudio(result.optInt("handler"));
                    }
                }

                @Override
                void onError(String code, String message) {
                    failed(mine, code, message);
                }
            });
        } else {
            JSONObject input = Account.json("sample_rate", 16000);
            if (phrase != null) {
                Account.put(input, "wake_word_phrase", phrase);
            }
            direct(mine, "stt", input, null, null);
        }
    }

    /** Runs an assistant without the integration. */
    private void direct(int mine, String stage, JSONObject input, String pipeline,
            String deviceId) {
        direct(mine, stage, input, pipeline, deviceId, true);
    }

    private void direct(final int mine, final String stage, final JSONObject input,
            final String pipeline, final String deviceId, final boolean voice) {
        JSONObject m = Account.json("type", "assist_pipeline/run", "start_stage", stage,
                "end_stage", voice ? "tts" : "intent", "input", input);
        if (conversation != null) {
            Account.put(m, "conversation_id", conversation);
        }
        if (pipeline != null) {
            Account.put(m, "pipeline", pipeline);
        }
        if (deviceId != null) {
            Account.put(m, "device_id", deviceId);
        }
        command = client.send(m, new HaClient.Reply() {
            @Override
            void onEvent(JSONObject event) {
                if (mine == run) {
                    pipeline(event);
                }
            }

            @Override
            void onError(String code, String message) {
                if (voice && mine == run && stage.equals("intent") && client.isConnected()) {
                    // Refused before it started: most likely it has no voice.
                    direct(mine, stage, input, pipeline, deviceId, false);
                    return;
                }
                failed(mine, code, message);
            }
        });
    }

    /** Microphone audio, 16 kHz. Any thread. Ignored while not listening. */
    public void audio(short[] samples, int count) {
        byte[] bytes = new byte[count * 2];
        for (int i = 0; i < count; i++) {
            bytes[2 * i] = (byte) samples[i];
            bytes[2 * i + 1] = (byte) (samples[i] >> 8);
        }
        synchronized (audioLock) {
            if (!streaming) {
                return;
            }
            if (handler > 0) {
                client.sendBinary(handler, bytes);
            } else if (early.size() < 320000) {
                early.write(bytes, 0, bytes.length);
            }
        }
    }

    private void openAudio(int number) {
        synchronized (audioLock) {
            if (waking > 0) {
                return;
            }
            handler = number;
            if (early.size() > 0) {
                client.sendBinary(number, early.toByteArray());
            }
            if (!streaming) {
                client.sendBinary(number, new byte[0]); // Already finished.
            }
            early = new ByteArrayOutputStream();
        }
    }

    private void endAudio(boolean tell) {
        synchronized (audioLock) {
            if (streaming && tell && handler > 0) {
                client.sendBinary(handler, new byte[0]);
            }
            streaming = false;
        }
    }

    /** The user typed or chose a sentence instead of saying it. */
    public void ask(final String text) {
        interrupt();
        final int mine = begin(Phase.THINKING);
        heard = text;
        if (!ready()) {
            return;
        }
        limit(mine, THINK_LIMIT_MS, Phase.THINKING);
        final JSONObject input = Account.json("text", text);
        if (!satellite) {
            direct(mine, "intent", input, null, null);
            return;
        }
        client.send(Account.json("type", "voice_satellite_android/pipeline", "tablet", info.id),
                new HaClient.Reply() {
            @Override
            void onResult(JSONObject r) {
                if (mine == run) {
                    direct(mine, "intent", input,
                            r.isNull("pipeline") ? null : r.optString("pipeline"),
                            r.isNull("device") ? null : r.optString("device"));
                }
            }

            @Override
            void onError(String code, String message) {
                failed(mine, code, message);
            }
        });
    }

    /** Ends listening now, for when the user taps while talking. */
    public void finishSentence() {
        if (phase == Phase.LISTENING) {
            endAudio(true);
            phase = Phase.THINKING;
            limit(run, THINK_LIMIT_MS, Phase.THINKING);
            device.changed();
        }
    }

    // ---- The assistant in Home Assistant ----

    private void pipeline(JSONObject event) {
        String type = event.optString("type");
        JSONObject data = event.optJSONObject("data");
        data = data == null ? new JSONObject() : data;
        if (type.equals("run-start")) {
            JSONObject tts = data.optJSONObject("tts_output");
            speechUrl = tts == null ? null : tts.optString("url", null);
            JSONObject runner = data.optJSONObject("runner_data");
            if (!satellite && runner != null && !runner.isNull("stt_binary_handler_id")) {
                openAudio(runner.optInt("stt_binary_handler_id"));
            }
        } else if (type.equals("stt-vad-end")) {
            stopListening();
        } else if (type.equals("stt-end")) {
            stopListening();
            JSONObject output = data.optJSONObject("stt_output");
            heard = output == null ? "" : output.optString("text").trim();
        } else if (type.equals("intent-start")) {
            answer = "";
        } else if (type.equals("intent-progress")) {
            JSONObject delta = data.optJSONObject("chat_log_delta");
            if (delta != null && "tool_result".equals(delta.optString("role"))) {
                switched(delta.optJSONObject("tool_result")); // An AI assistant used a tool.
            }
            if (delta != null && "assistant".equals(delta.optString("role"))) {
                answer = ""; // A new message, for example after using a tool.
            }
            if (delta != null && !delta.isNull("content") && !delta.has("tool_call_id")) {
                answer += delta.optString("content");
            }
            if (data.optBoolean("tts_start_streaming")) {
                speak(speechUrl);
            }
        } else if (type.equals("intent-end")) {
            intentEnd(data.optJSONObject("intent_output"));
        } else if (type.equals("tts-end")) {
            JSONObject output = data.optJSONObject("tts_output");
            speak(output == null ? speechUrl : output.optString("url"));
        } else if (type.equals("error")) {
            failed(run, data.optString("code"), data.optString("message"));
        } else if (type.equals("run-end")) {
            stopListening();
            if (!speaking && phase == Phase.THINKING) {
                finished(); // An assistant without a voice.
            }
        }
        device.changed();
    }

    private void stopListening() {
        endAudio(false);
        if (phase == Phase.LISTENING) {
            device.chime(false);
            phase = Phase.THINKING;
            limit(run, THINK_LIMIT_MS, Phase.THINKING);
        }
    }

    private void intentEnd(JSONObject output) {
        if (output == null) {
            return;
        }
        listenAgain = output.optBoolean("continue_conversation");
        conversation = output.optString("conversation_id", null);
        JSONObject response = output.optJSONObject("response");
        if (response == null) {
            return;
        }
        JSONObject speech = response.optJSONObject("speech");
        JSONObject plain = speech == null ? null : speech.optJSONObject("plain");
        if (plain != null && !plain.optString("speech").isEmpty()) {
            answer = plain.optString("speech");
        }
        switched(response);
        loadAnswered();
    }

    private void speak(String url) {
        if (url == null || speaking) {
            return;
        }
        speaking = true;
        phase = Phase.SPEAKING;
        final int mine = run;
        device.play(Collections.singletonList(absolute(url)), new Runnable() {
            @Override
            public void run() {
                if (mine == run) {
                    report("played", true);
                    finished();
                }
            }
        });
    }

    /**
     * Home Assistant can send its own name for itself, like homeassistant.local. Android 11 cannot
     * always find that, so its own files are fetched from the address that is known to work.
     */
    String absolute(String url) {
        URI uri = URI.create(url);
        String path = uri.getRawPath() == null ? "" : uri.getRawPath();
        boolean own = uri.getHost() == null || path.startsWith("/api/") || path.startsWith("/media/")
                || path.startsWith("/local/");
        if (!own) {
            return url;
        }
        return account.url() + path + (uri.getRawQuery() == null ? "" : "?" + uri.getRawQuery());
    }

    private void finished() {
        speaking = false;
        if (listenAgain) {
            listenAgain = false;
            synchronized (audioLock) {
                streaming = true;
                handler = 0;
                early = new ByteArrayOutputStream();
            }
            List<Tile> shown = tiles;
            listen(null);
            if (phase == Phase.LISTENING) {
                tiles = shown; // A question back, so the devices are still what it is about.
                device.changed();
            }
            return;
        }
        phase = Phase.SHOWING;
        closeLater();
        device.changed();
    }

    private void failed(int which, String code, String message) {
        if (which != run) {
            return;
        }
        device.log(code + ": " + message);
        endAudio(false);
        if (code.equals("stt-no-text-recognized") || code.equals("wake-word-timeout")
                || code.equals("duplicate_wake_up_detected")) {
            close(); // Nobody spoke, or another device answers.
            return;
        }
        if (code.equals("disconnected")) {
            problem = Problem.NOT_CONNECTED;
        } else if (code.startsWith("stt") || message.contains("speech-to-text")) {
            problem = Problem.NO_SPEECH_TO_TEXT;
        } else if (code.startsWith("tts") || message.contains("text-to-speech")) {
            problem = Problem.NO_TEXT_TO_SPEECH;
        } else if (code.startsWith("intent")) {
            problem = Problem.AGENT;
        } else {
            problem = Problem.OTHER;
        }
        listenAgain = false;
        if (!speaking) {
            phase = Phase.SHOWING;
            closeLater();
        }
        device.changed();
    }

    // ---- Announcements and timers ----

    private void announce(JSONObject m) {
        interrupt();
        final int mine = begin(Phase.SPEAKING);
        speaking = true;
        final boolean refused = m.optBoolean("listen") && info.muted;
        listenAgain = m.optBoolean("listen") && !refused;
        answer = m.optString("text");
        announcement = m.optInt("announcement");
        List<String> urls = new ArrayList<String>();
        if (!m.isNull("before")) {
            urls.add(absolute(m.optString("before")));
        }
        String url = m.optString("url");
        urls.add(m.optBoolean("external") ? url : absolute(url));
        device.play(urls, new Runnable() {
            @Override
            public void run() {
                if (mine == run) {
                    announced();
                    if (refused) {
                        report("cancelled", true);
                    }
                    finished();
                }
            }
        });
        device.changed();
    }

    private void announced() {
        if (announcement != 0) {
            report("announced", announcement);
            announcement = 0;
        }
    }

    private void timer(String event, JSONObject t) {
        final Timer timer = find(t.optString("id"));
        if (event.equals("cancelled")) {
            timers.remove(timer);
        } else {
            timer.name = t.isNull("name") ? "" : t.optString("name");
            timer.total = Math.max(1, t.optInt("total"));
            timer.left = t.optInt("seconds_left");
            timer.active = t.optBoolean("active");
            timer.endsAt = System.nanoTime() + timer.left * 1_000_000_000L;
            if (event.equals("finished")) {
                timer.ringing = true;
                device.alarm(true);
                loop.postDelayed(new Runnable() {
                    @Override
                    public void run() {
                        if (timers.contains(timer)) {
                            stopAlarm();
                        }
                    }
                }, RING_LIMIT_MS);
            }
        }
        device.changed();
    }

    private Timer find(String id) {
        for (Timer t : timers) {
            if (t.id.equals(id)) {
                return t;
            }
        }
        Timer t = new Timer(id);
        timers.add(t);
        return t;
    }

    public boolean isRinging() {
        for (Timer t : timers) {
            if (t.ringing) {
                return true;
            }
        }
        return false;
    }

    /** Returns true if something was ringing. */
    public boolean stopAlarm() {
        boolean ringing = false;
        for (Timer t : new ArrayList<Timer>(timers)) {
            if (t.ringing) {
                timers.remove(t);
                ringing = true;
            }
        }
        device.alarm(false);
        device.changed();
        return ringing;
    }

    // ---- Devices on the screen ----

    /** Opens the assistant by touch: it listens, and shows devices to tap. */
    public void open() {
        wake(null);
        loop.post(new Runnable() {
            @Override
            public void run() {
                loadHome();
            }
        });
    }

    private void loadHome() {
        if (!client.isConnected() || info.domains != null && info.domains.isEmpty()) {
            return;
        }
        final int mine = run;
        final int round = tileRound;
        background.execute(new Runnable() {
            @Override
            public void run() {
                List<Tile> all = new ArrayList<Tile>();
                boolean missing = false;
                try {
                    for (Tile t : mcp.tiles()) {
                        if (shown(t.domain) && (t.canToggle() || info.showAll)) {
                            all.add(t);
                        }
                    }
                } catch (Mcp.NotInstalledException e) {
                    missing = true;
                } catch (IOException ignored) {
                    // Shown without devices.
                }
                Collections.sort(all, new Comparator<Tile>() {
                    @Override
                    public int compare(Tile a, Tile b) {
                        return rank(b) - rank(a);
                    }

                    private int rank(Tile t) {
                        return t.isOn() ? 2 : t.canToggle() ? 1 : 0;
                    }
                });
                showTiles(mine, round, all.subList(0, Math.min(info.maxTiles, all.size())), missing);
            }
        });
    }

    /** Remembers a device that was just switched, once. */
    private void switched(JSONObject response) {
        JSONObject data = response == null ? null : response.optJSONObject("data");
        JSONArray success = data == null ? null : data.optJSONArray("success");
        for (int i = 0; success != null && i < success.length(); i++) {
            JSONObject s = success.optJSONObject(i);
            if (s != null && "entity".equals(s.optString("type")) && !s.optString("id").isEmpty()) {
                switched.put(s.optString("id"), s.optString("name", s.optString("id")));
            }
        }
    }

    /** Shows the devices that the answer is about, and looks again when slow ones have switched. */
    private void loadAnswered() {
        final Map<String, String> devices = new LinkedHashMap<String, String>(switched);
        final String said = words(heard + " " + answer);
        final int mine = run;
        final int round = ++tileRound;
        for (int ms : new int[] {0, 1500, 5000}) {
            loop.postDelayed(new Runnable() {
                @Override
                public void run() {
                    if (mine == run && round == tileRound) {
                        loadAnswered(devices, said, mine, round);
                    }
                }
            }, ms);
        }
    }

    private void loadAnswered(final Map<String, String> devices, final String said, final int mine,
            final int round) {
        background.execute(new Runnable() {
            @Override
            public void run() {
                final List<Tile> found = devices.isEmpty() ? mentioned(said) : states(devices);
                loop.post(new Runnable() {
                    @Override
                    public void run() {
                        if (mine == run && round == tileRound && phase != Phase.HIDDEN
                                && !found.isEmpty()) {
                            tiles = new ArrayList<Tile>(found);
                            device.changed();
                        }
                    }
                });
            }
        });
    }

    private List<Tile> states(Map<String, String> devices) {
        List<Tile> found = new ArrayList<Tile>();
        for (Map.Entry<String, String> d : devices.entrySet()) {
            String id = d.getKey();
            String domain = id.substring(0, Math.max(0, id.indexOf('.')));
            if (!shown(domain) || found.size() >= info.maxTiles) {
                continue;
            }
            try {
                JSONObject state = Http.get(account.url() + "/api/states/" + id,
                        account.accessToken());
                found.add(new Tile(d.getValue(), domain, describe(state), id));
            } catch (IOException ignored) {
                // Not visible for this user.
            }
        }
        return found;
    }

    /**
     * Some AI assistants do not tell which devices they switched. Then these are the devices that
     * were named, or else the ones in the room that was named.
     */
    private List<Tile> mentioned(String said) {
        List<Tile> named = new ArrayList<Tile>();
        List<Tile> inRoom = new ArrayList<Tile>();
        if (info.domains != null && info.domains.isEmpty()) {
            return named;
        }
        try {
            for (Tile t : mcp.tiles()) {
                if (!shown(t.domain)) {
                    continue;
                }
                if (says(said, t.names)) {
                    named.add(t);
                } else if (t.canToggle() && says(said, t.areas)) {
                    inRoom.add(t);
                }
            }
        } catch (IOException e) {
            device.log("MCP: " + e.getMessage());
        }
        List<Tile> found = named.isEmpty() ? inRoom : named;
        return found.subList(0, Math.min(Math.min(6, info.maxTiles), found.size()));
    }

    private static boolean says(String said, String[] names) {
        for (String name : names) {
            String n = words(name);
            if (n.length() > 3 && said.contains(n)) {
                return true;
            }
        }
        return false;
    }

    /** Only letters and digits in small letters, with one space around every word. */
    private static String words(String text) {
        return " " + text.toLowerCase().replaceAll("[^\\p{L}\\p{N}]+", " ").trim() + " ";
    }

    private boolean shown(String domain) {
        return info.domains == null || info.domains.contains(domain);
    }

    /** How many devices of each kind the MCP server offers. Null when it is not there. */
    public void countDevices(final Home.Choices done) {
        background.execute(new Runnable() {
            @Override
            public void run() {
                JSONObject counts = new JSONObject();
                String problem = "";
                try {
                    for (Tile t : mcp.tiles()) {
                        Account.put(counts, t.domain, counts.optInt(t.domain) + 1);
                    }
                } catch (Mcp.NotInstalledException e) {
                    problem = "missing";
                } catch (IOException e) {
                    problem = "error";
                }
                final JSONObject answer = Account.json("counts", counts, "problem", problem);
                loop.post(new Runnable() {
                    @Override
                    public void run() {
                        mcpMissing = answer.optString("problem").equals("missing");
                        done.ready(answer);
                    }
                });
            }
        });
    }

    /** Receives a picture, or null. */
    public interface Picture {
        void ready(byte[] jpeg);
    }

    /** Takes a picture with a camera in the list of devices. */
    public void look(Tile tile, final Picture done) {
        final String id = tile.entityId != null ? tile.entityId : home.find(tile.domain, tile.name);
        if (id == null || !tile.domain.equals("camera")) {
            return;
        }
        touched();
        background.execute(new Runnable() {
            @Override
            public void run() {
                byte[] image = null;
                try {
                    image = Http.getBytes(account.url() + "/api/camera_proxy/" + id,
                            account.accessToken());
                } catch (IOException e) {
                    device.log("Camera: " + e.getMessage());
                }
                final byte[] picture = image;
                loop.post(new Runnable() {
                    @Override
                    public void run() {
                        done.ready(picture);
                    }
                });
            }
        });
    }

    private static String describe(JSONObject state) {
        JSONObject attributes = state.optJSONObject("attributes");
        String unit = attributes == null ? "" : attributes.optString("unit_of_measurement");
        return state.optString("state") + (unit.isEmpty() ? "" : " " + unit);
    }

    private void showTiles(final int mine, final int round, final List<Tile> found, final boolean missing) {
        loop.post(new Runnable() {
            @Override
            public void run() {
                mcpMissing = missing;
                if (mine == run && round == tileRound && phase != Phase.HIDDEN) {
                    tiles = new ArrayList<Tile>(found);
                    device.changed();
                }
            }
        });
    }

    /** The user tapped a device. */
    public void toggle(final Tile tile) {
        if (!tile.canToggle() || tile.busy || !client.isConnected()) {
            return;
        }
        final boolean on = !tile.isOn();
        tileRound++; // What was asked for before would show the old state.
        tile.busy = true;
        if (phase == Phase.LISTENING) {
            endAudio(true);
            report("cancelled", true);
            run++;
            phase = Phase.SHOWING;
        }
        if (phase == Phase.SHOWING) {
            closeLater();
        }
        device.changed();
        if (tile.entityId != null) {
            boolean media = tile.domain.equals("media_player");
            boolean vacuum = tile.domain.equals("vacuum");
            client.send(Account.json("type", "call_service",
                    "domain", media || vacuum ? tile.domain : "homeassistant",
                    "service", media ? (on ? "media_play" : "media_pause")
                            : vacuum ? (on ? "start" : "return_to_base") : on ? "turn_on" : "turn_off",
                    "target", Account.json("entity_id", tile.entityId)), new HaClient.Reply() {
                @Override
                void onResult(JSONObject result) {
                    toggled(tile, on, true);
                }

                @Override
                void onError(String code, String message) {
                    toggled(tile, on, false);
                }
            });
            return;
        }
        background.execute(new Runnable() {
            @Override
            public void run() {
                boolean done = true;
                try {
                    mcp.turn(tile, on);
                } catch (IOException e) {
                    done = false;
                    device.log("MCP: " + e.getMessage());
                }
                final boolean worked = done;
                loop.post(new Runnable() {
                    @Override
                    public void run() {
                        toggled(tile, on, worked);
                    }
                });
            }
        });
    }

    private void toggled(Tile tile, boolean on, boolean worked) {
        tile.busy = false;
        if (worked) {
            boolean cover = tile.domain.equals("cover");
            tile.state = cover ? (on ? "open" : "closed")
                    : tile.domain.equals("media_player") ? (on ? "playing" : "paused")
                    : tile.domain.equals("vacuum") ? (on ? "cleaning" : "returning")
                    : tile.domain.equals("scene") ? "activated" : (on ? "on" : "off");
        }
        device.changed();
    }

    // ---- Opening and closing ----

    private int begin(Phase first) {
        run++;
        closing++;
        phase = first;
        problem = Problem.NONE;
        heard = "";
        answer = "";
        speechUrl = null;
        speaking = false;
        listenAgain = false;
        typing = false;
        tiles = new ArrayList<Tile>();
        switched.clear();
        device.changed();
        return run;
    }

    private boolean ready() {
        if (client.isConnected()) {
            return true;
        }
        endAudio(false);
        problem = account.loggedIn() && !loggedOut ? Problem.NOT_CONNECTED : Problem.NOT_LOGGED_IN;
        phase = Phase.SHOWING;
        closeLater();
        device.changed();
        return false;
    }

    private void interrupt() {
        interrupt(false);
    }

    /** Ends what is going on, but leaves new audio alone. */
    private void interrupt(boolean replaced) {
        if (phase == Phase.HIDDEN) {
            return;
        }
        device.stopPlaying();
        boolean busy = phase != Phase.SHOWING;
        if (announcement != 0) {
            announced();
        }
        if (busy && !replaced) {
            report("cancelled", true);
        }
        if (command != 0) {
            client.forget(command);
            if (busy) {
                client.send(Account.json("type", "unsubscribe_events", "subscription", command), null);
            }
            command = 0;
        }
    }

    /** Closes the assistant. */
    public void close() {
        endAudio(false);
        interrupt();
        conversation = null;
        begin(Phase.HIDDEN);
    }

    /** Gives the user more time, for example while scrolling. */
    public void touched() {
        if (phase == Phase.SHOWING) {
            closeLater();
        }
    }

    public void setTyping(boolean on) {
        if (on) {
            // Stop listening, but keep the screen open.
            endAudio(false);
            interrupt();
            begin(Phase.SHOWING);
        }
        typing = on;
        if (!on) {
            touched();
        }
        device.changed();
    }

    private void closeLater() {
        final int mine = ++closing;
        // Roughly the time it takes to read, when nobody reads it aloud.
        boolean nothing = answer.isEmpty() && tiles.isEmpty() && problem == Problem.NONE;
        int ms = nothing ? 2000 : LINGER_MS + Math.min(20000, answer.length() * 40);
        loop.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (mine == closing && phase == Phase.SHOWING) {
                    if (typing) {
                        return;
                    }
                    close();
                }
            }
        }, ms);
    }

    private void limit(final int mine, int ms, final Phase expected) {
        loop.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (mine != run || phase != expected) {
                    return;
                }
                if (expected == Phase.LISTENING) {
                    finishSentence();
                } else {
                    interrupt();
                    failed(mine, "timeout", "No answer in time");
                }
            }
        }, ms);
    }
}
