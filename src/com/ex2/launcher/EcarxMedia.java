package com.ex2.launcher;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import java.lang.reflect.Array;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;

/**
 * Now-playing from the ECARX media center. The SDK classes are loaded at runtime from the Flyme SystemUI plugin APK
 * (pure reflection, nothing bundled). Any failure leaves this inert. Public API: main thread only.
 */
final class EcarxMedia {
    private static final String TAG = "Ex2Home";
    private static final String PLUGIN = "com.flyme.auto.systemuiplugin";
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    // process-wide: init once
    private static ClassLoader cl;
    private static Object api, ctrl, initProxy;
    private static boolean initStarted;
    private static EcarxMedia active;
    private static Context appCtx;

    private final Context ctx;
    private final Runnable changed;
    private Object proxy;
    private boolean started, registered, got;

    private String pkg, title, artist, album, subtitle, freq, radioName, pendPkg;
    private int pendType;
    private int srcType = -1, itemType = -1; // live source type / latest MediaItem's, -1 = unknown
    private long duration, updated, progMs, progStamp;
    private int psState = -1; // ecarx PlaybackState: PLAYING 1, PAUSED 0, NONE -1

    EcarxMedia(Context c, Runnable onChanged) { ctx = c; changed = onChanged; }

    // ---------- lifecycle ----------
    void start() {
        started = true;
        active = this;
        try {
            if (ctrl != null) { attach(); return; }
            if (initStarted) return; // pending or failed earlier: do not retry this process
            initStarted = true;
            Context app = ctx.getApplicationContext() != null ? ctx.getApplicationContext() : ctx;
            appCtx = app;
            cl = ctx.createPackageContext(PLUGIN, Context.CONTEXT_INCLUDE_CODE | Context.CONTEXT_IGNORE_SECURITY).getClassLoader();
            Object a = cl.loadClass("com.ecarx.eas.sdk.mediacenter.MediaCenterAPI").getMethod("get", Context.class).invoke(null, app);
            api = a;
            Class<?> ci = cl.loadClass("com.ecarx.eas.sdk.ECarXApiClient$Callback");
            initProxy = Proxy.newProxyInstance(cl, new Class<?>[] {ci}, (p, m, args) -> {
                if (m.getDeclaringClass() == Object.class) return objCall(p, m, args);
                if ("onAPIReady".equals(m.getName()) && args != null && args.length > 0) {
                    if (Boolean.TRUE.equals(args[0])) MAIN.post(EcarxMedia::apiReady);
                    else MAIN.post(YtmBridge.I::onApiDown);
                }
                return dflt(m.getReturnType());
            });
            call(a, "init", app, initProxy);
        } catch (Throwable t) { Log.w(TAG, "ecarx start", t); }
    }

    void cancelPending() { pendPkg = null; }

    void stop() {
        started = false;
        pendPkg = null;
        if (active == this) active = null;
        try { if (registered && proxy != null && ctrl != null) call(ctrl, "unregisterCallback", proxy); }
        catch (Throwable t) { Log.w(TAG, "ecarx unregister", t); }
        registered = false;
    }

    private static void apiReady() {
        try { ctrl = call(api, "getEasMediaController"); } catch (Throwable t) { Log.w(TAG, "ecarx ctrl", t); }
        if (ctrl == null) Log.w(TAG, "ecarx: no controller");
        else if (active != null && active.started) { active.attach(); active.runPending(); }
        YtmBridge.I.onApi(appCtx, api, cl); // whether or not an activity is up
    }

    private void attach() {
        if (registered || ctrl == null) return;
        try {
            Class<?> ci = cl.loadClass("ecarx.xsf.mediacenter.session.EasMediaController$Callback");
            proxy = Proxy.newProxyInstance(cl, new Class<?>[] {ci}, this::onCall);
            Object ok = call(ctrl, "registerCallback", proxy);
            registered = true;
            Log.i(TAG, "ecarx registered=" + ok);
        } catch (Throwable t) { Log.w(TAG, "ecarx register", t); return; }
        try { Object t = call(ctrl, "getCurrentMediaSourceType"); if (t instanceof Number && ((Number) t).intValue() >= 0) srcType = ((Number) t).intValue(); } catch (Throwable t) { Log.w(TAG, "ecarx srcType", t); }
        try { Object pi = call(ctrl, "getPlaybackInfo"); if (pi != null) readInfo(pi); } catch (Throwable t) { Log.w(TAG, "ecarx info", t); }
        try { psState = stateOf(call(ctrl, "getPlaybackState")); } catch (Throwable t) { Log.w(TAG, "ecarx state", t); }
        touch();
    }

    /** Binder thread: just hop to main. */
    private Object onCall(Object p, Method m, Object[] args) {
        if (m.getDeclaringClass() == Object.class) return objCall(p, m, args);
        final Object a0 = args != null && args.length > 0 ? args[0] : null;
        switch (m.getName()) {
            case "onPlaybackInfoChange":
                if (a0 != null) MAIN.post(() -> { if (started) { readInfo(a0); touch(); } });
                break;
            case "onPlaybackStateChanged":
                if (a0 != null) { final int s = stateOf(a0); MAIN.post(() -> { if (started) { psState = s; touch(); } }); }
                break;
            case "onPlayProgressUpdated":
                if (a0 instanceof Number) {
                    final long pm = ((Number) a0).longValue();
                    MAIN.post(() -> { if (started) { progMs = pm; progStamp = SystemClock.elapsedRealtime(); touch(); } });
                }
                break;
            case "onMediaSourceTypeChanged": {
                Object last = args != null && args.length > 0 ? args[args.length - 1] : null;
                if (last instanceof Integer && (Integer) last >= 0) { final int t = (Integer) last; MAIN.post(() -> { if (started) { srcType = t; touch(); } }); }
                break;
            }
            default: break;
        }
        return dflt(m.getReturnType());
    }

