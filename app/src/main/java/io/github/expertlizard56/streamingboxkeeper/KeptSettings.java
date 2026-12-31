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
 * A setting that couldn't be read (null) is never put back, never remembered over and never written blank. One the box
 * says is unset ("") was reset, not chosen: what's remembered stays remembered.
 *
 * The apps the person turned off (APPS_OFF, "pm disable-user") and other apps' accessibility services (HELPERS) are
 * kept the same way, as sets: after a firmware update, any remembered one that's missing goes back; one the person
 * changed stays changed. Apps the firmware itself keeps off (enabled=2) aren't the person's choice and aren't
 * remembered.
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
    /** The other apps' services in enabled_accessibility_services (a launcher's button helper), comma-separated. */
    static final String HELPERS = "helpers";
    /** settings global encoded_surround_output, and the formats picked by hand for its Manual (sorted) */
    static final String SOUND = "sound";
    static final String SOUND_FORMATS = "soundFormats";
    /** settings global device_name */
    static final String BOX_NAME = "boxName";
    /** settings secure voice_recognition_service; not while Google Assistant is switched off here (Assistant has it) */
    static final String VOICE = "voice";
    /** settings secure location_mode */
    static final String LOCATION = "location";
    /** settings global wifi_scan_always_enabled, ble_scan_always_enabled: looking around with Wi-Fi or Bluetooth off */
    static final String WIFI_SCAN = "wifiScan";
    static final String BLUETOOTH_SCAN = "bluetoothScan";
    /** settings global captive_portal_mode */
    static final String INTERNET_CHECK = "internetCheck";
    /** settings global ota_disable_automatic_update: 1 is off */
    static final String AUTO_UPDATE = "autoUpdate";
    /** In the order the screen shows them; keep.rs has the same list. */
    static final String[] ALL = {FRAME_RATE, HDR, SOUND, SOUND_FORMATS, SCREENSAVER, HOME, BOX_NAME, REMOTE_HELPER,
        HELPERS, VOICE, LOCATION, WIFI_SCAN, BLUETOOTH_SCAN, INTERNET_CHECK, AUTO_UPDATE, APPS_OFF};

    /** Whether it's a comma-separated set, whose members are kept one by one. */
    static boolean isSet(String key) {
        return APPS_OFF.equals(key) || HELPERS.equals(key);
    }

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
     * Reads KeepSettings' one shell call ("name=value" lines). Gives the fingerprint under "fp" and the watched settings
     * by their keys: "" for one that's unset, and nothing for one that couldn't be read.
     */
    static Map<String, String> parse(String out, String pkg) {
        Map<String, String> found = new LinkedHashMap<>();
        for (String[] r : Core.records(Core.keepParse(out == null ? "" : out, pkg))) {
            if (r.length == 2) found.put(r[0], r[1]);
        }
        return found;
    }

    /** The value in plain words, with apps by their names (from KeepNames). */
    static String shown(android.content.Context context, String key, String value) {
        if (value.isEmpty()) return isSet(key) ? "None" : "Not set";
        switch (key) {
            case FRAME_RATE: return word(value, "Never", "Only when it's seamless", "Always");
            // 0 is "not supported".
            case HDR: return word(value, "Not supported", "Matches the video", "Chosen by the box", "Always one format");
            case SOUND: return word(value, "Auto", "Stereo only", "Always surround", "Picked by hand");
            case SOUND_FORMATS: return formats(value);
            case REMOTE_HELPER: return "on".equals(value) ? "On" : "Off";
            case LOCATION: return "0".equals(value) ? "Off" : "On";
            case WIFI_SCAN: case BLUETOOTH_SCAN: case INTERNET_CHECK: return word(value, "Off", "On");
            case AUTO_UPDATE: return word(value, "On", "Off");
            case HOME: case VOICE: return KeepNames.app(context, value);
            case SCREENSAVER: case HELPERS: return KeepNames.parts(context, value);
            case APPS_OFF: return KeepNames.apps(context, value);
            default: return value;
        }
    }

    /** The word for a small number; the number itself when it's one we don't know. */
    private static String word(String value, String... words) {
        for (int i = 0; i < words.length; i++) if (String.valueOf(i).equals(value)) return words[i];
        return value;
    }

    /** Android's numbers for surround formats (AudioFormat.ENCODING_...). */
    private static String formats(String value) {
        java.util.List<String> names = new java.util.ArrayList<>();
        for (String f : set(value)) {
            switch (f) {
                case "5": names.add("Dolby Digital"); break;
                case "6": names.add("Dolby Digital Plus"); break;
                case "7": names.add("DTS"); break;
                case "8": names.add("DTS-HD"); break;
                case "14": names.add("Dolby TrueHD"); break;
                case "17": names.add("Dolby AC-4"); break;
                case "18": names.add("Dolby Atmos"); break;
                default: names.add("format " + f);
            }
        }
        return String.join(", ", names);
    }

    /** The setting's name in words, for the screen. */
    static String label(String key) {
        switch (key) {
            case FRAME_RATE: return "Match frame rate";
            case HDR: return "HDR output";
            case SOUND: return "Surround sound";
            case SOUND_FORMATS: return "Surround formats";
            case BOX_NAME: return "Box name";
            case HELPERS: return "Other button helpers";
            case VOICE: return "Voice typing";
            case LOCATION: return "Location";
            case WIFI_SCAN: return "Wi-Fi scanning while off";
            case BLUETOOTH_SCAN: return "Bluetooth scanning while off";
            case INTERNET_CHECK: return "Internet check";
            case AUTO_UPDATE: return "Automatic system updates";
            case SCREENSAVER: return "Screen saver";
            case HOME: return "Home screen";
            case REMOTE_HELPER: return "TV remote helper";
            case APPS_OFF: return "Apps you turned off";
            default: return key;
        }
    }
}
