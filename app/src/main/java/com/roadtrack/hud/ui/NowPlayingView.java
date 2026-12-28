package com.roadtrack.hud.ui;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.text.TextPaint;
import android.text.TextUtils;
import android.util.AttributeSet;
import android.view.View;

import com.roadtrack.hud.media.NowPlaying;

import java.util.Locale;

/**
 * Now playing: the album cover on the left; the app in small letters, the song and the artist
 * on the right; a thin progress line in a colour taken from the cover, with the time left.
 *
 * As a box (the default) it has no background and everything follows the box size. As the
 * pop-up ({@link #setCard}) it sits on a black card over the map and shows and hides itself.
 */
public class NowPlayingView extends View {

    private static final int WHITE = 0xFFF2F4F7, GREY = 0xFF9BA1A8, DIM = 0xFF2A2F35, CYAN = 0xFF1AF0FF;
    private static final int TILE = 0xFF14181C, EDGE = 0xFF262B31, CARD = 0xF2000000;
    private static final long FADE_MS = 220;
    // Sizes as parts of the cover's side.
    private static final float LABEL = 0.15f, TITLE = 0.29f, ARTIST = 0.21f, TIME = 0.15f, GAP = 0.18f;

    private final float d;
    private final TextPaint label = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint title = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint artist = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint time = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final Paint icon = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bar = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint edge = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint art = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final RectF cover = new RectF();
    private final RectF oval = new RectF();
    private final Path card = new Path();
    private final Matrix m = new Matrix();
    private ColorFilter pausedFilter;

