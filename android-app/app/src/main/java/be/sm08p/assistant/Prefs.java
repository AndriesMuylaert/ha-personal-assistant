package be.sm08p.assistant;

import android.content.Context;
import android.content.SharedPreferences;

import be.sm08p.assistant.core.Home;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import be.sm08p.assistant.core.Account;

/** Everything the app remembers between restarts. */
final class Prefs implements Account.Store {
    /** The wake words in the app: file name in assets/wake, and what you say. */
    static final String[][] WAKE_WORDS = {{"hey_jarvis", "Hey Jarvis"}, {"hey_home", "Hey Home"},
            {"okay_nabu", "Okay Nabu"}, {"hey_mycroft", "Hey Mycroft"}};

    /** Calendars start empty: everyone in the room can read a tablet on the wall. */
    private static final String DEFAULT_UI = "{\"look\":0,\"saver\":false,\"mins\":5,\"mcp\":true,"
            + "\"domains\":[\"light\",\"switch\",\"input_boolean\",\"media_player\",\"camera\","
            + "\"group\",\"cover\",\"fan\"],\"rings\":[\"light\",\"media\",\"heat\",\"motion\"],"
            + "\"rain\":true,\"busy\":1,\"no_energy\":false,\"energy\":{},\"calendars\":[],"
            + "\"privacy\":0,\"ledc\":{\"listening\":\"cyan\",\"thinking\":\"magenta\","
            + "\"speaking\":\"blue\",\"alert\":\"red\"}}";

    final SharedPreferences prefs;

    Prefs(Context context) {
        prefs = context.getSharedPreferences("assistant", Context.MODE_PRIVATE);
        if (!prefs.contains("id")) {
            prefs.edit().putString("id", UUID.randomUUID().toString()).apply();
        }
    }

    /** The login: address and tokens. */
    @Override
    public String get(String key) {
        return prefs.getString("login_" + key, null);
    }

    @Override
    public void put(String key, String value) {
        prefs.edit().putString("login_" + key, value).commit();
    }

    String id() {
        return prefs.getString("id", "");
    }

    String name() {
        return prefs.getString("name", "SM08P tablet");
    }

    void setName(String name) {
        prefs.edit().putString("name", name).apply();
    }

    boolean muted() {
        return prefs.getBoolean("muted", false);
    }

    void setMuted(boolean muted) {
        prefs.edit().putBoolean("muted", muted).apply();
    }

    int volume() {
        return prefs.getInt("volume", 80);
    }

    void setVolume(int volume) {
        prefs.edit().putInt("volume", volume).apply();
    }

    List<String> activeWakeWords() {
        List<String> active = new ArrayList<String>();
        for (String[] w : WAKE_WORDS) {
            if (prefs.getBoolean("word_" + w[0], true)) {
                active.add(w[0]);
            }
        }
        return active;
    }

    void setActiveWakeWords(List<String> active) {
        SharedPreferences.Editor edit = prefs.edit();
        for (String[] w : WAKE_WORDS) {
            edit.putBoolean("word_" + w[0], active.contains(w[0]));
        }
        edit.apply();
    }

    /** 0 is strict, 1 is normal, 2 is eager. */
    int sensitivity() {
        return prefs.getInt("sensitivity", 1);
    }

    void setSensitivity(int value) {
        prefs.edit().putInt("sensitivity", value).apply();
    }

    boolean chime() {
        return prefs.getBoolean("chime", true);
    }

    void setChime(boolean on) {
        prefs.edit().putBoolean("chime", on).apply();
    }

    boolean button() {
        return prefs.getBoolean("button", true);
    }

    void setButton(boolean on) {
        prefs.edit().putBoolean("button", on).apply();
    }

    /** The look and the background, as the configuration page keeps them. */
    JSONObject ui() {
        try {
            return new JSONObject(prefs.getString("ui", DEFAULT_UI));
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
    }

    /** The page can be older than the sensors that were found in the meantime. */
    void setUi(JSONObject ui) {
        JSONObject old = ui();
        if (old.optBoolean("found") && (!ui.optBoolean("found")
                || ui.optInt("looked", 1) < old.optInt("looked", 1))) {
            keepEnergy(ui, old.optJSONObject("energy"), old.optInt("looked", 1));
        }
        prefs.edit().putString("ui", ui.toString()).apply();
    }

    private static void keepEnergy(JSONObject ui, JSONObject energy, int looked) {
        try {
            ui.put("energy", energy).put("found", true).put("looked", looked);
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
    }

    /** The sensors that the energy view shows. Nothing else decides about that. */
    void setEnergy(JSONObject energy) {
        JSONObject ui = ui();
        keepEnergy(ui, energy, Home.LOOKED);
        prefs.edit().putString("ui", ui.toString()).apply();
    }

    void forgetEnergy() {
        JSONObject ui = ui();
        ui.remove("energy");
        ui.remove("found");
        prefs.edit().putString("ui", ui.toString()).apply();
    }

    /** What happens after a while without a touch, see Rest. Before version 2.2 it was yes or no. */
    int rest() {
        JSONObject ui = ui();
        return ui.optInt("rest", ui.optBoolean("saver") ? 1 : 0);
    }

    /** True for the avatar, false for the Siri look. */
    boolean avatar() {
        return ui().optInt("look") == 0;
    }

    /** Access key of the SM08P LED Bridge app, or empty. */
    String ledKey() {
        return prefs.getString("led_key", "");
    }

    void setLedKey(String key) {
        prefs.edit().putString("led_key", key).apply();
    }
}
