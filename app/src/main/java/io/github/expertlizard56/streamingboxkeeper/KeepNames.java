package io.github.expertlizard56.streamingboxkeeper;

import android.content.ComponentName;
import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** The names of apps and their parts for What's remembered; one that has no name, or is gone, by its package name. */
final class KeepNames {

    private KeepNames() {
    }

    /** The app of a package name or a component. */
    static String app(Context context, String value) {
        String pkg = pkg(value);
        PackageManager pm = context.getPackageManager();
        try {
            ApplicationInfo app = pm.getApplicationInfo(pkg, PackageManager.MATCH_DISABLED_COMPONENTS);
            String name = pm.getApplicationLabel(app).toString().trim();
            // Android gives an app without a name its class name.
            if (name.isEmpty() || name.equals(app.className)) return pkg;
            // Some parts of the system all call themselves "Android System".
            boolean system = !pkg.equals("android")
                    && name.contentEquals(pm.getApplicationLabel(pm.getApplicationInfo("android", 0)));
            return system ? name + " (" + pkg + ")" : name;
        } catch (PackageManager.NameNotFoundException e) {
            return pkg;
        }
    }

    /** Services: each one's own name and its app's, "Home button (My Launcher)". */
    static String parts(Context context, String list) {
        PackageManager pm = context.getPackageManager();
        List<String> names = new ArrayList<>();
        for (String s : KeptSettings.set(list)) {
            String app = app(context, s);
            String own = "";
            try {
                own = pm.getServiceInfo(ComponentName.unflattenFromString(s), PackageManager.MATCH_DISABLED_COMPONENTS)
                        .loadLabel(pm).toString().trim();
            } catch (Exception ignored) {
                // Gone from the box, or not a component: the app's name will do.
            }
            names.add(own.isEmpty() || own.equals(app) ? app : own + " (" + app + ")");
        }
        return String.join(", ", names);
    }

    /** Apps by name, in order. Two with the same name also get their package names. */
    static String apps(Context context, String list) {
        List<String> packages = new ArrayList<>(KeptSettings.set(list));
        List<String> names = new ArrayList<>();
        for (String p : packages) names.add(app(context, p));
        List<String> all = new ArrayList<>();
        for (int i = 0; i < names.size(); i++) {
            boolean twice = Collections.frequency(names, names.get(i)) > 1;
            all.add(twice ? names.get(i) + " (" + packages.get(i) + ")" : names.get(i));
        }
        all.sort(String.CASE_INSENSITIVE_ORDER);
        return String.join(", ", all);
    }

    /** Whether the app of a package name or a component is on the box, turned off or not. */
    static boolean installed(Context context, String value) {
        try {
            context.getPackageManager().getApplicationInfo(pkg(value), PackageManager.MATCH_DISABLED_COMPONENTS);
            return true;
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        }
    }

    private static String pkg(String value) {
        int slash = value.indexOf('/');
        return slash < 0 ? value : value.substring(0, slash);
    }
}
