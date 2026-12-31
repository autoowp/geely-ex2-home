package com.ex2.launcher;

/** Pure logic (no android imports); self-checked on the PC JVM by build.sh. */
public final class Logic {
    private Logic() { }

    /** CarPlay/AA broadcast extra "notification"; null = unknown value, keep current state. */
    static Boolean connState(String s) {
        return "connected".equals(s) ? Boolean.TRUE : "disconnected".equals(s) ? Boolean.FALSE : null;
    }

    static float socPercent(float raw) {
        if (Float.isNaN(raw) || raw < 0f) return -1f;
        if (raw > 100f) raw /= 10f;
        return raw > 100f ? -1f : raw;
    }

    private static boolean nz(float x) { return !Float.isNaN(x) && x != 0f; }
    private static float clampKw(float kw) { return Math.max(-40f, Math.min(kw, 100f)); }

    /** shortcut: adaptapi power unit assumed kW (|x| > 1000 = W); NaN when both zero/unreadable, else discharging - charging. */
    static float netKw(float discharging, float charging) {
        if (!nz(discharging) && !nz(charging)) return Float.NaN;
        return clampKw(kwAbs(discharging) - kwAbs(charging));
    }
    private static float kwAbs(float x) { return !nz(x) ? 0f : Math.abs(x) > 1000f ? x / 1000f : x; }

    /** Charger readings stay at their last value after unplugging: ignored while driving, then until they change. */
    static final class Fresh {
        private float old = Float.NaN;
        float of(float v, boolean driving) {
            if (driving) { old = v; return Float.NaN; }
            if (v == old) return Float.NaN;
            old = Float.NaN;
            return v;
        }
    }

    // ---------- theme ----------
    /** Theme pref auto|day|night; auto follows Configuration.uiMode night bits (16 = day, 32 / undefined = night). */
    // ---------- language ----------
    static volatile boolean en;
    /** {Thai, English} -> the one on screen. */
    static String tr(String... thEn) { return thEn[en ? 1 : 0]; }
    /** "auto" = as the car: Thai on a Thai car, English on every other. */
    static boolean english(String pref, String carLang) { return "auto".equals(pref) ? !"th".equals(carLang) : "en".equals(pref); }

    static boolean darkTheme(String pref, int nightBits) {
        if ("day".equals(pref)) return false;
        if ("night".equals(pref)) return true;
        return nightBits != 16;
    }

    // ---------- vehicle card ----------
    /**
     * Gear -> 0=P 1=R 2=N 3=D, -1 = none highlighted. Flyme ids first (1=P 2=R 3=N 4|8=D, unmapped -> next),
     * then AOSP GEAR_SELECTION (1=N 2=R 4=P 8=D).
     */
    // car logs: 0x2140A605 = Flyme enum (P 1, D 4; consistent parked/driving). 0x2140800F is not reliable (P read 4 and 1), so it is only a fallback
    static int gearIndex(float flyme1, float flyme2, float aosp) {
        if (flyme2 == 1f) return 0;
        if (flyme2 == 2f) return 1;
        if (flyme2 == 3f) return 2;
        if (flyme2 == 4f) return 3;
        for (float r : new float[] {flyme1, aosp}) { // AOSP VehicleGear: 1=N 2=R 4=P 8=D
            if (r == 4f) return 0;
            if (r == 2f) return 1;
            if (r == 1f) return 2;
            if (r == 8f) return 3;
        }
        return -1;
    }

    /** Drive mode / regen raw -> toggle index; -1 = unknown (no selection). */
    static int levelIndex(float raw) {
        // shortcut: assumes 1..3 = Eco/Comfort/Sport and low/mid/high; verify from the Ex2Launcher raw log before trusting
        return raw == 1f ? 0 : raw == 2f ? 1 : raw == 3f ? 2 : -1;
    }

    // ---------- charging ----------
    /**
     * Shown speed, already a whole number: the cluster's (IPK) value floored as the dash does, else PERF rounded.
     * Inputs are absolute km/h (perf) and raw IPK.
     */
    static final class SpeedPick {
        static final float IPK_KMH = 0.05625f; // IPK unit is 1/64 m/s, measured on the car 2026-12-26
        private static final float STALE_KMH = 2f; // IPK is ON_CHANGE: silence means "unchanged", only PERF can say otherwise
        private float perfAt = Float.NaN; // PERF at the last IPK event

        /** Call once per new IPK value. */
        void sample(float perf) { perfAt = perf; }

        float shown(float perf, float ipk) {
            if (perf < 1f) return 0f;
            if (Float.isNaN(perfAt)) perfAt = perf; // IPK arrived before the first PERF
            float v = ipk * IPK_KMH;
            boolean use = Math.abs(perf - perfAt) <= STALE_KMH && v >= 1f && v >= perf - 3f && v <= perf * 1.12f + 5f;
            // +0.001: float error must not floor an exact 45.0 to 44; a NaN perf stays NaN
            return (float) Math.floor(use ? v + 0.001f : perf + 0.5f);
        }
    }

    static final float CHARGE_MAX_DC_KW = 70f, CHARGE_MAX_AC_A = 32f; // 32 A = the car's own slider; the DC one is not checked on a car

    /** What the charger really gives, 0 = the car does not say. Rounded as shown, so same() skips the noise. */
    static final class Charge {
        final boolean dc;
        final float amps, volts, kw, limit; // limit = the AC current the owner allows
        final int fullMin;
        Charge(boolean dc, float amps, float volts, float kw, float limit, float fullMin) {
            this.dc = dc;
            this.amps = Math.round(amps * 10f) / 10f; // Math.round(NaN) = 0
            this.volts = Math.round(volts);
            this.kw = Math.round(kw * 10f) / 10f;
            this.limit = Math.round(limit);
            this.fullMin = Math.round(fullMin);
        }
        boolean same(Charge o) {
            return o != null && dc == o.dc && amps == o.amps && volts == o.volts && kw == o.kw && limit == o.limit && fullMin == o.fullMin;
        }
        /** The big number: amps on AC, like the car's own page; kW on DC or when the car sends no amps. */
        boolean showAmps() { return !dc && amps > 0f; }
        float fraction() {
            return Math.min(dc ? kw / CHARGE_MAX_DC_KW : showAmps() ? amps / (limit > 0f ? limit : CHARGE_MAX_AC_A) : kw / 7.5f, 1f);
        }
    }

    private static boolean pos(float x) { return !Float.isNaN(x) && x > 0f; }
    /** shortcut: unit of ECARX power ids unknown; > 1000 is taken as W, else kW. */
    private static float toKw(float x) { return x > 1000f ? x / 1000f : x; }

