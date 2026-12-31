package io.github.expertlizard56.streamingboxkeeper;

import android.app.AlertDialog;
import java.util.Map;

/** Box Settings: Keep my settings (KeepSettings) and Google Assistant switched off (Assistant). */
public class BoxActivity extends Page {

    /** What each switch is doing or last did while the page is open; null for its usual words. */
    private String keepSaid;
    private String assistantSaid;

    @Override
    void draw() {
        screen.start("Box Settings", "This box's own settings.");
        keepSettings();
        assistant();
        screen.settle();
    }

    /** Switched on, it remembers the box as it is right away. */
    private void keepSettings() {
        boolean on = Features.on(this, Features.KEEP_SETTINGS);
        Map<String, String> kept = KeepSettings.remembered(this);
        String status = keepSaid != null ? keepSaid
                : on && kept.isEmpty() ? "Nothing remembered yet: it needs system access (see About)"
                : "Last put back: " + note("lastSettingsFix");
        screen.toggle("Keep my settings", "After a system update, puts back the settings it reset. Your own changes are kept.",
                status, on, turnOn -> {
                    Features.set(this, Features.KEEP_SETTINGS, turnOn);
                    if (turnOn) {
                        keepSaid = "Remembering this box's settings…";
                        new Thread(() -> {
                            KeepSettings.start(this);
                            keepSaid = null;
                            again();
                        }, "keep-settings").start();
                    }
                    draw();
                });
        if (on && !kept.isEmpty()) {
            screen.card("What's remembered", "Frame rate matching, HDR output, screen saver, home screen, the remote helper"
                    + " and the apps you turned off.", kept.size() == 1 ? "1 setting" : kept.size() + " settings", v -> {
                        StringBuilder all = new StringBuilder();
                        for (Map.Entry<String, String> e : kept.entrySet()) {
                            all.append(all.length() == 0 ? "" : "\n").append(KeptSettings.label(e.getKey())).append(": ")
                                    .append(KeptSettings.shown(e.getKey(), e.getValue()));
                        }
                        new AlertDialog.Builder(this, AlertDialog.THEME_DEVICE_DEFAULT_DARK).setTitle("What's Remembered")
                                .setMessage(all).setPositiveButton("OK", null).show();
                    });
        }
    }

    /**
     * Unlike the other switches this one changes one of the box's own apps through the box's own ADB, so it does that
     * as it's flipped, and says so when this box has no Google Assistant.
     */
    private void assistant() {
        Assistant.State state = now == null ? null : now.assistant;
        if (state != null && !state.installed) {
            screen.card("Turn off Google Assistant", "Google Assistant isn't on this box, so there's nothing to switch off.",
                    null, null);
            return;
        }
        boolean off = Features.on(this, Features.ASSISTANT);
        // Switched off but the box doesn't agree (a system update put it back): the next check fixes it.
        String status = assistantSaid != null ? assistantSaid
                : off && state != null && !state.done() ? "Not off yet: the next check switches it off" : null;
        screen.toggle("Turn off Google Assistant", "Voice search inside apps keeps working. If the mic then sends no sound,"
                + " pair the remote again: Settings > Remotes & Accessories, forget it, then hold Back + Home.",
                status, off, turnOff -> {
                    Features.set(this, Features.ASSISTANT, turnOff);
                    assistantSaid = turnOff ? "Turning Google Assistant off…" : "Turning it back on…";
                    draw();
                    new Thread(() -> {
                        try {
                            if (turnOff) Assistant.turnOff(this);
                            else Assistant.turnOn(this);
                            assistantSaid = turnOff ? "Google Assistant is off" : "Google Assistant is back on";
                        } catch (Exception e) {
                            assistantSaid = "Couldn't change it: it needs system access (see About)";
                        }
                        again();
                    }, "assistant").start();
                });
    }

    private void again() {
        runOnUiThread(() -> {
            if (!isDestroyed()) draw();
        });
    }
}
