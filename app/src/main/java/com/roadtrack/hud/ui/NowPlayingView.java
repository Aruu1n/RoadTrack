package com.roadtrack.hud.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.text.TextPaint;
import android.text.TextUtils;
import android.util.AttributeSet;
import android.view.View;

import com.roadtrack.hud.media.NowPlaying;

/**
 * The "Now playing" box: a note icon, the song in white, the artist in grey and a thin progress
 * line. Text sizes follow the box size, so it can be resized like the other boxes.
 */
public class NowPlayingView extends View {

    private static final int WHITE = 0xFFF2F4F7, GREY = 0xFF9BA1A8, DIM = 0xFF3A4047, CYAN = 0xFF1AF0FF;

    private final TextPaint title = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint artist = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final Paint icon = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bar = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF r = new RectF();
    private NowPlaying.Track track;
    private boolean noAccess;

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            invalidate();
            if (track != null && track.playing && isAttachedToWindow()) postDelayed(this, 1000);
        }
    };

    public NowPlayingView(Context c) {
        this(c, null);
    }

    public NowPlayingView(Context c, AttributeSet a) {
        super(c, a);
        title.setColor(WHITE);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        artist.setColor(GREY);
        artist.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
        icon.setStyle(Paint.Style.STROKE);
        icon.setStrokeCap(Paint.Cap.ROUND);
        bar.setStrokeCap(Paint.Cap.ROUND);
    }

    public void setTrack(NowPlaying.Track t) {
        track = t;
        noAccess = false;
        removeCallbacks(tick);
        invalidate();
        if (t != null && t.playing) postDelayed(tick, 1000);
    }

    public void setNoAccess() {
        track = null;
        noAccess = true;
        invalidate();
    }

    @Override
    protected void onDetachedFromWindow() {
        removeCallbacks(tick);
        super.onDetachedFromWindow();
    }

    @Override
    protected void onDraw(Canvas c) {
        float w = getWidth() - getPaddingLeft() - getPaddingRight();
        float h = getHeight() - getPaddingTop() - getPaddingBottom();
        if (w <= 0 || h <= 0) return;
        float x0 = getPaddingLeft(), y0 = getPaddingTop();
        // Two lines of text plus the progress line, fitted to the box.
        float s = Math.min(h, w / 5f);
        float iconSize = s * 0.62f;
        float gap = s * 0.22f;
        boolean playing = track != null && track.playing;

        // Note icon, cyan while playing.
        icon.setColor(playing ? CYAN : GREY);
        icon.setStrokeWidth(Math.max(2f, iconSize * 0.09f));
        float ix = x0 + iconSize * 0.15f, iy = y0 + (h - iconSize) / 2f;
        drawNote(c, ix, iy, iconSize);

        float tx = ix + iconSize + gap;
        float tw = x0 + w - tx;
        if (tw <= 0) return;
        String t1, t2;
        if (track != null) {
            t1 = track.title;
            t2 = track.artist.isEmpty() ? track.app : track.artist;
            if (!track.playing) t2 = t2.isEmpty() ? "Paused" : t2 + " \u00B7 paused";
        } else {
            t1 = "Nothing playing";
            t2 = noAccess ? "Needs notification access" : "";
        }
        title.setTextSize(s * 0.42f);
        artist.setTextSize(s * 0.30f);
        title.setColor(track != null ? WHITE : GREY);
        float lineH = title.getTextSize() * 1.15f + artist.getTextSize() * 1.2f;
        boolean progress = track != null && track.durationMs > 0 && track.positionMs >= 0;
        float barGap = progress ? s * 0.12f : 0;
        float top = y0 + (h - lineH - barGap) / 2f;
        float b1 = top - title.ascent();
        c.drawText(TextUtils.ellipsize(t1, title, tw, TextUtils.TruncateAt.END).toString(), tx, b1, title);
        float b2 = b1 + title.descent() + artist.getTextSize() * 1.05f;
        if (!t2.isEmpty()) c.drawText(TextUtils.ellipsize(t2, artist, tw, TextUtils.TruncateAt.END).toString(), tx, b2, artist);
        if (progress) {
            float by = b2 + artist.descent() + barGap * 0.8f;
            float sw = Math.max(2f, s * 0.04f);
            bar.setStrokeWidth(sw);
            bar.setColor(DIM);
            c.drawLine(tx, by, tx + tw, by, bar);
            float f = Math.max(0f, Math.min(1f, track.positionNow() / (float) track.durationMs));
            bar.setColor(playing ? CYAN : GREY);
            if (f > 0) c.drawLine(tx, by, tx + tw * f, by, bar);
        }
    }

    /** Two beamed eighth notes. */
    private void drawNote(Canvas c, float x, float y, float s) {
        float headW = s * 0.30f, headH = s * 0.22f;
        float lx = x + s * 0.05f, rx = x + s * 0.60f;
        float ly = y + s * 0.80f, ry = y + s * 0.68f;
        r.set(lx, ly - headH / 2, lx + headW, ly + headH / 2);
        c.drawOval(r, icon);
        r.set(rx, ry - headH / 2, rx + headW, ry + headH / 2);
        c.drawOval(r, icon);
        float ls = lx + headW, rs = rx + headW;
        c.drawLine(ls, ly, ls, y + s * 0.18f, icon);
        c.drawLine(rs, ry, rs, y + s * 0.06f, icon);
        c.drawLine(ls, y + s * 0.18f, rs, y + s * 0.06f, icon);
    }
}