    /**
     * Charging display, null = not charging; NaN = unreadable. Checked against the car's own energy page on 2026-12-30 (AC only):
     * acPwr/dcPwr (CHARGING_*_CURRENT_PWR) = its kW, amps x volts (DCHA_CHARGE_ACDC_*) with the second decimal cut off,
     * limitA (CHARGING_ALTERNATING_CURRENT_VAL) = its AC limit slider, not a measurement, minutes (BMSH_FinishChgTime) = its time left.
     * battKw = pack kW (negative = into the pack).
     * gear = gearIndex (0 = P). Never while moving or in R/N/D.
     */
    static Charge charge(float acPwr, float dcPwr, float amps, float volts, float limitA, float minutes, int gear, float speed, float battKw) {
        if (gear > 0 || (!Float.isNaN(speed) && Math.abs(speed) >= 1f)) return null;
        if (gear != 0 && Float.isNaN(speed)) return null; // not provably parked
        boolean flows = !Float.isNaN(amps) && amps > 0.5f;
        if (!flows && !Float.isNaN(amps)) acPwr = Float.NaN; // unplugged: the car keeps the last AC power, only the amps drop to 0
        if (!flows && !pos(acPwr) && !pos(dcPwr) && !(battKw < -0.5f)) return null;
        float kw = pos(dcPwr) ? toKw(dcPwr) : pos(acPwr) ? toKw(acPwr) : flows && pos(volts) ? amps * volts / 1000f : Math.max(0f, -battKw);
        boolean dc = pos(dcPwr) || kw > 7.5f; // shortcut: no plug-type enum known; the on-board AC charger takes 6.6 kW at most
        if (!dc && minutes == 0f) return null; // done: the car keeps the last amps, volts and kW, only the time left drops to 0
        return new Charge(dc, flows ? amps : 0f, volts, kw, dc ? 0f : limitA, minutes > 2880f ? 0f : minutes); // over 48 h = not a real time
    }

    static String chargeValue(Charge c) { return fmtKw(c.showAmps() ? c.amps : c.kw); }

    /** Beside the big number: the rest of volts, amps and kW. */
    static String chargeDetail(Charge c) {
        String v = c.volts > 0f ? Math.round(c.volts) + " V" : "", o = c.showAmps() ? c.kw > 0f ? fmtKw(c.kw) + " kW" : "" : c.amps > 0f ? fmtKw(c.amps) + " A" : "";
        return v.isEmpty() && o.isEmpty() ? tr("กำลังไฟ", "Power") : v + (v.isEmpty() || o.isEmpty() ? "" : " · ") + o;
    }

    static String chargeMax(Charge c) {
        return c.dc ? tr("สูงสุด ", "Max ") + Math.round(CHARGE_MAX_DC_KW) + " kW" : c.limit > 0f ? tr("จำกัดไว้ ", "Limit ") + Math.round(c.limit) + " A" : "";
    }

    static String chargeLeft(int min) {
        return min <= 0 ? "" : tr("เต็มใน ", "Full in ") + (min >= 60 ? min / 60 + tr(" ชม. ", " h ") : "") + (min % 60 > 0 || min < 60 ? min % 60 + tr(" นาที", " min") : "");
    }

    // ---------- 4G and Wi-Fi level ----------
    static final int WIFI_OFF = -1, WIFI_NONE = -2, WIFI_HOTSPOT = -3;

    /** type = Android network type number as the car's TBox app stores it. */
    static String netName(String type) {
        return "13".equals(type) ? "4G" : "3".equals(type) ? "3G" : "4".equals(type) ? "2G" : tr("เน็ตซิม", "SIM");
    }

    static String cellText(int level) {
        return level < 0 ? "--" : new String[] {tr("ไม่มีสัญญาณ", "No signal"), tr("อ่อน", "Weak"), tr("พอใช้", "Fair"), tr("ดี", "Good"), tr("แรงมาก", "Excellent")}[level];
    }

    static String wifiText(int state) {
        return state >= 0 ? tr("ต่อแล้ว", "Connected") : state == WIFI_HOTSPOT ? "Hotspot" : state == WIFI_NONE ? tr("ไม่ได้ต่อ", "Not connected") : tr("ปิดอยู่", "Off");
    }

    /** csq = 0..31 as modules report it (3GPP 27.007); anything else = not known. */
    static String dbm(int csq) { return csq < 0 || csq > 31 ? "-- dBm" : "−" + (113 - 2 * csq) + " dBm"; }

    /** Thai networks by MCC + MNC; an unknown one shows its number. */
    static String operator(String plmn) {
        return "52003".equals(plmn) ? "AIS" : "52004".equals(plmn) ? "TrueMove H" : "52005".equals(plmn) ? "dtac"
                : plmn.matches("[1-9]\\d{4,5}") ? plmn : "--";
    }

    static String orDash(String s) { return s == null || s.isEmpty() || "N/A".equals(s) || "null".equals(s) ? "--" : s; }

    /** Live vehicle snapshot (1 Hz). */
    static final class Live {
        float speed = Float.NaN;
        int gear = -1, mode = -1, regen = -1;
        Charge charge;
        /** The page would look the same. */
        boolean same(Live o) {
            return o != null && Float.compare(speed, o.speed) == 0 && gear == o.gear && mode == o.mode && regen == o.regen
                    && (charge == null ? o.charge == null : charge.same(o.charge));
        }
    }

    /** SIM build: 80 s cycle of 20 s phases: drive (D, 0..80 km/h), park (P), AC as measured in the car, DC 52 kW. */
    static Live sim(int t) {
        Live l = new Live();
        int phase = (t / 20) % 4, s = t % 20;
        l.gear = phase == 0 ? 3 : 0;
        l.speed = phase == 0 ? (s <= 10 ? s : 20 - s) * 8f : 0f;
        l.charge = phase == 2 ? charge(2.3f, 0f, 12.6f, 188f, 13f, 839f, l.gear, l.speed, Float.NaN)
                : phase == 3 ? charge(0f, 52f, Float.NaN, Float.NaN, 13f, 15f, l.gear, l.speed, Float.NaN) : null;
        return l;
    }

    /** Trip if a watched process (base > 0) changed pid or vanished (now <= 0 or different). */
    static boolean watchdogTrip(int baseSysui, int nowSysui, int baseEx, int nowEx) {
        return (baseSysui > 0 && nowSysui != baseSysui) || (baseEx > 0 && nowEx != baseEx);
    }

    static final int PANEL_W = 756, SEAM = 0, FULL_DP = 1200, MAX_FAIL = 2;

    /** Right edge of the docked (Maps) stack. */
    static int primaryRight(int screenW) { return screenW - PANEL_W - SEAM; }

    /** Full layout (map tile shown) only when the window is wide. */
    static boolean isFull(int widthDp) { return widthDp >= FULL_DP; }

    /** Disable split after MAX_FAIL consecutive failures. */
    static boolean disableAfter(int failures) { return failures >= MAX_FAIL; }
    static final int MAX_TRIPS = 3;
    /** SystemUI restarts in a row, each within 10 minutes of the one before (wall clock). */
    static int trips(int prev, long lastMs, long nowMs) {
        long d = nowMs - lastMs;
        return d >= 0 && d <= 600_000 ? prev + 1 : 1;
    }
    static boolean disableAfterTrips(int n) { return n >= MAX_TRIPS; }

    /** First NUL-terminated string of a /proc/pid/cmdline buffer. */
    static String cmdName(byte[] b, int n) {
        int e = 0;
        while (e < n && b[e] != 0) e++;
        return new String(b, 0, e, java.nio.charset.StandardCharsets.UTF_8);
    }

    static String fmtKw(float kw) {
        return String.format(java.util.Locale.US, "%.1f", Math.abs(kw));
    }

    // ---- YouTube Music / YouTube bridge into the car's media center ----
    static final String YTM_PKG = "app.revanced.android.apps.youtube.music", YT_PKG = "app.morphe.android.youtube";

