package com.ex2.bridge;

import com.ecarx.eas.sdk.mediacenter.MusicClient;
import com.ecarx.eas.sdk.mediacenter.MusicPlaybackInfo;
import java.util.function.Function;

/** Media center client: every call goes to the app's Function as {name, arg}; only boot-class types cross. */
public final class Client extends MusicClient implements Function<Object[], Object> {
    private final Function<Object[], Object> app;

    public Client(Function<Object[], Object> app) { this.app = app; }

    /** Lets the app build an Info without a second entry point. */
    @Override public Object apply(Object[] v) { return new Info(v); }

    private Object ask(String name, Object arg) {
        try { return app.apply(new Object[] {name, arg}); } catch (Throwable t) { return null; }
    }
    private boolean key(String name) { return Boolean.TRUE.equals(ask(name, null)); }

    @Override public boolean onPlay() { return key("play"); }
    @Override public boolean onPause() { return key("pause"); }
    @Override public boolean onNext() { return key("next"); }
    @Override public boolean onPrevious() { return key("previous"); }
    @Override public void onSeek(long ms) { ask("seek", ms); }
    @Override public void onMediaCenterFocusChanged(String pkg) { ask("focus", pkg); }
    @Override public MusicPlaybackInfo getMusicPlaybackInfo() {
        Object v = ask("info", null);
        return v instanceof Object[] ? new Info((Object[]) v) : null;
    }
    @Override public long getCurrentProgress() {
        Object v = ask("progress", null);
        return v instanceof Long ? (Long) v : 0L;
    }
    @Override public int getCurrentSourceType() { return Info.ONLINE; }
    @Override public int[] getMediaSourceTypeList() { return new int[] {Info.ONLINE}; }
}
