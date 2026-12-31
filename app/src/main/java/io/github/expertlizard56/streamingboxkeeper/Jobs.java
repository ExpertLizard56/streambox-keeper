package io.github.expertlizard56.streamingboxkeeper;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.PowerManager;
import android.os.SystemClock;
import android.util.Log;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Calendar;
import org.json.JSONObject;

/**
 * The box's upkeep, run from Check every 5 minutes while the box is online. Each job keeps when it last ran, and
 * anything that could be noticed only happens while the box sleeps. Each can be switched off on the app's screen
 * (Features).
 *  - App updates (off until switched on): once a day, the apps the person listed (AppSources: a GitHub page or a
 *    direct .apk link each), installed when the app isn't in use (on screen or playing sound) or the box sleeps.
 *    Android refuses one signed by anyone else.
 *  - Cleanup: once a day, the first time after 3 AM that the box has been asleep for half an hour: close the background
 *    apps (am kill-all). After days on, a box can have hundreds of MB in swap and playback stutters; this frees most of
 *    it. It counts as done only once its result is read; until then it's tried again, up to 3 times.
 *  - Restart: at most once a week, at the same hour, if swap is over 250 MB (read then, after that night's cleanup when
 *    there is one, but not depending on it) and the TV isn't on (asked over HDMI-CEC). Check's Back on Wi-Fi after a
 *    drop uses the same quiet restart. One-touch play is switched off for the restart, so the box coming back up doesn't
 *    turn the TV on, and switched back on afterwards if it was on.
 *  - Sleep when the TV is off (every check, online or not): a box can miss its TV's standby signal (it was restarting, or
 *    the TV doesn't send one) and then stay awake for days. It sleeps when the TV has said standby, and nothing has
 *    played and no button was pressed, for about 10 minutes. A TV that doesn't answer never counts as off.
 * Everything goes through SelfAdb (the box's own system), allowed once on the box.
 */
final class Jobs {

    private static final String TAG = "BoxKeeper";
    private static final int NIGHT_FROM = 3;
    private static final long ASLEEP_FOR_MS = 30 * 60 * 1000L;
    private static final long HOUR_MS = 60 * 60 * 1000L;
    private static final long DAY_MS = 24 * HOUR_MS;
    private static final long RESTART_AFTER_MS = 7 * DAY_MS;
    private static final long SWAP_MB_BEFORE_RESTART = 250;
    private static final int TIDY_TRIES = 3;
    /** The cleanup takes seconds; with no result after this long it didn't finish. */
    private static final long TIDY_TAKES_MS = 2 * 60 * 1000L;

    private Jobs() {
    }

    /** Whatever is due now. Blocks; Check calls it in the background while the box is online. */
    static void run(Context context) {
        SharedPreferences prefs = context.getSharedPreferences("keeper", Context.MODE_PRIVATE);
        long now = System.currentTimeMillis();
        boolean asleep = !context.getSystemService(PowerManager.class).isInteractive();
        restoreOneTouchPlay(context, prefs);
        if (Features.on(context, Features.APP_UPDATES)) {
            if (due(prefs, "appsCheckedAt", DAY_MS, now)) {
                SelfAdb.allowNetworkWhileAsleep(context);
                AppSources.findUpdates(context);
            }
            AppSources.installPending(context, asleep);
        }
        readTidy(context, prefs, now);
        if (!asleep || asleepFor(context, prefs) < ASLEEP_FOR_MS) return;
        long night = nightStart(now);
        if (Features.on(context, Features.CLEANUP) && prefs.getLong("swapAfterTidyAt", 0) < night) {
            if (tidyWaiting(prefs)) return;
            if (triesSince(prefs, night) < TIDY_TRIES) {
                SelfAdb.allowNetworkWhileAsleep(context);
                tidy(context, prefs, now);
                return;  // the restart waits for how it went
            }
        }
        if (Features.on(context, Features.RESTART) && prefs.getLong("restartCheckedAt", 0) < night) {
            restartIfNeeded(context, prefs, now, false);
        }
    }