    /** The apps used for "ytm" (music) and "yt" (video), null = none installed. Set by Apps.sync(). */
    static volatile String music = YTM_PKG, video = YT_PKG, musicName = "YouTube Music", videoName = "YouTube";

    /** The user's choice if it can be started, else the first known app that can, else null. */
    static String firstOf(String chosen, String[] known, java.util.function.Predicate<String> ok) {
        if (chosen != null && ok.test(chosen)) return chosen;
        for (String p : known) if (ok.test(p)) return p;
        return null;
    }
    /** The car's own media and phone-link apps: never the music or video app, they are sources of their own. */
    static boolean carApp(String pkg) {
        for (String p : new String[] {"com.flyme.", "com.geely.", "com.ecarx.", "ecarx.", "com.njda.", "com.android.bluetooth"}) if (pkg.startsWith(p)) return true;
        return false;
    }

    /** The media center reporting one of our own published clients, not a car source. */
    static boolean ownInfo(String pkg) { return pkg != null && (pkg.equals(music) || pkg.equals(video) || bridged.contains(pkg)); }
    /** Every app YtmBridge publishes. Replaced, never changed: read from any thread. */
    static volatile java.util.Set<String> bridged = java.util.Collections.emptySet();

    /** When to take media-center focus, one per bridged app. States are android.media.session.PlaybackState values. */
    static final class Focus {
        boolean playing, focused;
        /** true = request focus now: the app started playing anew. Buffering/skipping keeps the old value. */
        boolean onState(int s) {
            if (s == 3 && !playing) return playing = true;
            if (s == 0 || s == 1 || s == 2 || s == 7) playing = false;
            return false;
        }
        /** The request succeeded: only this client of ours is focused, whatever callbacks arrive and when. */
        void take(Iterable<Focus> ours) {
            for (Focus f : ours) f.focused = false;
            focused = true;
        }
        /** Another source took focus; true if we had it. Callbacks naming our own apps are handled by take(). */
        boolean lost(String to) {
            if (ownInfo(to) || !focused) return false;
            focused = false;
            return true;
        }
    }

    /** PlaybackState actions: SKIP_TO_PREVIOUS 16, SKIP_TO_NEXT 32. Without previous, restart the video instead. */
    static boolean hasPrevious(long actions) { return (actions & 16) != 0; }
    static boolean hasNext(long actions) { return (actions & 32) != 0; }

    /** Nothing playing and nothing remembered in this process: show the car source? lastApp = persisted last playing source. */
    static boolean exFallback(boolean lastApp, boolean hasApp, boolean radio, boolean exNewer) {
        return !hasApp || !lastApp && (radio || exNewer);
    }

    // ---- Android Auto / CarPlay ----
    static final String PROJECTION_ADAPTER = "com.njda.adapter", AA_PKG = "com.njda.aauto", CARPLAY_PKG = "com.njda.carplay";
    static final String ART_DIR = "/storage/emulated/0/aap_transfer/";

    static boolean projectionApp(String pkg) { return AA_PKG.equals(pkg) || CARPLAY_PKG.equals(pkg); }

    /**
     * The media center focuses com.njda.adapter, which reports seconds and no progress: show the projection app's own
     * session instead. Returns its index, or -1. A playing one wins, then the one with the media center's title.
     * A paused one does not hide another app that is really playing.
     */
    static int projectionSession(String exPkg, String exTitle, String[] pkg, String[] title, boolean[] playing) {
        if (!PROJECTION_ADAPTER.equals(exPkg)) return -1;
        int best = -1, score = -1;
        boolean otherPlaying = false;
        for (int i = 0; i < pkg.length; i++) {
            if (!projectionApp(pkg[i])) { otherPlaying |= playing[i]; continue; }
            if (title[i] == null) continue;
            int s = (playing[i] ? 2 : 0) + (title[i].equals(exTitle) ? 1 : 0);
            if (s > score) { best = i; score = s; }
        }
        return otherPlaying && score < 2 ? -1 : best;
    }

    /** Source key of an ECARX client; the adapter is named after whichever projection is connected. */
    static String carSource(String exSource, String exPkg, boolean carplayOn, boolean aaOn) {
        if (!PROJECTION_ADAPTER.equals(exPkg) || carplayOn == aaOn) return exSource;
        return aaOn ? "aa" : "cp";
    }

    static String sourceForPackage(String pkg, String lastPicked) {
        if (pkg == null) return "other";
        if (pkg.equals(music)) return "ytm";
        if (pkg.equals(video)) return "yt";
        switch (pkg) {
            case AA_PKG: return "aa";
            case CARPLAY_PKG: return "cp";
            case "com.android.bluetooth":
            case "com.flyme.auto.localmusic.bluetooth": return "bt";
            case "com.flyme.auto.localmusic.radio": return "fm";
            case "com.flyme.auto.localmusic.usb": return "usb";
            case "ecarx.xsf.mediacenter":
                return ("fm".equals(lastPicked) || "usb".equals(lastPicked) || "bt".equals(lastPicked)) ? lastPicked : "car";
            default: // another YouTube build counts as ours, unless the user chose a different kind of app
                boolean m = pkg.contains("music");
                String mine = m ? music : video;
                return !pkg.contains("youtube") || mine != null && !mine.contains("youtube") ? "other" : m ? "ytm" : "yt";
        }
    }

    static String label(String key) {
        switch (key) {
            case "fm": return tr("วิทยุ FM", "FM radio");
            case "am": return tr("วิทยุ AM", "AM radio");
            case "dab": return tr("วิทยุ DAB", "DAB radio");
            case "bt": return "Bluetooth";
            case "usb": return "USB";
            case "ytm": return musicName;
            case "yt": return videoName;
            case "aa": return "Android Auto";
            case "cp": return "CarPlay";
            case "car": return tr("สื่อในรถ", "Car media");
            default: return tr("กำลังเล่น", "Now playing");
        }
    }

    /** ECARX SourceType int -> source key. */
    static String ecarxSource(int t) {
        switch (t) {
            case 3: case 12: case 33: return "fm"; // 12 = ONLINE_RADIO: what the Flyme radio app registers as
            case 4: case 34: return "am";
            case 11: return "dab";
            case 0: case 1: return "usb";
            case 2: return "bt";
            default: return "car";
        }
    }

    /** Picker key -> ECARX SourceType to request; -1 = not an ECARX source. */
    static int ecarxType(String key) {
        switch (key) {
            case "fm": return 12;
            case "bt": return 2;
            case "usb": return 1;
            default: return -1;
        }
    }

    /** Live type, else the media item's, else implied by the Flyme player package; -1 = unknown. */
    static int effectiveType(int live, int item, String pkg) {
        if (live >= 0) return live;
        if (item >= 0) return item;
        if (pkg == null) return -1;
        switch (pkg) {
            case "com.flyme.auto.localmusic.radio": return 12;
            case "com.flyme.auto.localmusic.bluetooth": return 2;
            case "com.flyme.auto.localmusic.usb": return 1;
            default: return -1;
        }
    }

    /** Session to follow: first playing, else most recently played, else the first; -1 if none. */
    static int pickSession(boolean[] playing, long[] playedAt) {
        int best = playing.length == 0 ? -1 : 0;
        for (int i = 0; i < playing.length; i++) {
            if (playing[i]) return i;
            if (playedAt[i] > playedAt[best]) best = i;
        }
        return best >= 0 && playedAt[best] < 0 && !playing[best] ? -1 : best; // < 0 = only shown while playing
    }

