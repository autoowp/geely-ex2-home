package com.ex2.launcher;

import static com.ex2.launcher.Logic.tr;

import android.app.Activity;
import android.app.ActivityManager;
import android.app.ActivityOptions;
import android.content.ComponentName;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Point;
import android.graphics.Rect;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.view.View;
import android.view.WindowManager;
import android.widget.Toast;
import java.io.File;
import java.io.FileInputStream;
import java.lang.reflect.InvocationTargetException;
import java.util.List;

/**
 * Docks the map app (Google Maps unless the user chose another) on the left via Android's own docked stack (same method as Duo Lite); EX2 Home is the right panel.
 * The pane normally shows Maps; a music app's task can be stacked on top of it inside the same docked stack.
 * No VirtualDisplay. Guards: pref kill switch, crash flag, SystemUI pid watchdog (re-docks; 3 restarts in a row disable), 2-strike auto-disable.
 */
final class SplitHome {
    private static final String TAG = "Ex2Home";
    static final String PREFS = "ex2home";
    private static final String K_DISABLED = "split_disabled", K_STARTING = "split_starting", K_FAIL = "split_fail";
    private static final String K_TRIPS = "split_trips", K_TRIP_AT = "split_trip_at", K_WHY = "split_why";
    private static final String K_DOCKED = "docked"; // this app made the split that may still be up
    private static final String K_MUSIC = "split_music"; // music app last put in the pane: the split is ours with it alone too
    private static final String SYSUI = "com.android.systemui";
    private static final int TYPE_DOCK_DIVIDER = 2034;

    private final Activity act;
    private final SharedPreferences prefs;
    private final Handler h = new Handler(Looper.getMainLooper());
    private final Object am;
    private final WindowManager wm;
    private final Rect primary, secondary;
    private final int bandTop, bandH;
    private String mapsPkg;
    private String music; // package shown (or being moved) over Maps in the pane, null = Maps
    private Runnable musicFail;
    private long swapEnd;
    private View divider;
    private boolean busy, ours, stoppedDuringDock, released, homeDuringDock, waitedForHome;
    private int baseSys;
    private long pollEnd, stableSince;
    private int stablePid;
    Runnable onState; // disabled() may have changed (main thread)

    SplitHome(Activity a, SharedPreferences p) {
        act = a;
        prefs = p;
        wm = (WindowManager) a.getSystemService(Activity.WINDOW_SERVICE);
        Object svc = null;
        try { svc = ActivityManager.class.getMethod("getService").invoke(null); } catch (Throwable t) { Log.w(TAG, "AM service", t); }
        am = svc;
        Point sz = new Point();
        wm.getDefaultDisplay().getRealSize(sz);
        bandTop = resPx("status_bar_height", 72);
        int bottom = sz.y - resPx("navigation_bar_height", 112);
        bandH = bottom - bandTop;
        int pr = Logic.primaryRight(sz.x);
        primary = new Rect(0, bandTop, pr, bottom);
        secondary = new Rect(pr + Logic.SEAM, bandTop, sz.x, bottom);
        baseSys = sysuiPid(-1); // before any docking
        if (p.getBoolean(K_STARTING, false)) { // previous dock never verified (crash, or killed / power cut): one strike
            int f = p.getInt(K_FAIL, 0) + 1;
            p.edit().putInt(K_FAIL, f).putBoolean(K_STARTING, false)
                    .putBoolean(K_DOCKED, true).commit(); // lets dock()/undock() adopt or dismiss a half-made split; ownsPrimary() gates it
            if (Logic.disableAfter(f)) {
                why("start");
                p.edit().putBoolean(K_DISABLED, true).commit();
                try { Toast.makeText(a, tr("ปิดการแบ่งจออัตโนมัติ", "Automatic split screen is now off"), Toast.LENGTH_LONG).show(); } catch (Throwable ignored) { }
            }
        }
        mapsIntent(); // sets mapsPkg so an early undock() can recognise our split
    }

