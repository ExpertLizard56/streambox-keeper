package io.github.expertlizard56.streamingboxkeeper;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.PowerManager;
import android.util.Log;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

/**
 * On a box that has (or had) Magisk: notices when root, a module or what blocks system updates goes missing, for the
 * warnings on the home page (Page.rootCards). It only warns: nothing here puts anything back. Nothing is built in
 * either: only what this box was once seen to have can go missing, and "Stop warning" forgets it.
 *
 * Root and the update block are read without root, about once an hour. The modules need root, so they're read only on
 * a box where the Modules page has had it, once after each restart (modules change only then) and with the box asleep,
 * so Magisk's own message about it is never on screen.
 */
final class RootWatch {

    /** Something this box had and has no more. */
    static final class Problem {
        final String title;
        final String detail;
        /** The module's id, or null. */
        final String module;
        private final String key;

        private Problem(String key, String title, String detail, String module) {
            this.key = key;
            this.title = title;
            this.detail = detail;
            this.module = module;
        }
    }

    private static final String TAG = "BoxKeeper";
    private static final long EVERY_MS = 60 * 60 * 1000;

    /** For each of ROOT, SERVER and UPDATER: "<key>.had" once seen, "<key>.seen" and ".gone" its looks in a row so far. */
    private static final String ROOT = "root";
    /** Google's system update server can't be reached by name (blocked in the network's DNS or the hosts file). */
    private static final String SERVER = "updateServerBlocked";
    /** Google's own updater, a part of Play Services, isn't there or is off. */
    private static final String UPDATER = "updaterOff";
    private static final String UPDATE_SERVER = "ota.googlezip.net";

    /** The ids of the modules that were on, the ones now off or gone, and each one's name. */
    private static final String MODULES = "rootModules";
    private static final String MISSING = "rootModulesMissing";
    private static final String NAME = "rootModule.";
    /** The restart the modules were last read after. */
    private static final String READ_AFTER = "rootModulesBoot";

    private static final String READ_UPDATER = "dumpsys package com.google.android.gms | awk '"
            + "/versionName=/ {v=1} /disabledComponents:/ {d=1; next} /enabledComponents:/ {d=0}"
            + " /\\/\\.update\\.SystemUpdateService/ {s=1}"
            + " d && /update\\.SystemUpdateService/ {o=1} END {print \"updater=\" (v ? (s && !o ? \"on\" : \"off\") : \"?\")}'";

    private RootWatch() {
    }

    /** What was just seen of Magisk; null when it couldn't be read. */
    static void root(Context context, Boolean here) {
        saw(prefs(context), ROOT, here, 1);
    }

    /** The hourly look. Blocks; call while connected. */
    static void run(Context context) {
        SharedPreferences prefs = prefs(context);
        long now = System.currentTimeMillis();
        long last = prefs.getLong("rootWatchAt", 0);
        if (now >= last && now - last < EVERY_MS) return;
        prefs.edit().putLong("rootWatchAt", now).apply();
        Boolean root = Modules.magisk(context);
        root(context, root);
        if (!prefs.getBoolean(ROOT + ".had", false)) return;
        saw(prefs, SERVER, serverBlocked(), 3);  // a few in a row: a name can also fail by chance
        saw(prefs, UPDATER, updaterOff(context), 1);
        if (!Boolean.TRUE.equals(root) || !prefs.contains(MODULES)) return;
        String boot = Modules.boot(context);
        if (boot.equals(prefs.getString(READ_AFTER, null))
                || context.getSystemService(PowerManager.class).isInteractive()) {
            return;
        }
        try {
            Modules.onBox(context);  // hands them to modules()
        } catch (Exception e) {
            Log.w(TAG, "modules not read: " + e.getMessage());
        }
    }

    /** The modules were just read: remembers the ones that are on, and which remembered ones aren't. */
    static void modules(Context context, Map<String, Modules.OnBox> onBox) {
        SharedPreferences prefs = prefs(context);
        SharedPreferences.Editor e = prefs.edit();
        TreeSet<String> had = KeptSettings.set(prefs.getString(MODULES, ""));
        TreeSet<String> on = new TreeSet<>();
        for (Map.Entry<String, Modules.OnBox> m : onBox.entrySet()) {
            if (m.getValue().off || m.getValue().leaving) continue;
            on.add(m.getKey());
            e.putString(NAME + m.getKey(), m.getValue().name == null ? m.getKey() : m.getValue().name);
        }
        TreeSet<String> missing = new TreeSet<>(had);
        missing.removeAll(on);
        had.addAll(on);
        e.putString(MODULES, KeptSettings.join(had)).putString(MISSING, KeptSettings.join(missing))
                .putString(READ_AFTER, Modules.boot(context)).apply();
    }

