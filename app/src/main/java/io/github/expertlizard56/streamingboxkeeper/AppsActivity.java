package io.github.expertlizard56.streamingboxkeeper;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.os.Bundle;
import android.text.InputType;
import android.widget.EditText;
import android.widget.LinearLayout;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeMap;

/**
 * The apps kept up to date (AppSources): the switch for it, then each with where its updates come from and what the last look found. OK on
 * one: change its link or stop updating it. "Add an app": pick one of the box's apps, then say where its updates come
 * from (a GitHub page or a direct .apk link; the known ones are filled in).
 */
public class AppsActivity extends Activity {

    private Screen screen;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        screen = new Screen(this);
    }

    @Override
    protected void onResume() {
        super.onResume();
        build();
    }

    private void build() {
        String last = getSharedPreferences("keeper", MODE_PRIVATE).getString("lastAppUpdate", "Not Yet");
        boolean on = Features.on(this, Features.APP_UPDATES);
        screen.start("Apps To Keep Updated", "Press OK on an app to change where its updates come from, or to stop them.");
        screen.toggle("Keep apps up to date", "Checked once a day. An update installs when its app isn't on screen or playing"
                + " sound.", on ? "Last: " + last : "Nothing here is checked while this is off", on, now -> {
                    Features.set(this, Features.APP_UPDATES, now);
                    build();
                });
        for (AppSources.App app : AppSources.load(this)) {
            screen.card(AppSources.label(this, app.pkg), app.source, AppSources.status(this, app.pkg),
                    v -> changeOrRemove(app));
        }
        screen.card("+  Add an app", "Any app on this box: from its Downloader code, its GitHub page, or a link to its .apk",
                null, v -> pickApp());
        screen.toggle("Let apps update themselves through Keeper", "An app that asks can hand over its own new version to be"
                + " installed. Only its own, signed the same way.", null, Features.on(this, Features.INSTALL_FOR_APPS),
                now -> Features.set(this, Features.INSTALL_FOR_APPS, now));
        screen.settle();
    }

    private void changeOrRemove(AppSources.App app) {
        if (app.pkg.equals(getPackageName())) {  // its updates only come from its own GitHub page
            new AlertDialog.Builder(this, AlertDialog.THEME_DEVICE_DEFAULT_DARK)
                    .setTitle(AppSources.label(this, app.pkg))
                    .setItems(new String[] {"Stop updating it"}, (d, which) -> {
                        AppSources.remove(this, app.pkg);
                        build();
                    })
                    .show();
            return;
        }
        new AlertDialog.Builder(this, AlertDialog.THEME_DEVICE_DEFAULT_DARK)
                .setTitle(AppSources.label(this, app.pkg))
                .setItems(new String[] {"Change where updates come from", "Stop updating it"}, (d, which) -> {
                    if (which == 0) askSource(app.pkg, app.source);
                    else {
                        AppSources.remove(this, app.pkg);
                        build();
                    }
                })
                .show();
    }

    /** The box's apps with a home screen tile, not already listed, by name. */
    private void pickApp() {
        PackageManager pm = getPackageManager();
        Set<String> listed = new java.util.HashSet<>();
        for (AppSources.App app : AppSources.load(this)) listed.add(app.pkg);
        TreeMap<String, String> apps = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        for (String category : new String[] {Intent.CATEGORY_LEANBACK_LAUNCHER, Intent.CATEGORY_LAUNCHER}) {
            for (ResolveInfo info : pm.queryIntentActivities(new Intent(Intent.ACTION_MAIN).addCategory(category), 0)) {
                String pkg = info.activityInfo.packageName;
                boolean system = (info.activityInfo.applicationInfo.flags & android.content.pm.ApplicationInfo.FLAG_SYSTEM) != 0;
                if (system || listed.contains(pkg)) continue;
                apps.put(info.loadLabel(pm).toString() + " ", pkg);
            }
        }
        if (apps.isEmpty()) {
            new AlertDialog.Builder(this, AlertDialog.THEME_DEVICE_DEFAULT_DARK)
                    .setMessage("No other installed apps to add.").setPositiveButton("OK", null).show();
            return;
        }
        List<String> names = new ArrayList<>(apps.keySet());
        List<String> pkgs = new ArrayList<>(apps.values());
        new AlertDialog.Builder(this, AlertDialog.THEME_DEVICE_DEFAULT_DARK)
                .setTitle("Which App?")
                .setItems(names.toArray(new String[0]), (d, which) -> {
                    String pkg = pkgs.get(which);
                    if (pkg.equals(getPackageName())) {
                        AppSources.add(this, pkg, knownSource(pkg));
                        build();
                    } else {
                        askSource(pkg, knownSource(pkg));
                    }
                })
                .show();
    }

    private static String knownSource(String pkg) {
        for (String[] known : AppSources.KNOWN) if (known[0].equals(pkg)) return known[1];
        return "";
    }

    /** Where updates come from: typed with the on-screen keyboard (or a phone's, through the Google TV app). */
    private void askSource(String pkg, String now) {
        EditText field = new EditText(this);
        field.setInputType(InputType.TYPE_TEXT_VARIATION_URI);
        field.setSingleLine(true);
        field.setHint("Downloader code, github.com/owner/app, or https://.../app.apk");
        field.setText(now);
        field.setSelection(field.getText().length());
        LinearLayout box = new LinearLayout(this);
        box.setPadding(dp(24), dp(8), dp(24), 0);
        box.addView(field, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        new AlertDialog.Builder(this, AlertDialog.THEME_DEVICE_DEFAULT_DARK)
                .setTitle("Where Do " + AppSources.label(this, pkg) + "'s Updates Come From?")
                .setMessage("Its Downloader code (the numbers you type into Downloader), its GitHub page, or a direct link to its .apk file.")
                .setView(box)
                .setPositiveButton("Save", (d, w) -> {
                    String source = field.getText().toString();
                    if (!AppSources.validSource(source)) {
                        new AlertDialog.Builder(this, AlertDialog.THEME_DEVICE_DEFAULT_DARK)
                                .setMessage("That isn't a Downloader code, a GitHub page or a link. Try again.")
                                .setPositiveButton("OK", (d2, w2) -> askSource(pkg, source)).show();
                        return;
                    }
                    AppSources.add(this, pkg, source);
                    build();
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
