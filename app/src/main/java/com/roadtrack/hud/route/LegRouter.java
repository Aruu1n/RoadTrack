package com.roadtrack.hud.route;

import java.io.IOException;
import java.util.List;

/** Routes through several stops and returns one road shape per leg (stop i to i+1). */
public interface LegRouter {
    List<List<double[]>> legs(List<double[]> stops) throws IOException;
}
