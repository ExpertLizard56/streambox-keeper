package io.github.expertlizard56.streamingboxkeeper;

import android.content.Context;

/**
 * A remote whose buttons work but whose mic Google TV never set up. Seen on an Onn 4K Plus, Nov 14: the remote was
 * paired during the box's first set-up, so Bluetooth has it bonded and connected and every button works, but Google
 * TV's remote service (com.google.android.tv.remote.service) has no record of it, so its mic sends no sound: voice
 * search hears nothing in apps and in Google Assistant (logcat: "AtvRemote.AudioProviderService: No active audio device
 * available"). Restarting that service doesn't help; forgetting the remote and pairing it again (hold Back + Home)
 * does. Nothing here can pair a remote, so this is a check and a message on the main screen, not a fix.
 *
 * Both lists come from one shell call through the box's own ADB (SelfAdb):
 *  - `dumpsys bluetooth_manager`, the "Bonded devices:" section, lines like
 *    "E8:DF:24:59:C7:96 [  LE  ] Onn-Remote";
 *  - `dumpsys activity service com.google.android.tv.remote.service/.RemoteService`, the "BLE remotes:" section, lines
 *    like "Onn-Remote (E8:DF:24:59:C7:96): READY, Capability: v1.0, ...".
 * Broken is a bonded LE remote whose address is missing there, or listed as anything but READY. Addresses are matched,
 * never names (the two lists spell a name differently). A box with no remote service, or whose dump has no "BLE
 * remotes:" section, gets no message at all: there's nothing to compare with.
 *
 * Which bonded devices count as remotes: this uses only the name, a device whose name says "Remote" (Onn-Remote,
 * RemoteG10, RemoteG20). That's the simple half of the rule, because the bonded list doesn't say what a device is; a
 * bonded phone, keyboard or pair of headphones isn't named "Remote", so it stays quiet.
 */
final class RemoteMic {

    private static final String SERVICE = "com.google.android.tv.remote.service/.RemoteService";
    /** Where the two dumps meet: everything before this is the Bluetooth one, everything after the remote service's. */
    private static final String SPLIT = "===remote service===";
    private static final String READ = "dumpsys bluetooth_manager; echo " + SPLIT
            + "; dumpsys activity service " + SERVICE;

    private RemoteMic() {
    }

    /** What the check found. */
    static final class State {
        /** The bonded remote the remote service doesn't know, by its Bluetooth name; null when every remote is set up. */
        final String broken;

        State(String broken) {
            this.broken = broken;
        }
    }

    /** Reads both lists in one shell call; null when it can't be read (no system access) or there's no remote service. */
    static State read(Context context) {
        try {
            return parse(SelfAdb.shell(context, READ));
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * What the one shell call printed: the box's Bluetooth dump, the split, then the remote service's. Null when there's
     * no "BLE remotes:" section to compare with (no remote service on this box, or not Google TV): nothing to say.
     */
    static State parse(String out) {
        String found = Core.remoteMic(out == null ? "" : out);
        if (found == null) return null;
        return new State(found.isEmpty() ? null : found);
    }
}
