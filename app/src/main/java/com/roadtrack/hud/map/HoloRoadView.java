package com.roadtrack.hud.map;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PointF;
import android.util.AttributeSet;
import android.view.View;

import com.roadtrack.hud.route.Route;

import org.maplibre.android.geometry.LatLng;
import org.maplibre.android.maps.MapLibreMap;
import org.maplibre.android.maps.Projection;

/**
 * 3D road hologram (map view "3D BETA"): the route ahead drawn as a ribbon that rises
 * where the road climbs and sinks where it descends, relative to the car.
 *
 * Every point sits exactly over the real road on the map (projected with the map's
 * own camera) and is lifted by its height difference to the car, exaggerated so normal
 * road gradients are readable. A faint "curtain" and drop lines connect the ribbon to
 * the road on the ground, which is what makes the height read as height.
 */
public final class HoloRoadView extends View {

    /** Where the car sits on the hologram, in pixels from its normal spot (0,0 = normal). */
    public interface OnCarLiftListener {
        void onCarLift(float dx, float dy);
    }

    public interface OnShownListener {
        /** 0 = hologram hidden, 1 = fully shown (animates in between). */
        void onShown(float shown);
    }

    private static final int SAMPLES = 90;
    // Height exaggeration: at least x3; raised up to x8 so the biggest height difference
    // shown stands about TARGET_RISE of the map tall, even when zoomed out for a long hill.
    private static final float EXAG_MIN = 3f, EXAG_MAX = 8f, TARGET_RISE = 0.16f;
    private static final float MAX_RISE = 0.40f;    // of the view height
    private static final int DROP_EVERY = 9;        // a drop line every n samples

    private static final int CORE = 0x2F80FF;
    private static final int GLOW = 0x1F5BFF;

    private MapLibreMap map;
    private Route route;
    private double along = Double.NaN;
    private int aheadM = 500;               // wanted look-ahead (your setting, or longer for a long hill)
    private double aheadShown = Double.NaN; // eased towards aheadM so the ribbon grows and shrinks smoothly
    private double liftShown = Double.NaN;  // eased height of the car above the lowest point ahead (m)
    private int fitDemand = 1;              // -1 zoom out, +1 may zoom back in, 0 hold
    private final double[] hs = new double[SAMPLES + 1];
    private float brightness = 1f;
    private float shown = 0f;
    private boolean active = false;
    private ValueAnimator anim;
    private OnShownListener shownListener;
    private OnCarLiftListener carLiftListener;
    private float carDx = 0, carDy = 0;

    private final Paint core = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glow = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ground = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint drop = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint curtain = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint beam = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path raised = new Path(), groundPath = new Path(), curtainPath = new Path();
    private final float[] gx = new float[SAMPLES + 1], gy = new float[SAMPLES + 1];
    private final float[] rx = new float[SAMPLES + 1], ry = new float[SAMPLES + 1], rs = new float[SAMPLES + 1];
    private final float[] pm = new float[SAMPLES + 1]; // pixels per metre (height) at each sample
    private double exagShown = Double.NaN;
    // Height is drawn leaning to the right of travel when the road heads away from you (up the
    // screen): straight up, height and distance would overlap and a hill would be invisible.
    private static final float LEAN = 0.4f; // 0.4 = about 22 degrees from vertical on a straight road
    private final double[] pt = new double[2];

    public HoloRoadView(Context context) {
        this(context, null);
    }

    public HoloRoadView(Context context, AttributeSet attrs) {
        super(context, attrs);
        float d = getResources().getDisplayMetrics().density;
        for (Paint p : new Paint[]{core, glow, ground, drop}) {
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeCap(Paint.Cap.ROUND);
            p.setStrokeJoin(Paint.Join.ROUND);
        }
        core.setStrokeWidth(5 * d);
        glow.setStrokeWidth(13 * d);
        ground.setStrokeWidth(2 * d);
        drop.setStrokeWidth(1 * d);
        curtain.setStyle(Paint.Style.FILL);
        beam.setStyle(Paint.Style.STROKE);
        beam.setStrokeCap(Paint.Cap.ROUND);
        setWillNotDraw(false);
    }

    /** The map whose camera the hologram follows; redraws as the camera moves. */
    public void setMap(MapLibreMap map) {
        this.map = map;
        map.addOnCameraMoveListener(this::invalidate);
        invalidate();
    }

    public void setOnCarLiftListener(OnCarLiftListener l) {
        carLiftListener = l;
    }

    private void reportCar(float dx, float dy) {
        if (Math.abs(dx - carDx) < 0.5f && Math.abs(dy - carDy) < 0.5f) return;
        carDx = dx;
        carDy = dy;
        if (carLiftListener != null) carLiftListener.onCarLift(dx, dy);
    }

    public void setOnShownListener(OnShownListener l) {
        shownListener = l;
    }

