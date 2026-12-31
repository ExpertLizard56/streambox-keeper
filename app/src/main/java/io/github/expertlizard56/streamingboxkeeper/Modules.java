package io.github.expertlizard56.streamingboxkeeper;

import android.content.Context;
import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.json.JSONObject;

/**
 * Magisk modules, on a box that already has Magisk: what's on the box, and installing the ones on CHECKED. A module
 * runs as root, so nothing here is automatic: ModulesActivity installs one only when the person presses it, and only
 * the exact file named here, by its SHA-256. A newer release waits until its code has been read and its line below is
 * changed, which reaches boxes as a StreamBox Keeper update.
 */
final class Modules {

    /** A module whose code has been read: this one file, for these system builds of this box model. */
    static final class Checked {
        final String id;
        final String title;
        final String about;
        final String repo;
        final String tag;
        final String file;
        final String version;
        final String sha256;
        final String device;
        /** The system builds it knows, or null if it doesn't depend on the build. */
        final List<String> builds;
        /** The id of a module this one can't work without, or null. */
        final String needs;
        /** Only an update, for a box whose module has this name (its other variants share the id), or null. */
        final String updates;

        Checked(String id, String title, String about, String repo, String tag, String file, String version,
                String sha256, String device, List<String> builds, String needs,
                String updates) {
            this.id = id;
            this.title = title;
            this.about = about;
            this.repo = repo;
            this.tag = tag;
            this.file = file;
            this.version = version;
            this.sha256 = sha256;
            this.device = device;
            this.builds = builds;
            this.needs = needs;
            this.updates = updates;
        }
    }

    /** The Onn 4K Pro (2026), and its builds these modules know: Canada, then the US. */
    private static final String ONN_PRO_2026 = "jarvis2";
    private static final List<String> ONN_BUILDS = Arrays.asList("15016191", "15640252");

    static final Checked[] CHECKED = {
        new Checked("onn_dvfel", "Dolby Vision FEL", "Full picture detail from Dolby Vision profile 7 films.",
                "kushmint/ONN4k-Dolby-Vision-FEL", "v2026.12.28.1", "onn-dvfel-magisk-2026.12.28.1.zip",
                "2026.12.28.1", "a036cfaeed0972104f63c9eba493e8f30802f38c8f8551b41df053d04d94d646",
                ONN_PRO_2026, ONN_BUILDS, null, null),
        new Checked("onn_video_fix", "Video Playback Fix", "Stops the stutter that starts after about 70 minutes of video.",
                "kushmint/ONN4k-Video-Playback-Fix", "v1.0", "onn-video-fix-v1.0.zip",
                "1.0", "c2a9094e47a3d03ceed299883087681dca7d2b4a4c36b834807cfa677cea1e22",
                ONN_PRO_2026, ONN_BUILDS, null, null),
        // Replaces Google Play Services and the Play Store, so it's never offered to a box that doesn't have it.
        new Checked("noogle-microg", "microG (Noogle Catfish)", "Stands in for Google Play Services. About 100 MB.",
                "SelfRef/noogle-magisk", "v2026.11.13", "noogle-microg-catfish-v2026.11.13.zip",
                "2026.11.13", "0aea9ca30f8ccbfbe3ddfadcec2ac10034db5a240ea93fe88d78f525fe2e7b4e",
                ONN_PRO_2026, null, null, "Noogle microG Catfish"),
    };

    /** A module on the box. */
    static final class OnBox {
        String name;
        String version;
        /** Installed or updated, and running from the next restart. */
        boolean waiting;
        boolean off;
        boolean leaving;
    }

    private static final int INSTALL_MS = 300_000;

    private Modules() {
    }

    /** Whether this box has Magisk. Doesn't ask for root, so Magisk shows nothing. */
    static boolean magisk(Context context) {
        try {
            return SelfAdb.shell(context, "command -v magisk").contains("/magisk");
        } catch (Exception e) {
            return false;
        }
    }

