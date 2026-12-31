package io.github.expertlizard56.streamingboxkeeper;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.PowerManager;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.Log;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.util.Collections;

/**
 * Gets a sleeping box back on Wi-Fi after the Wi-Fi drops (Features.WIFI). Asleep, some boxes' Wi-Fi chips don't look
 * for the network again (the Onn 4K Pro's rtl8852bs, for one), and Android ignores an app's own scan request, so
 * after the router or an access point restarts the box stays offline until someone wakes it. The system's scan
 * request isn't ignored: every 5 minutes a wake-up alarm checks the network, and offline it asks for "cmd wifi
 * start-scan" through the box's own ADB (SelfAdb), up to a minute; Android then rejoins. When that's not enough on a box
 * whose network is Wi-Fi it steps up (WifiDrops decides): Wi-Fi off and on after about 10 minutes, a quiet restart
 * (only with the TV off, one-touch play off for it) after about 30. Each drop is recorded: what fixed it, how long it
 * lasted, and the last 7 days' count and longest; a box that's just starting up isn't a drop. The scan and Wi-Fi off
 * and on keep the screen off and the TV untouched. Connected, on Wi-Fi or Ethernet, it runs the upkeep jobs (Jobs), and once a day looks for a
 * newer StreamBox Keeper on GitHub (Updater, when it's on the app updates list and those are on). With Google Assistant switched off
 * (Assistant, Features.ASSISTANT) it also re-reads both halves of that, since a system update can undo either. With
 * Keep my settings on (KeepSettings) it first puts back what a firmware update reset.
 */
public class Check extends BroadcastReceiver {

    static final String TAG = "BoxKeeper";
    private static final long SCAN_FOR_MS = 60 * 1000;
    private static final long UPDATE_EVERY_MS = 24 * 60 * 60 * 1000;

