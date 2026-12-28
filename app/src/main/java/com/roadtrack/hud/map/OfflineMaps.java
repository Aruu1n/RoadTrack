package com.roadtrack.hud.map;

import android.content.Context;

import org.maplibre.android.geometry.LatLng;
import org.maplibre.android.geometry.LatLngBounds;
import org.maplibre.android.offline.OfflineManager;
import org.maplibre.android.offline.OfflineRegion;
import org.maplibre.android.offline.OfflineRegionError;
import org.maplibre.android.offline.OfflineRegionStatus;
import org.maplibre.android.offline.OfflineTilePyramidRegionDefinition;

import java.io.File;
import java.nio.charset.StandardCharsets;

/**
 * Saves the map of an area on the phone so it still shows with no signal: the area around the
 * route, or around the car. Uses MapLibre's offline store. The download goes through OpenFreeMap's
 * own hosted style (MapLibre can only download from the web, not from a style inside the app);
 * it uses the same tiles as the HUD style, so the HUD map finds them in the store. Only one saved area is kept (a new download
 * replaces it). Routing and search still need the internet.
 */
public final class OfflineMaps {

    public interface Listener {
        /** 0..100 while downloading. */
        void progress(int percent);

        void done(boolean ok, String message);
    }

    private static final double MIN_ZOOM = 10, MAX_ZOOM = 14; // 14 is the most detail OpenFreeMap has
    private static final String STYLE = "https://tiles.openfreemap.org/styles/dark"; // one font, same tiles
    private final Context ctx;
    private OfflineRegion current;

    public OfflineMaps(Context ctx) {
        this.ctx = ctx.getApplicationContext();
    }

    /** Area around a point (km each way). */
    public static LatLngBounds around(double lat, double lon, double km) {
        double dLat = km / 111.0, dLon = km / (111.0 * Math.max(0.2, Math.cos(Math.toRadians(lat))));
        return new LatLngBounds.Builder()
                .include(new LatLng(lat - dLat, lon - dLon))
                .include(new LatLng(lat + dLat, lon + dLon))
                .build();
    }

    /** Downloads {@code area}, replacing the area saved before. */
    public void download(LatLngBounds area, Listener l) {
        //noinspection ResultOfMethodCallIgnored
        new File(ctx.getFilesDir(), "offline_style.json").delete(); // from an earlier test build
        float density = ctx.getResources().getDisplayMetrics().density;
        // No Chinese/Japanese/Korean glyphs: the HUD shows no labels, so keep the download small.
        OfflineTilePyramidRegionDefinition def = new OfflineTilePyramidRegionDefinition(STYLE, area, MIN_ZOOM, MAX_ZOOM, density, false);
        OfflineManager om = OfflineManager.getInstance(ctx);
        // Remove the old area first, so only one is kept.
        om.listOfflineRegions(new OfflineManager.ListOfflineRegionsCallback() {
            @Override
            public void onList(OfflineRegion[] regions) {
                if (regions != null) {
                    for (OfflineRegion r : regions) r.delete(new OfflineRegion.OfflineRegionDeleteCallback() {
                        @Override public void onDelete() { }
                        @Override public void onError(String error) { }
                    });
                }
                create(om, def, l);
            }

            @Override
            public void onError(String error) {
                create(om, def, l);
            }
        });
    }

    private void create(OfflineManager om, OfflineTilePyramidRegionDefinition def, Listener l) {
        om.createOfflineRegion(def, "roadtrack".getBytes(StandardCharsets.UTF_8), new OfflineManager.CreateOfflineRegionCallback() {
            @Override
            public void onCreate(OfflineRegion region) {
                current = region;
                region.setObserver(new OfflineRegion.OfflineRegionObserver() {
                    private int last = -1;

                    @Override
                    public void onStatusChanged(OfflineRegionStatus s) {
                        long req = Math.max(1, s.getRequiredResourceCount());
                        int pct = (int) Math.min(100, s.getCompletedResourceCount() * 100 / req);
                        if (pct != last) {
                            last = pct;
                            l.progress(pct);
                        }
                        if (s.isComplete()) {
                            region.setDownloadState(OfflineRegion.STATE_INACTIVE);
                            current = null;
                            l.done(true, String.format(java.util.Locale.US, "%.0f MB \u00B7 shows with no signal",
                                    s.getCompletedResourceSize() / 1e6));
                        }
                    }

                    @Override
                    public void onError(OfflineRegionError error) {
                        // Single tiles can fail and are retried; only give up on a real error.
                        if (!"Connection".equals(error.getReason())) {
                            region.setDownloadState(OfflineRegion.STATE_INACTIVE);
                            current = null;
                            l.done(false, "Download failed: " + error.getMessage());
                        }
                    }

                    @Override
                    public void mapboxTileCountLimitExceeded(long limit) {
                        region.setDownloadState(OfflineRegion.STATE_INACTIVE);
                        current = null;
                        l.done(false, "Area too big to save");
                    }
                });
                region.setDownloadState(OfflineRegion.STATE_ACTIVE);
            }

            @Override
            public void onError(String error) {
                l.done(false, "Download failed: " + error);
            }
        });
    }

    public boolean downloading() {
        return current != null;
    }

    public void cancel() {
        if (current != null) current.setDownloadState(OfflineRegion.STATE_INACTIVE);
        current = null;
    }
}
