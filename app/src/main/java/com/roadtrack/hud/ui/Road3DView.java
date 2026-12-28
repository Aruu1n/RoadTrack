package com.roadtrack.hud.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.util.AttributeSet;
import android.view.View;

import com.roadtrack.hud.geo.Geo;
import com.roadtrack.hud.route.Route;

/**
 * 3D BETA pop-up: a small chase-camera view of the road ahead, drawn in real 3D from the
 * route's shape and heights. The road is a glowing ribbon that rises, drops and bends, with
 * a wall down to a floor grid so the height reads at a glance, plus the steepest grade ahead.
 * It shows only while there is a real climb or descent; the main map stays normal 3D.
 */
public class Road3DView extends View {

    private static final int SAMPLES = 80;
    private static final float EXAG_MIN = 3f, EXAG_MAX = 8f, TARGET_RISE = 0.14f; // of the look-ahead
    private static final int BLUE = 0xFF2F80FF, GLOW = 0xFF1F5BFF;

    private final float d;
    private final Paint card = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint edge = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint grid = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint wall = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint post = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glow = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint core = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint car = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint carGlow = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path shape = new Path(), quad = new Path();

    private Route route;
    private double along = Double.NaN, aheadM = 500;
    private double bearingShown = Double.NaN, aheadShown = Double.NaN, exagShown = Double.NaN;

    // Per sample: world x (right), y (up), z (forward) in metres, and the projection.
    private final float[] wx = new float[SAMPLES + 1], wy = new float[SAMPLES + 1], wz = new float[SAMPLES + 1];
    private final float[] sx = new float[SAMPLES + 1], sy = new float[SAMPLES + 1], sz = new float[SAMPLES + 1];
    private final float[] fx = new float[SAMPLES + 1], fy = new float[SAMPLES + 1];
    private final double[] tmp = new double[2];
    private float carR;
    private float camY, camZ, tgtY, tgtZ, focal, fyv, fzv;

    public Road3DView(Context c) {
        this(c, null);
    }

    public Road3DView(Context c, AttributeSet a) {
        super(c, a);
        d = getResources().getDisplayMetrics().density;
        card.setColor(0xFF000000);
        edge.setStyle(Paint.Style.STROKE);
        edge.setStrokeWidth(1.2f * d);
        edge.setColor(0x552F80FF);
        grid.setStyle(Paint.Style.STROKE);
        grid.setStrokeWidth(1f * d);
        grid.setColor(0xFF1A2230);
        wall.setColor(0x332F80FF);
        post.setStyle(Paint.Style.STROKE);
        post.setStrokeWidth(1f * d);
        post.setColor(0x552F80FF);
        for (Paint p : new Paint[]{glow, core}) {
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeCap(Paint.Cap.ROUND);
        }
        glow.setColor(GLOW);
        core.setColor(BLUE);
        car.setColor(0xFFE3141C);
        text.setColor(0xFFF2F4F7);
        text.setTextSize(15 * d);
        text.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        setAlpha(0f);
        setVisibility(GONE);
    }

    public void setRoute(Route r) {
        route = r;
        bearingShown = Double.NaN;
        invalidate();
    }

    /** Car position along the route, metres (called every frame while it moves). */
    public void setProgress(double alongM) {
        along = alongM;
        if (getVisibility() == VISIBLE) invalidate();
    }

    public void setAhead(double m) {
        aheadM = Math.max(150, m);
    }

    public boolean isOpen() {
        return getVisibility() == VISIBLE && getAlpha() > 0;
    }

    private boolean open = false;