    private NowPlaying.Track track;
    private boolean noAccess;
    private boolean isCard, shown;
    private int maxWidthPx = Integer.MAX_VALUE;
    private Bitmap shaderFor;

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            invalidate();
            if (track != null && track.playing && isAttachedToWindow()) postDelayed(this, 1000);
        }
    };
    private final Runnable autoHide = this::hide;

    public NowPlayingView(Context c) {
        this(c, null);
    }

    public NowPlayingView(Context c, AttributeSet a) {
        super(c, a);
        d = getResources().getDisplayMetrics().density;
        label.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        label.setLetterSpacing(0.16f);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        artist.setColor(GREY);
        artist.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
        time.setColor(GREY);
        time.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
        time.setFontFeatureSettings("tnum");
        time.setTextAlign(Paint.Align.RIGHT);
        icon.setStyle(Paint.Style.STROKE);
        icon.setStrokeCap(Paint.Cap.ROUND);
        bar.setStrokeCap(Paint.Cap.ROUND);
        edge.setStyle(Paint.Style.STROKE);
        edge.setColor(EDGE);
    }

    // ------------------------------------------------------------ data

    public void setTrack(NowPlaying.Track t) {
        boolean resize = isCard && (t == null || track == null || !t.title.equals(track.title) || !t.artist.equals(track.artist));
        track = t;
        if (resize) requestLayout();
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

    // ------------------------------------------------------------ pop-up

    /** Makes this the pop-up: a black card, hidden until {@link #show}. */
    public void setCard(boolean card) {
        isCard = card;
        if (card) {
            setAlpha(0f);
            setVisibility(INVISIBLE);
        }
        requestLayout();
    }

    public void setMaxWidthPx(int px) {
        if (px == maxWidthPx) return;
        maxWidthPx = px;
        requestLayout();
    }

    public void show(NowPlaying.Track t, long holdMs) {
        setTrack(t);
        removeCallbacks(autoHide);
        postDelayed(autoHide, holdMs);
        if (shown) return;
        shown = true;
        setVisibility(VISIBLE);
        animate().cancel();
        setTranslationY(-10 * d);
        animate().alpha(1f).translationY(0).setDuration(FADE_MS).withEndAction(null).start();
    }

    public void hide() {
        removeCallbacks(autoHide);
        if (!shown) return;
        shown = false;
        animate().cancel();
        animate().alpha(0f).translationY(-10 * d).setDuration(FADE_MS)
                .withEndAction(() -> setVisibility(INVISIBLE)).start();
    }

    @Override
    protected void onMeasure(int wSpec, int hSpec) {
        if (!isCard) {
            super.onMeasure(wSpec, hSpec);
            return;
        }
        int max = Math.min(maxWidthPx, MeasureSpec.getMode(wSpec) == MeasureSpec.UNSPECIFIED
                ? Integer.MAX_VALUE : MeasureSpec.getSize(wSpec));
        // As wide as the song needs, between 260 and 360 dp.
        float s = 64 * d;
        title.setTextSize(s * TITLE);
        artist.setTextSize(s * ARTIST);
        float text = 0;
        if (track != null) text = Math.max(title.measureText(track.title), artist.measureText(track.artist));
        float want = 10 * d + s + s * GAP + text + 10 * d;
        int w = (int) Math.max(260 * d, Math.min(want, 360 * d));
        setMeasuredDimension(Math.min(max, w), (int) (84 * d));
    }

    @Override
    protected void onDetachedFromWindow() {
        removeCallbacks(tick);
        removeCallbacks(autoHide);
        super.onDetachedFromWindow();
    }

    // ------------------------------------------------------------ drawing

    @Override
    protected void onDraw(Canvas c) {
        float x0, y0, w, h;
        if (isCard) {
            float cw = getWidth(), ch = getHeight();
            chamfer(cw, ch, 12 * d);
            fill.setColor(CARD);
            c.drawPath(card, fill);
            edge.setStrokeWidth(Math.max(1f, d));
            c.drawPath(card, edge);
            float pad = 10 * d;
            x0 = pad;
            y0 = pad;
            w = cw - 2 * pad;
            h = ch - 2 * pad;
        } else {
            x0 = getPaddingLeft();
            y0 = getPaddingTop();
            w = getWidth() - getPaddingLeft() - getPaddingRight();
            h = getHeight() - getPaddingTop() - getPaddingBottom();
        }
        if (w <= 0 || h <= 0) return;

        boolean playing = track != null && track.playing;
        int accent = track != null && track.accent != 0 ? track.accent : CYAN;

        // The cover: a square as tall as the content, slightly rounded.
        float s = Math.min(h, w * 0.30f);
        float top = y0 + (h - s) / 2f;
        cover.set(x0, top, x0 + s, top + s);
        float corner = s * 0.08f;
        Bitmap b = track != null ? track.art : null;
        if (b != null && !b.isRecycled()) {
            if (b != shaderFor) {
                art.setShader(new BitmapShader(b, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP));
                shaderFor = b;
            }
            float k = Math.max(s / b.getWidth(), s / b.getHeight());
            m.setScale(k, k);
            m.postTranslate(cover.left + (s - b.getWidth() * k) / 2f, cover.top + (s - b.getHeight() * k) / 2f);
            art.getShader().setLocalMatrix(m);
            art.setColorFilter(playing ? null : paused());
            c.drawRoundRect(cover, corner, corner, art);
        } else {
            fill.setColor(TILE);
            c.drawRoundRect(cover, corner, corner, fill);
            icon.setStrokeWidth(Math.max(2f, s * 0.035f));
            icon.setColor(playing ? accent : GREY);
            float n = s * 0.46f;
            drawNote(c, cover.centerX() - n / 2f, cover.centerY() - n / 2f, n);
        }

        // Text column; in a wide box it stops at about five covers, so the line stays short.
        float tx = cover.right + s * GAP;
        float right = isCard ? x0 + w : Math.min(x0 + w, x0 + s * 5.5f);
        float tw = right - tx;
        if (tw <= s * 0.4f) return;

        String app = track != null && !track.app.isEmpty() ? track.app : "Music";
        String l1, t1, t2;
        if (track != null) {
            l1 = (playing ? app : "Paused \u00B7 " + app).toUpperCase(Locale.ROOT);
            t1 = track.title;
            t2 = track.artist;
        } else {
            l1 = "NOW PLAYING";
            t1 = "Nothing playing";
            t2 = noAccess ? "Needs notification access" : "";
        }

        label.setTextSize(s * LABEL);
        title.setTextSize(s * TITLE);
        artist.setTextSize(s * ARTIST);
        time.setTextSize(s * TIME);
        title.setColor(track != null ? WHITE : GREY);
        label.setColor(playing ? accent : GREY);

        // The app at the top of the cover, the progress line at its bottom, song and artist between.
        float bLabel = cover.top - label.ascent() * 0.92f;
        c.drawText(TextUtils.ellipsize(l1, label, tw, TextUtils.TruncateAt.END).toString(), tx, bLabel, label);

        boolean progress = track != null && track.durationMs > 0 && track.positionMs >= 0;
        float sw = Math.max(2f, s * 0.03f);
        float barY = cover.bottom - sw / 2f;
        float textBottom = progress ? barY - s * 0.13f : cover.bottom;
        float bArtist = textBottom - artist.descent();
        float bTitle = bArtist - artist.getTextSize() * 1.25f;
        c.drawText(TextUtils.ellipsize(t1, title, tw, TextUtils.TruncateAt.END).toString(), tx, bTitle, title);
        if (!t2.isEmpty()) {
            c.drawText(TextUtils.ellipsize(t2, artist, tw, TextUtils.TruncateAt.END).toString(), tx, bArtist, artist);
        }

        if (progress) {
            long pos = track.positionNow();
            String left = "-" + clock(Math.max(0, track.durationMs - pos));
            float barEnd = right - time.measureText("-00:00") - s * 0.08f;
            bar.setStrokeWidth(sw);
            bar.setColor(DIM);
            c.drawLine(tx, barY, barEnd, barY, bar);
            float f = Math.max(0f, Math.min(1f, pos / (float) track.durationMs));
            bar.setColor(playing ? accent : GREY);
            if (f > 0) c.drawLine(tx, barY, tx + (barEnd - tx) * f, barY, bar);
            c.drawText(left, right, barY - (time.ascent() + time.descent()) / 2f, time);
        }
    }

    private ColorFilter paused() {
        if (pausedFilter == null) {
            ColorMatrix cm = new ColorMatrix();
            cm.setSaturation(0.2f);
            ColorMatrix dark = new ColorMatrix();
            dark.setScale(0.55f, 0.55f, 0.55f, 1f);
            cm.postConcat(dark);
            pausedFilter = new ColorMatrixColorFilter(cm);
        }
        return pausedFilter;
    }

    private static String clock(long ms) {
        long sec = ms / 1000;
        return String.format(Locale.ROOT, "%d:%02d", sec / 60, sec % 60);
    }

    private void chamfer(float w, float h, float k) {
        card.reset();
        card.moveTo(k, 0);
        card.lineTo(w - k, 0);
        card.lineTo(w, k);
        card.lineTo(w, h - k);
        card.lineTo(w - k, h);
        card.lineTo(k, h);
        card.lineTo(0, h - k);
        card.lineTo(0, k);
        card.close();
    }

    /** Two beamed eighth notes. */
    private void drawNote(Canvas c, float x, float y, float s) {
        float headW = s * 0.30f, headH = s * 0.22f;
        float lx = x + s * 0.05f, rx = x + s * 0.60f;
        float ly = y + s * 0.80f, ry = y + s * 0.68f;
        oval.set(lx, ly - headH / 2, lx + headW, ly + headH / 2);
        c.drawOval(oval, icon);
        oval.set(rx, ry - headH / 2, rx + headW, ry + headH / 2);
        c.drawOval(oval, icon);
        float ls = lx + headW, rs = rx + headW;
        c.drawLine(ls, ly, ls, y + s * 0.18f, icon);
        c.drawLine(rs, ry, rs, y + s * 0.06f, icon);
        c.drawLine(ls, y + s * 0.18f, rs, y + s * 0.06f, icon);
    }
}
