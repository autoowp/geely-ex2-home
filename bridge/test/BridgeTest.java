import com.ecarx.eas.sdk.mediacenter.MusicClient;
import com.ecarx.eas.sdk.mediacenter.MusicPlaybackInfo;
import com.ex2.bridge.Client;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

/** Off-device: Client really overrides the SDK's methods (called through the parent type) and routes them to the app. */
public class BridgeTest {
    public static void main(String[] args) {
        List<String> calls = new ArrayList<>();
        Object[] values = {"T", null, "Al", "YouTube Music", "pkg", 1, 5000L, null, null};
        Function<Object[], Object> app = a -> {
            calls.add(a[0] + (a[1] == null ? "" : ":" + a[1]));
            return "info".equals(a[0]) ? values : "progress".equals(a[0]) ? (Object) 42L : (Object) !"previous".equals(a[0]);
        };
        Client client = new Client(app);
        MusicClient c = client;
        assert c.onPlay() && c.onPause() && c.onNext() && !c.onPrevious();
        c.onSeek(9L);
        c.onMediaCenterFocusChanged("other.pkg");
        assert c.getCurrentProgress() == 42L && c.getCurrentSourceType() == 6 && c.getMediaSourceTypeList()[0] == 6;
        MusicPlaybackInfo i = c.getMusicPlaybackInfo();
        assert "T".equals(i.getTitle()) && "".equals(i.getArtist()) && i.getPlaybackStatus() == 1 && i.getDuration() == 5000L && i.getSourceType() == 6;
        assert "".equals(i.getAppIcon()) && "".equals(i.getRadioFrequency()) && !i.getUuid().isEmpty();
        assert client.apply(values) instanceof MusicPlaybackInfo;
        assert "[play, pause, next, previous, seek:9, focus:other.pkg, progress, info]".equals(calls.toString()) : calls;
        MusicClient broken = new Client(a -> { throw new IllegalStateException(); });
        assert !broken.onNext() && broken.getMusicPlaybackInfo() == null && broken.getCurrentProgress() == 0L;
        System.out.println("Bridge OK");
    }
}
