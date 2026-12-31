package io.github.expertlizard56.streamingboxkeeper;

/** About: the version, Keeper's own updates, and its access to the box. */
public class AboutActivity extends Page {

    @Override
    void draw() {
        screen.start("About", "StreamBox Keeper " + Jobs.installedVersion(this, getPackageName()));
        accessCard(false);
        screen.card("Keeper's own updates", "Last check: " + note("selfUpdateCheck"), "Last update: " + note("lastSelfUpdate"),
                null);
        screen.settle();
    }
}
