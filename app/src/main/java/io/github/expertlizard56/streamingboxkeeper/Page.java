package io.github.expertlizard56.streamingboxkeeper;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.os.Bundle;
import android.provider.Settings;
import android.text.SpannableStringBuilder;
import android.view.View;

/**
 * A page whose cards depend on how the box is set up (SetUp). Drawn at once from what was last known, then again when
 * the box has been read, each time it comes back (after the box's question or a settings page is answered). Also has
 * the set-up cards, which the home page shows while they need doing and the pages they belong to always show.
 */
abstract class Page extends Activity {

    Screen screen;
    /** Null until the box has been read for the first time. */
    SetUp now;

    /** Draws the page: screen.start, the cards, screen.settle. */
    abstract void draw();

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        screen = new Screen(this);
        now = SetUp.last;
    }

    @Override
    protected void onResume() {
        super.onResume();
        draw();
        look();
    }

    /** Reads the box again, then draws the page again. */
    final void look() {
        new Thread(() -> {
            SetUp read = SetUp.read(this);
            redraw(read);
        }, "status").start();
    }

    private void redraw(SetUp read) {
        runOnUiThread(() -> {
            if (isDestroyed()) return;
            now = read;
            draw();
        });
    }

    final boolean allowed() {
        return now != null && now.allowed;
    }

    /** What a job last did, from its note. */
    final String note(String key) {
        return getSharedPreferences("keeper", MODE_PRIVATE).getString(key, "Not Yet");
    }

    final void open(Class<? extends Activity> page) {
        startActivity(new Intent(this, page));
    }

    final void openSettings(String action) {
        try {
            startActivity(new Intent(action));
        } catch (Exception e) {
            startActivity(new Intent(Settings.ACTION_SETTINGS));
        }
    }

    /** A feature's switch (Features). */
    final void feature(String feature, String title, String detail, String status) {
        screen.toggle(title, detail, status, Features.on(this, feature), on -> Features.set(this, feature, on));
    }

    // ---- The set-up cards. Each returns whether it needs doing; with onlyTodo it's drawn only then. ----

    /** System access: the box's own debugging, allowed once. */
    final boolean accessCard(boolean onlyTodo) {
        if (now == null) return false;
        if (!now.debugging) {
            screen.todo("Turn on network debugging",
                    "Settings > System > About: press Build seven times. Then Settings > System > Developer options: "
                            + "turn on Network debugging (or USB debugging on boxes without it).",
                    "Press OK to open Developer options",
                    v -> openSettings(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS));
            return true;
        }
        if (!now.allowed) {
            screen.todo("Allow system access",
                    "The box asks \"Allow USB debugging?\". Tick Always allow, then Allow.", "Press OK to be asked", v -> {
                        Screen.say(v, "Answer on the screen…");
                        new Thread(() -> {
                            SelfAdb.allowed(this);  // the box asks; waits for the answer
                            redraw(SetUp.read(this));
                        }, "ask").start();
                    });
            return true;
        }
        if (!onlyTodo) screen.card("System access", "Keeper's connection to this box.", "Allowed", null);
        return false;
    }

    /** The remote helper, an accessibility service, switched on through system access when that's allowed. */
    final boolean helperCard(boolean onlyTodo) {
        if (!SetUp.helperOn(this)) {
            boolean can = allowed();
            screen.todo("Turn on the remote helper", can ? "Lets this box's remote run the TV."
                            : "Lets this box's remote run the TV. Settings > Accessibility > StreamBox Keeper: turn it on.",
                    can ? "Press OK to turn it on" : "Press OK to open Accessibility", v -> {
                        if (!can) {
                            openSettings(Settings.ACTION_ACCESSIBILITY_SETTINGS);
                            return;
                        }
                        Screen.say(v, "Turning it on…");
                        new Thread(() -> {
                            SetUp.turnHelperOn(this);
                            redraw(SetUp.read(this));
                        }, "helper").start();
                    });
            return true;
        }
        if (!onlyTodo) screen.card("Remote helper", "Lets this box's remote run the TV.", "On", null);
        return false;
    }

    /** Which TV: found alone when it's clear, else picked from a list. */
    final boolean tvCard(boolean onlyTodo) {
        TvConfig tv = TvConfig.load(this);
        View.OnClickListener pick = v -> open(SetupActivity.class);
        if (tv == null) {
            screen.todo("Choose your TV", "A Roku TV or Fire TV on your network. Keeper usually finds it by itself.",
                    "Press OK to find it", pick);
            return true;
        }
        if (!onlyTodo) screen.card("Your TV", "The TV this box is plugged into.", LinkService.describe(this), pick);
        return false;
    }

    /** The remote's own power and volume buttons, set up in Google TV's own steps (RemoteSetup). */
    final boolean powerCard(boolean onlyTodo) {
        if (!RemoteSetup.available(this)) return false;
        RemoteSetup remote = now == null ? null : now.remote;
        String about = "The remote turns the TV on and off and sets its volume. Google TV asks which TV or soundbar you have.";
        View.OnClickListener wizard = v -> openSettings(RemoteSetup.WIZARD);
        if (remote != null && !remote.done()) {
            screen.todo("Set up power and volume", about, "Power " + RemoteSetup.words(remote.power) + ", volume "
                    + RemoteSetup.words(remote.volume) + ". Press OK to set up", wizard);
            return true;
        }
        if (!onlyTodo) {
            screen.card("Power and volume", about, remote == null ? null
                    : "Power " + RemoteSetup.words(remote.power) + ", volume " + RemoteSetup.words(remote.volume), wizard);
        }
        return false;
    }

    /** The remote's mic: bonded, but Google TV's remote service never set it up (RemoteMic). Only said when it's so. */
    final boolean micCard() {
        if (now == null || now.mic == null || now.mic.broken == null) return false;
        screen.todo("The remote's mic isn't set up", "Voice search won't hear you. Settings > Remotes & Accessories: forget "
                        + now.mic.broken + ", then hold Back + Home until its light blinks.",
                "Press OK to open settings", v -> openSettings(Settings.ACTION_BLUETOOTH_SETTINGS));
        return true;
    }

    /** What a rooted box lost (RootWatch); returns how many cards. OK offers to stop the warning. */
    final int rootCards() {
        java.util.List<RootWatch.Problem> all = RootWatch.problems(this);
        for (RootWatch.Problem p : all) {
            screen.todo(p.title, p.detail, "Press OK for choices", v -> {
                AlertDialog.Builder ask = new AlertDialog.Builder(this).setTitle(p.title).setMessage(p.detail)
                        .setPositiveButton("Keep the warning", null)
                        .setNegativeButton("Stop warning", (d, w) -> {
                            RootWatch.accept(this, p);
                            draw();
                        });
                if (p.module != null) ask.setNeutralButton("Magisk Modules", (d, w) -> open(ModulesActivity.class));
                ask.show();
            });
        }
        return all.size();
    }

    /** Which button opens the input menu (InputKey), and whether the remote also switches the TV by itself. */
    final boolean inputCard(boolean onlyTodo) {
        View.OnClickListener change = v -> open(InputKeyActivity.class);
        RemoteSetup remote = now == null ? null : now.remote;
        String clash = "";
        if (remote != null && remote.inputByInfrared()) {
            clash = "The remote also sends its Input button to the TV by infrared. Set Input to TV (CEC) in the remote's"
                    + " set-up.";
        }
        if (remote != null && remote.starByInfrared()) {
            clash += (clash.isEmpty() ? "" : "\n") + "Google TV set ★ to switch the TV's inputs by infrared. Set ★ to an"
                    + " app in Set up customizable button.";
        }
        if (!clash.isEmpty()) {
            screen.todo("The Input button also switches the TV", clash, "Press OK for the Input button", change);
            return true;
        }
        if (!onlyTodo) {
            screen.card("Input button", "Opens the input menu. Using a different remote? Add its button here.",
                    new SpannableStringBuilder().append(InputKey.label(this, screen.px(15), Screen.STATUS)), change);
        }
        return false;
    }
}
