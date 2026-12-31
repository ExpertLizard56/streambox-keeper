package io.github.expertlizard56.streamingboxkeeper;

import android.app.Activity;
import android.app.AlertDialog;
import android.os.Bundle;
import android.text.InputType;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.json.JSONObject;

/**
 * Magisk modules (Modules): what's on the box, installing or updating a listed one, adding one by its GitHub page
 * (ModuleSources), turning one on or off, deleting one, and the restart a change needs.
 */
public class ModulesActivity extends Activity {

    /** The tag of the "Add a module" card; no module id starts with a plus. */
    private static final String ADD = "+";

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
            for (Modules.Listed c : Modules.forThisBox(this, now)) {
                Modules.Release r = null;
                String why = null;
                try {
                    r = Modules.newest(this, c);
                } catch (IllegalStateException e) {
                    why = e.getMessage();
                } catch (Exception e) {
                    android.util.Log.w("Modules", c.id + ": " + e.getMessage());
                }
                Modules.Release release = r;
                String words = why;
                runOnUiThread(() -> {
                    // One added or changed meanwhile was just looked at.
                    if (newest.get(c.id) != null) return;
                    newest.put(c.id, release);
                    if (words != null) said.putIfAbsent(c.id, words);
                });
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
        screen.start("Magisk Modules", "Press OK on a module for its choices. Nothing installs by itself, and changes work "
                + "after a restart.");
        List<Modules.Listed> listed = Modules.forThisBox(this, onBox);
        boolean restart = false;
        for (Modules.OnBox m : onBox.values()) restart |= m.waiting || m.leaving || m.turned;
        if (restart) {
            tag(screen.card("Restart Now", "A module change is waiting for a restart.", null, v -> askRestart()),
                    "restart", keep);
        }
        for (Modules.Listed c : listed) {
            Modules.OnBox m = onBox.get(c.id);
            boolean install = canInstall(c, m);
            tag(screen.card(c.title, c.about + "\n" + versions(c, m), status(c, m, install),
                    c.added() || m != null ? v -> choose(c.id, c.title, c, m) : install ? v -> ask(c, m) : null), c.id, keep);
        }
        for (Map.Entry<String, Modules.OnBox> e : onBox.entrySet()) {
            boolean shown = false;
            for (Modules.Listed c : listed) shown |= c.id.equals(e.getKey());
            if (shown) continue;
            Modules.OnBox m = e.getValue();
            String name = m.name == null ? e.getKey() : m.name;
            String status = said.containsKey(e.getKey()) ? said.get(e.getKey()) : state(m);
            tag(screen.card(name, "Installed: " + m.version + ". To update it from here, give its GitHub page.",
                    status, v -> choose(e.getKey(), name, null, m)), e.getKey(), keep);
        }
        tag(screen.card("+  Add a module", "Any Magisk module with a release on GitHub, by its GitHub page.",
                said.get(ADD), v -> askLink(null, null, "")), ADD, keep);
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
        return r != null && (m == null || (!m.leaving && Modules.newer(r, m)));
    }

    private String versions(Modules.Listed c, Modules.OnBox m) {
        Modules.Release r = newest.get(c.id);
        return "Installed: " + (m == null ? "none" : m.version) + "." + (r == null ? "" : " Newest: " + r.version + ".");
    }

    private String status(Modules.Listed c, Modules.OnBox m, boolean install) {
        if (said.containsKey(c.id)) return said.get(c.id);
        String state = m == null ? null : state(m);
        if (state != null) return install ? state + " Press OK to update." : state;
        if (!newest.containsKey(c.id)) return "Checking for the newest version…";
        if (newest.get(c.id) == null) return "Couldn't check for the newest version. Open this page again to retry.";
        if (install) return m == null ? "Press OK to install." : "Press OK to update.";
        return "Up to date.";
    }

    private static String state(Modules.OnBox m) {
        if (m.leaving) return "Comes off at the next restart.";
        if (m.waiting) return "Restart the box to finish.";
        if (m.turned) return m.off ? "Disabled from the next restart." : "Enabled from the next restart.";
        if (m.off) return "Disabled.";
        return null;
    }

    /** A module's choices; c is null for one on the box that nothing here updates, m for one that isn't on the box. */
    private void choose(String id, String title, Modules.Listed c, Modules.OnBox m) {
        if (busy) return;
        java.util.LinkedHashMap<String, Runnable> items = new java.util.LinkedHashMap<>();
        if (c != null && canInstall(c, m)) {
            items.put((m == null ? "Install" : "Update to") + " version " + newest.get(id).version, () -> ask(c, m));
        }
        if (m != null && m.leaving) {
            items.put("Don't delete it", () -> change(id, m, Modules.Change.KEEP));
        } else if (m != null && !m.waiting) {
            if (m.off) items.put("Enable", () -> change(id, m, Modules.Change.ENABLE));
            else items.put("Disable", () -> askChange(id, title, m, Modules.Change.DISABLE));
            items.put("Delete", () -> askChange(id, title, m, Modules.Change.DELETE));
        }
        if (c == null) {
            items.put("Give its GitHub page for updates", () -> askLink(id, title, ""));
        } else if (c.added()) {
            items.put("Change where it comes from", () -> askLink(id, title, "github.com/" + c.repo));
            items.put(m == null ? "Take it off this page" : "Stop updating it", () -> {
                ModuleSources.remove(this, id);
                newest.remove(id);
                said.remove(id);
                build();
            });
        }
        // Just installed: nothing to choose until the restart.
        if (items.isEmpty()) {
            askRestart();
            return;
        }
        String[] names = items.keySet().toArray(new String[0]);
        new AlertDialog.Builder(this)
                .setTitle(title)
                .setItems(names, (d, which) -> items.get(names[which]).run())
                .show();
    }

