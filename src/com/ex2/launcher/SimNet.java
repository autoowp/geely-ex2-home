package com.ex2.launcher;

import android.Manifest;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.net.ConnectivityManager;
import android.net.Network;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.util.Log;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * "These apps may use the car's SIM": the factory netd drops every head-unit app on the SIM box's interface; this lets the
 * apps the user switched on through. It only permits, it never routes: Android still prefers Wi-Fi. The rule dies with a reboot,
 * so it is checked whenever the default network changes. Root comes from the car's own adbd; only the Logic.sim* commands are sent.
 */
final class SimNet {
    static final SimNet I = new SimNet();
    static final int OFF = 0, BUSY = 1, ON = 2, ERROR = 3;
    /** Prefs: apps the user switched on / apps whose background data we limited (never touch limits that are not ours). */
    private static final String APPS = "sim_apps", LIMITED = "sim_limited";
    private static final String TAG = "Ex2Home";
    private static final int TRIES = 6, RETRY_MS = 10000; // after a boot the car adds its own rules late

    // main thread only
    int state = OFF;
    String[] error = {"", ""}; // {Thai, English}
    Map<String, Long> bytes = Collections.emptyMap(); // package -> received this month
    Runnable onChange;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService bg = Executors.newSingleThreadExecutor();
    private Context ctx;
    private SharedPreferences prefs;
    private int triesLeft;
    private final Runnable check = () -> {
        if (state != BUSY && (state == ERROR || !apps().isEmpty() || !strs(LIMITED).isEmpty())) run(null);
    };

    private SimNet() { }

    void start(Context c) {
        if (ctx != null) return;
        ctx = c.getApplicationContext();
        prefs = ctx.getSharedPreferences(SplitHome.PREFS, Context.MODE_PRIVATE);
        try {
            // also fires once right away
            ctx.getSystemService(ConnectivityManager.class).registerDefaultNetworkCallback(new ConnectivityManager.NetworkCallback() {
                @Override public void onAvailable(Network n) { recheck(); }
            }, main);
            IntentFilter f = new IntentFilter(Intent.ACTION_PACKAGE_REMOVED);
            f.addDataScheme("package");
            ctx.registerReceiver(new BroadcastReceiver() { // Android 9 gives a removed app's uid to the next app installed
                @Override public void onReceive(Context c, Intent i) { recheck(); }
            }, f);
        } catch (Throwable t) { Log.w(TAG, "sim net watch", t); }
    }
    private void recheck() {
        triesLeft = TRIES;
        main.removeCallbacks(check);
        main.post(check);
    }

    Set<String> apps() { return strs(APPS); }
    private Set<String> strs(String key) { return new HashSet<>(prefs.getStringSet(key, Collections.emptySet())); }
    private void put(String key, Set<String> v) { prefs.edit().putStringSet(key, v).apply(); }

    /** The app's uid, or -1 when it must not get the SIM: system apps and shared uids would let others through too. */
    int uid(String pkg) {
        try {
            PackageManager pm = ctx.getPackageManager();
            ApplicationInfo a = pm.getApplicationInfo(pkg, 0);
            String[] same = pm.getPackagesForUid(a.uid);
            boolean ok = a.uid >= 10000 && a.uid < 20000 && (a.flags & ApplicationInfo.FLAG_SYSTEM) == 0 && same != null && same.length == 1
                    && pm.checkPermission(Manifest.permission.INTERNET, pkg) == PackageManager.PERMISSION_GRANTED;
            return ok ? a.uid : -1;
        } catch (PackageManager.NameNotFoundException e) { return -1; }
    }

    /** The user moved a switch. */
    void set(String pkg, boolean on) {
        Set<String> before = apps(), now = apps();
        if (state == BUSY || !(on ? now.add(pkg) : now.remove(pkg))) return;
        put(APPS, now);
        triesLeft = TRIES;
        main.removeCallbacks(check);
        run(before);
    }
    /** Settings opened: is this car supported, and does the rule still hold? Writes nothing unless it does not. */
    void refresh() {
        if (state != BUSY) { triesLeft = TRIES; main.removeCallbacks(check); run(null); }
        refreshUsage();
    }

