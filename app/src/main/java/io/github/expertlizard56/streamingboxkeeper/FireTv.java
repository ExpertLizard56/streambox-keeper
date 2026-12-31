package io.github.expertlizard56.streamingboxkeeper;

import android.content.Context;
import android.view.KeyEvent;
import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * An Amazon Fire TV smart TV, through its network debugging (ADB on port 5555). The first connection asks on the TV
 * to allow this box; answer Always allow. A small loop on the TV reports what it shows whenever its event log says that
 * changed (WATCH). Keys go
 * into the TV's virtual keyboard as real presses and releases, so a held arrow repeats on the TV like its own remote.
 * Inputs switch with the TV's own HDMI keys, pressed by FireKeys: a small program the box copies to the TV and keeps
 * running for the connection (streambox-keeper/firekeys), as the TV's own `input keyevent` takes ~0.9 s to start for
 * every key (Nov 8: box from the TV's home screen in 1.5 s, most of it that start). If it isn't running, `input
 * keyevent` still does it.
 */
final class FireTv implements Tv {

    /**
     * Prints "S|<wakefulness>|<HDMI hardware shown, or empty>|<resumed activity>" when any of them changes, and "P" at
     * least every 4 seconds so a connection that died without closing (the box's Wi-Fi dropped) shows up as silence.
     * It looks only when the TV's event log says something changed (an app or input opened, the screen on or off), once
     * more 1.5 s later (the HDMI input shows in tv_input a moment after its activity), and every 20 s in case an event
     * was missed. It used to look every 0.4 s: each look is three dumpsys calls, ~0.3 s of CPU on this TV while it shows
     * an HDMI input, and `dumpsys activity` holds the window manager's lock, so the TV's own menus and remote lagged
     * (Dec 6, AFTTIFF43: about 40% of a core, all the time the TV remote was on).
     */
    private static final String WATCH = "exec 2>/dev/null; l=; c(){"
            + " w=$(dumpsys power | grep -m1 -o 'mWakefulness=[A-Za-z]*');"
            + " a=$(dumpsys activity activities | grep -m1 mResumedActivity);"
            + " h=; case \"$a\" in *PassthroughPlayer*) h=$(dumpsys tv_input"
            + " | grep -o 'HDMIInputService/HW[0-9]*, pkg=[^}]*}, mCallback: android' | head -1 | grep -o 'HW[0-9]*');; esac;"
            + " s=\"$w|$h|$a\"; [ \"$s\" != \"$l\" ] && echo \"S|$s\" && l=$s; };"
            + " c; logcat -b events -T 1 -s am_set_resumed_activity am_new_intent screen_toggled power_sleep_requested"
            + " | { t=4; i=0; while :; do"
            + " if read -t $t x; then while read -t 0.3 x; do :; done; c; t=1.5; i=0;"
            + " else i=$((i+1)); if [ $t != 4 ] || [ $i -ge 5 ]; then c; i=0; fi; t=4; fi;"
            + " echo P || break; done; pkill -P $$ logcat; }";
    private static final Pattern HDMI_STATE = Pattern.compile("HDMIInputService/(HW[0-9]+): info: .*?; state: ([0-9])");

    /** How long opening a connection, a stream or a one-off command may take. */
    private static final int OPEN_MS = 15_000;
    private final String host;
    private final String boxInput;
    private final String keyDir;
    private final ExecutorService sender = Executors.newSingleThreadExecutor();
    /** The ADB streams (Core handles, 0 when not open): the watch loop's, a shell keys are typed into, FireKeys'. */
    private volatile long watching;
    private volatile long keys;
    /** FireKeys' stdin while it runs on the TV: one Android key code a line. 0 while it isn't running. */
    private volatile long fastKeys;
    private volatile boolean connected;
    private static final String FAST_KEYS_ON_TV = "/data/local/tmp/boxkeeper-keys.dex";
    private final File fastKeysHere;
    /**
     * A sleeping TV never hears that the box closed its connections, and a program there that only waits for keys then
     * stays for good (Dec 31: 37 of them after one night, ~280 MB on a TV with 1.5 GB). So whatever runs on the TV says
     * something every 10 s: on a closed connection the box's side refuses that, and the TV ends the program. WATCH
     * and FireKeys do it themselves; this line does it for the key shell.
     */
    private static final String STILL_THERE = "while sleep 10 && echo; do :; done &\n";
    /** Closes FireKeys left behind by 0.1.20 and older, which didn't do that. The $ keeps today's ("... live") running. */
    private static final String END_OLD_KEYS = "pkill -f 'app_process / FireKey[s]$'";
    private volatile String keyDevice;
    /** Last report from the TV, or null while there is no connection. */
    private volatile String state;
    /** When the TV was last heard from (or a connection attempt began). */
    private volatile long heard;
    private Thread watcher;
    private volatile long answered;
    private volatile boolean closed;

    FireTv(Context context, TvConfig config) {
        host = config.address;
        boxInput = config.input;
        keyDir = SelfAdb.keyDir(context);
        fastKeysHere = new File(context.getFilesDir(), "firekeys.dex");
        try (java.io.InputStream in = context.getAssets().open("firekeys.dex");
                java.io.FileOutputStream out = new java.io.FileOutputStream(fastKeysHere)) {
            Streams.copy(in, out);
        } catch (Exception ignored) {
            // Without it the TV's own input keyevent switches inputs, just slower.
        }
        watcher = new Thread(this::watch, "fire-tv");
        watcher.setDaemon(true);
        watcher.start();
        Thread watchdog = new Thread(this::watchdog, "fire-tv-watchdog");
        watchdog.setDaemon(true);
        watchdog.start();
    }

    /** Stays connected for good: on any failure it waits a little and connects again. */
    private void watch() {
        while (!closed) {
            try {
                heard = System.currentTimeMillis();
                connect();
                long stream = Core.adbOpen(keyDir, host, 5555, "shell:" + WATCH, OPEN_MS);
                watching = stream;
                for (String line; (line = Core.adbReadLine(stream)) != null; ) {
                    heard = System.currentTimeMillis();
                    answered = heard;
                    if (line.startsWith("S|")) state = line;
                }
            } catch (Exception ignored) {
            }
            disconnect();
            try {
                Thread.sleep(5000);
            } catch (InterruptedException ignored) {
                // A late interrupt from the watchdog: just connect again.
            }
        }
    }

    /**
     * A read on a connection that died without closing never returns. After 15 seconds without a word from the TV, the
     * streams are closed (which ends the read) and watch() connects again.
     */
    private void watchdog() {
        while (!closed) {
            try {
                Thread.sleep(5000);
            } catch (InterruptedException e) {
                return;
            }
            if (connected && System.currentTimeMillis() - heard > 15000) {
                disconnect();
                watcher.interrupt();
            }
        }
    }

    private synchronized void connect() throws Exception {
        keyDevice = run("for d in /dev/input/event*; do getevent -p $d 2>/dev/null | grep -q amzkeyboard && echo $d; done")
                .trim();
        run(END_OLD_KEYS);
        keys = Core.adbOpen(keyDir, host, 5555, "shell:", OPEN_MS);
        Core.adbWrite(keys, STILL_THERE);
        connected = true;
        startFastKeys();
    }

    /** Copies FireKeys to the TV and starts it; if that fails, inputs switch the slower way. */
    private void startFastKeys() {
        long stream = 0;
        try {
            Core.adbPush(keyDir, host, 5555, fastKeysHere.getPath(), FAST_KEYS_ON_TV, 0644, OPEN_MS);
            stream = Core.adbOpen(keyDir, host, 5555,
                    "shell:CLASSPATH=" + FAST_KEYS_ON_TV + " exec app_process / FireKeys live", OPEN_MS);
            // "live" tells it from the ones END_OLD_KEYS closes.
            if ("ready".equals(Core.adbReadLine(stream))) {
                fastKeys = stream;
                return;
            }
        } catch (Exception ignored) {
        }
        if (stream != 0) Core.adbClose(stream);
    }

    private synchronized void disconnect() {
        state = null;
        connected = false;
        for (long stream : new long[] {watching, keys, fastKeys}) {
            if (stream != 0) Core.adbClose(stream);
        }
        watching = 0;
        keys = 0;
        fastKeys = 0;
    }

    @Override
    public long lastAnswered() {
        return answered;
    }

    @Override
    public void close() {
        closed = true;
        disconnect();
        watcher.interrupt();
    }

    /** A one-off command's output. */
    private String run(String command) throws Exception {
        return Core.adbShell(keyDir, host, 5555, command, OPEN_MS);
    }

    /** Awake or Dreaming (its screensaver) is on; Asleep or Dozing is standby. */
    @Override
    public Boolean isOn() {
        String s = state;
        if (s == null) return null;
        String[] parts = s.split("\\|", 4);
        if (parts.length < 4) return null;
        return parts[1].endsWith("=Awake") || parts[1].endsWith("=Dreaming");
    }

    @Override
    public String showing() {
        String s = state;
        if (s == null) return null;
        String[] parts = s.split("\\|", 4);
        if (parts.length < 4 || !parts[1].endsWith("=Awake")) return null;
        if (parts[2].isEmpty()) return HOME;
        return parts[2].equals(boxInput) ? BOX : parts[2];
    }

    /** The Linux key the TV's virtual keyboard maps to the same Android key, or 0. */
    private static int linuxKey(int keyCode) {
        switch (keyCode) {
            case KeyEvent.KEYCODE_DPAD_UP: return 103;
            case KeyEvent.KEYCODE_DPAD_DOWN: return 108;
            case KeyEvent.KEYCODE_DPAD_LEFT: return 105;
            case KeyEvent.KEYCODE_DPAD_RIGHT: return 106;
            case KeyEvent.KEYCODE_DPAD_CENTER:
            case KeyEvent.KEYCODE_ENTER: return 353;
            case KeyEvent.KEYCODE_BACK: return 158;
            case KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE:
            case KeyEvent.KEYCODE_MEDIA_PLAY:
            case KeyEvent.KEYCODE_MEDIA_PAUSE: return 164;
            case KeyEvent.KEYCODE_MEDIA_REWIND: return 168;
            case KeyEvent.KEYCODE_MEDIA_FAST_FORWARD: return 208;
            case KeyEvent.KEYCODE_MENU: return 139;
            // The remote's channel buttons: antenna TV on the Fire TV itself (amzkeyboard has both, Nov 8).
            case KeyEvent.KEYCODE_CHANNEL_UP: return 402;
            case KeyEvent.KEYCODE_CHANNEL_DOWN: return 403;
            default: return 0;
        }
    }

    @Override
    public boolean handles(int keyCode) {
        return linuxKey(keyCode) != 0;
    }

    @Override
    public void key(int keyCode, boolean down) {
        sendKey(linuxKey(keyCode), down);
    }

    private void sendKey(int code, boolean down) {
        String dev = keyDevice;
        if (code == 0 || dev == null || dev.isEmpty()) return;
        type("sendevent " + dev + " 1 " + code + (down ? " 1" : " 0") + "; sendevent " + dev + " 0 0 0");
    }

    private void type(String line) {
        sender.execute(() -> {
            long k = keys;
            if (k == 0) return;
            try {
                Core.adbWrite(k, line + "\n");
            } catch (Exception ignored) {
            }
        });
    }

    /** KEYCODE_WAKEUP and KEYCODE_SLEEP: they set the power, never toggle it. */
    @Override
    public void power(boolean on) {
        type("input keyevent " + (on ? 224 : 223));
    }

    private static final Pattern LEVEL = Pattern.compile("volume is ([0-9]+)");
    private static final Pattern ACTIVITY = Pattern.compile("^\\s*([A-Za-z0-9_.]+)/([A-Za-z0-9_.$]+)\\s*$", Pattern.MULTILINE);

    /** The media volume (what reaches the TV's speakers or its optical out), 0 to 100 on this TV. */
    @Override
    public int volumeLevel() {
        try {
            Matcher m = LEVEL.matcher(run("media volume --stream 3 --get"));
            return m.find() ? Integer.parseInt(m.group(1)) : -1;
        } catch (Exception e) {
            return -1;
        }
    }

    @Override
    public boolean setVolume(int level) {
        try {
            run("media volume --stream 3 --set " + Math.max(0, Math.min(100, level)));
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    /** The apps on the TV's home screen, as package/activity. */
    @Override
    public List<String[]> apps() {
        List<String[]> items = new ArrayList<>();
        try {
            Matcher m = ACTIVITY.matcher(run("cmd package query-activities --brief -a android.intent.action.MAIN"
                    + " -c android.intent.category.LEANBACK_LAUNCHER"));
            while (m.find()) {
                String pkg = m.group(1);
                if (pkg.contains("troubleshooting")) continue;
                String act = m.group(2).startsWith(".") ? pkg + m.group(2) : m.group(2);
                items.add(new String[] {pkg + "/" + act, appName(pkg)});
            }
        } catch (Exception ignored) {
        }
        return items;
    }

    private static String appName(String pkg) {
        if (pkg.equals("com.amazon.firebat")) return "Prime Video";
        if (pkg.equals("com.disney.disneyplus")) return "Disney+";
        if (pkg.equals("com.netflix.ninja")) return "Netflix";
        if (pkg.equals("com.amazon.firetv.youtube")) return "YouTube";
        String[] parts = pkg.split("\\.");
        String last = parts[parts.length - 1];
        return last.isEmpty() ? pkg : Character.toUpperCase(last.charAt(0)) + last.substring(1);
    }

    @Override
    public void launch(String id) {
        sender.execute(() -> {
            try {
                run("am start -n " + id);
            } catch (Exception ignored) {
            }
        });
    }

    @Override
    public boolean text(String text) {
        String arg = "'" + text.replace(" ", "%s").replace("'", "'\\''") + "'";
        sender.execute(() -> {
            try {
                run("input text " + arg);
            } catch (Exception ignored) {
            }
        });
        return true;
    }

    /** Display & Sounds, where the picture mode and the rest of the picture are. */
    @Override
    public boolean picture() {
        sender.execute(() -> {
            try {
                run("am start -a android.settings.DISPLAY_SETTINGS");
            } catch (Exception ignored) {
            }
        });
        return true;
    }

    @Override
    public void volume(String which) {
        type("input keyevent " + ("up".equals(which) ? 24 : "down".equals(which) ? 25 : 164));
    }

    @Override
    public List<String[]> inputs() {
        List<String[]> items = new ArrayList<>();
        try {
            if (connected) {
                // Connected HDMI inputs (state 0), in port order; the box's always.
                Matcher m = HDMI_STATE.matcher(run("dumpsys tv_input | grep HDMIInputService/HW"));
                List<String> hw = new ArrayList<>();
                while (m.find()) {
                    if ((m.group(2).equals("0") || m.group(1).equals(boxInput)) && !hw.contains(m.group(1))) {
                        hw.add(m.group(1));
                    }
                }
                hw.sort((a, b) -> Integer.parseInt(a.substring(2)) - Integer.parseInt(b.substring(2)));
                for (String id : hw) {
                    items.add(new String[] {id.equals(boxInput) ? BOX : id, id.equals(boxInput) ? "This box" : "HDMI " + port(id)});
                }
            }
        } catch (Exception ignored) {
        }
        if (items.isEmpty()) items.add(new String[] {BOX, "This box"});
        items.add(new String[] {HOME, "Fire TV Home"});
        return items;
    }

    /** HW4 is HDMI 1 on this TV. */
    private static int port(String hw) {
        return Integer.parseInt(hw.substring(2)) - 3;
    }

    @Override
    public void switchTo(String id) {
        if (HOME.equals(id)) {
            sendKey(172, true);
            sendKey(172, false);
            return;
        }
        String hw = BOX.equals(id) ? boxInput : id;
        // KEYCODE_TV_INPUT_HDMI_1 is 243.
        int code = 242 + port(hw);
        sender.execute(() -> {
            long fast = fastKeys;
            try {
                if (fast != 0) {
                    Core.adbWrite(fast, code + "\n");
                    return;
                }
            } catch (Exception e) {
                fastKeys = 0;
            }
            long k = keys;
            if (k == 0) return;
            try {
                Core.adbWrite(k, "input keyevent " + code + "\n");
            } catch (Exception ignored) {
            }
        });
    }
}
