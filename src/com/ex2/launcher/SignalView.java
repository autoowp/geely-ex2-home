package com.ex2.launcher;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.View;

/** Level 0..4 as four rising bars or as a Wi-Fi fan; the fan also draws Logic.WIFI_HOTSPOT (rings) and WIFI_OFF (crossed out). */
final class SignalView extends View {
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Pal pal;
    private final boolean fan;
    private int level;

    SignalView(Context c, Pal pal, boolean fan) {
        super(c);
        this.pal = pal;
        this.fan = fan;
        p.setStrokeCap(Paint.Cap.ROUND);
    }

    void setLevel(int l) { if (l != level) { level = l; invalidate(); } }

    @Override protected void onDraw(Canvas c) {
        float w = getWidth(), h = getHeight(), u = w / 7f; // 4 bars + 3 gaps
        float f = h / 8f, y = h - f; // fan: a dot 2 wide, then gap and arc 1 wide each, three times
        if (fan && level == Logic.WIFI_HOTSPOT) {
            p.setColor(pal.text);
            p.setStyle(Paint.Style.FILL);
            c.drawCircle(w / 2, h * 0.56f, h * 0.12f, p);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(h * 0.11f);
            for (float r = h * 0.28f; r < h * 0.5f; r += h * 0.21f) c.drawArc(w / 2 - r, h * 0.56f - r, w / 2 + r, h * 0.56f + r, 135, 270, false, p);
            return;
        }
        for (int i = 0; i < 4; i++) {
            p.setColor(i < level ? pal.text : pal.text3);
            p.setStyle(fan && i > 0 ? Paint.Style.STROKE : Paint.Style.FILL);
            if (!fan) c.drawRoundRect(2 * u * i, h * (3 - i) / 5f, 2 * u * i + u, h, u / 3, u / 3, p);
            else if (i == 0) c.drawCircle(w / 2, y, f, p);
            else {
                float r = (2 * i + 0.5f) * f;
                p.setStrokeWidth(f);
                c.drawArc(w / 2 - r, y - r, w / 2 + r, y + r, 225, 90, false, p);
            }
        }
        if (fan && level == Logic.WIFI_OFF) {
            p.setStyle(Paint.Style.STROKE);
            p.setColor(pal.dark ? 0xFF15191F : 0xFFFFFFFF); // gap around the stroke, in the strip's colour
            p.setStrokeWidth(u * 1.5f);
            c.drawLine(w * 0.18f, h * 0.06f, w * 0.82f, h * 0.94f, p);
            p.setColor(pal.text2);
            p.setStrokeWidth(u * 0.55f);
            c.drawLine(w * 0.18f, h * 0.06f, w * 0.82f, h * 0.94f, p);
        }
    }
}