    /**
     * One job now, whatever the hour or state, for testing from a computer:
     * `adb shell am broadcast -a io.github.expertlizard56.streamingboxkeeper.RUN --es job tidy|tidy-result|apps|detect|update|restart
     * -n io.github.expertlizard56.streamingboxkeeper/.TestRun` ("restart" really restarts the box). Only the system shell may send it.
     * Back on Wi-Fi after a drop: "check" runs a whole 5-minute check; "rejoin" one offline round (Check.rejoin), if the box
     * is offline; "rejoin:30" first makes the outage 30 minutes old, so the steps can be tried without waiting (from about
     * 30 minutes that can restart the box). In a debug build "offline:on" / "offline:off" make the box count as offline or
     * not (Check.testOffline), since an emulator's Ethernet can't be taken down.
     * Sleep when the TV is off: "sleep" is one round; "sleep:due" one as if the TV had already been off long enough (it
     * still has to say standby now). In a debug build "tv:1", "tv:0" and "tv:" make the TV say standby, on, or its own
     * answer again.
     */
    static void runOne(Context context, String job) {
        SharedPreferences prefs = context.getSharedPreferences("keeper", Context.MODE_PRIVATE);
        if (job != null && job.startsWith("tv:")) {
            prefs.edit().putString("testTv", job.substring("tv:".length())).apply();
            return;
        }
        if (job != null && job.startsWith("rejoin")) {
            rejoinTest(context, job);
            return;
        }
        switch (job == null ? "" : job) {
            case "tidy": tidy(context, prefs, System.currentTimeMillis()); break;
            case "tidy-result": readTidy(context, prefs, System.currentTimeMillis()); break;
            case "apps": AppSources.findUpdates(context); AppSources.installPending(context, false); break;
            case "detect": detect(context); break;
            case "update": Updater.check(context); break;
            case "restart": restartIfNeeded(context, prefs, System.currentTimeMillis(), true); break;
            case "check": Check.run(context); break;
            case "sleep": sleepWithTv(context); break;
            case "sleep:due":  // as if the TV had been off for long enough
                prefs.edit().putLong("tvOffSince", SystemClock.elapsedRealtime() - TV_OFF_FOR_MS)
                        .putInt("tvOffBoot", Check.bootCount(context)).apply();
                sleepWithTv(context);
                break;
            case "offline:on": case "offline:off":
                prefs.edit().putBoolean("testOffline", job.endsWith("on")).apply();
                Log.i(TAG, "test: counted as offline " + Check.testOffline(context));
                break;
            default: Log.w(TAG, "no job " + job);
        }
    }

    /** "rejoin" or "rejoin:<minutes>" (runOne): one offline round, the outage first made that many minutes old. */
    private static void rejoinTest(Context context, String job) {
        if (Check.connected(context)) {
            Log.i(TAG, "rejoin: the box is online; nothing to do");
            return;
        }
        int minutes = job.startsWith("rejoin:") ? Integer.parseInt(job.substring("rejoin:".length())) : 0;
        // Its own thread, like Check's: a round can take over 2 minutes, past a broadcast's 60 s.
        new Thread(() -> Check.rejoin(context, minutes), "streambox-keeper-test").start();
    }

