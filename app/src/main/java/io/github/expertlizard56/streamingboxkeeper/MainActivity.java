package io.github.expertlizard56.streamingboxkeeper;

import android.os.Bundle;

/**
 * The home page: what still needs doing to set the box up (only while something does), then a card for each page with
 * how it stands. Opening it also starts the upkeep (it starts after every boot too).
 */
public class MainActivity extends Page {

    private boolean stepsShown;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        Check.schedule(this);
    }

    @Override
    void draw() {
        screen.start("StreamBox Keeper", "Checking…");
        int todo = 0;
        if (now != null) {
            if (accessCard(true)) todo++;
            if (helperCard(true)) todo++;
            if (tvCard(true)) todo++;
            if (powerCard(true)) todo++;
            if (micCard()) todo++;
            if (inputCard(true)) todo++;
            todo += rootCards();
            if (todo > 0 && !stepsShown) screen.toTop();  // onto the first step when they appear
            stepsShown = todo > 0;
            screen.about(todo == 0 ? "Everything is set up." : todo == 1 ? "One thing needs doing." : todo + " things need doing.");
        }

        screen.card("TV & Remote", "The remote running your TV, the input menu and the remote's buttons.",
                TvConfig.load(this) == null ? "No TV chosen yet"
                        : Features.on(this, Features.REMOTE) ? LinkService.describe(this) : "Off",
                v -> open(RemoteActivity.class));

        int apps = AppSources.load(this).size();
        screen.card("Apps", "Keeps the apps you choose up to date.",
                (Features.on(this, Features.APP_UPDATES) ? "Updates on" : "Updates off") + "  ·  "
                        + (apps == 0 ? "no apps yet" : apps == 1 ? "1 app" : apps + " apps"),
                v -> open(AppsActivity.class));

        if (now != null && now.magisk) {
            screen.card("Magisk Modules", "Install, update, disable or delete them. Never by itself.", null,
                    v -> open(ModulesActivity.class));
        }

        int on = 0;
        for (String f : UpkeepActivity.FEATURES) if (Features.on(this, f)) on++;
        screen.card("Upkeep", "Wi-Fi, nightly cleanup, the weekly restart and sleep.",
                on == 0 ? "All off" : on == UpkeepActivity.FEATURES.length ? "All on"
                        : on + " of " + UpkeepActivity.FEATURES.length + " on", v -> open(UpkeepActivity.class));

        screen.card("Box Settings", "Your settings kept through system updates, and Google Assistant.",
                "Keep my settings " + (Features.on(this, Features.KEEP_SETTINGS) ? "on" : "off")
                        + (now != null && now.assistant != null && !now.assistant.installed ? ""
                                : "  ·  Google Assistant " + (Features.on(this, Features.ASSISTANT) ? "off" : "on")),
                v -> open(BoxActivity.class));

        screen.card("About", "Keeper's own updates and its access to this box.",
                "Version " + Jobs.installedVersion(this, getPackageName()), v -> open(AboutActivity.class));
        screen.settle();
    }
}
