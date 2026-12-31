package com.ex2.launcher;

import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import dalvik.system.InMemoryDexClassLoader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

/**
 * Makes the user's music and video apps, and any other app they installed once it plays, sources of the car's ECARX
 * media center (bottom bar + steering-wheel keys go to the focused client only), one client per app. Process-wide, outlives the activity. Fed by EcarxMedia with the SDK API
 * object. Any failure leaves it inert, no retry.
 */
final class YtmBridge {
    private static final String TAG = "Ex2Home";
    static final String PREF = "ytm_bridge"; // default on, covers every app
    static final YtmBridge I = new YtmBridge();

    private final Handler main = new Handler(Looper.getMainLooper());
    private final List<App> apps = new ArrayList<>(); // main thread only; only grows, so no client changes hands
    private final List<Logic.Focus> focuses = new ArrayList<>(); // main thread only
    private Context ctx;
    private Object api;
    private ClassLoader plugin;
    private Class<?> clientCls;
    private boolean watching;

    private YtmBridge() { }

    /** Main thread. The media center is (back) up: any old token is stale. */
    void onApi(Context app, Object mediaCenterApi, ClassLoader pluginLoader) {
        try {
            ctx = app;
            api = mediaCenterApi;
            plugin = pluginLoader;
            if (enabled()) register();
        } catch (Throwable t) { off(t); }
    }

    /** The user's music and video apps (null = none): there from the start, the others join when they play. */
    void setApps(String music, String video) {
        try {
            if (add(music) | add(video)) watch();
        } catch (Throwable t) { off(t); }
    }
    /** True = new and registered. */
    private boolean add(String pkg) throws Exception {
        if (pkg == null || app(pkg) != null) return false;
        App a = new App(pkg, apps.size());
        apps.add(a);
        focuses.add(a.focus);
        java.util.Set<String> s = new java.util.HashSet<>(Logic.bridged);
        s.add(pkg);
        Logic.bridged = s;
        if (api == null || !enabled()) return false;
        a.register();
        return true;
    }
    private App app(String pkg) {
        for (App a : apps) if (a.pkg.equals(pkg)) return a;
        return null;
    }

    void onApiDown() {
        for (App a : apps) {
            a.token = null;
            a.focus.focused = false;
            main.removeCallbacks(a.progress);
        }
    }

    /** The off switch, see LauncherActivity. */
    void setEnabled(Context c, boolean on) {
        c.getSharedPreferences(SplitHome.PREFS, Context.MODE_PRIVATE).edit().putBoolean(PREF, on).apply();
        try {
            if (api == null) return;
            if (on) { if (!registered()) register(); return; }
            unregister();
            KeepAlive.set(ctx, false);
            Log.i(TAG, "bridge disabled");
        } catch (Throwable t) { off(t); }
    }

    private boolean registered() {
        for (App a : apps) if (a.token != null) return true;
        return false;
    }

    private void unregister() {
        for (App a : apps)
            if (a.token != null) try { EcarxMedia.call(api, "unregister", a.token); }
            catch (Throwable t) { Log.w(TAG, "bridge " + a.pkg + " unregister: " + t); }
        onApiDown();
    }

    /** Any failure: give the media center back (v6.1 behaviour) until it next reports ready. */
    private void off(Throwable t) {
        Log.w(TAG, "bridge off: " + t);
        unregister();
        KeepAlive.set(ctx, false);
    }

    private boolean enabled() { return ctx.getSharedPreferences(SplitHome.PREFS, Context.MODE_PRIVATE).getBoolean(PREF, true); }

    /** One media-center client per installed app. */
    private void register() throws Exception {
        unregister();
        for (App a : apps) a.register();
        KeepAlive.set(ctx, registered());
        watch();
        for (App a : apps) a.eval();
    }

    private Class<?> load() throws Exception {
        byte[] dex;
        try (InputStream in = ctx.getAssets().open("bridge.dex")) {
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
            dex = out.toByteArray();
        }
        return new InMemoryDexClassLoader(ByteBuffer.wrap(dex), plugin).loadClass("com.ex2.bridge.Client");
    }

    @SuppressWarnings("unchecked")
    private Function<Object[], Object> newClient(App a) throws Exception {
        return (Function<Object[], Object>) clientCls.getConstructor(Function.class).newInstance(a);
    }

    private void watch() {
        MediaSessionManager msm = ctx.getSystemService(MediaSessionManager.class);
        if (!watching) msm.addOnActiveSessionsChangedListener(this::attach, null, main);
        watching = true;
        attach(msm.getActiveSessions(null));
    }

