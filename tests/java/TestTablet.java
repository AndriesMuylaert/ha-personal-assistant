import be.sm08p.assistant.core.Account;
import be.sm08p.assistant.core.Assistant;
import be.sm08p.assistant.core.Home;
import be.sm08p.assistant.core.Loop;
import be.sm08p.assistant.core.Tile;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/** The app without Android: reads commands from stdin, prints what the tablet does as JSON. */
public class TestTablet {
    static final Map<String, String> SAVED = new HashMap<String, String>();
    static final ScheduledExecutorService THREAD = Executors.newSingleThreadScheduledExecutor();
    static Assistant assistant;
    static String last = "";
    static int length = 200;

    static synchronized void print(Object... pairs) throws RuntimeException {
        try {
            JSONObject o = new JSONObject();
            for (int i = 0; i < pairs.length; i += 2) {
                o.put((String) pairs[i], pairs[i + 1]);
            }
            System.out.println(o);
            System.out.flush();
        } catch (org.json.JSONException e) {
            throw new RuntimeException(e);
        }
    }

    static JSONObject json(String text) {
        try {
            return new JSONObject(text);
        } catch (org.json.JSONException e) {
            throw new RuntimeException(e);
        }
    }

    public static void main(String[] args) throws Exception {
        Account account = new Account(new Account.Store() {
            public String get(String key) {
                return SAVED.get(key);
            }

            public void put(String key, String value) {
                SAVED.put(key, value);
            }
        });
        Loop loop = new Loop() {
            public void post(Runnable task) {
                postDelayed(task, 0);
            }

            public void postDelayed(final Runnable task, long ms) {
                THREAD.schedule(new Runnable() {
                    public void run() {
                        try {
                            task.run();
                        } catch (Throwable t) {
                            print("crash", t.toString() + Arrays.toString(t.getStackTrace()));
                        }
                    }
                }, ms, TimeUnit.MILLISECONDS);
            }
        };
        Assistant.Device device = new Assistant.Device() {
            public void changed() {
                JSONArray tiles = new JSONArray();
                for (Tile t : assistant.tiles) {
                    tiles.put(t.name + "=" + t.state);
                }
                JSONArray timers = new JSONArray();
                for (Assistant.Timer t : assistant.timers) {
                    timers.put(t.name + ":" + (t.ringing ? "ringing" : "" + t.secondsLeft()));
                }
                String now = assistant.phase + assistant.heard + assistant.answer + assistant.problem
                        + tiles + timers + assistant.isSatellite() + assistant.isConnected();
                if (!now.equals(last)) {
                    last = now;
                    print("phase", assistant.phase.toString(), "heard", assistant.heard,
                            "answer", assistant.answer, "problem", assistant.problem.toString(),
                            "tiles", tiles, "timers", timers, "satellite", assistant.isSatellite(),
                            "connected", assistant.isConnected(), "mcp", !assistant.mcpMissing);
                }
            }

            public void chime(boolean start) {
                print("chime", start);
            }

            public void play(List<String> urls, final Runnable done) {
                print("play", new JSONArray(urls));
                THREAD.schedule(done, length, TimeUnit.MILLISECONDS);
            }

            public void homeChanged() {
                print("home", assistant.home.snapshot());
            }

            public void log(String message) {
                print("log", message);
            }

            public void stopPlaying() {
                print("stop", true);
            }

            public void alarm(boolean on) {
                if (on) {
                    print("alarm", true);
                }
            }

            public void settings(Boolean muted, int volume, List<String> wakeWords) {
                print("settings", String.valueOf(muted) + "," + volume + "," + wakeWords);
            }
        };
        final Assistant.Info info = new Assistant.Info();
        info.id = "test-tablet-1";
        info.name = "Hall tablet";
        info.version = "1.0.0";
        info.wakeWords = Arrays.asList(new String[] {"hey_jarvis", "Hey Jarvis"},
                new String[] {"hey_home", "Hey Home"},
                new String[] {"okay_nabu", "Okay Nabu"}, new String[] {"hey_mycroft", "Hey Mycroft"});
        info.active = Arrays.asList("hey_jarvis", "hey_home");
        info.volume = 80;
        assistant = new Assistant(account, loop, device, info);
        assistant.home.store = new Home.Store() {
            public void energy(JSONObject chosen) {
                print("stored", chosen);
            }
        };

        BufferedReader in = new BufferedReader(new InputStreamReader(System.in));
        String line;
        while ((line = in.readLine()) != null) {
            final String[] w = line.split(" ", 4);
            if (w[0].equals("login")) {
                print("login", account.login(w[1], w[2], w[3]).toString());
            } else if (w[0].equals("token")) {
                print("login", account.useToken(w[1], w[2]));
            } else if (w[0].equals("save")) {
                SAVED.put(w[1], w[2]);
            } else if (w[0].equals("logout")) {
                account.logout();
                print("logout", !account.loggedIn());
            } else if (w[0].equals("start")) {
                assistant.start();
            } else if (w[0].equals("wake")) {
                assistant.wake(line.length() > 5 ? line.substring(5) : null);
            } else if (w[0].equals("audio")) {
                short[] s = new short[1600];
                Arrays.fill(s, Short.parseShort(w[1]));
                assistant.audio(s, s.length);
            } else {
                final String command = line;
                loop.post(new Runnable() {
                    public void run() {
                        if (w[0].equals("length")) {
                            length = Integer.parseInt(w[1]);
                        } else if (w[0].equals("home")) {
                            assistant.home.use(json(command.substring(5)));
                        } else if (w[0].equals("choices")) {
                            assistant.home.loadEntities(new Runnable() {
                                public void run() {
                                    assistant.home.choices(new Home.Choices() {
                                        public void ready(JSONObject lists) {
                                            print("choices", lists);
                                        }
                                    });
                                }
                            });
                        } else if (w[0].equals("find")) {
                            assistant.home.findAgain(new Home.Choices() {
                                public void ready(JSONObject lists) {
                                    print("choices", lists);
                                }
                            });
                        } else if (w[0].equals("count")) {
                            assistant.countDevices(new Home.Choices() {
                                public void ready(JSONObject counts) {
                                    print("counted", counts);
                                }
                            });
                        } else if (w[0].equals("domains")) {
                            info.domains = Arrays.asList(w[1].split(","));
                            info.showAll = true;
                        } else if (w[0].equals("ask")) {
                            assistant.ask(command.substring(4));
                        } else if (w[0].equals("open")) {
                            assistant.open();
                        } else if (w[0].equals("finish")) {
                            assistant.finishSentence();
                        } else if (w[0].equals("close")) {
                            assistant.close();
                        } else if (w[0].equals("dismiss")) {
                            assistant.stopAlarm();
                        } else if (w[0].equals("toggle")) {
                            assistant.toggle(assistant.tiles.get(Integer.parseInt(w[1])));
                        } else if (w[0].equals("mute")) {
                            assistant.settingsChanged(true, 40, Arrays.asList("hey_home"));
                        }
                    }
                });
            }
        }
        System.exit(0);
    }
}
