package be.sm08p.assistant.core;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.net.URLEncoder;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;

/**
 * What happens in the house, for the background of the avatar: the last 24 hours of the chosen
 * kinds of devices, energy and the calendar. Everything runs on the {@link Loop}.
 */
public final class Home {
    /** The kinds for the rings, and their names on the screen. */
    public static final String[][] KINDS = {{"light", "Lights"}, {"media", "Media players"},
            {"heat", "Heating"}, {"motion", "Motion"}, {"door", "Doors and locks"},
            {"cover", "Covers"}};
    private static final List<String> MOTION = Arrays.asList("motion", "occupancy", "presence");
    private static final List<String> DOOR = Arrays.asList("door", "garage_door", "opening", "window",
            "garage", "gate");
    private static final String[] ENERGY = {"use", "solar", "forecast", "ev", "car"};

    private static final long DAY_MS = 24 * 3600 * 1000L;
    private static final int REFRESH_MS = 10 * 60000;
    private static final int PER_KIND = 8;
    private static final int LOG_SIZE = 20;

    /** One entity from Home Assistant. */
    private static final class Entity {
        String id;
        String domain;
        String name;
        String state;
        String type;
        String unit;
        double changed;
    }

    /** An entity with its last 24 hours. */
    private static final class Track {
        String id;
        String name;
        String kind;
        boolean on;
        String state;
        /** From and until, in milliseconds. Until is 0 while it is still on. */
        final List<long[]> periods = new ArrayList<long[]>();
    }

    private final HaClient client;
    private final Account account;
    private final Loop loop;
    private final ExecutorService background;
    private final Runnable changed;

    private JSONObject options = new JSONObject();
    private final Map<String, Entity> entities = new LinkedHashMap<String, Entity>();
    private final Map<String, Track> tracks = new LinkedHashMap<String, Track>();
    private final List<JSONObject> log = new ArrayList<JSONObject>();
    private final Map<String, String> energy = new HashMap<String, String>();
    private final Map<String, String> values = new HashMap<String, String>();
    private final Map<String, String> units = new HashMap<String, String>();
    private final List<String> solarMeters = new ArrayList<String>();
    private JSONObject statistics = new JSONObject();
    private JSONObject forecast = new JSONObject();
    private JSONArray events = new JSONArray();
    /** Goes up with every new start, so that late answers are ignored. */
    private int round;
    private int subscription;
    private boolean started;

    Home(HaClient client, Account account, Loop loop, ExecutorService background, Runnable changed) {
        this.client = client;
        this.account = account;
        this.loop = loop;
        this.background = background;
        this.changed = changed;
    }

    /**
     * What to show: "on", "rings" (a list of kinds), "calendars" (a list of entities), "no_energy",
     * and "energy" (an entity for each of use, solar, forecast, ev and car. Missing means automatic,
     * empty means not shown).
     */
    public void use(JSONObject options) {
        if (options.toString().equals(this.options.toString())) {
            return;
        }
        this.options = options;
        if (client.isConnected()) {
            start();
        }
    }

    void connected() {
        subscription = 0;
        start();
    }

    void disconnected() {
        round++;
        started = false;
        subscription = 0;
    }

    private void start() {
        final int mine = ++round;
        started = false;
        unsubscribe();
        if (!options.optBoolean("on")) {
            return;
        }
        loadEntities(new Runnable() {
            @Override
            public void run() {
                if (mine == round) {
                    choose(mine);
                }
            }
        });
    }

    private void unsubscribe() {
        if (subscription != 0) {
            client.forget(subscription);
            client.send(Account.json("type", "unsubscribe_events", "subscription", subscription), null);
            subscription = 0;
        }
    }

