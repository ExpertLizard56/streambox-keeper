package io.github.expertlizard56.streamingboxkeeper;

/**
 * The decision half of Back on Wi-Fi after a drop (Check does the work); the steps and the drop log are in the Rust
 * core (core/src/drops.rs), the Outage stays here.
 *
 * While the box is offline, every 5-minute check first asks for a Wi-Fi scan (a minute). If that doesn't bring it
 * back, it steps up, only on a box whose network is Wi-Fi (last online on a wlan interface; one last online on
 * Ethernet, or never seen online, only gets the scan):
 *  - about 10 minutes offline: Wi-Fi off and on, and again every 30 minutes while still offline;
 *  - about 30 minutes offline: a quiet restart, at most once per outage and never within 6 hours of the last one, so a
 *    router that's down for hours never restarts the box over and over. Check skips it while the TV is on.
 * How long an outage has lasted is counted on the time since boot, never the wall clock (Outage): a box has no battery
 * clock, so after a restart its clock can be days behind until network time sets it.
 * It also keeps the drops of the last 7 days (when each ended and how long it lasted) and words them.
 */
final class WifiDrops {

    enum Step { SCAN, WIFI_OFF_ON, RESTART }

    static final long MINUTE_MS = 60 * 1000L;
    /** A box that's online within this long of booting was starting up, not dropped. */
    static final long START_UP_MS = 3 * MINUTE_MS;

    /** What fixed a drop, in words. */
    static final String BY_SCAN = "scan";
    static final String BY_WIFI_OFF_ON = "Wi-Fi off and on";
    static final String BY_RESTART = "restart";
    static final String BY_ITSELF = "came back by itself";

    private WifiDrops() {
    }

    /**
     * An open outage and how its length is counted: what earlier boots built up, plus the time since boot
     * (SystemClock.elapsedRealtime) from where it counts in this one. Time the box was switched off isn't known, so it
     * isn't counted.
     */
    static final class Outage {
        /** The boot it was last seen in (Settings.Global.BOOT_COUNT). */
        final int boot;
        /** The time since boot it counts from in that boot; 0 (the boot's start) when it was open before that boot. */
        final long from;
        /** What earlier boots built up, in ms. */
        final long earlier;
        /** The length when it was last saved: what a restart after that carries over. */
        final long soFar;

        Outage(int boot, long from, long earlier, long soFar) {
            this.boot = boot;
            this.from = from;
            this.earlier = earlier;
            this.soFar = soFar;
        }

        /** One found now, already this old (0, except in a test). */
        static Outage open(int boot, long elapsed, long age) {
            return new Outage(boot, elapsed, age, age);
        }

        /** The same outage seen now: after a restart it goes on from the last saved length and this boot's start. */
        Outage seen(int bootNow, long elapsed) {
            // Less time since boot than it counts from is a restart too, should the boot count not say so.
            Outage now = bootNow == boot && elapsed >= from ? this : new Outage(bootNow, 0, soFar, soFar);
            return new Outage(now.boot, now.from, now.earlier, now.earlier + elapsed - now.from);
        }

        /** Whether it may be just the box starting up: not open before this boot, and the boot is under 3 minutes old. */
        boolean startUp(long elapsed) {
            return from > 0 && earlier == 0 && elapsed < START_UP_MS;
        }
    }

    /**
     * When to check next, as time since boot: in 5 minutes, but just after a boot already 15 s before the start-up time
     * is over. A box online only after the first check's scan (or while Android had the app frozen, which it does to an
     * app in the background 10 s after a broadcast) is then still seen in time to tell a start-up from a drop.
     */
    static long nextCheck(long elapsed) {
        return Core.dropsNextCheck(elapsed);
    }

    /**
     * The step after a scan that didn't bring the box back.
     *
     * @param offlineMs     how long this outage has lasted
     * @param wifiOffOnAtMs how long it had lasted when Wi-Fi was last turned off and on in it, 0 if not yet
     * @param restarted     whether this outage already had its restart
     * @param lastRestartAt the last restart this app made (for any reason), 0 if none
     * @param lastNetwork   the interface the box was last online on ("wlan", "eth"), null if never seen
     * @param now           the wall clock, only for the 6 hours between restarts
     * @param mayRestart    false while the TV is on
     */
    static Step next(long offlineMs, long wifiOffOnAtMs, boolean restarted, long lastRestartAt, String lastNetwork,
                     long now, boolean mayRestart) {
        return Step.values()[Core.dropsNext(offlineMs, wifiOffOnAtMs, restarted, lastRestartAt,
                lastNetwork == null ? "" : lastNetwork, now, mayRestart)];
    }

    /** The drop log ("ended:lasted" in ms, comma-separated) with this one added and those over a week old dropped. */
    static String add(String log, long endedAt, long lastedMs) {
        return Core.dropsAdd(log == null ? "" : log, endedAt, lastedMs);
    }

    /** "2 drops this week, longest 40 min"; empty when there was none in the last 7 days. */
    static String week(String log, long now) {
        return Core.dropsWeek(log == null ? "" : log, now);
    }

    /** The Wi-Fi rejoin line: "Back after 12 min (Wi-Fi off and on); 2 drops this week, longest 40 min". */
    static String words(long lastedMs, String fixedBy, String log, long now) {
        return Core.dropsWords(lastedMs, fixedBy, log == null ? "" : log, now);
    }

    /** "40 s", "12 min", "2 h 5 min". */
    static String duration(long ms) {
        return Core.dropsDuration(ms);
    }

}
