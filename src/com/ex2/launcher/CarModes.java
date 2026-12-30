package com.ex2.launcher;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.concurrent.atomic.AtomicIntegerArray;
import java.util.concurrent.atomic.AtomicReferenceArray;

/**
 * Drive mode + regen through the ECARX adaptapi wrapper (on the car's BOOTCLASSPATH; pure reflection, inert elsewhere).
 * Index 0 = drive mode (Eco/Comfort/Dynamic), 1 = regen (low/mid/high). Reads and writes go through the wrapper's
 * property id and value mapping, exactly like the Flyme energy app. Any failure = no value, never a write.
 */
final class CarModes {
    private static final String TAG = "Ex2Home", PKG = "com.ecarx.xui.adaptapi.car.";
    private static final int[] FUNC = {570491136, 537003264};
    private static final int[][] VALS = {{570491137, 570491138, 570491139}, {537003265, 537003266, 537003267}}; // adapt values per index
    private static final long REREAD_MS = 800;

    // Power functions resolved through the wrapper (direct HAL reads stay 0). Index = P_* below.
    static final int P_DIS = 0, P_CHG = 1, P_AC = 6, P_DC = 7, P_DC2 = 8, P_WI = 9;
    private static final int[] PW = {606099200, 606098432, 606108928, 606110208, 570622217, 604045568,
        559939983, 559939984, 606105856, 605291008, 605290752}; // dis, chg, drive%, recovery, propulsion, flow, ac, dc, dc2, workI, workV
    private final int[] pwPid = new int[PW.length]; // 0 = unresolved
    private final Object[] pwObj = new Object[PW.length];
    private final float[] pwRaw = nans(), pwAdapt = nans();

    private static float[] nans() { float[] a = new float[PW.length]; java.util.Arrays.fill(a, Float.NaN); return a; }

    /** Adapt value if the wrapper gave a number, else raw; NaN = unresolved/unreadable. */
    float pw(int k) { return Float.isNaN(pwAdapt[k]) ? pwRaw[k] : pwAdapt[k]; }

    private final Runnable changed; // any thread
    private final Handler main = new Handler(Looper.getMainLooper());
    private final AtomicReferenceArray<Object> pid = new AtomicReferenceArray<>(2);
    private final AtomicIntegerArray propId = new AtomicIntegerArray(2), idx = new AtomicIntegerArray(new int[] {-1, -1});
    private volatile Object mgr, listener;
    private volatile boolean stopped; // final: one CarModes per VehicleProps
    private volatile Class<?> pidCls, listenerCls;

    private final java.util.concurrent.atomic.AtomicBoolean[] busy = {new java.util.concurrent.atomic.AtomicBoolean(), new java.util.concurrent.atomic.AtomicBoolean()};
    private final boolean[] ok = new boolean[2]; // verified-unlock cache, loaded in init()
    private volatile android.content.SharedPreferences prefs;

    CarModes(Runnable changed) { this.changed = changed; }

    /** True once a write of this function was read back as requested (persisted): then it may be changed in any gear. */
    boolean verified(boolean regen) { return ok[regen ? 1 : 0]; }

    private void setVerified(int k, boolean v) {
        ok[k] = v;
        android.content.SharedPreferences p = prefs;
        if (p != null) p.edit().putBoolean(k == 1 ? "ok_regen" : "ok_mode", v).apply();
    }

    /** True once the wrapper resolved this function: Live value comes from here (-1 = no selection). */
    boolean has(boolean regen) { return pid.get(regen ? 1 : 0) != null; }
    int get(boolean regen) { return idx.get(regen ? 1 : 0); }

