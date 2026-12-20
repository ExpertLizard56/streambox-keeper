package io.github.expertlizard56.streamingboxkeeper;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeSet;

/**
 * The decision half of Keep my settings (KeepSettings does the reading and writing); the deciding and reading are
 * in the Rust core (core/src/keep.rs).
 *
 * The box's own values are what's kept; nothing is built in. Each check reads the firmware's fingerprint
 * (ro.build.fingerprint) and the watched settings:
 *  - same fingerprint as remembered (or nothing remembered yet): the values read now become the remembered ones, since
 *    a change made on the box is the person's own choice;
 *  - a different fingerprint (a firmware update): every watched setting that differs from what's remembered gets the
 *    remembered value back, then the new fingerprint is remembered.
 * A setting that couldn't be read (null) is never put back, never remembered over and never written blank.
 *
 * The apps the person turned off (APPS_OFF, "pm disable-user") are kept the same way, as a set: after a firmware
 * update, any remembered one that's on again is turned off again; one the person turns back on stays on. Apps the
 * firmware itself keeps off (enabled=2) aren't the person's choice and aren't remembered.
 */
final class KeptSettings {

    /** settings secure match_content_frame_rate */
    static final String FRAME_RATE = "frameRate";
    /** settings global hdr_conversion_mode: only read at boot, so a put-back value takes effect at the next restart. */
    static final String HDR = "hdr";
    /** settings secure screensaver_components */
    static final String SCREENSAVER = "screensaver";
    /** The Home app (cmd package resolve-activity for the HOME intent). */
    static final String HOME = "home";
    /** StreamBox Keeper's own TV remote in enabled_accessibility_services: "on" or "off"; other services aren't ours. */
    static final String REMOTE_HELPER = "remoteHelper";
    /** The apps the person turned off (enabled=3 for user 0), comma-separated and sorted; "" for none. */
    static final String APPS_OFF = "appsOff";
    static final String[] ALL = {FRAME_RATE, HDR, SCREENSAVER, HOME, REMOTE_HELPER, APPS_OFF};

    private KeptSettings() {
    }

    /** What one check decided. */
    static final class Decision {
        /** The values to remember from now on. */
        final Map<String, String> remember;
        /** The settings to put back, with their remembered values; empty unless the firmware changed. */
        final Map<String, String> putBack;
        /** The fingerprint to remember. */
        final String fingerprint;

        Decision(Map<String, String> remember, Map<String, String> putBack, String fingerprint) {
            this.remember = remember;
            this.putBack = putBack;
            this.fingerprint = fingerprint;
        }
    }

    /**
     * Compares what's remembered with what was read now. Returns null when the fingerprint couldn't be read: without
     * it a firmware update can't be told from the person's own change, so nothing is done.
     */
    static Decision decide(String rememberedFingerprint, Map<String, String> remembered, String fingerprint,
            Map<String, String> now) {
        String d = Core.keepDecide(rememberedFingerprint, Core.records(remembered), fingerprint, Core.records(now));
        if (d == null) return null;
        Map<String, String> remember = new LinkedHashMap<>();
        Map<String, String> putBack = new LinkedHashMap<>();
        for (String[] r : Core.records(d)) {
            if (r.length == 3) ("p".equals(r[0]) ? putBack : remember).put(r[1], r[2]);
        }
        return new Decision(remember, putBack, fingerprint);
    }

    /** A comma-separated list as a sorted set; empty for null or "". */
    static TreeSet<String> set(String list) {
        TreeSet<String> out = new TreeSet<>();
        if (list == null) return out;
        for (String p : list.split(",")) {
            if (!p.trim().isEmpty()) out.add(p.trim());
        }
        return out;
    }

    static String join(Iterable<String> names) {
        return String.join(",", names);
    }

    /** "on" when the accessibility list has this app's own service in it, else "off"; null when the list wasn't read. */
    static String helperState(String services, String pkg) {
        return services == null ? null : Core.keepHelperState(services, pkg);
    }

    /**
     * The accessibility list with this app's own service added (on) or taken out (off), every other service kept as
     * it was, in its place.
     */
    static String withHelper(String services, String pkg, String service, boolean on) {
        return Core.keepWithHelper(services == null ? "" : services, pkg, service, on);
    }

    /**
     * Reads KeepSettings' one shell call: lines "fp=", "frame=", "hdr=", "saver=", "a11y=", "home=", "off=". Gives the
     * fingerprint under "fp" and the watched settings by their keys; a value that's empty or "null" (unset, or the read
     * failed) is left out, so it's never written back blank.
     */
    static Map<String, String> parse(String out, String pkg) {
        Map<String, String> found = new LinkedHashMap<>();
        for (String[] r : Core.records(Core.keepParse(out == null ? "" : out, pkg))) {
            if (r.length == 2) found.put(r[0], r[1]);
        }
        return found;
    }

    /** The remembered value as the screen shows it: the apps turned off as a count, the rest as they are. */
    static String shown(String key, String value) {
        if (!APPS_OFF.equals(key)) return value;
        int n = set(value).size();
        return n == 0 ? "none" : n + (n == 1 ? " app" : " apps");
    }


    /** The setting's name in words, for the screen. */
    static String label(String key) {
        switch (key) {
            case FRAME_RATE: return "Match frame rate";
            case HDR: return "HDR output";
            case SCREENSAVER: return "Screen saver";
            case HOME: return "Home screen";
            case REMOTE_HELPER: return "TV remote helper";
            case APPS_OFF: return "Apps you turned off";
            default: return key;
        }
    }
}
