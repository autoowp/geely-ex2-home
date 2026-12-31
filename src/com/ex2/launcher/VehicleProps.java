package com.ex2.launcher;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

/** CarPropertyManager via reflection (android.car is not in android.jar). Same pattern as LaneWatch CarProps. */
final class VehicleProps {
    static final int SOC = 0x2140A6ED, RANGE = 0x11400308;
    private static final int SPEED = 0x11600207, GEAR = 0x11400400, GEAR2 = 0x2140800F, GEAR3 = 0x2140A605,
        REGEN = 0x2140A201, MODE = 0x2140B004, // MODE: raw log only (enum unknown), never shown
        IPK = 0x2140A258, IPK_DISPLAY = 0x11600208, // cluster speed; the car wrapper delivers IPK events as IPK_DISPLAY
        CHG_CONN = 0x2140A143, CHG_STS = 0x2140A144, CHG_PLUG = 0x2140A6B0,
        AC_PWR = 0x2140A6B3, DC_PWR = 0x2140A6B4, AC_VAL = 0x2140A6D8,
        DCHA_I = 0x2160B055, DCHA_V = 0x2160B056, CHG_LEFT = 0x2140A6B6;
    private static final int[] LIVE_IDS = {SPEED, GEAR, GEAR2, GEAR3,
        REGEN, MODE, CHG_CONN, CHG_STS, CHG_PLUG, AC_PWR, DC_PWR, AC_VAL, DCHA_I, DCHA_V, CHG_LEFT};
    private static final String TAG = "Ex2Home";
    private static final long RETRY_MIN_MS = 5000, RETRY_MAX_MS = 30000, POLL_MS = 3000, LOG_MS = 60000, PUB_MIN_MS = 100;

    interface Cb { void onProp(int id, Number value); void onLive(Logic.Live l); } // main thread

    private final Context ctx;
    private final boolean sim;
    private final Cb cb;
    private final Handler main = new Handler(Looper.getMainLooper());
    private volatile boolean stopped = true;
    private volatile Object car, mgr, listener;
    private Class<?> listenerCls;
    private volatile long retryMs = RETRY_MIN_MS;
    private final ConcurrentHashMap<Integer, Float> cache = new ConcurrentHashMap<>(); // latest value per id (events + poll)
    private final AtomicBoolean pubPending = new AtomicBoolean();
    private static final Logic.Fresh packKw = new Logic.Fresh(), acKw = new Logic.Fresh(), dcKw = new Logic.Fresh(); // main thread only; static: must outlive a restart of the screen
    private volatile long lastPub;
    private Logic.Live shown; // main thread only; a new page has a new VehicleProps
    private final ConcurrentHashMap<Integer, Float> posted = new ConcurrentHashMap<>(); // last SOC/RANGE sent to the UI
    private final Logic.SpeedPick speedPick = new Logic.SpeedPick(); // main thread only
    private volatile float ipk = Float.NaN, shownSpd = Float.NaN;
    private volatile int ipkSeq; // counts IPK events (a repeated value counts too)
    private int ipkSampled;

    /** sim = SIM build: no android.car, simulated data at 1 Hz. */
    VehicleProps(Context c, boolean sim, Cb cb) {
        ctx = c.getApplicationContext();
        this.sim = sim;
        this.cb = cb;
    }

    void start() {
        stopped = false;
        pubPending.set(false);
        retryMs = RETRY_MIN_MS;
        if (!sim) { attempt(); return; }
        Thread t = new Thread(this::simLoop, TAG + "-sim");
        t.setDaemon(true);
        t.start();
    }

    private void simLoop() {
        post(SOC, 79f);
        post(RANGE, 316);
        for (int t = 0; !stopped; t++) {
            postLive(Logic.sim(t));
            try { Thread.sleep(1000); } catch (InterruptedException e) { return; }
        }
    }

    private void attempt() {
        if (stopped) return;
        Thread t = new Thread(this::connect, TAG + "-car"); // fresh thread per attempt
        t.setDaemon(true);
        t.start();
    }

    private void connect() {
        boolean ok = false;
        try {
            ok = tryConnect();
        } catch (Throwable t) {
            Log.w(TAG, "car connect failed", t);
        }
        if (ok) {
            retryMs = RETRY_MIN_MS;
            Object m = mgr;
            if (m != null) poll(m); // stays on this background thread until stop()
            return;
        }
        Object c = car;
        car = mgr = listener = null;
        if (c != null) disconnect(c);
        if (stopped) return;
        main.postDelayed(this::attempt, retryMs);
        retryMs = Math.min(retryMs * 2, RETRY_MAX_MS);
    }