    /** Card backend, true = ECARX: playing wins (ECARX first), else last played; fallback if neither ever played. */
    static boolean useEcarx(boolean exPlaying, boolean aPlaying, long exAt, long aAt, boolean fallback) {
        if (exPlaying) return true;
        if (aPlaying) return false;
        if (exAt == 0 && aAt == 0) return fallback;
        return exAt >= aAt;
    }

    /** Send PLAY only when the requested source is selected but silent, so another source is never resumed. */
    static boolean needsPlay(int now, int want, boolean playing) { return sameType(now, want) && !playing; }

    static boolean switched(int now, int want, boolean playing) { return sameType(now, want) && playing; }

    /** FM family: ECARX radio 3 and ONLINE_RADIO 12 are the same source. */
    static boolean sameType(int a, int b) { return a == b || (a == 3 || a == 12) && (b == 3 || b == 12); }

    /** FM may arrive in kHz ("95500"); AM/DAB pass through. */
    static String fmtFreq(String raw, String src) {
        if (raw == null || raw.trim().isEmpty()) return "--";
        String s = raw.trim();
        if (!"fm".equals(src)) return s;
        try {
            double v = Double.parseDouble(s);
            if (v > 1000) v /= 1000;
            long h = Math.round(v * 100); // Thai FM steps are 0.25 MHz: keep 88.75, show 95.5 / 88.0 with one decimal
            return h % 10 == 0 ? String.format(java.util.Locale.US, "%.1f", h / 100.0) : String.format(java.util.Locale.US, "%.2f", h / 100.0);
        } catch (NumberFormatException e) { return s; }
    }

    /** First "88.00MHz" / "88.0 MHz" / "1062kHz" number in the texts, as a plain number string; null if none. */
    static String freqIn(String... texts) {
        for (String t : texts) {
            if (t == null) continue;
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("(\\d{2,4}(?:\\.\\d{1,2})?)\\s*[MmKk][Hh][Zz]").matcher(t);
            if (m.find()) return m.group(1);
        }
        return null;
    }
    static String freqUnit(String src) { return "fm".equals(src) ? "MHz" : "am".equals(src) ? "kHz" : ""; }

    /** Drive mode/regen write gate: any time once a write was verified; first time only parked in P (gear 0, speed <1 or unknown). */
    static boolean modeWriteAllowed(boolean verified, int gear, float speed) {
        return verified || gear == 0 && (Float.isNaN(speed) || Math.abs(speed) < 1f);
    }

    /** Position of the active queue item; -1 if none (-1 = UNKNOWN_ID) or not listed. */
    static int indexOfId(long[] ids, long id) {
        if (id != -1) for (int i = 0; i < ids.length; i++) if (ids[i] == id) return i;
        return -1;
    }

    static final long MARQUEE_HOLD_START_MS = 2000, MARQUEE_HOLD_END_MS = 1500;
    /**
     * Title scroll offset (px), one direction, constant speed: hold at 0, scroll until the end is at the right edge, hold,
     * scroll on until the second copy (textW + gap behind) reaches the left edge, which looks the same as 0.
     */
    static float marqueeOffset(long ms, float textW, float viewW, float gap, float pxPerS) {
        if (textW <= viewW) return 0f;
        float end = textW - viewW;
        long toEnd = (long) (end / pxPerS * 1000), toWrap = (long) ((textW + gap - end) / pxPerS * 1000);
        long t = ms % (MARQUEE_HOLD_START_MS + toEnd + MARQUEE_HOLD_END_MS + toWrap) - MARQUEE_HOLD_START_MS;
        if (t < 0) return 0f;
        if (t < toEnd) return t * pxPerS / 1000f;
        t -= toEnd;
        if (t < MARQUEE_HOLD_END_MS) return end;
        return end + (t - MARQUEE_HOLD_END_MS) * pxPerS / 1000f;
    }

    /** How long the title still stands still, 0 = it moves now. */
    static long marqueeHold(long ms, float textW, float viewW, float gap, float pxPerS) {
        float end = textW - viewW;
        long toEnd = (long) (end / pxPerS * 1000), toWrap = (long) ((textW + gap - end) / pxPerS * 1000);
        long t = ms % (MARQUEE_HOLD_START_MS + toEnd + MARQUEE_HOLD_END_MS + toWrap);
        if (t < MARQUEE_HOLD_START_MS) return MARQUEE_HOLD_START_MS - t;
        t -= MARQUEE_HOLD_START_MS + toEnd;
        return t >= 0 && t < MARQUEE_HOLD_END_MS ? MARQUEE_HOLD_END_MS - t : 0;
    }

    static String fmtTime(long ms) {
        long s = Math.max(0, ms) / 1000;
        return (s / 60) + ":" + (s % 60 < 10 ? "0" : "") + (s % 60);
    }

    // ---------- SIM data for chosen apps (root shell on the car; the only commands SimNet ever sends) ----------
    static final String SIM_PROBE = "id -u; iptables -w -S; cmd netpolicy list restrict-background-blacklist";
    private static final String SIM_DEL = "iptables -w -S OUTPUT | sed -n 's/^-A \\(OUTPUT .*-j ex2_sim\\)$/\\1/p' | while read -r r; do iptables -w -D $r; done; "
            + "iptables -w -F ex2_sim 2>/dev/null; iptables -w -X ex2_sim 2>/dev/null; ";

    /** Probe says: root, and the firewall is readable. */
    static boolean simRoot(String probe) { return probe.startsWith("0\n") && probe.contains("\n-P OUTPUT "); }