    /** Sets the next check, replacing any already set. */
    static void schedule(Context context) {
        AlarmManager alarms = context.getSystemService(AlarmManager.class);
        PendingIntent next = PendingIntent.getBroadcast(context, 0, new Intent(context, Check.class),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        long when = WifiDrops.nextCheck(SystemClock.elapsedRealtime());
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarms.canScheduleExactAlarms()) {
            alarms.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, when, next);
        } else {
            alarms.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, when, next);
        }
    }

    @Override
    public void onReceive(Context context, Intent intent) {
        schedule(context);
        run(context.getApplicationContext());
    }

    /** Checks now, in the background: rejoins if offline, and looks for an update once a day while online. */
    static void run(Context context) {
        PowerManager.WakeLock awake = context.getSystemService(PowerManager.class)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "boxkeeper:check");
        awake.acquire(10 * 60 * 1000);  // a download and an install fit easily
        new Thread(() -> {
            try {
                Jobs.watchSleep(context);
                forgetOldDrops(prefs(context));
                // First, so settings a firmware update reset are back before anything else runs (KeepSettings).
                if (Features.on(context, Features.KEEP_SETTINGS)) KeepSettings.run(context);
                // Also when the box came back up still offline (a restart to get back on Wi-Fi), not only from Jobs.
                Jobs.restoreOneTouchPlay(context, prefs(context));
                Jobs.sleepWithTv(context);
                if (!connected(context) && Features.on(context, Features.WIFI)) rejoin(context, 0);
                if (connected(context)) {
                    online(context, null);
                    // Switched on, Google Assistant and the mic's voice engine are re-checked at every wake-up, because
                    // a system update can undo either (Assistant).
                    if (Features.on(context, Features.ASSISTANT)) Assistant.keepOff(context);
                    updateDaily(context);
                    Jobs.run(context);
                    RootWatch.run(context);
                }
            } finally {
                if (awake.isHeld()) awake.release();
            }
        }, "streambox-keeper").start();
    }

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences("keeper", Context.MODE_PRIVATE);
    }

    /**
     * One offline round: the scan, then, if that didn't bring it back, the next step WifiDrops picks (Wi-Fi off and
     * on, or a quiet restart). The outage (WifiDrops.Outage and the steps tried) is kept in the prefs, so it carries over
     * a restart; its length so far is saved every round. testMinutes > 0 (from TestRun only) makes the outage that many
     * minutes old first.
     */
    static void rejoin(Context context, int testMinutes) {
        // One round at a time: a check at start-up or after an update can come while the alarm's round is running.
        if (!REJOINING.compareAndSet(false, true)) return;
        try {
            rejoinRound(context, testMinutes);
        } finally {
            REJOINING.set(false);
        }
    }

    private static final java.util.concurrent.atomic.AtomicBoolean REJOINING =
            new java.util.concurrent.atomic.AtomicBoolean();

    private static void rejoinRound(Context context, int testMinutes) {
        SharedPreferences prefs = prefs(context);
        WifiDrops.Outage outage = outage(context, prefs);
        if (outage == null || testMinutes > 0) {
            outage = WifiDrops.Outage.open(bootCount(context), SystemClock.elapsedRealtime(),
                    testMinutes * WifiDrops.MINUTE_MS);
        }
        save(prefs.edit(), outage).apply();
        SelfAdb.allowNetworkWhileAsleep(context);  // a round can outlast an asleep alarm's 10 seconds of network

        if (waitOnline(context, true)) {
            online(context, WifiDrops.BY_SCAN);
            return;
        }
        outage = outage.seen(bootCount(context), SystemClock.elapsedRealtime());
        save(prefs.edit(), outage).apply();
        long now = System.currentTimeMillis();  // only for the 6 hours between restarts
        long offline = outage.soFar;
        long wifiAt = prefs.getLong("offlineWifiAtMs", 0);
        boolean restarted = prefs.getLong("offlineRestartAt", 0) > 0;
        long lastRestart = Math.max(prefs.getLong("rejoinRestartAt", 0), prefs.getLong("restartedAt", 0));
        String network = prefs.getString("lastNetwork", null);
        WifiDrops.Step step = WifiDrops.next(offline, wifiAt, restarted, lastRestart, network, now, true);
        if (step == WifiDrops.Step.RESTART && Jobs.tvOn(context)) {
            Log.i(TAG, "restart due to get back on Wi-Fi, but the TV is on; not now");
            step = WifiDrops.next(offline, wifiAt, restarted, lastRestart, network, now, false);
        }
        if (step == WifiDrops.Step.WIFI_OFF_ON) {
            Log.i(TAG, "still not connected after " + WifiDrops.duration(offline) + ": Wi-Fi off and on");
            prefs.edit().putLong("offlineWifiAtMs", offline)
                    .putString("offlineLastStep", WifiDrops.BY_WIFI_OFF_ON).apply();
            try {
                SelfAdb.shell(context, "svc wifi disable; sleep 3; svc wifi enable");
            } catch (Exception e) {
                Log.w(TAG, "Wi-Fi not turned off and on: " + e);
            }
            if (waitOnline(context, false)) {
                online(context, WifiDrops.BY_WIFI_OFF_ON);
                return;
            }
        } else if (step == WifiDrops.Step.RESTART) {
            Log.i(TAG, "still not connected after " + WifiDrops.duration(offline) + ": restarting");
            Jobs.note(prefs, "lastRestart", "to get back on Wi-Fi after " + WifiDrops.duration(offline) + " offline");
            // Written now (the note too), before the reboot: the next boot must know this outage had its restart.
            prefs.edit().putLong("offlineRestartAt", now).putLong("rejoinRestartAt", now)
                    .putString("offlineLastStep", WifiDrops.BY_RESTART).commit();
            try {
                Jobs.oneTouchPlayOffForRestart(context, prefs);
                save(prefs.edit(), outage.seen(bootCount(context), SystemClock.elapsedRealtime())).commit();
                SelfAdb.shell(context, "reboot");
            } catch (Exception e) {
                Log.w(TAG, "restart failed: " + e);
            }
            return;
        }
        Log.i(TAG, "still not connected after " + WifiDrops.duration(offline) + "; next try in 5 minutes");
    }

    /** The open outage as it is now (after a restart too), or null when none is open. */
    private static WifiDrops.Outage outage(Context context, SharedPreferences prefs) {
        if (!prefs.contains("offlineBoot")) return null;
        return new WifiDrops.Outage(prefs.getInt("offlineBoot", 0), prefs.getLong("offlineFrom", 0),
                prefs.getLong("offlineEarlier", 0), prefs.getLong("offlineSoFar", 0))
                .seen(bootCount(context), SystemClock.elapsedRealtime());
    }

    private static SharedPreferences.Editor save(SharedPreferences.Editor to, WifiDrops.Outage outage) {
        return to.putInt("offlineBoot", outage.boot).putLong("offlineFrom", outage.from)
                .putLong("offlineEarlier", outage.earlier).putLong("offlineSoFar", outage.soFar);
    }

    static int bootCount(Context context) {
        return Settings.Global.getInt(context.getContentResolver(), Settings.Global.BOOT_COUNT, 0);
    }

    /**
     * Once, at the first check after updating: 0.1.10 measured drops on the wall clock, which network time can move by
     * days after a restart, so what it recorded can't be trusted. Its open outage goes too.
     */
    private static void forgetOldDrops(SharedPreferences prefs) {
        if (prefs.getBoolean("oldDropsForgotten", false)) return;
        prefs.edit().remove("wifiDropLog").remove("lastRejoin").remove("offlineSince").remove("offlineWifiAt")
                .remove("offlineRestartAt").remove("offlineLastStep").putBoolean("oldDropsForgotten", true).apply();
        Log.i(TAG, "drops recorded by an older version forgotten");
    }

    /** Up to a minute for the box to be online; with scan, asks the system for a Wi-Fi scan every 20 s meanwhile. */
    private static boolean waitOnline(Context context, boolean scan) {
        long until = SystemClock.elapsedRealtime() + SCAN_FOR_MS;
        long nextScan = 0;
        while (!connected(context) && SystemClock.elapsedRealtime() < until) {
            if (scan && SystemClock.elapsedRealtime() >= nextScan) {
                Log.i(TAG, "not connected: asking the system for a Wi-Fi scan");
                try {
                    SelfAdb.shell(context, "cmd wifi start-scan");
                } catch (Exception e) {
                    Log.w(TAG, "system scan failed (network debugging on, and allowed?): " + e);
                }
                nextScan = SystemClock.elapsedRealtime() + 20_000;
            }
            SystemClock.sleep(1000);
        }
        return connected(context);
    }

    /**
     * Online: remembers the network it's on, and if an outage was open, records the drop (what fixed it and how long
     * it lasted) and closes it. fixedBy null: found online at a check, so the last step taken (a restart, or Wi-Fi off
     * and on) gets the credit, else it came back by itself. A box that was only starting up records nothing.
     */
    private static void online(Context context, String fixedBy) {
        SharedPreferences prefs = prefs(context);
        String network = network();
        if (network != null && !network.equals(prefs.getString("lastNetwork", null))) {
            prefs.edit().putString("lastNetwork", network).apply();
        }
        WifiDrops.Outage outage = outage(context, prefs);
        if (outage == null) return;
        SharedPreferences.Editor close = prefs.edit().remove("offlineBoot").remove("offlineFrom")
                .remove("offlineEarlier").remove("offlineSoFar").remove("offlineWifiAtMs").remove("offlineRestartAt")
                .remove("offlineLastStep");
        if (outage.startUp(SystemClock.elapsedRealtime())) {
            close.apply();
            Log.i(TAG, "online after starting up; not a drop");
            return;
        }
        long now = System.currentTimeMillis();  // when it ended, for the 7-day log
        long lasted = outage.soFar;
        if (fixedBy == null) {
            String last = prefs.getString("offlineLastStep", null);
            fixedBy = last != null ? last : WifiDrops.BY_ITSELF;
        }
        String log = WifiDrops.add(prefs.getString("wifiDropLog", ""), now, lasted);
        close.putString("wifiDropLog", log).apply();
        String words = WifiDrops.words(lasted, fixedBy, log, now);
        Log.i(TAG, "back on the network: " + words);
        Jobs.note(prefs, "lastRejoin", words);
    }

    /** The drops of the last 7 days in words ("2 drops this week, longest 40 min"), or empty. */
    static String dropsThisWeek(Context context) {
        return WifiDrops.week(prefs(context).getString("wifiDropLog", ""), System.currentTimeMillis());
    }

    private static void updateDaily(Context context) {
        android.content.SharedPreferences prefs = context.getSharedPreferences("keeper", Context.MODE_PRIVATE);
        long now = System.currentTimeMillis();
        if (now - prefs.getLong("updateCheckedAt", 0) < UPDATE_EVERY_MS) return;
        prefs.edit().putLong("updateCheckedAt", now).apply();
        if (Features.on(context, Features.APP_UPDATES) && AppSources.listed(context, context.getPackageName())) {
            Updater.check(context);
        } else {
            Updater.noteCheck(context, Updater.Outcome.OFF, null);
        }
    }

    /**
     * On Wi-Fi or Ethernet: a network interface (wlan or eth) that's up with an IPv4 address. Not asked of Android's
     * ConnectivityManager, which hides the network from an app in the background on a sleeping box (it said "offline"
     * on a connected box, Nov 2); the interface itself loses its address when the Wi-Fi drops.
     */
    static boolean connected(Context context) {
        return network() != null && !testOffline(context);
    }

    /**
     * Testing only, in a debug build: TestRun's "offline:on" makes the box count as offline (an emulator's Ethernet
     * can't be taken down without root), "offline:off" ends it. A release build never reads it.
     */
    static boolean testOffline(Context context) {
        return (context.getApplicationInfo().flags & android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0
                && prefs(context).getBoolean("testOffline", false);
    }

    /** "eth" or "wlan": the kind of interface the box is online on (Ethernet first), or null when offline. */
    static String network() {
        String found = null;
        try {
            for (NetworkInterface net : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                String name = net.getName();
                if (!net.isUp() || net.isLoopback() || !(name.startsWith("wlan") || name.startsWith("eth"))) continue;
                for (InetAddress address : Collections.list(net.getInetAddresses())) {
                    if (address instanceof Inet4Address && !address.isLinkLocalAddress()) {
                        if (name.startsWith("eth")) return "eth";
                        found = "wlan";
                    }
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "network interfaces not read: " + e);
        }
        return found;
    }
}
