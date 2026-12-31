package com.ex2.launcher;

import static com.ex2.launcher.Logic.tr;

import android.animation.Animator;
import android.animation.ObjectAnimator;
import android.animation.PropertyValuesHolder;
import android.animation.StateListAnimator;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.ServiceConnection;
import android.content.SharedPreferences;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.Outline;
import android.graphics.Typeface;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.StateListDrawable;
import android.net.Uri;
import android.media.session.MediaSession;
import android.os.Bundle;
import android.os.IBinder;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.style.AbsoluteSizeSpan;
import android.text.style.ForegroundColorSpan;
import android.text.style.TypefaceSpan;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.widget.AbsListView;
import android.widget.BaseAdapter;
import android.widget.FrameLayout;
import android.widget.GridView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** EX2 Home: plain native-View launcher page (no embedding, no HOME category). Panel mirrors mockup/home-v7.html. */
public class LauncherActivity extends Activity {
    private static final String TAG = "Ex2Home";
    private static final String CAR_SETTINGS = "com.flyme.auto.settings";
    private static final String[] SRC_KEYS = {"fm", "bt", "usb", "ytm", "yt"};
    private static final String[] GEARS = {"P", "R", "N", "D"};
    // placeholder names (v7 MODES / REGENS): verify on the car
    private static final String[] MODES = {"Eco", "Comfort", "Sport"};
    private static final String[] THEME_KEYS = {"auto", "day", "night"}, RAIL_KEYS = {"right", "left"}, LANG_KEYS = {"auto", "th", "en"};

    private float dens;
    private Typeface numBold, numMed, medium;
    private Pal pal = Pal.DARK;
    private boolean sim; // SIM build (meta-data ex2.sim): no split, no ECARX / CarPlay / android.car, simulated data
    private VehicleProps veh;
    private MediaHub hub;
    private SharedPreferences prefs;
    private SplitHome split; // null in the SIM build
    private FrameLayout content;
    private LinearLayout root;
    private TextView banner;
    private View mapBox, sideView;
    private boolean leaving, full = true;

    // vehicle
    private float soc = -1;
    private int range = -1;
    private Logic.Live live = new Logic.Live();
    private int simMode = 1, simRegen = 1; // SIM: local toggle state only
    private TextView socNum, rangeTv, powNum, powUnit, powLbl, powState, fullIn, powMax, spdTv;
    private View railMaps, railMusic;
    private LinearLayout powBar;
    private View chgCol, sigCol, wifiBtn, cellBtn;
    private SignalView cellBars, wifiFan;
    private TextView cellNet, cellTv, wifiTv;
    private Signals signals;
    private LinearLayout socBar;
    private Drawable bolt;
    private View gearChip;
    private final TextView[] gearTv = new TextView[4];
    private int shownGear = -2;
    private Seg segMode, segRegen;
    // media
    private ImageView pickIcon, artImg, artIcon, btnPlay;
    private TextView pickLabel, subTv, timeL, timeR;
    private TitleView titleTv;
    private FrameLayout art;
    private View trackBox, qBtn;
    private LinearLayout progress, progBar, srcSheet;
    private static final class Opt { LinearLayout row; ImageView ic; TextView t; }
    private final Map<String, Opt> opts = new HashMap<>();
    private String lastTitle;
    private int lastDir = 1;
    // queue
    private LinearLayout queueSheet;
    private TextView queueHead;
    private ListView queueList;
    private BaseAdapter queueAdapter;
    private List<MediaSession.QueueItem> qItems = Collections.emptyList();
    private long qActive = -1;

    // ---------- helpers ----------
    private int dp(float v) { return Math.round(v * dens); }
    private LinearLayout.LayoutParams lp(int w, int h) { return new LinearLayout.LayoutParams(sz(w), sz(h)); }
    private LinearLayout.LayoutParams lpw(int w, int h, float wt) { return new LinearLayout.LayoutParams(sz(w), sz(h), wt); }
    private int sz(int v) { return v < 0 ? v : dp(v); }
    private LinearLayout.LayoutParams m(LinearLayout.LayoutParams p, int l, int t, int r, int b) {
        p.setMargins(dp(l), dp(t), dp(r), dp(b));
        return p;
    }
    /** False when Settings > animator duration scale is 0. */
    private static boolean anim() { return ValueAnimator.areAnimatorsEnabled(); }

    private GradientDrawable shape(int color, float radiusDp, boolean oval) {
        GradientDrawable g = new GradientDrawable();
        g.setShape(oval ? GradientDrawable.OVAL : GradientDrawable.RECTANGLE);
        g.setColor(color);
        if (!oval) g.setCornerRadius(dp(radiusDp));
        return g;
    }
    /** Background with pressed ripple (mask keeps the corners; only its alpha matters). */
    private Drawable btnBg(Drawable content, float radiusDp, boolean oval) {
        return new RippleDrawable(ColorStateList.valueOf(pal.ripple), content, shape(Pal.ON_BRAND, radiusDp, oval));
    }
    private Drawable btnBg(int color, float radiusDp) { return btnBg(shape(color, radiusDp, false), radiusDp, false); }

