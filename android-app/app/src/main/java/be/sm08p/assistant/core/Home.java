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
            {"cover", "Covers"}, {"switch", "Switches"}};
    private static final List<String> MOTION = Arrays.asList("motion", "occupancy", "presence");
    private static final List<String> DOOR = Arrays.asList("door", "garage_door", "opening", "window",
            "garage", "gate");
    private static final String[] ENERGY = {"grid", "use", "heat", "solar", "forecast", "ev", "car", "battery", "price"};
    /** Goes up when there is a new kind of sensor to look for. 1 was without the grid, 2 without
     * the heat pump. */
    public static final int LOOKED = 3;

    /** Instead of a sensor: the solar forecast that belongs to the Energy dashboard. */
    private static final String DASHBOARD = "dashboard";

    private static final long DAY_MS = 24 * 3600 * 1000L;
    private static final int REFRESH_MS = 10 * 60000;
    private static final int PER_KIND = 8;
    private static final int FOLLOWED = 80;
    private static final int LOG_SIZE = 20;

    /** One entity from Home Assistant. */
    private static final class Entity {
        String id;
        String domain;
        String name;
        String state;
        String type;
        String unit;
        /** The integration it comes from. */
        String platform = "";
        /** Has a price for each hour, and not the same all day. */
        boolean prices;
        double changed;
    }

    /** An entity with its last 24 hours. */
    private static final class Track {
        String id;
        String name;
        String kind;
        boolean on;
        String state;
        /** When it last changed, and whether the live connection told something about it. */
        long changed;
        boolean live;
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
    /** Home Assistant is starting: most devices are not there yet. */
    private boolean starting;
    /** Keeps what was found, so that the configuration and the screen always agree. */
    public Store store;
    private JSONObject statistics = new JSONObject();
    private JSONObject forecast = new JSONObject();
    private JSONArray events = new JSONArray();
    /** Prices with their start in milliseconds, and the sensor and the day they are of. */
    private JSONArray prices = new JSONArray();
    private String pricesOf = "";
    /** Goes up with every new start, so that late answers are ignored. */
    private int round;
    /** The live connections: for the devices, and for energy. */
    private int followsDevices;
    private int followsEnergy;
    /** Changes from before this moment come from the history. */
    private long liveSince;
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
     * "energy" (an entity for each of grid, use, heat (the heat pump), solar, forecast, ev, car, battery and price), and "found".
     * Only these are shown. The first time, without "found", they are looked up once and kept in the
     * {@link #store}.
     */
    public void use(JSONObject options) {
        JSONObject old = this.options;
        if (options.toString().equals(old.toString())) {
            return;
        }
        this.options = options;
        if (!client.isConnected()) {
            return;
        }
        if (!started || !same(old, options, "on", "rings", "calendars")) {
            start();
        } else if (!same(old, options, "energy", "no_energy", "found")) {
            chooseEnergy(round);
        } // Everything else is only about how it looks.
    }

    private static boolean same(JSONObject a, JSONObject b, String... keys) {
        for (String key : keys) {
            if (!a.optString(key).equals(b.optString(key))) {
                return false;
            }
        }
        return true;
    }

    void connected() {
        followsDevices = 0;
        followsEnergy = 0;
        start();
    }

    void disconnected() {
        round++;
        started = false;
        followsDevices = 0;
        followsEnergy = 0;
    }

    /**
     * Nothing waits for something slow: energy comes first, then the devices, and the history of a
     * whole day when it is ready. What is on the screen stays until there is something newer.
     */
    private void start() {
        final int mine = ++round;
        started = false;
        followsDevices = unfollow(followsDevices);
        followsEnergy = unfollow(followsEnergy);
        if (!options.optBoolean("on")) {
            return;
        }
        final boolean known = options.optBoolean("found");
        if (known || options.optBoolean("no_energy")) {
            showEnergy(mine);
        }
        refresh(mine);
        loadEntities(new Runnable() {
            @Override
            public void run() {
                if (mine != round) {
                    return;
                }
                choose(mine);
                if (known && options.optInt("looked", 1) >= LOOKED) {
                    loadLevels(mine);
                } else {
                    chooseEnergy(mine);
                }
                if (starting) { // Show what there is, and look again when there is more.
                    loop.postDelayed(new Runnable() {
                        @Override
                        public void run() {
                            if (mine == round) {
                                start();
                            }
                        }
                    }, 10000);
                }
            }
        });
    }

    private int unfollow(int subscription) {
        if (subscription != 0) {
            client.forget(subscription);
            client.send(Account.json("type", "unsubscribe_events", "subscription", subscription), null);
        }
        return 0;
    }

    /** Reads the names of everything in the house. Also used for the lists in the settings. */
    public void loadEntities(final Runnable done) {
        client.send(Account.json("type", "get_states"), new HaClient.Reply() {
            @Override
            void onResult(JSONObject result) {
                JSONArray list = result.optJSONArray("list");
                entities.clear();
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
                    e.prices = isPrice(e) && varies(priceList(a));
                    e.changed = parseTime(s.optString("last_changed"));
                    entities.put(e.id, e);
                }
                loadPlatforms(done);
            }

            @Override
            void onError(String code, String message) {
                done.run();
            }
        });
    }

    private void loadPlatforms(final Runnable done) {
        client.send(Account.json("type", "config/entity_registry/list_for_display"),
                new HaClient.Reply() {
            @Override
            void onResult(JSONObject result) {
                JSONArray list = result.optJSONArray("entities"); // The registry.
                for (int i = 0; list != null && i < list.length(); i++) {
                    Entity e = entities.get(list.optJSONObject(i).optString("ei"));
                    if (e != null) {
                        e.platform = list.optJSONObject(i).optString("pl");
                    }
                }
                loadState(done);
            }

            @Override
            void onError(String code, String message) {
                loadState(done); // Then only the names tell what something is.
            }
        });
    }

    private void loadState(final Runnable done) {
        client.send(Account.json("type", "get_config"), new HaClient.Reply() {
            @Override
            void onResult(JSONObject result) {
                String state = result.optString("state", "RUNNING");
                starting = state.equals("NOT_RUNNING") || state.equals("STARTING");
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
        } else if (e.domain.equals("switch") || e.domain.equals("input_boolean") || e.domain.equals("fan")) {
            return "switch";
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

    /** Follows all devices of the chosen kinds. Only the last few of each kind get a ring. */
    private void choose(int mine) {
        List<String> kinds = strings(options.optJSONArray("rings"));
        List<Entity> recent = new ArrayList<Entity>(entities.values());
        Collections.sort(recent, new Comparator<Entity>() {
            @Override
            public int compare(Entity a, Entity b) {
                return Double.compare(b.changed, a.changed);
            }
        });
        Map<String, Track> old = new HashMap<String, Track>(tracks);
        tracks.clear();
        Map<String, Integer> count = new HashMap<String, Integer>();
        for (Entity e : recent) {
            String kind = kind(e);
            int n = count.containsKey(kind) ? count.get(kind) : 0;
            if (!kinds.contains(kind) || missing(e.state) && !starting || n >= FOLLOWED) {
                continue;
            }
            count.put(kind, n + 1);
            Track t = old.get(e.id);
            if (t == null || !t.kind.equals(kind)) {
                t = new Track();
                t.id = e.id;
                t.kind = kind;
                t.state = e.state;
                t.changed = Math.round(e.changed);
            }
            t.name = e.name;
            t.live = false;
            tracks.put(t.id, t);
        }
        for (Iterator<JSONObject> i = log.iterator(); i.hasNext(); ) {
            if (!kinds.contains(i.next().optString("k"))) {
                i.remove();
            }
        }
        liveSince = System.currentTimeMillis();
        started = true;
        followsDevices = unfollow(followsDevices);
        followsDevices = follow(mine, new ArrayList<String>(tracks.keySet()));
        changed.run();
        loadHistory(mine);
    }

    /** The devices of each kind that changed last. */
    private List<Track> ringed() {
        List<Track> all = new ArrayList<Track>(tracks.values());
        Collections.sort(all, new Comparator<Track>() {
            @Override
            public int compare(Track a, Track b) {
                return a.changed < b.changed ? 1 : a.changed > b.changed ? -1 : 0;
            }
        });
        Map<String, Integer> count = new HashMap<String, Integer>();
        for (Iterator<Track> i = all.iterator(); i.hasNext(); ) {
            String kind = i.next().kind;
            int n = count.containsKey(kind) ? count.get(kind) : 0;
            count.put(kind, n + 1);
            if (n >= PER_KIND) {
                i.remove();
            }
        }
        return all;
    }

    // ---- The last 24 hours ----

    private void loadHistory(final int mine) {
        final List<String> plain = new ArrayList<String>();
        final List<String> heating = new ArrayList<String>();
        for (Track t : ringed()) {
            (t.kind.equals("heat") ? heating : plain).add(t.id);
        }
        history(mine, plain, true, new Runnable() {
            @Override
            public void run() {
                history(mine, heating, false, new Runnable() {
                    @Override
                    public void run() {
                        sortLog();
                        changed.run();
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
        final boolean tell = log.isEmpty() || !small; // After a short interruption they are still there.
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
                    if (t != null && states != null) {
                        replay(t, states, tell);
                    }
                }
                changed.run();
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

    /** Puts the history before what the live connection told in the meantime. */
    private void replay(Track t, JSONArray states, boolean tell) {
        boolean on = t.on;
        String state = t.state;
        long last = t.changed;
        t.periods.clear();
        t.on = false;
        t.state = "";
        for (int n = 0; n < states.length(); n++) {
            JSONObject s = states.optJSONObject(n);
            long at = Math.round(s.optDouble("lc", s.optDouble("lu", 0)) * 1000);
            set(t, s.optString("s"), s.optJSONObject("a"), at, tell && n > 0 && at < liveSince);
        }
        if (!t.live) {
            return;
        }
        if (on && !t.on) {
            t.periods.add(new long[] {last, 0});
        } else if (!on && t.on) {
            t.periods.get(t.periods.size() - 1)[1] = last;
        }
        t.on = on;
        t.state = state;
        t.changed = last;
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
            log.add(Account.json("t", time, "n", t.name, "s", words, "k", t.kind));
        }
        if (!state.equals(t.state)) {
            t.changed = Math.max(t.changed, time);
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
        if (options.optBoolean("no_energy")) {
            showEnergy(mine);
            return;
        }
        settle(new Runnable() {
            @Override
            public void run() {
                if (mine == round) {
                    showEnergy(mine);
                    loadLevels(mine);
                }
            }
        });
    }

    /** Follows exactly the sensors in the configuration. */
    private void showEnergy(int mine) {
        String price = energy.get("price");
        energy.clear();
        JSONObject chosen = options.optJSONObject("energy");
        for (String what : ENERGY) {
            String id = chosen == null ? "" : chosen.optString(what);
            if (!options.optBoolean("no_energy") && !id.isEmpty()) {
                energy.put(what, id);
            }
        }
        if (price == null || !price.equals(energy.get("price"))) {
            prices = new JSONArray();
            pricesOf = "";
        }
        List<String> ids = new ArrayList<String>();
        for (String id : energy.values()) { // One wrong name would stop all of them.
            if (id.matches("[a-z0-9_]+\\.[a-z0-9_]+") && !ids.contains(id)) {
                ids.add(id);
            }
        }
        followsEnergy = unfollow(followsEnergy);
        followsEnergy = follow(mine, ids);
        changed.run();
        loadStatistics(mine);
    }

    /** The last known charge, for a car that is asleep or a battery that is away. */
    private void loadLevels(final int mine) {
        for (String what : new String[] {"car", "battery"}) {
            final String id = energy.get(what);
            Entity e = id == null ? null : entities.get(id);
            if (e == null || !missing(e.state)) {
                continue;
            }
            client.send(Account.json("type", "history/history_during_period",
                    "start_time", iso(System.currentTimeMillis() - 10 * DAY_MS),
                    "entity_ids", new JSONArray().put(id), "significant_changes_only", false,
                    "minimal_response", true, "no_attributes", true), new HaClient.Reply() {
                @Override
                void onResult(JSONObject result) {
                    JSONArray states = result.optJSONArray(id);
                    for (int i = states == null ? -1 : states.length() - 1; i >= 0; i--) {
                        String state = states.optJSONObject(i).optString("s");
                        if (mine == round && !values.containsKey(id) && !Double.isNaN(number(state))) {
                            values.put(id, state);
                            changed.run();
                            return;
                        }
                    }
                }
            });
        }
    }

    /** Makes sure that the sensors are chosen: by the user, or the first time by looking for them. */
    private void settle(Runnable done) {
        if (starting || entities.isEmpty() || options.optBoolean("found") && options.optInt("looked", 1) >= LOOKED) {
            done.run();
        } else {
            findEnergy(done);
        }
    }

    /** Starts from the Energy dashboard, and looks at the names for what is not in there. */
    private void findEnergy(final Runnable done) {
        client.send(Account.json("type", "energy/get_prefs"), new HaClient.Reply() {
            @Override
            void onResult(JSONObject prefs) {
                String grid = "";
                String solar = "";
                boolean sunny = false;
                String battery = "";
                String price = "";
                JSONArray sources = prefs.optJSONArray("energy_sources");
                for (int i = 0; sources != null && i < sources.length(); i++) {
                    JSONObject s = sources.optJSONObject(i);
                    if ("solar".equals(s.optString("type"))) {
                        sunny = true;
                        solar = solar.isEmpty() ? s.optString("stat_rate") : solar;
                    } else if ("battery".equals(s.optString("type")) && battery.isEmpty()) {
                        battery = text(s, "stat_soc");
                    } else if ("grid".equals(s.optString("type")) && price.isEmpty()) {
                        JSONArray power = s.optJSONArray("power"); // Also from before 2026.
                        grid = text(power == null || power.length() == 0 ? s : power.optJSONObject(0),
                                "stat_rate");
                        JSONArray flows = s.optJSONArray("flow_from"); // Before Home Assistant 2026.
                        price = text(flows == null || flows.length() == 0 ? s
                                : flows.optJSONObject(0), "entity_energy_price");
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
                finish(grid, solar, charger, battery, price, sunny);
            }

            @Override
            void onError(String code, String message) {
                finish("", "", "", "", "", false); // No Energy dashboard yet.
            }

            private void finish(String grid, String solar, String charger, String battery,
                    String price, boolean sunny) {
                // A version that knew fewer kinds can have looked before.
                int before = options.optBoolean("found") ? options.optInt("looked", 1) : 0;
                JSONObject chosen = options.optJSONObject("energy");
                chosen = chosen == null ? new JSONObject() : chosen;
                for (String what : ENERGY) {
                    if (before > 0 && !(what.equals("grid") && before < 2) && !what.equals("heat")) {
                        continue;
                    }
                    String id = what.equals("grid") && !grid.isEmpty() ? grid
                            : what.equals("solar") && !solar.isEmpty() ? solar
                            : what.equals("ev") && !charger.isEmpty() ? charger
                            : what.equals("battery") && !battery.isEmpty() ? battery
                            : what.equals("forecast") && sunny ? DASHBOARD
                            : what.equals("price") ? guessPrice(price) : guess(what);
                    if (!chosen.has(what) && !id.isEmpty()) {
                        Account.put(chosen, what, id);
                    }
                }
                Account.put(options, "energy", chosen);
                Account.put(options, "found", true);
                Account.put(options, "looked", LOOKED);
                if (store != null) {
                    store.energy(chosen);
                }
                done.run();
            }
        });
    }

    /** The price on the dashboard, unless only another one has a price for each hour. */
    private String guessPrice(String dashboard) {
        Entity known = entities.get(dashboard);
        String best = guess("price");
        return known == null || !known.prices && !best.isEmpty() && (entities.get(best).prices
                || isNordPool(best)) ? best : dashboard;
    }

    private static String text(JSONObject o, String key) {
        return o == null || o.isNull(key) ? "" : o.optString(key);
    }

    private static boolean isNordPool(String id) {
        return id.matches(".*nord_?pool.*");
    }

    private static boolean isPrice(Entity e) {
        String unit = e.unit.toLowerCase(Locale.ROOT);
        return e.domain.equals("sensor") && (unit.endsWith("/kwh") || unit.endsWith("/mwh"));
    }

    private static final Map<String, String> WORDS = new HashMap<String, String>();

    static {
        WORDS.put("use", "home|house|huis|consumption|verbruik|usage|load|maison|haus");
        WORDS.put("grid", "grid|net|p1|p1_meter|dsmr|slimme_meter|smart_meter|power_consumed|power_meter"
                + "|active_power|actief_vermogen|main_meter|hoofdmeter|pac2200|netafname");
        WORDS.put("heat", "heat_pump|heatpump|warmtepomp|altherma|daikin|warmepumpe|pompe_a_chaleur|ecodan"
                + "|vaillant|nibe|panasonic_heat|aquarea");
        WORDS.put("solar", "solar|pv|inverter|zon|omvormer|photovoltaic|solaire");
        WORDS.put("forecast", "forecast|solcast|prognose|production_today|estimated.*today");
        WORDS.put("ev", "charger|wallbox|ev|laadpaal|evse|charging|lader|easee|zappi|ohme|openevse");
        WORDS.put("car", "car|ev|auto|vehicle|wagen|voiture|tesla|ioniq|kia|volvo|bmw|polestar");
        WORDS.put("battery", "home_battery|house_battery|percentage_charged|thuisbatterij|thuisaccu|batteries|luna|luna2000"
                + "|powerwall|byd|pylontech|sonnen|solar_battery|battery_soc|state_of_capacity"
                + "|state_of_charge|battery_level|huawei|emma|ess|storage");
        WORDS.put("price", "price|prijs|tarief|tariff|nord_pool|nordpool|epex|entsoe|tibber|electricity"
                + "|stroom|energy|energie|prix|preis|spot");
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
        if (what.equals("battery") && score(text, "car") > 0
                || (what.equals("use") || what.equals("solar")) && t.matches(".*(batter|accu).*")
                || what.equals("heat") && t.matches(".*(output|produc|thermal|capacity|opbrengst|afgifte|geleverd"
                        + "|average|gemiddeld).*")
                || what.equals("use") && t.matches(".*(heat_?pump|warmtepomp|altherma).*")
                || what.equals("grid") && t.matches(".*(export|injecti|terug|return|produc|solar|inverter"
                        + "|omvormer|charger|laad|wallbox|socket|plug|stekker|batter|accu|piek|average"
                        + "|gemiddeld).*")
                || what.equals("price") && t.matches(".*(injecti|export|feed|return|terug|gas|lowest"
                        + "|highest|next|last|average|gemiddeld|min_|block|cost|saving|charging).*")) {
            return 0;
        }
        return score > 0 && t.matches(".*(tomorrow|morgen|phase|fase|_l[123]|peak|max|limit|reactive"
                + "|apparent|phone|tablet|remaining|hour).*") ? 0 : score;
    }

    /** Integrations for cars. Their sensors have the name that the owner gave the car. */
    private static final String CARS = "tesla_fleet|teslemetry|tessie|tesla_custom|tesla|bmw_connected_drive"
            + "|cardata|volvo.*|polestar.*|renault|dacia|kia_uvo|hyundai.*|mercedes.*|mbapi2020|audiconnect"
            + "|volkswag.*|vw_.*|weconnect.*|skoda.*|myskoda|cupra.*|seat.*|nissan.*|fordpass|ford.*|subaru"
            + "|mazda.*|toyota.*|psa.*|stellantis.*|fiat.*|smartcar|smart_hashtag.*|mg_saic|saic.*|byd_vehicle"
            + "|porsche.*|jlr.*|ovms|rivian|lucid|xpeng.*|opel.*|peugeot.*";

    /** The battery of a car, and not the one at home that the same integration can have too. */
    private static boolean isCar(Entity e) {
        return e.platform.matches(CARS)
                && !(e.id + e.name).toLowerCase(Locale.ROOT)
                        .matches(".*(percentage.charged|powerwall|energy.site|reserve).*");
    }

    private static boolean isBattery(Entity e) {
        return e.unit.equals("%") && (e.type.equals("battery") || e.type.isEmpty()
                && (e.id + " " + e.name).toLowerCase(Locale.ROOT).matches(
                        ".*(batter|accu([^rw]|$)|state.of.c|(^|[ ._])soc([ ._]|$)|charge.?level|laadniveau).*"));
    }

    private String guess(String what) {
        String best = "";
        int most = 0;
        for (Entity e : entities.values()) {
            boolean fits = what.equals("price") ? isPrice(e)
                    : what.equals("car") || what.equals("battery") ? isBattery(e)
                    : what.equals("forecast") ? e.unit.equals("kWh")
                    : e.type.equals("power") || e.unit.equals("W") || e.unit.equals("kW");
            if (!e.domain.equals("sensor") || !fits) {
                continue;
            }
            int score = score(e.id + " " + e.name, what);
            if (what.equals("battery") && isCar(e)) {
                continue;
            } else if (what.equals("car") && isCar(e)) {
                String name = e.id + " " + e.name.toLowerCase(Locale.ROOT);
                score += 10 - (name.matches(".*(usable|limit|target|min|max|arrival|12v|key|fob).*") ? 5 : 0);
            }
            if (score > 0 && what.equals("price") && (e.prices || isNordPool(e.id))) {
                score += 10;
            }
            if (score > most) {
                most = score;
                best = e.id;
            }
        }
        return best;
    }

    // ---- Prices ----

    /** All the ways in which integrations keep the prices of a day in the details of a sensor. */
    private static final String[] TODAY = {"raw_today", "prices_today", "today", "prices", "data"};
    private static final String[] START = {"start", "start_time", "starts_at", "startsAt", "from",
            "datetime", "time", "hour", "timestamp"};
    private static final String[] PRICE = {"value", "price", "total", "price_per_kwh", "price_ct_per_kwh",
            "all_in", "eur_per_kwh"};

    /** Moment and price. Empty when there is only a price for now. */
    private static JSONArray priceList(JSONObject attributes) {
        JSONArray found = new JSONArray();
        for (String key : TODAY) {
            JSONArray list = attributes.optJSONArray(key);
            for (int i = 0; list != null && list.length() < 1000 && i < list.length(); i++) {
                JSONObject one = list.optJSONObject(i);
                if (one == null) { // Only numbers, for equal parts of today.
                    double value = list.optDouble(i);
                    if (list.length() >= 23 && !Double.isNaN(value)) {
                        add(found, midnight(0) + Math.round(i * (midnight(1) - midnight(0))
                                / (double) list.length()), value);
                    }
                    continue;
                }
                double value = Double.NaN;
                for (int k = 0; k < PRICE.length && Double.isNaN(value); k++) {
                    value = one.optDouble(PRICE[k]);
                }
                long start = 0;
                for (int k = 0; k < START.length && start == 0; k++) {
                    start = time(one.optString(START[k]));
                }
                if (start != 0 && !Double.isNaN(value)) {
                    add(found, start, value);
                }
            }
            if (found.length() > 0) {
                break;
            }
        }
        return found;
    }

    private static void add(JSONArray list, long time, double value) {
        list.put(new JSONArray().put(time).put((Object) value));
    }

    private static boolean varies(JSONArray list) {
        for (int i = 1; i < list.length(); i++) {
            if (list.optJSONArray(i).optDouble(1) != list.optJSONArray(0).optDouble(1)) {
                return true;
            }
        }
        return false;
    }

    private static long midnight(int days) {
        Calendar day = Calendar.getInstance();
        day.set(Calendar.HOUR_OF_DAY, 0);
        day.set(Calendar.MINUTE, 0);
        day.set(Calendar.SECOND, 0);
        day.set(Calendar.MILLISECOND, 0);
        day.add(Calendar.DATE, days);
        return day.getTimeInMillis();
    }

    /** A moment in any time zone: 2027-01-02T05:00:00+01:00. 0 when it is something else. */
    private static long time(String iso) {
        if (!iso.matches("\\d{4}-\\d\\d-\\d\\d[T ]\\d\\d:\\d\\d.*")) {
            return 0;
        }
        String rest = iso.substring(16).replaceFirst("^:\\d\\d", "").replaceFirst("^\\.\\d+", "");
        SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd HH:mm" + (rest.isEmpty() ? "" : "Z"),
                Locale.ROOT);
        try {
            return f.parse(iso.substring(0, 10) + " " + iso.substring(11, 16)
                    + (rest.equals("Z") ? "+0000" : rest.replace(":", ""))).getTime();
        } catch (java.text.ParseException e) {
            return 0;
        }
    }

    /** For a sensor that only knows the price of now: asks Nord Pool, or else the history. */
    private void loadPrices(final int mine) {
        final String id = energy.get("price");
        final String wanted = id + midnight(0);
        if (id == null || pricesOf.equals(id)) {
            return; // Nothing to show, or the sensor itself has them.
        }
        if (!isNordPool(id)) {
            loadPriceHistory(mine, id);
            return;
        }
        if (pricesOf.equals(wanted)) {
            return; // They do not change during the day.
        }
        client.send(Account.json("type", "config/entity_registry/get", "entity_id", id),
                new HaClient.Reply() {
            @Override
            void onResult(JSONObject entity) {
                if (mine != round) {
                    return;
                }
                if (!entity.optString("platform").equals("nordpool")) {
                    loadPriceHistory(mine, id);
                    return;
                }
                String day = new SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).format(new Date());
                client.send(Account.json("type", "call_service", "domain", "nordpool",
                        "service", "get_prices_for_date", "return_response", true, "service_data",
                        Account.json("config_entry", entity.optString("config_entry_id"), "date", day)),
                        new HaClient.Reply() {
                    @Override
                    void onResult(JSONObject result) {
                        if (mine == round) {
                            nordPool(result.optJSONObject("response"), id, wanted);
                        }
                    }

                    @Override
                    void onError(String code, String message) {
                        loadPriceHistory(mine, id);
                    }
                });
            }

            @Override
            void onError(String code, String message) {
                loadPriceHistory(mine, id);
            }
        });
    }

    private void nordPool(JSONObject areas, String id, String wanted) {
        String area = "";
        for (Iterator<String> i = keys(areas); i.hasNext(); ) {
            String one = i.next();
            if (area.isEmpty() || id.contains("_" + one.toLowerCase(Locale.ROOT) + "_")) {
                area = one;
            }
        }
        JSONArray list = areas == null ? null : areas.optJSONArray(area);
        if (list == null || list.length() == 0) {
            return;
        }
        prices = new JSONArray();
        for (int i = 0; i < list.length(); i++) {
            JSONObject one = list.optJSONObject(i); // The price is for a MWh.
            add(prices, time(one.optString("start")), one.optDouble("price") / 1000);
        }
        pricesOf = wanted;
        changed.run();
    }

    private void loadPriceHistory(final int mine, final String id) {
        client.send(Account.json("type", "history/history_during_period", "start_time", iso(midnight(0)),
                "entity_ids", new JSONArray().put(id), "significant_changes_only", false,
                "minimal_response", true, "no_attributes", true), new HaClient.Reply() {
            @Override
            void onResult(JSONObject result) {
                JSONArray states = result.optJSONArray(id);
                if (mine != round || states == null || pricesOf.equals(id)) {
                    return;
                }
                JSONArray found = new JSONArray();
                for (int i = 0; i < states.length(); i++) {
                    JSONObject s = states.optJSONObject(i);
                    double value = number(s.optString("s"));
                    if (!Double.isNaN(value)) {
                        add(found, Math.round(s.optDouble("lc", s.optDouble("lu", 0)) * 1000),
                                perKwh(id, value));
                    }
                }
                prices = found;
                changed.run();
            }
        });
    }

    private double perKwh(String id, double price) {
        String unit = units.get(id);
        return unit != null && unit.toLowerCase(Locale.ROOT).endsWith("/mwh") ? price / 1000 : price;
    }

    private void loadStatistics(final int mine) {
        loadPrices(mine);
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
        if (energy.containsKey("forecast")) {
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

    /** Hears every change from now on. Returns the number of the connection. */
    private int follow(final int mine, List<String> ids) {
        if (ids.isEmpty()) {
            return 0;
        }
        return client.send(Account.json("type", "subscribe_entities",
                "entity_ids", new JSONArray(ids)), new HaClient.Reply() {
            @Override
            void onEvent(JSONObject event) {
                if (mine != round) {
                    return;
                }
                JSONObject all = event.optJSONObject("a");
                for (Iterator<String> i = keys(all); i.hasNext(); ) {
                    String id = i.next();
                    live(id, all.optJSONObject(id), false);
                }
                JSONObject some = event.optJSONObject("c");
                for (Iterator<String> i = keys(some); i.hasNext(); ) {
                    String id = i.next();
                    live(id, some.optJSONObject(id).optJSONObject("+"), true);
                }
                changed.run();
            }
        });
    }

    private static Iterator<String> keys(JSONObject o) {
        return (o == null ? new JSONObject() : o).keys();
    }

    /** News about one entity. A change is from this moment, whatever the clock of the server says. */
    private void live(String id, JSONObject now, boolean change) {
        if (now == null) {
            return;
        }
        JSONObject attributes = now.optJSONObject("a");
        if (energy.containsValue(id)) {
            // A car that sleeps is often unavailable. Then the last known level still counts.
            boolean level = id.equals(energy.get("car")) || id.equals(energy.get("battery"));
            if (now.has("s") && !(level && missing(now.optString("s")))) {
                values.put(id, now.optString("s"));
            }
            if (attributes != null && attributes.has("unit_of_measurement")) {
                units.put(id, attributes.optString("unit_of_measurement"));
            }
            if (attributes != null && id.equals(energy.get("price"))) {
                JSONArray list = priceList(attributes);
                if (list.length() > 0) {
                    prices = new JSONArray();
                    for (int i = 0; i < list.length(); i++) {
                        JSONArray one = list.optJSONArray(i);
                        add(prices, one.optLong(0), perKwh(id, one.optDouble(1)));
                    }
                    pricesOf = id;
                }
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
        set(t, state, attributes, change || at <= 0 ? System.currentTimeMillis() : Math.round(at), true);
        t.live = true;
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
        for (Track t : ringed()) {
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
                Account.put(now, e.getKey(), watt ? value / 1000
                        : e.getKey().equals("price") ? perKwh(e.getValue(), value) : value);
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
                "energy", now, "prices", prices, "price_unit", priceUnit(), "stats", stats, "forecast", hours, "events", events,
                "no_energy", options.optBoolean("no_energy"));
    }

    /** What a kWh is paid in, like "€" or "c€". */
    private String priceUnit() {
        String unit = units.get(String.valueOf(energy.get("price")));
        return unit == null ? "" : unit.replaceFirst("/.*", "").replace("EUR", "€").trim();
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
        settle(new Runnable() {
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
                    } else if (isPrice(e)) {
                        sensors.put(Account.json("id", e.id, "n", e.name, "k", "price"));
                    } else if (e.domain.equals("sensor") && isBattery(e)) {
                        sensors.put(Account.json("id", e.id, "n", e.name, "k", "battery"));
                    }
                }
                done.ready(Account.json("sensors", sensors, "calendars", calendars,
                        "energy", options.has("energy") ? options.optJSONObject("energy") : new JSONObject(),
                        "found", options.optBoolean("found"), "looked", options.optInt("looked", 1),
                        "starting", starting));
            }
        });
    }

    /** Forgets the sensors for energy, and looks for them once more. */
    public void findAgain(final Choices done) {
        options.remove("energy");
        options.remove("found");
        loadEntities(new Runnable() {
            @Override
            public void run() {
                choices(new Choices() {
                    @Override
                    public void ready(JSONObject lists) {
                        done.ready(lists);
                        if (client.isConnected()) {
                            start();
                        }
                    }
                });
            }
        });
    }

    /** Keeps the sensors that were found. */
    public interface Store {
        void energy(JSONObject chosen);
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