    private void askChange(String id, String title, Modules.OnBox m, Modules.Change change) {
        boolean delete = change == Modules.Change.DELETE;
        boolean microG = (id + " " + m.name).toLowerCase(java.util.Locale.ROOT).contains("microg");
        String google = microG ? "\n\nWithout it, the box uses its own Google Play Services again. Google's system updater"
                + " can come back with it, and a system update removes root and every module. Apps may also need you to sign"
                + " in again." : "";
        new AlertDialog.Builder(this)
                .setTitle((delete ? "Delete " : "Disable ") + title + "?")
                .setMessage((delete ? "It comes off the box at the next restart. Until then you can still keep it."
                        : "It stays on the box but doesn't run after the next restart, until you enable it.") + google)
                .setPositiveButton(delete ? "Delete" : "Disable", (d, w) -> change(id, m, change))
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void change(String id, Modules.OnBox m, Modules.Change change) {
        if (busy) return;
        busy = true;
        said.put(id, "One moment…");
        build();
        new Thread(() -> {
            String failed = null;
            try {
                Modules.change(this, id, m, change);
            } catch (Exception e) {
                failed = "Not changed: " + e.getMessage();
            }
            read();
            String words = failed;
            runOnUiThread(() -> {
                busy = false;
                if (words == null) said.remove(id);
                else said.put(id, words);
            });
            show();
        }, "module-change").start();
    }

    /** Asks for a module's GitHub page: of the one with this id, or of a new one (null). */
    private void askLink(String id, String title, String now) {
        if (busy) return;
        EditText field = new EditText(this);
        field.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        field.setSingleLine(true);
        field.setHint("github.com/owner/module");
        field.setText(now);
        field.setSelection(field.getText().length());
        LinearLayout box = new LinearLayout(this);
        int side = Math.round(24 * getResources().getDisplayMetrics().density);
        box.setPadding(side, 0, side, 0);
        box.addView(field, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        new AlertDialog.Builder(this)
                .setTitle(id == null ? "Which module?" : "Where do " + title + "'s updates come from?")
                .setMessage("Its GitHub page. Its newest file is downloaded to see what it is; nothing is installed yet.")
                .setView(box)
                .setPositiveButton("Next", (d, w) -> {
                    String repo = AppSources.repo(field.getText().toString());
                    if (repo == null) {
                        new AlertDialog.Builder(this).setMessage("That isn't a GitHub page. Try again.")
                                .setPositiveButton("OK", (d2, w2) -> askLink(id, title, field.getText().toString())).show();
                    } else {
                        look(id, repo);
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    /** Finds the page's newest files; more than one: the person picks. */
    private void look(String id, String repo) {
        String card = id == null ? ADD : id;
        work(card, "Looking at " + repo + "…", () -> {
            List<JSONObject> files = ModuleSources.files(repo);
            if (files.size() == 1) {
                addFile(id, repo, files, files.get(0));
                return;
            }
            String[] names = new String[files.size()];
            for (int i = 0; i < names.length; i++) names[i] = files.get(i).getString("name");
            runOnUiThread(() -> {
                if (isDestroyed()) return;
                new AlertDialog.Builder(this)
                        .setTitle("Which file?")
                        .setItems(names, (d, which) -> work(card, "Downloading " + names[which] + "…",
                                () -> addFile(id, repo, files, files.get(which))))
                        .show();
            });
        });
    }

    private void addFile(String id, String repo, List<JSONObject> files, JSONObject file) throws Exception {
        java.util.Set<String> taken = new java.util.HashSet<>();
        for (Modules.Listed c : Modules.forThisBox(this, onBox)) taken.add(c.id);
        Modules.Listed added = ModuleSources.add(this, repo, files, file, id, taken);
        Modules.Release r = Modules.newest(this, added);
        runOnUiThread(() -> {
            newest.put(added.id, r);
            said.remove(added.id);
        });
    }

    private interface Work {
        void run() throws Exception;
    }

    /** Runs it off the main thread with the words on that card, then what went wrong, if anything. */
    private void work(String card, String words, Work work) {
        if (busy) return;
        busy = true;
        said.put(card, words);
        build();
        new Thread(() -> {
            String failed = null;
            try {
                work.run();
            } catch (IllegalStateException e) {
                failed = e.getMessage();
            } catch (Exception e) {
                android.util.Log.w("Modules", card + ": " + e);
                failed = "Couldn't get it from GitHub. Try again.";
            }
            String why = failed;
            runOnUiThread(() -> {
                busy = false;
                if (why == null) said.remove(card);
                else said.put(card, why);
            });
            show();
        }, "module-look").start();
    }

    private void ask(Modules.Listed c, Modules.OnBox m) {
        if (busy) return;
        boolean update = m != null;
        Modules.Release r = newest.get(c.id);
        String replaces = update && r.name != null && !r.name.equals(m.name) ? " It replaces " + m.name + "." : "";
        new AlertDialog.Builder(this)
                .setTitle((update ? "Update " : "Install ") + c.title + "?")
                .setMessage("Version " + r.version + " from github.com/" + c.repo + ". It runs with full access to the box, "
                        + "after the next restart." + replaces
                        + (update && m.off ? " It also turns it back on." : ""))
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