    private ImageView icon(int res, int sizeDp, int tint) {
        ImageView v = new ImageView(this);
        v.setImageResource(res);
        v.setColorFilter(tint);
        v.setLayoutParams(lp(sizeDp, sizeDp));
        return v;
    }
    private TextView text(String s, float size, int color, Typeface tf) {
        return style(new TextView(this), s, size, color, tf);
    }
    private <T extends TextView> T style(T t, String s, float size, int color, Typeface tf) {
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_DIP, size);
        t.setTextColor(color);
        t.setTypeface(tf);
        t.setSingleLine(true);
        return t;
    }
    private SpannableStringBuilder rich(String pre, String num, String post) {
        SpannableStringBuilder b = new SpannableStringBuilder(pre);
        int s = b.length();
        b.append(num);
        b.setSpan(new TypefaceSpan(numMed), s, b.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        b.setSpan(new ForegroundColorSpan(pal.text), s, b.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        b.append(post);
        return b;
    }
    /** Two-weight bar: [fill | rest]. */
    private LinearLayout bar(int heightDp, int fillColor) {
        LinearLayout b = new LinearLayout(this);
        b.setBackground(shape(pal.fill, heightDp / 2f, false));
        View f = new View(this);
        f.setBackground(shape(fillColor, heightDp / 2f, false));
        b.addView(f, new LinearLayout.LayoutParams(0, -1, 0));
        b.addView(new View(this), new LinearLayout.LayoutParams(0, -1, 100));
        return b;
    }
    private static void setBar(LinearLayout b, float pct) {
        pct = Math.max(0, Math.min(100, pct));
        if (((LinearLayout.LayoutParams) b.getChildAt(0).getLayoutParams()).weight == pct) return;
        ((LinearLayout.LayoutParams) b.getChildAt(0).getLayoutParams()).weight = pct;
        ((LinearLayout.LayoutParams) b.getChildAt(1).getLayoutParams()).weight = 100 - pct;
        b.requestLayout();
    }
    private View divider() {
        View v = new View(this);
        v.setBackgroundColor(pal.divider);
        return v;
    }
    /** v7 ".open": group-filled 52 tall button. */
    private LinearLayout pill(String label, Runnable r) {
        LinearLayout b = new LinearLayout(this);
        b.setGravity(Gravity.CENTER);
        b.setPadding(dp(18), 0, dp(18), 0);
        b.setBackground(btnBg(pal.group, 12));
        b.addView(text(label, 20, pal.text, Typeface.DEFAULT));
        b.setOnClickListener(x -> r.run());
        press(b);
        return b;
    }

    // ---------- motion (transform / alpha only; off when animator scale is 0) ----------
    private static Animator scaleTo(float f) {
        return ObjectAnimator.ofPropertyValuesHolder((Object) null, PropertyValuesHolder.ofFloat(View.SCALE_X, f),
                PropertyValuesHolder.ofFloat(View.SCALE_Y, f)).setDuration(120);
    }
    /** Press scale .96. */
    private void press(View v) {
        if (!anim()) return;
        StateListAnimator s = new StateListAnimator();
        s.addState(new int[] {android.R.attr.state_pressed}, scaleTo(.96f));
        s.addState(new int[0], scaleTo(1f));
        v.setStateListAnimator(s);
    }
    /** Sheets / banner: slide up + fade in 200 ms, out 140 ms. */
    private void pop(View v, boolean on) {
        v.animate().cancel();
        if (!anim()) {
            v.setAlpha(1f);
            v.setTranslationY(0);
            v.setVisibility(on ? View.VISIBLE : View.GONE);
            return;
        }
        if (on) {
            if (v.getVisibility() != View.VISIBLE) { v.setAlpha(0f); v.setTranslationY(dp(24)); }
            v.setVisibility(View.VISIBLE);
            v.animate().alpha(1f).translationY(0).setDuration(200);
        } else if (v.getVisibility() == View.VISIBLE) {
            v.animate().alpha(0f).translationY(dp(24)).setDuration(140).withEndAction(() -> {
                v.setVisibility(View.GONE);
                v.setAlpha(1f);
                v.setTranslationY(0);
            });
        }
    }
    /** Value change: short fade + slide (up = from below). */
    // values just change in place: no fade/slide (user's choice)
    private void roll(TextView t, CharSequence s, boolean up) {
        if (!TextUtils.equals(t.getText(), s)) t.setText(s);
    }
    private void rollNum(TextView t, String s) { roll(t, s, true); }
    private void slideIn(View v, int dir) {
        if (!anim()) return;
        v.animate().cancel();
        v.setAlpha(0f);
        v.setTranslationX(dp(32) * dir);
        v.animate().alpha(1f).translationX(0).setDuration(200);
    }

    /** FlymeButtonToggleGroup: group track, one brand pill slides under the selected segment (-1 = none). */
    private interface Tap { void on(Seg s, int i); }
    private final class Seg extends FrameLayout {
        private final View ind;
        private final TextView[] b;
        private int sel = -1;
        private boolean moving;

        Seg(String[] items, Tap tap) {
            super(LauncherActivity.this);
            setBackground(shape(pal.group, 12, false));
            setPadding(dp(4), dp(4), dp(4), dp(4));
            ind = new View(LauncherActivity.this);
            ind.setBackground(shape(Pal.BRAND, 8, false));
            ind.setVisibility(INVISIBLE);
            addView(ind, new FrameLayout.LayoutParams(0, -1));
            LinearLayout row = new LinearLayout(LauncherActivity.this);
            b = new TextView[items.length];
            for (int i = 0; i < items.length; i++) {
                final int k = i;
                TextView t = text(items[i], 20, pal.text2, Typeface.DEFAULT);
                t.setGravity(Gravity.CENTER);
                t.setBackground(btnBg(shape(0, 8, false), 8, false));
                t.setOnClickListener(v -> tap.on(this, k));
                press(t);
                b[i] = t;
                row.addView(t, m(lpw(0, -1, 1), i == 0 ? 0 : 4, 0, 0, 0));
            }
            addView(row, new FrameLayout.LayoutParams(-1, -1));
        }
        void onLong(Runnable r) {
            for (TextView t : b) t.setOnLongClickListener(v -> { r.run(); return true; });
        }
        private int cellW() { return ((FrameLayout.LayoutParams) ind.getLayoutParams()).width; }
        @Override protected void onMeasure(int w, int h) {
            int n = b.length, inner = MeasureSpec.getSize(w) - getPaddingLeft() - getPaddingRight();
            ((FrameLayout.LayoutParams) ind.getLayoutParams()).width = Math.max(0, (inner - dp(4) * (n - 1)) / n);
            super.onMeasure(w, h);
        }
        @Override protected void onLayout(boolean c, int l, int t, int r, int bt) {
            super.onLayout(c, l, t, r, bt);
            if (sel >= 0 && !moving) ind.setTranslationX(sel * (cellW() + dp(4)));
        }
        void select(int i, boolean animate) {
            if (i == sel) return;
            boolean had = sel >= 0;
            sel = i;
            for (int k = 0; k < b.length; k++) {
                b[k].setTextColor(k == i ? Pal.ON_BRAND : pal.text2);
                b[k].setTypeface(k == i ? medium : Typeface.DEFAULT);
            }
            ind.setVisibility(i >= 0 ? VISIBLE : INVISIBLE);
            ind.animate().cancel();
            moving = false;
            if (i < 0 || cellW() <= 0) return; // onLayout places it
            float x = i * (cellW() + dp(4));
            if (!animate || !had || !anim()) { ind.setTranslationX(x); return; }
            moving = true;
            ind.animate().translationX(x).setDuration(200).withEndAction(() -> moving = false);
        }
    }

    // ---------- launching ----------
    /** false = nothing to start (not installed / not resolvable). */
    static boolean start(Context c, Intent i, String name) {
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        if (c instanceof LauncherActivity) {
            final LauncherActivity a = (LauncherActivity) c;
            try { if (a.getPackageManager().resolveActivity(i, 0) == null) return false; } catch (Throwable t) { return false; }
            a.leave(() -> { if (!startNow(a, i)) notFound(a, name); });
            return true;
        }
        return startNow(c, i);
    }
    /** Undock first so the other app opens fullscreen, then launch after the split is gone. */
    private void leave(Runnable r) {
        if (split == null) { r.run(); return; }
        leaving = true;
        root.removeCallbacks(dockRun);
        root.removeCallbacks(redock);
        split.abort();
        root.postDelayed(r, 250);
        root.postDelayed(redock, 250 + 2500);
    }
    private static boolean startNow(Context c, Intent i) {
        try {
            c.startActivity(i);
            return true;
        } catch (Throwable t) {
            Log.w(TAG, "start failed " + i, t);
            return false;
        }
    }
    /** Flyme-style "app not found" with the app name (label if known, else package / component). */
    static void notFound(Context c, String name) {
        String msg = tr("ไม่พบแอปพลิเคชัน ", "App not found: ") + name;
        Log.w(TAG, msg);
        if (c instanceof LauncherActivity) ((LauncherActivity) c).say(msg);
        else try { Toast.makeText(c, msg, Toast.LENGTH_SHORT).show(); } catch (Throwable ignored) { }
    }
    /** The name under its icon. The system gives it in the car's language: ask the app itself when we show the other one. */
    private static String label(Context c, ResolveInfo ri) {
        ActivityInfo a = ri.activityInfo;
        int id = a.labelRes != 0 ? a.labelRes : a.applicationInfo.labelRes;
        java.util.Locale want = new java.util.Locale(Logic.en ? "en" : "th");
        if (id != 0 && !want.getLanguage().equals(c.getResources().getConfiguration().getLocales().get(0).getLanguage())) try {
            Configuration cfg = new Configuration();
            cfg.setLocale(want);
            return c.createPackageContext(a.packageName, 0).createConfigurationContext(cfg).getString(id);
        } catch (Throwable t) { Log.w(TAG, "label " + a.packageName, t); }
        return String.valueOf(ri.loadLabel(c.getPackageManager()));
    }
    static String appName(Context c, String pkg) {
        try {
            PackageManager pm = c.getPackageManager();
            Intent i = pm.getLaunchIntentForPackage(pkg);
            ResolveInfo ri = i == null ? null : pm.resolveActivity(i, 0);
            return String.valueOf(ri != null ? label(c, ri) : pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0))); // the name under its icon
        } catch (Throwable t) { return pkg; }
    }
    static boolean openPkg(Context c, String pkg) { return openPkg(c, pkg, null); }
    static boolean openPkg(Context c, String pkg, String name) {
        if (name == null) name = appName(c, pkg);
        boolean ok = false;
        try {
            Intent i = c.getPackageManager().getLaunchIntentForPackage(pkg);
            ok = i != null && start(c, i, name);
        } catch (Throwable t) { Log.w(TAG, "openPkg " + pkg, t); }
        if (!ok) notFound(c, name);
        return ok;
    }
    private void openComponent(String flat, String name) {
        ComponentName cn = ComponentName.unflattenFromString(flat);
        if (cn == null || !start(this, new Intent(Intent.ACTION_MAIN).setComponent(cn), name)) notFound(this, name);
    }
    /** SIM: the emulator's own home app (any CATEGORY_HOME activity except ours). */
    private void openOtherHome() {
        try {
            for (ResolveInfo ri : getPackageManager().queryIntentActivities(
                    new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)) {
                if (getPackageName().equals(ri.activityInfo.packageName)) continue;
                openComponent(ri.activityInfo.packageName + "/" + ri.activityInfo.name, tr("หน้าหลักเดิม", "Original home"));
                return;
            }
        } catch (Throwable t) { Log.w(TAG, "other home", t); }
        notFound(this, tr("หน้าหลักเดิม", "Original home"));
    }
    private void openMaps() {
        Intent i = Apps.mapIntent(this);
        if (i == null) openPicker(Apps.MAP, null);
        else if (!start(this, i, Apps.name(this, Apps.MAP))) notFound(this, Apps.name(this, Apps.MAP));
    }

    // ---------- rail music / maps ----------
    /** Package the rail music button may put in the pane, or null = open it as before. SIM: set by the tester. */
    private String paneMusic() {
        if (sim) return prefs.getString("sim_music_pkg", null);
        return hub != null && "ytm".equals(hub.source()) ? Logic.music : null;
    }
    private void openMusicFull() {
        if (sim && paneMusic() != null) openPkg(this, paneMusic());
        else if (hub != null) hub.openCurrent();
    }
    private void railMusicTap() {
        String p = paneMusic();
        if (split == null || p == null || !split.showMusic(p, this::openMusicFull)) openMusicFull();
        else styleRail();
    }
    private void railMapsTap() {
        if (split != null && split.showingMusic()) split.showMaps();
        else openMaps();
    }
    /** Highlight follows the pane, without rebuilding the layout. */
    private void styleRail() {
        if (railMaps == null) return;
        boolean m = split != null && split.showingMusic();
        styleRailBtn(railMaps, m ? RB_NORMAL : RB_CURRENT);
        styleRailBtn(railMusic, m ? RB_CURRENT : RB_NORMAL);
    }

    private final Runnable hideBanner = () -> pop(banner, false);
    /** Short in-app banner (v7 gtoast), themed. */
    void say(String msg) {
        banner.setText(msg);
        banner.removeCallbacks(hideBanner);
        pop(banner, true);
        banner.postDelayed(hideBanner, 2500);
    }

    // ---------- CarPlay / Android Auto rail buttons (index 0 = CarPlay, 1 = Android Auto) ----------
    private static final String ADAPTER = "com.njda.adapter", PLUGIN = "com.flyme.auto.systemuiplugin";
    private static final String[] CP_PKG = {"com.njda.carplay", "com.njda.aauto"};
    private static final String[] CP_NAME = {"carplay", "androidauto"};
    private static final String[] CP_QUERY = {"isCarplayConnected", "isAndroidAutoConnected"};
    private static final String[] CP_SHOW = {"requestCpForeground", "requestAAForeground"};
    private static final String[] CP_LABEL = {"CarPlay", "Android\nAuto"};
    private final LinearLayout[] cpBtn = new LinearLayout[2];
    private final ImageView[] cpIcon = new ImageView[2];
    private final TextView[] cpText = new TextView[2];
    private final boolean[] cpOn = new boolean[2], cpHeard = new boolean[2];
    private final LinearLayout[] cpRow = new LinearLayout[2]; // rows in the source sheet
    private final ServiceConnection[] cpBind = new ServiceConnection[2];
    private final BroadcastReceiver cpReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            try {
                Boolean on = Logic.connState(i.getStringExtra("notification"));
                if (on == null) return;
                for (int k = 0; k < 2; k++) {
                    if (!("com.njda." + (k == 0 ? "carplay" : "aauto") + ".broadcast").equals(i.getAction())) continue;
                    cpHeard[k] = true;
                    setConnected(k, on);
                }
            } catch (Throwable t) { Log.w(TAG, "cp broadcast", t); }
        }
    };

    private void addCpButton(LinearLayout rail, int k) {
        Drawable d = freshIcon(CP_PKG[k]);
        if (d == null) {
            if (!sim) return; // not installed: no button
            d = getPackageManager().getDefaultActivityIcon(); // SIM: keep the grey button for layout / not-found testing
        }
        LinearLayout b = new LinearLayout(this);
        b.setOrientation(LinearLayout.VERTICAL);
        b.setGravity(Gravity.CENTER);
        ImageView iv = new ImageView(this);
        iv.setImageDrawable(d);
        b.addView(iv, lp(30, 30));
        TextView t = text(CP_LABEL[k], 16, pal.text3, Typeface.DEFAULT);
        t.setSingleLine(false);
        t.setIncludeFontPadding(false);
        t.setGravity(Gravity.CENTER);
        b.addView(t, m(lp(-2, -2), 0, 2, 0, 0));
        b.setContentDescription(CP_LABEL[k].replace('\n', ' '));
        b.setOnClickListener(v -> {
            if (cpOn[k]) openCp(k);
            else say(tr("ยังไม่ได้เชื่อมต่อ ", "Not connected: ") + CP_LABEL[k].replace('\n', ' '));
        });
        b.setOnLongClickListener(v -> { openCp(k); return true; }); // connection detection may be wrong
        press(b);
        cpBtn[k] = b;
        cpIcon[k] = iv;
        cpText[k] = t;
        styleCp(k);
        rail.addView(b, m(lp(80, 76), 0, 24, 0, 0));
    }
    private void styleCp(int k) {
        if (cpBtn[k] == null) return;
        boolean on = cpOn[k];
        GradientDrawable g = shape(pal.card, 12, false);
        if (on) g.setStroke(dp(2), Pal.BRAND);
        cpBtn[k].setBackground(btnBg(g, 12, false));
        ColorMatrix cm = new ColorMatrix();
        cm.setSaturation(0);
        cpIcon[k].setColorFilter(on ? null : new ColorMatrixColorFilter(cm));
        cpIcon[k].setAlpha(on ? 1f : 0.4f);
        cpText[k].setTextColor(on ? pal.text : pal.text3);
    }
    private void setConnected(int k, boolean on) {
        if (cpOn[k] == on) return;
        cpOn[k] = on;
        if (cpRow[k] != null) cpRow[k].setVisibility(on ? View.VISIBLE : View.GONE);
        Log.i(TAG, CP_NAME[k] + (on ? " connected" : " disconnected"));
        styleCp(k);
        fitSources();
        renderMedia();
    }
    boolean connected(int k) { return cpOn[k]; } // 0 CarPlay, 1 Android Auto
    /** Ask the adapter for its screen, as the Flyme button does: the picture is made for that screen (bars visible) and is stretched in the app's own. */
    void openCp(int k) {
        leave(() -> { if (!callAdapter(k, true)) openCpApp(k); });
    }
    private void openCpApp(int k) {
        String pkg = CP_PKG[k], name = CP_LABEL[k].replace('\n', ' ');
        try {
            PackageManager pm = getPackageManager();
            Intent i = pm.getLaunchIntentForPackage(pkg);
            if (i == null) {
                List<ResolveInfo> l = pm.queryIntentActivities(new Intent(Intent.ACTION_MAIN).setPackage(pkg), 0);
                if (!l.isEmpty()) i = new Intent(Intent.ACTION_MAIN).setClassName(pkg, l.get(0).activityInfo.name);
            }
            if (i != null && start(this, i, name)) return;
        } catch (Throwable t) { Log.w(TAG, "openCp " + pkg, t); }
        notFound(this, name);
    }
    private void queryCp(int k) {
        if (cpBtn[k] == null) return;
        cpHeard[k] = false;
        callAdapter(k, false);
    }
    /** One-shot: show = open its screen, else read the initial state; flags 0 never starts the adapter (may then never connect, onStop unbinds). */
    private boolean callAdapter(final int k, final boolean show) {
        unbindCp(k);
        ServiceConnection sc = new ServiceConnection() {
            @Override public void onServiceConnected(ComponentName n, IBinder binder) {
                if (cpBind[k] != this) return; // replaced by a newer call
                try {
                    ClassLoader cl = createPackageContext(PLUGIN, Context.CONTEXT_INCLUDE_CODE | Context.CONTEXT_IGNORE_SECURITY).getClassLoader();
                    String itf = "com.njda.adapter." + CP_NAME[k] + ".connection.IConnectionManager";
                    Object mgr = cl.loadClass(itf + "$Stub").getMethod("asInterface", IBinder.class).invoke(null, binder);
                    if (show) {
                        cl.loadClass(itf).getMethod(CP_SHOW[k], String.class, int.class).invoke(mgr, "", 0);
                        Log.i(TAG, CP_NAME[k] + " show requested");
                    } else {
                        boolean on = (Boolean) cl.loadClass(itf).getMethod(CP_QUERY[k]).invoke(mgr);
                        Log.i(TAG, CP_NAME[k] + " query=" + on);
                        if (!cpHeard[k]) setConnected(k, on);
                    }
                } catch (Throwable t) {
                    Log.w(TAG, "cp call " + CP_NAME[k], t);
                    if (show) openCpApp(k);
                }
                unbindCp(k);
            }
            @Override public void onServiceDisconnected(ComponentName n) { }
        };
        cpBind[k] = sc;
        try {
            if (bindService(new Intent(CP_NAME[k] + ".connection.service").setPackage(ADAPTER), sc, show ? BIND_AUTO_CREATE : 0)) return true;
        } catch (Throwable t) { Log.w(TAG, "cp bind " + CP_NAME[k], t); }
        unbindCp(k);
        return false;
    }
    private void unbindCp(int k) {
        ServiceConnection sc = cpBind[k];
        cpBind[k] = null;
        if (sc != null) { try { unbindService(sc); } catch (Throwable ignored) { } }
    }

    // ---------- UI ----------
    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        dens = getResources().getDisplayMetrics().density;
        numBold = Typeface.create("LynkcoDisplay", Typeface.BOLD);
        numMed = Typeface.create("LynkcoDisplay", Typeface.NORMAL);
        medium = Typeface.create("sans-serif-medium", Typeface.NORMAL);
        try {
            Bundle md = getPackageManager().getApplicationInfo(getPackageName(), PackageManager.GET_META_DATA).metaData;
            sim = md != null && md.getBoolean("ex2.sim");
        } catch (Throwable t) { Log.w(TAG, "meta-data", t); }
        Log.i(TAG, "create sim=" + sim);
        prefs = getSharedPreferences(SplitHome.PREFS, MODE_PRIVATE);
        Logic.en = isEn(getResources().getConfiguration());
        bridgeSwitch(getIntent());
        SimNet.I.start(this);
        Apps.sync(this);
        // baseline SystemUI pid + crash flag, before any docking. SIM: only when installed as a privileged app
        if (!sim || checkSelfPermission("android.permission.MANAGE_ACTIVITY_STACKS") == PackageManager.PERMISSION_GRANTED)
            split = new SplitHome(this, prefs);
        if (split != null) split.onState = () -> { if (mapBox != null) fillMapBox((FrameLayout) mapBox); styleRail(); };

        content = new FrameLayout(this);
        root = new LinearLayout(this);
        content.addView(root, new FrameLayout.LayoutParams(-1, -1));
        banner = text("", 22, pal.text, Typeface.DEFAULT);
        banner.setPadding(dp(22), dp(14), dp(22), dp(14));
        banner.setVisibility(View.GONE);
        FrameLayout.LayoutParams bl = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        bl.topMargin = dp(24);
        content.addView(banner, bl);
        setContentView(content);
        if (!sim) {
            try {
                IntentFilter f = new IntentFilter("com.njda.carplay.broadcast");
                f.addAction("com.njda.aauto.broadcast");
                registerReceiver(cpReceiver, f);
            } catch (Throwable t) { Log.w(TAG, "cp register", t); }
        }
        root.addOnLayoutChangeListener((v, l, t, r, bt, ol, ot, or, ob) -> applyMode());
        buildUi();
        applyMode();
        root.postDelayed(this::sayHomeIsUp, 1000); // after the first frame: it also ends the boot animation
    }

    /**
     * The factory launcher tells the car that home is up; only then does lifecontrol start the wheel keys, Bluetooth music
     * and other Flyme services. As HOME in its place we have to say it. The car sets the property: once per boot.
     */
    private void sayHomeIsUp() {
        String up = "com.android.launcher3.startup";
        try {
            Object done = Class.forName("android.os.SystemProperties").getMethod("get", String.class).invoke(null, "vendor.lifec.pers." + up);
            if (!"".equals(done)) return;
            Log.i(TAG, "home is up, told " + startService(new Intent(up).setClassName("com.geely.lifecontrol", "com.geely.lifecontrol.LifeControlService")));
        } catch (Throwable t) { Log.w(TAG, "home is up", t); }
    }

    private boolean isDark(Configuration c) {
        return Logic.darkTheme(prefs.getString("theme", "auto"), c.uiMode & Configuration.UI_MODE_NIGHT_MASK);
    }

    private boolean isEn(Configuration c) { return Logic.english(prefs.getString("lang", "auto"), c.getLocales().get(0).getLanguage()); }

    /** (Re)builds every view with the current palette + rail side. Same activity, so the split is untouched. */
    private void buildUi() {
        pal = isDark(getResources().getConfiguration()) ? Pal.DARK : Pal.LIGHT;
        Logic.en = isEn(getResources().getConfiguration());
        boolean right = !"left".equals(prefs.getString("rail", "right"));
        root.removeCallbacks(rebuildRun);
        root.removeAllViews();
        opts.clear();
        lastTitle = null;
        shownMedia = null;
        otherPkg = null; // its name may be in the other language
        root.setBackgroundColor(pal.page);
        View rail = buildRail();
        mapBox = buildMapBox();
        mapBox.setVisibility(full ? View.VISIBLE : View.GONE);
        sideView = buildSide();
        LinearLayout.LayoutParams sp = full ? lp(640, -1) : lpw(0, -1, 1);
        if (right) { // default: rail at the far right (nearest the RHD driver), cards next to the map
            root.setPadding(dp(26), dp(16), dp(16), dp(16)); // + 4 px seam = ~30 px from the map edge
            root.addView(mapBox, m(lpw(0, -1, 1), 0, 0, 16, 0));
            root.addView(sideView, m(sp, 0, 0, 12, 0));
            root.addView(rail, lp(80, -1));
        } else {
            root.setPadding(dp(8), dp(16), dp(16), dp(16));
            root.addView(rail, m(lp(80, -1), 0, 0, 12, 0));
            root.addView(mapBox, m(lpw(0, -1, 1), 0, 0, 16, 0));
            root.addView(sideView, sp);
        }
        banner.setBackground(shape(pal.fill, 12, false));
        banner.setTextColor(pal.text);
        renderVehicle();
        renderMedia();
    }
    private final Runnable rebuildRun = () -> {
        boolean open = this.settings.getVisibility() == View.VISIBLE, modem = this.modemPage.getVisibility() == View.VISIBLE;
        buildUi();
        if (modem) { this.modemPage.setVisibility(View.VISIBLE); readModem(); }
        if (open) {
            fillDefaults();
            fillSim();
            this.settings.setVisibility(View.VISIBLE);
        }
    };
    /** Settings toggle: persist, then rebuild after the indicator slid. */
    private void setPref(String key, String v) {
        prefs.edit().putString(key, v).apply();
        root.removeCallbacks(rebuildRun);
        root.postDelayed(rebuildRun, anim() ? 220 : 0);
    }

    private static final int RB_NORMAL = 0, RB_CURRENT = 1, RB_FLYME = 2;
    private View railBtn(int ic, String label, int kind, Runnable r, Runnable longPress) {
        LinearLayout b = new LinearLayout(this);
        b.setOrientation(LinearLayout.VERTICAL);
        b.setGravity(Gravity.CENTER);
        ImageView iv = new ImageView(this);
        iv.setImageResource(ic);
        iv.setDuplicateParentStateEnabled(true);
        b.addView(iv, lp(30, 30));
        TextView t = text(label, 18, pal.text, Typeface.DEFAULT);
        t.setDuplicateParentStateEnabled(true);
        b.addView(t, m(lp(-2, -2), 0, 2, 0, 0));
        styleRailBtn(b, kind);
        b.setContentDescription(label);
        b.setOnClickListener(v -> r.run());
        if (longPress != null) b.setOnLongClickListener(v -> { longPress.run(); return true; });
        press(b);
        return b;
    }
    private void styleRailBtn(View v, int kind) {
        LinearLayout b = (LinearLayout) v;
        int col = kind == RB_CURRENT ? Pal.ON_BRAND : kind == RB_FLYME ? pal.text2 : pal.text;
        GradientDrawable base = shape(kind == RB_CURRENT ? Pal.BRAND : kind == RB_FLYME ? 0 : pal.card, 12, false);
        if (kind == RB_FLYME) base.setStroke(dp(2), pal.fill);
        StateListDrawable bg = new StateListDrawable(); // pressed = brand (v7 .rbtn:active)
        bg.addState(new int[] {android.R.attr.state_pressed}, shape(Pal.BRAND, 12, false));
        bg.addState(new int[0], base);
        b.setBackground(bg);
        ColorStateList csl = new ColorStateList(new int[][] {{android.R.attr.state_pressed}, {}}, new int[] {Pal.ON_BRAND, col});
        ((ImageView) b.getChildAt(0)).setImageTintList(csl);
        ((TextView) b.getChildAt(1)).setTextColor(csl);
    }
    private View buildRail() {
        cpBtn[0] = cpBtn[1] = null;
        LinearLayout rail = new LinearLayout(this);
        rail.setOrientation(LinearLayout.VERTICAL);
        railMaps = railBtn(R.drawable.ic_map, tr("แผนที่", "Map"), RB_CURRENT, this::railMapsTap, null);
        railMusic = railBtn(R.drawable.ic_music, tr("เพลง", "Music"), RB_NORMAL, this::railMusicTap, null);
        rail.addView(railMaps, m(lp(80, 68), 0, 0, 0, 24));
        rail.addView(railMusic, m(lp(80, 68), 0, 0, 0, 24));
        styleRail();
        rail.addView(railBtn(R.drawable.ic_phone, tr("โทรศัพท์", "Phone"), RB_NORMAL,
                () -> openComponent("com.android.dialer/.DialtactsActivity", tr("โทรศัพท์", "Phone")), null), m(lp(80, 68), 0, 0, 0, 24));
        rail.addView(railBtn(R.drawable.ic_energy, tr("พลังงาน", "Energy"), RB_NORMAL,
                () -> openComponent("com.flyme.auto.energy/.EnergyActivity", tr("พลังงาน", "Energy")), null), lp(80, 68));
        addCpButton(rail, 0);
        addCpButton(rail, 1);
        rail.addView(new View(this), lpw(0, 0, 1));
        rail.addView(railBtn(R.drawable.ic_gear, tr("ตั้งค่า", "Settings"), RB_NORMAL, () -> openSettings(settings.getVisibility() != View.VISIBLE), null),
                m(lp(80, 68), 0, 0, 0, 24));
        rail.addView(railBtn(R.drawable.ic_home, sim ? tr("หน้าหลัก", "Home") : "Flyme", RB_FLYME,
                () -> { if (sim) openOtherHome(); else openComponent("com.flyme.auto.launcher/.main.LauncherActivity", "Flyme"); },
                split != null ? this::splitDialog : null), lp(80, 80));
        return rail;
    }

    private View buildMapBox() {
        FrameLayout tile = new FrameLayout(this);
        tile.setBackground(btnBg(pal.card, 16));
        tile.setOnClickListener(v -> openMaps());
        fillMapBox(tile);
        return tile;
    }
    private void fillMapBox(FrameLayout tile) {
        boolean off = split != null && split.disabled();
        String pkg = Apps.get(this, Apps.MAP);
        tile.removeAllViews();
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setGravity(Gravity.CENTER_HORIZONTAL);
        if (pkg == null) c.addView(icon(R.drawable.ic_map, 96, pal.text2));
        else {
            ImageView ic = new ImageView(this);
            ic.setImageDrawable(freshIcon(pkg));
            c.addView(ic, lp(96, 96));
        }
        c.addView(text(pkg == null ? tr("ยังไม่มีแอปแผนที่", "No map app yet") : Apps.name(this, Apps.MAP), 40, pal.text, Typeface.DEFAULT_BOLD), m(lp(-2, -2), 0, 12, 0, 0));
        c.addView(text(pkg == null ? tr("ไม่พบ Google Maps ในรถคันนี้ เลือกแอปที่จะเปิดแทนได้", "Google Maps is not in this car. Choose another app to open instead.") : off ? tr("การแสดงแผนที่ในหน้านี้ปิดอยู่", "The map on this page is turned off") : tr("แตะเพื่อเปิดแผนที่", "Tap to open the map"),
                24, pal.text2, Typeface.DEFAULT), m(lp(-2, -2), 0, 8, 0, 0));
        if (pkg == null || off) {
            TextView b = text(pkg == null ? tr("เลือกแอป", "Choose app") : tr("เปิดแผนที่ในหน้านี้", "Show the map on this page"), 26, Pal.ON_BRAND, medium);
            b.setGravity(Gravity.CENTER);
            b.setPadding(dp(32), 0, dp(32), 0);
            b.setBackground(btnBg(Pal.BRAND, 12));
            b.setOnClickListener(v -> {
                if (pkg == null) { openPicker(Apps.MAP, null); return; }
                split.setDisabled(false);
                root.postDelayed(dockRun, 300);
            });
            press(b);
            c.addView(b, m(lp(-2, 76), 0, 24, 0, 0));
        }
        if (pkg == null) c.addView(text(tr("เปลี่ยนทีหลังได้ใน ตั้งค่า › แอปเริ่มต้น", "You can change this later in Settings › Default apps"), 20, pal.text2, Typeface.DEFAULT), m(lp(-2, -2), 0, 20, 0, 0));
        tile.addView(c, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
    }
    private void splitDialog() {
        if (split == null) return;
        try {
            new AlertDialog.Builder(this, pal.dark ? android.R.style.Theme_DeviceDefault_Dialog : android.R.style.Theme_DeviceDefault_Light_Dialog)
                    .setTitle(tr("แบ่งจอกับแผนที่", "Split screen with the map"))
                    .setMessage(split.disabled() ? tr("ตอนนี้: ปิด", "Now: off") : tr("ตอนนี้: เปิด", "Now: on"))
                    .setPositiveButton(tr("เปิด", "On"), (d, w) -> { split.setDisabled(false); root.postDelayed(split::dock, 300); })
                    .setNegativeButton(tr("ปิด", "Off"), (d, w) -> split.setDisabled(true))
                    .show();
        } catch (Throwable t) { Log.w(TAG, "split dialog", t); }
    }

    /** FULL (wide window): map tile shown, side 640. PANEL (docked, narrow): rail + side (fills) only. No recreation. */
    private void applyMode() {
        int w = root.getWidth() > 0 ? Math.round(root.getWidth() / dens) : getResources().getConfiguration().screenWidthDp;
        boolean f = Logic.isFull(w);
        if (f == full && mapBox.getVisibility() == (f ? View.VISIBLE : View.GONE)) return;
        full = f;
        mapBox.setVisibility(f ? View.VISIBLE : View.GONE);
        LinearLayout.LayoutParams p = (LinearLayout.LayoutParams) sideView.getLayoutParams();
        p.width = f ? dp(640) : 0;
        p.weight = f ? 0 : 1;
        sideView.setLayoutParams(p);
    }
    @Override public void onConfigurationChanged(Configuration c) {
        super.onConfigurationChanged(c);
        if (isDark(c) != pal.dark || isEn(c) != Logic.en) buildUi(); // follows the car's day/night switch and language
        applyMode();
    }
    @Override public void onMultiWindowModeChanged(boolean in, Configuration c) {
        super.onMultiWindowModeChanged(in, c);
        applyMode();
    }

    /** v7 side column: energy -> vehicle -> media -> favourites; editor covers it all. */
    private View buildSide() {
        FrameLayout wrap = new FrameLayout(this);
        LinearLayout side = new LinearLayout(this);
        side.setOrientation(LinearLayout.VERTICAL);
        side.addView(buildEnergy(), m(lp(-1, -2), 0, 0, 0, 16));
        side.addView(buildVehicle(), m(lpw(-1, 0, 1), 0, 0, 0, 16));
        side.addView(buildLower(), lp(-1, -2));
        wrap.addView(side, new FrameLayout.LayoutParams(-1, -1));
        wrap.addView(buildEditor(), new FrameLayout.LayoutParams(-1, -1));
        wrap.addView(buildSettings(), new FrameLayout.LayoutParams(-1, -1));
        wrap.addView(buildModem(), new FrameLayout.LayoutParams(-1, -1));
        wrap.addView(buildPicker(), new FrameLayout.LayoutParams(-1, -1));
        return wrap;
    }
    /** Media + favourites; the source / queue sheets cover both (top of media -> bottom of favourites). */
    private View buildLower() {
        final LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.addView(buildMedia(), m(lp(-1, -2), 0, 0, 0, 16));
        col.addView(buildFav(), lp(-1, -2));
        FrameLayout lower = new FrameLayout(this) {
            @Override protected void onMeasure(int w, int h) { // size = the cards; an open sheet must not grow it
                col.measure(w, h);
                super.onMeasure(w, MeasureSpec.makeMeasureSpec(col.getMeasuredHeight(), MeasureSpec.EXACTLY));
            }
        };
        lower.addView(col, new FrameLayout.LayoutParams(-1, -2));
        lower.addView(buildSourceSheet(), new FrameLayout.LayoutParams(-1, -1));
        lower.addView(buildQueue(), new FrameLayout.LayoutParams(-1, -1));
        return lower;
    }

    // ---------- energy card ----------
    private LinearLayout energyCol(TextView num, TextView unit, TextView sideLbl, TextView sideVal, View bar,
                                   LinearLayout.LayoutParams barLp, TextView foot) {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.BOTTOM);
        num.setIncludeFontPadding(false);
        top.addView(num, lp(-2, -2));
        top.addView(unit, m(lp(-2, -2), 4, 0, 0, 0));
        top.addView(new View(this), lpw(0, 0, 1));
        LinearLayout sd = new LinearLayout(this);
        sd.setOrientation(LinearLayout.VERTICAL);
        sd.setGravity(Gravity.RIGHT);
        sd.addView(sideLbl, lp(-2, -2));
        sd.addView(sideVal, lp(-2, -2));
        top.addView(sd, lp(-2, -2));
        col.addView(top, m(lp(-1, -2), 0, 0, 0, 4));
        col.addView(bar, barLp);
        foot.setVisibility(View.GONE);
        col.addView(foot, m(lp(-1, -2), 0, 4, 0, 0));
        return col;
    }
    private View buildEnergy() {
        LinearLayout v = new LinearLayout(this);
        v.setGravity(Gravity.CENTER_VERTICAL);
        v.setPadding(dp(24), dp(16), dp(24), dp(16));
        v.setBackground(shape(pal.card, 16, false));
        socNum = text("--", 46, pal.text, numBold);
        rangeTv = text("--", 22, pal.text, medium);
        socBar = bar(10, Pal.GREEN);
        fullIn = text("", 17, pal.text2, Typeface.DEFAULT);
        v.addView(energyCol(socNum, text("%", 22, pal.text2, medium), text(tr("วิ่งได้อีก", "Range"), 17, pal.text2, Typeface.DEFAULT), rangeTv,
                socBar, m(lp(-1, 10), 0, 4, 0, 4), fullIn), lpw(0, -2, 1));
        v.addView(divider(), m(lp(1, -1), 22, 0, 22, 0));
        powNum = text("--", 46, pal.text, numBold);
        powUnit = text("kW", 22, pal.text2, medium);
        powLbl = text(tr("กำลังไฟ", "Power"), 17, pal.text2, Typeface.DEFAULT);
        bolt = getDrawable(R.drawable.ic_bolt).mutate();
        bolt.setTint(pal.greenText);
        bolt.setBounds(0, 0, dp(20), dp(20));
        powState = text("--", 22, pal.greenText, medium);
        powState.setCompoundDrawablePadding(dp(4));
        powState.setCompoundDrawables(bolt, null, null, null);
        powBar = bar(10, Pal.GREEN);
        powMax = text("", 17, pal.text2, Typeface.DEFAULT);
        powMax.setGravity(Gravity.RIGHT);
        chgCol = energyCol(powNum, powUnit, powLbl, powState, powBar, m(lp(-1, 10), 0, 4, 0, 4), powMax);
        powMax.setVisibility(View.VISIBLE);
        FrameLayout right = new FrameLayout(this); // signal levels; the charger's numbers while charging
        right.addView(chgCol, new FrameLayout.LayoutParams(-1, -2));
        right.addView(sigCol = buildSignals(), new FrameLayout.LayoutParams(-1, dp(84)));
        v.addView(right, lpw(0, -2, 1));
        renderSignals();
        return v;
    }
    private View buildSignals() {
        LinearLayout r = new LinearLayout(this); // one strip, same look as the drive-mode control below it
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setBackground(shape(pal.group, 12, false));
        cellBtn = signalCell(cellBars = new SignalView(this, pal, false), cellNet = text("", 22, pal.text, medium), cellTv = text("", 17, pal.text2, Typeface.DEFAULT));
        cellBtn.setOnClickListener(x -> openModem(true));
        r.addView(cellBtn, lpw(0, -1, 1));
        View line = new View(this);
        line.setBackgroundColor(pal.divider);
        r.addView(line, lp(1, 48));
        wifiBtn = signalCell(wifiFan = new SignalView(this, pal, true), text("Wi-Fi", 22, pal.text, medium), wifiTv = text("", 17, pal.text2, Typeface.DEFAULT));
        wifiBtn.setOnClickListener(x -> { if (!start(this, new Intent(android.provider.Settings.ACTION_WIFI_SETTINGS), "Wi-Fi")) openCarSettings(); });
        r.addView(wifiBtn, lpw(0, -1, 1));
        return r;
    }
    private View signalCell(View icon, TextView name, TextView state) {
        LinearLayout v = new LinearLayout(this), top = new LinearLayout(this);
        v.setOrientation(LinearLayout.VERTICAL);
        v.setGravity(Gravity.CENTER);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.addView(icon, lp(icon == wifiFan ? 34 : 30, 26));
        top.addView(name, m(lp(-2, -2), 8, 0, 0, 0));
        v.addView(top, lp(-2, -2));
        v.addView(state, m(lp(-2, -2), 0, 2, 0, 0));
        v.setBackground(btnBg(shape(0, 12, false), 12, false));
        press(v);
        return v;
    }
    private void renderSignals() {
        if (cellBars == null || signals == null) return;
        cellBars.setLevel(signals.cell);
        cellNet.setText(Logic.netName(signals.net));
        cellTv.setText(Logic.cellText(signals.cell));
        wifiFan.setLevel(signals.wifi);
        wifiTv.setText(Logic.wifiText(signals.wifi));
        wifiBtn.setContentDescription("Wi-Fi " + wifiTv.getText() + tr(" แตะเพื่อตั้งค่า", " Tap for settings"));
        cellBtn.setContentDescription(cellNet.getText() + " " + cellTv.getText() + tr(" แตะเพื่อดูรายละเอียด", " Tap for details"));
        if (modemPage.getVisibility() == View.VISIBLE) readModem(); // the car reports every 5 s
    }

    // ---------- vehicle card: speed + gear | drive mode + regen ----------
    private View setRow(String label, int wDp, View seg, int hDp) {
        LinearLayout r = new LinearLayout(this);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.addView(text(label, 20, pal.text2, Typeface.DEFAULT), m(lp(wDp, -2), 0, 0, 12, 0));
        r.addView(seg, lpw(0, hDp, 1));
        return r;
    }
    private View buildVehicle() {
        LinearLayout v = new LinearLayout(this);
        v.setGravity(Gravity.CENTER_VERTICAL);
        v.setPadding(dp(24), dp(16), dp(24), dp(16));
        v.setBackground(shape(pal.card, 16, false));
        LinearLayout left = new LinearLayout(this);
        left.setOrientation(LinearLayout.VERTICAL);
        spdTv = text("--", 76, pal.text, numBold);
        spdTv.setIncludeFontPadding(false);
        left.addView(spdTv, lp(-2, -2));
        left.addView(text(tr("กม./ชม.", "km/h"), 20, pal.text2, Typeface.DEFAULT), m(lp(-2, -2), 0, 4, 0, 12));
        FrameLayout gears = new FrameLayout(this); // one chip slides between P R N D (36 chip + 6 gap)
        gearChip = new View(this);
        gearChip.setVisibility(View.INVISIBLE);
        gears.addView(gearChip, new FrameLayout.LayoutParams(dp(36), dp(40)));
        LinearLayout gl = new LinearLayout(this);
        for (int k = 0; k < 4; k++) {
            gearTv[k] = text(GEARS[k], 22, pal.text2, numBold);
            gearTv[k].setGravity(Gravity.CENTER);
            gl.addView(gearTv[k], m(lp(36, 40), k == 0 ? 0 : 6, 0, 0, 0));
        }
        gears.addView(gl);
        left.addView(gears, lp(-2, 40));
        shownGear = -2;
        v.addView(left, lp(168, -2));
        v.addView(divider(), m(lp(1, -1), 20, 0, 20, 0));
        LinearLayout sets = new LinearLayout(this);
        sets.setOrientation(LinearLayout.VERTICAL);
        segMode = new Seg(MODES, (s, i) -> modeTap(false, i));
        segRegen = new Seg(new String[] {tr("ต่ำ", "Low"), tr("กลาง", "Mid"), tr("สูง", "High")}, (s, i) -> modeTap(true, i));
        if (!sim) { // real car: only a deliberate long-press leaves for the car settings app
            segMode.onLong(this::openCarSettings);
            segRegen.onLong(this::openCarSettings);
        }
        sets.addView(setRow(tr("โหมดขับ", "Drive"), 84, segMode, 84), m(lp(-1, -2), 0, 0, 0, 10));
        sets.addView(setRow(tr("ชาร์จคืน", "Regen"), 84, segRegen, 84), lp(-1, -2));
        v.addView(sets, lpw(0, -2, 1));
        return v;
    }
    private void modeTap(boolean regen, int i) {
        if (sim) {
            if (regen) simRegen = i; else simMode = i;
            renderVehicle();
            return;
        }
        // real car: first write only in P; once a write was read back OK, allowed any time. UI moves only on the car's read-back
        if (veh == null || !veh.modes.has(regen)) { say(tr("เปลี่ยนไม่ได้", "Could not change it")); return; }
        if (!Logic.modeWriteAllowed(veh.modes.verified(regen), live.gear, live.speed)) { say(tr("ครั้งแรกเปลี่ยนตอนจอด (เกียร์ P)", "Make the first change while parked (gear P)")); return; }
        veh.modes.set(regen, i, () -> say(tr("เปลี่ยนไม่ได้", "Could not change it")));
    }
    private void openCarSettings() { openPkg(this, CAR_SETTINGS, tr("การตั้งค่ารถ", "Car settings")); }
    private void setGear(int g) {
        if (g == shownGear) return;
        for (int k = 0; k < 4; k++) gearTv[k].setTextColor(k == g ? Pal.ON_BRAND : pal.text2);
        boolean was = shownGear >= 0;
        shownGear = g;
        gearChip.animate().cancel();
        if (g < 0) { gearChip.setVisibility(View.INVISIBLE); return; }
        gearChip.setBackground(shape(g == 1 ? Pal.RED : Pal.BRAND, 8, false));
        float x = dp(42) * g;
        if (was && anim()) gearChip.animate().translationX(x).setDuration(200);
        else gearChip.setTranslationX(x);
        gearChip.setVisibility(View.VISIBLE);
    }

    // ---------- favorites ----------
    private static final class AppInfo { String pkg, label; }
    private static final int MAX_FAV = 5;
    private static final String[] DEF_FAV = {"app.revanced.android.apps.youtube.music", "com.ecarx.parking",
            "com.ex2.lanewatch", "com.flyme.auto.settings", "com.geely.dab"};
    private final List<String> favs = new ArrayList<>();
    private final Map<String, Drawable> iconCache = new HashMap<>();
    private List<AppInfo> allApps;
    private LinearLayout favRow, editor, settings;
    private ScrollView setScroll;
    private Object[] shownMedia; // what the song card shows, null = draw it
    private String otherPkg, otherName; // the playing app that is neither the music nor the video app
    private View simCard;
    private TextView simState, simUsed;
    private LinearLayout simList;
    private final Map<String, SimRow> simRows = new HashMap<>();
    private TextView edCount;
    private BaseAdapter edAdapter;

    private List<AppInfo> launchables() {
        List<AppInfo> out = new ArrayList<>();
        try {
            PackageManager pm = getPackageManager();
            Set<String> seen = new HashSet<>();
            for (ResolveInfo ri : pm.queryIntentActivities(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)) {
                String p = ri.activityInfo.packageName;
                if (getPackageName().equals(p) || !seen.add(p)) continue;
                AppInfo a = new AppInfo();
                a.pkg = p;
                a.label = label(this, ri);
                out.add(a);
            }
            Collections.sort(out, (x, y) -> String.CASE_INSENSITIVE_ORDER.compare(x.label, y.label));
        } catch (Throwable t) { Log.w(TAG, "launchables", t); }
        return out;
    }
    private String labelOf(String pkg) {
        for (AppInfo a : allApps) if (a.pkg.equals(pkg)) return a.label;
        return pkg;
    }
    private Drawable iconOf(String pkg) {
        Drawable d = iconCache.get(pkg);
        if (d == null) {
            try { // a copy at the size we show: some car apps carry icons of 1306 x 1306, 7 MB each
                Drawable full = getPackageManager().getApplicationIcon(pkg);
                Bitmap b = Bitmap.createBitmap(dp(80), dp(80), Bitmap.Config.ARGB_8888);
                full.setBounds(0, 0, b.getWidth(), b.getHeight());
                full.draw(new Canvas(b));
                iconCache.put(pkg, d = new BitmapDrawable(getResources(), b));
            } catch (PackageManager.NameNotFoundException e) { // not installed
            } catch (Throwable t) { Log.w(TAG, "icon " + pkg, t); }
        }
        return d;
    }
    private void loadFavs() {
        allApps = launchables();
        Set<String> ok = new HashSet<>();
        for (AppInfo a : allApps) ok.add(a.pkg);
        favs.clear();
        String s = prefs.getString("fav", null);
        if (s != null) {
            for (String p : s.split(",")) if (ok.contains(p) && !favs.contains(p) && favs.size() < MAX_FAV) favs.add(p);
        } else {
            for (String p : DEF_FAV) if (ok.contains(p) && favs.size() < MAX_FAV) favs.add(p);
            for (AppInfo a : allApps) if (favs.size() < MAX_FAV && !favs.contains(a.pkg)) favs.add(a.pkg);
        }
    }
    private void saveFavs() { prefs.edit().putString("fav", TextUtils.join(",", favs)).apply(); }

    private Drawable freshIcon(String pkg) {
        Drawable d = iconOf(pkg);
        return d != null && d.getConstantState() != null ? d.getConstantState().newDrawable(getResources()) : d;
    }
    /** 80x80 slot with the real app icon (66, its own shape) inside. */
    private ImageView appIcon(String pkg) {
        ImageView iv = new ImageView(this);
        iv.setImageDrawable(pkg == null ? null : freshIcon(pkg));
        iv.setPadding(dp(7), dp(7), dp(7), dp(7));
        return iv;
    }
    private TextView appLabel(String s, int color) {
        TextView t = text(s, 18, color, Typeface.DEFAULT);
        t.setEllipsize(TextUtils.TruncateAt.END);
        t.setGravity(Gravity.CENTER);
        return t;
    }
    private View buildFav() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(24), dp(16), dp(24), dp(18));
        card.setBackground(shape(pal.card, 16, false));
        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.addView(text(tr("แอปโปรด", "Favorites"), 26, pal.text, medium), lpw(0, -2, 1));
        head.addView(pill(tr("แก้ไข", "Edit"), () -> openEditor(true)), lp(-2, 52));
        card.addView(head, m(lp(-1, -2), 0, 0, 0, 14));
        favRow = new LinearLayout(this);
        card.addView(favRow, lp(-1, -2));
        loadFavs();
        renderFav();
        return card;
    }
    private void renderFav() {
        favRow.removeAllViews();
        for (int i = 0; i < MAX_FAV; i++) {
            LinearLayout slot = new LinearLayout(this);
            slot.setOrientation(LinearLayout.VERTICAL);
            slot.setGravity(Gravity.CENTER_HORIZONTAL);
            slot.setPadding(0, dp(6), 0, dp(6));
            if (i < favs.size()) {
                final String pkg = favs.get(i);
                slot.addView(appIcon(pkg), lp(80, 80));
                slot.addView(appLabel(labelOf(pkg), pal.text), m(lp(-1, -2), 0, 10, 0, 0));
                slot.setOnClickListener(x -> openPkg(this, pkg, labelOf(pkg)));
            } else if (i == favs.size()) {
                TextView plus = text("+", 44, pal.text2, Typeface.DEFAULT);
                plus.setGravity(Gravity.CENTER);
                GradientDrawable g = shape(0, 22, false);
                g.setStroke(dp(2), pal.fill);
                plus.setBackground(g);
                slot.addView(plus, lp(80, 80));
                slot.addView(appLabel(tr("เพิ่ม", "Add"), pal.text2), m(lp(-1, -2), 0, 10, 0, 0));
                slot.setOnClickListener(x -> openEditor(true));
            }
            if (i <= favs.size()) {
                slot.setBackground(btnBg(shape(0, 12, false), 12, false));
                press(slot);
            }
            favRow.addView(slot, m(lpw(0, -2, 1), i == 0 ? 0 : 10, 0, 0, 0));
        }
    }

    // ---------- settings + favorites editor (overlay the side column) ----------
    private View settingRow(String label, String[] items, String[] keys, String pref, String def) {
        int cur = 0;
        String v = prefs.getString(pref, def);
        for (int i = 0; i < keys.length; i++) if (keys[i].equals(v)) cur = i;
        Seg s = new Seg(items, (seg, i) -> { seg.select(i, true); setPref(pref, keys[i]); });
        s.select(cur, false);
        return setRow(label, Logic.en ? 98 : 84, s, 64); // "Language" is the longest
    }
    private TextView doneBtn(Runnable r) {
        TextView done = text(tr("เสร็จ", "Done"), 22, Pal.ON_BRAND, medium);
        done.setGravity(Gravity.CENTER);
        done.setPadding(dp(30), 0, dp(30), 0);
        done.setBackground(btnBg(Pal.BRAND, 12));
        done.setOnClickListener(x -> r.run());
        press(done);
        return done;
    }
    private LinearLayout settingCard() {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(dp(24), dp(20), dp(24), dp(20));
        c.setBackground(shape(pal.card, 16, false));
        return c;
    }
    private View buildSettings() {
        settings = new LinearLayout(this);
        settings.setOrientation(LinearLayout.VERTICAL);
        settings.setPadding(0, dp(4), 0, 0);
        settings.setBackgroundColor(pal.page);
        settings.setClickable(true);
        settings.setVisibility(View.GONE);
        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.addView(text(tr("การตั้งค่า", "Settings"), 26, pal.text, medium), lpw(0, -2, 1));
        head.addView(doneBtn(() -> openSettings(false)), lp(-2, 56));
        settings.addView(head, m(lp(-1, -2), 0, 0, 0, 14));
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        setScroll = new ScrollView(this);
        setScroll.addView(body);
        settings.addView(setScroll, lpw(-1, 0, 1));

        LinearLayout look = settingCard();
        look.addView(settingRow(tr("ธีม", "Theme"), new String[] {tr("อัตโนมัติ", "Auto"), tr("กลางวัน", "Day"), tr("กลางคืน", "Night")}, THEME_KEYS, "theme", "auto"), m(lp(-1, -2), 0, 0, 0, 12));
        look.addView(settingRow(tr("เมนู", "Menu"), new String[] {tr("ขวาสุด", "Far right"), tr("ติดแผนที่", "Next to map")}, RAIL_KEYS, "rail", "right"), m(lp(-1, -2), 0, 0, 0, 12));
        look.addView(settingRow(tr("ภาษา", "Language"), new String[] {tr("ตามรถ", "Car"), "ไทย", "English"}, LANG_KEYS, "lang", "auto"), lp(-1, -2)); // each language in its own words
        body.addView(look, m(lp(-1, -2), 0, 0, 0, 16));
        body.addView(buildDefaults(), m(lp(-1, -2), 0, 0, 0, 16));

        LinearLayout net = settingCard();
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.addView(text(tr("แอปที่ใช้เน็ตซิมรถได้", "Apps on the car's SIM"), 24, pal.text, medium), m(lpw(0, -2, 1), 0, 0, 12, 0));
        simUsed = note();
        row.addView(simUsed, lp(-2, -2));
        net.addView(row, lp(-1, -2));
        simState = note();
        net.addView(simState, m(lp(-1, -2), 0, 8, 0, 8));
        simList = new LinearLayout(this);
        simList.setOrientation(LinearLayout.VERTICAL);
        net.addView(simList, lp(-1, -2));
        body.addView(simCard = net, lp(-1, -2));
        return settings;
    }

    // ---------- default apps: map, music, video ----------
    private static final String[][] SLOT = {{"แผนที่", "map"}, {"เพลง", "music"}, {"วิดีโอ", "video"}}, SLOT_LABEL = {{"แผนที่", "Map"}, {"เพลง", "Music"}, {"วิดีโอ", "Video"}};
    private final ImageView[] defIcon = new ImageView[SLOT.length];
    private final TextView[] defName = new TextView[SLOT.length], defBtn = new TextView[SLOT.length];
    private LinearLayout picker, pickList;
    private TextView pickTitle;
    private ScrollView pickScroll;
    private View buildDefaults() {
        LinearLayout c = settingCard();
        c.addView(text(tr("แอปเริ่มต้น", "Default apps"), 24, pal.text, medium), m(lp(-1, -2), 0, 0, 0, 6));
        for (int i = 0; i < SLOT.length; i++) {
            final int slot = i;
            LinearLayout r = new LinearLayout(this), t = new LinearLayout(this);
            r.setGravity(Gravity.CENTER_VERTICAL);
            r.addView(defIcon[i] = new ImageView(this), lp(52, 52));
            t.setOrientation(LinearLayout.VERTICAL);
            t.addView(text(tr(SLOT_LABEL[i]), 18, pal.text2, Typeface.DEFAULT), lp(-1, -2));
            t.addView(defName[i] = text("", 22, pal.text, Typeface.DEFAULT), lp(-1, -2));
            defName[i].setEllipsize(TextUtils.TruncateAt.END);
            r.addView(t, m(lpw(0, -2, 1), 16, 0, 12, 0));
            LinearLayout b = pill("", () -> openPicker(slot, null));
            defBtn[i] = (TextView) b.getChildAt(0);
            b.addView(icon(R.drawable.ic_chevron, 22, pal.text2), m(lp(22, 22), 6, 0, 0, 0));
            b.setContentDescription(tr("เปลี่ยนแอป" + SLOT[i][0], "Change " + SLOT[i][1] + " app"));
            r.addView(b, lp(-2, 52));
            c.addView(r, lp(-1, 76));
        }
        return c;
    }
    private void fillDefaults() {
        for (int i = 0; i < SLOT.length; i++) {
            String p = Apps.get(this, i);
            if (p == null) defIcon[i].setImageResource(i == Apps.MAP ? R.drawable.ic_map : i == Apps.MUSIC ? R.drawable.ic_music : R.drawable.ic_yt);
            else defIcon[i].setImageDrawable(freshIcon(p));
            defIcon[i].setColorFilter(p == null ? new android.graphics.PorterDuffColorFilter(pal.text2, android.graphics.PorterDuff.Mode.SRC_IN) : null);
            defName[i].setText(p == null ? tr("ไม่พบแอป", "App not found") : appName(this, p));
            defName[i].setTextColor(p == null ? pal.text2 : pal.text);
            defBtn[i].setText(p == null ? tr("เลือก", "Choose") : tr("เปลี่ยน", "Change"));
        }
    }
    private View buildPicker() {
        picker = new LinearLayout(this);
        picker.setOrientation(LinearLayout.VERTICAL);
        picker.setPadding(0, dp(4), 0, 0);
        picker.setBackgroundColor(pal.page);
        picker.setClickable(true);
        picker.setVisibility(View.GONE);
        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.addView(pickTitle = text("", 26, pal.text, medium), lpw(0, -2, 1));
        head.addView(pill(tr("ปิด", "Close"), () -> pop(picker, false)), lp(-2, 56));
        picker.addView(head, m(lp(-1, -2), 0, 0, 0, 14));
        pickList = settingCard();
        pickList.setPadding(dp(16), dp(14), dp(16), dp(14));
        pickScroll = new ScrollView(this);
        pickScroll.addView(pickList);
        picker.addView(pickScroll, lpw(-1, 0, 1));
        return picker;
    }
    /** Choose the app for a slot. after = what the user was trying to do, null = nothing. */
    void openPicker(int slot, Runnable after) {
        pickTitle.setText(tr("เลือกแอป" + SLOT[slot][0], "Choose " + SLOT[slot][1] + " app"));
        pickList.removeAllViews();
        String cur = Apps.get(this, slot);
        List<AppInfo> fit = new ArrayList<>(), rest = new ArrayList<>();
        for (AppInfo a : launchables())
            if (slot == Apps.MAP || !Logic.carApp(a.pkg)) (a.pkg.equals(cur) || Apps.fits(this, slot, a.pkg) ? fit : rest).add(a);
        pickHead(tr((fit.isEmpty() ? "ไม่พบแอป" : "แอป") + SLOT[slot][0] + "ในรถคันนี้", (fit.isEmpty() ? "No " + SLOT[slot][1] : SLOT_LABEL[slot][1]) + " apps in this car"));
        for (AppInfo a : fit) pickRow(slot, a, a.pkg.equals(cur), after);
        if (!rest.isEmpty()) pickHead(tr("แอปอื่น", "Other apps"));
        for (AppInfo a : rest) pickRow(slot, a, false, after);
        pickScroll.scrollTo(0, 0);
        pop(picker, true);
    }
    private void pickHead(String s) { pickList.addView(text(s, 19, pal.text2, Typeface.DEFAULT), m(lp(-1, -2), 2, pickList.getChildCount() == 0 ? 0 : 12, 0, 6)); }
    private void pickRow(int slot, AppInfo a, boolean on, Runnable after) {
        LinearLayout r = new LinearLayout(this), t = new LinearLayout(this);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(dp(18), 0, dp(18), 0);
        GradientDrawable g = shape(on ? (Pal.BRAND & 0xFFFFFF) | 0x2E000000 : 0, 12, false);
        if (on) g.setStroke(dp(2), Pal.BRAND);
        r.setBackground(btnBg(g, 12, false));
        ImageView ic = new ImageView(this);
        ic.setImageDrawable(freshIcon(a.pkg));
        r.addView(ic, lp(56, 56));
        t.setOrientation(LinearLayout.VERTICAL);
        TextView name = text(a.label, 22, pal.text, Typeface.DEFAULT);
        name.setEllipsize(TextUtils.TruncateAt.END);
        t.addView(name, lp(-1, -2));
        if (slot == Apps.MAP) {
            Intent i = getPackageManager().getLaunchIntentForPackage(a.pkg);
            t.addView(text(i == null || Apps.dockable(this, i) ? tr("แบ่งจอได้", "Works in split screen") : tr("แบ่งจอไม่ได้ · จะเปิดเต็มจอ", "No split screen · opens full screen"), 18, pal.text2, Typeface.DEFAULT), lp(-1, -2));
        }
        r.addView(t, m(lpw(0, -2, 1), 18, 0, 12, 0));
        if (on) r.addView(text(tr("✓ ใช้อยู่", "✓ In use"), 20, pal.dark ? 0xFF6EA4FF : Pal.BRAND, medium));
        r.setOnClickListener(x -> choose(slot, a.pkg, after));
        press(r);
        pickList.addView(r, lp(-1, 80));
    }
    private void choose(int slot, String pkg, Runnable after) {
        boolean same = pkg.equals(Apps.get(this, slot));
        Log.i(TAG, "default app " + slot + " -> " + pkg);
        Apps.set(this, slot, pkg);
        pop(picker, false);
        if (slot == Apps.MAP && !same) {
            if (split != null) {
                root.removeCallbacks(dockRun);
                split.mapChanged();
                root.postDelayed(dockRun, 500); // the old split has to be gone first
            }
            fillMapBox((FrameLayout) mapBox);
        }
        fillDefaults();
        renderMedia();
        if (after != null) after.run();
    }
    private static final class SimRow { Seg seg; TextView used; }
    /** One row per app that may get the SIM, map apps first. */
    private void fillSim() {
        simList.removeAllViews();
        simRows.clear();
        Set<String> maps = new HashSet<>();
        for (ResolveInfo ri : getPackageManager().queryIntentActivities(new Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=a")), 0))
            maps.add(ri.activityInfo.packageName);
        List<AppInfo> list = new ArrayList<>();
        for (AppInfo a : launchables()) if (SimNet.I.uid(a.pkg) > 0) list.add(a);
        Collections.sort(list, (x, y) -> Boolean.compare(maps.contains(y.pkg), maps.contains(x.pkg))); // stable: the rest stays A-Z
        for (AppInfo a : list) {
            LinearLayout r = new LinearLayout(this);
            r.setGravity(Gravity.CENTER_VERTICAL);
            ImageView ic = new ImageView(this);
            ic.setImageDrawable(freshIcon(a.pkg));
            r.addView(ic, lp(52, 52));
            LinearLayout t = new LinearLayout(this);
            t.setOrientation(LinearLayout.VERTICAL);
            TextView name = text(a.label, 22, pal.text, Typeface.DEFAULT);
            name.setEllipsize(TextUtils.TruncateAt.END);
            t.addView(name, lp(-1, -2));
            SimRow sr = new SimRow();
            sr.used = note();
            t.addView(sr.used, m(lp(-1, -2), 0, 2, 0, 0));
            if (Apps.MAPS_CAR.equals(a.pkg)) {
                TextView tip = note();
                tip.setText(tr("ตั้งแผนที่ออฟไลน์ใน Maps เป็น \"ด้วยตัวเอง\" เพื่อไม่ให้อัปเดตผ่านซิม", "In Maps, turn off automatic offline map updates so they do not use the SIM"));
                t.addView(tip, m(lp(-1, -2), 0, 2, 0, 0));
            }
            r.addView(t, m(lpw(0, -2, 1), 16, 0, 12, 0));
            sr.seg = new Seg(new String[] {tr("ปิด", "Off"), tr("เปิด", "On")}, (seg, i) -> SimNet.I.set(a.pkg, i == 1));
            sr.seg.setContentDescription(tr("เน็ตซิม ", "SIM data ") + a.label);
            r.addView(sr.seg, lp(180, 60));
            sr.used.setTag(maps.contains(a.pkg));
            simRows.put(a.pkg, sr);
            simList.addView(r, m(lp(-1, -2), 0, 10, 0, 10));
        }
        renderSim();
    }
    private TextView note() {
        TextView t = text("", 20, pal.text2, Typeface.DEFAULT);
        t.setSingleLine(false);
        return t;
    }
    private void openSettings(boolean on) {
        if (on) {
            if (editor.getVisibility() == View.VISIBLE) closeEditor();
            openModem(false);
            fillDefaults();
            fillSim();
            setScroll.scrollTo(0, 0);
            SimNet.I.refresh();
        }
        pop(settings, on);
    }
    private void renderSim() {
        SimNet n = SimNet.I;
        Set<String> on = n.apps();
        long sum = 0;
        for (Map.Entry<String, SimRow> e : simRows.entrySet()) {
            Long b = n.bytes.get(e.getKey());
            if (b != null) sum += b;
            e.getValue().seg.select(on.contains(e.getKey()) ? 1 : 0, true);
            e.getValue().used.setText((Boolean.TRUE.equals(e.getValue().used.getTag()) ? tr("แนะนำ · ", "Recommended · ") : "") + tr("เดือนนี้รับ ", "This month: ") + Logic.fmtMb(b == null ? -1 : b));
        }
        simUsed.setText(rich(tr("เดือนนี้รับรวม ", "This month: "), Logic.fmtMb(n.bytes.isEmpty() ? -1 : sum), ""));
        simState.setText(n.state == SimNet.BUSY ? tr("กำลังบันทึก…", "Saving…")
                : n.state == SimNet.ERROR ? tr("ไม่สำเร็จ: ", "Failed: ") + tr(n.error)
                : n.state == SimNet.ON ? tr("เปิดให้ " + on.size() + " แอป · ถ้าต่อ Wi-Fi จะใช้ Wi-Fi ก่อน", "On for " + on.size() + (on.size() == 1 ? " app" : " apps") + " · Wi-Fi comes first when connected")
                : on.isEmpty() ? tr("ปิดอยู่ · ทุกแอปใช้เน็ตได้เฉพาะ Wi-Fi", "Off · apps can only use Wi-Fi") : tr("รอเครือข่ายของรถ…", "Waiting for the car's network…"));
        simState.setTextColor(n.state == SimNet.ON ? pal.greenText : n.state == SimNet.OFF ? pal.text2 : pal.text);
    }
    // ---------- car SIM details (overlay the side column) ----------
    private static final String[][] MODEM_ROWS = {{"ผู้ให้บริการ", "Operator"}, {"ซิม", "SIM"}, {"เครือข่าย", "Network"}, {"IP ในเครือข่าย", "IP in the network"}, {"เบอร์ซิม", "SIM phone number"},
            {"เลขซิม (ICCID)", "SIM number (ICCID)"}, {"IMEI", "IMEI"}, {"ฮาร์ดแวร์", "Hardware"}, {"ซอฟต์แวร์", "Software"}, {"ซอฟต์แวร์ MCU", "MCU software"}};
    private static final int ID_FROM = 4, ID_TO = 7; // rows that identify the SIM: hidden until tapped
    private LinearLayout modemPage, modemBar;
    private SignalView modemBars;
    private TextView modemNet, modemState, modemDbm, modemCsq;
    private final TextView[] modemVal = new TextView[MODEM_ROWS.length];
    private final boolean[] idShown = new boolean[MODEM_ROWS.length];
    private Modem modem = new Modem();
    private boolean modemBusy;
    private View buildModem() {
        modemPage = new LinearLayout(this);
        modemPage.setOrientation(LinearLayout.VERTICAL);
        modemPage.setPadding(0, dp(4), 0, 0);
        modemPage.setBackgroundColor(pal.page);
        modemPage.setClickable(true);
        modemPage.setVisibility(View.GONE);
        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.addView(text(tr("เน็ตซิมรถ", "Car SIM"), 26, pal.text, medium), lpw(0, -2, 1));
        head.addView(doneBtn(() -> openModem(false)), lp(-2, 56));
        modemPage.addView(head, m(lp(-1, -2), 0, 0, 0, 14));
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        ScrollView sc = new ScrollView(this);
        sc.addView(list);
        modemPage.addView(sc, lpw(-1, 0, 1));

        LinearLayout top = settingCard(), row = new LinearLayout(this), right = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.addView(modemBars = new SignalView(this, pal, false), lp(51, 44));
        row.addView(modemNet = text("", 40, pal.text, numBold), m(lp(-2, -2), 18, 0, 0, 0));
        row.addView(modemState = text("", 24, pal.text, Typeface.DEFAULT), m(lpw(0, -2, 1), 16, 0, 12, 0));
        right.setOrientation(LinearLayout.VERTICAL);
        right.setGravity(Gravity.RIGHT);
        right.addView(modemDbm = text("", 26, pal.text, medium), lp(-2, -2));
        right.addView(modemCsq = text("", 17, pal.text2, Typeface.DEFAULT), lp(-2, -2));
        row.addView(right, lp(-2, -2));
        top.addView(row, lp(-1, -2));
        top.addView(modemBar = bar(10, Pal.GREEN), m(lp(-1, 10), 0, 14, 0, 0));
        list.addView(top, m(lp(-1, -2), 0, 0, 0, 14));

        LinearLayout net = settingCard(), box = settingCard();
        for (LinearLayout card : new LinearLayout[] {net, box}) card.setPadding(dp(24), dp(12), dp(24), dp(12));
        for (int i = 0; i < MODEM_ROWS.length; i++) {
            final int k = i;
            LinearLayout r = new LinearLayout(this);
            r.setGravity(Gravity.CENTER_VERTICAL);
            r.addView(text(tr(MODEM_ROWS[i]), 20, pal.text2, Typeface.DEFAULT), lpw(0, -2, 1));
            r.addView(modemVal[i] = text("", 20, pal.text, medium), lp(-2, -2));
            boolean id = i >= ID_FROM && i < ID_TO;
            if (id) {
                r.setOnClickListener(x -> { idShown[k] = !idShown[k]; renderModem(); });
                press(r);
            }
            (i < ID_FROM ? net : box).addView(r, lp(-1, id ? 56 : 42));
        }
        list.addView(net, m(lp(-1, -2), 0, 0, 0, 14));
        list.addView(box, m(lp(-1, -2), 0, 0, 0, 14));
        LinearLayout apps = new LinearLayout(this);
        apps.setGravity(Gravity.CENTER_VERTICAL);
        apps.setPadding(dp(24), 0, dp(24), 0);
        apps.setBackground(btnBg(pal.card, 16));
        apps.addView(text(tr("แอปที่ใช้เน็ตซิมได้", "Apps on the car's SIM"), 20, pal.text, medium), lpw(0, -2, 1));
        apps.addView(icon(R.drawable.ic_chevron, 22, pal.text2), lp(22, 22));
        apps.setOnClickListener(x -> { openSettings(true); setScroll.post(() -> setScroll.scrollTo(0, simCard.getTop())); });
        press(apps);
        list.addView(apps, lp(-1, 64));
        renderModem();
        return modemPage;
    }
    private void openModem(boolean on) {
        if (on) {
            java.util.Arrays.fill(idShown, false);
            renderModem();
            readModem();
        }
        if (on || modemPage.getVisibility() == View.VISIBLE) pop(modemPage, on);
    }
    private void readModem() {
        renderModem();
        if (modemBusy) return;
        modemBusy = true;
        new Thread(() -> {
            Modem r = sim ? Modem.sim() : Modem.read();
            root.post(() -> { modemBusy = false; modem = r; renderModem(); });
        }, TAG + "-modem").start();
    }
    private void renderModem() {
        int level = signals == null ? -1 : signals.cell;
        modemBars.setLevel(level);
        modemNet.setText(Logic.netName(signals == null ? "" : signals.net));
        modemState.setText(Logic.cellText(level));
        boolean live = level >= 0 && modem.csq >= 0 && modem.csq <= 31; // no news from the car: the last strength is old
        modemDbm.setText(Logic.dbm(live ? modem.csq : -1));
        modemCsq.setText(live ? tr("ระดับ ", "Level ") + modem.csq + tr(" จาก 31", " of 31") : modem.ok ? "" : tr("อ่านจากโมดูลไม่ได้", "Could not read the module"));
        setBar(modemBar, live ? modem.csq * 100f / 31 : 0);
        String[] v = {Logic.operator(modem.operator), !modem.ok ? "--" : modem.simReady ? tr("พร้อมใช้", "Ready") : tr("ไม่พร้อม", "Not ready"), !modem.ok ? "--" : modem.online ? tr("ใช้ได้", "Online") : tr("ใช้ไม่ได้", "Offline"),
                modem.ip, modem.phone, modem.iccid, modem.imei, modem.hw, modem.sw, modem.mcu};
        for (int i = 0; i < v.length; i++) {
            String s = Logic.orDash(v[i]);
            if (i < ID_FROM || i >= ID_TO || "--".equals(s)) modemVal[i].setText(s);
            else {
                String act = idShown[i] ? tr("ซ่อน", "Hide") : tr("ดู", "Show");
                SpannableStringBuilder b = new SpannableStringBuilder(idShown[i] ? s : "•••• ••••").append("   ").append(act);
                b.setSpan(new android.text.style.ForegroundColorSpan(pal.dark ? 0xFF6EA4FF : Pal.BRAND), b.length() - act.length(), b.length(), 0);
                modemVal[i].setText(b);
            }
        }
    }

    private View buildEditor() {
        editor = new LinearLayout(this);
        editor.setOrientation(LinearLayout.VERTICAL);
        editor.setPadding(0, dp(4), 0, 0);
        editor.setBackgroundColor(pal.page);
        editor.setClickable(true);
        editor.setVisibility(View.GONE);
        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout titles = new LinearLayout(this);
        titles.setOrientation(LinearLayout.VERTICAL);
        titles.addView(text(tr("เลือกแอปโปรด", "Choose favorites"), 26, pal.text, medium), lp(-2, -2));
        edCount = text("", 20, pal.text2, Typeface.DEFAULT);
        edCount.setEllipsize(TextUtils.TruncateAt.END);
        titles.addView(edCount, m(lp(-2, -2), 0, 4, 0, 0));
        head.addView(titles, m(lpw(0, -2, 1), 0, 0, 12, 0));
        head.addView(doneBtn(this::closeEditor), lp(-2, 56));
        editor.addView(head, m(lp(-1, -2), 0, 0, 0, 14));

        GridView grid = new GridView(this);
        grid.setNumColumns(4);
        grid.setHorizontalSpacing(dp(12));
        grid.setVerticalSpacing(dp(12));
        grid.setSelector(new ColorDrawable(0));
        edAdapter = new BaseAdapter() {
            @Override public int getCount() { return allApps == null ? 0 : allApps.size(); }
            @Override public Object getItem(int i) { return allApps.get(i); }
            @Override public long getItemId(int i) { return i; }
            @Override public boolean areAllItemsEnabled() { return false; }
            @Override public boolean isEnabled(int i) { return favs.size() < MAX_FAV || favs.contains(allApps.get(i).pkg); }
            @Override public View getView(int i, View cv, ViewGroup parent) { return edCell(allApps.get(i), cv); }
        };
        grid.setAdapter(edAdapter);
        grid.setOnItemClickListener((p, v, i, id) -> {
            String pkg = allApps.get(i).pkg;
            if (!favs.remove(pkg)) { if (favs.size() >= MAX_FAV) return; favs.add(pkg); }
            saveFavs();
            renderFav();
            updateEdCount();
            edAdapter.notifyDataSetChanged();
        });
        editor.addView(grid, lpw(-1, 0, 1));
        return editor;
    }
    private static final class Cell { FrameLayout root; ImageView icon; TextView label, badge; GradientDrawable bg; }
    private View edCell(AppInfo a, View cv) {
        Cell c;
        if (cv != null && cv.getTag() instanceof Cell) c = (Cell) cv.getTag();
        else {
            c = new Cell();
            c.root = new FrameLayout(this);
            c.bg = shape(pal.card, 16, false);
            c.root.setBackground(c.bg);
            LinearLayout in = new LinearLayout(this);
            in.setOrientation(LinearLayout.VERTICAL);
            in.setGravity(Gravity.CENTER_HORIZONTAL);
            in.setPadding(dp(4), dp(16), dp(4), dp(14));
            c.icon = appIcon(null);
            c.label = appLabel("", pal.text);
            in.addView(c.icon, lp(80, 80));
            in.addView(c.label, m(lp(-1, -2), 0, 10, 0, 0));
            c.root.addView(in, new FrameLayout.LayoutParams(-1, -2));
            c.badge = text("", 18, Pal.ON_BRAND, Typeface.DEFAULT_BOLD);
            c.badge.setGravity(Gravity.CENTER);
            c.badge.setBackground(shape(Pal.BRAND, 0, true));
            FrameLayout.LayoutParams bp = new FrameLayout.LayoutParams(dp(30), dp(30), Gravity.TOP | Gravity.RIGHT);
            bp.setMargins(0, dp(8), dp(10), 0);
            c.root.addView(c.badge, bp);
            c.root.setTag(c);
        }
        int n = favs.indexOf(a.pkg) + 1;
        c.icon.setImageDrawable(freshIcon(a.pkg));
        c.label.setText(a.label);
        c.badge.setText(n > 0 ? String.valueOf(n) : "");
        c.badge.setVisibility(n > 0 ? View.VISIBLE : View.GONE);
        c.bg.setStroke(n > 0 ? dp(2) : 0, Pal.BRAND);
        c.root.setAlpha(n == 0 && favs.size() >= MAX_FAV ? 0.35f : 1f);
        return c.root;
    }
    private void updateEdCount() { edCount.setText(tr("เลือกแล้ว ", "Selected ") + favs.size() + "/" + MAX_FAV + tr(" · ตัวเลขคือลำดับ · แตะอีกครั้งเพื่อเอาออก", " · in this order · tap to remove")); }
    private void openEditor(boolean animate) {
        updateEdCount();
        edAdapter.notifyDataSetChanged();
        if (animate) pop(editor, true);
        else editor.setVisibility(View.VISIBLE);
    }
    private void closeEditor() {
        pop(editor, false);
        iconCache.clear();
    }

    // ---------- sheets over media + favourites ----------
    private LinearLayout sheet(String title) {
        final LinearLayout s = new LinearLayout(this);
        s.setOrientation(LinearLayout.VERTICAL);
        s.setPadding(dp(24), dp(12), dp(24), 0);
        s.setBackground(shape(pal.card, 16, false));
        s.setClickable(true); // views underneath get no taps while open
        s.setVisibility(View.GONE);
        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView h = text(title, 26, pal.text, medium);
        h.setEllipsize(TextUtils.TruncateAt.END);
        head.addView(h, m(lpw(0, -2, 1), 0, 0, 12, 0));
        head.addView(pill(tr("ปิด", "Close"), () -> pop(s, false)), lp(-2, 52));
        s.addView(head, m(lp(-1, -2), 0, 0, 0, 2));
        return s;
    }
    private View buildSourceSheet() {
        srcSheet = sheet(tr("เลือกแหล่งเสียง", "Choose source"));
        int[] ics = {R.drawable.ic_radio, R.drawable.ic_bluetooth, R.drawable.ic_usb, R.drawable.ic_ytm, R.drawable.ic_yt};
        for (int i = 0; i < SRC_KEYS.length; i++) {
            final String k = SRC_KEYS[i];
            Opt o = new Opt();
            o.row = new LinearLayout(this);
            o.row.setGravity(Gravity.CENTER_VERTICAL);
            o.row.setPadding(dp(20), 0, dp(20), 0);
            o.ic = icon(ics[i], 30, pal.text);
            o.row.addView(o.ic);
            o.t = text(Logic.label(k), 22, pal.text, Typeface.DEFAULT);
            o.t.setSingleLine(false);
            o.t.setMaxLines(2);
            o.row.addView(o.t, m(lpw(0, -2, 1), 16, 0, 0, 0));
            o.row.setOnClickListener(x -> {
                pop(srcSheet, false);
                if (hub != null) hub.pick(k);
            });
            press(o.row);
            opts.put(k, o);
            srcSheet.addView(o.row, m(lp(-1, 76), 0, 6, 0, 0));
        }
        for (int k = 0; k < 2; k++) { // CarPlay / Android Auto rows: only while connected
            final int kk = k;
            LinearLayout row = new LinearLayout(this);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(20), 0, dp(20), 0);
            row.setBackground(btnBg(pal.group, 12));
            ImageView iv = new ImageView(this);
            Drawable ci = freshIcon(CP_PKG[k]);
            iv.setImageDrawable(ci != null ? ci : getPackageManager().getDefaultActivityIcon());
            row.addView(iv, lp(30, 30));
            row.addView(text(CP_LABEL[k].replace('\n', ' '), 22, pal.text, Typeface.DEFAULT), m(lpw(0, -2, 1), 16, 0, 0, 0));
            row.setOnClickListener(x -> {
                pop(srcSheet, false);
                openCp(kk);
            });
            press(row);
            row.setVisibility(cpOn[k] ? View.VISIBLE : View.GONE);
            cpRow[k] = row;
            srcSheet.addView(row, m(lp(-1, 76), 0, 6, 0, 0));
        }
        fitSources();
        return srcSheet;
    }

    /** Six or more rows (five sources + CarPlay / Android Auto) only fit the card when lower. */
    private void fitSources() {
        if (srcSheet == null) return;
        int n = opts.size() + (cpOn[0] ? 1 : 0) + (cpOn[1] ? 1 : 0);
        for (int i = 1; i < srcSheet.getChildCount(); i++) { // 0 = heading
            View row = srcSheet.getChildAt(i);
            row.getLayoutParams().height = dp(n > 6 ? 54 : n > 5 ? 64 : 76);
            row.requestLayout();
        }
    }

    private static final class QRow { TextView num, title, sub; GradientDrawable bg; }
    private View buildQueue() {
        queueSheet = sheet(tr("คิวเพลง", "Queue"));
        queueHead = (TextView) ((LinearLayout) queueSheet.getChildAt(0)).getChildAt(0);
        queueList = new ListView(this);
        queueList.setDivider(null);
        queueList.setDividerHeight(dp(6));
        queueList.setSelector(new ColorDrawable(0));
        queueList.setPadding(0, dp(6), 0, dp(8));
        queueList.setClipToPadding(false);
        queueAdapter = new BaseAdapter() {
            @Override public int getCount() { return qItems.size(); }
            @Override public Object getItem(int i) { return qItems.get(i); }
            @Override public long getItemId(int i) { return qItems.get(i).getQueueId(); }
            @Override public View getView(int i, View cv, ViewGroup parent) { return queueRow(i, qItems.get(i), cv); }
        };
        queueList.setAdapter(queueAdapter);
        queueList.setOnItemClickListener((p, v, i, id) -> {
            pop(queueSheet, false);
            int now = Logic.indexOfId(ids(qItems), qActive);
            if (now >= 0 && i != now) lastDir = i > now ? 1 : -1;
            if (hub != null) hub.skipTo(id);
        });
        queueSheet.addView(queueList, lpw(-1, 0, 1));
        return queueSheet;
    }
    private View queueRow(int pos, MediaSession.QueueItem item, View cv) {
        QRow r;
        if (cv == null) {
            r = new QRow();
            LinearLayout row = new LinearLayout(this);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(20), 0, dp(20), 0);
            row.setLayoutParams(new AbsListView.LayoutParams(-1, dp(76)));
            r.bg = shape(pal.group, 12, false);
            row.setBackground(btnBg(r.bg, 12, false));
            r.num = text("", 20, pal.text2, numMed);
            r.num.setGravity(Gravity.CENTER);
            row.addView(r.num, lp(28, -2));
            LinearLayout col = new LinearLayout(this);
            col.setOrientation(LinearLayout.VERTICAL);
            r.title = text("", 22, pal.text, Typeface.DEFAULT);
            r.title.setEllipsize(TextUtils.TruncateAt.END);
            r.sub = text("", 20, pal.text2, Typeface.DEFAULT);
            r.sub.setEllipsize(TextUtils.TruncateAt.END);
            col.addView(r.title, lp(-1, -2));
            col.addView(r.sub, lp(-1, -2));
            row.addView(col, m(lpw(0, -2, 1), 16, 0, 0, 0));
            row.setTag(r);
            cv = row;
        } else r = (QRow) cv.getTag();
        boolean on = item.getQueueId() == qActive;
        CharSequence t = item.getDescription().getTitle(), s = item.getDescription().getSubtitle();
        r.num.setText(String.valueOf(pos + 1));
        r.title.setText(t != null ? t : "--");
        r.sub.setText(s);
        r.sub.setVisibility(TextUtils.isEmpty(s) ? View.GONE : View.VISIBLE);
        r.bg.setColor(on ? Pal.BRAND : pal.group);
        r.num.setTextColor(on ? Pal.ON_BRAND : pal.text2);
        r.title.setTextColor(on ? Pal.ON_BRAND : pal.text);
        r.sub.setTextColor(on ? Pal.ON_BRAND : pal.text2);
        return cv;
    }
    private static long[] ids(List<MediaSession.QueueItem> q) {
        long[] ids = new long[q.size()];
        for (int i = 0; i < ids.length; i++) ids[i] = q.get(i).getQueueId();
        return ids;
    }
    /** Button visibility (hidden for FM / empty queue); the list is only refreshed while the sheet is open. */
    private void renderQueue(String k) {
        List<MediaSession.QueueItem> q = hub.queue();
        boolean show = !q.isEmpty() && !"fm".equals(k);
        qBtn.setVisibility(show ? View.VISIBLE : View.GONE);
        if (!show) pop(queueSheet, false);
        else if (queueSheet.getVisibility() == View.VISIBLE) fillQueue(q);
    }
    private void fillQueue(List<MediaSession.QueueItem> q) {
        qItems = q;
        qActive = hub.activeQueueId();
        CharSequence t = hub.queueTitle();
        queueHead.setText(TextUtils.isEmpty(t) ? tr("คิวเพลง", "Queue") : t);
        queueAdapter.notifyDataSetChanged();
    }
    private void openQueue() {
        if (hub == null) return;
        List<MediaSession.QueueItem> q = hub.queue();
        if (q.isEmpty()) return;
        fillQueue(q);
        pop(queueSheet, true);
        queueList.setSelection(Math.max(0, Logic.indexOfId(ids(q), qActive)));
    }
    @Override public void onBackPressed() {
        if (picker != null && picker.getVisibility() == View.VISIBLE) pop(picker, false);
        else if (modemPage != null && modemPage.getVisibility() == View.VISIBLE) openModem(false);
        else if (settings != null && settings.getVisibility() == View.VISIBLE) openSettings(false);
        else if (editor != null && editor.getVisibility() == View.VISIBLE) closeEditor();
        else if (queueSheet != null && queueSheet.getVisibility() == View.VISIBLE) pop(queueSheet, false);
        else if (srcSheet != null && srcSheet.getVisibility() == View.VISIBLE) pop(srcSheet, false);
        else super.onBackPressed();
    }

    // ---------- media card (compact, follows the active source) ----------
    private View buildMedia() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(24), dp(16), dp(24), dp(16));
        card.setMinimumHeight(dp(244));
        card.setBackground(shape(pal.card, 16, false));

        // header: source picker | queue (icon) + open app
        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout pick = new LinearLayout(this);
        pick.setGravity(Gravity.CENTER_VERTICAL);
        pick.setPadding(dp(16), 0, dp(18), 0);
        pick.setBackground(btnBg(pal.group, 12));
        pickIcon = icon(R.drawable.ic_music, 26, pal.text);
        pickLabel = text("", 22, pal.text, Typeface.DEFAULT);
        pickLabel.setMaxWidth(dp(240)); // any app's name may land here
        pickLabel.setEllipsize(TextUtils.TruncateAt.END);
        pick.addView(pickIcon);
        pick.addView(pickLabel, m(lp(-2, -2), 10, 0, 10, 0));
        pick.addView(icon(R.drawable.ic_caret, 22, pal.text2));
        pick.setContentDescription(tr("เลือกแหล่งเสียง", "Choose source"));
        pick.setOnClickListener(x -> pop(srcSheet, true));
        press(pick);
        head.addView(pick, lp(-2, 56));
        head.addView(new View(this), lpw(0, 0, 1));
        FrameLayout queue = new FrameLayout(this);
        queue.setBackground(btnBg(pal.group, 12));
        queue.addView(icon(R.drawable.ic_queue, 28, pal.text), new FrameLayout.LayoutParams(dp(28), dp(28), Gravity.CENTER));
        queue.setContentDescription(tr("คิวเพลง", "Queue"));
        queue.setOnClickListener(x -> openQueue());
        queue.setVisibility(View.GONE);
        press(queue);
        qBtn = queue;
        head.addView(queue, m(lp(76, 52), 0, 0, 10, 0));
        LinearLayout open = pill(tr("เปิดแอป", "Open app"), () -> { if (hub != null) hub.openCurrent(); });
        open.addView(icon(R.drawable.ic_chevron, 22, pal.text2), m(lp(22, 22), 6, 0, 0, 0));
        open.setContentDescription(tr("เปิดแอปของแหล่งเสียงนี้", "Open this source's app"));
        head.addView(open, lp(-2, 52));
        card.addView(head, lp(-1, -2));

        // art + track + transport on one row
        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        art = new FrameLayout(this);
        art.setClipToOutline(true);
        final int r12 = dp(12);
        art.setOutlineProvider(new ViewOutlineProvider() {
            @Override public void getOutline(View vw, Outline o) { o.setRoundRect(0, 0, vw.getWidth(), vw.getHeight(), r12); }
        });
        artImg = new ImageView(this);
        artImg.setScaleType(ImageView.ScaleType.CENTER_CROP);
        art.addView(artImg, new FrameLayout.LayoutParams(-1, -1));
        artIcon = icon(R.drawable.ic_music, 40, Pal.ART_ICON);
        art.addView(artIcon, new FrameLayout.LayoutParams(dp(40), dp(40), Gravity.CENTER));
        top.addView(art, lp(96, 96));
        LinearLayout track = new LinearLayout(this);
        track.setOrientation(LinearLayout.VERTICAL);
        titleTv = style(new TitleView(this), "--", 26, pal.text, medium);
        titleTv.setEllipsize(TextUtils.TruncateAt.END);
        subTv = text("--", 20, pal.text2, Typeface.DEFAULT);
        subTv.setEllipsize(TextUtils.TruncateAt.END);
        track.addView(titleTv, lp(-1, -2));
        track.addView(subTv, m(lp(-1, -2), 0, 4, 0, 0));
        trackBox = track;
        top.addView(track, m(lpw(0, -2, 1), 16, 0, 8, 0));
        top.addView(transport(R.drawable.ic_prev, false, tr("ก่อนหน้า", "Previous"), () -> { lastDir = -1; if (hub != null) hub.prev(); }), m(lp(72, 76), 0, 0, 4, 0));
        btnPlay = transport(R.drawable.ic_play, true, tr("เล่น/หยุด", "Play/pause"), () -> { if (hub != null) hub.playPause(); });
        top.addView(btnPlay, m(lp(80, 80), 0, 0, 4, 0));
        top.addView(transport(R.drawable.ic_next, false, tr("ถัดไป", "Next"), () -> { lastDir = 1; if (hub != null) hub.next(); }), lp(72, 76));
        card.addView(top, m(lp(-1, -2), 0, 10, 0, 0));

        // progress
        progress = new LinearLayout(this);
        progress.setOrientation(LinearLayout.VERTICAL);
        progBar = bar(6, Pal.BRAND);
        progress.addView(progBar, lp(-1, 6));
        LinearLayout times = new LinearLayout(this);
        timeL = text("0:00", 18, pal.text2, numMed);
        timeR = text("0:00", 18, pal.text2, numMed);
        times.addView(timeL, lpw(0, -2, 1));
        times.addView(timeR, lp(-2, -2));
        progress.addView(times, m(lp(-1, -2), 0, 4, 0, 0));
        card.addView(progress, m(lp(-1, -2), 0, 10, 0, 0));
        return card;
    }
    private ImageView transport(int res, boolean primary, String desc, Runnable r) {
        ImageView v = new ImageView(this);
        v.setImageResource(res);
        v.setColorFilter(primary ? Pal.ON_BRAND : pal.text);
        int pad = dp(primary ? 22 : 18); // 36 icon in the 80 play / 72x76 skip buttons
        v.setPadding(pad, pad, pad, pad);
        v.setBackground(btnBg(shape(primary ? Pal.BRAND : 0, 0, true), 0, true));
        v.setContentDescription(desc);
        v.setOnClickListener(x -> r.run());
        press(v);
        return v;
    }

    // ---------- render ----------
    private void renderVehicle() {
        if (socNum == null) return;
        rollNum(socNum, soc >= 0 ? String.format(java.util.Locale.US, "%.1f", soc) : "--"); // as the Flyme status bar: 67.2, not rounded to 67
        setBar(socBar, soc >= 0 ? soc : 0);
        rangeTv.setText(rich("", range > 0 ? String.valueOf(range) : "--", tr(" กม.", " km")));
        Logic.Charge c = soc >= 100f ? null : live.charge; // full: the car's charging numbers stand still
        chgCol.setVisibility(c != null ? View.VISIBLE : View.GONE);
        sigCol.setVisibility(c != null ? View.GONE : View.VISIBLE);
        if (c != null) {
            rollNum(powNum, Logic.chargeValue(c));
            powUnit.setText(c.showAmps() ? "A" : "kW");
            powLbl.setText(Logic.chargeDetail(c));
            roll(powState, c.dc ? tr("ชาร์จ DC", "DC") : tr("ชาร์จ AC", "AC"), true);
            setBar(powBar, c.fraction() * 100);
            powMax.setText(Logic.chargeMax(c));
            fullIn.setText(Logic.chargeLeft(c.fullMin));
            fullIn.setVisibility(c.fullMin > 0 ? View.VISIBLE : View.INVISIBLE); // keeps both bars aligned
        } else {
            fullIn.setVisibility(View.GONE);
        }
        rollNum(spdTv, Float.isNaN(live.speed) ? "--" : String.valueOf(Math.round(Math.abs(live.speed))));
        setGear(live.gear);
        // real build: selection only when the car reports a value; SIM: local state
        segMode.select(sim ? simMode : live.mode, true);
        segRegen.select(sim ? simRegen : live.regen, true);
    }

    private static int mediaIcon(String k) {
        switch (k) {
            case "fm":
            case "am":
            case "dab": return R.drawable.ic_radio;
            case "bt": return R.drawable.ic_bluetooth;
            case "usb": return R.drawable.ic_usb;
            case "ytm": return R.drawable.ic_ytm;
            case "yt": return R.drawable.ic_yt;
            case "aa":
            case "cp": return R.drawable.ic_phone;
            default: return R.drawable.ic_music;
        }
    }
    /** Radio: big frequency (LynkcoDisplay bold 48 + unit 20); else normal title. */
    private void renderTitle(String title) {
        if (hub.radio()) {
            String unit = hub.freqUnit();
            SpannableStringBuilder b = new SpannableStringBuilder(title);
            int s = b.length();
            if (!unit.isEmpty()) {
                b.append(' ').append(unit);
                b.setSpan(new AbsoluteSizeSpan(20, true), s, b.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                b.setSpan(new ForegroundColorSpan(pal.text2), s, b.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
            titleTv.setTypeface(numBold);
            titleTv.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 48);
            titleTv.setText(b);
        } else {
            titleTv.setTypeface(medium);
            titleTv.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 26);
            titleTv.setText(title);
        }
    }
    private void renderMedia() {
        if (hub == null || titleTv == null) return;
        try {
            String k = hub.source();
            renderQueue(k);
            pickIcon.setImageResource(mediaIcon(k));
            String p = "other".equals(k) ? hub.pkg() : null;
            if (p != null && !p.equals(otherPkg)) { otherPkg = p; otherName = Apps.userApp(this, p) ? Apps.nameOf(this, p) : Logic.label(k); }
            pickLabel.setText(p != null ? otherName : Logic.label(k));
            String title = hub.title();
            Bitmap bm = hub.art();
            Object[] now = {k, pickLabel.getText().toString(), title, hub.subtitle(), hub.playing(), bm, hub.radio(), hub.freqUnit(),
                    Logic.musicName, Logic.videoName, MediaHub.appFor("ytm"), MediaHub.appFor("yt")};
            if (Arrays.equals(now, shownMedia)) { renderProgress(); return; } // players report every second: only the time moved
            shownMedia = now;
            if (lastTitle != null && !lastTitle.equals(title)) {
                slideIn(trackBox, lastDir);
                slideIn(art, lastDir);
                lastDir = 1;
            }
            lastTitle = title;
            renderTitle(title);
            titleTv.setPlaying(hub.playing());
            subTv.setText(hub.subtitle());
            artImg.setImageBitmap(bm);
            boolean rad = "fm".equals(k) || "am".equals(k) || "dab".equals(k);
            boolean btUsb = "bt".equals(k) || "usb".equals(k);
            if (bm != null) {
                art.setBackground(null);
                artIcon.setVisibility(View.GONE);
            } else {
                GradientDrawable g = new GradientDrawable();
                if (rad || btUsb) {
                    g.setOrientation(GradientDrawable.Orientation.TL_BR);
                    g.setColors(rad ? Pal.ART_RADIO : Pal.ART_BT);
                } else {
                    g.setGradientType(GradientDrawable.RADIAL_GRADIENT);
                    g.setGradientCenter(0.3f, 0.25f);
                    g.setGradientRadius(dp(100));
                    g.setColors(Pal.ART_OTHER);
                }
                art.setBackground(g);
                artIcon.setImageResource(mediaIcon(k));
                artIcon.setVisibility(rad || btUsb ? View.VISIBLE : View.GONE);
            }
            btnPlay.setImageResource(hub.playing() ? R.drawable.ic_pause : R.drawable.ic_play);
            for (Map.Entry<String, Opt> e : opts.entrySet()) {
                boolean on = e.getKey().equals(k);
                Opt o = e.getValue();
                o.row.setBackground(btnBg(on ? Pal.BRAND : pal.group, 12));
                o.ic.setColorFilter(on ? Pal.ON_BRAND : pal.text);
                SpannableStringBuilder sb = new SpannableStringBuilder(Logic.label(e.getKey()));
                if (on) {
                    int s = sb.length();
                    sb.append(tr("\nกำลังเล่น", "\nPlaying"));
                    sb.setSpan(new AbsoluteSizeSpan(20, true), s, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                } else if (MediaHub.appFor(e.getKey()) == null) {
                    int s = sb.length();
                    sb.append(tr("\nไม่พบแอป · แตะเพื่อเลือก", "\nNo app · tap to choose"));
                    sb.setSpan(new AbsoluteSizeSpan(20, true), s, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                }
                o.t.setText(sb);
                o.t.setTextColor(on ? Pal.ON_BRAND : pal.text);
            }
            for (int i = 0; i < 2; i++) { // CarPlay / Android Auto rows
                if (cpRow[i] == null) continue;
                boolean on = (i == 0 ? "cp" : "aa").equals(k);
                cpRow[i].setBackground(btnBg(on ? Pal.BRAND : pal.group, 12));
                TextView t = (TextView) cpRow[i].getChildAt(1);
                t.setText(CP_LABEL[i].replace('\n', ' ') + (on ? tr(" · กำลังเล่น", " · playing") : ""));
                t.setTextColor(on ? Pal.ON_BRAND : pal.text);
            }
            renderProgress();
        } catch (Throwable t) {
            Log.w(TAG, "renderMedia", t);
        }
    }
    private void renderProgress() {
        long dur = hub.duration();
        boolean show = dur > 0 && !hub.radio() && !"fm".equals(hub.source());
        progress.setVisibility(show ? View.VISIBLE : View.INVISIBLE);
        if (!show) return;
        long pos = hub.position();
        setBar(progBar, 100f * pos / dur);
        timeL.setText(Logic.fmtTime(pos));
        timeR.setText(Logic.fmtTime(dur));
    }

    // ---------- lifecycle ----------
    @Override protected void onStart() {
        super.onStart();
        leaving = false;
        Apps.sync(this); // apps may have come or gone while we were away
        fillMapBox((FrameLayout) mapBox);
        SimNet.I.onChange = this::renderSim;
        renderSim();
        if (signals == null) signals = new Signals(this, this::renderSignals);
        signals.start();
        renderSignals();
        if (split != null) {
            split.noteStart();
            root.postDelayed(dockRun, 300); // also when disabled: dock() cleans up a leftover split
        }
        try {
            veh = new VehicleProps(this, sim, new VehicleProps.Cb() {
                @Override public void onProp(int id, Number val) {
                    try {
                        if (id == VehicleProps.SOC) { float s = Logic.socPercent(val.floatValue()); if (s >= 0) soc = s; }
                        else if (id == VehicleProps.RANGE) { if (val.intValue() > 0) range = val.intValue(); }
                        renderVehicle();
                    } catch (Throwable t) { Log.w(TAG, "vehicle cb", t); }
                }
                @Override public void onLive(Logic.Live l) {
                    live = l;
                    try { renderVehicle(); } catch (Throwable t) { Log.w(TAG, "vehicle cb", t); }
                }
            });
            veh.start();
        } catch (Throwable t) { Log.w(TAG, "veh start", t); }
        try {
            hub = new MediaHub(this, sim, new MediaHub.Listener() {
                @Override public void onChanged() { renderMedia(); }
                @Override public void onTick() { try { renderProgress(); } catch (Throwable t) { Log.w(TAG, "tick", t); } }
            });
            hub.start();
        } catch (Throwable t) { Log.w(TAG, "hub start", t); }
        if (!sim) {
            queryCp(0);
            queryCp(1);
        }
    }

    private final Runnable dockRun = () -> { if (split != null) split.dock(); };
    // Still pending = onStop never ran: if we still have focus the launch showed nothing, so put
    // the split back. Without focus something is on top, so keep `leaving` set.
    private final Runnable redock = () -> {
        if (split == null || split.disabled() || !hasWindowFocus()) return;
        leaving = false;
        dockRun.run();
    };

    // HOME while docked: the system drops the split but only pauses/resumes us (no onStop/onStart)
    private final Runnable recheck = new Runnable() {
        @Override public void run() {
            if (split == null || leaving) return;
            if (split.recheck()) root.postDelayed(this, 300);
            else styleRail(); // the pane may have changed without us
        }
    };
    /** Off switch for the YouTube Music bridge: adb shell am start --activity-single-top -n com.ex2.launcher/.LauncherActivity --ez ytm_bridge false */
    private void bridgeSwitch(Intent i) {
        if (i == null || !i.hasExtra(YtmBridge.PREF)) return;
        YtmBridge.I.setEnabled(this, i.getBooleanExtra(YtmBridge.PREF, true));
        i.removeExtra(YtmBridge.PREF); // not again on activity recreate
    }

    @Override protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        bridgeSwitch(i);
        if (split != null) split.homePressed();
    }
    @Override protected void onResume() {
        super.onResume();
        root.postDelayed(recheck, 300);
    }
    @Override protected void onPause() { // also covers stop / destroy: never fires under another app
        super.onPause();
        root.removeCallbacks(recheck);
    }

    @Override protected void onDestroy() {
        super.onDestroy();
        root.removeCallbacks(redock);
        root.removeCallbacks(rebuildRun);
        if (split != null) split.release(isChangingConfigurations());
        if (!sim) { try { unregisterReceiver(cpReceiver); } catch (Throwable ignored) { } }
    }

    @Override protected void onStop() {
        super.onStop();
        SimNet.I.onChange = null;
        signals.stop();
        root.removeCallbacks(dockRun);
        root.removeCallbacks(redock);
        picker.setVisibility(View.GONE); // what it would do next belongs to the page we are leaving
        unbindCp(0);
        unbindCp(1);
        if (split != null && !leaving && !isChangingConfigurations()) split.noteStop();
        if (artImg != null) artImg.setImageDrawable(null);
        shownMedia = null;
        if (veh != null) { try { veh.stop(); } catch (Throwable ignored) { } veh = null; }
        if (hub != null) { try { hub.stop(); } catch (Throwable ignored) { } hub = null; }
    }
}
