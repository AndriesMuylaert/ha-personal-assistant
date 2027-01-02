package be.sm08p.assistant.core;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * Talks to Home Assistant's own MCP server. It gives the devices that are exposed to Assist and
 * switches them. Never call this on the main thread.
 */
public final class Mcp {
    /** The "Model Context Protocol Server" integration is not set up. */
    public static final class NotInstalledException extends IOException {
        NotInstalledException() {
            super("The MCP server is not set up in Home Assistant");
        }
    }

    private final Account account;
    private String path = "/api/mcp/assist";
    private String contextTool;
    private String onTool;
    private String offTool;
    private final java.util.Map<String, String> tools = new java.util.HashMap<String, String>();
    private int id;

    public Mcp(Account account) {
        this.account = account;
    }

    private JSONObject call(String method, JSONObject params) throws IOException {
        JSONObject request = Account.json("jsonrpc", "2.0", "id", ++id, "method", method,
                "params", params);
        JSONObject answer;
        try {
            answer = Http.post(account.url() + path, account.accessToken(), request);
        } catch (Http.StatusException e) {
            if (e.status != 404) {
                throw e;
            }
            if (path.equals("/api/mcp")) {
                path = "/api/mcp/assist";
                throw new NotInstalledException();
            }
            path = "/api/mcp"; // Home Assistant versions with a single address.
            return call(method, params);
        }
        if (answer.has("error")) {
            throw new IOException(answer.optJSONObject("error").optString("message"));
        }
        JSONObject result = answer.optJSONObject("result");
        return result == null ? new JSONObject() : result;
    }

    /** Newer versions put a prefix before the names, like homeassistant__GetLiveContext. */
    private void findTools() throws IOException {
        if (contextTool != null) {
            return;
        }
        JSONArray list = call("tools/list", new JSONObject()).optJSONArray("tools");
        for (int i = 0; list != null && i < list.length(); i++) {
            String name = list.optJSONObject(i).optString("name");
            tools.put(name.substring(name.lastIndexOf("__") < 0 ? 0 : name.lastIndexOf("__") + 2), name);
            if (name.endsWith("GetLiveContext")) {
                contextTool = name;
            } else if (name.endsWith("HassTurnOn")) {
                onTool = name;
            } else if (name.endsWith("HassTurnOff")) {
                offTool = name;
            }
        }
    }

    private String tool(String name, JSONObject arguments) throws IOException {
        JSONObject result = call("tools/call", Account.json("name", name, "arguments", arguments));
        JSONArray content = result.optJSONArray("content");
        String text = content == null || content.length() == 0 ? ""
                : content.optJSONObject(0).optString("text");
        if (result.optBoolean("isError")) {
            throw new IOException(text);
        }
        return text;
    }

    /** The devices that are exposed to Assist. */
    public synchronized List<Tile> tiles() throws IOException {
        findTools();
        if (contextTool == null) {
            return new ArrayList<Tile>();
        }
        String text = tool(contextTool, new JSONObject());
        try {
            text = new JSONObject(text).optString("result");
        } catch (JSONException ignored) {
            // Already plain text.
        }
        return parse(text);
    }

    public synchronized void turn(Tile tile, boolean on) throws IOException {
        findTools();
        String name = on ? onTool : offTool;
        if (tile.domain.equals("media_player")) {
            name = tools.get(on ? "HassMediaUnpause" : "HassMediaPause");
        } else if (tile.domain.equals("vacuum")) {
            name = tools.get(on ? "HassVacuumStart" : "HassVacuumReturnToBase");
        }
        if (name == null) {
            throw new IOException("Home Assistant does not offer this");
        }
        JSONObject target = Account.json("name", tile.name);
        if (name.equals(onTool) || name.equals(offTool)) {
            Account.put(target, "domain", new JSONArray().put(tile.domain));
        }
        tool(name, target);
    }

    /** Reads the list that starts each device with "- names:". */
    static List<Tile> parse(String text) {
        List<Tile> tiles = new ArrayList<Tile>();
        String name = null;
        String domain = null;
        String state = null;
        String names = "";
        String areas = "";
        for (String line : (text + "\n- end:").split("\n")) {
            if (line.startsWith("- ")) {
                if (name != null && domain != null && state != null) {
                    Tile tile = new Tile(name, domain, state, null);
                    tile.names = names.toLowerCase().split(", ");
                    tile.areas = areas.toLowerCase().split(", ");
                    tiles.add(tile);
                }
                name = domain = state = null;
                names = areas = "";
                line = "  " + line.substring(2);
            }
            if (line.startsWith("  names:")) {
                name = names = value(line);
                int comma = name.indexOf(", "); // The rest are aliases.
                name = comma > 0 ? name.substring(0, comma) : name;
            } else if (line.startsWith("  domain:")) {
                domain = value(line);
            } else if (line.startsWith("  state:")) {
                state = value(line);
            } else if (line.startsWith("  areas:")) {
                areas = value(line);
            }
        }
        return tiles;
    }

    private static String value(String line) {
        String v = line.substring(line.indexOf(':') + 1).trim();
        if (v.length() > 1 && (v.charAt(0) == '\'' || v.charAt(0) == '"')
                && v.charAt(v.length() - 1) == v.charAt(0)) {
            boolean single = v.charAt(0) == '\'';
            v = v.substring(1, v.length() - 1);
            v = single ? v.replace("''", "'") : v.replace("\\\"", "\"");
        }
        return v;
    }
}