    private void touch() {
        got = true;
        updated = SystemClock.elapsedRealtime();
        if (started) changed.run();
    }

    private void readInfo(Object info) {
        pkg = str(g(info, "getPkgName"));
        Object it = g(info, "getMediaItem");
        title = artist = album = subtitle = freq = radioName = null;
        duration = 0;
        itemType = -1;
        if (it == null) return;
        title = str(g(it, "getTitle"));
        artist = str(g(it, "getArtist"));
        album = str(g(it, "getAlbum"));
        subtitle = str(g(it, "getSubtitle"));
        freq = str(g(it, "getRadioFrequency"));
        if (freq == null) freq = Logic.freqIn(title, subtitle, artist, album); // Geely radio: "FM-88.00MHz" in the text fields
        radioName = str(g(it, "getRadioName"));
        Object d = g(it, "getDuration");
        duration = d instanceof Number ? ((Number) d).longValue() : 0;
        Object st = g(it, "getSourceType");
        if (st instanceof Number) itemType = ((Number) st).intValue();
    }

    // ---------- state ----------
    boolean valid() { return got && !own() && (title != null || freq != null || radioName != null || playing()); }
    boolean playing() { return psState == 1 && !own(); }
    /** The focused client is our YtmBridge: the card follows the MediaSession itself. */
    private boolean own() { return Logic.ownInfo(pkg); }
    long positionMs() {
        long p = progMs;
        if (playing() && progStamp > 0) p += SystemClock.elapsedRealtime() - progStamp;
        return Math.max(0, duration > 0 ? Math.min(p, duration) : p);
    }
    private static int stateOf(Object ps) {
        try { return ((Number) call(ps, "getState")).intValue(); } catch (Throwable t) { return -1; }
    }
    int type() { return Logic.effectiveType(srcType, itemType, pkg); }
    String source() { return Logic.ecarxSource(type()); }
    boolean radio() { String s = source(); return "fm".equals(s) || "am".equals(s) || "dab".equals(s); }
    long updated() { return updated; }
    String pkg() { return pkg; }
    String title() { return title; }
    String artist() { return artist; }
    String album() { return album; }
    String freq() { return freq; }
    String radioName() { return radioName; }
    long duration() { return duration; }

    /** PLAY 1, PAUSE 0, NEXT 10, PREVIOUS 9. */
    void transport(int code) {
        try {
            if (ctrl != null) call(call(ctrl, "getTransportControls"), "transportControl", code, null);
        } catch (Throwable t) { Log.w(TAG, "ecarx transport " + code, t); }
    }

    /** Switch source without opening its UI (same call Flyme SystemUI makes). */
    void select(String p, int type) {
        try {
            if (ctrl == null) { pendPkg = p; pendType = type; Log.i(TAG, "ecarx select: controller not ready, queued " + p); return; }
            pendPkg = null;
            Object r = call(call(ctrl, "getTransportControls"), "setMediaSource", p, type);
            Log.i(TAG, "ecarx setMediaSource " + p + " " + type + " -> " + r);
        } catch (Throwable t) { Log.w(TAG, "ecarx select " + p, t); }
    }

    private void runPending() {
        String p = pendPkg;
        if (p != null) select(p, pendType);
    }

    /** Effective type, asking the controller first. */
    int sourceType() {
        try {
            Object t = ctrl == null ? null : call(ctrl, "getCurrentMediaSourceType");
            if (t instanceof Number && ((Number) t).intValue() >= 0) return ((Number) t).intValue();
        } catch (Throwable t) { Log.w(TAG, "ecarx srcType", t); }
        return type();
    }

    // ---------- reflection helpers ----------
    private static Object g(Object o, String m) {
        try { return call(o, m); } catch (Throwable t) { return null; }
    }
    private static String str(Object o) {
        if (o == null) return null;
        String s = o.toString().trim();
        return s.isEmpty() ? null : s;
    }
    private static Object objCall(Object p, Method m, Object[] a) {
        switch (m.getName()) {
            case "equals": return p == a[0];
            case "hashCode": return System.identityHashCode(p);
            default: return "EcarxProxy";
        }
    }
    private static Object dflt(Class<?> r) {
        return r == void.class || !r.isPrimitive() ? null : Array.get(Array.newInstance(r, 1), 0);
    }
    private static boolean fits(Class<?> p, Object a) {
        if (a == null) return !p.isPrimitive();
        if (p == int.class) return a instanceof Integer;
        if (p == boolean.class) return a instanceof Boolean;
        if (p == long.class) return a instanceof Long || a instanceof Integer;
        return !p.isPrimitive() && p.isInstance(a);
    }
    /** Call a public method by name + arg count/types (null args allowed). */
    static Object call(Object o, String name, Object... args) throws Exception {
        for (Method m : o.getClass().getMethods()) {
            Class<?>[] pt = m.getParameterTypes();
            if (!m.getName().equals(name) || pt.length != args.length) continue;
            boolean ok = true;
            for (int i = 0; i < pt.length; i++) if (!fits(pt[i], args[i])) ok = false;
            if (!ok) continue;
            try { m.setAccessible(true); } catch (Throwable ignored) { }
            try { return m.invoke(o, args); }
            catch (InvocationTargetException e) { throw e.getCause() instanceof Exception ? (Exception) e.getCause() : e; }
        }
        throw new NoSuchMethodException(name);
    }
}
