package com.ex2.launcher;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ActivityInfo;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.net.Uri;
import android.util.Log;

/** Default apps for the map pane, music and video: the user's choice, else a known app that is installed, else null (the page asks). */
final class Apps {
    private Apps() { }

    static final int MAP = 0, MUSIC = 1, VIDEO = 2;
    static final String MAPS_CAR = "app.morphe.android.apps.maps.automotive";
    private static final String[] PREF = {"app_map", "app_music", "app_video"};
    private static final String[] KNOWN_NAME = {"Google Maps", "YouTube Music", "YouTube"};
    private static final String[][] KNOWN = {
            {MAPS_CAR, "com.google.android.apps.maps"},
            {Logic.YTM_PKG, "com.google.android.apps.youtube.music"},
            {Logic.YT_PKG, "app.revanced.android.youtube", "com.google.android.youtube"}};

    private static SharedPreferences prefs(Context c) { return c.getSharedPreferences(SplitHome.PREFS, Context.MODE_PRIVATE); }

    static String get(Context c, int slot) {
        PackageManager pm = c.getPackageManager();
        return Logic.firstOf(prefs(c).getString(PREF[slot], null), KNOWN[slot], p -> pm.getLaunchIntentForPackage(p) != null);
    }
    static void set(Context c, int slot, String pkg) {
        prefs(c).edit().putString(PREF[slot], pkg).commit();
        sync(c);
    }
    /** Tell the media code which apps are "music" and "video" now. Main thread. */
    static void sync(Context c) {
        Logic.music = get(c, MUSIC);
        Logic.video = get(c, VIDEO);
        Logic.musicName = name(c, MUSIC);
        Logic.videoName = name(c, VIDEO);
        YtmBridge.I.setApps(Logic.music, Logic.video);
    }

    private static boolean known(int slot, String pkg) {
        for (String p : KNOWN[slot]) if (p.equals(pkg)) return true;
        return false;
    }
    /** The usual name for the known apps (and when there is none), else the app's own. */
    static String name(Context c, int slot) {
        String p = get(c, slot);
        return p == null ? KNOWN_NAME[slot] : nameOf(c, p);
    }
    static String nameOf(Context c, String pkg) {
        for (int i = 0; i < KNOWN.length; i++) if (known(i, pkg)) return KNOWN_NAME[i];
        return LauncherActivity.appName(c, pkg);
    }
    /** Installed by the user. The car's own apps talk to its media center themselves. */
    static boolean userApp(Context c, String pkg) {
        try {
            return !Logic.carApp(pkg) && !pkg.equals(c.getPackageName())
                    && (c.getPackageManager().getApplicationInfo(pkg, 0).flags & ApplicationInfo.FLAG_SYSTEM) == 0;
        } catch (Throwable t) { return false; }
    }

    static Intent mapIntent(Context c) {
        String p = get(c, MAP);
        if (p == null) return null;
        if (MAPS_CAR.equals(p)) {
            Intent in = new Intent(Intent.ACTION_MAIN).setComponent(new ComponentName(p, "com.google.android.maps.MapsActivity"));
            if (c.getPackageManager().resolveActivity(in, 0) != null) return in;
        }
        return c.getPackageManager().getLaunchIntentForPackage(p);
    }

    /** Android can put this app in the split. Unknown = yes: a dock that fails is rolled back. */
    static boolean dockable(Context c, Intent in) {
        try {
            ResolveInfo ri = c.getPackageManager().resolveActivity(in, 0);
            return ri == null || ActivityInfo.class.getField("resizeMode").getInt(ri.activityInfo) != 0; // 0 = RESIZE_MODE_UNRESIZEABLE
        } catch (Throwable t) { Log.w("Ex2Home", "resizeMode " + t); return true; }
    }

    /** Made for this job (listed first in the picker). */
    static boolean fits(Context c, int slot, String pkg) {
        if (known(slot, pkg)) return true;
        PackageManager pm = c.getPackageManager();
        try {
            int cat = pm.getApplicationInfo(pkg, 0).category;
            if (cat == (slot == MAP ? ApplicationInfo.CATEGORY_MAPS : slot == MUSIC ? ApplicationInfo.CATEGORY_AUDIO : ApplicationInfo.CATEGORY_VIDEO)) return true;
        } catch (Throwable t) { return false; }
        if (slot == MAP) return pm.resolveActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=a")).setPackage(pkg), 0) != null;
        return slot == MUSIC && !pm.queryIntentServices(new Intent("android.media.browse.MediaBrowserService").setPackage(pkg), 0).isEmpty();
    }
}