    public void setRoute(Route route) {
        this.route = route;
        along = Double.NaN;
        invalidate();
    }

    /** The car's position along the route, metres from its start. */
    public void setProgress(double alongM) {
        along = alongM;
        invalidate();
    }

    /** Look-ahead to show; the ribbon eases to a new length instead of jumping. */
    public void setAhead(int metres) {
        aheadM = metres;
        invalidate();
    }

    /**
     * What the map zoom should do so the whole hologram fits in the map window:
     * -1 zoom out, +1 can zoom back in (towards your setting), 0 keep.
     */
    public int fitDemand() {
        return shown <= 0.01f ? 1 : fitDemand;
    }

    public void setBrightness(float b) {
        brightness = Math.max(0f, Math.min(1f, b));
        invalidate();
    }

    public boolean isActive() {
        return active;
    }

    /** Fades the hologram in or out. */
    public void setActive(boolean on, boolean animate) {
        if (on == active && anim == null) return;
        active = on;
        if (anim != null) anim.cancel();
        anim = null;
        float target = on ? 1f : 0f;
        if (!animate) {
            setShown(target);
            return;
        }
        anim = ValueAnimator.ofFloat(shown, target);
        anim.setDuration(700);
        anim.addUpdateListener(a -> setShown((float) a.getAnimatedValue()));
        anim.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(android.animation.Animator a) {
                if (anim == a) anim = null;
            }
        });
        anim.start();
    }

    private void setShown(float s) {
        shown = s;
        if (shownListener != null) shownListener.onShown(s);
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        if (shown <= 0.01f) {
            aheadShown = Double.NaN;
            liftShown = Double.NaN;
            exagShown = Double.NaN;
        }
        if (shown <= 0.01f || map == null || route == null || !route.hasElevation() || Double.isNaN(along)) {
            reportCar(0, 0);
            return;
        }
        int w = getWidth(), h = getHeight();
        if (w == 0 || h == 0) {
            reportCar(0, 0);
            return;
        }

        Projection pr = map.getProjection();
        double tilt = map.getCameraPosition().tilt;
        float sinT = (float) Math.sin(Math.toRadians(Math.max(30, tilt)));
        // "along" is the car as drawn this frame (the map predicts it), so the ribbon starts at the dot.
        double start = along;
        boolean animating = false;
        if (Double.isNaN(aheadShown)) aheadShown = aheadM;
        if (Math.abs(aheadM - aheadShown) > 1) {
            aheadShown += (aheadM - aheadShown) * 0.05;
            animating = true;
        } else {
            aheadShown = aheadM;
        }
        double hCar = route.elevationAt(start);
        double end = Math.min(route.totalLength(), start + aheadShown);
        if (end - start < 20) {
            reportCar(0, 0);
            return;
        }
        int n = SAMPLES;
        double step = (end - start) / n;
        float maxRise = h * MAX_RISE;

        // The hologram floats above the lowest point of the road shown, like a projection
        // above its projector: a climb rises from the car; on a descent the road starts high
        // above the car (a beam links them) and comes down to the floor ahead. Everything is
        // above the map, so descents read as clearly as climbs.
        double low = hCar;
        for (int i = 0; i <= n; i++) {
            hs[i] = route.elevationAt(start + i * step);
            low = Math.min(low, hs[i]);
        }
        double lift = hCar - low;
        if (Double.isNaN(liftShown)) liftShown = lift;
        if (Math.abs(lift - liftShown) > 0.05) {
            liftShown += (lift - liftShown) * 0.08;
            animating = true;
        }

        for (int i = 0; i <= n; i++) {
            double s = start + i * step;
            route.pointAt(s, pt);
            PointF g = pr.toScreenLocation(new LatLng(pt[0], pt[1]));
            // Pixels per metre at this depth: a 10 m east and a 10 m north step, horizontal parts only
            // (screen x is level, so it shows the true scale whichever way the map is turned).
            double dLat = 10 / 111320.0, dLon = 10 / (111320.0 * Math.cos(Math.toRadians(pt[0])));
            PointF e = pr.toScreenLocation(new LatLng(pt[0], pt[1] + dLon));
            PointF no = pr.toScreenLocation(new LatLng(pt[0] + dLat, pt[1]));
            float pxPerM = (float) Math.hypot(e.x - g.x, no.x - g.x) / 10f;
            gx[i] = g.x;
            gy[i] = g.y;
            pm[i] = pxPerM * sinT;
        }
        double high = hCar;
        for (int i = 0; i <= n; i++) high = Math.max(high, hs[i]);
        double range = high - low;
        double exag = EXAG_MIN;
        if (range > 1 && pm[0] > 0) exag = Math.max(EXAG_MIN, Math.min(EXAG_MAX, TARGET_RISE * h / (range * pm[0])));
        if (Double.isNaN(exagShown)) exagShown = exag;
        if (Math.abs(exag - exagShown) > 0.02) {
            exagShown += (exag - exagShown) * 0.06;
            animating = true;
        }
        for (int i = 0; i <= n; i++) {
            float rise = (float) ((hs[i] - hCar + liftShown) * exagShown) * pm[i];
            rs[i] = Math.max(-maxRise, Math.min(maxRise, rise)) * shown; // rises in, sinks out
        }
        // Direction each height is drawn in: up, leaning right of travel by how much the road
        // runs up the screen (none when it crosses the screen, where up is already clear).
        for (int i = 0; i <= n; i++) {
            int i0 = Math.max(0, i - 2), i1 = Math.min(n, i + 2);
            float dx = gx[i1] - gx[i0], dy = gy[i1] - gy[i0];
            float len = (float) Math.hypot(dx, dy);
            float lean = len > 0.5f ? LEAN * (-dy / len) : LEAN;
            float dl = (float) Math.hypot(lean, 1);
            rx[i] = gx[i] + rs[i] * lean / dl;
            ry[i] = gy[i] - rs[i] / dl;
        }
        // The car rides on the start of the floating road (e.g. high at the top of a descent),
        // so it is never drawn underneath its own road.
        reportCar(rx[0] - gx[0], ry[0] - gy[0]);

        // Does it all fit in the map window? Ask the map to zoom out, or back in when roomy.
        float minX = Float.MAX_VALUE, maxX = -Float.MAX_VALUE, minY = Float.MAX_VALUE;
        for (int i = 0; i <= n; i++) {
            minX = Math.min(minX, Math.min(gx[i], rx[i]));
            maxX = Math.max(maxX, Math.max(gx[i], rx[i]));
            minY = Math.min(minY, Math.min(gy[i], ry[i]));
        }
        boolean tooBig = minY < 0.10f * h || minX < 0.08f * w || maxX > 0.92f * w;
        boolean roomy = minY > 0.30f * h && minX > 0.20f * w && maxX < 0.80f * w;
        fitDemand = tooBig ? -1 : roomy ? 1 : 0;
        if (animating) postInvalidateOnAnimation();

        int a = Math.round(255 * shown * brightness);
        raised.reset();
        groundPath.reset();
        curtainPath.reset();
        for (int i = 0; i <= n; i++) {
            if (i == 0) {
                raised.moveTo(rx[i], ry[i]);
                groundPath.moveTo(gx[i], gy[i]);
                curtainPath.moveTo(gx[i], gy[i]);
            } else {
                raised.lineTo(rx[i], ry[i]);
                groundPath.lineTo(gx[i], gy[i]);
                curtainPath.lineTo(gx[i], gy[i]);
            }
        }
        for (int i = n; i >= 0; i--) curtainPath.lineTo(rx[i], ry[i]);
        curtainPath.close();

        // Ground trace and the translucent wall between road and ribbon.
        curtain.setColor(argb(a * 0.20f, CORE));
        canvas.drawPath(curtainPath, curtain);
        ground.setColor(argb(a * 0.45f, CORE)); // the road on the map: the "floor" the hologram stands on
        canvas.drawPath(groundPath, ground);
        drop.setColor(argb(a * 0.45f, CORE));
        for (int i = DROP_EVERY; i <= n; i += DROP_EVERY) {
            if (Math.abs(rs[i]) > 2) canvas.drawLine(gx[i], gy[i], rx[i], ry[i], drop);
        }
        float d = getResources().getDisplayMetrics().density;
        // Beam: from the car's real spot on the map up to the car riding on the floating road.
        if (rs[0] > 3 * d) {
            beam.setShader(new android.graphics.LinearGradient(gx[0], gy[0], rx[0], ry[0],
                    argb(a * 0.10f, CORE), argb(a * 0.55f, CORE), android.graphics.Shader.TileMode.CLAMP));
            beam.setStrokeWidth(8 * d);
            beam.setAlpha(60); // soft wide glow (the gradient already carries the brightness)
            canvas.drawLine(gx[0], gy[0], rx[0], ry[0], beam);
            beam.setStrokeWidth(1.5f * d);
            beam.setAlpha(255);
            canvas.drawLine(gx[0], gy[0], rx[0], ry[0], beam);
        }
        // The raised road itself, styled like the flat route line.
        glow.setColor(argb(a * 0.18f, GLOW));
        glow.setStrokeWidth(15 * d);
        canvas.drawPath(raised, glow);
        glow.setColor(argb(a * 0.30f, GLOW));
        glow.setStrokeWidth(9 * d);
        canvas.drawPath(raised, glow);
        core.setColor(argb(a, CORE));
        canvas.drawPath(raised, core);
    }

    private static int argb(float alpha, int rgb) {
        int al = Math.max(0, Math.min(255, Math.round(alpha)));
        return (al << 24) | (rgb & 0xFFFFFF);
    }
}