    public void open(boolean show) {
        if (show == open) return;
        open = show;
        animate().cancel();
        if (show) {
            setVisibility(VISIBLE);
            setScaleX(0.92f);
            setScaleY(0.92f);
            bearingShown = Double.NaN;
            aheadShown = Double.NaN;
            exagShown = Double.NaN;
            animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(350).withEndAction(null).start();
        } else {
            animate().alpha(0f).scaleX(0.92f).scaleY(0.92f).setDuration(350)
                    .withEndAction(() -> setVisibility(GONE)).start();
        }
    }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        float c = 14 * d;
        shape.reset();
        shape.moveTo(c, 0);
        shape.lineTo(w - c, 0);
        shape.lineTo(w, c);
        shape.lineTo(w, h - c);
        shape.lineTo(w - c, h);
        shape.lineTo(c, h);
        shape.lineTo(0, h - c);
        shape.lineTo(0, c);
        shape.close();
        carR = Math.max(6.5f * d, Math.min(w, h) * 0.024f); // grows with the box (pop-up or whole map)
        float r = carR * 2.5f;
        carGlow.setShader(new RadialGradient(0, 0, r, new int[]{0x99FF1A1A, 0x33FF1A1A, 0x00FF1A1A},
                new float[]{0.3f, 0.6f, 1f}, Shader.TileMode.CLAMP));
    }

    @Override
    protected void onDraw(Canvas canvas) {
        int w = getWidth(), h = getHeight();
        canvas.drawPath(shape, card);
        canvas.drawPath(shape, edge);
        Route r = route;
        if (r == null || !r.hasElevation() || Double.isNaN(along) || w == 0) return;
        canvas.save();
        canvas.clipPath(shape);

        // Eased look-ahead and heading, so the view glides instead of jumping.
        boolean animating = false;
        if (Double.isNaN(aheadShown)) aheadShown = aheadM;
        if (Math.abs(aheadM - aheadShown) > 1) {
            aheadShown += (aheadM - aheadShown) * 0.05;
            animating = true;
        }
        double L = Math.min(aheadShown, r.totalLength() - along);
        if (L < 40) {
            canvas.restore();
            return;
        }
        double lat0, lon0;
        r.pointAt(along, tmp);
        lat0 = tmp[0];
        lon0 = tmp[1];
        r.pointAt(Math.min(r.totalLength(), along + Math.max(20, L * 0.06)), tmp);
        double brg = Geo.bearing(lat0, lon0, tmp[0], tmp[1]);
        if (Double.isNaN(bearingShown)) bearingShown = brg;
        double db = Geo.angleDiff(bearingShown, brg);
        if (Math.abs(db) > 0.1) {
            bearingShown = Geo.smoothAngle(bearingShown, brg, 0.12);
            animating = true;
        }
        double b = Math.toRadians(bearingShown), sinB = Math.sin(b), cosB = Math.cos(b);
        double kx = 111320.0 * Math.cos(Math.toRadians(lat0)), ky = 111320.0;

        // Road ahead in the car's frame; heights relative to the car.
        double hCar = r.elevationAt(along), lo = 0, hi = 0;
        double step = L / SAMPLES;
        for (int i = 0; i <= SAMPLES; i++) {
            double a = along + i * step;
            r.pointAt(a, tmp);
            double east = (tmp[1] - lon0) * kx, north = (tmp[0] - lat0) * ky;
            wz[i] = (float) (east * sinB + north * cosB);
            wx[i] = (float) (east * cosB - north * sinB);
            double rel = r.elevationAt(a) - hCar;
            wy[i] = (float) rel;
            lo = Math.min(lo, rel);
            hi = Math.max(hi, rel);
        }
        double range = hi - lo;
        double exag = range > 1 ? Math.max(EXAG_MIN, Math.min(EXAG_MAX, TARGET_RISE * L / range)) : EXAG_MIN;
        if (Double.isNaN(exagShown)) exagShown = exag;
        if (Math.abs(exag - exagShown) > 0.02) {
            exagShown += (exag - exagShown) * 0.06;
            animating = true;
        }
        float floor = (float) (lo * exagShown) - (float) (L * 0.015);
        for (int i = 0; i <= SAMPLES; i++) wy[i] *= (float) exagShown;

        // Chase camera behind and above the car, looking down the road.
        camZ = (float) (-0.30 * L);
        camY = (float) (0.22 * L + Math.max(0, hi * exagShown * 0.35));
        tgtZ = (float) (0.35 * L);
        tgtY = (float) (0.5 * (lo + hi) * exagShown * 0.6);
        float dy = tgtY - camY, dz = tgtZ - camZ, len = (float) Math.hypot(dy, dz);
        fyv = dy / len;
        fzv = dz / len;
        focal = h * 1.25f;
        float cx = w / 2f, cy = h * 0.40f; // car near the bottom, road and hills above

        // Floor grid: makes distance and height readable.
        for (int j = 0; j <= 6; j++) {
            float z = (float) (L * j / 6.0);
            line3(canvas, (float) -0.7 * (float) L, floor, z, (float) 0.7 * (float) L, floor, z, cx, cy, grid);
        }
        for (int j = -3; j <= 3; j++) {
            float x = (float) (L * 0.2 * j);
            line3(canvas, x, floor, 0, x, floor, (float) L, cx, cy, grid);
        }

        for (int i = 0; i <= SAMPLES; i++) {
            project(wx[i], wy[i], wz[i], cx, cy, i, true);
            float[] p = proj(wx[i], floor, wz[i], cx, cy);
            fx[i] = p[0];
            fy[i] = p[1];
        }
        // Far to near: wall down to the floor, posts, then the glowing road on top.
        for (int i = SAMPLES; i >= 1; i--) {
            if (sz[i] <= 0 || sz[i - 1] <= 0) continue;
            quad.reset();
            quad.moveTo(sx[i], sy[i]);
            quad.lineTo(sx[i - 1], sy[i - 1]);
            quad.lineTo(fx[i - 1], fy[i - 1]);
            quad.lineTo(fx[i], fy[i]);
            quad.close();
            canvas.drawPath(quad, wall);
            if (i % 8 == 0) canvas.drawLine(sx[i], sy[i], fx[i], fy[i], post);
        }
        for (int i = SAMPLES; i >= 1; i--) {
            if (sz[i] <= 0 || sz[i - 1] <= 0) continue;
            float near = Math.min(sz[i], sz[i - 1]);
            float wpx = Math.max(1.5f * d, Math.min(10 * d, (float) (focal * 0.012 * L / near)));
            glow.setStrokeWidth(wpx * 2.4f);
            glow.setAlpha(70);
            canvas.drawLine(sx[i], sy[i], sx[i - 1], sy[i - 1], glow);
            core.setStrokeWidth(wpx);
            canvas.drawLine(sx[i], sy[i], sx[i - 1], sy[i - 1], core);
        }
        // The car.
        canvas.save();
        canvas.translate(sx[0], sy[0]);
        canvas.drawCircle(0, 0, carR * 2.5f, carGlow);
        canvas.scale(1f, 0.7f);
        canvas.drawCircle(0, 0, carR, car);
        canvas.restore();

        // Steepest grade ahead, e.g. "▼ 8%".
        double g = steepest(r, along, L);
        if (Math.abs(g) >= 0.02) {
            String s = (g > 0 ? "\u25B2 " : "\u25BC ") + Math.round(Math.abs(g) * 100) + "%";
            canvas.drawText(s, 14 * d, 24 * d, text);
        }
        canvas.restore();
        if (animating) postInvalidateOnAnimation();
    }

    /** Steepest 100 m grade within {@code len} metres ahead (signed: + climb, - descent). */
    private static double steepest(Route r, double along, double len) {
        double best = 0;
        for (double a = along; a + 100 <= along + len; a += 20) {
            double g = (r.elevationAt(a + 100) - r.elevationAt(a)) / 100;
            if (Math.abs(g) > Math.abs(best)) best = g;
        }
        return best;
    }

    private final float[] out = new float[3];

    /** Projects a world point; out = {x, y, depth} (depth <= 0: behind the camera). */
    private float[] proj(float x, float y, float z, float cx, float cy) {
        float dy = y - camY, dz = z - camZ;
        float zc = dy * fyv + dz * fzv;           // along the view direction
        float yc = dy * fzv - dz * fyv;           // camera up = (0, fz, -fy)
        if (zc < 1f) {
            out[2] = -1;
            return out;
        }
        out[0] = cx + focal * x / zc;
        out[1] = cy - focal * yc / zc;
        out[2] = zc;
        return out;
    }

    private void project(float x, float y, float z, float cx, float cy, int i, boolean road) {
        float[] p = proj(x, y, z, cx, cy);
        sx[i] = p[0];
        sy[i] = p[1];
        sz[i] = p[2];
    }

    private void line3(Canvas c, float x0, float y0, float z0, float x1, float y1, float z1, float cx, float cy, Paint p) {
        float[] a = proj(x0, y0, z0, cx, cy);
        float ax = a[0], ay = a[1], az = a[2];
        float[] b = proj(x1, y1, z1, cx, cy);
        if (az <= 0 || b[2] <= 0) return;
        c.drawLine(ax, ay, b[0], b[1], p);
    }
}