    /** Background thread, once. m = CarPropertyManager. stop() may run at any time: calls use the locals. */
    void init(Context ctx, Object m) {
        if (stopped) return;
        Object l = null;
        try {
            prefs = ctx.getSharedPreferences("carmodes", Context.MODE_PRIVATE);
            ok[0] = prefs.getBoolean("ok_mode", false);
            ok[1] = prefs.getBoolean("ok_regen", false);
            Object w = Class.forName(PKG + "Car").getMethod("createWrapper", Context.class).invoke(null, ctx);
            if (w == null) { Log.w(TAG, "modes: no wrapper"); return; }
            Method gw = Class.forName(PKG + "IWrapper").getMethod("getWrappedPropertyId", int.class, int.class);
            pidCls = Class.forName(PKG + "IWrapper$IPropertyId");
            listenerCls = Class.forName("android.car.hardware.property.CarPropertyManager$CarPropertyEventListener");
            mgr = m;
            l = Proxy.newProxyInstance(listenerCls.getClassLoader(), new Class<?>[] {listenerCls}, (p, mm, a) -> {
                switch (mm.getName()) {
                    case "onChangeEvent": onEvent(a[0]); return null;
                    case "hashCode": return System.identityHashCode(p);
                    case "equals": return p == a[0];
                    case "toString": return "Ex2Home.ModesListener";
                    default: return null;
                }
            });
            listener = l;
            Method reg = null;
            for (Method x : m.getClass().getMethods())
                if (x.getName().equals("registerListener") && x.getParameterTypes().length == 3) { reg = x; break; }
            for (int k = 0; k < 2 && !stopped; k++) {
                Object p = gw.invoke(w, 2, FUNC[k]); // ID_TYPE_FUNCTION
                if (p == null) { Log.w(TAG, "modes: no pid for " + FUNC[k]); continue; }
                propId.set(k, (Integer) pidCls.getMethod("getPropertyId").invoke(p));
                pid.set(k, p);
                if (reg != null) {
                    try { reg.invoke(m, l, propId.get(k), 0f); }
                    catch (Throwable t) { Log.w(TAG, "modes register " + k, t); }
                }
                try { refresh(k); } catch (Throwable t) { Log.w(TAG, "modes read " + k, t); }
            }
            for (int k = 0; k < PW.length && !stopped; k++) { // each in its own try: one bad function must not stop the rest
                try {
                    Object p = gw.invoke(w, 2, PW[k]);
                    if (p == null) { Log.i(TAG, "pw func=" + PW[k] + " unresolved"); continue; }
                    pwPid[k] = (Integer) pidCls.getMethod("getPropertyId").invoke(p);
                    pwObj[k] = p;
                    if (reg != null) {
                        try { reg.invoke(m, l, pwPid[k], 0f); }
                        catch (Throwable t) { Log.w(TAG, "pw register " + PW[k], t); }
                    }
                    pwUpdate(k, readNum(m, pwPid[k]));
                    Log.i(TAG, "pw func=" + PW[k] + " pid=0x" + Integer.toHexString(pwPid[k]) + " raw=" + pwRaw[k] + " adapt=" + pwAdapt[k]);
                } catch (Throwable t) { Log.w(TAG, "pw func=" + PW[k] + " unresolved", t); }
            }
        } catch (ClassNotFoundException e) {
            Log.i(TAG, "modes: adaptapi not available");
        } catch (Throwable t) { Log.w(TAG, "modes init", t); }
        if (stopped) release(m, l); // stop() ran during init
    }

    void stop() {
        stopped = true;
        release(mgr, listener);
    }

    private void release(Object m, Object l) {
        try {
            if (m != null && l != null) m.getClass().getMethod("unregisterListener", listenerCls).invoke(m, l);
        } catch (Throwable ignored) { }
        mgr = listener = null;
        for (int k = 0; k < 2; k++) { pid.set(k, null); idx.set(k, -1); }
        for (int k = 0; k < PW.length; k++) { pwPid[k] = 0; pwObj[k] = null; pwRaw[k] = pwAdapt[k] = Float.NaN; }
    }

    private float readNum(Object m, int id) {
        try {
            Object p = m.getClass().getMethod("getProperty", int.class, int.class).invoke(m, id, 0);
            Object v = p == null ? null : p.getClass().getMethod("getValue").invoke(p);
            if (v instanceof Number) return ((Number) v).floatValue();
        } catch (Throwable ignored) { }
        try { return (Integer) m.getClass().getMethod("getIntProperty", int.class, int.class).invoke(m, id, 0); } catch (Throwable ignored) { }
        try { return (Float) m.getClass().getMethod("getFloatProperty", int.class, int.class).invoke(m, id, 0); } catch (Throwable ignored) { }
        return Float.NaN;
    }