    /** Background thread; stop() may null the fields at any time, so every call here uses the locals. */
    private boolean tryConnect() throws Exception {
        Object c = Class.forName("android.car.Car").getMethod("createCar", Context.class).invoke(null, ctx);
        if (c == null) return false;
        if (stopped) { disconnect(c); return true; }
        car = c;
        Object m = c.getClass().getMethod("getCarManager", String.class).invoke(c, "property");
        if (m == null) return false;
        mgr = m;
        for (int id : new int[] {SOC, RANGE}) {
            Number n = read(m, id);
            if (n != null) post(id, n);
        }
        listenerCls = Class.forName("android.car.hardware.property.CarPropertyManager$CarPropertyEventListener");
        Object l = Proxy.newProxyInstance(listenerCls.getClassLoader(), new Class<?>[] {listenerCls}, (p, mm, a) -> {
            switch (mm.getName()) {
                case "onChangeEvent": onEvent(a[0]); return null;
                case "hashCode": return System.identityHashCode(p);
                case "equals": return p == a[0];
                case "toString": return "Ex2Home.Listener";
                default: return null;
            }
        });
        listener = l;
        Method reg = null;
        for (Method x : m.getClass().getMethods())
            if (x.getName().equals("registerListener") && x.getParameterTypes().length == 3) { reg = x; break; }
        if (reg == null) return false;
        for (int id : new int[] {SOC, RANGE}) {
            if (stopped) break;
            try { reg.invoke(m, l, id, 0f); } // 0f = ON_CHANGE
            catch (Throwable t) { Log.w(TAG, "registerListener 0x" + Integer.toHexString(id), t); }
        }
        for (int id : LIVE_IDS) { // each in its own try: an id the car lacks must not break the others
            if (stopped) break;
            try { reg.invoke(m, l, id, id == SPEED ? 10f : 0f); }
            catch (Throwable t) { Log.w(TAG, "registerListener 0x" + Integer.toHexString(id), t); }
        }
        if (!stopped) {
            try { reg.invoke(m, l, IPK, 10f); } // events only, never polled: a faked 0 must not overwrite it
            catch (Throwable t) { Log.w(TAG, "registerListener 0x" + Integer.toHexString(IPK), t); }
            modes.init(ctx, m);
        }
        if (stopped) release(c, m, l); // stop() ran meanwhile and may have missed this connection
        return true;
    }

    private static Number read(Object m, int id) {
        try { return (Integer) m.getClass().getMethod("getIntProperty", int.class, int.class).invoke(m, id, 0); } catch (Throwable ignored) { }
        try { return (Float) m.getClass().getMethod("getFloatProperty", int.class, int.class).invoke(m, id, 0); } catch (Throwable ignored) { }
        return null;
    }

    private void onEvent(Object ev) {
        try {
            int id = (Integer) ev.getClass().getMethod("getPropertyId").invoke(ev);
            Object v = ev.getClass().getMethod("getValue").invoke(ev);
            if (!(v instanceof Number)) return;
            if (id == SOC || id == RANGE) { post(id, (Number) v); return; }
            if (id == IPK || id == IPK_DISPLAY) { ipk = ((Number) v).floatValue(); ipkSeq++; }
            else cache.put(id, ((Number) v).floatValue());
            requestLive();
        } catch (Throwable t) {
            Log.w(TAG, "event", t);
        }
    }

    /** Slow fallback poll (events do the live work): refresh cache, log raw ids. Read-only: never sets a property. */
    private void poll(Object m) {
        long lastLog = 0;
        while (!stopped) {
            long now = SystemClock.uptimeMillis();
            StringBuilder sb = lastLog == 0 || now - lastLog >= LOG_MS ? new StringBuilder("raw") : null;
            for (int id : LIVE_IDS) {
                float x = readRaw(m, id);
                if (!Float.isNaN(x)) cache.put(id, x);
                if (sb != null) sb.append(" 0x").append(Integer.toHexString(id)).append('=').append(x);
            }
            for (int id : new int[] {SOC, RANGE}) { // ON_CHANGE events alone can go stale: re-read, post only changes
                float x = readRaw(m, id);
                Float old = posted.get(id);
                if (!Float.isNaN(x) && (old == null || old != x)) post(id, x);
            }
            modes.pollPower(sb);
            if (sb != null) {
                lastLog = now;
                Log.i("Ex2Launcher", sb.append(" ipk=").append(ipk).append(" perf=").append(f(SPEED)).append(" shown=").append(shownSpd)
                        .append(" range=").append(posted.get(RANGE)).append(" soc=").append(posted.get(SOC)).toString());
            }
            requestLive();
            try { Thread.sleep(POLL_MS); } catch (InterruptedException e) { return; }
        }
    }