    /** Launch intent for the map app (also sets mapsPkg), or null if there is none or it cannot be split. */
    private Intent mapsIntent() {
        try {
            Intent in = Apps.mapIntent(act);
            if (in == null || in.getComponent() == null || !Apps.dockable(act, in)) return null;
            mapsPkg = in.getComponent().getPackageName();
            return in;
        } catch (Throwable t) { Log.w(TAG, "mapsIntent", t); return null; }
    }
    /** The user chose another map app: take the old one out of the pane. The caller docks again. */
    void mapChanged() {
        abort(); // while mapsPkg still names the old app
        SharedPreferences.Editor e = prefs.edit().putInt(K_FAIL, 0);
        if ("fail".equals(prefs.getString(K_WHY, null))) e.putBoolean(K_DISABLED, false).remove(K_WHY); // the old app could not be docked, this one may
        e.commit();
        mapsIntent();
        changed();
    }

    private int resPx(String name, int def) {
        int id = act.getResources().getIdentifier(name, "dimen", "android");
        int v = id > 0 ? act.getResources().getDimensionPixelSize(id) : 0;
        return v > 0 ? v : def;
    }

    boolean disabled() { return prefs.getBoolean(K_DISABLED, false); }
    void setDisabled(boolean off) {
        SharedPreferences.Editor e = prefs.edit().putBoolean(K_DISABLED, off).putInt(K_FAIL, 0);
        if (!off) e.remove(K_WHY).putInt(K_TRIPS, 0);
        e.commit();
        if (off) { why("user"); undock(true); }
        else changed();
    }
    private void why(String w) {
        Log.i(TAG, "split disabled: " + w);
        prefs.edit().putString(K_WHY, w).commit();
    }
    private void changed() { if (onState != null) onState.run(); }

    // ---------- reflection on IActivityManager ----------
    private Object call(String name, Class<?>[] types, Object... args) throws Exception {
        try {
            return am.getClass().getMethod(name, types).invoke(am, args);
        } catch (InvocationTargetException e) {
            Throwable c = e.getCause();
            if (c instanceof Exception) throw (Exception) c;
            throw e;
        }
    }
    private Object stack3() throws Exception {
        return call("getStackInfo", new Class[] {int.class, int.class}, 3, 1);
    }
    private boolean active() {
        try { return stack3() != null; } catch (Throwable t) { Log.w(TAG, "active", t); return false; }
    }
    private static boolean contains(Object stack, int id) throws Exception {
        if (stack == null || id < 0) return false;
        for (int t : (int[]) stack.getClass().getField("taskIds").get(stack)) if (t == id) return true;
        return false;
    }
    private List<ActivityManager.RunningTaskInfo> tasks() {
        return ((ActivityManager) act.getSystemService(Activity.ACTIVITY_SERVICE)).getRunningTasks(100);
    }
    private static String owner(ActivityManager.RunningTaskInfo t) {
        ComponentName c = t.baseActivity != null ? t.baseActivity : t.topActivity;
        return c == null ? null : c.getPackageName();
    }
    private int taskOf(String pkg) {
        for (ActivityManager.RunningTaskInfo t : tasks()) if (pkg.equals(owner(t))) return t.id;
        return -1;
    }
    private boolean ownsPrimary() {
        try {
            Object s = stack3();
            if (s == null || mapsPkg == null) return false;
            String other = prefs.getString(K_MUSIC, null);
            for (ActivityManager.RunningTaskInfo t : tasks()) {
                String o = owner(t);
                if (o != null && (o.equals(mapsPkg) || o.equals(other)) && contains(s, t.id)) return true;
            }
        } catch (Throwable t) { Log.w(TAG, "ownsPrimary", t); }
        return false;
    }
    private Object stackForTask(int id) throws Exception {
        for (Object s : (List<?>) call("getAllStackInfos", new Class[0])) if (contains(s, id)) return s;
        return null;
    }