    private void pwUpdate(int k, float raw) {
        pwRaw[k] = raw;
        Object p = pwObj[k];
        if (p == null || Float.isNaN(raw)) { pwAdapt[k] = Float.NaN; return; }
        try {
            Object a = pidCls.getMethod("getPropertyAdaptValue", int.class).invoke(p, (int) raw); // shortcut: int-only adapt, fractions truncated
            pwAdapt[k] = a instanceof Number ? ((Number) a).floatValue() : Float.NaN;
        } catch (Throwable t) { pwAdapt[k] = Float.NaN; }
    }

    /** Poll thread: re-read every resolved power function; returns " f<id>=raw/adapt ..." for the raw log line. */
    String pollPower() {
        Object m = mgr;
        StringBuilder sb = new StringBuilder();
        if (m == null) return "";
        for (int k = 0; k < PW.length; k++) {
            if (pwObj[k] == null) continue;
            pwUpdate(k, readNum(m, pwPid[k]));
            sb.append(" f").append(PW[k]).append('=').append(pwRaw[k]).append('/').append(pwAdapt[k]);
        }
        return sb.toString();
    }

    private void onEvent(Object ev) {
        try {
            int id = (Integer) ev.getClass().getMethod("getPropertyId").invoke(ev);
            Object v = ev.getClass().getMethod("getValue").invoke(ev);
            if (!(v instanceof Number)) return;
            for (int k = 0; k < 2; k++) if (pid.get(k) != null && propId.get(k) == id) apply(k, ((Number) v).intValue());
            for (int k = 0; k < PW.length; k++) if (pwObj[k] != null && pwPid[k] == id) { pwUpdate(k, ((Number) v).floatValue()); changed.run(); }
        } catch (Throwable t) { Log.w(TAG, "modes event", t); }
    }

    private void refresh(int k) throws Exception {
        Object m = mgr;
        if (m == null || pid.get(k) == null) return;
        apply(k, (Integer) m.getClass().getMethod("getIntProperty", int.class, int.class).invoke(m, propId.get(k), 0));
    }

    private void apply(int k, int raw) {
        Object p = pid.get(k);
        if (p == null) return;
        int i = -1;
        Object a = null;
        try {
            a = pidCls.getMethod("getPropertyAdaptValue", int.class).invoke(p, raw);
            if (a instanceof Number) for (int j = 0; j < 3; j++) if (VALS[k][j] == ((Number) a).intValue()) i = j;
        } catch (Throwable t) { Log.w(TAG, "modes adapt", t); }
        Log.i(TAG, "modes pid=0x" + Integer.toHexString(propId.get(k)) + " raw=" + raw + " adapt=" + a + " idx=" + i + (k == 1 ? " regen" : " mode"));
        if (idx.getAndSet(k, i) != i) changed.run();
    }

    /** Request a change; the UI moves only when the car reports it back. onFail runs on the main thread. */
    void set(boolean regen, int index, Runnable onFail) {
        final int k = regen ? 1 : 0;
        if (!busy[k].compareAndSet(false, true)) return; // a write is already in flight: ignore the tap
        Thread t = new Thread(() -> {
            boolean ok = false;
            try {
                Object p = pid.get(k), m = mgr;
                if (p == null || m == null || index < 0 || index > 2) throw new IllegalStateException("no wrapper/pid");
                Object v = pidCls.getMethod("getPropertyValue", int.class).invoke(p, VALS[k][index]);
                if (!(v instanceof Number)) throw new IllegalStateException("no value for " + VALS[k][index]);
                Log.i(TAG, "modes set " + (regen ? "regen" : "mode") + " idx=" + index + " adapt=" + VALS[k][index] + " raw=" + v);
                m.getClass().getMethod("setIntProperty", int.class, int.class, int.class).invoke(m, propId.get(k), 0, ((Number) v).intValue());
                ok = true;
                Thread.sleep(REREAD_MS);
                refresh(k);
                Log.i(TAG, "modes after write idx=" + idx.get(k) + " wanted=" + index);
                boolean match = idx.get(k) == index;
                setVerified(k, match);
                Log.i(TAG, "modes verified " + (regen ? "regen" : "mode") + "=" + match);
            } catch (Throwable e) {
                Log.w(TAG, "modes set failed", e);
            } finally {
                busy[k].set(false);
            }
            if (!ok) main.post(onFail);
        }, TAG + "-modes");
        t.setDaemon(true);
        t.start();
    }
}