    /** @param before the choice to go back to when the user's change fails, null = automatic check */
    private void run(Set<String> before) {
        if (before != null) { state = BUSY; changed(); }
        bg.execute(() -> {
            Set<String> gone = new HashSet<>();
            String[] err = null;
            boolean retry = false;
            try {
                Map<String, Integer> uids = new HashMap<>();
                for (String p : apps()) { int u = uid(p); if (u > 0) uids.put(p, u); else gone.add(p); }
                err = apply(uids);
                retry = err == NO_SIM || err == FAILED;
            } catch (Adb.Denied e) {
                err = DENIED;
            } catch (Throwable t) {
                Log.w(TAG, "sim net", t);
                err = new String[] {"ต่อระบบรถไม่ได้", "could not reach the car's system"};
                retry = true;
            }
            final String[] e = err;
            final boolean again = retry;
            main.post(() -> done(before, e, again, gone));
        });
    }

    private static final String[] UNSUPPORTED = {"เครื่องนี้ยังไม่รองรับ", "this car is not supported yet"}, DENIED = {"ระบบรถไม่ให้สิทธิ์", "the car's system refused"},
            NO_SIM = {"ไม่พบเน็ตซิมของรถ", "no SIM data in this car"}, FAILED = {"รถไม่รับคำสั่ง", "the car did not accept the command"};
    /** Makes the firewall match; returns what went wrong or null. */
    private String[] apply(Map<String, Integer> uids) throws Exception {
        int port = port();
        String now = Adb.exec(port, Logic.SIM_PROBE);
        if (!Logic.simRoot(now)) return DENIED;
        String iface = Logic.simIface(now);
        Set<Integer> limited = Logic.simLimited(now);
        Set<String> ours = strs(LIMITED);
        List<Integer> add = new ArrayList<>(), free = new ArrayList<>();
        for (Map.Entry<String, Integer> e : uids.entrySet()) if (!limited.contains(e.getValue())) { add.add(e.getValue()); ours.add(e.getKey()); }
        for (String p : strs(LIMITED)) if (!uids.containsKey(p)) { int u = uid(p); if (limited.contains(u)) free.add(u); }
        boolean usable = iface != null && !iface.isEmpty();
        Collection<Integer> want = usable ? uids.values() : Collections.<Integer>emptyList();
        if (!Logic.simOk(now, iface, want) || !free.isEmpty() || usable && !add.isEmpty()) {
            if (usable) put(LIMITED, ours); // before the command: a crash must not lose track of them
            else add.clear();
            String said = Adb.exec(port, Logic.simSet(iface, want, add, free));
            now = Adb.exec(port, Logic.SIM_PROBE);
            boolean ok = Logic.simOk(now, iface, want) && Logic.simLimited(now).containsAll(want);
            Log.i(TAG, "sim net " + iface + " uids=" + want + " limit+" + add + " -" + free + " ok=" + ok);
            if (!ok) {
                Log.w(TAG, "sim net: " + said);
                Adb.exec(port, Logic.simSet(iface, Collections.<Integer>emptyList(), Collections.<Integer>emptyList(), add));
                return FAILED;
            }
        }
        if (usable) { ours.retainAll(uids.keySet()); put(LIMITED, ours); }
        return iface == null ? UNSUPPORTED : iface.isEmpty() ? NO_SIM : null;
    }

