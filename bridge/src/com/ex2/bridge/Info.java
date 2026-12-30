package com.ex2.bridge;

import android.app.PendingIntent;
import android.net.Uri;
import com.ecarx.eas.sdk.mediacenter.MusicPlaybackInfo;

/**
 * Values: title, artist, album, appName, package, status (1 playing, 0 paused), duration ms, artwork Uri, launch PendingIntent.
 * The bottom bar null-checks its strings and Uris, so none of them may be null.
 */
public final class Info extends MusicPlaybackInfo {
    static final int ONLINE = 6; // SourceType.SOURCE_TYPE_ONLINE
    private final Object[] v;

    Info(Object[] values) { v = values; }

    private String s(int i) { return v[i] == null ? "" : v[i].toString(); }

    @Override public String getTitle() { return s(0); }
    @Override public String getArtist() { return s(1); }
    @Override public String getAlbum() { return s(2); }
    @Override public String getAppName() { return s(3); }
    @Override public String getPackageName() { return s(4); }
    @Override public int getPlaybackStatus() { return (Integer) v[5]; }
    @Override public long getDuration() { return (Long) v[6]; }
    @Override public Uri getArtwork() { return v[7] == null ? Uri.EMPTY : (Uri) v[7]; }
    @Override public PendingIntent getLaunchIntent() { return (PendingIntent) v[8]; }
    @Override public PendingIntent getPlayerIntent() { return (PendingIntent) v[8]; }
    @Override public int getSourceType() { return ONLINE; }
    @Override public String getUuid() { return Integer.toHexString((s(0) + '\n' + s(1) + '\n' + s(2)).hashCode()); }
    @Override public String getAppIcon() { return ""; } // empty: the bar takes the icon of the package
    @Override public Uri getNextArtwork() { return Uri.EMPTY; }
    @Override public Uri getPreviousArtwork() { return Uri.EMPTY; }
    @Override public Uri getLyric() { return Uri.EMPTY; }
    @Override public Uri getMediaPath() { return Uri.EMPTY; }
    @Override public String getLyricContent() { return ""; }
    @Override public String getCurrentLyricSentence() { return ""; }
    @Override public String getRadioFrequency() { return ""; }
    @Override public String getRadioStationName() { return ""; }
    @Override public String getPlayingMediaListId() { return ""; }
    @Override public boolean isSupportLoopModeSwitch() { return false; }
}
