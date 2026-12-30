package com.ex2.launcher;

import android.content.Context;
import android.media.MediaDescription;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import java.util.ArrayList;
import java.util.List;

/** SIM build only: local 5-track session, so the media card, prev/next and queue run through MediaHub unchanged. */
final class SimMedia {
    private static final int N = 5;
    private static final long DUR = 200_000;
    private final MediaSession s;
    final MediaController controller;
    private int i;
    private boolean playing;
    private long pos, at;

    SimMedia(Context c) {
        s = new MediaSession(c, "Ex2Sim");
        List<MediaSession.QueueItem> q = new ArrayList<>();
        for (int k = 0; k < N; k++)
            q.add(new MediaSession.QueueItem(new MediaDescription.Builder().setMediaId("t" + k)
                    .setTitle(title(k)).setSubtitle("ศิลปิน · อัลบั้ม").build(), k));
        s.setCallback(new MediaSession.Callback() {
            @Override public void onPlay() { set(i, true); }
            @Override public void onPause() { set(i, false); }
            @Override public void onSkipToNext() { set((i + 1) % N, playing); }
            @Override public void onSkipToPrevious() { set((i + N - 1) % N, playing); }
            @Override public void onSkipToQueueItem(long id) { if (id >= 0 && id < N) set((int) id, playing); }
        }, new Handler(Looper.getMainLooper()));
        s.setQueue(q);
        s.setQueueTitle("คิวเพลง");
        s.setActive(true);
        controller = s.getController();
        set(0, true);
    }

    private static String title(int k) { return k == 0 ? "เพลงจากโทรศัพท์" : "เพลงที่ " + (k + 1); }

    private void set(int n, boolean play) {
        long now = SystemClock.elapsedRealtime();
        pos = n != i ? 0 : playing ? pos + now - at : pos;
        i = n;
        playing = play;
        at = now;
        s.setMetadata(new MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, title(n))
                .putString(MediaMetadata.METADATA_KEY_ARTIST, "ศิลปิน")
                .putString(MediaMetadata.METADATA_KEY_ALBUM, "อัลบั้ม")
                .putLong(MediaMetadata.METADATA_KEY_DURATION, DUR).build());
        s.setPlaybackState(new PlaybackState.Builder()
                .setState(play ? PlaybackState.STATE_PLAYING : PlaybackState.STATE_PAUSED, pos, 1f, now)
                .setActions(PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE | PlaybackState.ACTION_SKIP_TO_NEXT
                        | PlaybackState.ACTION_SKIP_TO_PREVIOUS | PlaybackState.ACTION_SKIP_TO_QUEUE_ITEM)
                .setActiveQueueItemId(n).build());
    }

    void release() {
        try { s.release(); } catch (Throwable ignored) { }
    }
}
