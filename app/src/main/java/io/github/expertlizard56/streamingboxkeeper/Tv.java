package io.github.expertlizard56.streamingboxkeeper;

import android.content.Context;
import java.util.ArrayList;
import java.util.List;

/** The TV this box is plugged into, as LinkService and the input panel see it. One per kind of TV. */
interface Tv {

    /** What showing() answers while the TV shows this box. */
    String BOX = "box";
    /** The TV's own home screen, as an entry in inputs(). */
    String HOME = "home";

    /**
     * What the TV shows: BOX, HOME, or another input's id. Null while the TV is off or can't be reached, so the box
     * keeps its keys. Asked twice a second from a background thread; may block briefly.
     */
    String showing();

    /**
     * True while the TV is on, false while it is off (standby), null if it can't be reached. Only a change from false
     * to true counts as the TV coming on, so a power-off never does. Asked twice a second; may block briefly.
     */
    Boolean isOn();

    /** True if the TV takes this key while it shows something other than the box. */
    boolean handles(int keyCode);

    /** A press (down) or release of a key handles() took. Returns at once. */
    void key(int keyCode, boolean down);

    /** The TV's inputs in its own order as {id, name}, the box among them, then {HOME, its name}. Blocks. */
    List<String[]> inputs();

    /** Shows the input with this id (BOX, HOME or one from inputs()). Returns at once. */
    void switchTo(String id);

    /** Turns the TV on (true) or to standby (false). Returns at once. */
    void power(boolean on);

    /** The TV's own volume: "up", "down" or "mute". Returns at once. */
    void volume(String which);

    /** The TV's volume, 0 to 100, or -1 if it can't say (a Roku never can). Blocks. */
    default int volumeLevel() {
        return -1;
    }
    /** Sets the TV's volume to this level (0 to 100); false if it can't. Blocks. */
    default boolean setVolume(int level) {
        return false;
    }
    /** Types this text into what the TV shows (a search box); false if this TV can't. Returns at once. */
    default boolean text(String text) {
        return false;
    }
    /** The TV's own apps as {id, name}. Blocks. */
    default List<String[]> apps() {
        return new ArrayList<>();
    }
    /** Opens one of apps() by its id. Returns at once. */
    default void launch(String id) {
    }
    /** Opens the TV's picture settings; false if this TV has none to open. Returns at once. */
    default boolean picture() {
        return false;
    }
    /** When the TV last answered (System.currentTimeMillis()), or 0 if it hasn't since this app started. */
    long lastAnswered();

    /** A setting on the TV that stops the remote working, said plainly with the fix, or null. */
    default String problem() {
        return null;
    }

    /** Stops talking to the TV (another TV was set up instead). */
    default void close() {
    }

    /** The TV set up for this box (TvConfig), or null while none is. */
    static Tv create(Context context) {
        TvConfig config = TvConfig.load(context);
        if (config == null) return null;
        return "fire".equals(config.kind) ? new FireTv(context, config) : new Roku(config);
    }
}
