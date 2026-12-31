package io.github.expertlizard56.streamingboxkeeper;

import android.content.Context;
import android.content.SharedPreferences;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * The modules the person added to the Magisk page (Modules) by their GitHub page, like AppSources for apps. When a
 * release has several files, the one chosen is remembered by its name without the version (shape). A new release's
 * file is downloaded once to read its version; nothing here installs anything.
 * What it throws as IllegalStateException is worded for the screen.
 */
final class ModuleSources {

    private ModuleSources() {
    }

    static List<Modules.Listed> load(Context context) {
        List<Modules.Listed> list = new ArrayList<>();
        try {
            JSONArray saved = new JSONArray(prefs(context).getString("moduleSources", "[]"));
            for (int i = 0; i < saved.length(); i++) {
                JSONObject m = saved.getJSONObject(i);
                list.add(own(m.getString("id"), m.getString("name"), m.getString("repo"), m.getString("shape")));
            }
        } catch (Exception e) {
            android.util.Log.w("Modules", "added modules unreadable: " + e);
        }
        return list;
    }

    private static Modules.Listed own(String id, String name, String repo, String shape) {
        return new Modules.Listed(id, name, "From github.com/" + repo + ".", repo, shape, null, null);
    }

    static void remove(Context context, String id) {
        List<Modules.Listed> list = load(context);
        list.removeIf(m -> m.id.equals(id));
        save(context, list);
        prefs(context).edit().remove("moduleSeen." + id).apply();
    }

    private static void save(Context context, List<Modules.Listed> list) {
        JSONArray saved = new JSONArray();
        try {
            for (Modules.Listed m : list) {
                saved.put(new JSONObject().put("id", m.id).put("name", m.title).put("repo", m.repo).put("shape", m.file));
            }
        } catch (Exception ignored) {
        }
        prefs(context).edit().putString("moduleSources", saved.toString()).apply();
    }

    /** The .zip files of the newest release. */
    static List<JSONObject> files(String repo) throws Exception {
        JSONObject release;
        try {
            release = new JSONObject(Jobs.get("https://api.github.com/repos/" + repo + "/releases/latest"));
        } catch (java.io.FileNotFoundException e) {
            throw new IllegalStateException("GitHub has no release at " + repo + ".");
        }
        JSONArray assets = release.getJSONArray("assets");
        List<JSONObject> zips = new ArrayList<>();
        for (int i = 0; i < assets.length(); i++) {
            JSONObject asset = assets.getJSONObject(i);
            if (asset.getString("name").toLowerCase(Locale.ROOT).endsWith(".zip")) zips.add(asset);
        }
        if (zips.isEmpty()) throw new IllegalStateException("The newest release at " + repo + " has no .zip.");
        return zips;
    }

    /** The file's name with its version, build number and commit taken out, so the next release's file matches. */
    static String shape(String name) {
        return name.toLowerCase(Locale.ROOT)
                .replaceAll("(?<![a-z0-9])(?:(?:v|r|rc|beta|alpha|build)?[0-9]+|(?=[a-f]*[0-9])[0-9a-f]{7,40})(?![a-z0-9])", "#")
                .replaceAll("#(?:[^a-z0-9#]#)+", "#");
    }

    /**
     * Puts the module in this file of the repo's newest release on the list, in place of what was there for it.
     * mustBe: the id it has to have, or null for any. Downloads the file. taken: ids already on the page.
     */
    static Modules.Listed add(Context context, String repo, List<JSONObject> files, JSONObject file, String mustBe,
            java.util.Set<String> taken) throws Exception {
        String shape = shape(file.getString("name"));
        int alike = 0;
        for (JSONObject f : files) if (shape(f.getString("name")).equals(shape)) alike++;
        if (alike > 1) {
            throw new IllegalStateException("Not added: only numbers tell this release's files apart, so its updates "
                    + "can't be followed.");
        }
        Modules.Release r = read(context, file);
        if (mustBe != null && !mustBe.equals(r.id)) {
            throw new IllegalStateException("That's a different module (" + r.name + ").");
        }
        if (mustBe == null && taken.contains(r.id)) {
            throw new IllegalStateException(r.name + " is already on this page.");
        }
        Modules.Listed added = own(r.id, r.name, repo, shape);
        List<Modules.Listed> list = load(context);
        list.removeIf(m -> m.id.equals(r.id));
        list.add(added);
        save(context, list);
        remember(context, r);
        return added;
    }