    /** Interface of the factory's block rule "-A OUTPUT -o X -j DROP"; "" = none (yet), null = several: never guess. */
    static String simIface(String probe) {
        String r = "";
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("(?m)^-A OUTPUT -o ([A-Za-z0-9_]{1,15}) -j DROP$").matcher(probe);
        while (m.find()) {
            String i = m.group(1);
            if (i.equals("lo") || i.startsWith("wlan") || i.startsWith("ap") || i.equals(r)) continue;
            if (!r.isEmpty()) return null;
            r = i;
        }
        return r;
    }
    /** Uids whose background data is limited on metered networks. */
    static java.util.Set<Integer> simLimited(String probe) {
        java.util.Set<Integer> r = new java.util.HashSet<>();
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("(?m)^Restrict background blacklisted UIDs:([ 0-9]*)$").matcher(probe);
        if (m.find()) for (String u : m.group(1).trim().split(" +")) if (!u.isEmpty()) r.add(Integer.parseInt(u));
        return r;
    }
    /** The firewall lets exactly these uids through, right before the factory's block. */
    static boolean simOk(String probe, String iface, java.util.Collection<Integer> uids) {
        if (uids.isEmpty()) return !probe.contains("ex2_sim");
        String jump = "\n-A OUTPUT -o " + iface + " -j ex2_sim\n";
        java.util.Set<String> have = new java.util.HashSet<>(), want = new java.util.HashSet<>();
        for (String l : probe.split("\n")) if (l.startsWith("-A ex2_sim ")) have.add(l);
        for (int u : uids) want.add("-A ex2_sim -m owner --uid-owner " + u + " -j ACCEPT");
        return have.equals(want) && probe.indexOf(" -j ex2_sim\n") == probe.lastIndexOf(" -j ex2_sim\n")
                && probe.contains(jump + "-A OUTPUT -o " + iface + " -j DROP\n");
    }
    /** Rebuilds our rule for these uids (none = just removes it). limit / free: background data limits to add / remove. */
    static String simSet(String iface, java.util.Collection<Integer> uids, java.util.Collection<Integer> limit, java.util.Collection<Integer> free) {
        StringBuilder b = new StringBuilder(SIM_DEL);
        for (int u : limit) b.append("cmd netpolicy add restrict-background-blacklist ").append(u).append("; ");
        for (int u : free) b.append("cmd netpolicy remove restrict-background-blacklist ").append(u).append("; ");
        if (uids.isEmpty()) return b.toString();
        b.append("n=$(iptables -w -S OUTPUT | grep '^-A' | grep -n '^-A OUTPUT -o ").append(iface).append(" -j DROP$' | head -1 | cut -d: -f1); ")
                .append("[ -n \"$n\" ] && iptables -w -N ex2_sim && for u in");
        for (int u : uids) b.append(' ').append(u);
        return b.append("; do iptables -w -A ex2_sim -m owner --uid-owner $u -j ACCEPT; done && iptables -w -I OUTPUT $n -o ")
                .append(iface).append(" -j ex2_sim").toString();
    }
    static String fmtMb(long bytes) {
        if (bytes < 0) return "--";
        if (bytes > 0 && bytes < 1048576) return "<1 MB";
        long mb = Math.round(bytes / 1048576.0);
        return mb < 1024 ? mb + " MB" : String.format(java.util.Locale.US, "%.1f GB", mb / 1024.0);
    }