    /**
     * The TV search as a first start would run it, without saving anything: what it finds and what it would pick, to
     * detect.txt in the app's folder (and the log). For bug reports and testing on a box that's already set up.
     */
    private static void detect(Context context) {
        SelfAdb.allowNetworkWhileAsleep(context);
        int port = TvFinder.hdmiPort(context);
        boolean onScreen = TvFinder.boxOnScreen(context);
        String hdmiName = TvFinder.tvHdmiName(context);
        java.util.List<TvFinder.Found> found = TvFinder.search(context, port, onScreen, hdmiName);
        TvFinder.Found pick = port > 0 ? TvFinder.pick(found) : null;
        StringBuilder out = new StringBuilder("HDMI port " + port + (onScreen ? ", box on screen" : ", box not on screen")
                + ", TV's HDMI name " + hdmiName);
        for (TvFinder.Found tv : found) {
            out.append("\nfound ").append(tv.kind).append(" ").append(tv.label())
                    .append(tv.showingBox ? ", showing this box" : "")
                    .append(tv.hdmiMatch == null ? "" : tv.hdmiMatch ? ", HDMI name matches" : ", HDMI name doesn't match")
                    .append(tv.notThisBox ? ", not this box's" : "");
        }
        out.append("\nwould pick: ").append(pick == null ? "nothing (the screen would ask)"
                : pick.kind + " " + pick.label() + ", input " + TvFinder.inputFor(pick.kind, port)).append("\n");
        Log.i(TAG, "detect: " + out.toString().replace("\n", "; "));
        File dir = context.getExternalFilesDir(null);
        if (dir == null) return;
        try {
            java.nio.file.Files.write(new File(dir, "detect.txt").toPath(), out.toString().getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            Log.w(TAG, "detect.txt not written: " + e);
        }
    }

    /** The last 3 AM: what ran since then has had its turn until the next one. */
    private static long nightStart(long now) {
        Calendar start = Calendar.getInstance();
        start.setTimeInMillis(now);
        if (start.get(Calendar.HOUR_OF_DAY) < NIGHT_FROM) start.add(Calendar.DAY_OF_MONTH, -1);
        start.set(Calendar.HOUR_OF_DAY, NIGHT_FROM);
        start.set(Calendar.MINUTE, 0);
        start.set(Calendar.SECOND, 0);
        start.set(Calendar.MILLISECOND, 0);
        return start.getTimeInMillis();
    }

    /**
     * Every check, online or not, before anything else: remembers since when the box has been found asleep. On the time
     * since boot (with the boot it belongs to), since the box's clock can be wrong after a restart.
     */
    static void watchSleep(Context context) {
        SharedPreferences prefs = context.getSharedPreferences("keeper", Context.MODE_PRIVATE);
        if (context.getSystemService(PowerManager.class).isInteractive()) {
            if (prefs.contains("asleepSince")) prefs.edit().remove("asleepSince").apply();
        } else if (!prefs.contains("asleepSince") || prefs.getInt("asleepBoot", 0) != Check.bootCount(context)) {
            prefs.edit().putLong("asleepSince", SystemClock.elapsedRealtime())
                    .putInt("asleepBoot", Check.bootCount(context)).apply();
        }
    }

    private static long asleepFor(Context context, SharedPreferences prefs) {
        if (!prefs.contains("asleepSince") || prefs.getInt("asleepBoot", 0) != Check.bootCount(context)) return 0;
        return SystemClock.elapsedRealtime() - prefs.getLong("asleepSince", 0);
    }

    private static boolean due(SharedPreferences prefs, String key, long every, long now) {
        if (now - prefs.getLong(key, 0) < every) return false;
        prefs.edit().putLong(key, now).apply();
        return true;
    }

    // --- app updates ---

    /** GitHub's own SHA-256 of the file, when it gives one ("digest"), checked against the download. */
    static boolean digestMatches(JSONObject asset, File file) throws Exception {
        String digest = asset.optString("digest", "");
        if (!digest.startsWith("sha256:")) return true;
        return Updater.sha256(file).equalsIgnoreCase(digest.substring("sha256:".length()));
    }

    static String installedVersion(Context context, String pkg) {
        try {
            return context.getPackageManager().getPackageInfo(pkg, 0).versionName;
        } catch (PackageManager.NameNotFoundException e) {
            return null;
        }
    }

    /** Compares the first run of numbers in each, like 31.0 vs v30.5: negative, zero or positive. */
    static int compare(String a, String b) {
        return Core.compare(a == null ? "" : a, b == null ? "" : b);
    }


    // --- cleanup and restart ---

    private static final String TIDY_RESULT = "/data/local/tmp/streambox-keeper-tidy";

    /** How much is in swap, in MB. */
    private static final String SWAP =
            "awk '/SwapTotal/{t=$2} /SwapFree/{f=$2} END{print int((t-f)/1024)}' /proc/meminfo";

    /**
     * Closes the background apps. "am kill-all" can close this app too (it's a background app between checks), so
     * the whole job runs detached in the system shell and writes "swap before, swap after" (MB) to TIDY_RESULT;
     * readTidy picks that up at the next check. The shell's terminal closes as soon as this returns, and the hangup
     * would end the job before nohup got to run: so the shell ignores hangups first, which the job inherits.
     */
    private static void tidy(Context context, SharedPreferences prefs, long now) {
        int tries = triesSince(prefs, nightStart(now)) + 1;
        // Written now: the cleanup can close this app before an apply() gets to the disk.
        prefs.edit().putLong("tidiedAt", now).putInt("tidyTries", tries).putBoolean("tidyWaiting", true).commit();
        String job = "b=$(" + SWAP + "); am kill-all; sleep 5; a=$(" + SWAP + "); echo \"$b $a\" > " + TIDY_RESULT;
        try {
            SelfAdb.shell(context, "rm -f " + TIDY_RESULT + "; trap '' HUP; sh -c '" + job.replace("'", "'\\''") + "' >/dev/null 2>&1 &");
            Log.i(TAG, "closing the background apps");
        } catch (Exception e) {
            Log.w(TAG, "cleanup not started: " + e);
        }
    }

    /** Cleanups started since then, 0 if the last one is from before. */
    private static int triesSince(SharedPreferences prefs, long since) {
        return prefs.getLong("tidiedAt", 0) < since ? 0 : prefs.getInt("tidyTries", 0);
    }

    /** One was started, and how it went isn't known yet. */
    private static boolean tidyWaiting(SharedPreferences prefs) {
        return prefs.getBoolean("tidyWaiting", false);
    }

    /** How the last cleanup went, once: its numbers (then the file is removed), or that it didn't finish. */
    private static void readTidy(Context context, SharedPreferences prefs, long now) {
        if (!tidyWaiting(prefs)) return;
        try {
            String out = SelfAdb.shell(context, "cat " + TIDY_RESULT + " 2>/dev/null && rm -f " + TIDY_RESULT).trim();
            String[] parts = out.split("\\s+");
            if (parts.length == 2) {
                long before = Long.parseLong(parts[0]);
                long after = Long.parseLong(parts[1]);
                prefs.edit().putLong("swapAfterTidyAt", now).remove("tidyWaiting").apply();
                note(prefs, "lastTidy", Math.max(0, before - after) + " MB freed, " + after + " MB left in swap");
                Log.i(TAG, "background apps closed: " + (before - after) + " MB back out of swap (" + after + " MB in it)");
                return;
            }
        } catch (Exception e) {
            Log.i(TAG, "cleanup result not read: " + e.getMessage());
        }
        // Math.abs: a clock set back since then mustn't leave it waiting.
        if (Math.abs(now - prefs.getLong("tidiedAt", 0)) < TIDY_TAKES_MS) return;
        int tries = prefs.getInt("tidyTries", 0);
        prefs.edit().remove("tidyWaiting").apply();
        note(prefs, "lastTidy", "Didn't finish" + (tries < TIDY_TRIES ? ", will try again" : " after " + tries + " tries"));
        Log.w(TAG, "cleanup didn't finish (try " + tries + ")");
    }

    /** Restarts if swap is over the limit now. Looked at once a night, except while the TV is on: then again next check. */
    private static void restartIfNeeded(Context context, SharedPreferences prefs, long now, boolean force) {
        if (!force && now - prefs.getLong("restartedAt", 0) < RESTART_AFTER_MS) return;
        long swap;
        try {
            swap = Long.parseLong(SelfAdb.shell(context, SWAP).trim());
        } catch (Exception e) {
            Log.w(TAG, "swap not read, no restart now: " + e);
            return;
        }
        if (!force && swap < SWAP_MB_BEFORE_RESTART) {
            Log.i(TAG, "no restart needed: " + swap + " MB in swap");
            prefs.edit().putLong("restartCheckedAt", now).apply();
            return;
        }
        if (tvOn(context)) {
            Log.i(TAG, "restart due, but the TV is on; not now");
            return;
        }
        prefs.edit().putLong("restartedAt", now).putLong("restartCheckedAt", now).commit();
        note(prefs, "lastRestart", swap + " MB in swap");
        Log.i(TAG, "restarting: " + swap + " MB in swap");
        try {
            oneTouchPlayOffForRestart(context, prefs);
            SelfAdb.shell(context, "reboot");
        } catch (Exception e) {
            Log.w(TAG, "restart failed: " + e);
        }
    }

    /** The TV says over HDMI-CEC it's on. False if it says standby, or doesn't say. */
    static boolean tvOn(Context context) {
        try {
            String dump = SelfAdb.shell(context, "dumpsys hdmi_control | grep 'logical_address: 0x00' | head -1");
            return dump.contains("power_status: 0");
        } catch (Exception e) {
            return false;
        }
    }

    // --- sleep when the TV is off ---

    /** Just under 10 minutes, so the third check in a row (they're 5 minutes apart) sees it. */
    private static final long TV_OFF_FOR_MS = 9 * 60 * 1000L;

    /** One look: counts how long the TV has been off with the box awake and unused, and sleeps the box when it's due. */
    static void sleepWithTv(Context context) {
        SharedPreferences prefs = context.getSharedPreferences("keeper", Context.MODE_PRIVATE);
        PowerManager power = context.getSystemService(PowerManager.class);
        if (!Features.on(context, Features.SLEEP_WITH_TV) || !power.isInteractive()) {
            prefs.edit().remove("tvOffSince").apply();
            return;
        }
        if (!SelfAdb.knownAllowed(context)) return;  // the box would ask on its screen
        String playing;
        int tv;
        try {
            playing = SelfAdb.shell(context, "dumpsys audio | grep AudioPlaybackConfiguration | grep 'state:started'");
            tv = askTv(context, prefs);
        } catch (Exception e) {
            Log.i(TAG, "couldn't ask whether the TV is on: " + e.getMessage());
            return;
        }
        // Keeper's own link to the TV: it knows a TV that doesn't answer over HDMI, and wins when it says on.
        if ("1".equals(TvState.on)) tv = TV_ON;
        else if (tv == TV_SILENT && "0".equals(TvState.on)) tv = TV_STANDBY;
        if (tv == TV_SILENT) return;  // not known now: neither counts nor starts over
        if (tv != TV_STANDBY || playing.contains("AudioPlaybackConfiguration")) {
            prefs.edit().remove("tvOffSince").apply();
            return;
        }
        long now = SystemClock.elapsedRealtime();
        long since = prefs.getInt("tvOffBoot", 0) == Check.bootCount(context) ? prefs.getLong("tvOffSince", 0) : 0;
        if (since == 0 || LinkService.lastKeyAt > Math.max(since, 0)) {
            prefs.edit().putLong("tvOffSince", now).putInt("tvOffBoot", Check.bootCount(context)).apply();
            return;
        }
        if (now - since < TV_OFF_FOR_MS) return;
        try {
            SelfAdb.shell(context, "input keyevent 223");  // KEYCODE_SLEEP: never wakes a box
            SystemClock.sleep(2000);
        } catch (Exception e) {
            Log.w(TAG, "the box wasn't put to sleep: " + e);
            return;
        }
        if (power.isInteractive()) {
            Log.w(TAG, "the TV is off, but the box didn't go to sleep");
            return;
        }
        prefs.edit().remove("tvOffSince").apply();
        note(prefs, "lastSleep", "The TV was off");
        Log.i(TAG, "the TV is off and nothing is playing: put the box to sleep");
    }

    private static final int TV_ON = 0;
    private static final int TV_STANDBY = 1;
    private static final int TV_SILENT = -1;

    /** What the TV answers now (AskTv): TV_ON, TV_STANDBY, 2 or 3 while changing, or TV_SILENT. */
    private static int askTv(Context context, SharedPreferences prefs) throws Exception {
        boolean debug = (context.getApplicationInfo().flags & android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0;
        String test = debug ? prefs.getString("testTv", "") : "";
        if (!test.isEmpty()) return Integer.parseInt(test);
        String out = SelfAdb.shell(context, "CLASSPATH='" + context.getPackageCodePath() + "' app_process / "
                + AskTv.class.getName());
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("(?m)^tv (-?\\d+)").matcher(out);
        return m.find() ? Integer.parseInt(m.group(1)) : TV_SILENT;
    }

    // --- one-touch play around a restart ---

    private static final String ONE_TOUCH = "tv_wake_on_one_touch_play";

    /**
     * With one-touch play on, a box coming back from a restart turns its TV on. It's switched off for the restart and
     * remembered, and restoreOneTouchPlay switches it back on at the first check after the box is up again.
     */
    static void oneTouchPlayOffForRestart(Context context, SharedPreferences prefs) throws Exception {
        String now = SelfAdb.shell(context, "cmd hdmi_control cec_setting get " + ONE_TOUCH);
        if (!now.contains("= 1")) return;
        SelfAdb.shell(context, "cmd hdmi_control cec_setting set " + ONE_TOUCH + " 0");
        prefs.edit().putBoolean("restoreOneTouch", true).commit();
    }

    static void restoreOneTouchPlay(Context context, SharedPreferences prefs) {
        if (!prefs.getBoolean("restoreOneTouch", false)) return;
        // After the restart's own wake-up has passed: at least two minutes into this boot.
        if (SystemClock.elapsedRealtime() < 2 * 60 * 1000L) return;
        try {
            SelfAdb.shell(context, "cmd hdmi_control cec_setting set " + ONE_TOUCH + " 1");
            prefs.edit().remove("restoreOneTouch").apply();
        } catch (Exception e) {
            Log.w(TAG, "one-touch play not switched back on yet: " + e);
        }
    }

    static void note(SharedPreferences prefs, String key, String what) {
        String when = android.text.format.DateFormat.format("MMM d, h:mm a", System.currentTimeMillis()).toString();
        prefs.edit().putString(key, when + ": " + what).apply();
    }

    // --- network ---

    static String get(String url) throws Exception {
        HttpURLConnection http = (HttpURLConnection) new URL(url).openConnection();
        http.setConnectTimeout(10000);
        http.setReadTimeout(20000);
        http.setRequestProperty("User-Agent", "streambox-keeper");
        try (InputStream in = http.getInputStream()) {
            return new String(Streams.readAll(in), StandardCharsets.UTF_8);
        } finally {
            http.disconnect();
        }
    }

    static void download(String url, File to) throws Exception {
        HttpURLConnection http = (HttpURLConnection) new URL(url).openConnection();
        http.setConnectTimeout(10000);
        http.setReadTimeout(60000);
        File part = new File(to.getPath() + ".part");
        try (InputStream in = http.getInputStream(); FileOutputStream out = new FileOutputStream(part)) {
            Streams.copy(in, out);
        } finally {
            http.disconnect();
        }
        if (!part.renameTo(to)) throw new java.io.IOException("couldn't keep the download");
    }
}
