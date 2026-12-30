package com.ex2.launcher;

import android.os.IBinder;
import android.util.Log;

/** Snapshot of what the car's 4G module reports, through the car's own library (boot class path). Getters only; blocks, so never on the main thread. */
final class Modem {
    boolean ok, simReady, online;
    int csq = -1;
    String operator = "", ip = "", phone = "", iccid = "", imei = "", hw = "", sw = "", mcu = "";

    static Modem read() {
        Modem m = new Modem();
        try {
            IBinder b = (IBinder) Class.forName("android.os.ServiceManager").getMethod("getService", String.class).invoke(null, "jsbd_tbox");
            if (b == null) return m;
            Object s = Class.forName("com.jsbd.tbox.ITBoxService$Stub").getMethod("asInterface", IBinder.class).invoke(null, b);
            m.csq = (Integer) get(s, "getTBoxSignalCSQ");
            m.operator = str(s, "getNetWorkOperator");
            m.ip = str(s, "getIPAddress");
            m.simReady = (Boolean) get(s, "isSIMCardReady");
            m.online = (Boolean) get(s, "isNetworkAvailable");
            m.phone = str(s, "getTBoxMSISDN");
            m.iccid = str(s, "getCCID");
            m.imei = str(s, "getTBoxIMEI");
            m.hw = str(s, "getTBoxHWVersion");
            m.sw = str(s, "getTBoxMPUVersion");
            m.mcu = str(s, "getTBoxMCUVersion");
            m.ok = true;
        } catch (Throwable t) { Log.w("Ex2Home", "modem read " + t.getClass().getSimpleName()); } // never the values: they hold the SIM's ids
        return m;
    }

    /** SIM build: made-up values. */
    static Modem sim() {
        Modem m = new Modem();
        m.ok = m.simReady = m.online = true;
        m.csq = 27;
        m.operator = "52004";
        m.ip = "10.0.0.1";
        m.phone = "0000000000";
        m.iccid = "00000000000000000000";
        m.imei = "000000000000000";
        m.hw = "SIM-HW";
        m.sw = "SIM-SW";
        m.mcu = "SIM-MCU";
        return m;
    }

    private static Object get(Object s, String name) throws Exception {
        return Class.forName("com.jsbd.tbox.ITBoxService").getMethod(name).invoke(s);
    }
    private static String str(Object s, String name) throws Exception {
        Object v = get(s, name);
        return v == null ? "" : v.toString().trim();
    }
}
