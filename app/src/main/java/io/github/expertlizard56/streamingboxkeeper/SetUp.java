package io.github.expertlizard56.streamingboxkeeper;

import android.content.Context;
import android.provider.Settings;
import java.net.InetSocketAddress;
import java.net.Socket;

/** How far this box is set up, read through its own ADB: what the home page's steps and the pages' cards say. */
final class SetUp {

    /** The last one read, so a page opens at once and is only corrected a moment later. */
    static volatile SetUp last;

    /** The box's network debugging answers. */
    final boolean debugging;
    /** The box allowed Keeper's debugging connection. */
    final boolean allowed;
    /** These three are null when they couldn't be read. */
    final RemoteSetup remote;
    final Assistant.State assistant;
    final RemoteMic.State mic;
    final boolean magisk;

    private SetUp(Context context) {
        debugging = adbPortOpen();
        // Checked again only if it was allowed before: a first check would make the box ask on its own.
        allowed = debugging && SelfAdb.knownAllowed(context) && SelfAdb.allowed(context);
        remote = allowed ? RemoteSetup.read(context) : null;
        assistant = allowed ? Assistant.read(context) : null;
        mic = allowed ? RemoteMic.read(context) : null;
        Boolean found = allowed ? Modules.magisk(context) : null;
        RootWatch.root(context, found);
        magisk = Boolean.TRUE.equals(found);
    }

    /** Not on the main thread. */
    static SetUp read(Context context) {
        SetUp now = new SetUp(context);
        last = now;
        return now;
    }

    /** Keeper's remote helper (LinkService) is among the switched-on accessibility services. */
    static boolean helperOn(Context context) {
        String on = services(context);
        return on != null && on.contains(context.getPackageName() + "/");
    }

    /** Switches the remote helper on, keeping the other accessibility services. Not on the main thread. */
    static void turnHelperOn(Context context) {
        String on = services(context);
        String mine = context.getPackageName() + "/.LinkService";
        String next = on == null || on.isEmpty() ? mine : on + ":" + mine;
        try {
            SelfAdb.shell(context, "settings put secure enabled_accessibility_services '" + next + "'; "
                    + "settings put secure accessibility_enabled 1");
        } catch (Exception ignored) {
            // The page shows the step again.
        }
    }

    private static String services(Context context) {
        return Settings.Secure.getString(context.getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
    }

    /** The box's network debugging is listening (port 5555 on the box itself). */
    private static boolean adbPortOpen() {
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress("127.0.0.1", 5555), 800);
            return true;
        } catch (Exception e) {
            return false;
        }
    }
}