    /** Reads the names of everything in the house. Also used for the lists in the settings. */
    public void loadEntities(final Runnable done) {
        client.send(Account.json("type", "get_states"), new HaClient.Reply() {
            @Override
            void onResult(JSONObject result) {
                entities.clear();
                JSONArray list = result.optJSONArray("list");
                for (int i = 0; list != null && i < list.length(); i++) {
                    JSONObject s = list.optJSONObject(i);
                    JSONObject a = s.optJSONObject("attributes");
                    a = a == null ? new JSONObject() : a;
                    Entity e = new Entity();
                    e.id = s.optString("entity_id");
                    e.domain = e.id.substring(0, Math.max(0, e.id.indexOf('.')));
                    e.name = a.optString("friendly_name", e.id);
                    e.state = s.optString("state");
                    e.type = a.optString("device_class");
                    e.unit = a.optString("unit_of_measurement");
                    e.changed = parseTime(s.optString("last_changed"));
                    entities.put(e.id, e);
                }
                done.run();
            }

            @Override
            void onError(String code, String message) {
                done.run();
            }
        });
    }

    /** "2027-01-02T05:00:00.123456+00:00", which Home Assistant always gives in UTC. */
    private static double parseTime(String iso) {
        if (iso.length() < 19) {
            return 0;
        }
        SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.ROOT);
        f.setTimeZone(TimeZone.getTimeZone("UTC"));
        try {
            return f.parse(iso.substring(0, 19)).getTime();
        } catch (java.text.ParseException e) {
            return 0;
        }
    }

    private static String iso(long time) {
        SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'+00:00'", Locale.ROOT);
        f.setTimeZone(TimeZone.getTimeZone("UTC"));
        return f.format(new Date(time));
    }

    private static String kind(Entity e) {
        if (e.domain.equals("light")) {
            return "light";
        } else if (e.domain.equals("media_player")) {
            return "media";
        } else if (e.domain.equals("climate")) {
            return "heat";
        } else if (e.domain.equals("lock")) {
            return "door";
        } else if (e.domain.equals("binary_sensor")) {
            return MOTION.contains(e.type) ? "motion" : DOOR.contains(e.type) ? "door" : "";
        } else if (e.domain.equals("cover")) {
            return DOOR.contains(e.type) && !e.type.equals("window") ? "door" : "cover";
        }
        return "";
    }

    private static boolean isOn(String kind, String state, JSONObject attributes) {
        if (kind.equals("media")) {
            return state.equals("playing");
        } else if (kind.equals("heat")) {
            String action = attributes == null ? "" : attributes.optString("hvac_action");
            return action.isEmpty() ? !state.equals("off") && !missing(state) : action.equals("heating")
                    || action.equals("preheating");
        } else if (kind.equals("door") || kind.equals("cover")) {
            return state.equals("on") || state.equals("unlocked") || state.startsWith("open");
        }
        return state.equals("on");
    }

    private static boolean missing(String state) {
        return state.equals("unavailable") || state.equals("unknown") || state.isEmpty();
    }

    /** A state in words. Empty when it is not worth telling. */
    private static String words(Track t, String state) {
        if (missing(state) || t.kind.equals("motion") && !state.equals("on")) {
            return "";
        } else if (t.kind.equals("motion")) {
            return "detected";
        } else if (t.kind.equals("door") && (state.equals("on") || state.equals("off"))) {
            return state.equals("on") ? "open" : "closed";
        }
        return state.replace('_', ' ');
    }

    private void choose(int mine) {
        tracks.clear();
        log.clear();
        values.clear();
        units.clear();
        List<String> kinds = strings(options.optJSONArray("rings"));
        List<Entity> recent = new ArrayList<Entity>(entities.values());
        Collections.sort(recent, new Comparator<Entity>() {
            @Override
            public int compare(Entity a, Entity b) {
                return Double.compare(b.changed, a.changed);
            }
        });
        Map<String, Integer> count = new HashMap<String, Integer>();
        for (Entity e : recent) {
            String kind = kind(e);
            int n = count.containsKey(kind) ? count.get(kind) : 0;
            if (!kinds.contains(kind) || missing(e.state) || n >= PER_KIND) {
                continue;
            }
            count.put(kind, n + 1);
            Track t = new Track();
            t.id = e.id;
            t.name = e.name;
            t.kind = kind;
            t.state = e.state;
            tracks.put(t.id, t);
        }
        loadHistory(mine);
        refresh(mine);
    }

    // ---- The last 24 hours ----

    private void loadHistory(final int mine) {
        final List<String> plain = new ArrayList<String>();
        final List<String> heating = new ArrayList<String>();
        for (Track t : tracks.values()) {
            (t.kind.equals("heat") ? heating : plain).add(t.id);
        }
        history(mine, plain, true, new Runnable() {
            @Override
            public void run() {
                history(mine, heating, false, new Runnable() {
                    @Override
                    public void run() {
                        sortLog();
                        chooseEnergy(mine);
                    }
                });
            }
        });
    }

    private void history(final int mine, List<String> ids, boolean small, final Runnable done) {
        if (ids.isEmpty()) {
            done.run();
            return;
        }
        client.send(Account.json("type", "history/history_during_period",
                "start_time", iso(System.currentTimeMillis() - DAY_MS),
                "entity_ids", new JSONArray(ids), "significant_changes_only", false,
                "minimal_response", small, "no_attributes", small), new HaClient.Reply() {
            @Override
            void onResult(JSONObject result) {
                if (mine != round) {
                    return;
                }
                for (Iterator<String> i = result.keys(); i.hasNext(); ) {
                    String id = i.next();
                    Track t = tracks.get(id);
                    JSONArray states = result.optJSONArray(id);
                    for (int n = 0; t != null && states != null && n < states.length(); n++) {
                        JSONObject s = states.optJSONObject(n);
                        double at = s.optDouble("lc", s.optDouble("lu", 0));
                        set(t, s.optString("s"), s.optJSONObject("a"), Math.round(at * 1000), n > 0);
                    }
                }
                done.run();
            }

            @Override
            void onError(String code, String message) {
                if (mine == round && !code.equals("disconnected")) {
                    done.run(); // Without the recorder there is no history, but the rest works.
                }
            }
        });
    }

    private void set(Track t, String state, JSONObject attributes, long time, boolean tell) {
        boolean on = isOn(t.kind, state, attributes);
        if (on && !t.on) {
            t.periods.add(new long[] {time, 0});
        } else if (!on && t.on) {
            t.periods.get(t.periods.size() - 1)[1] = time;
        }
        t.on = on;
        String words = words(t, state);
        if (tell && !state.equals(t.state) && !words.isEmpty()) {
            log.add(Account.json("t", time, "n", t.name, "s", words));
        }
        t.state = state;
    }

    private void sortLog() {
        Collections.sort(log, new Comparator<JSONObject>() {
            @Override
            public int compare(JSONObject a, JSONObject b) {
                return Double.compare(b.optDouble("t"), a.optDouble("t"));
            }
        });
        while (log.size() > LOG_SIZE) {
            log.remove(log.size() - 1);
        }
    }

    // ---- Energy ----

    private void chooseEnergy(final int mine) {
        energy.clear();
        solarMeters.clear();
        if (options.optBoolean("no_energy")) {
            subscribe(mine);
            return;
        }
        findEnergy(new Runnable() {
            @Override
            public void run() {
                if (mine == round) {
                    subscribe(mine);
                    loadStatistics(mine);
                }
            }
        });
    }

    /** Starts from the Energy dashboard, and looks at the names for what is not in there. */
    private void findEnergy(final Runnable done) {
        client.send(Account.json("type", "energy/get_prefs"), new HaClient.Reply() {
            @Override
            void onResult(JSONObject prefs) {
                String solar = "";
                JSONArray sources = prefs.optJSONArray("energy_sources");
                for (int i = 0; sources != null && i < sources.length(); i++) {
                    JSONObject s = sources.optJSONObject(i);
                    if ("solar".equals(s.optString("type"))) {
                        solarMeters.add(s.optString("stat_energy_from"));
                        solar = solar.isEmpty() ? s.optString("stat_rate") : solar;
                    }
                }
                String charger = "";
                JSONArray devices = prefs.optJSONArray("device_consumption");
                for (int i = 0; devices != null && i < devices.length(); i++) {
                    JSONObject d = devices.optJSONObject(i);
                    String rate = d.optString("stat_rate");
                    if (!rate.isEmpty() && score(d.optString("name") + " " + rate, "ev") > 0) {
                        charger = rate;
                    }
                }
                finish(solar, charger);
            }

            @Override
            void onError(String code, String message) {
                finish("", ""); // No Energy dashboard yet.
            }

            private void finish(String solar, String charger) {
                for (String what : ENERGY) {
                    String id = what.equals("solar") && !solar.isEmpty() ? solar
                            : what.equals("ev") && !charger.isEmpty() ? charger : guess(what);
                    JSONObject chosen = options.optJSONObject("energy");
                    if (chosen != null && chosen.has(what)) {
                        id = chosen.optString(what);
                    }
                    if (!id.isEmpty()) {
                        energy.put(what, id);
                    }
                }
                done.run();
            }
        });
    }

    private static final Map<String, String> WORDS = new HashMap<String, String>();

    static {
        WORDS.put("use", "home|house|huis|consumption|verbruik|usage|load|maison|haus");
        WORDS.put("solar", "solar|pv|inverter|zon|omvormer|photovoltaic|solaire");
        WORDS.put("forecast", "forecast|solcast|prognose|production_today|estimated.*today");
        WORDS.put("ev", "charger|wallbox|ev|laadpaal|evse|charging|lader|easee|zappi|ohme|openevse");
        WORDS.put("car", "car|ev|auto|vehicle|wagen|voiture|tesla|ioniq|kia|volvo|bmw|polestar");
    }

    /** How well a name fits. 0 is not at all. */
    private static int score(String text, String what) {
        String t = text.toLowerCase(Locale.ROOT).replace(' ', '_');
        int score = 0;
        for (String word : WORDS.get(what).split("\\|")) {
            if (t.matches("(.*[._\\-])?" + word + "([._\\-].*)?")) {
                score += 2;
            } else if (word.length() > 3 && t.matches(".*" + word + ".*")) {
                score++;
            }
        }
        if (score > 0 && t.matches(".*(total|current|now|actual|_power$).*")) {
            score++;
        }
        return score > 0 && t.matches(".*(tomorrow|morgen|phase|fase|_l[123]|peak|max|limit|reactive"
                + "|apparent|phone|tablet|remaining|hour).*") ? 0 : score;
    }

    private String guess(String what) {
        String best = "";
        int most = 0;
        for (Entity e : entities.values()) {
            boolean fits = what.equals("car") ? e.type.equals("battery") && e.unit.equals("%")
                    : what.equals("forecast") ? e.unit.equals("kWh")
                    : e.type.equals("power") || e.unit.equals("W") || e.unit.equals("kW");
            if (!e.domain.equals("sensor") || !fits) {
                continue;
            }
            int score = score(e.id + " " + e.name, what);
            if (score > most) {
                most = score;
                best = e.id;
            }
        }
        return best;
    }

    private void loadStatistics(final int mine) {
        List<String> ids = new ArrayList<String>();
        for (String what : new String[] {"use", "solar"}) {
            if (energy.containsKey(what)) {
                ids.add(energy.get(what));
            }
        }
        if (!ids.isEmpty()) {
            client.send(Account.json("type", "recorder/statistics_during_period",
                    "start_time", iso(System.currentTimeMillis() - DAY_MS),
                    "statistic_ids", new JSONArray(ids), "period", "5minute",
                    "types", new JSONArray().put("mean"),
                    "units", Account.json("power", "kW")), new HaClient.Reply() {
                @Override
                void onResult(JSONObject result) {
                    if (mine == round) {
                        statistics = result;
                        changed.run();
                    }
                }
            });
        }
        if (!solarMeters.isEmpty()) {
            client.send(Account.json("type", "energy/solar_forecast"), new HaClient.Reply() {
                @Override
                void onResult(JSONObject result) {
                    if (mine == round) {
                        forecast = result;
                        changed.run();
                    }
                }
            });
        }
    }

    // ---- From now on ----

    private void subscribe(final int mine) {
        unsubscribe();
        final List<String> ids = new ArrayList<String>(tracks.keySet());
        ids.addAll(energy.values());
        started = true;
        changed.run();
        if (ids.isEmpty()) {
            return;
        }
        subscription = client.send(Account.json("type", "subscribe_entities",
                "entity_ids", new JSONArray(ids)), new HaClient.Reply() {
            @Override
            void onEvent(JSONObject event) {
                if (mine != round) {
                    return;
                }
                JSONObject all = event.optJSONObject("a");
                for (Iterator<String> i = keys(all); i.hasNext(); ) {
                    String id = i.next();
                    live(id, all.optJSONObject(id));
                }
                JSONObject some = event.optJSONObject("c");
                for (Iterator<String> i = keys(some); i.hasNext(); ) {
                    String id = i.next();
                    live(id, some.optJSONObject(id).optJSONObject("+"));
                }
                changed.run();
            }
        });
    }

    private static Iterator<String> keys(JSONObject o) {
        return (o == null ? new JSONObject() : o).keys();
    }

    private void live(String id, JSONObject now) {
        if (now == null) {
            return;
        }
        JSONObject attributes = now.optJSONObject("a");
        if (energy.containsValue(id)) {
            if (now.has("s")) {
                values.put(id, now.optString("s"));
            }
            if (attributes != null && attributes.has("unit_of_measurement")) {
                units.put(id, attributes.optString("unit_of_measurement"));
            }
        }
        Track t = tracks.get(id);
        if (t == null) {
            return;
        }
        String state = now.has("s") ? now.optString("s") : t.state;
        if (t.kind.equals("heat") && !state.equals("off")
                && (attributes == null || !attributes.has("hvac_action"))) {
            return; // Only another detail changed, such as the temperature.
        }
        double at = now.optDouble("lc", now.optDouble("lu", 0)) * 1000;
        set(t, state, attributes, at > 0 ? Math.round(at) : System.currentTimeMillis(), true);
        sortLog();
    }

    /** Now and then: the calendar, the forecast, and the statistics. */
    private void refresh(final int mine) {
        loadCalendars(mine);
        loop.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (mine != round) {
                    return;
                }
                long old = System.currentTimeMillis() - DAY_MS;
                for (Track t : tracks.values()) {
                    while (!t.periods.isEmpty() && t.periods.get(0)[1] != 0
                            && t.periods.get(0)[1] < old) {
                        t.periods.remove(0);
                    }
                }
                loadStatistics(mine);
                refresh(mine);
            }
        }, REFRESH_MS);
    }

    private void loadCalendars(final int mine) {
        final List<String> ids = strings(options.optJSONArray("calendars"));
        Calendar day = Calendar.getInstance();
        day.set(Calendar.HOUR_OF_DAY, 0);
        day.set(Calendar.MINUTE, 0);
        day.set(Calendar.SECOND, 0);
        day.add(Calendar.DATE, -((day.get(Calendar.DAY_OF_WEEK) + 5) % 7)); // Monday
        final long from = day.getTimeInMillis();
        if (ids.isEmpty()) {
            events = new JSONArray();
            return;
        }
        try {
            background.execute(new Runnable() {
                @Override
                public void run() {
                    final JSONArray found = new JSONArray();
                    boolean worked = false;
                    for (int c = 0; c < ids.size(); c++) {
                        try {
                            String period = "?start=" + URLEncoder.encode(iso(from), "UTF-8") + "&end="
                                    + URLEncoder.encode(iso(from + 15 * DAY_MS), "UTF-8");
                            JSONArray list = Http.getList(account.url() + "/api/calendars/"
                                    + ids.get(c) + period, account.accessToken());
                            worked = true;
                            for (int i = 0; i < list.length(); i++) {
                                JSONObject e = list.optJSONObject(i);
                                found.put(Account.json("title", e.optString("summary"),
                                        "start", moment(e.optJSONObject("start")),
                                        "end", moment(e.optJSONObject("end")), "c", c));
                            }
                        } catch (IOException ignored) {
                            // This calendar is not there, or not for this user.
                        }
                    }
                    if (!worked) {
                        return; // Keep what was there during a short interruption.
                    }
                    loop.post(new Runnable() {
                        @Override
                        public void run() {
                            if (mine == round) {
                                events = found;
                                changed.run();
                            }
                        }
                    });
                }
            });
        } catch (RejectedExecutionException ignored) {
            // The assistant stops.
        }
    }

    /** A date for the whole day, or a date with a time. */
    private static String moment(JSONObject m) {
        return m == null ? "" : m.optString("dateTime", m.optString("date"));
    }

    private static List<String> strings(JSONArray list) {
        List<String> all = new ArrayList<String>();
        for (int i = 0; list != null && i < list.length(); i++) {
            all.add(list.optString(i));
        }
        return all;
    }

    // ---- For the screen ----

    /** Everything for the background, in the form that assistant.html expects. */
    public JSONObject snapshot() {
        JSONArray rings = new JSONArray();
        for (Track t : tracks.values()) {
            JSONArray periods = new JSONArray();
            for (long[] p : t.periods) {
                periods.put(new JSONArray().put(p[0]).put(p[1]));
            }
            rings.put(Account.json("id", t.id, "n", t.name, "k", t.kind, "on", t.on, "p", periods));
        }
        JSONObject now = new JSONObject();
        for (Map.Entry<String, String> e : energy.entrySet()) {
            double value = number(values.get(e.getValue()));
            boolean watt = "W".equals(units.get(e.getValue()));
            if (!Double.isNaN(value)) {
                Account.put(now, e.getKey(), watt ? value / 1000 : value);
            }
        }
        JSONObject stats = new JSONObject();
        for (String what : new String[] {"use", "solar"}) {
            JSONArray list = statistics.optJSONArray(String.valueOf(energy.get(what)));
            JSONArray points = new JSONArray();
            for (int i = 0; list != null && i < list.length(); i++) {
                JSONObject p = list.optJSONObject(i);
                if (!p.isNull("mean")) {
                    points.put(new JSONArray().put(p.optLong("start"))
                            .put((Object) (Math.round(p.optDouble("mean") * 1000) / 1000.0)));
                }
            }
            Account.put(stats, what, points);
        }
        JSONArray hours = new JSONArray();
        for (Iterator<String> i = forecast.keys(); i.hasNext(); ) {
            JSONObject one = forecast.optJSONObject(i.next());
            JSONObject wh = one == null ? null : one.optJSONObject("wh_hours");
            for (Iterator<String> k = keys(wh); k.hasNext(); ) {
                String time = k.next();
                hours.put(new JSONArray().put(time).put((Object) wh.optDouble(time)));
            }
        }
        return Account.json("ready", started, "rings", rings, "log", new JSONArray(log),
                "energy", now, "stats", stats, "forecast", hours, "events", events,
                "no_energy", options.optBoolean("no_energy"));
    }

    private static double number(String text) {
        try {
            return text == null ? Double.NaN : Double.parseDouble(text);
        } catch (NumberFormatException e) {
            return Double.NaN;
        }
    }

    /** The lists to choose from in the settings. Call {@link #loadEntities} first. */
    public void choices(final Choices done) {
        findEnergy(new Runnable() {
            @Override
            public void run() {
                JSONArray sensors = new JSONArray();
                JSONArray calendars = new JSONArray();
                for (Entity e : entities.values()) {
                    if (e.domain.equals("calendar")) {
                        calendars.put(Account.json("id", e.id, "n", e.name));
                    } else if (e.domain.equals("sensor") && (e.type.equals("power")
                            || e.unit.equals("W") || e.unit.equals("kW"))) {
                        sensors.put(Account.json("id", e.id, "n", e.name, "k", "power"));
                    } else if (e.domain.equals("sensor") && e.unit.equals("kWh")) {
                        sensors.put(Account.json("id", e.id, "n", e.name, "k", "energy"));
                    } else if (e.domain.equals("sensor") && e.type.equals("battery")) {
                        sensors.put(Account.json("id", e.id, "n", e.name, "k", "battery"));
                    }
                }
                done.ready(Account.json("sensors", sensors, "calendars", calendars,
                        "energy", new JSONObject(energy), "dashboard", !solarMeters.isEmpty()));
            }
        });
    }

    /** Receives the answer of {@link #choices}. */
    public interface Choices {
        void ready(JSONObject lists);
    }

    /** Finds the entity of a device that only has a name. Returns null when it is not clear. */
    String find(String domain, String name) {
        String found = null;
        for (Entity e : entities.values()) {
            if (e.domain.equals(domain) && e.name.equals(name)) {
                if (found != null) {
                    return null;
                }
                found = e.id;
            }
        }
        return found;
    }
}
