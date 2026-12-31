package io.github.expertlizard56.streamingboxkeeper;

import android.content.Context;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Magisk modules, on a box that already has Magisk: what's on the box, and installing or updating the ones on LISTED
 * from their makers' GitHub releases. The newest version is looked up each time the page opens, so a new one needs no
 * StreamBox Keeper update. A module runs as root, so nothing here is automatic: ModulesActivity installs one only when
 * the person presses it, and only the file GitHub lists, by its SHA-256. The modules themselves refuse a system they
 * don't know.
 */
final class Modules {

    /** A module this page can install, for this box model. */
    static final class Listed {
        final String id;
        final String title;
        final String about;
        final String repo;
        /** The release file's name up to its version. */
        final String file;
        final String device;
        /** Only an update, for a box whose module has this name (its other variants share the id), or null. */
        final String updates;

        Listed(String id, String title, String about, String repo, String file, String device, String updates) {
            this.id = id;
            this.title = title;
            this.about = about;
            this.repo = repo;
            this.file = file;
            this.device = device;
            this.updates = updates;
        }
    }

    /** A module's newest release on GitHub. */
    static final class Release {
        String version;
        String url;
        String sha256;
    }

    /** The Onn 4K Pro (2026). */
    private static final String ONN_PRO_2026 = "jarvis2";

    private static final Listed[] LISTED = {
        new Listed("onn_dvfel", "Dolby Vision FEL", "Full picture detail from Dolby Vision profile 7 films.",
                "kushmint/ONN4k-Dolby-Vision-FEL", "onn-dvfel-magisk-", ONN_PRO_2026, null),
        new Listed("onn_video_fix", "Video Playback Fix", "Stops the stutter that starts after about 70 minutes of video.",
                "kushmint/ONN4k-Video-Playback-Fix", "onn-video-fix-", ONN_PRO_2026, null),
        // Replaces Google Play Services and the Play Store, so it's never offered to a box that doesn't have it.
        new Listed("noogle-microg", "microG (Noogle Catfish)", "Stands in for Google Play Services. About 100 MB.",
                "SelfRef/noogle-magisk", "noogle-microg-catfish-", ONN_PRO_2026, "Noogle microG Catfish"),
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

    /** The listed modules made for this box model, given what's on it. */
    static List<Listed> forThisBox(Map<String, OnBox> onBox) {
        List<Listed> list = new ArrayList<>();
        for (Listed c : LISTED) {
            OnBox m = onBox.get(c.id);
            if (!c.device.equals(android.os.Build.DEVICE)) continue;
            if (c.updates == null || (m != null && c.updates.equals(m.name))) list.add(c);
        }
        return list;
    }

    /** The module's newest release; throws if GitHub can't be reached or doesn't give the file and its SHA-256. */
    static Release newest(Listed c) throws Exception {
        JSONObject release = new JSONObject(Jobs.get("https://api.github.com/repos/" + c.repo + "/releases/latest"));
        JSONArray assets = release.getJSONArray("assets");
        for (int i = 0; i < assets.length(); i++) {
            JSONObject asset = assets.getJSONObject(i);
            String name = asset.getString("name");
            String digest = asset.optString("digest", "");
            // Only the version may follow the name: other variants' names can start the same way.
            if (!name.startsWith(c.file) || !name.substring(c.file.length()).matches("v?[0-9][0-9.]*\\.zip")
                    || !digest.matches("sha256:[0-9a-f]{64}")) {
                continue;
            }
            Release r = new Release();
            r.version = name.substring(c.file.length(), name.length() - ".zip".length()).replaceFirst("^v", "");
            r.url = asset.getString("browser_download_url");
            r.sha256 = digest.substring("sha256:".length());
            return r;
        }
        throw new java.io.IOException("no file for it in " + release.optString("tag_name"));
    }

    /**
     * Downloads the release and has Magisk install it; it runs from the next restart. Root copies it to its own
     * folder first and checks that copy, so what's installed is the file GitHub lists. Throws with what went wrong.
     */
    static void install(Context context, Listed c, Release r) throws Exception {
        File zip = new File(context.getCacheDir(), "module.zip");
        try {
            Jobs.download(r.url, zip);
            if (!Updater.sha256(zip).equalsIgnoreCase(r.sha256)) {
                throw new java.io.IOException("the download doesn't match the file on GitHub");
            }
            if (!isModule(zip, c)) throw new java.io.IOException("the download is a different module");
            String copy = "/data/adb/streambox-keeper-module.zip";
            String out = Core.adbShell(SelfAdb.keyDir(context), "127.0.0.1", 5555, "su -c 'cp " + zip.getPath() + " "
                    + copy + " && echo \"" + r.sha256 + "  " + copy + "\" | sha256sum -c - && magisk --install-module "
                    + copy + " && echo keeper=installed; rm -f " + copy + "'", INSTALL_MS);
            android.util.Log.i("Modules", c.id + ": " + out.trim());
            if (!out.contains("keeper=installed")) throw new java.io.IOException(reason(out));
        } finally {
            zip.delete();
        }
    }

    /** Whether the file says it's this module, and the same variant of it. */
    private static boolean isModule(File file, Listed c) throws Exception {
        try (ZipFile zip = new ZipFile(file)) {
            ZipEntry entry = zip.getEntry("module.prop");
            if (entry == null) return false;
            List<String> lines = Arrays.asList(new String(Streams.readAll(zip.getInputStream(entry)),
                    StandardCharsets.UTF_8).split("\\s*\\n"));
            return lines.contains("id=" + c.id) && (c.updates == null || lines.contains("name=" + c.updates));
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
