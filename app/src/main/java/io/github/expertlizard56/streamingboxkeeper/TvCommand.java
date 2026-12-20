package io.github.expertlizard56.streamingboxkeeper;

import android.content.Context;
import android.view.KeyEvent;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/**
 * The TV from outside the box: another device that already reaches the box over ADB (a home hub, a script) asks
 * StreamBox Keeper to work the TV instead of talking to it itself, so the TV is only ever driven one way, with the
 * input the box saved. Sent as `am broadcast -a io.github.expertlizard56.streamingboxkeeper.RUN --es tv <command>`
 * (TestRun; only the shell can send it); the answer comes back as the broadcast's result data, one line of
 * tab-separated name=value fields.
 *   state      on=1|0|? showing=box|home|<input id>|? name=<that input's name>
 *   on, off    the TV's power
 *   box        this box on the TV (turns the TV on first)
 *   home       the TV's own home screen
 *   input:<id> another input, as inputs() names it
 *   up, down, mute   the TV's own volume
 *   inputs     the inputs as id=name fields
 *   key:<name> a remote key on the TV: up down left right ok back play rew ff info
 *   level      level=<the TV's volume, 0-100, or -1 if it can't say> sleep=<minutes until the sleep timer, or 0>
 *   level:<n>  sets the TV's volume (a Roku: all the way down, then n steps up)
 *   apps       the TV's own apps as id=name fields; launch:<id> opens one
 *   picture    the TV's picture settings (a Fire TV's Display & Sounds, a Roku's * options)
 *   sleep:<n>  turns the TV off in n minutes (0 stops the timer)
 *   text:<base64 of UTF-8 text>  types it into what the TV shows (a Roku's or Fire TV's search box)
 * Needs the TV remote set up and running (LinkService); otherwise "error=no TV set up".
 */
final class TvCommand {

    private static final ScheduledExecutorService TIMER = Executors.newSingleThreadScheduledExecutor();
    private static ScheduledFuture<?> sleepJob;
    private static long sleepAt;

    private TvCommand() {
    }

    private static int keyCode(String name) {
        switch (name) {
            case "up": return KeyEvent.KEYCODE_DPAD_UP;
            case "down": return KeyEvent.KEYCODE_DPAD_DOWN;
            case "left": return KeyEvent.KEYCODE_DPAD_LEFT;
            case "right": return KeyEvent.KEYCODE_DPAD_RIGHT;
            case "ok": return KeyEvent.KEYCODE_DPAD_CENTER;
            case "back": return KeyEvent.KEYCODE_BACK;
            case "play": return KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE;
            case "rew": return KeyEvent.KEYCODE_MEDIA_REWIND;
            case "ff": return KeyEvent.KEYCODE_MEDIA_FAST_FORWARD;
            case "info": return KeyEvent.KEYCODE_INFO;
            default: return 0;
        }
    }

    private static synchronized String sleep(int minutes) {
        if (sleepJob != null) sleepJob.cancel(false);
        sleepJob = null;
        sleepAt = 0;
        if (minutes <= 0) return "ok=sleep off";
        sleepAt = System.currentTimeMillis() + minutes * 60_000L;
        sleepJob = TIMER.schedule(() -> {
            Tv now = LinkService.tv;
            if (now != null) now.power(false);
            synchronized (TvCommand.class) {
                sleepJob = null;
                sleepAt = 0;
            }
        }, minutes, TimeUnit.MINUTES);
        return "ok=sleep " + minutes;
    }

    private static synchronized long sleepLeft() {
        return sleepAt == 0 ? 0 : Math.max(1, (sleepAt - System.currentTimeMillis() + 59_999) / 60_000);
    }

    private static boolean safeId(String id) {
        return !id.isEmpty() && id.length() < 200 && id.matches("[A-Za-z0-9._/$-]+");
    }

    static String run(Context context, String command) {
        Tv tv = LinkService.tv;
        if (tv == null || !Features.on(context, Features.REMOTE)) return "error=no TV set up";
        String c = command == null ? "" : command.trim();
        try {
            switch (c) {
                case "state":
                    return state(tv);
                case "on":
                    tv.power(true);
                    return "ok=on";
                case "off":
                    tv.power(false);
                    return "ok=off";
                case "box":
                    if (!Boolean.TRUE.equals(tv.isOn())) {
                        tv.power(true);
                        Thread.sleep(1500);
                    }
                    tv.switchTo(Tv.BOX);
                    return "ok=box";
                case "home":
                    tv.switchTo(Tv.HOME);
                    return "ok=home";
                case "up":
                case "down":
                case "mute":
                    tv.volume(c);
                    return "ok=" + c;
                case "level":
                    return "level=" + tv.volumeLevel() + "\tsleep=" + sleepLeft();
                case "picture":
                    return tv.picture() ? "ok=picture" : "error=this TV has no picture settings to open";
                case "apps": {
                    StringBuilder out = new StringBuilder();
                    for (String[] app : tv.apps()) {
                        if (out.length() > 0) out.append('\t');
                        out.append(clean(app[0])).append('=').append(clean(app[1]));
                    }
                    return out.toString();
                }
                case "inputs": {
                    StringBuilder out = new StringBuilder();
                    for (String[] in : tv.inputs()) {
                        if (out.length() > 0) out.append('\t');
                        out.append(clean(in[0])).append('=').append(clean(in[1]));
                    }
                    return out.toString();
                }
                default:
                    if (c.startsWith("key:")) {
                        int code = keyCode(c.substring(4));
                        if (code == 0 || !tv.handles(code)) return "error=this TV has no " + clean(c.substring(4)) + " key";
                        tv.key(code, true);
                        tv.key(code, false);
                        return "ok=" + c;
                    }
                    if (c.startsWith("level:")) {
                        int n = Integer.parseInt(c.substring(6));
                        return tv.setVolume(n) ? "level=" + tv.volumeLevel() : "error=this TV can't set its volume to a level";
                    }
                    if (c.startsWith("text:")) {
                        String text = new String(android.util.Base64.decode(c.substring(5), android.util.Base64.DEFAULT),
                                java.nio.charset.StandardCharsets.UTF_8);
                        if (text.isEmpty() || text.length() > 200) return "error=text must be 1 to 200 characters";
                        return tv.text(text) ? "ok=text" : "error=this TV can't take typing";
                    }
                    if (c.startsWith("sleep:")) return sleep(Integer.parseInt(c.substring(6)));
                    if (c.startsWith("launch:") && safeId(c.substring(7))) {
                        tv.launch(c.substring(7));
                        return "ok=" + c;
                    }
                    if (c.startsWith("input:") && c.length() > 6) {
                        tv.switchTo(c.substring(6));
                        return "ok=" + c;
                    }
                    return "error=unknown command " + clean(c);
            }
        } catch (IllegalArgumentException e) {
            return "error=not a number or not base64";
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return "error=interrupted";
        }
    }

    private static String state(Tv tv) {
        Boolean on = tv.isOn();
        String showing = Boolean.TRUE.equals(on) ? tv.showing() : null;
        String name = "";
        if (showing != null) {
            if (Tv.BOX.equals(showing)) {
                name = "This box";
            } else {
                for (String[] in : tv.inputs()) {
                    if (in[0].equals(showing)) name = in[1];
                }
            }
        }
        return "on=" + (on == null ? "?" : on ? "1" : "0") + "\tshowing=" + (showing == null ? "?" : clean(showing))
                + "\tname=" + clean(name);
    }

    private static String clean(String s) {
        return s == null ? "" : s.replace('\t', ' ').replace('\n', ' ').replace('=', ' ');
    }
}