    private final List<MediaController> silent = new ArrayList<>(); // user apps that have not played yet
    private final MediaController.Callback starts = new MediaController.Callback() {
        @Override public void onPlaybackStateChanged(PlaybackState s) {
            if (s != null && s.getState() == PlaybackState.STATE_PLAYING) try { watch(); } catch (Throwable t) { off(t); }
        }
    };

    private void attach(List<MediaController> list) {
        for (MediaController c : silent) c.unregisterCallback(starts);
        silent.clear();
        try {
            if (list != null) for (MediaController c : list) {
                if (app(c.getPackageName()) != null || !Apps.userApp(ctx, c.getPackageName())) continue;
                PlaybackState s = c.getPlaybackState();
                if (s != null && s.getState() == PlaybackState.STATE_PLAYING) {
                    try { add(c.getPackageName()); } catch (Throwable t) { Log.w(TAG, "bridge " + c.getPackageName() + ": " + t); } // the other apps stay
                } else {
                    c.registerCallback(starts, main);
                    silent.add(c);
                }
            }
        } catch (Throwable t) { off(t); }
        for (App a : apps) a.attach(list);
    }

    /** One bridged app: its client, session, focus and art. apply() is the client's callback (binder thread). */
    private final class App implements Function<Object[], Object> {
        final String pkg;
        final int id; // names its art file
        volatile String label = "";
        final Logic.Focus focus = new Logic.Focus(); // main thread only
        Object token;
        Function<Object[], Object> client; // the MusicClient; apply() builds its MusicPlaybackInfo
        PendingIntent launch;
        volatile MediaController session;
        private volatile Uri art;
        private String artKey;
        private int artSeq;
        private volatile String[] last = new String[3]; // title, artist, album: kept when the session goes away
        private volatile long lastDuration;

        App(String pkg, int id) { this.pkg = pkg; this.id = id; }

        void register() throws Exception {
            Intent i = ctx.getPackageManager().getLaunchIntentForPackage(pkg);
            if (i == null) return; // not installed
            if (clientCls == null) clientCls = load();
            label = Apps.nameOf(ctx, pkg);
            launch = PendingIntent.getActivity(ctx, 0, i, PendingIntent.FLAG_UPDATE_CURRENT);
            if (client == null) client = newClient(this);
            token = EcarxMedia.call(api, "registerMusic", pkg, client);
            Log.i(TAG, "bridge " + pkg + " registered=" + (token != null));
            focus.playing = false; // if it plays right now, take focus
        }

        final Runnable progress = new Runnable() {
            @Override public void run() {
                if (token == null || !focus.focused || status() != 1) return;
                send("updateCurrentProgress", position());
                main.postDelayed(this, 1000);
            }
        };

        private final MediaController.Callback cb = new MediaController.Callback() {
            @Override public void onMetadataChanged(MediaMetadata m) { eval(); }
            @Override public void onPlaybackStateChanged(PlaybackState s) { eval(); }
            @Override public void onSessionDestroyed() { attach(null); }
        };

        /** Follow this app's session only (exact package). */
        void attach(List<MediaController> list) {
            MediaController next = null;
            if (list != null) for (MediaController c : list) if (pkg.equals(c.getPackageName())) { next = c; break; }
            MediaController old = session;
            if (old != null && next != null && old.getSessionToken().equals(next.getSessionToken())) return;
            if (old != null) try { old.unregisterCallback(cb); } catch (Throwable ignored) { }
            session = next;
            if (next != null) next.registerCallback(cb, main);
            eval();
        }

        void eval() {
            if (token == null) return;
            try {
                PlaybackState s = state();
                if (focus.onState(s == null ? 0 : s.getState())) {
                    Log.i(TAG, "bridge " + pkg + " focus requested");
                    if (Boolean.TRUE.equals(EcarxMedia.call(api, "requestPlay", token))) {
                        focus.take(focuses);
                        for (App a : apps) if (a != this) main.removeCallbacks(a.progress);
                        send("updateCurrentSourceType", 6); // ONLINE; the server rejects info of another type
                    } else Log.i(TAG, "bridge " + pkg + " focus refused");
                }
                main.removeCallbacks(progress);
                if (!focus.focused) return;
                publish();
                progress.run();
            } catch (Throwable t) { off(t); }
        }

        private void publish() throws Exception {
            MediaController c = session;
            MediaMetadata m = c == null ? null : c.getMetadata();
            if (m != null) {
                last = new String[] {text(m, MediaMetadata.METADATA_KEY_TITLE), text(m, MediaMetadata.METADATA_KEY_ARTIST), text(m, MediaMetadata.METADATA_KEY_ALBUM)};
                lastDuration = Math.max(0, m.getLong(MediaMetadata.METADATA_KEY_DURATION));
                exportArt(m);
            }
            EcarxMedia.call(api, "updateMusicPlaybackState", token, client.apply(values()));
            send("updateCurrentProgress", position());
        }

