package com.roadtrack.hud;

import android.Manifest;
import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.BatteryManager;
import com.roadtrack.hud.ui.BatteryView;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.RectF;
import android.location.Location;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.format.DateFormat;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.view.animation.AccelerateInterpolator;
import android.view.animation.DecelerateInterpolator;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ImageView;
import com.roadtrack.hud.ui.HudSlider;
import com.roadtrack.hud.ui.IndicatorDot;
import com.roadtrack.hud.ui.MapFadeView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;

import com.roadtrack.hud.gps.LocationTracker;
import com.roadtrack.hud.map.HoloRoadView;
import com.roadtrack.hud.map.HudMap;
import com.roadtrack.hud.route.DestinationResolver;
import com.roadtrack.hud.route.DestinationResolver.Destination;
import com.roadtrack.hud.route.OsrmRouter;
import com.roadtrack.hud.route.Route;
import com.roadtrack.hud.route.SpeedLimits;
import com.roadtrack.hud.net.Rain;
import com.roadtrack.hud.map.OfflineMaps;
import com.roadtrack.hud.ui.NoticeView;
import com.roadtrack.hud.ui.NowPlayingView;
import com.roadtrack.hud.media.NowPlaying;
import org.maplibre.android.geometry.LatLngBounds;
import com.roadtrack.hud.route.ClimbDetector;
import com.roadtrack.hud.route.RouteTracker;
import com.roadtrack.hud.route.Router;
import com.roadtrack.hud.route.FallbackRouter;
import com.roadtrack.hud.route.EtaCalibrator;
import com.roadtrack.hud.route.ValhallaRouter;
import com.roadtrack.hud.sim.TestDrive;
import com.roadtrack.hud.sim.TrackSim;
import com.roadtrack.hud.map.TrackEditor;
import com.roadtrack.hud.map.TrackMap;
import com.roadtrack.hud.track.TrackDraft;
import com.roadtrack.hud.track.LapTimer;
import com.roadtrack.hud.track.Track;
import com.roadtrack.hud.track.TrackMode;
import com.roadtrack.hud.ui.TrackScreen;
import com.roadtrack.hud.ui.EtaPanel;
import com.roadtrack.hud.ui.HudBoard;
import com.roadtrack.hud.ui.SegmentedControl;
import com.roadtrack.hud.civvy.Civvy;
import com.roadtrack.hud.ui.ToggleSwitch;
import com.roadtrack.hud.ui.TurnBannerView;
import com.roadtrack.hud.ui.SevenSegmentView;
import com.roadtrack.hud.geo.Geo;
import com.roadtrack.hud.map.MapPicker;
import com.roadtrack.hud.ui.StatusView;
import com.roadtrack.hud.ui.VehicleMarkerView;

import org.maplibre.android.MapLibre;
import org.maplibre.android.maps.MapLibreMap;
import org.maplibre.android.maps.MapLibreMapOptions;
import org.maplibre.android.maps.MapView;
import org.maplibre.android.maps.Style;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * The HUD screen (landscape).
 *
 * Gestures (the only "controls", so the screen stays clean):
 *  - double-tap: cycle the display mode (normal / mirrored for windshield reflection)
 *  - long-press: layout edit mode (move and resize the containers)
 * Destinations arrive by sharing a place from Google Maps (or any app) to RoadTrack.
 */
public class MainActivity extends Activity implements LocationTracker.Listener {

    private static final int REQ_LOCATION = 1;
    private static final int REQ_MIC = 2;
    private static final int REQ_BT = 3;
    private static final String PREFS = "hud";
    private static final String PREF_DISPLAY = "display_mode";
    private static final String PREF_LAYOUT = "layout";
    private static final String PREF_VIEW3D = "view3d";
    private static final String PREF_BATTERY_ICON = "battery_icon";
    private static final String PREF_CHARGE_COLOR = "charging_color";
    private static final String PREF_ETA_FLAG = "eta_flag";
    private static final String PREF_GHOST = "digit_ghost";
    private static final String PREF_ROUTE_BRIGHTNESS = "route_brightness";
    private static final String PREF_MARKER_BRIGHTNESS = "marker_brightness";
    private static final String PREF_RECENTS = "recent_destinations";
    private static final String PREF_ZOOM_2D = "zoom_2d";
    private static final String PREF_ZOOM_3D = "zoom_3d";
    private static final String PREF_TILT_3D = "tilt_3d";
    private static final String PREF_PANEL_LEFT = "panel_left";
    private static final String PREF_MAP_CIRCLE = "map_circle";
    private static final String PREF_MAP_FADE = "map_fade";
    private static final String PREF_FADE_STRENGTH = "fade_strength";
    private static final String PREF_VIEW_BETA = "view_beta";
    private static final String PREF_VIEW_BETA2 = "view_beta2";
    private static final String PREF_BETA_AHEAD = "beta_ahead";
    private static final int[] BETA_AHEAD_M = {200, 500, 1000};

    /**
     * Display modes. On a windshield the reflection reverses the picture, so the
     * right mode depends on which way the phone lies on the dashboard:
     * pick whichever reads correctly in the glass.
     */
    private static final String[] DISPLAY_MODES = {"Normal", "Mirror \u2194", "Mirror \u2195", "Upside down"};

    // Default layout, as fractions of the screen: left, top, right, bottom.
    private static final RectF DEF_CLOCK = new RectF(0.010f, 0.045f, 0.250f, 0.315f);
    private static final RectF DEF_SPEED = new RectF(0.010f, 0.665f, 0.250f, 0.945f);
    private static final RectF DEF_MAP = new RectF(0.285f, 0.120f, 0.700f, 0.770f);
    private static final RectF DEF_ETA = new RectF(0.740f, 0.655f, 0.990f, 0.985f);
    private static final RectF DEF_STATUS = new RectF(0.330f, 0.800f, 0.655f, 0.930f);
    private static final RectF DEF_BATTERY = new RectF(0.760f, 0.060f, 0.985f, 0.300f);
    private static final RectF DEF_MUSIC = new RectF(0.300f, 0.005f, 0.690f, 0.110f); // strip above the map

    /** Vehicle marker height inside the map, as a fraction from the top (matches the design). */
    private static final float MARKER_Y = 0.80f;
    /** In the tilted 3D view the car sits lower, like Google Maps, to show more road ahead. */
    private static final float MARKER_Y_3D = 0.86f;
    /** GPS accuracy (metres) needed for READY. */
    private static final float READY_ACCURACY_M = 25f;
    private static final long FIX_STALE_MS = 4000;
    private static final long NETWORK_STALE_MS = 20000; // network positions arrive every few seconds
    private static final double ARRIVED_M = 30;
    private static final double SNAP_M = 25;          // within this, draw the car on the route line
    private static final double OFF_ROUTE_M = 45;     // beyond this for several fixes -> reroute
    private static final int OFF_ROUTE_FIXES = 3;
    private static final long ROUTE_RETRY_MS = 15000;

    private View hudRoot;
    private HudBoard board;
    private View editPanel, editTab;
    private boolean panelCollapsed = false;
    private boolean panelLeft = false;
    private SegmentedControl segMirror, segMap;
    /** Sidebar "show on HUD" switches, keyed by board slot. */
    private final java.util.LinkedHashMap<String, ToggleSwitch> slotToggles = new java.util.LinkedHashMap<>();
    private ToggleSwitch toggleBatteryIcon, toggleChargeColor, toggleEtaFlag;
    private EtaPanel etaPanel;
    private ToggleSwitch toggleGhost;
    private HudSlider sliderRoute, sliderMarker;
    private HudSlider sliderZoom, sliderTilt;
    private View tiltGroup;
    private TextView zoomLabel;
    private SegmentedControl segShape;
    private ToggleSwitch toggleFade;
    private MapFadeView mapFade;
    private HoloRoadView holoRoad;
    private IndicatorDot betaDot;
    private SegmentedControl segAhead;
    private View betaGroup;
    private boolean viewBeta;
    private Civvy civvy;
    private boolean viewBeta2; // 3D V2: on hills the whole map box becomes the 3D road view
    private com.roadtrack.hud.ui.Road3DView road3dMap;
    private final ClimbDetector climb = new ClimbDetector();
    // Red dot: its normal ("home") spot, and how far the hologram has lifted it from there.
    private float markerHomeX, markerHomeY, carLiftX, carLiftY;
    private boolean carShifted = false;
    // Sidebar test drive: while it runs, real GPS fixes and battery updates are held back.
    private TestDrive testDrive;
    private TrackMode track;
    private TrackScreen trackScreen;
    private TrackSim trackSim; // debug: simulated laps
    private RouteTracker savedTracker;
    private LocationTracker.Fix realFix;
    private HudSlider sliderFade;
    private EditText destInput;
    private TextView destCurrent, destMessage;
    private android.widget.LinearLayout destResults;
    private boolean showingResults = false;
    private int searchGeneration = 0;
    private BatteryView batteryView;

