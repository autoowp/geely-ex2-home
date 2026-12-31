package com.ex2.launcher;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.os.SystemClock;
import android.text.Layout;
import android.text.StaticLayout;
import android.widget.TextView;

/**
 * Song title: when too long and playing, scrolls one way with holds at the start and at the end (Logic.marqueeOffset).
 * Otherwise a plain ellipsized TextView. It redraws itself only while drawn, so hidden / stopped / detached costs nothing.
 */
final class TitleView extends TextView {
    private static final int GAP_DP = 48, DP_PER_S = 40;
    private Layout full; // the whole title on one line, spans included
    private String shownText; // no initializer: TextView's constructor already calls setText
    private long start;
    private boolean playing;

    TitleView(Context c) { super(c); }

    @Override public void setText(CharSequence t, BufferType type) {
        super.setText(t, type);
        full = null;
        String s = String.valueOf(t);
        if (!s.equals(shownText)) { // metadata callbacks repeat the title: only a new one restarts
            shownText = s;
            start = SystemClock.uptimeMillis();
            setContentDescription(s);
        }
    }

    void setPlaying(boolean p) {
        if (p == playing) return;
        playing = p;
        start = SystemClock.uptimeMillis();
        invalidate();
    }

    @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
        super.onSizeChanged(w, h, ow, oh);
        start = SystemClock.uptimeMillis();
    }

    @Override protected void onDraw(Canvas c) {
        int left = getCompoundPaddingLeft(), w = getWidth() - left - getCompoundPaddingRight();
        if (!playing || !ValueAnimator.areAnimatorsEnabled()) { super.onDraw(c); return; }
        if (full == null) full = new StaticLayout(getText(), getPaint(), (int) Math.ceil(Layout.getDesiredWidth(getText(), getPaint())),
                Layout.Alignment.ALIGN_NORMAL, 1f, 0f, getIncludeFontPadding());
        float textW = full.getLineWidth(0);
        if (textW <= w) { super.onDraw(c); return; }
        float d = getResources().getDisplayMetrics().density, gap = GAP_DP * d;
        long t = SystemClock.uptimeMillis() - start, hold = Logic.marqueeHold(t, textW, w, gap, DP_PER_S * d);
        float off = Logic.marqueeOffset(t, textW, w, gap, DP_PER_S * d);
        getPaint().setColor(getCurrentTextColor());
        c.save();
        c.clipRect(left, 0, left + w, getHeight());
        c.translate(left - off, getBaseline() - full.getLineBaseline(0));
        full.draw(c);
        c.translate(textW + gap, 0);
        full.draw(c); // the start follows the tail
        c.restore();
        if (hold > 0) postInvalidateDelayed(hold);
        else postInvalidateOnAnimation();
    }
}