    /** Top (visible) task of the docked stack, or -1. */
    private int topTask() {
        try {
            Object s = stack3();
            if (s == null) return -1;
            int[] ids = (int[]) s.getClass().getField("taskIds").get(s); // bottom -> top
            return ids.length > 0 ? ids[ids.length - 1] : -1;
        } catch (Throwable t) { Log.w(TAG, "topTask", t); return -1; }
    }
    /** Move a task into the existing docked stack and on top of it. The split is not dismissed. */
    private void toPane(int id) throws Exception {
        Object s = stack3();
        if (s == null) throw new IllegalStateException("split gone");
        if (!contains(s, id)) call("moveTaskToStack", new Class[] {int.class, int.class, boolean.class},
                id, s.getClass().getField("stackId").getInt(s), true);
        ((ActivityManager) act.getSystemService(Activity.ACTIVITY_SERVICE)).moveTaskToFront(id, 0);
    }
    /** Start an app that has no task yet straight into the docked stack. */
    private void startInPane(Intent in) throws Exception {
        in.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        ActivityOptions o = ActivityOptions.makeCustomAnimation(act, 0, 0).setLaunchBounds(primary);
        ActivityOptions.class.getMethod("setLaunchWindowingMode", int.class).invoke(o, 3); // split-screen primary
        act.startActivity(in, o.toBundle());
    }

    // ---------- pane content ----------
    boolean showingMusic() {
        if (!busy) { // read it off the stack: the app may have been closed, or put there by someone else / a past process
            String p = prefs.getString(K_MUSIC, null);
            int id = ours && p != null ? topTask() : -1;
            music = id >= 0 && id == taskOf(p) ? p : null;
        }
        return music != null;
    }
    /** Music in the pane. False = no split to put it in: the caller opens it fullscreen. fail runs if the move fails. */
    boolean showMusic(String pkg, Runnable fail) {
        if (released || disabled()) return false;
        if (busy) return true; // a dock or swap is in flight: ignore the tap
        if (!ours || !(active() && ownsPrimary())) return false;
        Intent in = act.getPackageManager().getLaunchIntentForPackage(pkg);
        if (in == null) return false;
        if (showingMusic() && pkg.equals(music)) return true;
        Log.i(TAG, "pane -> " + pkg);
        prefs.edit().putString(K_MUSIC, pkg).commit(); // before the move: a process death must still find our split
        busy = true;
        stoppedDuringDock = false;
        music = pkg;
        musicFail = fail;
        waitedForHome = false;
        swapEnd = SystemClock.elapsedRealtime() + 5000;
        try {
            if (taskOf(pkg) < 0) startInPane(in);
            h.post(swap);
        } catch (Throwable t) {
            Log.w(TAG, "pane start", t);
            swapFailed();
        }
        return true;
    }
    /** Maps back on top of the pane; also cancels a swap in flight. */
    void showMaps() {
        if (!showingMusic()) return;
        if (busy) { // busy with music set = a swap, never a dock
            h.removeCallbacks(swap);
            h.removeCallbacks(swapVerify);
            h.removeCallbacks(swapFail);
            busy = false;
        }
        music = null;
        try {
            if (active()) { // else the split is gone: recheck() re-docks
                Log.i(TAG, "pane -> maps");
                int id = taskOf(mapsPkg);
                if (id >= 0) toPane(id);
                else startInPane(mapsIntent());
            }
        } catch (Throwable t) { Log.w(TAG, "pane maps", t); }
        changed();
    }
    private final Runnable swap = new Runnable() {
        @Override public void run() {
            if (!busy) return;
            boolean late = SystemClock.elapsedRealtime() >= swapEnd;
            if (stoppedDuringDock) { // never pull the split over another app
                if (!late) { h.postDelayed(this, 150); return; }
                busy = false;
                undock(false);
                return;
            }
            try {
                int id = taskOf(music);
                if (id < 0) {
                    if (late) swapFailed();
                    else h.postDelayed(this, 150);
                    return;
                }
                toPane(id);
                h.postDelayed(swapVerify, 400);
            } catch (Throwable t) {
                Log.w(TAG, "pane swap", t);
                swapFailed();
            }
        }
    };
    private final Runnable swapVerify = new Runnable() {
        @Override public void run() {
            if (!busy) return;
            int id = topTask();
            if (id >= 0 && id == taskOf(music)) {
                busy = false;
                if (stoppedDuringDock) { undock(false); return; }
                Log.i(TAG, "pane ok " + music);
                changed();
            } else swapFailed();
        }
    };
    private final Runnable swapFail = () -> { if (busy) swapFailed(); };
    /** No strike: the kill switch is for Maps docking only. Back to Maps, music opens fullscreen. */
    private void swapFailed() {
        if (!waitedForHome && !active()) { // split gone: maybe HOME, whose onNewIntent is on its way and cancels this
            waitedForHome = true;
            h.postDelayed(swapFail, 700);
            return;
        }
        Log.i(TAG, "pane failed " + music);
        Runnable f = musicFail;
        showMaps();
        if (f != null) f.run();
    }

