package com.ex2.launcher;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.net.wifi.SupplicantState;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

/** Live level of the car's SIM and of Wi-Fi. Main thread only. */
final class Signals {
    private static final String CELL = "android.telephony.action.SIGNAL_CHANGED", CELL_LEVEL = "android.telephony.extra.SIGNAL_STRENGTH_VALUE"; // TBox app, every 5 s
    private static final String AP = "android.net.wifi.WIFI_AP_STATE_CHANGED"; // hidden in WifiManager; 13 = hotspot on
    private static final long STALE_MS = 20_000;

    int cell = -1, wifi = Logic.WIFI_OFF; // cell: 0..4 bars, -1 = no news from the car; wifi: 0..4 bars or Logic.WIFI_*
    String net = ""; // Android network type number, "" = unknown

    private final Context ctx;
    private final WifiManager wm;
    private final Runnable onChange;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable stale = this::cellLost;
    private boolean ap;

    Signals(Context c, Runnable onChange) {
        ctx = c;
        wm = c.getApplicationContext().getSystemService(WifiManager.class);
        this.onChange = onChange;
    }

    private final BroadcastReceiver rx = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            if (CELL.equals(i.getAction())) {
                cell = Math.max(-1, Math.min(i.getIntExtra(CELL_LEVEL, -1), 4));
                net = netNow();
                main.removeCallbacks(stale);
                main.postDelayed(stale, STALE_MS);
            } else {
                if (AP.equals(i.getAction())) ap = i.getIntExtra("wifi_state", 0) == 13;
                wifi = wifiNow();
            }
            onChange.run();
        }
    };

    void start() {
        net = netNow();
        main.postDelayed(stale, STALE_MS); // a level kept from before must be confirmed too
        IntentFilter f = new IntentFilter(CELL);
        f.addAction(AP);
        f.addAction(WifiManager.WIFI_STATE_CHANGED_ACTION);
        f.addAction(WifiManager.NETWORK_STATE_CHANGED_ACTION);
        f.addAction(WifiManager.RSSI_CHANGED_ACTION);
        ctx.registerReceiver(rx, f); // the Wi-Fi ones are sticky: current state arrives at once
    }

    void stop() {
        main.removeCallbacks(stale);
        ctx.unregisterReceiver(rx);
    }

    private void cellLost() { cell = -1; onChange.run(); }

    private int wifiNow() {
        try {
            if (ap) return Logic.WIFI_HOTSPOT;
            if (!wm.isWifiEnabled()) return Logic.WIFI_OFF;
            WifiInfo w = wm.getConnectionInfo();
            return w.getNetworkId() == -1 || w.getSupplicantState() != SupplicantState.COMPLETED ? Logic.WIFI_NONE
                    : WifiManager.calculateSignalLevel(w.getRssi(), 5);
        } catch (Throwable t) {
            Log.w("Ex2Home", "wifi level", t);
            return Logic.WIFI_NONE;
        }
    }

    /** The property name misleads: the car stores the network type there (13 = LTE), not the level. */
    private static String netNow() {
        try { return (String) Class.forName("android.os.SystemProperties").getMethod("get", String.class).invoke(null, "tbox.network.signal_level"); }
        catch (Throwable t) { return ""; }
    }
}
