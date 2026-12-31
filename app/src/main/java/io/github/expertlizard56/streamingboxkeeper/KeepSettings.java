package io.github.expertlizard56.streamingboxkeeper;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

/**
 * Keep my settings (Features.KEEP_SETTINGS, off until turned on): puts back box settings a firmware update reset, and
 * leaves the person's own changes alone. KeptSettings lists what's watched and decides; this reads (one shell call) and
 * writes through the box's own ADB (SelfAdb), at each Check and when the switch goes on. hdr_conversion_mode is read
 * only at boot: the box isn't restarted for it, the screen says it takes effect at the next restart.
 *
 * Without a firmware update a change can't be told from the person's own, so it stands and is remembered, but what it
 * was before is kept for 30 days ("was.<key>"): Put back now offers those, and does only what the person picks.
 */
final class KeepSettings {

    private static final String TAG = "BoxKeeper";
    private static final long OFFER_MS = 30L * 24 * 60 * 60 * 1000;
    private static final String A11Y = "settings get secure enabled_accessibility_services";
    private static final String READ = "echo fp=$(getprop ro.build.fingerprint)"
            + "; echo frame=$(settings get secure match_content_frame_rate)"
            + "; echo hdr=$(settings get global hdr_conversion_mode)"
            + "; echo sound=$(settings get global encoded_surround_output)"
            + "; echo formats=$(settings get global encoded_surround_output_enabled_formats)"
            + "; echo saver=$(settings get secure screensaver_components)"
            + "; echo boxName=\"$(settings get global device_name)\""
            + "; echo voice=$(settings get secure voice_recognition_service)"
            + "; echo location=$(settings get secure location_mode)"
            + "; echo wifiScan=$(settings get global wifi_scan_always_enabled)"
            + "; echo bluetoothScan=$(settings get global ble_scan_always_enabled)"
            + "; echo internetCheck=$(settings get global captive_portal_mode)"
            + "; echo autoUpdate=$(settings get global ota_disable_automatic_update)"
            + "; echo a11y=$(" + A11Y + ")"
            + "; echo home=$(cmd package resolve-activity --brief -a android.intent.action.MAIN"
            + " -c android.intent.category.HOME | tail -n 1)"
            // The apps turned off by a person (enabled=3), not the ones the firmware keeps off (enabled=2). No "off="
            // line at all if the list couldn't be read, so a failed read never looks like "none turned off".
            + "; d=$(pm list packages -d) && echo off=$(for p in $(echo \"$d\" | cut -d: -f2); do"
            + " dumpsys package $p 2>/dev/null | grep -m1 'User 0:' | grep -q 'enabled=3' && printf '%s,' $p; done)";

    /** A setting Put back now can put back. */
    static final class Offer {
        final String key;
        /** What it was, and is put back to; for a set, only the ones missing now. */
        final String was;
        /** What it is now; "" when unset. */
        final String now;
        /** When it was seen to change; 0 for one that's unset. */
        final long at;

        Offer(String key, String was, String now, long at) {
            this.key = key;
            this.was = was;
            this.now = now;
            this.at = at;
        }
    }

    private KeepSettings() {
    }

    /** The switch just went on: forget anything from before, and remember the box as it is now. Blocks. */
    static synchronized void start(Context context) {
        SharedPreferences.Editor e = prefs(context).edit().remove("keep.fp");
        for (String key : KeptSettings.ALL) e.remove("keep." + key).remove("was." + key).remove("was.at." + key);
        e.apply();
        run(context);
    }

    /**
     * One check: remember, or put back after a firmware update. Returns the settings as they are afterwards; null when
     * they couldn't be read. Blocks; call off the main thread.
     */
    static synchronized Map<String, String> run(Context context) {
        SharedPreferences prefs = prefs(context);
        Map<String, String> read = read(context);
        if (read == null) return null;
        Map<String, String> before = remembered(context);
        String fingerprint = read.remove("fp");
        if (Features.on(context, Features.ASSISTANT)) before.remove(KeptSettings.VOICE);
        KeptSettings.Decision d = KeptSettings.decide(prefs.getString("keep.fp", null), before,
                fingerprint == null ? "" : fingerprint, read);
        if (d == null) return null;
        SharedPreferences.Editor e = prefs.edit().putString("keep.fp", d.fingerprint);
        long now = System.currentTimeMillis();
        if (d.putBack.isEmpty()) {
            for (String key : KeptSettings.ALL) noteChange(prefs, e, key, before.get(key), d.remember.get(key), now);
        }
        StringBuilder done = new StringBuilder();
        for (Map.Entry<String, String> back : d.putBack.entrySet()) {
            String key = back.getKey();
            String went = write(context, key, back.getValue());
            if (went == null) continue;
            if (KeptSettings.isSet(key)) {
                // One that's gone from the box is forgotten.
                TreeSet<String> keep = KeptSettings.set(read.get(key));
                keep.addAll(KeptSettings.set(went));
                d.remember.put(key, KeptSettings.join(keep));
                if (went.isEmpty()) continue;
            }
            add(done, context, key, went);
        }
        remember(e, d.remember);
        e.apply();
        if (done.length() > 0) {
            Log.i(TAG, "after a firmware update: " + done);
            Jobs.note(prefs, "lastSettingsFix", done.toString());
        }
        return d.putBack.isEmpty() ? read : read(context);
    }

