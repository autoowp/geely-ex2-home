package com.ex2.launcher;

import static com.ex2.launcher.Logic.tr;

import android.bluetooth.BluetoothAdapter;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ResolveInfo;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.MediaMetadata;
import android.net.Uri;
import android.media.browse.MediaBrowser;
import android.media.session.MediaController;
import android.media.session.MediaSession;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.view.KeyEvent;
import android.widget.Toast;
import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Follows the active MediaSession; UI-agnostic. All calls on the main thread. */
final class MediaHub {
    private static final String TAG = "Ex2Home";
    interface Listener { void onChanged(); void onTick(); }

    private static final Object PICK = new Object(); // handler token of pending source-switch steps

    private static final String DUMMY = "ecarx.xsf.mediacenter"; // always active, never has state or metadata

    // process-wide: the activity recreates the hub on every restart. elapsedRealtime, 0 = never
    private static final Map<String, Long> lastPlayed = new HashMap<>();
    private static long exPlayed;

    private final Context ctx;
    private final Listener ui;
    private final Handler h = new Handler(Looper.getMainLooper());
    private MediaSessionManager msm;
    private MediaController cur;
    private MediaMetadata meta; // of cur. Kept: getMetadata() is a binder call that copies the cover every time
    private Bitmap artSrc, artSmall; // meta's cover and the size we show
    private List<MediaController> all;
    private String lastPicked;
    private boolean btMissing; // picked BT with no phone connected: the card says so instead of the old source
    private boolean started, denied;
    private EcarxMedia ex;
    private long aUpd;
    private List<MediaSession.QueueItem> queue; // cached: getQueue() is a binder call
    private CharSequence queueTitle;
    private final List<Watch> watches = new ArrayList<>();
    private boolean exWas;
    private boolean lastApp; // last source heard playing was an app session, persisted across restarts
    private String lastPkg; // ... and which app
    private boolean projected; // cur is the Android Auto / CarPlay session standing in for the media center's adapter
    private String artUri; // file art of the current session: one entry
    private Bitmap artFile;
    private String logged;
    private MediaBrowser browser; // YT Music cold start

    private final MediaSessionManager.OnActiveSessionsChangedListener sessions = this::refresh;
    private final MediaController.Callback cb = new MediaController.Callback() {
        @Override public void onMetadataChanged(MediaMetadata m) { meta = m; aUpd = SystemClock.elapsedRealtime(); schedule(); changed(); }
        @Override public void onPlaybackStateChanged(PlaybackState s) { aUpd = SystemClock.elapsedRealtime(); schedule(); changed(); }
        @Override public void onQueueChanged(List<MediaSession.QueueItem> q) { queue = q; changed(); }
        @Override public void onQueueTitleChanged(CharSequence t) { queueTitle = t; changed(); }
        @Override public void onSessionDestroyed() { reload(); }
    };
    /** Play/stop tracking on every session, so a non-current one can take the card. */
    private final class Watch extends MediaController.Callback {
        final MediaController c;
        boolean was;
        Watch(MediaController c) { this.c = c; was = isPlaying(c); if (was) played(c.getPackageName()); }
        @Override public void onMetadataChanged(MediaMetadata m) { if (Logic.projectionApp(c.getPackageName())) select(); }
        @Override public void onPlaybackStateChanged(PlaybackState s) {
            boolean now = s != null && s.getState() == PlaybackState.STATE_PLAYING;
            if (now == was) return;
            was = now;
            played(c.getPackageName());
            select();
        }
    }

    private static void played(String pkg) { lastPlayed.put(pkg, SystemClock.elapsedRealtime()); }
    private static long playedAt(String pkg) { Long t = lastPlayed.get(pkg); return t == null ? 0 : t; }

    private void exChanged() {
        boolean p = ex != null && ex.playing();
        if (p || exWas) exPlayed = SystemClock.elapsedRealtime();
        exWas = p;
        select(); // the focused client decides whether a projection session stands in
    }

    private void unwatch() {
        for (Watch w : watches) {
            if (w.was) played(w.c.getPackageName()); // played until now
            try { w.c.unregisterCallback(w); } catch (Throwable ignored) { }
        }
        watches.clear();
    }