    /** Sticky system broadcast: fires on register with the current state, then on every change. */
    private final BroadcastReceiver batteryReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            int tenths = intent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Integer.MIN_VALUE);
            if (tenths != Integer.MIN_VALUE && testHeat == 0) heatGuard(tenths / 10.0);
            if (testDrive != null) return; // the test drive shows its own battery states
            int level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
            int scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
            if (level < 0 || scale <= 0) return;
            int percent = Math.round(level * 100f / scale);
            boolean plugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0;
            boolean full = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1) == BatteryManager.BATTERY_STATUS_FULL;
            batteryView.setBattery(percent, plugged, full);
        }
    };
    private TextView btnCancelRoute;
    private StatusView statusView;

    // ------------------------------------------------------------------ heat guard
    private static final String PREF_HEAT = "heat_guard";
    private static final double HEAT_WARN = 42, HEAT_COOL = 45, HEAT_OK = 40; // battery °C
    private boolean heatWarned, cooling;
    private int testHeat; // debug: pretend battery temperature (tenths), 0 = real

    /** Warns at 42 °C; at 45 °C dims the screen and pauses the map until it is back under 40 °C. */
    private void heatGuard(double c) {
        if (!prefs.getBoolean(PREF_HEAT, true)) {
            if (cooling) stopCooling();
            return;
        }
        if (c >= HEAT_COOL && !cooling) {
            cooling = true;
            heatWarned = true;
            civvy.alert("Phone is too hot. Dimming the screen to cool down.", "Phone is too hot",
                    String.format(Locale.US, "%.0f\u00B0C \u00B7 screen dimmed, map paused", c), NoticeView.HEAT, 12_000);
            if (hudMap != null) hudMap.stop();
            applyDisplayMode();
        } else if (c >= HEAT_WARN && !heatWarned) {
            heatWarned = true;
            civvy.alert("Phone is getting hot.", "Phone is getting hot",
                    String.format(Locale.US, "%.0f\u00B0C \u00B7 move it out of the sun", c), NoticeView.HEAT, 10_000);
        } else if (c < HEAT_OK) {
            heatWarned = false;
            if (cooling) {
                stopCooling();
                civvy.alert(null, "Phone cooled down", "Map back on", NoticeView.HEAT, 5_000);
            }
        }
    }

    /** Android lets an app open itself in the background only with "Display over other apps". */
    private void askOverlay() {
        toast("Allow \"Display over other apps\" so RoadTrack can open by itself");
        try {
            startActivity(new Intent(android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    android.net.Uri.parse("package:" + getPackageName())));
        } catch (RuntimeException ignored) {
        }
    }

    private void stopCooling() {
        cooling = false;
        if (hudMap != null && !isFinishing()) hudMap.start();
        applyDisplayMode();
        if (prefs.getInt(PREF_SCREEN, 0) > 0) applyScreenBrightness();
    }

    // ------------------------------------------------------------------ speed limit
    private static final String PREF_LIMIT = "speed_limit";
    private final ExecutorService bg = Executors.newSingleThreadExecutor(); // lookups that mustn't delay routing
    private final java.util.ArrayDeque<double[]> trail = new java.util.ArrayDeque<>(); // recent positions
    private long limitAskedAt;
    private boolean limitAsking;
    private int speedLimit;
    private long overSince, overSaidAt;

    private void updateSpeedLimit(LocationTracker.Fix fix, boolean test) {
        if (!prefs.getBoolean(PREF_LIMIT, true)) {
            speedLimit = 0;
            setSpeedBadge(0);
            setSpeedAlert(false);
            return;
        }
        if (test) {
            // The practice road (low, so the test drive also shows the red warning); the launch strip has none.
            speedLimit = testDrive != null && testDrive.isLaunch() ? 0 : 40;
        } else if (!fix.network && fix.accuracyM < 30) {
            double[] last = trail.peekLast();
            if (last == null || Geo.distance(last[0], last[1], fix.lat, fix.lon) > 20) {
                trail.addLast(new double[]{fix.lat, fix.lon});
                while (trail.size() > 6) trail.removeFirst();
            }
            long now = SystemClock.elapsedRealtime();
            if (!limitAsking && trail.size() >= 2 && fix.speedKmh > 5 && now - limitAskedAt > 15_000) {
                limitAsking = true;
                limitAskedAt = now;
                List<double[]> pts = new java.util.ArrayList<>(trail);
                bg.execute(() -> {
                    int v;
                    try {
                        v = SpeedLimits.lookup(pts);
                    } catch (IOException e) {
                        v = -1; // no connection: keep the last one
                    }
                    final int lim = v;
                    ui.post(() -> {
                        limitAsking = false;
                        if (lim >= 0) speedLimit = lim;
                        setSpeedBadge(speedLimit);
                    });
                });
            }
        }
        setSpeedBadge(speedLimit);
        boolean over = speedLimit > 0 && !fix.network && fix.speedKmh >= speedLimit + 5;
        setSpeedAlert(over);
        long now = SystemClock.elapsedRealtime();
        if (!over) {
            overSince = 0;
        } else if (overSince == 0) {
            overSince = now;
        } else if (now - overSince > 4_000 && now - overSaidAt > 90_000) {
            overSaidAt = now; // said once, then quiet for a while
            civvy.alert("Over the limit.", null, null, 0, 0);
        }
    }

    // ------------------------------------------------------------------ trip summary
    private long tripStartMs;
    private double tripMeters, tripMaxKmh;
    private double[] tripLast;

    private void tripTrack(LocationTracker.Fix fix) {
        if (tripStartMs == 0 || fix.network || fix.accuracyM > 40) return;
        if (tripLast != null) {
            double d = Geo.distance(tripLast[0], tripLast[1], fix.lat, fix.lon);
            if (d < 300) tripMeters += d; // ignore jumps
        }
        tripLast = new double[]{fix.lat, fix.lon};
        tripMaxKmh = Math.max(tripMaxKmh, fix.speedKmh);
    }

    private void tripSummary() {
        if (tripStartMs == 0) return;
        long ms = SystemClock.elapsedRealtime() - tripStartMs;
        int min = (int) Math.round(ms / 60000.0);
        double km = tripMeters / 1000.0;
        double avg = ms > 0 ? km / (ms / 3600000.0) : 0;
        String time = min >= 60 ? (min / 60) + " h " + (min % 60) + " min" : min + " min";
        String line = String.format(Locale.US, "%.1f km \u00B7 %s \u00B7 avg %d km/h", km, time, Math.round(avg));
        civvy.alert(String.format(Locale.US, "You've arrived. %.1f kilometres in %s.", km,
                        min >= 60 ? (min / 60) + " hours " + (min % 60) + " minutes" : min + (min == 1 ? " minute" : " minutes")),
                "You've arrived", line, NoticeView.FLAG, 15_000);
        tripStartMs = 0;
    }

    // ------------------------------------------------------------------ rain
    private static final String PREF_RAIN = "rain_alert";
    private long rainAskedAt = -3_600_000L;
    private boolean rainSaid;

    private void checkRain(LocationTracker.Fix fix) {
        if (!prefs.getBoolean(PREF_RAIN, true) || fix == null) return;
        long now = SystemClock.elapsedRealtime();
        if (now - rainAskedAt < 15 * 60_000L) return;
        rainAskedAt = now;
        final double lat = fix.lat, lon = fix.lon;
        bg.execute(() -> {
            int m;
            try {
                m = Rain.minutesUntilRain(lat, lon);
            } catch (IOException e) {
                ui.post(() -> rainAskedAt = 0); // try again sooner
                return;
            }
            final int min = m;
            ui.post(() -> {
                if (min < 0) {
                    rainSaid = false;
                    return;
                }
                if (rainSaid) return; // once per shower
                rainSaid = true;
                if (min == 0) civvy.alert("It's raining here. Drive carefully.", "Rain", "Raining now \u00B7 roads may be slippery", NoticeView.RAIN, 10_000);
                else civvy.alert("Rain in about " + min + " minutes.", "Rain ahead", "In about " + min + " min", NoticeView.RAIN, 10_000);
            });
        });
    }

    // ------------------------------------------------------------------ home / work
    private static final String PREF_PLACE = "place_"; // + home / work: {lat, lon, label}

    private Destination savedPlace(String which) {
        try {
            String s = prefs.getString(PREF_PLACE + which, null);
            if (s == null) return null;
            org.json.JSONObject o = new org.json.JSONObject(s);
            return new Destination(o.getDouble("lat"), o.getDouble("lon"), o.getString("label"));
        } catch (org.json.JSONException e) {
            return null;
        }
    }

    private void savePlace(String which, Destination d) {
        try {
            org.json.JSONObject o = new org.json.JSONObject().put("lat", d.lat).put("lon", d.lon).put("label", d.label);
            prefs.edit().putString(PREF_PLACE + which, o.toString()).apply();
        } catch (org.json.JSONException ignored) {
        }
        toast((which.equals("home") ? "Home" : "Work") + " saved: " + shortLabel(d.label));
        showRecents();
    }

    // ------------------------------------------------------------------ now playing
    private static final String PREF_MUSIC = "now_playing"; // 0 pop-up, 1 box, 2 off
    private static final int MUSIC_POPUP = 0, MUSIC_BOX = 1, MUSIC_OFF = 2;
    private NowPlayingView musicView;
    private NowPlaying nowPlaying;

    private int musicMode() {
        return prefs.getInt(PREF_MUSIC, MUSIC_POPUP);
    }

    /** The box shows only in BOX mode, and only with your layout or ALL (not the one-thing presets). */
    private void syncMusicBox() {
        if (musicView == null) return;
        String p = prefs.getString(PREF_PRESET, "mine");
        board.setSlotVisible("music", musicMode() == MUSIC_BOX && ("mine".equals(p) || "all".equals(p) || isSlot(p)));
    }

    private void setMusicMode(int mode) {
        prefs.edit().putInt(PREF_MUSIC, mode).apply();
        ((SegmentedControl) findViewById(R.id.seg_music)).setSelectedIndex(mode);
        ((TextView) findViewById(R.id.music_note)).setText(MUSIC_NOTES[mode]);
        ((ToggleSwitch) findViewById(R.id.toggle_music)).setChecked(mode == MUSIC_BOX, false);
        syncMusicBox();
        startNowPlaying();
        if (mode == MUSIC_BOX && nowPlaying != null) musicView.setTrack(nowPlaying.now());
    }

    private void startNowPlaying() {
        if (nowPlaying == null) {
            nowPlaying = new NowPlaying(this, new NowPlaying.Listener() {
                @Override
                public void onUpdate(NowPlaying.Track t) {
                    musicView.setTrack(t);
                    if (musicCard.getVisibility() == View.VISIBLE && t != null) musicCard.setTrack(t); // cover arrives late
                }

                @Override
                public void onNewSong(NowPlaying.Track t) {
                    if (musicMode() != MUSIC_POPUP) return;
                    musicCard.show(t, 6_000);
                }
            });
        }
        if (musicMode() == MUSIC_OFF) {
            nowPlaying.stop();
            return;
        }
        if (!nowPlaying.start()) musicView.setNoAccess();
    }

    // ------------------------------------------------------------------ offline map
    private OfflineMaps offline;

    private void saveMapOffline(TextView button) {
        if (offline == null) offline = new OfflineMaps(this);
        if (offline.downloading()) {
            offline.cancel();
            button.setText("Save map offline");
            return;
        }
        LatLngBounds area;
        Route r = routeTracker != null ? routeTracker.route() : null;
        if (r != null) {
            double minLat = 90, maxLat = -90, minLon = 180, maxLon = -180;
            for (int i = 0; i < r.size(); i++) {
                minLat = Math.min(minLat, r.lat[i]); maxLat = Math.max(maxLat, r.lat[i]);
                minLon = Math.min(minLon, r.lon[i]); maxLon = Math.max(maxLon, r.lon[i]);
            }
            double pad = 0.03; // about 3 km around the route
            area = new LatLngBounds.Builder()
                    .include(new org.maplibre.android.geometry.LatLng(minLat - pad, minLon - pad))
                    .include(new org.maplibre.android.geometry.LatLng(maxLat + pad, maxLon + pad)).build();
        } else if (lastFix != null) {
            area = OfflineMaps.around(lastFix.lat, lastFix.lon, 15);
        } else {
            toast("Waiting for GPS\u2026");
            return;
        }
        button.setText("Saving map\u2026 0%  (tap to stop)");
        offline.download(area, new OfflineMaps.Listener() {
            @Override
            public void progress(int percent) {
                button.setText("Saving map\u2026 " + percent + "%  (tap to stop)");
                if (percent % 25 == 0) android.util.Log.i("RoadTrack", "offline map " + percent + "%");
            }

            @Override
            public void done(boolean ok, String message) {
                button.setText("Save map offline");
                android.util.Log.i("RoadTrack", "offline map: " + message);
                civvy.alert(null, ok ? "Map saved for offline" : "Map not saved", message, NoticeView.DOWNLOAD, 8_000);
            }
        });
    }
    private boolean view3d;
    private boolean gpsLost = true;
    private FrameLayout mapContainer;
    private VehicleMarkerView marker;
    private com.roadtrack.hud.ui.TurnBannerView turnBanner;
    private com.roadtrack.hud.ui.NoticeView noticeView;
    private NowPlayingView musicCard; // the now-playing pop-up
    private com.roadtrack.hud.ui.Road3DView road3d;
    private boolean popupOpen = false;
    private long routeShownAt = 0; // when the current route appeared: its first road is shown briefly
    private SevenSegmentView speedView, clockView, minutesView, distanceView;
    private com.roadtrack.hud.ui.AnalogGaugeView speedGauge;
    private static final String PREF_SPEED_STYLE = "speed_style"; // 0 digital, 1 analog
    private boolean launchDemo; // the next test drive is the launch demo

    private void setSpeedBadge(int limit) {
        speedView.setBadge(limit);
        if (speedGauge != null) speedGauge.setLimit(limit);
    }

    private void setSpeedAlert(boolean on) {
        speedView.setAlert(on);
        if (speedGauge != null) speedGauge.setAlert(on);
    }

    /** Digital (seven segments) or analog (gauge with a needle). */
    private void applySpeedStyle() {
        boolean analog = prefs.getInt(PREF_SPEED_STYLE, 0) == 1;
        speedView.setVisibility(analog ? View.GONE : View.VISIBLE);
        speedGauge.setVisibility(analog ? View.VISIBLE : View.GONE);
    }

    private MapView mapView;
    private MapPicker mapPicker;
    private EtaCalibrator etaCal;
    private HudMap hudMap;
    private LocationTracker gps;
    // Valhalla: realistic travel times on ordinary roads; OSRM demo as backup.
    private final Router router = new FallbackRouter(
            new ValhallaRouter(ValhallaRouter.DEFAULT_SERVER), new OsrmRouter(OsrmRouter.DEFAULT_SERVER));
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    // The track editor's own thread, so a slow route server never holds up navigation.
    private final ExecutorService trackIo = Executors.newSingleThreadExecutor();
    private final com.roadtrack.hud.route.LegRouter[] trackRouters = {
            new ValhallaRouter(ValhallaRouter.DEFAULT_SERVER), new OsrmRouter(OsrmRouter.DEFAULT_SERVER)};
    private final Handler ui = new Handler(Looper.getMainLooper());

    private LocationTracker.Fix lastFix;
    private Destination destination;
    private RouteTracker routeTracker;
    private int routeGeneration = 0;
    private boolean routing = false;
    private long lastRouteRequest = -ROUTE_RETRY_MS;
    private int offRouteCount = 0;

    private int displayMode;
    private SharedPreferences prefs;
    private GestureDetector gestures;

    // ------------------------------------------------------------------ lifecycle

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        MapLibre.getInstance(this);
        setContentView(R.layout.activity_main);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        civvy = Civvy.start(this, prefs);
        etaCal = new EtaCalibrator(prefs);

        hudRoot = findViewById(R.id.hud_root);
        board = findViewById(R.id.hud_board);
        editPanel = findViewById(R.id.edit_panel);
        editTab = findViewById(R.id.edit_tab);
        segMirror = findViewById(R.id.seg_mirror);
        segMap = findViewById(R.id.seg_map);
        slotToggles.put("speed", findViewById(R.id.toggle_speed));
        slotToggles.put("clock", findViewById(R.id.toggle_clock));
        slotToggles.put("status", findViewById(R.id.toggle_status));
        slotToggles.put("battery", findViewById(R.id.toggle_battery));
        slotToggles.put("eta", findViewById(R.id.toggle_eta));
        toggleBatteryIcon = findViewById(R.id.toggle_battery_icon);
        toggleChargeColor = findViewById(R.id.toggle_charge_color);
        toggleEtaFlag = findViewById(R.id.toggle_eta_flag);
        toggleGhost = findViewById(R.id.toggle_ghost);
        sliderRoute = findViewById(R.id.slider_route);
        sliderMarker = findViewById(R.id.slider_marker);
        sliderZoom = findViewById(R.id.slider_zoom);
        sliderTilt = findViewById(R.id.slider_tilt);
        tiltGroup = findViewById(R.id.tilt_group);
        segAhead = findViewById(R.id.seg_ahead);
        betaGroup = findViewById(R.id.beta_group);
        zoomLabel = findViewById(R.id.zoom_label);
        segShape = findViewById(R.id.seg_shape);
        toggleFade = findViewById(R.id.toggle_fade);
        sliderFade = findViewById(R.id.slider_fade);
        destInput = findViewById(R.id.dest_input);
        destCurrent = findViewById(R.id.dest_current);
        destMessage = findViewById(R.id.dest_message);
        destResults = findViewById(R.id.dest_results);
        SevenSegmentView.setShowGhost(prefs.getBoolean(PREF_GHOST, true));
        batteryView = findViewById(R.id.battery_view);
        btnCancelRoute = findViewById(R.id.btn_cancel_route);
        statusView = findViewById(R.id.status_view);
        view3d = prefs.getBoolean(PREF_VIEW3D, false);
        mapContainer = findViewById(R.id.map_container);
        mapFade = findViewById(R.id.map_fade);
        holoRoad = findViewById(R.id.holo_road);
        betaDot = findViewById(R.id.beta_dot);
        viewBeta = view3d && prefs.getBoolean(PREF_VIEW_BETA, false);
        viewBeta2 = view3d && !viewBeta && prefs.getBoolean(PREF_VIEW_BETA2, false);
        holoRoad.setAhead(betaAhead());
        holoRoad.setBrightness(prefs.getInt(PREF_ROUTE_BRIGHTNESS, 100) / 100f);
        holoRoad.setOnCarLiftListener(this::onCarLift);
        holoRoad.setOnShownListener(s -> {
            if (hudMap != null) hudMap.setAheadVisibility(1f - s);
        });
        marker = findViewById(R.id.vehicle_marker);
        turnBanner = findViewById(R.id.turn_banner);
        noticeView = findViewById(R.id.notice);
        musicCard = findViewById(R.id.music_card);
        musicCard.setCard(true);
        road3d = findViewById(R.id.road3d);
        road3dMap = findViewById(R.id.road3d_map);
        applyMapShape();
        marker.setAlpha(prefs.getInt(PREF_MARKER_BRIGHTNESS, 100) / 100f);
        speedView = findViewById(R.id.speed_view);
        speedGauge = findViewById(R.id.speed_gauge);
        applySpeedStyle();
        clockView = findViewById(R.id.clock_view);
        EtaPanel eta = findViewById(R.id.eta_panel);
        etaPanel = eta;
        batteryView.setShowIcon(prefs.getBoolean(PREF_BATTERY_ICON, true));
        batteryView.setChargingColor(prefs.getBoolean(PREF_CHARGE_COLOR, true));
        eta.setShowFlag(prefs.getBoolean(PREF_ETA_FLAG, false));
        minutesView = eta.minutes;
        distanceView = eta.distance;

        board.addSlot("clock", "TIME", clockView, DEF_CLOCK);
        board.addSlot("speed", "SPEED", findViewById(R.id.speed_box), DEF_SPEED);
        board.addSlot("map", "MAP", mapContainer, DEF_MAP);
        board.addSlot("status", "STATUS", statusView, DEF_STATUS);
        board.addSlot("battery", "BATTERY", batteryView, DEF_BATTERY);
        board.addSlot("eta", "ETA", eta, DEF_ETA);
        musicView = findViewById(R.id.music_view);
        board.addSlot("music", "NOW PLAYING", musicView, DEF_MUSIC);
        board.fromJson(prefs.getString(PREF_LAYOUT, null));
        if (!"mine".equals(prefs.getString("preset", "mine"))) applyPresetLayout(prefs.getString("preset", "mine"));
        else syncMusicBox();
        board.setOnLayoutEditedListener(this::saveLayout);

        // TextureView mode: lets the map be clipped to rounded corners and mirrored with the rest of the HUD.
        MapLibreMapOptions options = MapLibreMapOptions.createFromAttributes(this)
                .textureMode(true)
                .compassEnabled(false)
                .logoEnabled(false)
                .attributionEnabled(false);
        mapView = new MapView(this, options);
        mapContainer.addView(mapView, 0, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        mapView.onCreate(savedInstanceState);
        mapView.getMapAsync(map -> map.setStyle(
                new Style.Builder().fromJson(readAsset("hud_style.json")),
                style -> onStyleReady(map, style)));

        // Fires whenever the map container is moved or resized, including in edit mode.
        mapContainer.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> placeMarker(r - l, b - t));

        gps = new LocationTracker(this, this);
        displayMode = prefs.getInt(PREF_DISPLAY, 0);
        if (displayMode < 0 || displayMode >= DISPLAY_MODES.length) displayMode = 0;
        applyDisplayMode();
        setupGestures();
        setupEditBar();
        mapPicker = new MapPicker(this, io, this::chooseDestination);

        showNoSpeed();
        showNoRoute();

        if (savedInstanceState == null) handleShare(getIntent());
        maybeStartTestFromIntent(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        // Opened again from the home screen icon: show the safety notice, unless a route is on.
        if (Intent.ACTION_MAIN.equals(intent.getAction()) && intent.hasCategory(Intent.CATEGORY_LAUNCHER)
                && destination == null && testDrive == null) {
            showDisclaimer();
        }
        setIntent(intent);
        maybeStartTestFromIntent(intent);
        handleShare(intent);
    }

    @Override
    protected void onStart() {
        super.onStart();
        mapView.onStart();
        mapPicker.onStart();
        // The safety notice comes up when RoadTrack is opened (see disclaimerDue), never mid-drive.
        if (stoppedAt > 0 && SystemClock.elapsedRealtime() - stoppedAt > AWAY_MS) disclaimerDue = true;
        if (disclaimerDue && destination == null && testDrive == null) showDisclaimer();
        else startGpsOrAskPermission(); // back from Spotify, recents, a notification or the lock screen
        disclaimerDue = false;
        ui.post(clockTick);
        registerReceiver(batteryReceiver, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        startNowPlaying();
    }

    @Override
    protected void onResume() {
        super.onResume();
        mapView.onResume();
        if (hudMap != null) hudMap.start();
        mapPicker.onResume();
        hideSystemBars();
        updateCivvyAccess(); // back from the phone's settings
        com.roadtrack.hud.civvy.CivvyListener.ensureConnected(this); // reconnect after an app update
        if (nowPlaying != null && musicMode() != MUSIC_OFF) startNowPlaying(); // access may have just been allowed
        civvy.setForeground(true);
    }

    @Override
    protected void onPause() {
        if (hudMap != null) hudMap.stop();
        mapPicker.onPause();
        civvy.setForeground(false);
        mapView.onPause();
        super.onPause();
    }

    @Override
    protected void onStop() {
        stoppedAt = SystemClock.elapsedRealtime();
        if (testDrive != null) testDrive.stop();
        ui.removeCallbacks(clockTick);
        unregisterReceiver(batteryReceiver);
        if (nowPlaying != null) nowPlaying.stop();
        // Navigating: GPS and directions carry on with the screen off (see NavService).
        if (destination == null) gps.stop();
        mapPicker.onStop();
        mapView.onStop();
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        if (trackScreen != null && trackScreen.trackMap() != null) trackScreen.trackMap().destroy();
        if (civvy != null) civvy.release();
        NavService.stop(this);
        gps.stop();
        io.shutdownNow();
        trackIo.shutdownNow();
        bg.shutdownNow();
        if (offline != null) offline.cancel();
        mapPicker.close();
        mapView.onDestroy();
        super.onDestroy();
    }

    @Override
    public void onLowMemory() {
        super.onLowMemory();
        mapView.onLowMemory();
    }

    @Override
    protected void onSaveInstanceState(@NonNull Bundle outState) {
        super.onSaveInstanceState(outState);
        mapView.onSaveInstanceState(outState);
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) hideSystemBars();
    }

    @Override
    @SuppressWarnings("deprecation")
    public void onBackPressed() {
        if (testDrive != null) {
            testDrive.stop();
        } else if (mapPicker.isOpen()) {
            mapPicker.close();
        } else if (board.isEditing()) {
            setEditing(false);
        } else {
            super.onBackPressed();
        }
    }

    // ------------------------------------------------------------------ map

    private void onStyleReady(MapLibreMap map, Style style) {
        hudMap = new HudMap(map, style);
        hudMap.setRouteBrightness(prefs.getInt(PREF_ROUTE_BRIGHTNESS, 100) / 100f);
        hudMap.setZoomOffset(false, zoomLevels(prefs.getInt(PREF_ZOOM_2D, 50)));
        hudMap.setZoomOffset(true, zoomLevels(prefs.getInt(PREF_ZOOM_3D, 50)));
        hudMap.setTilt3d(prefs.getInt(PREF_TILT_3D, 55));
        hudMap.setView3d(view3d);
        holoRoad.setMap(map);
        hudMap.setFrameListener(along -> {
            if (!Double.isNaN(along)) {
                road3d.setProgress(along);
                road3dMap.setProgress(along);
            }
            marker.setTilt(hudMap.currentTilt());
            Route r = routeTracker == null ? null : routeTracker.route();
            hudMap.updateAlternate(r, along);
            updateTurnBanner(r, along);
        });
        hudMap.start();
        placeMarker(mapContainer.getWidth(), mapContainer.getHeight());
        if (lastFix != null) {
            hudMap.jumpTo(lastFix.lat, lastFix.lon, lastFix.bearing);
        } else if (hasLocationPermission()) {
            Location l = gps.lastKnown();
            if (l != null) hudMap.jumpTo(l.getLatitude(), l.getLongitude(), Double.NaN);
        }
    }

    /**
     * Next-road notice: appears when the next turn is within ~15 s of driving (300 m to
     * 900 m), counts down, and fades away once the turn is passed. A new route also shows
     * its first instruction for a few seconds.
     */
    private void updateTurnBanner(Route r, double along) {
        if (turnBanner == null) return;
        if (r == null || Double.isNaN(along)) {
            turnBanner.hide();
            return;
        }
        Route.Maneuver m = r.nextManeuver(along, 8);
        if (m != bannerFor) { // turn passed (or new route): the old notice fades away
            bannerFor = m;
            bannerEarly = bannerFinal = turnSpoken = false;
            turnBanner.hide();
        }
        if (m == null) return;
        double dist = m.along - along;
        double speed = lastFix == null ? 0 : lastFix.speedKmh / 3.6;
        double announce = Math.max(300, Math.min(900, speed * 15));
        boolean fresh = SystemClock.elapsedRealtime() - routeShownAt < FIRST_ROAD_MS;
        // Civvy says the turn once, about 10 s ahead (at least 150 m, at most 500 m).
        double sayAt = Math.max(FINAL_M, Math.min(500, speed * 10));
        if (!turnSpoken && dist <= sayAt && !(m.type >= 1 && m.type <= 3)) {
            turnSpoken = true;
            civvy.sayTurn(TurnBannerView.spoken(m.type, m.name, m.exit, dist));
        }
        if (!prefs.getBoolean(PREF_TURN_CARD, true)) return;
        if (!bannerEarly && (dist <= announce || fresh)) {
            bannerEarly = true;
            turnBanner.show(m.type, m.name, m.exit, dist, EARLY_SHOW_MS);
        } else if (!bannerFinal && dist <= FINAL_M) {
            bannerFinal = bannerEarly = true;
            turnBanner.show(m.type, m.name, m.exit, dist, FINAL_SHOW_MS);
        } else {
            turnBanner.update(m.type, m.name, m.exit, dist);
        }
    }

    // Next-road card: once when the turn comes up, once more just before it; never stays.
    private static final long FIRST_ROAD_MS = 6000, EARLY_SHOW_MS = 6000, FINAL_SHOW_MS = 8000;
    private static final double FINAL_M = 150;
    private Route.Maneuver bannerFor;
    private boolean bannerEarly, bannerFinal, turnSpoken;

    /**
     * The hologram lifted the car (e.g. onto the top of a descent) or put it back. The red
     * dot follows, and the green dot flashes each time the car leaves its normal spot.
     */
    private void onCarLift(float dx, float dy) {
        // The red dot stays at its spot (the view follows it through corners); a beam links it
        // to the start of the raised road instead.
        float dist = (float) Math.hypot(dx, dy), dp = getResources().getDisplayMetrics().density;
        if (!carShifted && dist > 14 * dp) {
            carShifted = true;
            betaDot.flash();
        } else if (carShifted && dist < 6 * dp) {
            carShifted = false;
        }
    }

    /**
     * Puts the 3D BETA pop-up where the battery box is: same centre, at least 260 x 170 dp
     * (it may overlap neighbouring boxes when the battery box is small), kept on screen.
     */
    private void placePopup() {
        float d = getResources().getDisplayMetrics().density;
        int rw = hudRoot.getWidth(), rh = hudRoot.getHeight();
        if (rw == 0) return;
        int minW = Math.round(260 * d), minH = Math.round(170 * d);
        android.graphics.Rect b;
        if (batteryView.getVisibility() == View.VISIBLE && batteryView.getWidth() > 0) {
            b = new android.graphics.Rect(batteryView.getLeft(), batteryView.getTop(), batteryView.getRight(), batteryView.getBottom());
        } else {
            b = new android.graphics.Rect(0, rh - minH, minW, rh); // battery box hidden: bottom left
        }
        int w = Math.min(Math.max(b.width(), minW), Math.round(rw * 0.45f));
        int h = Math.min(Math.max(b.height(), minH), Math.round(rh * 0.6f));
        float m = 8 * d;
        float x = Math.max(m, Math.min(rw - w - m, b.centerX() - w / 2f));
        float y = Math.max(m, Math.min(rh - h - m, b.centerY() - h / 2f));
        android.view.ViewGroup.LayoutParams lp = road3d.getLayoutParams();
        lp.width = w;
        lp.height = h;
        road3d.setLayoutParams(lp);
        road3d.setX(x);
        road3d.setY(y);
    }

    private int betaAhead() {
        int m = prefs.getInt(PREF_BETA_AHEAD, 500);
        return m <= 200 ? 200 : m <= 500 ? 500 : 1000;
    }

    /**
     * 3D BETA: shows the road hologram only while a real climb or descent is ahead
     * (see ClimbDetector); the green dot blinks when it switches on.
     * @param p progress on the route, or null when there is none / off route
     */
    private void updateHologram(RouteTracker.Progress p) {
        Route r = routeTracker == null ? null : routeTracker.route();
        boolean on = false;
        if ((viewBeta || viewBeta2) && r != null && p != null) {
            double along = r.totalLength() - p.remainingM;
            on = climb.update(r, along, betaAhead(),
                    testDrive != null ? testDrive.simMs() : SystemClock.elapsedRealtime());
            // The pop-up covers the whole climb or descent (up to 1.5 km), never less than
            // your look-ahead setting.
            int ahead = betaAhead();
            if (on) {
                double hilly = ClimbDetector.hillyAhead(r, along, 1500);
                ahead = (int) Math.max(ahead, Math.min(1500, hilly + 80));
            }
            road3d.setAhead(ahead);
            road3dMap.setAhead(ahead);
        } else {
            climb.reset();
        }
        if (on != popupOpen) {
            popupOpen = on;
            if (on && viewBeta2) {
                road3dMap.open(true); // 3D V2: the map box itself turns into the 3D road
            } else if (on) {
                placePopup();
                road3d.open(true);
                // The pop-up takes the battery box's place while it is open.
                batteryView.animate().alpha(0f).setDuration(300).start();
            } else {
                road3d.open(false);
                road3dMap.open(false); // back to the normal 3D map
                batteryView.animate().alpha(1f).setDuration(300).start();
            }
            betaDot.show(on);
        }
    }

    // ------------------------------------------------------------ test drive

    /** Sidebar "Run test drive": closes the sidebar and plays the 20 s scripted drive. */
    private void startTestDrive() {
        if (testDrive != null) return;
        setEditing(false);
        double la = 14.5995, lo = 120.9842, brg = Double.NaN; // Manila, if the phone has no position yet
        if (testStartAt != null) { // debug: start somewhere else (e.g. for screenshots that don't show home)
            la = testStartAt[0];
            lo = testStartAt[1];
            brg = testStartAt.length > 2 ? testStartAt[2] : Double.NaN;
        } else if (lastFix != null) {
            la = lastFix.lat;
            lo = lastFix.lon;
            brg = lastFix.bearing;
        } else if (hasLocationPermission()) {
            Location l = gps.lastKnown();
            if (l != null) {
                la = l.getLatitude();
                lo = l.getLongitude();
            }
        }
        realFix = lastFix;
        savedTracker = routeTracker;
        TestDrive.Host th = new TestDrive.Host() {
            @Override
            public void onTestFix(LocationTracker.Fix fix) {
                handleFix(fix);
            }

            @Override
            public void onTestBattery(int percent, boolean plugged) {
                batteryView.setBattery(percent, plugged, false);
            }

            @Override
            public void onTestEnd() {
                endTestDrive();
            }
        };
        testDrive = launchDemo ? TestDrive.launch(la, lo, brg, th) : new TestDrive(la, lo, brg, th);
        launchDemo = false;
        Route r = testDrive.route();
        routeTracker = new RouteTracker(r);
        holoRoad.setRoute(r);
        road3d.setRoute(r);
        road3dMap.setRoute(r);
        climb.reset();
        offRouteCount = 0;
        routeShownAt = SystemClock.elapsedRealtime();
        if (hudMap != null) hudMap.jumpTo(la, lo, Double.isNaN(brg) ? 0 : brg);
        testDrive.start();
        if (hudMap != null) hudMap.setClock(testDrive::clockMs);
    }

    // ------------------------------------------------------------ track mode

    private void setupTrack() {
        trackScreen = new TrackScreen(this);
        ViewGroup root = (ViewGroup) hudRoot;
        // Over the HUD and its pop-ups, under the sidebar.
        root.addView(trackScreen, root.indexOfChild(road3d) + 1,
                new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        trackScreen.setVisibility(View.GONE);
        track = new TrackMode(prefs, new TrackMode.Host() {
            @Override
            public void onTrackChanged() {
                if (trackScreen.getVisibility() == View.VISIBLE) trackScreen.refresh();
                if (editPanel.getVisibility() == View.VISIBLE) syncTrackPanel();
                TrackMap tm = trackScreen.trackMap();
                if (tm != null) tm.showStart(track.track());
            }

            @Override
            public void sayLap(String text) {
                if (prefs.getBoolean(TrackMode.PREF_CALLOUTS, true) && !prefs.getBoolean(TrackMode.PREF_MUTE, false)) {
                    civvy.sayLap(text);
                }
            }
        });
        trackScreen.bind(track, new TrackScreen.Actions() {
            @Override
            public void onSetStart() {
                trackScreen.showMessage(track.setStartHere(), 4000);
            }

            @Override
            public void onSetFinish() {
                trackScreen.showMessage(track.setFinishHere(), 4000);
            }

            @Override
            public void onAddPoint() {
                trackScreen.showMessage(track.addPointHere(), 3000);
            }

            @Override
            public void onMute() {
                setTrackMute(!prefs.getBoolean(TrackMode.PREF_MUTE, false));
            }

            @Override
            public void onManualStart() {
                trackScreen.showMessage(track.manualStart(), 2000);
            }

            @Override
            public void onManualLap() {
                String m = track.manualEnd(true);
                if (m != null) trackScreen.showMessage(m, 2500);
            }

            @Override
            public void onManualStop() {
                String m = track.manualEnd(false);
                if (m != null) trackScreen.showMessage(m, 2500);
            }
        });
        findViewById(R.id.btn_track_point).setOnClickListener(v -> openTrackEditor(false));
        findViewById(R.id.btn_track_new_map).setOnClickListener(v -> openTrackEditor(true));
        findViewById(R.id.btn_track_clear_points).setOnClickListener(v -> {
            track.clearPoints();
            toast("Sectors cleared");
        });

        findViewById(R.id.btn_track).setOnClickListener(v -> requestTrackMode(!track.isOn()));
        findViewById(R.id.btn_track_mode).setOnClickListener(v -> requestTrackMode(!track.isOn()));
        findViewById(R.id.btn_track_lap_hand).setOnClickListener(v -> {
            String m = track.timer().running() ? track.manualEnd(!track.sprint()) : track.manualStart();
            if (m != null) toast(m);
            syncTrackPanel();
        });
        findViewById(R.id.btn_track_lap_cancel).setOnClickListener(v -> {
            toast(track.cancelLap());
            syncTrackPanel();
        });
        SegmentedControl type = findViewById(R.id.seg_track_type);
        type.setOptions("CIRCUIT", "A TO B");
        type.setOnSelectListener(i -> track.setSprint(i == 1));
        findViewById(R.id.btn_track_start).setOnClickListener(v -> toast(track.setStartHere()));
        findViewById(R.id.btn_track_finish).setOnClickListener(v -> toast(track.setFinishHere()));
        findViewById(R.id.btn_track_reset).setOnClickListener(v -> {
            track.resetLaps();
            toast("Laps cleared");
        });
        findViewById(R.id.btn_track_delete).setOnClickListener(v -> {
            Track t = track.track();
            if (t == null) return;
            new android.app.AlertDialog.Builder(this)
                    .setMessage("Delete " + t.name + " and its lap records?")
                    .setPositiveButton("Delete", (d, w) -> {
                        track.deleteCurrent();
                        toast(t.name + " deleted");
                    })
                    .setNegativeButton("Keep", null)
                    .show();
        });
        ToggleSwitch voice = findViewById(R.id.toggle_track_voice);
        voice.setChecked(prefs.getBoolean(TrackMode.PREF_CALLOUTS, true), false);
        voice.setOnCheckedChangeListener(on -> prefs.edit().putBoolean(TrackMode.PREF_CALLOUTS, on).apply());
        ToggleSwitch mute = findViewById(R.id.toggle_track_mute);
        mute.setChecked(prefs.getBoolean(TrackMode.PREF_MUTE, false), false);
        mute.setOnCheckedChangeListener(on -> {
            if (on != prefs.getBoolean(TrackMode.PREF_MUTE, false)) setTrackMute(on);
        });
        if (prefs.getBoolean(TrackMode.PREF_ON, false)) setTrackMode(true);
    }

    private View trackWarning;

    /**
     * Turning track mode on from the sidebar or by voice: the warning first, every time.
     * (Restoring it at start-up and the debug simulation go straight to setTrackMode.)
     */
    private void requestTrackMode(boolean on) {
        if (!on || track.isOn()) {
            setTrackMode(on);
            return;
        }
        if (trackWarning != null) return;
        trackWarning = getLayoutInflater().inflate(R.layout.track_warning, null);
        trackWarning.findViewById(R.id.track_warn_ok).setOnClickListener(v -> closeTrackWarning(true));
        trackWarning.findViewById(R.id.track_warn_cancel).setOnClickListener(v -> closeTrackWarning(false));
        // Beside the HUD, not inside it, so mirror modes never flip the text.
        addContentView(trackWarning, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
    }

    private void closeTrackWarning(boolean accepted) {
        View gone = trackWarning;
        if (gone == null) return;
        trackWarning = null;
        gone.animate().alpha(0f).setDuration(200)
                .withEndAction(() -> ((android.view.ViewGroup) gone.getParent()).removeView(gone)).start();
        if (accepted) setTrackMode(true);
    }

    private void setTrackMode(boolean on) {
        if (!on && trackSim != null) trackSim.stop();
        if (on && testDrive != null) testDrive.stop();
        LapTimer.Lap best = track.timer().sessionBest();
        int laps = track.timer().laps().size();
        track.setOn(on);
        trackScreen.setVisibility(on ? View.VISIBLE : View.GONE);
        applyTrackMute();
        applyTrackView();
        if (on && lastFix != null && !lastFix.network) {
            trackFix(lastFix.lat, lastFix.lon, lastFix.speedKmh, lastFix.bearing, lastFix.elapsedMs);
        }
        if (!on && best != null) {
            toast(laps + (laps == 1 ? " lap" : " laps") + ", best " + TrackMode.format(best.ms));
        }
        syncTrackPanel();
    }

    /**
     * The track editor on the movable map: place A, B, C…, drag, insert and delete sectors,
     * the line following the roads. {@code fresh} starts a new track; otherwise the current one.
     */
    private void openTrackEditor(boolean fresh) {
        hideKeyboard();
        double lat = Double.NaN, lon = Double.NaN;
        if (lastFix != null) {
            lat = lastFix.lat;
            lon = lastFix.lon;
        } else {
            android.location.Location l = hasLocationPermission() ? gps.lastKnown() : null;
            if (l != null) {
                lat = l.getLatitude();
                lon = l.getLongitude();
            }
        }
        TrackDraft draft = track.draft(fresh);
        final boolean isNew = fresh || track.track() == null;
        mapPicker.openMode(lat, lon, new TrackEditor(this, trackIo, trackRouters, draft, (ed, d) -> {
            Track cur = track.track();
            if (!isNew && cur != null && cur.bestMs > 0 && !d.driven()) {
                new android.app.AlertDialog.Builder(this)
                        .setMessage("Update " + cur.name + "? Its best lap times are cleared, since the line may have moved.")
                        .setPositiveButton("Update", (x, w) -> finishTrackEdit(d, false))
                        .setNeutralButton("Save as new", (x, w) -> finishTrackEdit(d, true))
                        .setNegativeButton("Cancel", null)
                        .show();
            } else {
                finishTrackEdit(d, isNew);
            }
        }));
    }

    private void finishTrackEdit(TrackDraft d, boolean asNew) {
        mapPicker.close();
        String m = track.saveDraft(d, asNew);
        if (editPanel.getVisibility() == View.VISIBLE) toast(m); // the sidebar covers the screen
        else trackScreen.showMessage(m, 3500);
        TrackMap tm = trackScreen.trackMap();
        if (tm != null) tm.showStart(track.track());
        syncTrackPanel();
    }

    /** Mutes or unmutes track mode (kept for next time). */
    private void setTrackMute(boolean on) {
        prefs.edit().putBoolean(TrackMode.PREF_MUTE, on).apply();
        applyTrackMute();
        trackScreen.showMessage(on ? "Muted. Answers to \"Hey Civvy\" still speak." : "Sound on.", 2500);
        ToggleSwitch t = findViewById(R.id.toggle_track_mute);
        if (t != null) t.setChecked(on, true);
    }

    private void applyTrackMute() {
        boolean m = prefs.getBoolean(TrackMode.PREF_MUTE, false);
        trackScreen.setMuted(m);
        if (civvy != null) civvy.setQuiet(m && track.isOn());
    }

    /** A position for track mode: the lap timer and the 3D map. */
    private void trackFix(double lat, double lon, double kmh, double brg, long t) {
        track.update(lat, lon, kmh, brg, t);
        TrackMap m = trackScreen.trackMap();
        if (m != null && track.isOn()) m.onFix(track.track(), lat, lon, brg, kmh, t);
    }

    /** The 3D map in the middle of the track screen, while track mode is on. */
    private void applyTrackView() {
        boolean want = track.isOn();
        TrackMap m = trackScreen.trackMap();
        if (want && m == null) {
            trackScreen.setTrackMap(new TrackMap(this, readAsset("hud_style.json")));
            trackScreen.trackMap().showStart(track.track());
        } else if (!want && m != null) {
            trackScreen.setTrackMap(null);
            m.destroy();
        }
    }

    /** The sidebar's track section, kept in step with the track mode. */
    private void syncTrackPanel() {
        if (track == null) return;
        boolean on = track.isOn();
        ((ImageView) findViewById(R.id.btn_track)).setColorFilter(on ? 0xFF2F80FF : 0xFF8A9199);
        TextView btn = findViewById(R.id.btn_track_mode);
        btn.setText(on ? "Exit track mode" : "Start track mode");
        findViewById(R.id.track_controls).setVisibility(on ? View.VISIBLE : View.GONE);
        if (!on) return;
        Track t = track.track();
        boolean sprint = track.sprint();
        ((SegmentedControl) findViewById(R.id.seg_track_type)).setSelectedIndex(sprint ? 1 : 0);
        findViewById(R.id.btn_track_clear_points).setVisibility(t != null && !t.points.isEmpty() ? View.VISIBLE : View.GONE);
        boolean lapOn = track.timer().running();
        TextView hand = findViewById(R.id.btn_track_lap_hand);
        hand.setVisibility(track.hasStart() ? View.VISIBLE : View.GONE);
        hand.setText(lapOn ? (sprint ? "End run now" : "End lap now (next starts)") : (sprint ? "Start run now" : "Start lap now"));
        findViewById(R.id.btn_track_lap_cancel).setVisibility(lapOn ? View.VISIBLE : View.GONE);
        ((TextView) findViewById(R.id.btn_track_point)).setText(t == null ? "Draw a track on the map" : "Edit track and sectors on map");
        findViewById(R.id.btn_track_new_map).setVisibility(t == null ? View.GONE : View.VISIBLE);
        ((TextView) findViewById(R.id.track_type_note)).setText(sprint
                ? "A to B: set start A and the finish, then add sectors B, C\u2026 on the map (hold on the track), or tap SECTOR on screen as you drive."
                : "Circuit: set start A and drive one lap, then add sectors B, C\u2026 on the map (hold on the track). On the first lap you can also tap ADD SECTOR on screen as you drive. Sectors run A\u2013B, B\u2013C, C\u2013A.");
        findViewById(R.id.btn_track_finish).setVisibility(sprint ? View.VISIBLE : View.GONE);
        findViewById(R.id.btn_track_delete).setVisibility(t != null ? View.VISIBLE : View.GONE);

        StringBuilder info = new StringBuilder();
        if (t == null) {
            info.append(track.pendingStart() ? "Start line marked: drive off through it." : "No track yet: set a start line.");
        } else {
            info.append(t.name).append(t.lengthM > 0 ? String.format(Locale.US, " \u00B7 %.2f km", t.lengthM / 1000) : "");
            StringBuilder pts = new StringBuilder("A");
            for (int i = 0; i < t.points.size(); i++) pts.append(" \u2192 ").append(Track.letter(i + 1));
            if (t.sprint) {
                if (t.hasFinish) pts.append(" \u2192 ").append(Track.letter(t.points.size() + 1)).append(" (finish)");
            } else {
                pts.append(" \u2192 A");
            }
            info.append("\n").append(pts).append(t.points.isEmpty() ? "  (sectors: thirds)" : "  \u00B7  " + t.sectorCount() + " sectors");
            if (t.bestMs > 0) info.append("\nBest ").append(TrackMode.format(t.bestMs));
            if (t.idealMs() > 0 && !t.sprint) info.append("  \u00B7  ideal ").append(TrackMode.format(t.idealMs()));
            List<LapTimer.Lap> laps = track.timer().laps();
            if (!laps.isEmpty()) {
                info.append("\n\nThis session");
                for (LapTimer.Lap l : laps) {
                    info.append(String.format(Locale.US, "\n%2d   %s   %s   %d km/h", l.number, TrackMode.format(l.ms),
                            l.hasDelta ? TrackMode.formatGap(l.deltaMs) : "     ", Math.round(l.topKmh)));
                }
            }
        }
        ((TextView) findViewById(R.id.track_info)).setText(info);

        LinearLayout list = findViewById(R.id.track_list);
        list.removeAllViews();
        for (Track s : track.tracks()) {
            TextView row = new TextView(this);
            row.setText(s.name + (s.sprint ? "  \u00B7  A to B" : "") + (s.bestMs > 0 ? "  \u00B7  " + TrackMode.format(s.bestMs) : "")
                    + "  \u00B7  " + s.lapCount + (s.sprint ? " runs" : " laps"));
            row.setTextSize(13);
            row.setTextColor(s == t ? 0xFFF2F5F7 : 0xFF8A9199);
            row.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL));
            row.setBackgroundResource(R.drawable.row_button_bg);
            int pad = Math.round(12 * getResources().getDisplayMetrics().density);
            row.setPadding(pad, 0, pad, 0);
            row.setGravity(android.view.Gravity.CENTER_VERTICAL);
            row.setCompoundDrawablesRelativeWithIntrinsicBounds(s == t ? R.drawable.ic_flag : 0, 0, 0, 0);
            row.setCompoundDrawablePadding(pad);
            row.setCompoundDrawableTintList(android.content.res.ColorStateList.valueOf(0xFF2F80FF));
            row.setOnClickListener(v -> {
                track.select(s);
                toast(s.name);
            });
            list.addView(row, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                    Math.round(40 * getResources().getDisplayMetrics().density)));
        }
        if (track.tracks().isEmpty()) {
            TextView none = new TextView(this);
            none.setText("None yet. Tracks are saved when you set a start line.");
            none.setTextSize(12);
            none.setTextColor(0xFF6C737B);
            list.addView(none);
        }
    }

    /** Civvy and debug: "on", "off", "start", "finish", "reset", "best". Returns what to say. */
    private String trackVoice(String action) {
        // Debug over USB (taps are blocked): "edit"/"editnew" open the track editor, "ed:…" drives it.
        if (action.startsWith("ed:")) {
            if (mapPicker.mode() instanceof TrackEditor) ((TrackEditor) mapPicker.mode()).debug(action.substring(3));
            return null;
        }
        switch (action) {
            case "edit":
            case "editnew":
                openTrackEditor(action.equals("editnew"));
                return "Here's the track on the map.";
            case "on":
                if (track.isOn()) return "Track mode is on.";
                requestTrackMode(true);
                return "Read the warning on screen, then say: I understand.";
            case "accept":
                if (trackWarning == null) return null;
                closeTrackWarning(true);
                return "Track mode. Closed courses only.";
            case "lapstart":
                if (!track.isOn()) return "Track mode is off.";
                return track.manualStart();
            case "lapnext":
            case "lapstop":
                if (!track.isOn()) return "Track mode is off.";
                return track.manualEnd(action.equals("lapnext"));
            case "lapcancel":
                if (!track.isOn()) return "Track mode is off.";
                return track.cancelLap();
            case "off": {
                LapTimer.Lap b = track.timer().sessionBest();
                setTrackMode(false);
                return b == null ? null : (track.sprint() ? "Best run today " : "Best lap today ") + TrackMode.format(b.ms).replace(":", " ") + ".";
            }
            case "start": {
                if (!track.isOn()) setTrackMode(true);
                String m = track.setStartHere();
                trackScreen.showMessage(m, 4000);
                return m;
            }
            case "finish": {
                String m = track.setFinishHere();
                trackScreen.showMessage(m, 4000);
                return m;
            }
            case "reset":
                track.resetLaps();
                return "Laps cleared.";
            case "mute":
            case "unmute":
                if (!track.isOn()) return "Mute is for track mode.";
                setTrackMute(action.equals("mute"));
                return action.equals("mute") ? "Muted." : "Sound on.";
            case "point": {
                String m = track.addPointHere();
                trackScreen.showMessage(m, 3000);
                return m;
            }
            case "clearpoints":
                track.clearPoints();
                return "Sectors cleared.";

            case "best": {
                Track t = track.track();
                LapTimer.Lap last = track.timer().lastLap();
                if (t == null || t.bestMs <= 0) return "No laps yet.";
                String s = "Best " + TrackMode.format(t.bestMs).replace(":", " ") + ".";
                if (last != null) s += " Last " + TrackMode.format(last.ms).replace(":", " ") + ".";
                return s;
            }
            default:
                return null;
        }
    }

    /** Debug: simulated laps of a 1 km circuit around (lat, lon). */
    private void startTrackSim(double lat, double lon, double hdg, boolean sprint) {
        if (trackSim != null) trackSim.stop();
        setTrackMode(true);
        trackSim = new TrackSim(lat, lon, hdg, new TrackSim.Host() {
            @Override
            public void onSimFix(double la, double lo, double kmh, double brg, long t) {
                trackFix(la, lo, kmh, brg, t);
                // First lap: points B and C, so the loop is A-B-C-A (A to B: A-B, then the finish C).
                Track tr = track.track();
                if (tr != null && track.timer().running() && track.timer().laps().isEmpty()) {
                    double d = track.timer().lapDistM();
                    if (tr.points.size() == 0 && d > 330) track.addPointAt(la, lo, brg, t);
                    else if (!sprint && tr.points.size() == 1 && d > 700) track.addPointAt(la, lo, brg, t);
                }
                // A to B: the first run ends 120 m before the start line, where the finish goes.
                if (track.needsFinish() && track.timer().running() && track.timer().lapDistM() > 940) {
                    track.setFinishAt(la, lo, brg, t);
                }
            }

            @Override
            public void onSimEnd() {
                trackSim = null;
                track.timer().abortLap(); // the unfinished lap isn't timed on the real clock
                trackScreen.setClock(null);
                track.setClock(null);
            }
        });
        double[] line = trackSim.startLine();
        track.setStartAt(line[0], line[1], line[2], sprint);
        trackScreen.setClock(trackSim::now);
        track.setClock(trackSim::now);
        trackSim.start();
    }

    // ------------------------------------------------------------ Civvy

    private static final String[] CIVVY_PRIVACY_NOTES = {
            "Says only who wrote and where: \"Maria, on Messenger.\"",
            "Adds what kind of message it is, never its words: \"Maria, on Messenger. A question.\"",
            "Asks first: \"Maria, on Messenger. Read it?\" Answer \"read\" or \"skip\".",
            "Reads every message out loud: \"Maria, on Messenger: are you on your way?\" Anyone in the car will hear it.",
    };

    private IndicatorDot listenDot;

    private void setupCivvy() {
        listenDot = findViewById(R.id.listen_dot);
        listenDot.setColor(0xFF4D8DFF);
        civvy.setHost(new Civvy.Host() {
            @Override
            public String etaPhrase() {
                return etaPhrase;
            }

            @Override
            public void applyPreset(String preset) {
                setPreset(preset);
            }

            @Override
            public void civvyChanged() {
                syncCivvy();
            }

            @Override
            public void setBox(String box, boolean on) {
                board.setSlotVisible(box, on);
                saveLayout(); // like the sidebar switches: the result becomes "my layout"
                updateEditBar();
            }

            @Override
            public void showNotice(String who, String text, int icon, long holdMs) {
                musicCard.hide(); // a message wins the spot
                noticeView.show(who, text, icon, holdMs);
            }

            @Override
            public void showListening(boolean on) {
                listenDot.show(on);
            }

            @Override
            public String track(String action) {
                return trackVoice(action);
            }

            @Override
            public boolean goTo(String place) {
                Destination d = savedPlace(place);
                if (d == null) return false;
                setDestination(d);
                toast("Route to " + (place.equals("home") ? "Home" : "Work"));
                return true;
            }
        });

        ((ToggleSwitch) findViewById(R.id.toggle_civvy_voice)).setOnCheckedChangeListener(v -> {
            prefs.edit().putBoolean(Civvy.PREF_VOICE_ON, v).apply();
            if (!v) civvy.hush();
            syncCivvy();
        });
        SegmentedControl voice = findViewById(R.id.seg_civvy_voice);
        voice.setOptions("ALBA", "CORI", "PHONE");
        voice.setOnSelectListener(i -> {
            prefs.edit().putInt(Civvy.PREF_VOICE, i).apply();
            civvy.applyVoice();
            civvy.preview();
        });
        ((ToggleSwitch) findViewById(R.id.toggle_civvy_directions)).setOnCheckedChangeListener(v ->
                prefs.edit().putBoolean(Civvy.PREF_DIRECTIONS, v).apply());
        ((ToggleSwitch) findViewById(R.id.toggle_civvy_calls)).setOnCheckedChangeListener(v ->
                prefs.edit().putBoolean(Civvy.PREF_CALLS, v).apply());
        ((ToggleSwitch) findViewById(R.id.toggle_civvy_popup)).setOnCheckedChangeListener(v -> {
            prefs.edit().putBoolean(Civvy.PREF_POPUP, v).apply();
            if (!v) noticeView.hide();
        });
        ((ToggleSwitch) findViewById(R.id.toggle_civvy_commands)).setOnCheckedChangeListener(v -> {
            prefs.edit().putBoolean(Civvy.PREF_COMMANDS, v).apply();
            if (v && !Civvy.hasMic(this)) {
                requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_MIC);
            }
            civvy.applyCommands();
            syncCivvy();
        });

        ToggleSwitch on = findViewById(R.id.toggle_civvy);
        on.setOnCheckedChangeListener(v -> {
            prefs.edit().putBoolean(Civvy.PREF_ON, v).apply();
            syncCivvy();
            if (v && !Civvy.hasAccess(this)) openCivvyAccess();
        });
        findViewById(R.id.btn_civvy_access).setOnClickListener(v -> openCivvyAccess());

        SegmentedControl privacy = findViewById(R.id.seg_civvy_privacy);
        privacy.setOptions("WHO", "+ HINT", "ASK FIRST", "READ IT");
        privacy.setOnSelectListener(i -> {
            prefs.edit().putInt(Civvy.PREF_PRIVACY, i).apply();
            syncCivvy();
            if (i == Civvy.PRIVACY_ASK && !Civvy.hasMic(this)) {
                requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_MIC);
            }
        });

        for (String[] a : Civvy.APPS) {
            ToggleSwitch t = findViewById(getResources().getIdentifier("toggle_app_" + a[0], "id", getPackageName()));
            if (t == null) continue;
            t.setOnCheckedChangeListener(v -> prefs.edit().putBoolean(Civvy.PREF_APP_PREFIX + a[0], v).apply());
        }

        EditText people = findViewById(R.id.civvy_people);
        people.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void afterTextChanged(android.text.Editable s) {
                prefs.edit().putString(Civvy.PREF_PEOPLE, s.toString()).apply();
            }
        });
        people.setOnEditorActionListener((v, actionId, e) -> {
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                v.clearFocus();
                InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
                imm.hideSoftInputFromWindow(v.getWindowToken(), 0);
            }
            return false;
        });

        findViewById(R.id.btn_civvy_test).setOnClickListener(v ->
                civvy.testMessage("Maria", "Are you on your way? We're at the restaurant already"));
    }

    private void syncCivvy() {
        boolean voiceOn = prefs.getBoolean(Civvy.PREF_VOICE_ON, true);
        ((ToggleSwitch) findViewById(R.id.toggle_civvy_voice)).setChecked(voiceOn, false);
        findViewById(R.id.seg_civvy_voice).setAlpha(voiceOn ? 1f : 0.4f);
        ((SegmentedControl) findViewById(R.id.seg_civvy_voice)).setSelectedIndex(prefs.getInt(Civvy.PREF_VOICE, Civvy.VOICE_ALBA));
        ((ToggleSwitch) findViewById(R.id.toggle_civvy_directions)).setChecked(prefs.getBoolean(Civvy.PREF_DIRECTIONS, true), false);
        ((ToggleSwitch) findViewById(R.id.toggle_civvy_popup)).setChecked(prefs.getBoolean(Civvy.PREF_POPUP, true), false);
        ((ToggleSwitch) findViewById(R.id.toggle_civvy_calls)).setChecked(prefs.getBoolean(Civvy.PREF_CALLS, true), false);
        ((ToggleSwitch) findViewById(R.id.toggle_civvy_commands)).setChecked(prefs.getBoolean(Civvy.PREF_COMMANDS, true), false);
        boolean on = prefs.getBoolean(Civvy.PREF_ON, false);
        ((ToggleSwitch) findViewById(R.id.toggle_civvy)).setChecked(on, false);
        findViewById(R.id.civvy_group).setVisibility(on ? View.VISIBLE : View.GONE);
        int privacy = prefs.getInt(Civvy.PREF_PRIVACY, Civvy.PRIVACY_HINT);
        ((SegmentedControl) findViewById(R.id.seg_civvy_privacy)).setSelectedIndex(privacy);
        ((TextView) findViewById(R.id.civvy_privacy_note)).setText(CIVVY_PRIVACY_NOTES[privacy]);
        for (String[] a : Civvy.APPS) {
            ToggleSwitch t = findViewById(getResources().getIdentifier("toggle_app_" + a[0], "id", getPackageName()));
            if (t != null) t.setChecked(Civvy.appOn(prefs, a[0]), false);
        }
        EditText people = findViewById(R.id.civvy_people);
        String saved = prefs.getString(Civvy.PREF_PEOPLE, "");
        if (!people.getText().toString().equals(saved)) people.setText(saved);
        updateCivvyAccess();
    }

    private void updateCivvyAccess() {
        TextView b = findViewById(R.id.btn_civvy_access);
        if (b == null) return;
        boolean ok = Civvy.hasAccess(this);
        b.setText(ok ? "Notification access: allowed" : "Allow notification access");
        b.setTextColor(ok ? 0xFF6C737B : 0xFFFFB347);
    }

    private void openCivvyAccess() {
        try {
            startActivity(Civvy.accessSettings());
            toast("Turn on \"Civvy (RoadTrack)\", then come back");
        } catch (Exception e) {
            toast("Open Settings > Notification access and allow Civvy (RoadTrack)");
        }
    }

    /** Asks once for the microphone when voice commands are on (needed for "Hey Civvy"). */
    private void maybeAskMic() {
        // Asked on each start until allowed (Android itself stops asking after two refusals).
        if (prefs.getBoolean(Civvy.PREF_COMMANDS, true) && !Civvy.hasMic(this)) {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_MIC);
        }
    }

    // ------------------------------------------------------------ presets

    private static final String[] MUSIC_NOTES = {
            "When music starts or the song changes, a card with the song and artist slides onto the map, then fades away.",
            "A NOW PLAYING box on the HUD with the song, artist and progress. Move and resize it in Layout.",
            "Music is not shown.",
    };
    private static final String PREF_PRESET = "preset";
    private static final String[] PRESETS = {"mine", "all", "focus", "map", "speed"};
    private static final String[] PRESET_NOTES = {
            "Your own layout: move, resize and hide containers as you like.",
            "Everything on, in your layout.",
            "Focus: a big map and the time.",
            "Map only.",
            "Speed only.",
    };
    private SegmentedControl segPreset;
    // Preset 1, 2 and 3: layouts of your own, each saved separately from "mine".
    private static final String[] SLOTS = {"slot1", "slot2", "slot3"};
    private SegmentedControl segSlots;
    private boolean slotJustMade;

    private static boolean isSlot(String p) {
        return p != null && p.startsWith("slot");
    }

    private static String slotKey(String slot) {
        return "layout_" + slot;
    }

    private String preset() {
        return prefs.getString(PREF_PRESET, "mine");
    }

    private void setupPresets() {
        segPreset = findViewById(R.id.seg_preset);
        segPreset.setOptions("MINE", "ALL", "FOCUS", "MAP", "SPEED");
        segPreset.setOnSelectListener(i -> setPreset(PRESETS[i]));
        segSlots = findViewById(R.id.seg_slots);
        segSlots.setOptions("PRESET 1", "PRESET 2", "PRESET 3");
        segSlots.setOnSelectListener(i -> setPreset(SLOTS[i]));
    }

    /** Switches the HUD to a preset. "mine" is the saved layout; the others don't change it. */
    private void setPreset(String p) {
        slotJustMade = false;
        if (isSlot(p) && prefs.getString(slotKey(p), null) == null) {
            // An empty preset starts as a copy of what is on the screen now.
            prefs.edit().putString(slotKey(p), board.toJson()).apply();
            slotJustMade = true;
        }
        prefs.edit().putString(PREF_PRESET, p).apply();
        applyPresetLayout(p);
        updateEditBar();
    }

    private void applyPresetLayout(String p) {
        java.util.Map<String, RectF> r = new java.util.HashMap<>();
        switch (p) {
            case "focus":
                r.put("map", new RectF(0.270f, 0.040f, 0.985f, 0.960f));
                r.put("clock", new RectF(0.015f, 0.060f, 0.250f, 0.330f));
                board.applyPreset(r);
                break;
            case "map":
                r.put("map", new RectF(0.140f, 0.030f, 0.860f, 0.970f));
                board.applyPreset(r);
                break;
            case "speed":
                r.put("speed", new RectF(0.250f, 0.180f, 0.750f, 0.820f));
                board.applyPreset(r);
                break;
            case "all":
                board.fromJson(prefs.getString(PREF_LAYOUT, null));
                for (String k : new String[]{"clock", "speed", "map", "status", "battery", "eta"}) {
                    board.setSlotVisible(k, true);
                }
                break;
            case "slot1":
            case "slot2":
            case "slot3":
                board.fromJson(prefs.getString(slotKey(p), prefs.getString(PREF_LAYOUT, null)));
                break;
            default:
                board.fromJson(prefs.getString(PREF_LAYOUT, null));
                break;
        }
        syncMusicBox();
        if (segPreset != null) syncMoreOptions();
    }

    // ------------------------------------------------------------ more options

    private static final String PREF_CLOCK = "clock_format";      // 0 phone, 1 12h, 2 24h
    private static final String PREF_SCREEN = "screen_brightness"; // 0 automatic, else 1..100
    private static final String PREF_TURN_CARD = "turn_card";

    private void setupMoreOptions() {
        SegmentedControl clock = findViewById(R.id.seg_clock);
        clock.setOptions("PHONE", "12 H", "24 H");
        clock.setOnSelectListener(i -> {
            prefs.edit().putInt(PREF_CLOCK, i).apply();
            ui.removeCallbacks(clockTick);
            clockTick.run();
        });
        HudSlider screen = findViewById(R.id.slider_screen);
        screen.setRange(0, 100);
        screen.setOnChangeListener((v, user) -> {
            prefs.edit().putInt(PREF_SCREEN, v).apply();
            applyScreenBrightness();
        });
        ((ToggleSwitch) findViewById(R.id.toggle_turn_card)).setOnCheckedChangeListener(v -> {
            prefs.edit().putBoolean(PREF_TURN_CARD, v).apply();
            if (!v && turnBanner != null) turnBanner.hide();
        });
        applyScreenBrightness();
    }

    private void syncMoreOptions() {
        ((SegmentedControl) findViewById(R.id.seg_clock)).setSelectedIndex(prefs.getInt(PREF_CLOCK, 0));
        ((HudSlider) findViewById(R.id.slider_screen)).setValue(prefs.getInt(PREF_SCREEN, 0));
        ((ToggleSwitch) findViewById(R.id.toggle_turn_card)).setChecked(prefs.getBoolean(PREF_TURN_CARD, true), false);
        if (segPreset != null) {
            String p = preset();
            segPreset.setSelectedIndex(java.util.Arrays.asList(PRESETS).indexOf(p)); // -1: a numbered preset
            segSlots.setSelectedIndex(java.util.Arrays.asList(SLOTS).indexOf(p));
            String note;
            if (isSlot(p)) {
                String n = p.substring(4);
                note = slotJustMade
                        ? "Preset " + n + " saved from what's on screen. Move, resize or hide boxes and they stay in Preset " + n + "."
                        : "Preset " + n + ": your saved layout. Changes you make now are kept in Preset " + n + ".";
            } else {
                note = PRESET_NOTES[Math.max(0, java.util.Arrays.asList(PRESETS).indexOf(p))];
            }
            ((TextView) findViewById(R.id.preset_note)).setText(note);
        }
    }

    private void applyScreenBrightness() {
        int v = prefs.getInt(PREF_SCREEN, 0);
        WindowManager.LayoutParams lp = getWindow().getAttributes();
        lp.screenBrightness = v <= 0 ? WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE : Math.max(0.02f, v / 100f);
        if (cooling) lp.screenBrightness = 0.08f;
        getWindow().setAttributes(lp);
    }

    private boolean clock24() {
        int c = prefs.getInt(PREF_CLOCK, 0);
        return c == 0 ? DateFormat.is24HourFormat(this) : c == 2;
    }

    /** What Civvy says for "how long": "12 minutes, 4.2 kilometres." (null without a route). */
    private String etaPhrase;

    private static String etaWords(double seconds, double meters) {
        int min = (int) Math.ceil(seconds / 60.0);
        String t = min >= 60 ? (min / 60) + (min / 60 == 1 ? " hour " : " hours ") + (min % 60) + " minutes"
                : min + (min == 1 ? " minute" : " minutes");
        double km = meters / 1000.0;
        String d = km < 1 ? Math.round(meters / 10) * 10 + " metres"
                : km < 10 ? String.format(Locale.US, "%.1f kilometres", km) : Math.round(km) + " kilometres";
        return t + ", " + d + ".";
    }

    /** Debug builds only: "adb shell am start ... --ez test_drive true" runs the test drive (for checking it without taps). */
    private double[] testStartAt; // debug builds: where the test drive starts, null = here

    private void maybeStartTestFromIntent(Intent intent) {
        boolean debuggable = (getApplicationInfo().flags & android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0;
        if (debuggable && intent != null && intent.getStringExtra("civvy_hear") != null) {
            String h = intent.getStringExtra("civvy_hear");
            intent.removeExtra("civvy_hear");
            ui.postDelayed(() -> civvy.simulateHeard(h), 1500);
        }
        if (debuggable && intent != null && intent.getIntExtra("test_heat", 0) != 0) {
            testHeat = intent.getIntExtra("test_heat", 0);
            intent.removeExtra("test_heat");
            final int t = testHeat;
            ui.postDelayed(() -> heatGuard(t / 10.0), 1500);
            if (t < 400) testHeat = 0; // cooled: back to the real temperature
        }
        if (debuggable && intent != null && intent.getStringExtra("civvy_call") != null) {
            String h = intent.getStringExtra("civvy_call");
            intent.removeExtra("civvy_call");
            ui.postDelayed(() -> civvy.testCall(h), 1500);
        }
        if (debuggable && intent != null && intent.getStringExtra("open_panel") != null) {
            // Debug: open the sidebar scrolled to a view, e.g. "btn_offline" (taps are blocked over USB).
            String id = intent.getStringExtra("open_panel");
            intent.removeExtra("open_panel");
            ui.postDelayed(() -> {
                slidePanel(true);
                View v = findViewById(getResources().getIdentifier(id, "id", getPackageName()));
                int y = 0;
                for (View c = v; c != null && !(c instanceof android.widget.ScrollView); c = (View) c.getParent()) y += c.getTop();
                View sv = v;
                while (sv != null && !(sv instanceof android.widget.ScrollView)) sv = (View) sv.getParent();
                final int top = y;
                if (sv != null) { final View s = sv; s.postDelayed(() -> s.scrollTo(0, Math.max(0, top - 40)), 400); }
            }, 1500);
        }
        if (debuggable && intent != null && intent.getStringExtra("test_song") != null) {
            String[] t = intent.getStringExtra("test_song").split("\\|", 2);
            intent.removeExtra("test_song");
            ui.postDelayed(() -> { if (nowPlaying != null) nowPlaying.pretend(t[0], t.length > 1 ? t[1] : ""); }, 1500);
        }
        if (debuggable && intent != null && intent.getIntExtra("music_mode", -1) >= 0) {
            int mode = intent.getIntExtra("music_mode", 0);
            intent.removeExtra("music_mode");
            setMusicMode(mode);
        }
        if (debuggable && intent != null && intent.getBooleanExtra("test_offline", false)) {
            intent.removeExtra("test_offline");
            ui.postDelayed(() -> saveMapOffline(findViewById(R.id.btn_offline)), 1500);
        }
        if (debuggable && intent != null && intent.getBooleanExtra("test_rain", false)) {
            intent.removeExtra("test_rain");
            ui.postDelayed(() -> civvy.alert("Rain in about 15 minutes.", "Rain ahead", "In about 15 min", NoticeView.RAIN, 10_000), 1500);
        }
        if (debuggable && intent != null && intent.getBooleanExtra("test_trip", false)) {
            intent.removeExtra("test_trip");
            ui.postDelayed(() -> {
                tripStartMs = SystemClock.elapsedRealtime() - 23 * 60_000L;
                tripMeters = 12_400;
                tripSummary();
            }, 1500);
        }
        if (debuggable && intent != null && intent.getStringExtra("civvy_turn") != null) {
            String h = intent.getStringExtra("civvy_turn");
            intent.removeExtra("civvy_turn");
            ui.postDelayed(() -> civvy.sayTurn(h), 1500);
        }
        if (debuggable && intent != null && intent.getBooleanExtra("dismiss_disclaimer", false)) {
            intent.removeExtra("dismiss_disclaimer"); // testing over USB, where taps are blocked
            ui.postDelayed(() -> {
                if (disclaimer != null) disclaimer.findViewById(R.id.disclaimer_ok).performClick();
            }, 500);
        }
        if (debuggable && intent != null && intent.getStringExtra("civvy_test") != null) {
            String[] t = intent.getStringExtra("civvy_test").split("\\|", 2);
            intent.removeExtra("civvy_test");
            ui.postDelayed(() -> {
                android.util.Log.i("Civvy", "voice " + civvy.describeVoice());
                // "Name|text", or "group:Group Name|Name|text" for a group chat
                if (t[0].startsWith("group:") && t.length > 1) {
                    String[] st = t[1].split("\\|", 2);
                    civvy.testGroupMessage(t[0].substring(6), st[0], st.length > 1 ? st[1] : "hello");
                } else {
                    civvy.testMessage(t[0], t.length > 1 ? t[1] : "hello");
                }
            }, 2500);
        }
        if (debuggable && intent != null && intent.getBooleanExtra("test_track", false)) {
            // Debug: drive simulated laps. --ez test_sprint true for A to B, --es test_at "lat,lon,bearing".
            intent.removeExtra("test_track");
            boolean sprint = intent.getBooleanExtra("test_sprint", false);
            intent.removeExtra("test_sprint");
            double[] at = {14.5995, 120.9842, 0};
            String a = intent.getStringExtra("test_at");
            intent.removeExtra("test_at");
            if (a != null) {
                try {
                    String[] p = a.split(",");
                    for (int i = 0; i < p.length && i < 3; i++) at[i] = Double.parseDouble(p[i].trim());
                } catch (NumberFormatException ignored) {
                }
            }
            ui.postDelayed(() -> startTrackSim(at[0], at[1], at[2], sprint), 2500);
        }
        if (debuggable && intent != null && intent.hasExtra("speed_style")) { // debug: 0 digital, 1 analog
            prefs.edit().putInt(PREF_SPEED_STYLE, intent.getIntExtra("speed_style", 0)).apply();
            intent.removeExtra("speed_style");
            applySpeedStyle();
        }
        if (debuggable && intent != null && intent.getStringExtra("track_cmd") != null) {
            String c = intent.getStringExtra("track_cmd"); // debug: run a sidebar action ("on", "off", "reset", ...)
            intent.removeExtra("track_cmd");
            ui.postDelayed(() -> trackVoice(c), 1500);
        }
        if (!debuggable || intent == null || !intent.getBooleanExtra("test_drive", false)) return;
        intent.removeExtra("test_drive");
        // Optional: --es test_at "lat,lon[,bearing]" starts the test drive there instead of here.
        testStartAt = null;
        String at = intent.getStringExtra("test_at");
        intent.removeExtra("test_at");
        if (at != null) {
            try {
                String[] a = at.split(",");
                testStartAt = new double[a.length];
                for (int i = 0; i < a.length; i++) testStartAt[i] = Double.parseDouble(a[i].trim());
            } catch (NumberFormatException e) {
                testStartAt = null;
            }
        }
        launchDemo = intent.getBooleanExtra("test_launch", false); // debug: the launch demo instead
        intent.removeExtra("test_launch");
        ui.postDelayed(this::startTestDrive, 2500);
    }

    /** Puts back the real route, position and battery. */
    private void endTestDrive() {
        testDrive = null;
        speedLimit = 0; // the practice road's sign goes with it
        setSpeedBadge(0);
        setSpeedAlert(false);
        if (hudMap != null) hudMap.setClock(null);
        routeTracker = savedTracker;
        savedTracker = null;
        offRouteCount = 0;
        climb.reset();
        holoRoad.setActive(false, false);
        betaDot.show(false);
        popupOpen = false;
        road3d.open(false);
        road3dMap.open(false);
        batteryView.setAlpha(1f);
        turnBanner.hide();
        holoRoad.setRoute(routeTracker == null ? null : routeTracker.route());
        road3d.setRoute(routeTracker == null ? null : routeTracker.route());
        road3dMap.setRoute(routeTracker == null ? null : routeTracker.route());
        if (routeTracker == null) {
            if (hudMap != null) hudMap.clearRoute();
            showNoRoute();
        }
        Intent battery = registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        if (battery != null) batteryReceiver.onReceive(this, battery);
        lastFix = realFix;
        realFix = null;
        if (lastFix != null) {
            if (hudMap != null) hudMap.jumpTo(lastFix.lat, lastFix.lon, lastFix.bearing);
            handleFix(lastFix);
        } else {
            showNoSpeed();
            updateStatus();
            if (hudMap != null && hasLocationPermission()) {
                Location l = gps.lastKnown();
                if (l != null) hudMap.jumpTo(l.getLatitude(), l.getLongitude(), Double.NaN);
            }
        }
    }

    /** Box or circle map window, with or without the edge fade (sidebar MAP VIEW). */
    private void applyMapShape() {
        boolean circle = prefs.getBoolean(PREF_MAP_CIRCLE, false);
        mapContainer.setOutlineProvider(MapFadeView.outlineFor(circle, 22 * getResources().getDisplayMetrics().density));
        mapContainer.setClipToOutline(true);
        mapContainer.invalidateOutline();
        mapFade.setCircle(circle);
        mapFade.setFade(prefs.getBoolean(PREF_MAP_FADE, false));
        mapFade.setStrength(prefs.getInt(PREF_FADE_STRENGTH, 40) / 100f);
        placeMarker(mapContainer.getWidth(), mapContainer.getHeight()); // car position depends on the shape
    }

    /** Pins the marker view at a fixed spot and tells the camera to keep the car under it. */
    private void placeMarker(int mapW, int mapH) {
        if (mapW == 0 || mapH == 0) return;
        int y;
        if (prefs.getBoolean(PREF_MAP_CIRCLE, false)) {
            // Circle: keep the car inside the round window, clear of the faded rim.
            float r = Math.min(mapW, mapH) / 2f;
            y = Math.round(mapH / 2f + r * (view3d ? 0.58f : 0.50f));
        } else {
            y = Math.round(mapH * (view3d ? MARKER_Y_3D : MARKER_Y));
        }
        int size = marker.getLayoutParams().width;
        markerHomeX = mapW / 2f - size / 2f;
        markerHomeY = y - size / 2f;
        marker.setX(markerHomeX + carLiftX);
        marker.setY(markerHomeY + carLiftY);
        // Green 3D BETA dot: top right of the map window (inside the circle in circle mode).
        float d = getResources().getDisplayMetrics().density;
        int ds = betaDot.getLayoutParams().width;
        if (prefs.getBoolean(PREF_MAP_CIRCLE, false)) {
            float r = Math.min(mapW, mapH) / 2f, k = (r - 16 * d) * 0.7071f;
            betaDot.setX(mapW / 2f + k - ds / 2f);
            betaDot.setY(mapH / 2f - k - ds / 2f);
        } else {
            betaDot.setX(mapW - 12 * d - ds);
            betaDot.setY(12 * d);
        }
        // Next-road card: bottom left of the map, out of the way of the road ahead and
        // left of the car; in the round map, pulled in so it fits inside the circle.
        android.widget.FrameLayout.LayoutParams blp = (android.widget.FrameLayout.LayoutParams) turnBanner.getLayoutParams();
        String bWas = place(blp);
        blp.gravity = android.view.Gravity.BOTTOM | android.view.Gravity.START;
        blp.topMargin = 0;
        if (prefs.getBoolean(PREF_MAP_CIRCLE, false)) {
            float r = Math.min(mapW, mapH) / 2f;
            blp.leftMargin = Math.round(mapW / 2f - r * 0.78f);
            blp.bottomMargin = Math.round(mapH / 2f - r * 0.45f);
            turnBanner.setMaxWidthPx(Math.round(r * 0.70f));
        } else {
            blp.leftMargin = Math.round(10 * d);
            blp.bottomMargin = Math.round(10 * d);
            turnBanner.setMaxWidthPx(Math.round(mapW / 2f - 40 * d));
        }
        if (!bWas.equals(place(blp))) turnBanner.setLayoutParams(blp); // only when moved: no layout loop
        // Message pop-up: top left of the map (the next-road card is bottom left);
        // in the round map, centred near the top inside the circle.
        android.widget.FrameLayout.LayoutParams nlp = (android.widget.FrameLayout.LayoutParams) noticeView.getLayoutParams();
        String nWas = place(nlp);
        if (prefs.getBoolean(PREF_MAP_CIRCLE, false)) {
            float r = Math.min(mapW, mapH) / 2f;
            nlp.gravity = android.view.Gravity.TOP | android.view.Gravity.CENTER_HORIZONTAL;
            nlp.leftMargin = 0;
            nlp.topMargin = Math.round(mapH / 2f - r * 0.80f);
            noticeView.setMaxWidthPx(Math.round(r * 1.15f));
        } else {
            nlp.gravity = android.view.Gravity.TOP | android.view.Gravity.START;
            nlp.leftMargin = Math.round(10 * d);
            nlp.topMargin = Math.round(10 * d);
            noticeView.setMaxWidthPx(Math.round(Math.max(mapW * 0.6f, Math.min(mapW - 60 * d, 320 * d))));
        }
        if (!nWas.equals(place(nlp))) noticeView.setLayoutParams(nlp);
        // The now-playing pop-up takes the same spot.
        android.widget.FrameLayout.LayoutParams mlp = (android.widget.FrameLayout.LayoutParams) musicCard.getLayoutParams();
        String mWas = place(mlp);
        mlp.gravity = nlp.gravity;
        mlp.leftMargin = nlp.leftMargin;
        mlp.topMargin = nlp.topMargin;
        musicCard.setMaxWidthPx(prefs.getBoolean(PREF_MAP_CIRCLE, false)
                ? Math.round(Math.min(mapW, mapH) / 2f * 1.25f) : Math.round(mapW - 20 * d));
        if (!mWas.equals(place(mlp))) musicCard.setLayoutParams(mlp);
        if (hudMap != null) {
            hudMap.setVehicleAnchor(y, mapH);
            hudMap.refresh();
        }
    }

    // ------------------------------------------------------------------ disclaimer

    private View disclaimer;
    /** Show the safety notice on the next onStart: a fresh start, or after a long time away. */
    private boolean disclaimerDue = true;
    private long stoppedAt;
    private static final long AWAY_MS = 30 * 60_000L;

    static final String DISCLAIMER_TEXT =
            "RoadTrack is a hobby project, not certified navigation. You use it at your own risk.\n\n"
            + "\u2022  Set the destination and layout before you drive. Don't handle the phone while driving.\n\n"
            + "\u2022  Made for night drives. In daylight the reflection is hard to see, and a phone on the "
            + "dashboard in the sun can overheat. Stop using it if the phone gets hot.\n\n"
            + "\u2022  Never leave the phone inside a parked car. Heat can damage the battery.\n\n"
            + "\u2022  Keep the phone flat and secured so it can't slide or block your view.\n\n"
            + "\u2022  Directions, speed and arrival times can be wrong. Always follow road signs and traffic "
            + "rules, and obey local laws on phones in vehicles.";

    /** The disclaimer with real bullets, so wrapped lines line up under the text, not the dot. */
    CharSequence disclaimerText(float d) {
        android.text.SpannableStringBuilder sb = new android.text.SpannableStringBuilder();
        String[] paras = DISCLAIMER_TEXT.split("\n\n");
        for (int i = 0; i < paras.length; i++) {
            String para = paras[i];
            boolean bullet = para.startsWith("\u2022");
            if (bullet) para = para.substring(1).trim();
            int start = sb.length();
            sb.append(para);
            if (bullet) {
                sb.setSpan(new android.text.style.BulletSpan((int) (10 * d)), start, sb.length(),
                        android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
            if (i < paras.length - 1) sb.append("\n\n");
        }
        return sb;
    }

    /** Shown when RoadTrack is opened (not on return from another app, never during a route). Never mirrored. */
    private void showDisclaimer() {
        if (disclaimer != null) return;
        disclaimer = getLayoutInflater().inflate(R.layout.disclaimer, null);
        disclaimer.findViewById(R.id.disclaimer_ok).setOnClickListener(v -> {
            View gone = disclaimer;
            disclaimer = null;
            gone.animate().alpha(0f).setDuration(200)
                    .withEndAction(() -> ((android.view.ViewGroup) gone.getParent()).removeView(gone)).start();
            startGpsOrAskPermission();
        });
        // Added beside the HUD, not inside it, so mirror modes never flip the text.
        addContentView(disclaimer, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
    }

    // ------------------------------------------------------------------ GPS

    private boolean hasLocationPermission() {
        return checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED;
    }

    private void startGpsOrAskPermission() {
        if (hasLocationPermission()) {
            gps.start();
            maybeAskMic();
        } else {
            requestPermissions(new String[]{
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION}, REQ_LOCATION);
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions, @NonNull int[] results) {
        super.onRequestPermissionsResult(requestCode, permissions, results);
        if (requestCode == REQ_MIC) {
            civvy.applyCommands();
            return;
        }
        if (requestCode == REQ_BT) {
            boolean ok = results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED;
            if (!ok) {
                prefs.edit().putBoolean(CarReceiver.PREF_AUTOSTART, false).apply();
                ((ToggleSwitch) findViewById(R.id.toggle_autostart)).setChecked(false, false);
                toast("Needs Nearby devices to notice the car");
            } else if (!android.provider.Settings.canDrawOverlays(this)) {
                askOverlay();
            }
            return;
        }
        if (requestCode != REQ_LOCATION) return;
        if (hasLocationPermission()) {
            gps.start();
            maybeAskMic();
            Location l = gps.lastKnown();
            if (l != null && hudMap != null && lastFix == null) hudMap.jumpTo(l.getLatitude(), l.getLongitude(), Double.NaN);
        } else {
            toast("RoadTrack needs precise location to work");
        }
    }

    @Override
    public void onFix(LocationTracker.Fix fix) {
        if (testDrive != null) {
            realFix = fix; // used again once the test drive ends
            return;
        }
        handleFix(fix);
    }

    /** A position from GPS, or from the test drive (then nothing is learned or rerouted). */
    private void handleFix(LocationTracker.Fix fix) {
        boolean test = testDrive != null;
        lastFix = fix;
        gpsLost = fix.network;
        // Wi-Fi/cell position: grey dot (approximate) and no speed reading, which it can't give.
        marker.setActive(!fix.network);
        if (fix.network) showNoSpeed();
        else showSpeed(fix.speedKmh);
        // Track mode times laps from real GPS only (not Wi-Fi positions, the test drive or the lap simulation).
        if (!fix.network && !test && trackSim == null) {
            trackFix(fix.lat, fix.lon, fix.speedKmh, fix.bearing, fix.elapsedMs);
        }

        Route snapRoute = null; // set when the car is on the route: the map then predicts along the road
        double snapAlong = Double.NaN;

        if (routeTracker != null) {
            RouteTracker.Progress p = routeTracker.update(fix.lat, fix.lon);
            if (p.remainingM < ARRIVED_M && !test) {
                etaCal.arrived(); // learn how this trip compared with the prediction
                tripSummary();
                endRoute();
            } else {
                if (p.offRouteM <= OFF_ROUTE_M) {
                    offRouteCount = 0;
                    if (p.offRouteM <= SNAP_M) {
                        // Snap to route: the car sits on the blue line and the map follows the road.
                        snapRoute = routeTracker.route();
                        snapAlong = snapRoute.totalLength() - p.remainingM;
                    }
                } else if (!test && fix.accuracyM < OFF_ROUTE_M && ++offRouteCount >= OFF_ROUTE_FIXES) {
                    requestRoute();
                }
                // Off the line: dotted link from the car to the route, like a "get back here" hint.
                if (hudMap != null) {
                    if (snapRoute == null) hudMap.showLink(fix.lat, fix.lon, p.lat, p.lon);
                    else hudMap.showLink(Double.NaN, 0, 0, 0);
                }
                // On the route the map keeps the grey/blue split under the moving car itself.
                if (hudMap != null && snapRoute == null) hudMap.showRouteProgress(routeTracker.route(), p);
                updateHologram(p.offRouteM <= OFF_ROUTE_M ? p : null);
                // Router time scaled by how the car is really moving (traffic, lights, stops).
                if (!test) etaCal.update(fix.elapsedMs, p.remainingS, fix.speedKmh, !fix.network && p.offRouteM <= SNAP_M);
                showEta(p.remainingS * (test ? 1 : etaCal.factor()), p.remainingM);
            }
        } else if (destination != null && !test) {
            requestRoute(); // destination arrived before the first fix, or a previous attempt failed
        }

        if (hudMap != null) hudMap.follow(fix.lat, fix.lon, fix.bearing, fix.speedKmh, snapRoute, snapAlong, fix.elapsedMs);
        updateSpeedLimit(fix, test);
        if (!test) {
            tripTrack(fix);
            checkRain(fix);
        }
        updateStatus();
    }

    @Override
    public void onSignalLost() {
        gpsLost = true;
        if (testDrive != null) return; // a test drive or launch demo has its own speed; real GPS dropping out doesn't matter
        marker.setActive(false);
        showNoSpeed();
        updateStatus();
    }

    /**
     * READY (green) only when the car can really be tracked: a fresh, accurate
     * GPS fix, the map loaded, internet for tiles/routing, and (when navigating)
     * a route the car is on. Otherwise NOT READY (red) with the first problem found.
     */
    private void updateStatus() {
        if (testDrive != null) {
            statusView.setStatus(true, String.format(Locale.US, "%s \u00B7 %s \u00B7 %d s", testDrive.isLaunch() ? "LAUNCH DEMO" : "TEST DRIVE", testDrive.phase(), testDrive.secondsLeft()));
            return;
        }
        boolean ready = false;
        String why;
        long age = lastFix == null ? Long.MAX_VALUE : SystemClock.elapsedRealtime() - lastFix.elapsedMs;
        if (!hasLocationPermission()) {
            why = "NO LOCATION PERMISSION";
        } else if (lastFix == null) {
            why = "SEARCHING GPS" + satellites();
        } else if (lastFix.network && age <= NETWORK_STALE_MS) {
            why = String.format(Locale.US, "WI-FI/CELL POSITION \u00B1%d m \u00B7 NO GPS", Math.round(lastFix.accuracyM)) + satellites();
        } else if (gpsLost || age > FIX_STALE_MS) {
            why = "GPS SIGNAL LOST" + satellites();
        } else if (lastFix.accuracyM > READY_ACCURACY_M) {
            why = String.format(Locale.US, "WEAK GPS \u00B1%d m", Math.round(lastFix.accuracyM));
        } else if (hudMap == null) {
            why = "MAP LOADING";
        } else if (!isOnline()) {
            why = "NO INTERNET";
        } else if (destination != null && routeTracker == null) {
            why = routing ? "ROUTING\u2026" : "NO ROUTE YET";
        } else if (routeTracker != null && offRouteCount > 0) {
            why = "OFF ROUTE";
        } else {
            ready = true;
            why = String.format(Locale.US, routeTracker != null ? "ON ROUTE \u00B7 GPS \u00B1%d m" : "GPS \u00B1%d m",
                    Math.round(lastFix.accuracyM));
        }
        statusView.setStatus(ready, why);
    }

    /**
     * " · 4/18 SATS": satellites used in a fix / satellites in view. A fix needs
     * at least 4 used; many in view but few used means a weak signal (indoors).
     */
    private String satellites() {
        int visible = gps.satellitesVisible();
        if (visible == 0) return " \u00B7 NO SATELLITES";
        return String.format(Locale.US, " \u00B7 %d/%d SATS", gps.satellitesUsed(), visible);
    }

    private boolean isOnline() {
        ConnectivityManager cm = getSystemService(ConnectivityManager.class);
        Network n = cm == null ? null : cm.getActiveNetwork();
        NetworkCapabilities c = n == null ? null : cm.getNetworkCapabilities(n);
        return c != null && c.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                && c.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED);
    }

    // ------------------------------------------------------------------ destination & routing

    private void handleShare(Intent intent) {
        if (!DestinationResolver.isNavigationIntent(intent)) return;
        if (Intent.ACTION_VIEW.equals(intent.getAction()) && intent.getData() == null) return;
        toast("Finding destination\u2026");
        io.execute(() -> {
            try {
                Destination d = DestinationResolver.resolve(intent);
                ui.post(() -> {
                    if (d == null) toast("Couldn't find a location in what was shared");
                    else setDestination(d);
                });
            } catch (IOException e) {
                ui.post(() -> toast("No connection: couldn't read the shared place"));
            }
        });
    }

    private void setDestination(Destination d) {
        endRoute();
        etaCal.startTrip();
        destination = d;
        tripStartMs = SystemClock.elapsedRealtime();
        tripMeters = 0;
        tripMaxKmh = 0;
        tripLast = null;
        NavService.start(this, shortLabel(d.label)); // keeps going with the screen off
        civvy.setKeepAlive(true);
        updateEditBar();
        if (lastFix == null) {
            toast("Destination set. Waiting for GPS\u2026");
        } else {
            lastRouteRequest = -ROUTE_RETRY_MS; // route right away
            requestRoute();
        }
    }

    /** Fetches a route from the last fix to the destination (rate-limited, one at a time). */
    private void requestRoute() {
        if (destination == null || lastFix == null || routing) return;
        long now = SystemClock.elapsedRealtime();
        if (now - lastRouteRequest < ROUTE_RETRY_MS) return;
        lastRouteRequest = now;
        routing = true;

        final int gen = ++routeGeneration;
        final LocationTracker.Fix from = lastFix;
        final Destination to = destination;
        final double heading = from.speedKmh > 10 ? from.bearing : Double.NaN;
        io.execute(() -> {
            try {
                Route r = router.route(from.lat, from.lon, to.lat, to.lon, heading);
                ui.post(() -> {
                    if (gen != routeGeneration) return;
                    routing = false;
                    if (testDrive != null) { // keep it for after the test drive
                        savedTracker = new RouteTracker(r);
                        etaCal.routeChanged();
                        return;
                    }
                    routeTracker = new RouteTracker(r);
                    holoRoad.setRoute(r);
        road3d.setRoute(r);
        road3dMap.setRoute(r);
                    routeShownAt = SystemClock.elapsedRealtime();
                    climb.reset();
                    updateHologram(null);
                    etaCal.routeChanged();
                    offRouteCount = 0;
                    if (lastFix != null) onFix(lastFix);
                });
            } catch (IOException e) {
                ui.post(() -> {
                    if (gen != routeGeneration) return;
                    routing = false;
                    if (routeTracker == null) toast("Route failed: " + e.getMessage());
                });
            }
        });
    }

    /** Arrived or cancelled. */
    private void endRoute() {
        routeGeneration++; // ignore any in-flight route request
        routing = false;
        destination = null;
        routeTracker = null;
        offRouteCount = 0;
        holoRoad.setRoute(null);
        road3d.setRoute(null);
        road3dMap.setRoute(null);
        climb.reset();
        updateHologram(null);
        if (hudMap != null) hudMap.clearRoute();
        turnBanner.hide();
        showNoRoute();
        NavService.stop(this);
        civvy.setKeepAlive(false);
        updateEditBar();
        updateStatus();
    }

    // ------------------------------------------------------------------ display

    private void showSpeed(double kmh) {
        int v = (int) Math.min(999, Math.round(kmh));
        int dim = v < 10 ? 2 : v < 100 ? 1 : 0; // leading zeros drawn dim, like "060"
        speedView.setText(String.format(Locale.US, "%03d", v), dim);
        speedGauge.setSpeed(kmh);
    }

    private void showNoSpeed() {
        speedView.setText("   ");
        speedGauge.setSpeed(Double.NaN);
    }

    private void showEta(double seconds, double meters) {
        etaPhrase = etaWords(seconds, meters);
        int minutes = (int) Math.ceil(seconds / 60.0);
        if (minutes < 100) {
            minutesView.setText(String.format(Locale.US, "%02d", minutes));
            minutesView.setUnit("MIN");
        } else {
            minutesView.setText(String.format(Locale.US, "%d:%02d", minutes / 60, minutes % 60));
            minutesView.setUnit("H");
        }
        double km = meters / 1000.0;
        distanceView.setText(km < 10
                ? String.format(Locale.US, "%.1f", km)
                : String.format(Locale.US, "%d", Math.round(km)));
    }

    private void showNoRoute() {
        minutesView.setText("--");
        minutesView.setUnit("MIN");
        distanceView.setText("--");
    }

    private final Runnable clockTick = new Runnable() {
        @Override
        public void run() {
            boolean h24 = clock24();
            String t = new SimpleDateFormat(h24 ? "HH:mm" : "h:mm", Locale.US).format(new Date());
            if (t.length() == 4) t = " " + t; // keep the ghost "8" in front of 9:45
            clockView.setText(t);
            updateStatus(); // also catches a fix going stale between GPS callbacks
            long now = System.currentTimeMillis();
            ui.postDelayed(this, 1000 - (now % 1000) + 5);
        }
    };

    // ------------------------------------------------------------------ display mode, edit mode, gestures

    private void setupGestures() {
        gestures = new GestureDetector(this, new GestureDetector.SimpleOnGestureListener() {
            @Override
            public boolean onDoubleTap(@NonNull MotionEvent e) {
                cycleDisplayMode();
                toast(DISPLAY_MODES[displayMode]);
                return true;
            }

            @Override
            public void onLongPress(@NonNull MotionEvent e) {
                setEditing(true);
            }
        });
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent ev) {
        if (!board.isEditing() && disclaimer == null) gestures.onTouchEvent(ev);
        return super.dispatchTouchEvent(ev);
    }

    private void setupEditBar() {
        // Short labels for the segmented control, same order as DISPLAY_MODES.
        segMirror.setOptions("OFF", "\u2194", "\u2195", "180\u00B0");
        segMirror.setOnSelectListener(this::setDisplayMode);

        segMap.setOptions("2D", "3D", "3D BETA", "3D V2");
        SegmentedControl segSpeed = findViewById(R.id.seg_speed_style);
        segSpeed.setOptions("DIGITAL", "ANALOG");
        segSpeed.setSelectedIndex(prefs.getInt(PREF_SPEED_STYLE, 0));
        segSpeed.setOnSelectListener(i -> {
            prefs.edit().putInt(PREF_SPEED_STYLE, i).apply();
            applySpeedStyle();
        });
        segMap.setOnSelectListener(i -> {
            view3d = i >= 1;
            viewBeta = i == 2;
            viewBeta2 = i == 3;
            prefs.edit().putBoolean(PREF_VIEW3D, view3d).putBoolean(PREF_VIEW_BETA, viewBeta)
                    .putBoolean(PREF_VIEW_BETA2, viewBeta2).apply();
            climb.reset();
            updateHologram(null);
            // Move the car anchor first, then animate the tilt so both change together.
            placeMarker(mapContainer.getWidth(), mapContainer.getHeight());
            if (hudMap != null) hudMap.setView3d(view3d);
            updateEditBar(); // show this mode's zoom, and Tilt only in 3D
        });

        // How close the map is inside its box: 0..100, 50 = automatic. Saved per mode.
        sliderZoom.setRange(0, 100);
        sliderZoom.setOnChangeListener((v, user) -> {
            prefs.edit().putInt(view3d ? PREF_ZOOM_3D : PREF_ZOOM_2D, v).apply();
            if (hudMap != null) hudMap.setZoomOffset(view3d, zoomLevels(v));
        });
        segShape.setOptions("BOX", "CIRCLE");
        segShape.setOnSelectListener(i -> {
            prefs.edit().putBoolean(PREF_MAP_CIRCLE, i == 1).apply();
            applyMapShape();
        });
        toggleFade.setOnCheckedChangeListener(on -> {
            prefs.edit().putBoolean(PREF_MAP_FADE, on).apply();
            applyMapShape();
        });
        sliderFade.setRange(0, 100);
        sliderFade.setAccent(0xFF9BA1A8);
        sliderFade.setOnChangeListener((v, user) -> {
            prefs.edit().putInt(PREF_FADE_STRENGTH, v).apply();
            mapFade.setStrength(v / 100f);
        });
        sliderTilt.setRange(20, 70);
        sliderTilt.setOnChangeListener((v, user) -> {
            prefs.edit().putInt(PREF_TILT_3D, v).apply();
            if (hudMap != null) hudMap.setTilt3d(v);
        });

        for (java.util.Map.Entry<String, ToggleSwitch> e : slotToggles.entrySet()) {
            final String key = e.getKey();
            e.getValue().setOnCheckedChangeListener(on -> {
                board.setSlotVisible(key, on);
                saveLayout();
            });
        }
        toggleBatteryIcon.setOnCheckedChangeListener(on -> {
            batteryView.setShowIcon(on);
            prefs.edit().putBoolean(PREF_BATTERY_ICON, on).apply();
        });
        toggleChargeColor.setOnCheckedChangeListener(on -> {
            batteryView.setChargingColor(on);
            prefs.edit().putBoolean(PREF_CHARGE_COLOR, on).apply();
        });
        toggleEtaFlag.setOnCheckedChangeListener(on -> {
            etaPanel.setShowFlag(on);
            prefs.edit().putBoolean(PREF_ETA_FLAG, on).apply();
        });
        toggleGhost.setOnCheckedChangeListener(on -> {
            prefs.edit().putBoolean(PREF_GHOST, on).apply();
            SevenSegmentView.setShowGhost(on);
            invalidateTree(board);
        });

        sliderRoute.setAccent(0xFF2F80FF);
        segAhead.setOptions("200 M", "500 M", "1 KM");
        segAhead.setOnSelectListener(i -> {
            prefs.edit().putInt(PREF_BETA_AHEAD, BETA_AHEAD_M[i]).apply();
            holoRoad.setAhead(BETA_AHEAD_M[i]);
        });
        sliderRoute.setOnChangeListener((v, user) -> {
            holoRoad.setBrightness(v / 100f);
            if (hudMap != null) hudMap.setRouteBrightness(v / 100f);
            prefs.edit().putInt(PREF_ROUTE_BRIGHTNESS, v).apply();
        });
        sliderMarker.setAccent(0xFFE3141C);
        sliderMarker.setOnChangeListener((v, user) -> {
            marker.setAlpha(v / 100f);
            prefs.edit().putInt(PREF_MARKER_BRIGHTNESS, v).apply();
        });

        destInput.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_SEARCH || actionId == EditorInfo.IME_ACTION_DONE) {
                searchDestination();
                return true;
            }
            return false;
        });
        findViewById(R.id.dest_search).setOnClickListener(v -> searchDestination());
        findViewById(R.id.dest_map).setOnClickListener(v -> openMapPicker());
        findViewById(R.id.btn_eta_reset).setOnClickListener(v -> {
            etaCal.resetLearning();
            updateEditBar();
            toast("ETA learning reset");
        });

        findViewById(R.id.btn_reset).setOnClickListener(v -> {
            board.resetToDefaults();
            saveLayout();
        });
        findViewById(R.id.btn_test_drive).setOnClickListener(v -> startTestDrive());
        findViewById(R.id.btn_launch_demo).setOnClickListener(v -> {
            launchDemo = true;
            startTestDrive();
        });
        findViewById(R.id.btn_save_home).setOnClickListener(v -> { if (destination != null) savePlace("home", destination); });
        findViewById(R.id.btn_save_work).setOnClickListener(v -> { if (destination != null) savePlace("work", destination); });
        findViewById(R.id.btn_offline).setOnClickListener(v -> saveMapOffline((TextView) v));
        ((ToggleSwitch) findViewById(R.id.toggle_speed_limit)).setOnCheckedChangeListener(v -> {
            prefs.edit().putBoolean(PREF_LIMIT, v).apply();
            if (lastFix != null) updateSpeedLimit(lastFix, testDrive != null);
        });
        ((ToggleSwitch) findViewById(R.id.toggle_heat)).setOnCheckedChangeListener(v -> {
            prefs.edit().putBoolean(PREF_HEAT, v).apply();
            if (!v && cooling) stopCooling();
        });
        SegmentedControl music = findViewById(R.id.seg_music);
        music.setOptions("POP-UP", "BOX", "OFF");
        music.setOnSelectListener(this::setMusicMode);
        // Also in the box list: on = the NOW PLAYING box, off = back to the pop-up.
        ((ToggleSwitch) findViewById(R.id.toggle_music)).setOnCheckedChangeListener(on ->
                setMusicMode(on ? MUSIC_BOX : MUSIC_POPUP));
        ((ToggleSwitch) findViewById(R.id.toggle_rain)).setOnCheckedChangeListener(v ->
                prefs.edit().putBoolean(PREF_RAIN, v).apply());
        ((ToggleSwitch) findViewById(R.id.toggle_autostart)).setOnCheckedChangeListener(v -> {
            prefs.edit().putBoolean(CarReceiver.PREF_AUTOSTART, v).apply();
            if (!v) return;
            // Hearing the car connect needs "Nearby devices"; opening by itself needs "Display over other apps".
            if (android.os.Build.VERSION.SDK_INT >= 31
                    && checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(new String[]{Manifest.permission.BLUETOOTH_CONNECT}, REQ_BT);
            } else if (!android.provider.Settings.canDrawOverlays(this)) {
                askOverlay();
            }
        });
        setupCivvy();
        setupTrack();
        ((TextView) findViewById(R.id.safety_note)).setText(
                disclaimerText(getResources().getDisplayMetrics().density));
        View credit = findViewById(R.id.map_credit);
        credit.animate().alpha(0f).setStartDelay(8000).setDuration(1500)
                .withEndAction(() -> credit.setVisibility(View.GONE)).start();
        setupPresets();
        setupMoreOptions();
        btnCancelRoute.setOnClickListener(v -> {
            endRoute();
            toast("Route ended");
        });
        findViewById(R.id.btn_done).setOnClickListener(v -> setEditing(false));
        // Tuck the sidebar away to reach boxes underneath it; the edge tab brings it back.
        findViewById(R.id.btn_collapse).setOnClickListener(v -> setPanelCollapsed(true));
        findViewById(R.id.btn_swap_side).setOnClickListener(v -> {
            panelLeft = !panelLeft;
            prefs.edit().putBoolean(PREF_PANEL_LEFT, panelLeft).apply();
            applyPanelSide();
            // Slide in on the new side so the move is easy to follow.
            slidePanel(true);
        });
        panelLeft = prefs.getBoolean(PREF_PANEL_LEFT, false);
        applyPanelSide();
        editTab.setOnClickListener(v -> setPanelCollapsed(false));
        updateEditBar();
    }

    /**
     * Puts the sidebar (and its edge tab) on the left or right edge, so boxes under
     * it can be reached: the cyan stripe, padding and arrows follow the side.
     */
    private void applyPanelSide() {
        float d = getResources().getDisplayMetrics().density;
        int edge = panelLeft ? android.view.Gravity.START : android.view.Gravity.END;

        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) editPanel.getLayoutParams();
        lp.gravity = edge;
        editPanel.setLayoutParams(lp);
        editPanel.setBackgroundResource(panelLeft ? R.drawable.panel_bg_left : R.drawable.panel_bg);
        int inner = Math.round(24 * d), outer = Math.round(20 * d); // extra room beside the stripe
        editPanel.setPaddingRelative(panelLeft ? outer : inner, editPanel.getPaddingTop(),
                panelLeft ? inner : outer, editPanel.getPaddingBottom());

        FrameLayout.LayoutParams tp = (FrameLayout.LayoutParams) editTab.getLayoutParams();
        tp.gravity = edge | android.view.Gravity.CENTER_VERTICAL;
        editTab.setLayoutParams(tp);
        editTab.setBackgroundResource(panelLeft ? R.drawable.panel_tab_bg_left : R.drawable.panel_tab_bg);
        ((android.widget.ImageView) editTab).setImageResource(panelLeft ? R.drawable.ic_chevron_right : R.drawable.ic_chevron_left);
        int tabPad = Math.round(6 * d);
        editTab.setPaddingRelative(panelLeft ? 0 : tabPad, 0, panelLeft ? tabPad : 0, 0);

        ((android.widget.ImageView) findViewById(R.id.btn_collapse))
                .setImageResource(panelLeft ? R.drawable.ic_chevron_left : R.drawable.ic_chevron_right);
    }

    private void setPanelCollapsed(boolean collapsed) {
        panelCollapsed = collapsed;
        if (collapsed) {
            slidePanel(false);
            editTab.setVisibility(View.VISIBLE);
        } else {
            editTab.setVisibility(View.GONE);
            slidePanel(true);
        }
    }

    /** Slides the sidebar in from / out to the right edge. */
    private void slidePanel(boolean show) {
        float offscreen = (panelLeft ? -300 : 300) * getResources().getDisplayMetrics().density;
        editPanel.animate().cancel();
        // The sidebar is see-through: fade the track screen behind it so its numbers don't show through.
        if (trackScreen != null) trackScreen.setDimmed(show);
        if (show) {
            syncTrackPanel();
            editPanel.setVisibility(View.VISIBLE);
            editPanel.setTranslationX(offscreen);
            editPanel.animate().translationX(0).setDuration(220)
                    .setInterpolator(new DecelerateInterpolator()).withEndAction(null).start();
        } else if (editPanel.getVisibility() == View.VISIBLE) {
            editPanel.animate().translationX(offscreen).setDuration(180)
                    .setInterpolator(new AccelerateInterpolator())
                    .withEndAction(() -> editPanel.setVisibility(View.GONE)).start();
        }
    }

    private void updateEditBar() {
        segMirror.setSelectedIndex(displayMode);
        segMap.setSelectedIndex(viewBeta2 ? 3 : viewBeta ? 2 : view3d ? 1 : 0);
        betaGroup.setVisibility(viewBeta || viewBeta2 ? View.VISIBLE : View.GONE);
        int ahead = betaAhead();
        segAhead.setSelectedIndex(ahead <= 200 ? 0 : ahead <= 500 ? 1 : 2);
        zoomLabel.setText(view3d ? "Zoom (3D)" : "Zoom (2D)");
        sliderZoom.setValue(prefs.getInt(view3d ? PREF_ZOOM_3D : PREF_ZOOM_2D, 50));
        tiltGroup.setVisibility(view3d ? View.VISIBLE : View.GONE);
        segShape.setSelectedIndex(prefs.getBoolean(PREF_MAP_CIRCLE, false) ? 1 : 0);
        syncCivvy();
        syncMoreOptions();
        toggleFade.setChecked(prefs.getBoolean(PREF_MAP_FADE, false), false);
        sliderFade.setValue(prefs.getInt(PREF_FADE_STRENGTH, 40));
        sliderTilt.setValue(prefs.getInt(PREF_TILT_3D, 55));
        for (java.util.Map.Entry<String, ToggleSwitch> e : slotToggles.entrySet()) {
            e.getValue().setChecked(board.isSlotVisible(e.getKey()), false);
        }
        toggleBatteryIcon.setChecked(prefs.getBoolean(PREF_BATTERY_ICON, true), false);
        toggleChargeColor.setChecked(prefs.getBoolean(PREF_CHARGE_COLOR, true), false);
        toggleEtaFlag.setChecked(prefs.getBoolean(PREF_ETA_FLAG, false), false);
        toggleGhost.setChecked(prefs.getBoolean(PREF_GHOST, true), false);
        sliderRoute.setValue(prefs.getInt(PREF_ROUTE_BRIGHTNESS, 100));
        sliderMarker.setValue(prefs.getInt(PREF_MARKER_BRIGHTNESS, 100));
        btnCancelRoute.setVisibility(destination != null ? View.VISIBLE : View.GONE);
        findViewById(R.id.dest_save).setVisibility(destination != null ? View.VISIBLE : View.GONE);
        ((ToggleSwitch) findViewById(R.id.toggle_speed_limit)).setChecked(prefs.getBoolean(PREF_LIMIT, true), false);
        ((ToggleSwitch) findViewById(R.id.toggle_heat)).setChecked(prefs.getBoolean(PREF_HEAT, true), false);
        ((SegmentedControl) findViewById(R.id.seg_music)).setSelectedIndex(musicMode());
        ((ToggleSwitch) findViewById(R.id.toggle_music)).setChecked(musicMode() == MUSIC_BOX, false);
        ((TextView) findViewById(R.id.music_note)).setText(MUSIC_NOTES[musicMode()]);
        ((ToggleSwitch) findViewById(R.id.toggle_rain)).setChecked(prefs.getBoolean(PREF_RAIN, true), false);
        ((ToggleSwitch) findViewById(R.id.toggle_autostart)).setChecked(prefs.getBoolean(CarReceiver.PREF_AUTOSTART, false), false);
        if (destination != null) {
            destCurrent.setText(destination.label);
            destCurrent.setVisibility(View.VISIBLE);
        } else {
            destCurrent.setVisibility(View.GONE);
        }
        if (!showingResults) showRecents();
        double lf = etaCal.learnedFactor();
        ((TextView) findViewById(R.id.eta_learned)).setText(Math.abs(lf - 1) < 0.005
                ? "Times come from the route. RoadTrack adjusts them as you drive and learns your typical pace after each trip."
                : String.format(Locale.US, "Learned from your trips: you usually take %d%% %s than the route predicts.",
                        Math.round(Math.abs(lf - 1) * 100), lf > 1 ? "longer" : "less time"));
    }

    /** Zoom slider 0..100 -> zoom levels -2..+2 (50 = the automatic zoom, unchanged). */
    private static double zoomLevels(int slider) {
        return (slider - 50) / 25.0;
    }

    private static void invalidateTree(View v) {
        v.invalidate();
        if (v instanceof android.view.ViewGroup) {
            android.view.ViewGroup g = (android.view.ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) invalidateTree(g.getChildAt(i));
        }
    }

    // ------------------------------------------------------------------ destination search

    /** Looks up what was typed (on Search only: Nominatim allows no search-as-you-type). */
    private void searchDestination() {
        String q = destInput.getText().toString().trim();
        if (q.isEmpty()) return;
        hideKeyboard();
        destMessage.setText("Searching\u2026");
        destMessage.setVisibility(View.VISIBLE);
        destResults.removeAllViews();
        showingResults = true;
        final double lat = lastFix != null ? lastFix.lat : Double.NaN;
        final double lon = lastFix != null ? lastFix.lon : Double.NaN;
        final int gen = ++searchGeneration;
        io.execute(() -> {
            try {
                List<Destination> found = DestinationResolver.search(q, lat, lon, 5);
                ui.post(() -> {
                    if (gen != searchGeneration) return;
                    if (found.isEmpty()) {
                        destMessage.setText("No places found for \u201C" + q + "\u201D");
                    } else {
                        destMessage.setVisibility(View.GONE);
                        fillDestinationList(found);
                    }
                });
            } catch (IOException e) {
                ui.post(() -> {
                    if (gen == searchGeneration) destMessage.setText("No connection: couldn\u2019t search");
                });
            }
        });
    }

    /** Recently chosen destinations, shown under the search box until a search is made. */
    private void showRecents() {
        List<Destination> recents = loadRecents();
        destResults.removeAllViews();
        Destination home = savedPlace("home"), work = savedPlace("work");
        if (recents.isEmpty() && home == null && work == null) {
            destMessage.setVisibility(View.GONE);
            return;
        }
        destMessage.setText(recents.isEmpty() ? "SAVED" : "SAVED AND RECENT");
        destMessage.setVisibility(View.VISIBLE);
        fillDestinationList(recents);
        if (work != null) addPlaceRow("Work", work);
        if (home != null) addPlaceRow("Home", home);
    }

    /** "Home · 12 Main St" at the top of the list. */
    private void addPlaceRow(String name, Destination d) {
        TextView row = new TextView(new android.view.ContextThemeWrapper(this, R.style.PanelResultRow), null, 0, R.style.PanelResultRow);
        row.setText(name + " \u00B7 " + shortLabel(d.label));
        row.setTextColor(0xFF2F80FF);
        row.setOnClickListener(v -> chooseDestination(d));
        destResults.addView(row, 0, new android.widget.LinearLayout.LayoutParams(
                android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                android.widget.LinearLayout.LayoutParams.WRAP_CONTENT));
    }

    private void fillDestinationList(List<Destination> list) {
        destResults.removeAllViews();
        for (Destination d : list) {
            TextView row = new TextView(new android.view.ContextThemeWrapper(this, R.style.PanelResultRow), null, 0, R.style.PanelResultRow);
            row.setText(d.label);
            row.setOnClickListener(v -> chooseDestination(d));
            destResults.addView(row, new android.widget.LinearLayout.LayoutParams(
                    android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                    android.widget.LinearLayout.LayoutParams.WRAP_CONTENT));
        }
    }

    private void chooseDestination(Destination d) {
        hideKeyboard();
        destInput.setText("");
        destInput.clearFocus();
        showingResults = false;
        saveRecent(d);
        setDestination(d); // routes from the current position and refreshes the sidebar
        toast("Route to " + shortLabel(d.label));
    }

    private static String shortLabel(String label) {
        int c = label.indexOf(',');
        return c > 0 ? label.substring(0, c) : label;
    }

    private List<Destination> loadRecents() {
        List<Destination> out = new java.util.ArrayList<>();
        try {
            org.json.JSONArray a = new org.json.JSONArray(prefs.getString(PREF_RECENTS, "[]"));
            for (int i = 0; i < a.length(); i++) {
                org.json.JSONObject o = a.getJSONObject(i);
                out.add(new Destination(o.getDouble("lat"), o.getDouble("lon"), o.getString("label")));
            }
        } catch (org.json.JSONException ignored) {
        }
        return out;
    }

    private void saveRecent(Destination d) {
        List<Destination> list = loadRecents();
        // Newest first, no duplicates (same place within ~50 m), at most 5.
        java.util.Iterator<Destination> it = list.iterator();
        while (it.hasNext()) {
            Destination r = it.next();
            if (Geo.distance(r.lat, r.lon, d.lat, d.lon) < 50) it.remove();
        }
        list.add(0, d);
        org.json.JSONArray a = new org.json.JSONArray();
        try {
            for (int i = 0; i < Math.min(5, list.size()); i++) {
                Destination r = list.get(i);
                a.put(new org.json.JSONObject().put("lat", r.lat).put("lon", r.lon).put("label", r.label));
            }
        } catch (org.json.JSONException ignored) {
        }
        prefs.edit().putString(PREF_RECENTS, a.toString()).apply();
    }

    /** Opens the movable map at the car (or the last known position). */
    private void openMapPicker() {
        hideKeyboard();
        destInput.clearFocus();
        double lat = Double.NaN, lon = Double.NaN;
        if (lastFix != null) {
            lat = lastFix.lat;
            lon = lastFix.lon;
        } else {
            android.location.Location l = hasLocationPermission() ? gps.lastKnown() : null;
            if (l != null) {
                lat = l.getLatitude();
                lon = l.getLongitude();
            }
        }
        mapPicker.open(lat, lon);
    }

    private void hideKeyboard() {
        InputMethodManager imm = getSystemService(InputMethodManager.class);
        if (imm != null) imm.hideSoftInputFromWindow(destInput.getWindowToken(), 0);
    }

    private void setEditing(boolean editing) {
        if (editing && testDrive != null) testDrive.stop();
        board.setEditing(editing);
        if (!editing) {
            hideKeyboard();
            mapPicker.close();
            destInput.clearFocus();
            showingResults = false;
        }
        panelCollapsed = false;
        editTab.setVisibility(View.GONE);
        slidePanel(editing);
        updateEditBar();
        applyDisplayMode(); // edit un-mirrored, so dragging follows the finger
    }

    private void cycleDisplayMode() {
        setDisplayMode((displayMode + 1) % DISPLAY_MODES.length);
    }

    private void setDisplayMode(int mode) {
        displayMode = mode;
        prefs.edit().putInt(PREF_DISPLAY, displayMode).apply();
        applyDisplayMode();
        updateEditBar();
    }

    /**
     * Mirrors/rotates the whole HUD for windshield reflection and maxes out the
     * brightness in reflection modes. While editing the layout the HUD is shown
     * normally so touches line up with what you see.
     */
    private void applyDisplayMode() {
        boolean editing = board.isEditing();
        boolean flipX = !editing && (displayMode == 1 || displayMode == 3);
        boolean flipY = !editing && (displayMode == 2 || displayMode == 3);
        hudRoot.setScaleX(flipX ? -1f : 1f);
        hudRoot.setScaleY(flipY ? -1f : 1f);
        WindowManager.LayoutParams lp = getWindow().getAttributes();
        lp.screenBrightness = displayMode != 0 ? 1f : WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE;
        if (cooling) lp.screenBrightness = 0.08f; // too hot: dim to let it cool
        getWindow().setAttributes(lp);
    }

    private static String place(android.widget.FrameLayout.LayoutParams lp) {
        return lp.gravity + "," + lp.leftMargin + "," + lp.topMargin + "," + lp.bottomMargin;
    }

    private void saveLayout() {
        // In Preset 1, 2 or 3, changes stay in that preset. Otherwise, moving, resizing or hiding a
        // container while a preset is shown makes that your layout.
        String p = preset();
        if (isSlot(p)) prefs.edit().putString(slotKey(p), board.toJson()).apply();
        else prefs.edit().putString(PREF_LAYOUT, board.toJson()).putString(PREF_PRESET, "mine").apply();
        if (segPreset != null) syncMoreOptions();
    }

    @SuppressWarnings("deprecation")
    private void hideSystemBars() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            getWindow().setDecorFitsSystemWindows(false);
            WindowInsetsController c = getWindow().getInsetsController();
            if (c != null) {
                c.hide(WindowInsets.Type.systemBars());
                c.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            }
        } else {
            getWindow().getDecorView().setSystemUiVisibility(
                    View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                            | View.SYSTEM_UI_FLAG_FULLSCREEN
                            | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                            | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                            | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                            | View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
        }
    }

    // ------------------------------------------------------------------ helpers

    private void toast(String msg) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
    }

    private String readAsset(String name) {
        try (InputStream in = getAssets().open(name)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            return out.toString(StandardCharsets.UTF_8.name());
        } catch (IOException e) {
            throw new IllegalStateException("Missing asset " + name, e);
        }
    }
}
