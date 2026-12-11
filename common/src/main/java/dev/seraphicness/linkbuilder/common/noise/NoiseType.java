package dev.seraphicness.linkbuilder.common.noise;

import java.util.Locale;

public enum NoiseType {
    SIMPLEX, PERLIN, WHITE, SPLATTER, VORONOI, VORONOI_EDGES, WORLEY, METABALL;

    public static NoiseType byId(String id) {
        return valueOf(id.trim().toUpperCase(Locale.ROOT));
    }
}