    /** The newest release of an added module: read from its file the first time, remembered after that. */
    static Modules.Release newest(Context context, Modules.Listed c) throws Exception {
        JSONObject file = null;
        for (JSONObject f : files(c.repo)) {
            if (!shape(f.getString("name")).equals(c.file)) continue;
            if (file != null) throw new IllegalStateException("The newest release has more than one file like yours. "
                    + "Press OK to choose again.");
            file = f;
        }
        if (file == null) {
            throw new IllegalStateException("The newest release has no file like yours. Press OK to choose again.");
        }
        String seen = prefs(context).getString("moduleSeen." + c.id, null);
        if (seen != null) {
            JSONObject s = new JSONObject(seen);
            if (s.getString("mark").equals(mark(file))) {
                Modules.Release r = new Modules.Release();
                r.id = c.id;
                r.name = s.getString("name");
                r.version = s.getString("version");
                r.code = s.getLong("code");
                r.url = file.getString("browser_download_url");
                r.sha256 = s.getString("sha256");
                r.mark = s.getString("mark");
                return r;
            }
        }
        Modules.Release r = read(context, file);
        if (!r.id.equals(c.id)) throw new IllegalStateException("Its newest release is a different module (" + r.name + ").");
        remember(context, r);
        return r;
    }

    /** Changes when the maker replaces the file, even under the same name. */
    private static String mark(JSONObject file) {
        return file.optLong("id") + " " + file.optString("updated_at");
    }

    private static void remember(Context context, Modules.Release r) throws Exception {
        prefs(context).edit().putString("moduleSeen." + r.id, new JSONObject().put("mark", r.mark).put("name", r.name)
                .put("version", r.version).put("code", r.code).put("sha256", r.sha256).toString()).apply();
    }

    /** Downloads the file and reads which module and version it is. */
    private static Modules.Release read(Context context, JSONObject file) throws Exception {
        File zip = new File(context.getCacheDir(), "module-look.zip");
        try {
            Modules.Release r = new Modules.Release();
            r.url = file.getString("browser_download_url");
            Jobs.download(r.url, zip);
            if (!Jobs.digestMatches(file, zip)) {
                throw new IllegalStateException("The download doesn't match the file on GitHub.");
            }
            // An older file on GitHub has no SHA-256 listed; the install must then match this download.
            r.sha256 = Updater.sha256(zip);
            r.mark = mark(file);
            Map<String, String> prop = prop(zip);
            r.id = prop.getOrDefault("id", "");
            if (!r.id.matches("[a-zA-Z][a-zA-Z0-9._-]+")) {
                throw new IllegalStateException(file.getString("name") + " isn't a Magisk module.");
            }
            r.name = prop.getOrDefault("name", r.id);
            r.version = prop.getOrDefault("version", "");
            r.code = Modules.code(prop.get("versionCode"));
            return r;
        } finally {
            zip.delete();
        }
    }

    /** What the module says about itself (module.prop); empty if the file isn't a module. */
    static Map<String, String> prop(File file) throws Exception {
        Map<String, String> prop = new HashMap<>();
        try (ZipFile zip = new ZipFile(file)) {
            ZipEntry entry = zip.getEntry("module.prop");
            if (entry == null) return prop;
            for (String line : new String(Streams.readAll(zip.getInputStream(entry)), StandardCharsets.UTF_8).split("\n")) {
                int eq = line.indexOf('=');
                if (eq > 0) prop.put(line.substring(0, eq).trim(), line.substring(eq + 1).trim());
            }
        } catch (java.util.zip.ZipException e) {
            android.util.Log.w("Modules", "not a zip: " + e.getMessage());
        }
        return prop;
    }

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences("keeper", Context.MODE_PRIVATE);
    }
}
