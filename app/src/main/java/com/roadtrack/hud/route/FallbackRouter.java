package com.roadtrack.hud.route;

import java.io.IOException;

/** Tries the primary engine; if it is unreachable or finds nothing, asks the backup. */
public final class FallbackRouter implements Router {

    private final Router primary;
    private final Router backup;

    public FallbackRouter(Router primary, Router backup) {
        this.primary = primary;
        this.backup = backup;
    }

    @Override
    public Route route(double fromLat, double fromLon, double toLat, double toLon, double headingDeg) throws IOException {
        try {
            return primary.route(fromLat, fromLon, toLat, toLon, headingDeg);
        } catch (IOException primaryFailed) {
            try {
                return backup.route(fromLat, fromLon, toLat, toLon, headingDeg);
            } catch (IOException backupFailed) {
                primaryFailed.addSuppressed(backupFailed);
                throw primaryFailed;
            }
        }
    }
}