    private float f(int id) { Float x = cache.get(id); return x == null ? Float.NaN : x; }

    /** Any thread: coalesce into one main-thread publish, at most one per PUB_MIN_MS. */
    private void requestLive() {
        if (!pubPending.compareAndSet(false, true)) return;
        main.postDelayed(pubRun, Math.max(0, lastPub + PUB_MIN_MS - SystemClock.uptimeMillis()));
    }

    private final Runnable pubRun = this::publish;
    final CarModes modes = new CarModes(this::requestLive); // drive mode / regen via adaptapi (car only)

    private void publish() {
        pubPending.set(false);
        if (stopped) return;
        lastPub = SystemClock.uptimeMillis();
        Logic.Live l = new Logic.Live();
        float spd = f(SPEED);
        l.gear = Logic.gearIndex(f(GEAR2), f(GEAR3), f(GEAR));
        boolean driving = !Float.isNaN(spd) && Math.abs(spd) >= 1f || l.gear > 0;
        int seq = ipkSeq; // read before the value: a newer event republishes
        float cluster = ipk;
        if (seq != ipkSampled) { ipkSampled = seq; speedPick.sample(Math.abs(spd)); }
        l.speed = shownSpd = speedPick.shown(Math.abs(spd), Math.abs(cluster));
        l.mode = modes.has(false) ? modes.get(false) : -1; // -1 = no segment selected rather than a wrong one
        l.regen = modes.has(true) ? modes.get(true) : Logic.levelIndex(f(REGEN));
        l.charge = Logic.charge(acKw.of(nzOr(f(AC_PWR), modes.pw(CarModes.P_AC)), driving),
                dcKw.of(nzOr(f(DC_PWR), nzOr(modes.pw(CarModes.P_DC), modes.pw(CarModes.P_DC2))), driving),
                f(DCHA_I), f(DCHA_V), f(AC_VAL), f(CHG_LEFT), l.gear, spd,
                packKw.of(Logic.netKw(modes.pw(CarModes.P_DIS), modes.pw(CarModes.P_CHG)), driving));
        if (l.same(shown)) return; // the car sends about 25 values a second, most change nothing on the page
        shown = l;
        cb.onLive(l);
    }

    private static float nzOr(float a, float b) { return !Float.isNaN(a) && a != 0f ? a : b; }

    private void postLive(Logic.Live l) {
        main.post(() -> { if (!stopped) cb.onLive(l); });
    }

    /** Untruncated value, NaN = unreadable. Typed getters only if getProperty is absent: they may fake 0 when unsupported. */
    private static float readRaw(Object m, int id) {
        Object v = null;
        try {
            try {
                Object p = m.getClass().getMethod("getProperty", int.class, int.class).invoke(m, id, 0);
                if (p != null) v = p.getClass().getMethod("getValue").invoke(p);
            } catch (NoSuchMethodException e) {
                v = read(m, id);
            }
        } catch (Throwable ignored) { }
        return v instanceof Number ? ((Number) v).floatValue() : Float.NaN;
    }

    private void post(int id, Number v) {
        posted.put(id, v.floatValue());
        main.post(() -> { if (!stopped) cb.onProp(id, v); });
    }

    void stop() {
        stopped = true;
        modes.stop();
        main.removeCallbacksAndMessages(null);
        pubPending.set(false);
        release(car, mgr, listener);
    }

    private void release(Object c, Object m, Object l) {
        try {
            if (m != null && l != null)
                m.getClass().getMethod("unregisterListener", listenerCls).invoke(m, l);
        } catch (Throwable ignored) { }
        if (c != null) disconnect(c);
        car = mgr = listener = null;
    }

    private static void disconnect(Object c) {
        try { c.getClass().getMethod("disconnect").invoke(c); } catch (Throwable ignored) { }
    }
}