    /** The person turned this module off or deleted it here, or doesn't want the warning. */
    static void forget(Context context, String id) {
        SharedPreferences prefs = prefs(context);
        if (!prefs.contains(MODULES)) return;
        TreeSet<String> had = KeptSettings.set(prefs.getString(MODULES, ""));
        TreeSet<String> missing = KeptSettings.set(prefs.getString(MISSING, ""));
        had.remove(id);
        missing.remove(id);
        prefs.edit().putString(MODULES, KeptSettings.join(had)).putString(MISSING, KeptSettings.join(missing))
                .remove(NAME + id).apply();
    }

    /** What's missing now, from the last looks. */
    static List<Problem> problems(Context context) {
        SharedPreferences prefs = prefs(context);
        List<Problem> all = new ArrayList<>();
        if (gone(prefs, ROOT, 1)) {
            all.add(new Problem(ROOT, "Root is gone", "This box had Magisk and doesn't any more, so none of its modules run."
                    + " A system update does that. It has to be rooted again.", null));
        } else {
            for (String id : KeptSettings.set(prefs.getString(MISSING, ""))) {
                String name = prefs.getString(NAME + id, id);
                all.add(new Problem(null, name + " isn't running", "This Magisk module was on and is now off or gone."
                        + " Magisk turns modules off by itself after a failed start.", id));
            }
        }
        // Twice in a row, so one odd answer from the network or the box doesn't warn.
        boolean server = gone(prefs, SERVER, 2);
        boolean updater = gone(prefs, UPDATER, 2);
        if (server) {
            all.add(new Problem(SERVER, "System updates aren't blocked", "Google's update server was blocked on this"
                    + " network and can be reached again. A system update removes root and every module.", null));
        }
        if (updater) {
            all.add(new Problem(UPDATER, "Google's system updater is back", "It was off on this box and is on again."
                    + " A system update removes root and every module.", null));
        }
        return all;
    }

    /** Stop warning: this is how the box is now. */
    static void accept(Context context, Problem p) {
        if (p.module != null) {
            forget(context, p.module);
            return;
        }
        SharedPreferences.Editor e = prefs(context).edit().remove(p.key + ".had").remove(p.key + ".gone");
        // Without root there are no modules or updates to watch for.
        if (ROOT.equals(p.key)) {
            e.remove(MODULES).remove(MISSING).remove(SERVER + ".had").remove(SERVER + ".gone")
                    .remove(UPDATER + ".had").remove(UPDATER + ".gone");
        }
        e.apply();
    }

    private static boolean gone(SharedPreferences prefs, String key, int looks) {
        return prefs.getBoolean(key + ".had", false) && prefs.getInt(key + ".gone", 0) >= looks;
    }

    /** One look; it counts as something this box has after that many in a row. */
    private static void saw(SharedPreferences prefs, String key, Boolean here, int looks) {
        if (here == null) return;
        int seen = here ? Math.min(9, prefs.getInt(key + ".seen", 0) + 1) : 0;
        int gone = here ? 0 : Math.min(9, prefs.getInt(key + ".gone", 0) + 1);
        SharedPreferences.Editor e = prefs.edit().putInt(key + ".seen", seen).putInt(key + ".gone", gone);
        if (seen >= looks) e.putBoolean(key + ".had", true);
        e.apply();
    }

    /** Whether the update server's name leads nowhere while another name works; null when names don't work at all. */
    private static Boolean serverBlocked() {
        if (!Boolean.TRUE.equals(leadsSomewhere("github.com"))) return null;
        Boolean open = leadsSomewhere(UPDATE_SERVER);
        return open == null ? null : !open;
    }

    private static Boolean leadsSomewhere(String host) {
        try {
            for (InetAddress a : InetAddress.getAllByName(host)) {
                if (!a.isLoopbackAddress() && !a.isAnyLocalAddress()) return true;
            }
            return false;
        } catch (UnknownHostException e) {
            return false;
        } catch (Exception e) {
            return null;
        }
    }

    private static Boolean updaterOff(Context context) {
        try {
            String out = SelfAdb.shell(context, READ_UPDATER);
            return out.contains("updater=off") ? Boolean.TRUE : out.contains("updater=on") ? Boolean.FALSE : null;
        } catch (Exception e) {
            return null;
        }
    }

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences("keeper", Context.MODE_PRIVATE);
    }
}
