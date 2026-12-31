package io.github.expertlizard56.streamingboxkeeper;

/** Upkeep: the jobs that look after the box while it sleeps, each with its switch and what it last did. */
public class UpkeepActivity extends Page {

    static final String[] FEATURES = {Features.WIFI, Features.CLEANUP, Features.RESTART};

    @Override
    void draw() {
        screen.start("Upkeep", "Looks after the box while it sleeps.");
        feature(Features.WIFI, "Back on Wi-Fi after a drop",
                "Rejoins within 5 minutes. If that fails: Wi-Fi off and on, then one restart while the TV is off.",
                "Last: " + note("lastRejoin"));
        feature(Features.CLEANUP, "Nightly cleanup", "Closes background apps after 3 AM, once the box has slept 30 minutes.", "Last: " + note("lastTidy"));
        feature(Features.RESTART, "Weekly restart when needed", "After 3 AM while the box sleeps, only if memory is full and the TV is off.",
                "Last: " + note("lastRestart"));
        screen.settle();
    }
}