    private void done(Set<String> before, String[] err, boolean retry, Set<String> gone) {
        if (before == null && state == BUSY) return; // the user moved a switch meanwhile: that run reports
        Set<String> a = apps();
        if (a.removeAll(gone)) put(APPS, a);
        if (err == null) state = a.isEmpty() ? OFF : ON;
        else {
            Log.w(TAG, "sim net: " + err[1]);
            state = ERROR;
            error = err;
            if (before != null && !before.containsAll(a)) { // switched on: back off, what the switches show = what will happen
                before.removeAll(gone);
                put(APPS, before);
            } else if (before != null) error = new String[] {err[0] + " (รีสตาร์ตจอรถเพื่อปิดให้แน่ใจ)", err[1] + " (restart the screen to be sure it is off)"}; // the rule does not survive a reboot
            if (retry && --triesLeft > 0) main.postDelayed(check, RETRY_MS);
        }
        changed();
    }

    private void changed() { if (onChange != null) onChange.run(); }

    private static int port() {
        try {
            java.lang.reflect.Method g = Class.forName("android.os.SystemProperties").getMethod("get", String.class);
            for (String k : new String[] {"service.adb.tcp.port", "persist.adb.tcp.port"}) {
                String v = (String) g.invoke(null, k);
                if (v != null && v.matches("[1-9][0-9]{1,4}")) return Integer.parseInt(v);
            }
        } catch (Throwable t) { Log.w(TAG, "adb port", t); }
        return 5555;
    }

    // ---------- usage ----------
    private void refreshUsage() {
        bg.execute(() -> {
            Map<String, Long> r = new HashMap<>();
            try { monthBytes(r); } catch (Throwable t) { Log.w(TAG, "sim usage", t); r.clear(); }
            main.post(() -> { bytes = r; changed(); });
        });
    }

    /**
     * What every eligible app received on Ethernet (= the EX2's SIM box) since the 1st. Hidden API: NetworkStatsManager refuses Ethernet on API 28.
     * shortcut: Ethernet only, a car whose SIM is a mobile interface would show 0; pick the template by transport when one is supported.
     */
    private void monthBytes(Map<String, Long> out) throws Exception {
        Object svc = Class.forName("android.net.INetworkStatsService$Stub").getMethod("asInterface", IBinder.class)
                .invoke(null, Class.forName("android.os.ServiceManager").getMethod("getService", String.class).invoke(null, "netstats"));
        Class<?> svcI = Class.forName("android.net.INetworkStatsService"), sesI = Class.forName("android.net.INetworkStatsSession");
        try { svcI.getMethod("forceUpdate").invoke(svc); } catch (Exception e) { Log.w(TAG, "netstats update", e); } // older numbers then
        Class<?> tpl = Class.forName("android.net.NetworkTemplate"), ent = Class.forName("android.net.NetworkStatsHistory$Entry");
        Object eth = tpl.getMethod("buildTemplateEthernet").invoke(null);
        java.lang.reflect.Method hist = sesI.getMethod("getHistoryForUid", tpl, int.class, int.class, int.class, int.class);
        Calendar c = Calendar.getInstance();
        c.set(Calendar.DAY_OF_MONTH, 1);
        c.set(Calendar.HOUR_OF_DAY, 0);
        c.set(Calendar.MINUTE, 0);
        c.set(Calendar.SECOND, 0);
        c.set(Calendar.MILLISECOND, 0);
        Object ses = svcI.getMethod("openSession").invoke(svc);
        try {
            for (ApplicationInfo a : ctx.getPackageManager().getInstalledApplications(0)) {
                if (uid(a.packageName) < 0) continue;
                Object h = hist.invoke(ses, eth, a.uid, -1 /* SET_ALL */, 0 /* TAG_NONE */, -1 /* FIELD_ALL */);
                Object e = h.getClass().getMethod("getValues", long.class, long.class, ent)
                        // end well after now: the running 2 h bucket is counted only by the share that lies before the end
                        .invoke(h, c.getTimeInMillis(), System.currentTimeMillis() + 86400000L, null);
                out.put(a.packageName, ent.getField("rxBytes").getLong(e)); // sent bytes include what the firewall then dropped
            }
        } finally { sesI.getMethod("close").invoke(ses); }
    }
}