    // ---------- divider ----------
    private void addDivider() {
        if (divider != null) return;
        // SIM priv-app: INTERNAL_SYSTEM_WINDOW is signature-only, so no divider there (the car holds it via the system uid)
        if (act.checkSelfPermission("android.permission.INTERNAL_SYSTEM_WINDOW") != android.content.pm.PackageManager.PERMISSION_GRANTED) return;
        try {
            View v = new View(act);
            // invisible: the window is needed for the system split, but an opaque one floats over Flyme's app list
            v.setBackgroundColor(Color.TRANSPARENT);
            WindowManager.LayoutParams lp = new WindowManager.LayoutParams(24, bandH, TYPE_DOCK_DIVIDER, 280, PixelFormat.TRANSLUCENT);
            lp.gravity = android.view.Gravity.TOP | android.view.Gravity.LEFT;
            lp.x = primary.right - 10;
            lp.y = bandTop;
            lp.setTitle("EX2 Home divider");
            wm.addView(v, lp);
            divider = v;
        } catch (Throwable t) { Log.w(TAG, "addDivider", t); }
    }
    private void removeDivider() {
        if (divider == null) return;
        try { wm.removeView(divider); } catch (Throwable t) { Log.w(TAG, "removeDivider", t); }
        divider = null;
    }

    // ---------- dock ----------
    void dock() {
        h.removeCallbacks(recover);
        if (released || busy || ours || am == null) return;
        try {
            Intent in = mapsIntent();
            if (in == null) return;
            if (disabled()) { undock(false); return; } // removes our leftover split, if any
            boolean adopt = active(); // e.g. our process was killed while docked
            if (adopt && !(prefs.getBoolean(K_DOCKED, false) && ownsPrimary())) return; // not ours: hands off
            busy = true;
            music = null; // a dock always ends with Maps
            stoppedDuringDock = false;
            homeDuringDock = waitedForHome = false;
            baseSys = sysuiPid(-1);
            Log.i(TAG, "dock start adopt=" + adopt);
            prefs.edit().putBoolean(K_STARTING, true).commit();
            addDivider();
            startWatch();
            if (!adopt) {
                in.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                act.startActivity(in, ActivityOptions.makeCustomAnimation(act, 0, 0).setLaunchBounds(primary).toBundle());
            } else if (taskOf(mapsPkg) < 0) startInPane(in); // adopted a split that holds only music
            pollEnd = SystemClock.elapsedRealtime() + 5000;
            h.postDelayed(poll, 300);
        } catch (Throwable t) {
            Log.w(TAG, "dock", t);
            rollback();
        }
    }

    private final Runnable poll = new Runnable() {
        @Override public void run() {
            if (!busy) return;
            try {
                int id = taskOf(mapsPkg);
                if (id < 0) {
                    if (SystemClock.elapsedRealtime() < pollEnd) h.postDelayed(this, 150);
                    else rollback();
                    return;
                }
                arrange(id);
                h.postDelayed(verify, 500);
            } catch (Throwable t) {
                Log.w(TAG, "arrange", t);
                rollback();
            }
        }
    };

    private void arrange(int mapsId) throws Exception {
        // already docked (adopt): setting the mode again may return false, so only move Maps on top
        if (stack3() != null) toPane(mapsId);
        else if (!Boolean.TRUE.equals(call("setTaskWindowingModeSplitScreenPrimary",
                new Class[] {int.class, int.class, boolean.class, boolean.class, Rect.class, boolean.class},
                mapsId, 0, true, false, primary, false))) throw new IllegalStateException("split rejected");
        int mine = act.getTaskId();
        call("setTaskWindowingMode", new Class[] {int.class, int.class, boolean.class}, mine, 4, true);
        Object ps = stackForTask(mapsId);
        if (ps == null || !primary.equals(ps.getClass().getField("bounds").get(ps)))
            call("resizeDockedStack", new Class[] {Rect.class, Rect.class, Rect.class, Rect.class, Rect.class}, primary, null, null, null, null);
        Object ms = stackForTask(mine);
        if (ms == null) throw new IllegalStateException("own stack missing");
        if (!secondary.equals(ms.getClass().getField("bounds").get(ms)))
            call("resizeStack", new Class[] {int.class, Rect.class, boolean.class, boolean.class, boolean.class, int.class},
                    ms.getClass().getField("stackId").getInt(ms), secondary, true, false, false, -1);
    }