    /** Keeps what a setting was before it changed; forgets it once the setting is back. */
    private static void noteChange(SharedPreferences prefs, SharedPreferences.Editor e, String key, String before,
            String after, long now) {
        if (before == null || after == null || before.equals(after)) return;
        String was = before;
        if (KeptSettings.isSet(key)) {
            TreeSet<String> lost = KeptSettings.set(before);
            if (now - prefs.getLong("was.at." + key, 0) < OFFER_MS) {
                lost.addAll(KeptSettings.set(prefs.getString("was." + key, "")));
            }
            lost.removeAll(KeptSettings.set(after));
            was = KeptSettings.join(lost);
        } else if (after.equals(prefs.getString("was." + key, null))) {
            was = "";
        }
        if (was.isEmpty()) e.remove("was." + key).remove("was.at." + key);
        else e.putString("was." + key, was).putLong("was.at." + key, now);
    }

    /** What Put back now can do, looked up now; null when the box couldn't be read. Blocks. */
    static synchronized List<Offer> offers(Context context) {
        Map<String, String> now = run(context);
        if (now == null) return null;
        SharedPreferences prefs = prefs(context);
        Map<String, String> kept = remembered(context);
        long time = System.currentTimeMillis();
        List<Offer> all = new ArrayList<>();
        for (String key : KeptSettings.ALL) {
            String is = now.get(key);
            if (is == null) continue;
            if (is.isEmpty() && !KeptSettings.isSet(key)) {
                String was = kept.get(key);
                if (was != null && !was.isEmpty()) all.add(new Offer(key, was, "", 0));
                continue;
            }
            String was = prefs.getString("was." + key, "");
            long at = prefs.getLong("was.at." + key, 0);
            if (time - at >= OFFER_MS) continue;
            if (KeptSettings.isSet(key)) {
                TreeSet<String> missing = KeptSettings.set(was);
                missing.removeAll(KeptSettings.set(is));
                missing.removeIf(p -> !KeepNames.installed(context, p));
                was = KeptSettings.join(missing);
            }
            if (!was.isEmpty() && !was.equals(is)) all.add(new Offer(key, was, is, at));
        }
        return all;
    }

    /** Puts these back, then reads the box again. Returns, in words, what went back and what didn't. Blocks. */
    static synchronized String putBack(Context context, List<Offer> picked) {
        for (Offer o : picked) write(context, o.key, o.was);
        Map<String, String> now = read(context);
        if (now == null) return "Couldn't check whether they went back";
        SharedPreferences prefs = prefs(context);
        SharedPreferences.Editor e = prefs.edit();
        StringBuilder done = new StringBuilder();
        StringBuilder not = new StringBuilder();
        for (Offer o : picked) {
            String is = now.get(o.key);
            boolean back = is != null && (KeptSettings.isSet(o.key)
                    ? KeptSettings.set(is).containsAll(KeptSettings.set(o.was)) : is.equals(o.was));
            if (!back) {
                not.append(not.length() == 0 ? "" : ", ").append(KeptSettings.label(o.key));
                continue;
            }
            e.putString("keep." + o.key, is).remove("was." + o.key).remove("was.at." + o.key);
            add(done, context, o.key, o.was);
        }
        e.apply();
        if (done.length() > 0) Jobs.note(prefs, "lastSettingsFix", done.toString());
        return not.length() == 0 ? null : "Didn't go back: " + not;
    }

    private static void add(StringBuilder done, Context context, String key, String value) {
        done.append(done.length() == 0 ? "" : "; ").append(KeptSettings.label(key)).append(": ")
                .append(KeptSettings.shown(context, key, value));
        if (KeptSettings.HDR.equals(key)) done.append(" (from the next restart)");
    }

    private static Map<String, String> read(Context context) {
        try {
            Map<String, String> read = KeptSettings.parse(SelfAdb.shell(context, READ), context.getPackageName());
            // Google Assistant's own switch looks after the voice service while it's on.
            if (Features.on(context, Features.ASSISTANT)) read.remove(KeptSettings.VOICE);
            return read;
        } catch (Exception e) {
            Log.w(TAG, "settings not read (system access?): " + e);
            return null;
        }
    }

    private static void remember(SharedPreferences.Editor e, Map<String, String> values) {
        for (String key : KeptSettings.ALL) {
            String v = values.get(key);
            if (v == null) e.remove("keep." + key);
            else e.putString("keep." + key, v);
        }
    }

