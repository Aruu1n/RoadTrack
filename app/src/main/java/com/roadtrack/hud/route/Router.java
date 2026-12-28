package com.roadtrack.hud.route;

import java.io.IOException;

/**
 * Routing engine abstraction. Today: OSRM over the network. Step 6 (offline)
 * can add an on-device engine (e.g. GraphHopper) without touching the UI.
 */
public interface Router {

    /**
     * Blocking; call from a background thread.
     *
     * @param headingDeg current direction of travel, or NaN; lets the engine
     *                   avoid routes that start with a U-turn
     */
    Route route(double fromLat, double fromLon, double toLat, double toLon, double headingDeg) throws IOException;
}
