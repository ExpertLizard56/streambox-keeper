package io.github.expertlizard56.streamingboxkeeper;

import android.content.Context;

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
 * Needs the TV remote set up and running (LinkService); otherwise "error=no TV set up".
 */
final class TvCommand {

    private TvCommand() {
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
                case "inputs": {
                    StringBuilder out = new StringBuilder();
                    for (String[] in : tv.inputs()) {
                        if (out.length() > 0) out.append('\t');
                        out.append(clean(in[0])).append('=').append(clean(in[1]));
                    }
                    return out.toString();
                }
                default:
                    if (c.startsWith("input:") && c.length() > 6) {
                        tv.switchTo(c.substring(6));
                        return "ok=" + c;
                    }
                    return "error=unknown command " + clean(c);
            }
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