    public static void main(String[] a) {
        { // SIM rules
            java.util.List<Integer> none = java.util.Collections.emptyList(), one = java.util.Arrays.asList(10045), two = java.util.Arrays.asList(10045, 10087);
            String head = "0\n-P INPUT ACCEPT\n-P OUTPUT ACCEPT\n-N ex2_sim\n-A OUTPUT -j bw_OUTPUT\n-A OUTPUT -d 10.0.0.0/8 -o tbox0 -j ACCEPT\n",
                    fac = "0\n-P OUTPUT ACCEPT\n-A OUTPUT -d 10.0.0.0/8 -o tbox0 -j ACCEPT\n-A OUTPUT -o tbox0 -j DROP\nRestrict background blacklisted UIDs: none\n",
                    jump = "-A OUTPUT -o tbox0 -j ex2_sim\n", drop = "-A OUTPUT -o tbox0 -j DROP\n", acc = "-A ex2_sim -m owner --uid-owner 10045 -j ACCEPT\n",
                    good = head + jump + drop + acc + "Restrict background blacklisted UIDs: 10045 10087 \n";
            assert simRoot(fac) && !simRoot("2000\n-P OUTPUT ACCEPT\n") && !simRoot("0\nPermission denied\n") && !simRoot("");
            assert "tbox0".equals(simIface(fac)) && "tbox0".equals(simIface(good)) && "tbox0".equals(simIface(fac + drop)) && "".equals(simIface(head));
            assert simIface(fac + "-A OUTPUT -o rmnet0 -j DROP\n") == null && "tbox0".equals(simIface(fac + "-A OUTPUT -o wlan0 -j DROP\n-A OUTPUT -o ap0 -j DROP\n"));
            assert "".equals(simIface("-A OUTPUT -o a;reboot -j DROP\n-A OUTPUT -d 1.1.1.1/32 -o tbox0 -j DROP\n"));
            assert simLimited(good).equals(new java.util.HashSet<>(two)) && simLimited(fac).isEmpty();
            assert simOk(good, "tbox0", one) && !simOk(good, "tbox0", two) && !simOk(good, "tbox0", none) && simOk(fac, "tbox0", none) && !simOk(fac, "tbox0", one);
            assert !simOk(head + drop + jump + acc, "tbox0", one) && !simOk(head + jump + jump + drop + acc, "tbox0", one); // after the block / twice
            assert !simOk(head + jump + drop + acc + "-A ex2_sim -j ACCEPT\n", "tbox0", one); // lets everyone through
            assert simSet("tbox0", two, one, none).contains("for u in 10045 10087; do") && simSet("tbox0", two, one, none).contains("add restrict-background-blacklist 10045; ");
            assert !simSet(null, none, none, one).contains("-o null") && simSet(null, none, none, one).endsWith("remove restrict-background-blacklist 10045; ");
        }
        assert "--".equals(fmtMb(-1)) && "0 MB".equals(fmtMb(0)) && "<1 MB".equals(fmtMb(220_000)) && "1 MB".equals(fmtMb(1048576)) && "14 MB".equals(fmtMb(14_700_000)) && "1.5 GB".equals(fmtMb(1536L << 20));
        assert modeWriteAllowed(true, 3, 60f) && modeWriteAllowed(true, -1, 60f);
        assert modeWriteAllowed(false, 0, 0f) && modeWriteAllowed(false, 0, Float.NaN);
        assert !modeWriteAllowed(false, 0, 5f) && !modeWriteAllowed(false, 3, 0f) && !modeWriteAllowed(false, -1, 0f);
        assert socPercent(72f) == 72f;
        assert socPercent(809f) == 80.9f;
        assert socPercent(0f) == 0f;
        assert socPercent(1500f) == -1f;
        assert socPercent(-1f) == -1f;
        assert socPercent(Float.NaN) == -1f;
        assert ownInfo(YTM_PKG) && ownInfo(YT_PKG) && !ownInfo("com.flyme.auto.localmusic.radio") && !ownInfo(null);
        Focus fo = new Focus();
        assert !fo.onState(2) && fo.onState(3) && !fo.onState(3); // once per change into playing
        fo.focused = true;
        assert !fo.onState(6) && !fo.onState(10) && !fo.onState(3); // buffering/skipping is not a new start
        assert !fo.lost(YTM_PKG) && fo.focused && fo.lost("com.flyme.auto.localmusic.radio") && !fo.focused && !fo.lost("x");
        assert !fo.onState(6) && !fo.onState(3); // still the same playback: do not steal back
        assert !fo.onState(2) && fo.onState(3); // paused, then played anew
        { // two bridged apps
        String radio = "com.flyme.auto.localmusic.radio";
        Focus m = new Focus(), v = new Focus();
        java.util.List<Focus> two = java.util.Arrays.asList(m, v);
        assert m.onState(3); m.take(two);
        assert v.onState(3); v.take(two); // play A, play B
        assert v.focused && !m.focused && !m.lost(YT_PKG) && !v.lost(YT_PKG);
        assert !m.onState(2) && !v.onState(2) && v.focused; // A paused by audio focus, then B paused: B keeps the keys
        assert m.onState(3); m.take(two); // play A again
        assert !m.lost(YT_PKG) && m.focused && !v.focused; // B's "focus to B" arriving late changes nothing
        assert !v.lost(YTM_PKG) && m.lost(radio) && !v.lost(radio) && !m.focused && !v.focused; // radio takes over, either order
        v.onState(2);
        assert v.onState(3); v.take(two);
        assert !m.lost(radio) && v.lost(radio);
        assert !hasPrevious(8615) && hasNext(8615) && hasPrevious(2600887) && hasNext(2600887) && !hasNext(1 | 2 | 4);
        }
        assert !exFallback(true, true, true, true) && exFallback(false, true, true, false) && exFallback(true, false, false, false)
                && exFallback(false, true, false, true) && !exFallback(false, true, false, false);
        assert "ytm".equals(sourceForPackage("app.revanced.android.apps.youtube.music", null));
        String[] kn = {"a", "b"};
        assert "x".equals(firstOf("x", kn, p -> true)) && "b".equals(firstOf("x", kn, "b"::equals)) && "a".equals(firstOf(null, kn, p -> true)) && firstOf("x", kn, p -> false) == null;
        music = "com.spotify.music"; video = null; // another music app, no video app
        assert "ytm".equals(sourceForPackage("com.spotify.music", null)) && "other".equals(sourceForPackage(YTM_PKG, null)) && "yt".equals(sourceForPackage(YT_PKG, null));
        assert ownInfo("com.spotify.music") && !ownInfo(YTM_PKG) && !ownInfo(null);
        bridged = java.util.Collections.singleton("com.example.player"); // any other app that has played
        assert ownInfo("com.example.player") && "other".equals(sourceForPackage("com.example.player", null)) && !ownInfo("com.flyme.auto.localmusic.radio");
        bridged = java.util.Collections.emptySet();
        music = video = YT_PKG; // one app for both: music
        assert "ytm".equals(sourceForPackage(YT_PKG, null));
        music = YTM_PKG;
        assert carApp("com.flyme.auto.localmusic.radio") && carApp("com.geely.dab") && !carApp(YTM_PKG) && !carApp("com.spotify.music");
        assert "bt".equals(sourceForPackage("com.android.bluetooth", null));
        assert "bt".equals(sourceForPackage("com.flyme.auto.localmusic.bluetooth", null));
        assert "fm".equals(sourceForPackage("com.flyme.auto.localmusic.radio", null));
        assert "usb".equals(sourceForPackage("com.flyme.auto.localmusic.usb", null));
        assert "usb".equals(sourceForPackage("ecarx.xsf.mediacenter", "usb"));
        assert "car".equals(sourceForPackage("ecarx.xsf.mediacenter", "ytm"));
        assert "car".equals(sourceForPackage("ecarx.xsf.mediacenter", null));
        assert "yt".equals(sourceForPackage("com.google.android.youtube", null)) && "yt".equals(sourceForPackage(YT_PKG, null));
        assert "ytm".equals(sourceForPackage("com.google.android.apps.youtube.music", null)) && "YouTube".equals(label("yt")) && ecarxType("yt") == -1;
        assert "other".equals(sourceForPackage("com.foo", null));
        { // Android Auto / CarPlay
            String[] p = {YTM_PKG, AA_PKG, CARPLAY_PKG}, t = {"y", "a", "c"};
            boolean[] none = {false, false, false}, aaPlays = {false, true, false}, ytmPlays = {true, false, false}, both = {true, true, false};
            assert projectionSession(PROJECTION_ADAPTER, "a", p, t, none) == 1 && projectionSession(PROJECTION_ADAPTER, "c", p, t, none) == 2; // paused YTM never wins
            assert projectionSession(PROJECTION_ADAPTER, "c", p, t, aaPlays) == 1; // playing beats a stale title match
            assert projectionSession(PROJECTION_ADAPTER, "a", p, t, ytmPlays) == -1 && projectionSession(PROJECTION_ADAPTER, "a", p, t, both) == 1;
            assert projectionSession(YTM_PKG, "a", p, t, aaPlays) == -1 && projectionSession(null, null, p, t, aaPlays) == -1;
            assert projectionSession(PROJECTION_ADAPTER, "a", p, new String[] {"y", null, null}, none) == -1;
            assert "aa".equals(carSource("car", PROJECTION_ADAPTER, false, true)) && "cp".equals(carSource("car", PROJECTION_ADAPTER, true, false));
            assert "car".equals(carSource("car", PROJECTION_ADAPTER, false, false)) && "car".equals(carSource("car", PROJECTION_ADAPTER, true, true));
            assert "fm".equals(carSource("fm", "com.flyme.auto.localmusic.radio", false, true));
            assert "aa".equals(sourceForPackage(AA_PKG, null)) && "cp".equals(sourceForPackage(CARPLAY_PKG, null));
            assert "Android Auto".equals(label("aa")) && "CarPlay".equals(label("cp")) && ecarxType("aa") == -1;
            assert pickSession(new boolean[] {false, false}, new long[] {-1, 0}) == 1 && pickSession(new boolean[] {false}, new long[] {-1}) == -1;
            assert pickSession(new boolean[] {true}, new long[] {-1}) == 0;
        }
        assert "other".equals(sourceForPackage(null, "fm"));
        assert "วิทยุ FM".equals(label("fm")) && "Bluetooth".equals(label("bt")) && "USB".equals(label("usb"));
        assert "YouTube Music".equals(label("ytm")) && "สื่อในรถ".equals(label("car")) && "กำลังเล่น".equals(label("other"));
        assert "0:00".equals(fmtTime(0)) && "1:24".equals(fmtTime(84000)) && "3:05".equals(fmtTime(185999)) && "0:00".equals(fmtTime(-5));
        float nan = Float.NaN;
        assert netKw(15000, 0) == 15f && netKw(12, 2) == 10f && Float.isNaN(netKw(0, nan)) && Float.isNaN(netKw(nan, 0));
        Fresh fr = new Fresh();
        assert Float.isNaN(fr.of(netKw(0, 2), true));
        assert Float.isNaN(fr.of(-2f, false)) && charge(new Fresh().of(2.7f, true), nan, 0, 13, nan, nan, 0, 0f, nan) == null;
        assert fr.of(-6f, false) == -6f && fr.of(-2f, false) == -2f && Float.isNaN(fr.of(-2f, true)); // a new charge changes the value
        assert new Fresh().of(2.7f, false) == 2.7f; // charging before the first drive
        assert "88.00".equals(freqIn(null, "FM-88.00MHz")) && "106.5".equals(freqIn("ไม่ทราบชื่อสถานี", "FM 106.5 MHz")) && freqIn("ไม่ทราบชื่อสถานี", null) == null;
        assert "4G".equals(netName("13")) && "3G".equals(netName("3")) && "เน็ตซิม".equals(netName("")) && "เน็ตซิม".equals(netName("0"));
        assert "--".equals(cellText(-1)) && "ไม่มีสัญญาณ".equals(cellText(0)) && "แรงมาก".equals(cellText(4));
        assert "ต่อแล้ว".equals(wifiText(0)) && "ปิดอยู่".equals(wifiText(WIFI_OFF)) && "ไม่ได้ต่อ".equals(wifiText(WIFI_NONE)) && "Hotspot".equals(wifiText(WIFI_HOTSPOT));
        assert "−59 dBm".equals(dbm(27)) && "−113 dBm".equals(dbm(0)) && "-- dBm".equals(dbm(99)) && "-- dBm".equals(dbm(Integer.MIN_VALUE));
        assert "TrueMove H".equals(operator("52004")) && "46000".equals(operator("46000")) && "--".equals(operator("N/A")) && "--".equals(operator("00000"));
        assert "--".equals(orDash("")) && "--".equals(orDash(null)) && "x".equals(orDash("x"));
        assert "12.3".equals(fmtKw(-12.34f)) && "0.0".equals(fmtKw(0f));
        assert !watchdogTrip(100, 100, 200, 200) && watchdogTrip(100, 101, 200, 200) && watchdogTrip(100, 100, 200, -1);
        assert watchdogTrip(100, -1, 200, 200) && !watchdogTrip(-1, 5, 0, 7) && !watchdogTrip(-1, -1, -1, -1);
        assert primaryRight(1920) == 1164 && isFull(1200) && !isFull(1199) && !disableAfter(1) && disableAfter(2);
        assert "a.b".equals(cmdName(new byte[] {'a', '.', 'b', 0, 'x'}, 5)) && "".equals(cmdName(new byte[0], 0)) && "ab".equals(cmdName(new byte[] {'a', 'b'}, 2));
        assert "fm".equals(ecarxSource(3)) && "fm".equals(ecarxSource(33)) && "am".equals(ecarxSource(4)) && "am".equals(ecarxSource(34));
        assert "dab".equals(ecarxSource(11)) && "usb".equals(ecarxSource(0)) && "usb".equals(ecarxSource(1)) && "bt".equals(ecarxSource(2));
        assert "car".equals(ecarxSource(6)) && "fm".equals(ecarxSource(12)) && "car".equals(ecarxSource(-1));
        assert "วิทยุ AM".equals(label("am")) && "วิทยุ DAB".equals(label("dab"));
        assert "95.5".equals(fmtFreq("95500", "fm")) && "95.5".equals(fmtFreq("95.5", "fm")) && "1080".equals(fmtFreq("1080", "am"));
        assert "88.75".equals(fmtFreq("88.75", "fm")) && "88.75".equals(fmtFreq("88750", "fm")) && "88.0".equals(fmtFreq("88.00", "fm")) && "88.25".equals(fmtFreq("88.25", "fm"));
        assert "--".equals(fmtFreq(null, "fm")) && "--".equals(fmtFreq("  ", "am")) && "x".equals(fmtFreq("x", "fm"));
        assert "MHz".equals(freqUnit("fm")) && "kHz".equals(freqUnit("am")) && "".equals(freqUnit("dab"));
        assert indexOfId(new long[] {5, 9}, 9) == 1 && indexOfId(new long[] {5, 9}, 5) == 0 && indexOfId(new long[] {5, 9}, 7) == -1;
        assert indexOfId(new long[] {-1}, -1) == -1 && indexOfId(new long[0], 3) == -1;
        assert ecarxType("fm") == 12 && ecarxType("bt") == 2 && ecarxType("usb") == 1 && ecarxType("ytm") == -1;
        assert needsPlay(3, 3, false) && needsPlay(3, 12, false) && needsPlay(12, 3, false) && !needsPlay(3, 3, true) && !needsPlay(2, 3, false);
        assert switched(3, 12, true) && switched(12, 12, true) && !switched(12, 2, true) && !switched(12, 12, false);
        assert switched(2, 2, true) && !switched(2, 2, false) && !switched(1, 2, true);
        String radio = "com.flyme.auto.localmusic.radio";
        assert effectiveType(2, 3, radio) == 2 && effectiveType(-1, 1, radio) == 1 && effectiveType(-1, -1, radio) == 12;
        assert effectiveType(-1, -1, "com.flyme.auto.localmusic.bluetooth") == 2 && effectiveType(-1, -1, "com.flyme.auto.localmusic.usb") == 1;
        assert effectiveType(-1, -1, "com.foo") == -1 && effectiveType(-1, -1, null) == -1;
        assert pickSession(new boolean[0], new long[0]) == -1 && pickSession(new boolean[2], new long[2]) == 0;
        assert pickSession(new boolean[2], new long[] {3, 9}) == 1 && pickSession(new boolean[] {false, true}, new long[] {9, 0}) == 1;
        assert useEcarx(true, true, 0, 9, false) && !useEcarx(false, true, 9, 0, true);
        assert useEcarx(false, false, 0, 0, true) && !useEcarx(false, false, 0, 0, false);
        assert useEcarx(false, false, 9, 3, false) && !useEcarx(false, false, 3, 9, true) && !useEcarx(false, false, 0, 9, true);
        assert connState("connected") == Boolean.TRUE && connState("disconnected") == Boolean.FALSE;
        assert connState(null) == null && connState("") == null && connState("x") == null;
        assert !english("auto", "th") && english("auto", "en") && english("auto", "zh") && !english("th", "en") && english("en", "th");
        en = true;
        assert "Full in 13 h 59 min".equals(chargeLeft(839)) && "Limit 13 A".equals(chargeMax(new Charge(false, 12.6f, 195f, 2.4f, 13f, 839f))) && "Not connected".equals(wifiText(WIFI_NONE));
        en = false;
        assert darkTheme("auto", 32) && !darkTheme("auto", 16) && darkTheme("auto", 0) && !darkTheme("day", 32) && darkTheme("night", 16);
        assert gearIndex(nan, nan, 4) == 0 && gearIndex(nan, nan, 1) == 2 && gearIndex(nan, nan, 8) == 3 && gearIndex(nan, nan, 2) == 1;
        assert gearIndex(4, 1, nan) == 0 && gearIndex(4, 4, nan) == 3 && gearIndex(1, 1, nan) == 0 && gearIndex(8, 4, nan) == 3 && gearIndex(0, nan, 4) == 0 && gearIndex(nan, 1, nan) == 0;
        assert gearIndex(nan, nan, nan) == -1 && gearIndex(nan, nan, 3) == -1;
        assert levelIndex(1) == 0 && levelIndex(3) == 2 && levelIndex(0) == -1 && levelIndex(4) == -1 && levelIndex(nan) == -1;
        // charging: the values the car sent on 2026-12-30, its own page said 12.6 A, 195.2 V, 2.4 kW, limit 13 A, 13 h 59 min
        Charge c = charge(2.4f, 0, 12.6f, 195.2f, 13, 839, 0, 0f, nan);
        assert !c.dc && c.amps == 12.6f && c.kw == 2.4f && c.limit == 13f && "12.6".equals(chargeValue(c)) && "195 V · 2.4 kW".equals(chargeDetail(c));
        assert "จำกัดไว้ 13 A".equals(chargeMax(c)) && "เต็มใน 13 ชม. 59 นาที".equals(chargeLeft(c.fullMin)) && Math.abs(c.fraction() - 12.6f / 13f) < 0.001f;
        assert "เต็มใน 2 ชม. ".equals(chargeLeft(120)) && "เต็มใน 45 นาที".equals(chargeLeft(45)) && "".equals(chargeLeft(0));
        assert c.same(charge(2.4f, 0, 12.61f, 195.4f, 13, 839, 0, 0f, nan)) && !c.same(charge(2.4f, 0, 12.6f, 188f, 13, 839, 0, 0f, nan));
        c = charge(nan, nan, nan, nan, 13, nan, 0, 0f, nan);     // only the limit setting: not charging
        assert c == null && charge(nan, nan, 0f, 0f, 13, 839, 0, 0f, nan) == null;
        assert charge(2.3f, 0, 0f, 0f, 13, 839, 0, 0f, nan) == null; // unplugged, last AC power still there
        assert charge(3.2f, 0, 15f, 218.3f, 16, 0, 0, 0f, nan) == null && charge(3.2f, 0, 15f, 218.3f, 16, 1, 0, 0f, nan) != null; // full, read in the car on 2026-12-31
        assert charge(nan, 48000, nan, nan, 13, 0, 0, 0f, nan) != null; // DC: not known whether the car sends a time
        c = charge(2.3f, nan, nan, nan, nan, nan, 0, 0f, nan);   // no amps: kW is the big number, nothing is guessed
        assert !c.dc && "2.3".equals(chargeValue(c)) && !c.showAmps() && "กำลังไฟ".equals(chargeDetail(c)) && "".equals(chargeMax(c)) && c.fullMin == 0;
        c = charge(nan, 48000, nan, nan, 13, 30, -1, 0f, nan);   // DC in W
        assert c.dc && c.kw == 48f && c.limit == 0f && c.fullMin == 30 && "48.0".equals(chargeValue(c)) && "สูงสุด 70 kW".equals(chargeMax(c)) && c.fraction() == 48f / 70f;
        c = charge(nan, nan, 120, 350, nan, 65535, 0, 0f, nan);  // 42 kW by amps and volts = DC; an invalid time is dropped
        assert c.dc && c.kw == 42f && "350 V · 120.0 A".equals(chargeDetail(c)) && c.fullMin == 0;
        c = charge(nan, nan, nan, nan, nan, nan, 0, 0f, -30f);   // pack power only
        assert c.dc && c.kw == 30f && charge(nan, nan, nan, nan, nan, nan, -1, 0f, -10f) != null; // gear unreadable but standing
        assert charge(nan, nan, 12, 188, nan, nan, 3, 0f, nan) == null && charge(nan, nan, 12, 188, nan, nan, 0, 5f, nan) == null  // D, moving
                && charge(nan, nan, 12, 188, nan, nan, -1, nan, nan) == null && charge(0, 0, 0.3f, 188, 0, nan, 0, 0f, -0.4f) == null; // not provably parked, no current
        Live l0 = sim(0), l5 = sim(5), l25 = sim(25), l45 = sim(45), l65 = sim(65), l80 = sim(80);
        assert l0.gear == 3 && l0.speed == 0f && l5.speed == 40f && l0.charge == null;
        assert l25.gear == 0 && l25.speed == 0f && l25.charge == null;
        assert l45.charge != null && !l45.charge.dc && "12.6".equals(chargeValue(l45.charge)) && l45.charge.fullMin == 839;
        assert l65.charge != null && l65.charge.dc && "52.0".equals(chargeValue(l65.charge)) && l65.charge.fullMin == 15;
        assert l80.gear == 3 && l80.charge == null;
        assert trips(0, 0, 1_800_000_000_000L) == 1 && trips(1, 1000, 601_000) == 2 && trips(2, 1000, 601_001) == 1 && trips(2, 5000, 4999) == 1;
        assert !disableAfterTrips(2) && disableAfterTrips(3);
        float[][] m = {{1029, 55.01f, 57}, {1046, 55.91f, 58}, {800, 42.41f, 45}, {611, 31.84f, 34}, {497, 25.43f, 27}, {324, 17.66f, 18}}; // car
        for (float[] r : m) {
            SpeedPick sp = new SpeedPick();
            sp.sample(r[1]);
            assert sp.shown(r[1], r[0]) == r[2];
        }
        SpeedPick sp = new SpeedPick();
        sp.sample(50f);
        for (int n = 0; n < 10000; n++) assert sp.shown(50f, 924f) == 51f; // 51.975, steady cruise without events
        assert sp.shown(51.9f, 924f) == 51f && sp.shown(48.1f, 924f) == 51f;
        assert sp.shown(52.1f, 924f) == 52f && sp.shown(47.9f, 924f) == 48f; // drifted: perf, rounded
        sp.sample(52.1f);
        assert sp.shown(52.1f, 960f) == 54f; // next event restores at once
        assert sp.shown(52.1f, 1400f) == 52f && sp.shown(52.1f, 500f) == 52f && sp.shown(52.1f, 960f) == 54f; // implausible -> perf
        assert sp.shown(50.4f, nan) == 50f && sp.shown(50.5f, nan) == 51f && Float.isNaN(sp.shown(nan, 924f));
        assert sp.shown(0.5f, 9f) == 0f && sp.shown(1.2f, 0f) == 1f; // moving never shows 0
        for (int v = 50; v >= 0; v--) { // braking, IPK trailing by one step
            if (v % 2 == 0) sp.sample(v);
            assert sp.shown(v, (v + 1) / SpeedPick.IPK_KMH) <= v * 1.12f + 5f;
        }
        assert sp.shown(0f, 18f) == 0f;
        sp = new SpeedPick();
        assert sp.shown(50f, 924f) == 51f; // IPK before the first sample with perf
        sp.sample(nan);
        assert sp.shown(50f, 924f) == 51f;
        Live la = new Live(), lb = new Live();
        assert la.same(lb) && !la.same(null); // NaN speed included
        lb.speed = 85f;
        assert !la.same(lb);
        la.speed = 85f;
        la.charge = new Charge(true, 0f, 0f, 50f, 0f, 30);
        assert !la.same(lb) && !lb.same(la);
        lb.charge = new Charge(true, 0f, 0f, 50f, 0f, 30);
        assert la.same(lb);
        lb.charge = new Charge(true, 0f, 0f, 51f, 0f, 30);
        assert !la.same(lb);
        // marquee: text 500 in 300, gap 48, 40 px/s -> hold 2000, 5000 to the end, hold 1500, 8700 to wrap
        assert marqueeOffset(9999, 300, 300, 48, 40) == 0f && marqueeOffset(9999, 100, 300, 48, 40) == 0f;
        assert marqueeOffset(0, 500, 300, 48, 40) == 0f && marqueeOffset(1999, 500, 300, 48, 40) == 0f;
        assert marqueeOffset(3000, 500, 300, 48, 40) == 40f;
        assert marqueeOffset(7000, 500, 300, 48, 40) == 200f && marqueeOffset(8499, 500, 300, 48, 40) == 200f; // last pixel at the right edge
        assert marqueeOffset(9500, 500, 300, 48, 40) == 240f;
        assert Math.abs(marqueeOffset(17199, 500, 300, 48, 40) - 548f) < 0.1f; // second copy at the left edge...
        assert marqueeOffset(17200, 500, 300, 48, 40) == 0f && marqueeOffset(19199, 500, 300, 48, 40) == 0f; // ...which is offset 0
        for (long t = 1; t < 40000; t++) { // never backwards and no jump except the invisible wrap
            float a0 = marqueeOffset(t - 1, 500, 300, 48, 40), b0 = marqueeOffset(t, 500, 300, 48, 40);
            assert b0 >= a0 && b0 - a0 < 0.1f || b0 == 0f && a0 > 547.9f;
            long hold = marqueeHold(t - 1, 500, 300, 48, 40); // sleeping that long skips no movement
            assert hold == 0 || marqueeOffset(t - 1 + hold, 500, 300, 48, 40) == a0 && marqueeHold(t - 1 + hold, 500, 300, 48, 40) == 0;
        }
        System.out.println("Logic OK");
    }
}
