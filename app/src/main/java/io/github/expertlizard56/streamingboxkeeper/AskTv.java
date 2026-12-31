package io.github.expertlizard56.streamingboxkeeper;

import android.os.Binder;
import android.os.IBinder;
import android.os.Parcel;
import java.lang.reflect.Proxy;

/**
 * Asks the TV over HDMI-CEC whether it's on, right now, and prints "tv 0" (on), "tv 1" (standby), "tv 2" or "tv 3" (on its
 * way to one of them) or "tv -1" (no answer). `dumpsys hdmi_control` only has what the TV last said, which can be hours
 * old. Only the system may ask, so Jobs starts this from the app's own APK as the box's shell (app_process). The
 * question doesn't wake a TV.
 */
public final class AskTv {

    private static final String CALLBACK = "android.hardware.hdmi.IHdmiControlCallback";
    private static final long WAIT_MS = 8000;

    private AskTv() {
    }

    public static void main(String[] args) {
        int status = -1;
        try {
            status = ask();
        } catch (Throwable e) {
            System.out.println("not asked: " + e);
        }
        System.out.println("tv " + status);
        System.exit(0);
    }

    private static int ask() throws Exception {
        IBinder hdmi = (IBinder) Class.forName("android.os.ServiceManager").getMethod("getService", String.class)
                .invoke(null, "hdmi_control");
        if (hdmi == null) return -1;
        Object service = Class.forName("android.hardware.hdmi.IHdmiControlService$Stub")
                .getMethod("asInterface", IBinder.class).invoke(null, hdmi);
        Class<?> callback = Class.forName(CALLBACK);
        int[] status = {-1};
        boolean[] answered = {false};
        Binder answer = new Binder() {
            @Override
            protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) {
                if (code != IBinder.FIRST_CALL_TRANSACTION) return false;
                data.enforceInterface(CALLBACK);
                synchronized (status) {
                    status[0] = data.readInt();
                    answered[0] = true;
                    status.notifyAll();
                }
                return true;
            }
        };
        Object wrapped = Proxy.newProxyInstance(AskTv.class.getClassLoader(), new Class<?>[] {callback},
                (proxy, method, a) -> "asBinder".equals(method.getName()) ? answer : null);
        service.getClass().getMethod("queryDisplayStatus", callback).invoke(service, wrapped);
        synchronized (status) {
            if (!answered[0]) status.wait(WAIT_MS);
            return status[0];
        }
    }
}
