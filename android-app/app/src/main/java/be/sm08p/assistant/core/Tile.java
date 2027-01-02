package be.sm08p.assistant.core;

import java.util.Arrays;
import java.util.List;

/** One device on the screen. */
public final class Tile {
    private static final List<String> SWITCHABLE =
            Arrays.asList("light", "switch", "fan", "input_boolean",
            "cover", "group", "media_player", "scene", "vacuum");

    public final String name;
    public final String domain;
    /** Null when the tile came through MCP, which only knows names. */
    public final String entityId;
    public String state;
    /** What the device and its rooms are called, in small letters. Empty when not known. */
    String[] names = {};
    String[] areas = {};
    public boolean busy;

    Tile(String name, String domain, String state, String entityId) {
        this.name = name;
        this.domain = domain;
        this.state = state;
        this.entityId = entityId;
    }

    public boolean isOn() {
        return state.equals("on") || state.equals("open") || state.equals("playing")
                || state.equals("cleaning");
    }

    /** Locks, alarms and the like are only shown: one wrong tap should not open a door. */
    public boolean canToggle() {
        return SWITCHABLE.contains(domain) && !state.equals("unavailable");
    }
}