    /** What's remembered now, by key, in KeptSettings.ALL's order. */
    static Map<String, String> remembered(Context context) {
        SharedPreferences prefs = prefs(context);
        Map<String, String> found = new LinkedHashMap<>();
        for (String key : KeptSettings.ALL) {
            String v = prefs.getString("keep." + key, null);
            if (v != null) found.put(key, v);
        }
        return found;
    }

    /** Writes one setting. Returns what was written, for a set only the ones that could be; null when it failed. */
    private static String write(Context context, String key, String value) {
        try {
            if (KeptSettings.HELPERS.equals(key)) return addHelpers(context, value);
            // A part of an app that's gone would leave the box without a voice service or a screen saver.
            boolean part = KeptSettings.VOICE.equals(key) || KeptSettings.SCREENSAVER.equals(key);
            if (part && !KeepNames.installed(context, value)) return null;
            String out = SelfAdb.shell(context, command(context, key, value));
            return KeptSettings.APPS_OFF.equals(key)
                    ? KeptSettings.join(KeptSettings.set(out.replace("\r", "").replace('\n', ','))) : value;
        } catch (Exception e) {
            Log.w(TAG, key + " not put back: " + e);
            return null;
        }
    }

    /** Adds these to the accessibility list, read again right before, so every other service stays as it is. */
    private static String addHelpers(Context context, String value) throws Exception {
        TreeSet<String> add = KeptSettings.set(value);
        add.removeIf(s -> !KeepNames.installed(context, s));
        if (add.isEmpty()) return "";
        String list = SelfAdb.shell(context, A11Y).trim();
        if (list.equals("null")) list = "";
        List<String> on = new ArrayList<>();
        for (String s : list.split(":")) if (!s.trim().isEmpty()) on.add(s.trim());
        for (String s : add) if (!on.contains(s)) on.add(s);
        SelfAdb.shell(context, "settings put secure enabled_accessibility_services " + quote(String.join(":", on))
                + "; settings put secure accessibility_enabled 1");
        return KeptSettings.join(add);
    }

    /** The shell command that puts one setting back. */
    private static String command(Context context, String key, String value) throws Exception {
        String v = quote(value);
        switch (key) {
            case KeptSettings.FRAME_RATE: return "settings put secure match_content_frame_rate " + v;
            case KeptSettings.HDR: return "settings put global hdr_conversion_mode " + v;
            case KeptSettings.SOUND: return "settings put global encoded_surround_output " + v;
            case KeptSettings.SOUND_FORMATS: return "settings put global encoded_surround_output_enabled_formats " + v;
            case KeptSettings.SCREENSAVER: return "settings put secure screensaver_components " + v;
            case KeptSettings.BOX_NAME: return "settings put global device_name " + v;
            case KeptSettings.VOICE: return "settings put secure voice_recognition_service " + v;
            // These two by their own commands: the setting alone doesn't tell the system.
            case KeptSettings.LOCATION: return "cmd location set-location-enabled " + !"0".equals(value);
            case KeptSettings.WIFI_SCAN: return "cmd wifi set-scan-always-available "
                    + ("0".equals(value) ? "disabled" : "enabled")
                    + "; settings put global wifi_scan_always_enabled " + v;
            case KeptSettings.BLUETOOTH_SCAN: return "settings put global ble_scan_always_enabled " + v;
            case KeptSettings.INTERNET_CHECK: return "settings put global captive_portal_mode " + v;
            case KeptSettings.AUTO_UPDATE: return "settings put global ota_disable_automatic_update " + v;
            case KeptSettings.HOME: return "cmd package set-home-activity " + v;
            case KeptSettings.REMOTE_HELPER:
                // Read again right before writing, so no other service is lost: only our own entry changes.
                boolean on = "on".equals(value);
                String pkg = context.getPackageName();
                String list = SelfAdb.shell(context, A11Y).trim();
                return "settings put secure enabled_accessibility_services "
                        + quote(KeptSettings.withHelper(list, pkg, pkg + "/.LinkService", on))
                        + (on ? "; settings put secure accessibility_enabled 1" : "");
            case KeptSettings.APPS_OFF:
                StringBuilder names = new StringBuilder();
                for (String p : KeptSettings.set(value)) names.append(' ').append(quote(p));
                // Prints each one Android turned off; an app no longer on the box just fails quietly.
                return "for p in" + names + "; do pm disable-user --user 0 \"$p\" 2>/dev/null"
                        + " | grep -q 'new state' && echo \"$p\"; done; true";
            default: throw new IllegalArgumentException(key);
        }
    }

    /** Single quotes for the shell, with any single quote inside kept. */
    private static String quote(String s) {
        return "'" + s.replace("'", "'\"'\"'") + "'";
    }

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences("keeper", Context.MODE_PRIVATE);
    }
}
