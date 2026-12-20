package io.github.expertlizard56.streamingboxkeeper;

import java.io.IOException;

/**
 * The Rust core (core/ in this repo, libkeeper_core.so): the box's own ADB and a Fire TV's, Keep my settings' and
 * Back on Wi-Fi's decisions, and the readers for what the box's commands print. Lists come back as text: a line each,
 * fields split by tabs.
 */
final class Core {

    static {
        System.loadLibrary("keeper_core");
    }

    private Core() {
    }

    // --- ADB: every call gives up after its time limit; a failure is an IOException with the reason ---

    /** A shell command's output, through ADB at host:port with the key in keyDir (made there when missing). */
    static native String adbShell(String keyDir, String host, int port, String command, int timeoutMs)
            throws IOException;

    /** Copies the APK over and installs it over the installed app (pm install -r); pm's answer. */
    static native String adbInstall(String keyDir, String host, int port, String apk, int timeoutMs)
            throws IOException;

    static native void adbPush(String keyDir, String host, int port, String local, String remote, int mode,
            int timeoutMs) throws IOException;

    /** Opens a stream that stays open ("shell:" or "shell:command"); its handle, for the calls below. */
    static native long adbOpen(String keyDir, String host, int port, String service, int timeoutMs)
            throws IOException;

    /** The stream's next line; waits for it; null once the stream has ended (or was closed from another thread). */
    static native String adbReadLine(long stream);

    static native void adbWrite(long stream, String text) throws IOException;

    static native void adbClose(long stream);

    // --- Keep my settings ---

    /** "key\tvalue" lines. */
    static native String keepParse(String read, String pkg);

    /** "r\tkey\tvalue" lines to remember and "p\tkey\tvalue" lines to put back; null when nothing's decided. */
    static native String keepDecide(String rememberedFingerprint, String remembered, String fingerprint, String now);

    static native String keepHelperState(String services, String pkg);

    static native String keepWithHelper(String services, String pkg, String service, boolean on);

    // --- Back on Wi-Fi after a drop ---

    /** WifiDrops.Step's ordinal. */
    static native int dropsNext(long offlineMs, long wifiOffOnAtMs, boolean restarted, long lastRestartAt,
            String lastNetwork, long now, boolean mayRestart);

    static native long dropsNextCheck(long elapsed);

    static native String dropsAdd(String log, long endedAt, long lastedMs);

    static native String dropsWeek(String log, long now);

    static native String dropsWords(long lastedMs, String fixedBy, String log, long now);

    static native String dropsDuration(long ms);

    // --- what the box prints ---

    /** "installed\tdisabled\ttts\tvoice", the first three 1 or 0. */
    static native String assistant(String read);

    /** Power, Volume, Input and the star button, each "=value" or empty; null when it can't be read. */
    static native String remoteSetup(String dump);

    /** Null when it can't tell, "" when every remote is fine, else the name of one that isn't. */
    static native String remoteMic(String dump);

    static native boolean inUse(String report, String pkg, int uid, boolean asleep);

    /** The index of the release file for this box among the names (one a line), or -1. */
    static native int apkFor(String names, String abis);

    /** The first run of numbers in each, like 31.0 vs v30.5: negative, zero or positive. */
    static native int compare(String a, String b);

    /** Text records as lines of fields. */
    static String[][] records(String text) {
        if (text == null || text.isEmpty()) return new String[0][];
        String[] lines = text.split("\n");
        String[][] out = new String[lines.length][];
        for (int i = 0; i < lines.length; i++) out[i] = lines[i].split("\t", -1);
        return out;
    }

    /** A map as "key\tvalue" lines. */
    static String records(java.util.Map<String, String> values) {
        StringBuilder out = new StringBuilder();
        for (java.util.Map.Entry<String, String> e : values.entrySet()) {
            if (e.getValue() == null) continue;
            out.append(field(e.getKey())).append('\t').append(field(e.getValue())).append('\n');
        }
        return out.toString();
    }

    private static String field(String s) {
        return s.replace('\t', ' ').replace('\n', ' ').replace('\r', ' ');
    }
}