    private void changed() {
        boolean e = exMode();
        // Android Auto / CarPlay are not remembered: after a restart they show only when really there
        if (playing() && !(e ? Logic.PROJECTION_ADAPTER.equals(ex.pkg()) : cur != null && Logic.projectionApp(cur.getPackageName()))) {
            String p = e || cur == null ? lastPkg : cur.getPackageName();
            if (lastApp == e || (p != null && !p.equals(lastPkg))) {
                lastApp = !e;
                lastPkg = p;
                ctx.getSharedPreferences(SplitHome.PREFS, Context.MODE_PRIVATE).edit()
                        .putBoolean("media_last_app", lastApp).putString("media_last_pkg", p).apply();
            }
        }
        String s = e ? "ecarx pkg=" + ex.pkg() + " type=" + ex.type() : "android pkg=" + (cur == null ? null : cur.getPackageName());
        if (!s.equals(logged)) { logged = s; Log.i(TAG, "card source " + s); }
        ui.onChanged();
    }

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (!started || !playing()) return;
            ui.onTick();
            h.postDelayed(this, 1000);
        }
    };

    private final boolean sim;
    private SimMedia mock; // SIM build: used when no real session is visible

    /** sim = SIM build: no ECARX media, mock BT session as fallback. */
    MediaHub(Context c, boolean sim, Listener l) { ctx = c; this.sim = sim; ui = l; }

    void start() {
        started = true;
        android.content.SharedPreferences sp = ctx.getSharedPreferences(SplitHome.PREFS, Context.MODE_PRIVATE);
        lastApp = sp.getBoolean("media_last_app", false);
        lastPkg = sp.getString("media_last_pkg", null);
        if (lastApp && lastPkg != null && playedAt(lastPkg) == 0) lastPlayed.put(lastPkg, 1L); // paused sessions: prefer it
        try {
            msm = ctx.getSystemService(MediaSessionManager.class);
            msm.addOnActiveSessionsChangedListener(sessions, (ComponentName) null, h);
        } catch (Throwable t) {
            Log.w(TAG, "media listener", t);
            if (t instanceof SecurityException) denied = true;
        }
        if (sim) { try { mock = new SimMedia(ctx); } catch (Throwable t) { Log.w(TAG, "sim media", t); } }
        else try { ex = new EcarxMedia(ctx, this::exChanged); ex.start(); } catch (Throwable t) { Log.w(TAG, "ecarx", t); ex = null; }
        reload();
    }
    private boolean isMock() { return mock != null && cur == mock.controller; }

    void stop() {
        started = false;
        cancelPick();
        try { if (msm != null) msm.removeOnActiveSessionsChangedListener(sessions); } catch (Throwable ignored) { }
        try { if (cur != null) cur.unregisterCallback(cb); } catch (Throwable ignored) { }
        h.removeCallbacksAndMessages(null);
        unwatch();
        if (exWas) exPlayed = SystemClock.elapsedRealtime();
        try { if (ex != null) ex.stop(); } catch (Throwable ignored) { }
        if (mock != null) mock.release();
        cur = null; meta = null; artSrc = artSmall = null; all = null; ex = null; mock = null; artUri = null;
    }

    private void reload() {
        try {
            if (msm != null) { List<MediaController> l = msm.getActiveSessions(null); denied = false; refresh(l); return; }
        } catch (SecurityException e) {
            denied = true;
        } catch (Throwable t) {
            Log.w(TAG, "getActiveSessions", t);
        }
        refresh(null);
    }

    private void refresh(List<MediaController> list) {
        if (!started) return;
        unwatch();
        all = new ArrayList<>();
        aUpd = SystemClock.elapsedRealtime();
        if (list != null) for (MediaController c : list) {
            try {
                if (DUMMY.equals(c.getPackageName()) || ctx.getPackageName().equals(c.getPackageName())) continue; // own = SIM mock
                all.add(c);
                Watch w = new Watch(c);
                c.registerCallback(w, h);
                watches.add(w);
            } catch (Throwable t) { Log.w(TAG, "watch", t); }
        }
        select();
    }

    private void select() {
        if (!started) return;
        MediaController pick = null;
        projected = false;
        try {
            if (all != null) {
                int n = all.size();
                boolean[] on = new boolean[n];
                long[] at = new long[n];
                String[] pkg = new String[n], title = new String[n];
                for (int i = 0; i < n; i++) {
                    MediaController c = all.get(i);
                    pkg[i] = c.getPackageName();
                    on[i] = isPlaying(c);
                    at[i] = playedAt(pkg[i]);
                    if (!Logic.projectionApp(pkg[i])) continue;
                    if (at[i] == 0) at[i] = -1; // never heard in this process: not a fallback
                    title[i] = text(c.getMetadata(), MediaMetadata.METADATA_KEY_TITLE);
                }
                int i = ex == null ? -1 : Logic.projectionSession(ex.pkg(), ex.title(), pkg, title, on);
                projected = i >= 0;
                if (i < 0) i = Logic.pickSession(on, at);
                if (i >= 0) pick = all.get(i);
            }
            if (pick == null && mock != null) pick = mock.controller;
            if (pick == null ? cur != null : (cur == null || !cur.getSessionToken().equals(pick.getSessionToken()))) {
                try { if (cur != null) cur.unregisterCallback(cb); } catch (Throwable ignored) { }
                cur = pick;
                if (cur != null) cur.registerCallback(cb, h);
                meta = cur == null ? null : cur.getMetadata();
                loadQueue();
            }
        } catch (Throwable t) {
            Log.w(TAG, "refresh", t);
            try { if (cur != null) cur.unregisterCallback(cb); } catch (Throwable ignored) { }
            cur = null;
            meta = null;
            projected = false;
            loadQueue();
        }
        schedule();
        changed();
    }

    private void loadQueue() {
        queue = null;
        queueTitle = null;
        try {
            if (cur != null) { queue = cur.getQueue(); queueTitle = cur.getQueueTitle(); }
        } catch (Throwable t) { Log.w(TAG, "queue", t); }
    }

    private void schedule() {
        h.removeCallbacks(tick);
        if (started && playing()) h.postDelayed(tick, 1000);
    }

    // ---- state ----
    /** ECARX (FM/USB/BT/...) wins when playing; with nothing playing, whichever played last (see Logic.useEcarx). */
    private boolean exMode() {
        if (projected || ex == null || !ex.valid()) return false;
        return Logic.useEcarx(ex.playing(), aPlaying(), exPlayed, cur == null ? 0 : playedAt(cur.getPackageName()),
                Logic.exFallback(lastApp, cur != null, ex.radio(), ex.updated() >= aUpd));
    }
    boolean radio() { return !btMissing() && exMode() && ex.radio(); }
    String pkg() { return exMode() ? ex.pkg() : cur == null ? null : cur.getPackageName(); }
    String source() {
        if (btMissing()) return "bt";
        if (exMode()) {
            LauncherActivity a = ctx instanceof LauncherActivity ? (LauncherActivity) ctx : null;
            return Logic.carSource(ex.source(), ex.pkg(), a != null && a.connected(0), a != null && a.connected(1));
        }
        if (isMock()) return "bt";
        if (cur == null) return lastPicked != null ? lastPicked : "ytm";
        return Logic.sourceForPackage(cur.getPackageName(), lastPicked);
    }
    boolean denied() { return denied; }
    private boolean aPlaying() { return isPlaying(cur); }
    private static boolean isPlaying(MediaController c) {
        try { PlaybackState s = c == null ? null : c.getPlaybackState(); return s != null && s.getState() == PlaybackState.STATE_PLAYING; }
        catch (Throwable t) { return false; }
    }
    boolean playing() { return exMode() ? ex.playing() : aPlaying(); }
    private String text(String key) { return text(meta, key); }
    private static String text(MediaMetadata m, String key) {
        try { CharSequence c = m == null ? null : m.getText(key); return c == null || c.length() == 0 ? null : c.toString(); }
        catch (Throwable t) { return null; }
    }
    /** Radio: frequency number only (unit via freqUnit()). */
    String title() {
        if (btMissing()) return tr("ไม่ได้เชื่อมต่อ", "Not connected");
        if (exMode()) return ex.radio() ? Logic.fmtFreq(ex.freq(), ex.source()) : ex.title() != null ? ex.title() : "--";
        String t = text(MediaMetadata.METADATA_KEY_TITLE);
        return t != null ? t : "--";
    }
    String freqUnit() { return exMode() ? Logic.freqUnit(ex.source()) : ""; }
    String subtitle() {
        if (btMissing()) return tr("เชื่อมต่อโทรศัพท์กับรถผ่าน Bluetooth", "Connect your phone to the car with Bluetooth");
        if (exMode()) {
            if (ex.radio()) return ex.radioName() != null ? ex.radioName() : ex.title() != null ? ex.title() : Logic.label(ex.source());
            String a = ex.artist(), b = ex.album();
            if (a != null && b != null) return a + " · " + b;
            return a != null ? a : b != null ? b : "--";
        }
        if (denied && cur == null) return tr("ไม่มีสิทธิ์อ่านสื่อ", "No permission to read media");
        String a = text(MediaMetadata.METADATA_KEY_ARTIST), b = text(MediaMetadata.METADATA_KEY_ALBUM);
        if (a != null && b != null) return a + " · " + b;
        return a != null ? a : b != null ? b : "--";
    }
    Bitmap art() {
        if (exMode()) return null;
        try {
            MediaMetadata m = meta;
            if (m == null) return null;
            Bitmap b = m.getBitmap(MediaMetadata.METADATA_KEY_ART);
            if (b == null) b = m.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART);
            if (b == null) b = m.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON);
            if (b == null) {
                String u = text(MediaMetadata.METADATA_KEY_ART_URI);
                if (u == null) u = text(MediaMetadata.METADATA_KEY_ALBUM_ART_URI);
                return fileArt(u);
            }
            if (b == artSrc) return artSmall;
            Bitmap small = b;
            if (b.getWidth() > 512 || b.getHeight() > 512) {
                float f = 288f / Math.max(b.getWidth(), b.getHeight());
                small = Bitmap.createScaledBitmap(b, Math.max(1, Math.round(b.getWidth() * f)), Math.max(1, Math.round(b.getHeight() * f)), true);
            }
            artSrc = b; // last: a failed copy must not leave the old cover
            return artSmall = small;
        } catch (Throwable t) { return null; }
    }
    /** Art given as a file Uri (Android Auto): null until decoded off the main thread. */
    private Bitmap fileArt(String uri) {
        if (uri == null || !uri.startsWith("file://")) return null;
        if (!uri.equals(artUri)) {
            artUri = uri;
            artFile = null;
            loadArt(uri, true);
        }
        return artFile;
    }

    private void loadArt(String uri, boolean retry) {
        new Thread(() -> {
            Bitmap b = null;
            try { // plain substring: the title in the name is not Uri-encoded
                File f = new File(uri.substring(7)).getCanonicalFile();
                if (f.getPath().startsWith(Logic.ART_DIR) && f.isFile()) {
                    BitmapFactory.Options o = new BitmapFactory.Options();
                    o.inJustDecodeBounds = true;
                    BitmapFactory.decodeFile(f.getPath(), o);
                    o.inSampleSize = 1;
                    while (Math.max(o.outWidth, o.outHeight) / o.inSampleSize > 512) o.inSampleSize *= 2;
                    o.inJustDecodeBounds = false;
                    b = BitmapFactory.decodeFile(f.getPath(), o);
                }
            } catch (Throwable ignored) { } // placeholder stays
            final Bitmap out = b;
            h.post(() -> {
                if (!started || !uri.equals(artUri)) return;
                artFile = out;
                if (out != null) changed();
                else if (retry) h.postDelayed(() -> { if (uri.equals(artUri)) loadArt(uri, false); }, 1500); // written after the metadata
            });
        }, "Ex2-art").start();
    }
    long duration() {
        if (exMode()) return Logic.PROJECTION_ADAPTER.equals(ex.pkg()) ? 0 : ex.duration(); // adapter: seconds, no progress
        try { MediaMetadata m = meta; return m == null ? 0 : m.getLong(MediaMetadata.METADATA_KEY_DURATION); }
        catch (Throwable t) { return 0; }
    }
    long position() {
        try {
            if (exMode()) return ex.positionMs();
            PlaybackState s = cur == null ? null : cur.getPlaybackState();
            if (s == null) return 0;
            long p = s.getPosition();
            if (s.getState() == PlaybackState.STATE_PLAYING)
                p += (long) ((SystemClock.elapsedRealtime() - s.getLastPositionUpdateTime()) * s.getPlaybackSpeed());
            long d = duration();
            return Math.max(0, d > 0 ? Math.min(p, d) : p);
        } catch (Throwable t) { return 0; }
    }

    // ---- queue ---- (MediaSession only; empty/null in ECARX mode)
    List<MediaSession.QueueItem> queue() {
        return exMode() || queue == null ? Collections.<MediaSession.QueueItem>emptyList() : queue;
    }
    CharSequence queueTitle() { return exMode() ? null : queueTitle; }
    long activeQueueId() {
        try { PlaybackState s = cur == null ? null : cur.getPlaybackState(); return s == null ? -1 : s.getActiveQueueItemId(); }
        catch (Throwable t) { return -1; }
    }
    void skipTo(long id) {
        cancelPick();
        try { if (!exMode() && cur != null) cur.getTransportControls().skipToQueueItem(id); } catch (Throwable t) { Log.w(TAG, "skipTo", t); }
    }

    // ---- actions ---- (ECARX transport: PLAY 1, PAUSE 0, NEXT 10, PREVIOUS 9)
    void playPause() {
        cancelPick();
        try {
            if (exMode()) { ex.transport(ex.playing() ? 0 : 1); return; }
            if (cur != null) { if (aPlaying()) cur.getTransportControls().pause(); else cur.getTransportControls().play(); }
        } catch (Throwable t) { Log.w(TAG, "playPause", t); }
    }
    void next() {
        cancelPick();
        try { if (exMode()) ex.transport(10); else if (cur != null) cur.getTransportControls().skipToNext(); } catch (Throwable t) { Log.w(TAG, "next", t); }
    }
    void prev() {
        cancelPick();
        try { if (exMode()) ex.transport(9); else if (cur != null) cur.getTransportControls().skipToPrevious(); } catch (Throwable t) { Log.w(TAG, "prev", t); }
    }

    static String appFor(String key) {
        switch (key) {
            case "fm":
            case "am":
            case "dab": return "com.flyme.auto.localmusic.radio";
            case "bt": return "com.flyme.auto.localmusic.bluetooth";
            case "usb": return "com.flyme.auto.localmusic.usb";
            case "yt": return Logic.video;
            default: return Logic.music;
        }
    }

    /** Picker choice: switch playback in place, never open a screen. */
    void pick(String key) {
        cancelPick();
        if (ex != null) ex.cancelPending();
        btMissing = false;
        if (!sim && "bt".equals(key) && !btConnected()) { // no phone: no pause or switch; the card says so and the car device list opens
            Log.i(TAG, "pick bt: no phone connected");
            btMissing = true;
            changed();
            openBtSettings(); // the car's device list, to pick a phone
            return;
        }
        if (("ytm".equals(key) || "yt".equals(key)) && appFor(key) == null) { ask(key); return; }
        lastPicked = key;
        if (sim) { Log.i(TAG, "sim pick " + key + " (mock stays BT)"); changed(); return; }
        int type = Logic.ecarxType(key);
        Log.i(TAG, "pick " + key + " type=" + type);
        if (type < 0) {
            try { if (ex != null && ex.playing() && !Logic.PROJECTION_ADAPTER.equals(ex.pkg())) ex.transport(0); } catch (Throwable t) { Log.w(TAG, "ecarx pause", t); }
            if ("yt".equals(key)) pickYoutube();
            else { played(Logic.music); pickYtm(); }
        } else {
            pauseApps();
            exPlayed = SystemClock.elapsedRealtime();
            pickEcarx(key, appFor(key), type);
        }
        select();
    }

    /** Same test as Flyme SystemUI: adapter on and a connected profile. Unknown (no permission) = assume connected. */
    boolean btMissing() {
        if (btMissing && btConnected()) btMissing = false; // phone connected since
        return btMissing;
    }

    private boolean btConnected() {
        try {
            BluetoothAdapter a = BluetoothAdapter.getDefaultAdapter();
            // getConnectionState() is hidden in android.jar (the system uid may call it): reflection
            return a != null && a.isEnabled()
                    && (Integer) BluetoothAdapter.class.getMethod("getConnectionState").invoke(a) == BluetoothAdapter.STATE_CONNECTED;
        } catch (Throwable t) { Log.w(TAG, "bt state", t); return true; }
    }

    private void say(String msg) {
        if (ctx instanceof LauncherActivity) ((LauncherActivity) ctx).say(msg);
        else try { Toast.makeText(ctx, msg, Toast.LENGTH_SHORT).show(); } catch (Throwable ignored) { }
    }

    /** Car Bluetooth device page: ECARX VR deep link, else the stock settings action, else the car settings app. */
    private void openBtSettings() {
        Intent vr = new Intent("ecarx.intent.action.ECARX_VR_APP_OPEN", Uri.parse("ecarx://vr.com/蓝牙设置")).addCategory(Intent.CATEGORY_DEFAULT);
        if (LauncherActivity.start(ctx, vr, "Bluetooth")) return;
        if (LauncherActivity.start(ctx, new Intent("android.settings.BLUETOOTH_SETTINGS"), "Bluetooth")) return;
        LauncherActivity.openPkg(ctx, "com.flyme.auto.settings", tr("การตั้งค่ารถ", "Car settings"));
    }

    /** The official way (what Flyme SystemUI does): open the source's own app. start() undocks and re-docks our split. */
    private boolean openSource(String key) {
        Intent i;
        switch (key) {
            case "fm": i = new Intent("com.geely.radio").addCategory(Intent.CATEGORY_DEFAULT).addFlags(270532608); break;
            case "bt": i = new Intent("com.flyme.auto.localmusic.bluetooth").addCategory(Intent.CATEGORY_DEFAULT).addFlags(270532608); break;
            case "usb": i = new Intent(Intent.ACTION_MAIN).setComponent(new ComponentName("com.flyme.auto.localmusic.usb", "com.flyme.auto.localmusic.ui.main.MainActivity")); break;
            default: return false;
        }
        boolean ok = LauncherActivity.start(ctx, i, key);
        Log.i(TAG, "pick: open source app " + key + " ok=" + ok);
        return ok;
    }

    /** Pause every playing non-ECARX session (YouTube, YT Music, ...) so the picked ECARX source gets the audio. */
    private void pauseApps() {
        if (all == null) return;
        for (MediaController c : all) {
            try {
                String k = Logic.sourceForPackage(c.getPackageName(), null);
                if (isPlaying(c) && ("ytm".equals(k) || "yt".equals(k) || Logic.ownInfo(c.getPackageName()))) // music and video apps only: never calls, nav voice or CarPlay
                    c.getTransportControls().pause();
            } catch (Throwable t) { Log.w(TAG, "pause app", t); }
        }
    }

    private void later(long ms, Runnable r) { h.postDelayed(r, PICK, ms); }
    private void cancelPick() { h.removeCallbacksAndMessages(PICK); closeBrowser(); }
    private void closeBrowser() {
        try { if (browser != null) browser.disconnect(); } catch (Throwable t) { Log.w(TAG, "browser close", t); }
        browser = null;
    }
    private MediaController session(String pkg) {
        if (all != null) for (MediaController c : all) if (c.getPackageName().equals(pkg)) return c;
        return null;
    }
    private void failed() {
        Log.w(TAG, "pick failed " + lastPicked);
        try { Toast.makeText(ctx, tr("เปิดในพื้นหลังไม่ได้ กดเปิดแอป", "Could not start in the background. Tap Open app."), Toast.LENGTH_SHORT).show(); } catch (Throwable ignored) { }
    }

    private void pickEcarx(String key, String pkg, int type) {
        if (ex != null) ex.select(pkg, type); // queued inside EcarxMedia if the API is not ready yet
        later(1200, () -> {
            if (ex == null || !Logic.needsPlay(ex.sourceType(), type, ex.playing())) return;
            Log.i(TAG, "pick: send PLAY");
            ex.transport(1);
        });
        later(1500, () -> { // setMediaSource did not take: open the source app, then PLAY
            if (switched(type) || "bt".equals(key) || !openSource(key)) return; // BT: never leave the panel
            later(1200, () -> { if (ex != null) ex.transport(1); });
        });
        later(4000, () -> {
            if (switched(type)) return;
            Log.i(TAG, "pick: not playing after 3s, type=" + type);
            if ("bt".equals(lastPicked)) {
                try {
                    MediaController bt = session("com.android.bluetooth");
                    Log.i(TAG, "pick: bt session play " + (bt != null));
                    if (bt != null) bt.getTransportControls().play();
                } catch (Throwable t) { Log.w(TAG, "bt play", t); }
                later(2000, () -> { if (!switched(type)) failed(); });
            } else failed();
        });
    }
    private boolean switched(int type) {
        boolean ok = ex != null && Logic.switched(ex.sourceType(), type, ex.playing());
        Log.i(TAG, "pick verify type=" + type + " ok=" + ok);
        return ok;
    }

    /** Resume its session if there is one, else open the app fullscreen. Audio focus pauses the other one. */
    private void pickYoutube() {
        String p = Logic.video;
        played(p);
        MediaController c = session(p);
        Log.i(TAG, "yt: " + (c != null ? "session play" : "open app"));
        if (c == null) LauncherActivity.openPkg(ctx, p);
        else try { c.getTransportControls().play(); } catch (Throwable t) { Log.w(TAG, "yt play", t); }
    }

    private void pickYtm() {
        MediaController yt = session(Logic.music);
        if (yt != null) {
            Log.i(TAG, "ytm: session play");
            try { yt.getTransportControls().play(); } catch (Throwable t) { Log.w(TAG, "ytm play", t); }
            return;
        }
        if (!browseYtm()) ytmButton();
        later(3000, this::verifyYtm);
    }

    /** Bind YT Music's MediaBrowserService and play through its session token; false = no service / cannot connect. */
    private boolean browseYtm() {
        try {
            List<ResolveInfo> l = ctx.getPackageManager()
                    .queryIntentServices(new Intent("android.media.browse.MediaBrowserService").setPackage(Logic.music), 0);
            if (l == null || l.isEmpty()) { Log.i(TAG, "ytm: no browser service"); return false; }
            ComponentName cn = new ComponentName(l.get(0).serviceInfo.packageName, l.get(0).serviceInfo.name);
            browser = new MediaBrowser(ctx, cn, new MediaBrowser.ConnectionCallback() {
                @Override public void onConnected() {
                    if (browser == null) return;
                    try {
                        Log.i(TAG, "ytm: browser play");
                        new MediaController(ctx, browser.getSessionToken()).getTransportControls().play();
                    } catch (Throwable t) { Log.w(TAG, "ytm browser play", t); ytmButton(); }
                }
                @Override public void onConnectionFailed() {
                    if (browser == null) return;
                    Log.i(TAG, "ytm: browser connection failed");
                    closeBrowser();
                    ytmButton();
                }
            }, null);
            browser.connect();
            return true;
        } catch (Throwable t) { Log.w(TAG, "ytm browser", t); closeBrowser(); return false; }
    }

    private void verifyYtm() {
        boolean ok = isPlaying(session(Logic.music));
        Log.i(TAG, "ytm verify ok=" + ok);
        if (!ok && browser != null && !browser.isConnected()) { // connect hung: fall back once
            closeBrowser();
            ytmButton();
            later(3000, this::verifyYtm);
            return;
        }
        closeBrowser();
        if (!ok) failed();
    }

    private void ytmButton() {
        Log.i(TAG, "ytm: send MEDIA_PLAY button");
        try {
            for (int action : new int[] {KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP})
                ctx.sendOrderedBroadcast(new Intent(Intent.ACTION_MEDIA_BUTTON).setPackage(Logic.music)
                        .putExtra(Intent.EXTRA_KEY_EVENT, new KeyEvent(action, KeyEvent.KEYCODE_MEDIA_PLAY)), null);
        } catch (Throwable t) { Log.w(TAG, "ytm button", t); }
    }

    /** No music / video app found: let the user choose one, then play it. */
    private void ask(String key) {
        if (ctx instanceof LauncherActivity) ((LauncherActivity) ctx).openPicker("yt".equals(key) ? Apps.VIDEO : Apps.MUSIC, () -> pick(key));
    }

    /** "Open app" / rail music button. */
    void openCurrent() {
        String k = source();
        if ("aa".equals(k) || "cp".equals(k) || Logic.PROJECTION_ADAPTER.equals(pkg())) { // never open the adapter itself
            if (ctx instanceof LauncherActivity) {
                LauncherActivity a = (LauncherActivity) ctx;
                a.openCp("cp".equals(k) || (!"aa".equals(k) && a.connected(0)) ? 0 : 1);
            }
            return;
        }
        String p = ("other".equals(k) || "car".equals(k)) && pkg() != null ? pkg() : appFor(k);
        if (p == null) { ask(k); return; }
        LauncherActivity.openPkg(ctx, p);
    }
}