    private final Runnable verify = new Runnable() {
        @Override public void run() {
            if (!busy) return;
            if (stoppedDuringDock) {
                Log.i(TAG, "verify: stopped during dock -> undock");
                busy = false;
                undock(false);
                return;
            }
            if (active() && ownsPrimary()) {
                Log.i(TAG, "verify ok");
                busy = false;
                ours = true;
                prefs.edit().putBoolean(K_STARTING, false).putBoolean(K_DOCKED, true).putInt(K_FAIL, 0).commit();
            } else rollback();
        }
    };

    // ---------- split lost under us ----------
    /** HOME dismisses the split without stopping us: dock again. True = a dock is in progress, ask again later. */
    boolean recheck() {
        if (released || busy) return busy;
        if (!ours || active() && ownsPrimary()) return false;
        if (baseSys > 0 && sysuiPid(baseSys) != baseSys) return false; // SystemUI restarted: the watchdog handles it
        Log.i(TAG, "split lost -> re-dock");
        undock(false); // clears our state; dismisses nothing, the split is not ours any more
        dock();
        return false;
    }
    /** HOME (not our own pause/resume): Maps returns to the pane. */
    void homePressed() {
        homeDuringDock = true; // reset by the next dock()
        showMaps();
    }

    // ---------- undock / rollback ----------
    /** disable=true also sets the kill switch and aborts a dock in progress. */
    void undock(boolean disable) {
        if (disable) {
            h.removeCallbacks(recover);
            prefs.edit().putBoolean(K_DISABLED, true).commit();
        }
        else if (busy) return; // Maps launching over us triggers onStop; do not abort the dock
        h.removeCallbacks(poll);
        h.removeCallbacks(verify);
        h.removeCallbacks(watch);
        h.removeCallbacks(lateRollback);
        h.removeCallbacks(swap);
        h.removeCallbacks(swapVerify);
        h.removeCallbacks(swapFail);
        busy = false;
        ours = false;
        boolean hadMusic = music != null;
        music = null;
        boolean mine = prefs.getBoolean(K_STARTING, false) || prefs.getBoolean(K_DOCKED, false);
        try {
            if (mine && am != null && active() && ownsPrimary()) call("dismissSplitScreenMode", new Class[] {boolean.class}, false);
        } catch (Throwable t) { Log.w(TAG, "undock", t); }
        SharedPreferences.Editor e = prefs.edit().putBoolean(K_STARTING, false);
        if (mapsPkg != null) e.putBoolean(K_DOCKED, false); // Maps unresolved: we cannot tell, keep it
        e.commit();
        removeDivider();
        if (disable || hadMusic) changed();
    }

    /** Cancel a dock in progress (we are leaving on purpose). */
    void abort() {
        Log.i(TAG, "abort");
        h.removeCallbacks(recover);
        busy = false;
        undock(false);
    }
    void noteStop() {
        Log.i(TAG, "noteStop busy=" + busy + " ours=" + ours);
        h.removeCallbacks(recover); // onStart docks again
        if (busy) { stoppedDuringDock = true; return; }
        boolean was = ours;
        undock(false);
        if (was) try { act.moveTaskToBack(true); } catch (Throwable t) { Log.w(TAG, "toBack", t); }
    }
    void noteStart() {
        Log.i(TAG, "noteStart busy=" + busy);
        stoppedDuringDock = false;
    }

    private final Runnable lateRollback = () -> { if (busy) rollback(); };