        private void send(String method, Object arg) {
            try { EcarxMedia.call(api, method, token, arg); } catch (Throwable t) { Log.w(TAG, "bridge " + pkg + " " + method + ": " + t); }
        }

        /** The bar loads artwork by Uri: put the session's bitmap behind ArtProvider, a new Uri per track. */
        private void exportArt(MediaMetadata m) {
            try {
                Bitmap b = m.getBitmap(MediaMetadata.METADATA_KEY_ART);
                if (b == null) b = m.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART);
                if (b == null) b = m.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON);
                String key = last[0] + '\n' + last[1] + '\n' + last[2] + (b != null);
                if (key.equals(artKey)) return;
                artKey = key;
                art = null;
                if (b == null) return;
                if (Math.max(b.getWidth(), b.getHeight()) > 512) {
                    float f = 512f / Math.max(b.getWidth(), b.getHeight());
                    b = Bitmap.createScaledBitmap(b, Math.max(1, Math.round(b.getWidth() * f)), Math.max(1, Math.round(b.getHeight() * f)), true);
                }
                try (OutputStream out = new FileOutputStream(new File(ctx.getCacheDir(), ArtProvider.file("" + id)))) {
                    b.compress(Bitmap.CompressFormat.JPEG, 90, out);
                }
                art = Uri.parse("content://" + ArtProvider.AUTHORITY + "/" + id + "/" + SystemClock.elapsedRealtime() + "-" + ++artSeq);
            } catch (Throwable t) { Log.w(TAG, "bridge " + pkg + " art: " + t); art = null; }
        }

        private PlaybackState state() {
            MediaController c = session;
            return c == null ? null : c.getPlaybackState();
        }

        private int status() {
            PlaybackState s = state();
            return s != null && s.getState() == PlaybackState.STATE_PLAYING ? 1 : 0;
        }

        private long position() {
            PlaybackState s = state();
            if (s == null) return 0;
            long p = s.getPosition();
            if (s.getState() == PlaybackState.STATE_PLAYING)
                p += (long) ((SystemClock.elapsedRealtime() - s.getLastPositionUpdateTime()) * s.getPlaybackSpeed());
            return Math.max(0, lastDuration > 0 ? Math.min(p, lastDuration) : p);
        }

        /** See com.ex2.bridge.Info. */
        private Object[] values() {
            String[] t = last;
            return new Object[] {t[0], t[1], t[2], label, pkg, status(), lastDuration, art, launch};
        }

        /** From the media center, on a binder thread: {name, arg}. */
        @Override public Object apply(Object[] call) {
            String what = (String) call[0];
            try {
                switch (what) {
                    case "info": return values();
                    case "progress": return position();
                    case "focus":
                        final String to = (String) call[1];
                        main.post(() -> { if (focus.lost(to)) { main.removeCallbacks(progress); Log.i(TAG, "bridge " + pkg + " focus lost to " + to); } });
                        return null;
                    case "seek":
                        // the SDK has one seek slot for all clients of a process (the last registered): seek the focused app
                        final long ms = (Long) call[1];
                        main.post(() -> { for (App a : apps) if (a.focus.focused) a.key("seek", ms); });
                        return null;
                    default: return key(what, 0);
                }
            } catch (Throwable t) { Log.w(TAG, "bridge " + pkg + " " + what + ": " + t); return false; }
        }

        /** Keys go to this app only; false = not possible. */
        boolean key(String what, long ms) {
            MediaController c = session;
            if (c == null) return false;
            Log.i(TAG, "bridge " + pkg + " key " + what);
            MediaController.TransportControls tc = c.getTransportControls();
            PlaybackState s = c.getPlaybackState();
            long actions = s == null ? 0 : s.getActions();
            switch (what) {
                case "play": tc.play(); return true;
                case "pause": tc.pause(); return true;
                case "next": if (!Logic.hasNext(actions)) return false; tc.skipToNext(); return true;
                case "previous": if (Logic.hasPrevious(actions)) tc.skipToPrevious(); else tc.seekTo(0); return true;
                case "seek": tc.seekTo(ms); return true;
                default: return false;
            }
        }
    }

    private static String text(MediaMetadata m, String key) {
        CharSequence c = m.getText(key);
        return c == null ? "" : c.toString();
    }
}
