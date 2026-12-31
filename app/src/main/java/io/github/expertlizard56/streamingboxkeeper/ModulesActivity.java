package io.github.expertlizard56.streamingboxkeeper;

import android.app.Activity;
import android.app.AlertDialog;
import android.os.Bundle;
import android.view.View;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Magisk modules (Modules): what's on the box, installing or updating a listed one, and the restart it needs. */
public class ModulesActivity extends Activity {

    private Screen screen;
    private Map<String, Modules.OnBox> onBox;
    /** The newest releases by module id; null for one GitHub couldn't say. */
    private final Map<String, Modules.Release> newest = new HashMap<>();
    /** What the last install said, by module id. */
    private final Map<String, String> said = new HashMap<>();
    private boolean busy;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        screen = new Screen(this);
        screen.start("Magisk Modules", "Checking…");
        new Thread(() -> {
            Map<String, Modules.OnBox> now = read();
            show();
            if (now == null) return;
            for (Modules.Listed c : Modules.forThisBox(now)) {
                Modules.Release r = null;
                try {
                    r = Modules.newest(c);
                } catch (Exception e) {
                    android.util.Log.w("Modules", c.id + ": " + e.getMessage());
                }
                Modules.Release release = r;
                runOnUiThread(() -> newest.put(c.id, release));
            }
            show();
        }, "modules").start();
    }

    /** Reads the box's modules for the page; null if Magisk gave no access. Not on the main thread. */
    private Map<String, Modules.OnBox> read() {
        Map<String, Modules.OnBox> now = null;
        try {
            now = Modules.onBox(this);
        } catch (Exception e) {
            android.util.Log.w("Modules", "not read: " + e.getMessage());
        }
        Map<String, Modules.OnBox> found = now;
        runOnUiThread(() -> onBox = found);
        return found;
    }

    private void show() {
        runOnUiThread(() -> {
            if (!isDestroyed()) build();
        });
    }

    private void build() {
        View chosen = getCurrentFocus();
        Object keep = chosen == null ? null : chosen.getTag();
        if (onBox == null) {
            screen.start("Magisk Modules", "Magisk didn't give access. In the Magisk app, under Superuser, allow Shell, "
                    + "then open this page again.");
            return;
        }
        screen.start("Magisk Modules", "Nothing installs by itself. Each comes from its maker's GitHub page and works "
                + "after a restart.");
        List<Modules.Listed> listed = Modules.forThisBox(onBox);
        boolean restart = false;
        for (Modules.OnBox m : onBox.values()) restart |= m.waiting || m.leaving;
        if (restart) {
            tag(screen.card("Restart Now", "A module change is waiting for a restart.", null, v -> askRestart()),
                    "restart", keep);
        }
        for (Modules.Listed c : listed) {
            Modules.OnBox m = onBox.get(c.id);
            boolean install = canInstall(c, m);
            tag(screen.card(c.title, c.about + "\n" + versions(c, m), status(c, m, install),
                    install ? v -> ask(c, m != null) : null), c.id, keep);
        }
        for (Map.Entry<String, Modules.OnBox> e : onBox.entrySet()) {
            boolean shown = false;
            for (Modules.Listed c : listed) shown |= c.id.equals(e.getKey());
            if (shown) continue;
            Modules.OnBox m = e.getValue();
            screen.card(m.name == null ? e.getKey() : m.name, "Installed: " + m.version + ". Not updated from here.",
                    state(m), null);
        }
        // Otherwise the page itself has it, and the first press of OK does nothing.
        View now = getCurrentFocus();
        if (now == null || now.getTag() == null) screen.column.requestFocus();
    }

    /** Keeps the remote's place when the page is built again. */
    private static void tag(View card, String id, Object keep) {
        card.setTag(id);
        if (id.equals(keep)) card.requestFocus();
    }

    private boolean canInstall(Modules.Listed c, Modules.OnBox m) {
        Modules.Release r = newest.get(c.id);
        return r != null && (m == null || (!m.leaving && Jobs.compare(m.version, r.version) < 0));
    }

    private String versions(Modules.Listed c, Modules.OnBox m) {
        Modules.Release r = newest.get(c.id);
        return "Installed: " + (m == null ? "none" : m.version) + "." + (r == null ? "" : " Newest: " + r.version + ".");
    }

    private String status(Modules.Listed c, Modules.OnBox m, boolean install) {
        if (said.containsKey(c.id)) return said.get(c.id);
        String state = m == null ? null : state(m);
        if (state != null && !install) return state;
        if (!newest.containsKey(c.id)) return "Checking for the newest version…";
        if (newest.get(c.id) == null) return "Couldn't check for the newest version. Open this page again to retry.";
        if (install) return m == null ? "Press OK to install." : "Press OK to update.";
        return "Up to date.";
    }

    private static String state(Modules.OnBox m) {
        if (m.leaving) return "Comes off at the next restart.";
        if (m.waiting) return "Restart the box to finish.";
        if (m.off) return "Turned off in Magisk.";
        return null;
    }

    private void ask(Modules.Listed c, boolean update) {
        if (busy) return;
        Modules.Release r = newest.get(c.id);
        new AlertDialog.Builder(this)
                .setTitle((update ? "Update " : "Install ") + c.title + "?")
                .setMessage("Version " + r.version + " from github.com/" + c.repo + ". It runs with full access to the box, "
                        + "after the next restart.")
                .setPositiveButton(update ? "Update" : "Install", (d, w) -> install(c, r))
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void install(Modules.Listed c, Modules.Release r) {
        if (busy) return;
        busy = true;
        said.put(c.id, "Installing…");
        build();
        new Thread(() -> {
            String failed = null;
            try {
                Modules.install(this, c, r);
            } catch (Exception e) {
                failed = "Not installed: " + e.getMessage();
            }
            read();
            String words = failed;
            runOnUiThread(() -> {
                busy = false;
                if (words == null) said.remove(c.id);
                else said.put(c.id, words);
            });
            show();
        }, "module-install").start();
    }

    private void askRestart() {
        if (busy) return;
        new AlertDialog.Builder(this)
                .setTitle("Restart the box now?")
                .setPositiveButton("Restart", (d, w) -> new Thread(() -> {
                    try {
                        Jobs.oneTouchPlayOffForRestart(this, getSharedPreferences("keeper", MODE_PRIVATE));
                        SelfAdb.shell(this, "reboot");
                    } catch (Exception e) {
                        android.util.Log.w("Modules", "restart: " + e.getMessage());
                    }
                }, "module-restart").start())
                .setNegativeButton("Cancel", null)
                .show();
    }
}