    private void rollback() {
        if (!waitedForHome && !homeDuringDock && !active()) { // split already gone: HOME's onNewIntent may still be on its way
            waitedForHome = true;
            h.postDelayed(lateRollback, 700);
            return;
        }
        busy = false; // let undock() proceed
        if (homeDuringDock) { // HOME dismissed it mid-dock: no strike, recheck() docks again
            Log.i(TAG, "dock interrupted by HOME");
            homeDuringDock = false;
            removeDivider();
            ours = true;
            prefs.edit().putBoolean(K_STARTING, false).putBoolean(K_DOCKED, true).commit();
            return;
        }
        int f = prefs.getInt(K_FAIL, 0) + 1;
        prefs.edit().putInt(K_FAIL, f).commit();
        Log.i(TAG, "rollback fail=" + f);
        boolean off = Logic.disableAfter(f);
        if (off) why("fail");
        undock(off);
        removeDivider();
        try { ((ActivityManager) act.getSystemService(Activity.ACTIVITY_SERVICE)).moveTaskToFront(act.getTaskId(), 0); }
        catch (Throwable t) { Log.w(TAG, "toFront", t); }
    }

    /** keepSplit: configuration-change destroy, the next instance adopts. A dock in progress is always undone. */
    void release(boolean keepSplit) {
        released = true;
        h.removeCallbacks(recover);
        if (!keepSplit || busy) {
            busy = false;
            undock(false);
        }
        h.removeCallbacksAndMessages(null);
        removeDivider();
    }

    // ---------- SystemUI watchdog ----------
    private final Runnable watch = new Runnable() {
        @Override public void run() {
            if (!busy && !ours) return;
            int now = sysuiPid(baseSys);
            if (baseSys <= 0) baseSys = now; // unreadable at dock time: guard from the first sighting
            if (Logic.watchdogTrip(baseSys, now, -1, -1)) {
                Log.w(TAG, "systemui pid " + baseSys + " -> " + now);
                long t = System.currentTimeMillis();
                int n = Logic.trips(prefs.getInt(K_TRIPS, 0), prefs.getLong(K_TRIP_AT, 0), t);
                prefs.edit().putInt(K_TRIPS, n).putLong(K_TRIP_AT, t).commit();
                if (Logic.disableAfterTrips(n)) {
                    why("sysui");
                    undock(true);
                    try { Toast.makeText(act, tr("ระบบสะดุด ปิดการแบ่งจอแล้ว", "The car's system had a problem. Split screen is now off."), Toast.LENGTH_LONG).show(); } catch (Throwable ignored) { }
                    return;
                }
                busy = false; // abort a dock in progress too
                undock(false);
                if (stoppedDuringDock) return; // not on screen: onStart docks
                Log.i(TAG, "recover start trips=" + n);
                stablePid = -1;
                h.postDelayed(recover, 2000);
                return;
            }
            h.postDelayed(this, 2000);
        }
    };
    /** After a SystemUI restart: dock again once the same pid has been seen for 10 s. */
    private final Runnable recover = new Runnable() {
        @Override public void run() {
            int now = sysuiPid(-1);
            long t = SystemClock.elapsedRealtime();
            if (now <= 0 || now != stablePid) {
                stablePid = now;
                stableSince = t;
            } else if (t - stableSince >= 10_000) {
                Log.i(TAG, "recover: re-dock, systemui pid " + now);
                dock();
                return;
            }
            h.postDelayed(this, 2000);
        }
    };
    private void startWatch() {
        h.removeCallbacks(watch);
        h.postDelayed(watch, 2000);
    }

    private static boolean isSysui(int pid) {
        byte[] b = new byte[64];
        try (FileInputStream in = new FileInputStream("/proc/" + pid + "/cmdline")) {
            return SYSUI.equals(Logic.cmdName(b, Math.max(0, in.read(b))));
        } catch (Throwable t) { return false; }
    }
    /** pid of SystemUI, or -1. Checks the hint first, else scans /proc. */
    private static int sysuiPid(int hint) {
        if (hint > 0 && isSysui(hint)) return hint;
        try {
            String[] names = new File("/proc").list();
            if (names == null) return -1;
            for (String n : names) {
                if (n.isEmpty() || n.charAt(0) < '1' || n.charAt(0) > '9') continue;
                try {
                    int pid = Integer.parseInt(n);
                    if (isSysui(pid)) return pid;
                } catch (NumberFormatException ignored) { }
            }
        } catch (Throwable t) { Log.w(TAG, "scan /proc", t); }
        return -1;
    }
}
