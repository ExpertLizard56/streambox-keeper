package io.github.expertlizard56.streamingboxkeeper;

import java.util.ArrayList;
import java.util.List;

/**
 * The decision half of Back on Wi-Fi after a drop (Check does the work): plain Java, so it's unit tested.
 *
 * While the box is offline, every 5-minute check first asks for a Wi-Fi scan (a minute). If that doesn't bring it
 * back, it steps up, only on a box whose network is Wi-Fi (last online on a wlan interface; one last online on
 * Ethernet, or never seen online, only gets the scan):
 *  - about 10 minutes offline: Wi-Fi off and on, and again every 30 minutes while still offline;
 *  - about 30 minutes offline: a quiet restart, at most once per outage and never within 6 hours of the last one, so a
 *    router that's down for hours never restarts the box over and over. Check skips it while the TV is on.
 * It also keeps the drops of the last 7 days (when each ended and how long it lasted) and words them.
 */
final class WifiDrops {

    enum Step { SCAN, WIFI_OFF_ON, RESTART }

    static final long MINUTE_MS = 60 * 1000L;
    static final long HOUR_MS = 60 * MINUTE_MS;
    /** "About 10 minutes": two failed rounds, with a little room for a late alarm. */
    static final long WIFI_OFF_ON_AFTER_MS = 9 * MINUTE_MS;
    static final long WIFI_OFF_ON_EVERY_MS = 30 * MINUTE_MS;
    static final long RESTART_AFTER_MS = 29 * MINUTE_MS;
    static final long RESTART_GAP_MS = 6 * HOUR_MS;
    static final long WEEK_MS = 7 * 24 * HOUR_MS;

    /** What fixed a drop, in words. */
    static final String BY_SCAN = "scan";
    static final String BY_WIFI_OFF_ON = "Wi-Fi off and on";
    static final String BY_RESTART = "restart";
    static final String BY_ITSELF = "came back by itself";

    private WifiDrops() {
    }

    /**
     * The step after a scan that didn't bring the box back.
     *
     * @param offlineMs     how long this outage has lasted
     * @param wifiOffOnAt   when Wi-Fi was last turned off and on in this outage, 0 if not yet
     * @param restarted     whether this outage already had its restart
     * @param lastRestartAt the last restart this app made (for any reason), 0 if none
     * @param lastNetwork   the interface the box was last online on ("wlan", "eth"), null if never seen
     * @param mayRestart    false while the TV is on
     */
    static Step next(long offlineMs, long wifiOffOnAt, boolean restarted, long lastRestartAt, String lastNetwork,
                     long now, boolean mayRestart) {
        if (!"wlan".equals(lastNetwork)) return Step.SCAN;
        // A clock that went back (no network time after a restart) counts as a recent restart, never as a long-ago one.
        boolean restartedLately = lastRestartAt > 0 && (now < lastRestartAt || now - lastRestartAt < RESTART_GAP_MS);
        if (offlineMs >= RESTART_AFTER_MS && mayRestart && !restarted && !restartedLately) return Step.RESTART;
        if (offlineMs >= WIFI_OFF_ON_AFTER_MS
                && (wifiOffOnAt == 0 || now < wifiOffOnAt || now - wifiOffOnAt >= WIFI_OFF_ON_EVERY_MS)) {
            return Step.WIFI_OFF_ON;
        }
        return Step.SCAN;
    }

    /** The drop log ("ended:lasted" in ms, comma-separated) with this one added and those over a week old dropped. */
    static String add(String log, long endedAt, long lastedMs) {
        List<long[]> drops = parse(log, endedAt);
        drops.add(new long[] {endedAt, Math.max(0, lastedMs)});
        StringBuilder out = new StringBuilder();
        for (long[] d : drops) {
            if (out.length() > 0) out.append(',');
            out.append(d[0]).append(':').append(d[1]);
        }
        return out.toString();
    }

    /** "2 drops this week, longest 40 min"; empty when there was none in the last 7 days. */
    static String week(String log, long now) {
        List<long[]> drops = parse(log, now);
        if (drops.isEmpty()) return "";
        long longest = 0;
        for (long[] d : drops) longest = Math.max(longest, d[1]);
        return drops.size() + (drops.size() == 1 ? " drop" : " drops") + " this week, longest " + duration(longest);
    }

    /** The Wi-Fi rejoin line: "Back after 12 min (Wi-Fi off and on); 2 drops this week, longest 40 min". */
    static String words(long lastedMs, String fixedBy, String log, long now) {
        String week = week(log, now);
        return "Back after " + duration(lastedMs) + " (" + fixedBy + ")" + (week.isEmpty() ? "" : "; " + week);
    }

    /** "40 s", "12 min", "2 h 5 min". */
    static String duration(long ms) {
        long seconds = Math.max(0, ms) / 1000;
        if (seconds < 60) return seconds + " s";
        long minutes = seconds / 60;
        if (minutes < 60) return minutes + " min";
        return minutes / 60 + " h" + (minutes % 60 == 0 ? "" : " " + minutes % 60 + " min");
    }

    /** The drops that ended in the 7 days before now; unreadable entries are skipped. */
    private static List<long[]> parse(String log, long now) {
        List<long[]> out = new ArrayList<>();
        if (log == null || log.isEmpty()) return out;
        for (String entry : log.split(",")) {
            String[] parts = entry.split(":");
            if (parts.length != 2) continue;
            try {
                long ended = Long.parseLong(parts[0].trim());
                long lasted = Long.parseLong(parts[1].trim());
                if (ended <= now && now - ended < WEEK_MS) out.add(new long[] {ended, lasted});
            } catch (NumberFormatException e) {
                // skipped
            }
        }
        return out;
    }
}
