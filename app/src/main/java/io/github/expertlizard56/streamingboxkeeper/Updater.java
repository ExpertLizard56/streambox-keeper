package io.github.expertlizard56.streamingboxkeeper;

import android.content.Context;
import android.util.Log;
import java.io.File;
import java.io.InputStream;
import java.security.MessageDigest;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.json.JSONObject;

/**
 * Keeps StreamBox Keeper itself current from GitHub (its listing in the app updates, AppSources, with app
 * updates switched on; Check asks once a day): it looks at the release SOURCE names, which always holds the newest
 * file, and if that file's version is higher than this one, downloads its APK, checks it against GitHub's own SHA-256, and
 * installs it silently through SelfAdb. Android only accepts it if it's signed with the same key as the installed app,
 * so a copy built by someone else is never replaced by ours (or the other way round).
 */
final class Updater {

    private static final String TAG = "BoxUpdater";
    /** The public repository that holds the box apps, a release each. */
    static final String REPO = "ExpertLizard56/android-tv-boxes";
    /** The release in it that carries streambox-keeper-<version>.apk. */
    private static final String RELEASE = "keeper";
    /** Its page, as the app updates list shows it. */
    static final String SOURCE = "github.com/" + REPO + "/releases/tag/" + RELEASE;
    private static final Pattern FILE = Pattern.compile("streambox-keeper-([\\d.]+)\\.apk");

    private Updater() {
    }

    /** How a self-update check ended, for the main screen's "Update check" line (checkWords). */
    enum Outcome { OFF, UP_TO_DATE, NO_RELEASE, NO_APK, BAD_CHECKSUM, UPDATING, FAILED }

    /**
     * The words for a check's outcome. The detail is the installed version (UP_TO_DATE), the release tag (NO_APK), the
     * new version (UPDATING) or the error (FAILED); it's unused otherwise.
     */
    static String checkWords(Outcome outcome, String detail) {
        switch (outcome) {
            case OFF: return "Off";
            case UP_TO_DATE: return "Up to date (" + detail + ")";
            case NO_RELEASE: return "No release on GitHub yet";
            case NO_APK: return "No app file in release " + detail;
            case BAD_CHECKSUM: return "Download didn't match GitHub's checksum, not installed";
            case UPDATING: return "Updating to " + detail;
            default:
                String why = detail == null || detail.trim().isEmpty() ? "unknown error" : detail.trim();
                if (why.length() > 80) why = why.substring(0, 77) + "...";
                return "Check failed: " + why;
        }
    }

    /** Saves the outcome of a check as the "Update check" line, with Jobs.note's time. */
    static void noteCheck(Context context, Outcome outcome, String detail) {
        Jobs.note(context.getSharedPreferences("keeper", Context.MODE_PRIVATE), "selfUpdateCheck",
                checkWords(outcome, detail));
    }

    /** Looks for a newer release and installs it. Blocks; call off the main thread. */
    static void check(Context context) {
        SelfAdb.allowNetworkWhileAsleep(context);
        try {
            JSONObject release = new JSONObject(Jobs.get("https://api.github.com/repos/" + REPO + "/releases/tags/" + RELEASE));
            String have = Jobs.installedVersion(context, context.getPackageName());
            android.content.SharedPreferences prefs = context.getSharedPreferences("keeper", Context.MODE_PRIVATE);
            String pkg = context.getPackageName();
            JSONObject asset = null;
            String version = null;
            for (int i = 0; i < release.getJSONArray("assets").length(); i++) {
                JSONObject a = release.getJSONArray("assets").getJSONObject(i);
                Matcher file = FILE.matcher(a.getString("name"));
                if (file.matches() && (version == null || Jobs.compare(file.group(1), version) > 0)) {
                    asset = a;
                    version = file.group(1);
                }
            }
            if (asset == null) {
                AppSources.setStatus(prefs, pkg, "Release " + RELEASE + " has no .apk");
                noteCheck(context, Outcome.NO_APK, RELEASE);
                return;
            }
            if (Jobs.compare(version, have) <= 0) {
                AppSources.setStatus(prefs, pkg, "Up to date");
                noteCheck(context, Outcome.UP_TO_DATE, have);
                return;
            }
            Log.i(TAG, "updating " + have + " -> " + version);
            File apk = new File(context.getCacheDir(), "streambox-keeper-update.apk");
            Jobs.download(asset.getString("browser_download_url"), apk);
            if (!Jobs.digestMatches(asset, apk)) {
                Log.w(TAG, "the download doesn't match GitHub's checksum; not installing");
                AppSources.setStatus(prefs, pkg, "Couldn't check: the download didn't match GitHub's checksum");
                noteCheck(context, Outcome.BAD_CHECKSUM, null);
                apk.delete();
                return;
            }
            // Written first: this app stops as it's replaced, so nothing after a successful install runs.
            AppSources.setStatus(prefs, pkg, "Updated to " + version);
            Jobs.note(prefs, "lastAppUpdate", "StreamBox Keeper " + version);
            Jobs.note(prefs, "lastSelfUpdate", have + " -> " + version);
            noteCheck(context, Outcome.UPDATING, version);
            String result = SelfAdb.install(context, apk);
            apk.delete();
            Log.i(TAG, result);
            if (!result.contains("Success")) {
                AppSources.setStatus(prefs, pkg, "Android refused " + version + " (" + result.trim() + ")");
                Jobs.note(prefs, "lastSelfUpdate", have + " -> " + version + " failed: Android refused it");
                noteCheck(context, Outcome.FAILED, "Android refused " + version);
            }
        } catch (java.io.FileNotFoundException e) {
            // GitHub answers 404 while the repository has no such release.
            Log.i(TAG, "no release yet");
            noteCheck(context, Outcome.NO_RELEASE, null);
        } catch (Exception e) {
            Log.i(TAG, "no update now (" + e.getMessage() + ")");
            AppSources.setStatus(context.getSharedPreferences("keeper", Context.MODE_PRIVATE), context.getPackageName(),
                    "Couldn't check: " + e.getMessage());
            noteCheck(context, Outcome.FAILED, e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName());
        }
    }

    /** The file's SHA-256, in lower-case hex. */
    static String sha256(File file) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        try (InputStream in = new java.io.FileInputStream(file)) {
            byte[] buffer = new byte[65536];
            for (int n; (n = in.read(buffer)) > 0; ) digest.update(buffer, 0, n);
        }
        StringBuilder hex = new StringBuilder();
        for (byte b : digest.digest()) hex.append(String.format("%02x", b));
        return hex.toString();
    }
}