    /** The modules on the box by id; throws if Magisk doesn't give the box's shell root (it may ask on screen). */
    static Map<String, OnBox> onBox(Context context) throws Exception {
        String out = SelfAdb.shell(context, "su -c 'echo root=$(id -u); cd /data/adb || exit;"
                + " for p in modules/*/module.prop modules_update/*/module.prop; do [ -f $p ] || continue;"
                + " d=${p%/module.prop}; echo dir=$d; grep -E \"^(name|version)=\" $p;"
                + " for f in update disable remove; do [ -e $d/$f ] && echo flag=$f; done; done; echo end=1'");
        if (!out.contains("root=0") || !out.contains("end=1")) throw new java.io.IOException("no root: " + out.trim());
        Map<String, OnBox> found = new LinkedHashMap<>();
        OnBox m = null;
        for (String line : out.split("\\r?\\n")) {
            int eq = line.indexOf('=');
            if (eq < 0) continue;
            String key = line.substring(0, eq);
            String value = line.substring(eq + 1).trim();
            if (key.equals("dir")) {
                String id = value.substring(value.indexOf('/') + 1);
                m = found.get(id);
                if (m == null) found.put(id, m = new OnBox());
                if (value.startsWith("modules_update/")) m.waiting = true;
            } else if (m == null) {
                continue;
            } else if (key.equals("name")) {
                m.name = value;
            } else if (key.equals("version")) {
                m.version = value;
            } else if (key.equals("flag")) {
                if (value.equals("update")) m.waiting = true;
                if (value.equals("disable")) m.off = true;
                if (value.equals("remove")) m.leaving = true;
            }
        }
        return found;
    }

    /** The checked modules made for this box model, given what's on it. */
    static List<Checked> forThisBox(Map<String, OnBox> onBox) {
        List<Checked> list = new ArrayList<>();
        for (Checked c : CHECKED) {
            OnBox m = onBox.get(c.id);
            if (!c.device.equals(android.os.Build.DEVICE)) continue;
            if (c.updates == null || (m != null && c.updates.equals(m.name))) list.add(c);
        }
        return list;
    }

    static boolean knowsThisBuild(Checked c) {
        return c.builds == null || c.builds.contains(android.os.Build.VERSION.INCREMENTAL);
    }

    /** The newest release's tag on GitHub if it's newer than the checked one, else null (also when GitHub can't say). */
    static String newerRelease(Checked c) {
        try {
            String tag = new JSONObject(Jobs.get("https://api.github.com/repos/" + c.repo + "/releases/latest"))
                    .getString("tag_name");
            return Jobs.compare(tag, c.version) > 0 ? tag : null;
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * Downloads the checked file and has Magisk install it; it runs from the next restart. Root copies it to its own
     * folder first and checks that copy, so what's installed is what was checked. Throws with what went wrong.
     */
    static void install(Context context, Checked c) throws Exception {
        File zip = new File(context.getCacheDir(), "module.zip");
        try {
            Jobs.download("https://github.com/" + c.repo + "/releases/download/" + c.tag + "/" + c.file, zip);
            if (!Updater.sha256(zip).equalsIgnoreCase(c.sha256)) {
                throw new java.io.IOException("the download isn't the file that was checked");
            }
            String copy = "/data/adb/streambox-keeper-module.zip";
            String out = Core.adbShell(SelfAdb.keyDir(context), "127.0.0.1", 5555, "su -c 'cp " + zip.getPath() + " "
                    + copy + " && echo \"" + c.sha256 + "  " + copy + "\" | sha256sum -c - && magisk --install-module "
                    + copy + " && echo keeper=installed; rm -f " + copy + "'", INSTALL_MS);
            android.util.Log.i("Modules", c.id + ": " + out.trim());
            if (!out.contains("keeper=installed")) throw new java.io.IOException(reason(out));
        } finally {
            zip.delete();
        }
    }

    /** The module's own words for refusing ("! ..."), or Magisk's last line. */
    private static String reason(String out) {
        String last = "Magisk gave no answer";
        for (String line : out.split("\\r?\\n")) {
            if (line.startsWith("!")) return line.substring(1).trim();
            if (!line.trim().isEmpty()) last = line.trim();
        }
        return last;
    }
}
