package io.github.expertlizard56.streamingboxkeeper;

import android.content.Context;
import android.content.Intent;
import android.content.pm.ResolveInfo;
import java.util.HashMap;
import java.util.Map;

/**
 * What the TV is doing, as LinkService last saw it settle: on or off, and what it shows. StatusProvider gives it to
 * other apps on the box (tvOn, tvShowing, tvShowingName, tvChangedAt), and each change is told to every app on the box
 * with a receiver for {@link #CHANGED} (a health monitor that reports it on at once), at most once in 3 seconds.
 * Nothing about the TV goes anywhere else from here.
 */
final class TvState {

    /** Sent, as an explicit broadcast to each app that has a receiver for it, when the TV's state settles on a change. */
    static final String CHANGED = "io.github.expertlizard56.streamingboxkeeper.TV_CHANGED";

    /** A new reading has to hold this long before it counts (a switch passes through the TV's home screen). */
    private static final long SETTLE_MS = 1500;
    private static final long SIGNAL_GAP_MS = 3000;

    /** "1", "0", or "?" (the TV doesn't answer); the input shown (Tv.BOX, Tv.HOME, an input id) or "". */
    static volatile String on = "?";
    static volatile String showing = "";
    static volatile String showingName = "";
    /** When it last changed (System.currentTimeMillis()), 0 before the first reading. */
    static volatile long changedAt;
    /**
     * "1" when volume buttons would be heard: the TV takes volume itself (Roku) or the box's volume keys go to the TV
     * over CEC, as the remote's do; "0" when not; empty before the first look. Looked at every 10 minutes.
     */
    static volatile String volume = "";
    private static long volumeAt;
    private static final long VOLUME_EVERY_MS = 10 * 60_000;

    private static String pending;
    private static long pendingSince;
    private static long lastSignal;
    private static boolean signalWaiting;
    private static final Map<String, String> names = new HashMap<>();

    private TvState() {
    }

    /** A reading from LinkService's twice-a-second look at the TV. */
    static void seen(Context context, Tv tv, Boolean isOn, String shows) {
        String o = isOn == null ? "?" : isOn ? "1" : "0";
        String s = Boolean.TRUE.equals(isOn) && shows != null ? shows : "";
        String key = o + "|" + s;
        long now = System.currentTimeMillis();
        boolean signal = false;
        synchronized (TvState.class) {
            if (key.equals(on + "|" + showing)) {
                pending = null;
            } else {
                if (!key.equals(pending)) {
                    pending = key;
                    pendingSince = now;
                }
                if (changedAt == 0 || now - pendingSince >= SETTLE_MS) {
                    on = o;
                    showing = s;
                    showingName = name(tv, s);
                    changedAt = now;
                    pending = null;
                    signalWaiting = true;
                }
            }
            if (signalWaiting && now - lastSignal >= SIGNAL_GAP_MS) {
                signalWaiting = false;
                lastSignal = now;
                signal = true;
            }
        }
        boolean lookVolume = false;
        synchronized (TvState.class) {
            if (volumeAt == 0 || now - volumeAt >= VOLUME_EVERY_MS) {
                volumeAt = now;
                lookVolume = true;
            }
        }
        if (lookVolume) lookVolume(context, tv);
        if (signal) tell(context);
    }

    private static void lookVolume(Context context, Tv tv) {
        if (tv instanceof Roku) {
            volume = "1";
            return;
        }
        Context app = context.getApplicationContext();
        new Thread(() -> {
            try {
                String out = SelfAdb.shell(app, "cmd hdmi_control cec_setting get volume_control_enabled");
                volume = out.trim().endsWith("1") ? "1" : "0";
            } catch (Exception e) {
                // Keep the last answer; the next look is in 10 minutes.
            }
        }, "tv-volume").start();
    }

    /** The input's name as the TV gives it; the TV is asked once per input it hasn't named yet. */
    private static String name(Tv tv, String id) {
        if (id.isEmpty()) return "";
        if (Tv.BOX.equals(id)) return "This box";
        String n = names.get(id);
        if (n == null) {
            try {
                for (String[] in : tv.inputs()) names.put(in[0], in[1]);
            } catch (Exception ignored) {
            }
            n = names.get(id);
            if (n == null) {
                n = Tv.HOME.equals(id) ? "TV home" : id;
                names.put(id, n);
            }
        }
        return n;
    }

    /** Forgets the inputs' names (another TV was set up). */
    static synchronized void forget() {
        volume = "";
        volumeAt = 0;
        names.clear();
        changedAt = 0;
    }

    private static void tell(Context context) {
        try {
            Intent ask = new Intent(CHANGED);
            for (ResolveInfo r : context.getPackageManager().queryBroadcastReceivers(ask, 0)) {
                if (r.activityInfo == null) continue;
                context.sendBroadcast(new Intent(CHANGED).setClassName(r.activityInfo.packageName, r.activityInfo.name));
            }
        } catch (Exception ignored) {
        }
    }
}
