package dev.tellus.lod.source;

import dev.tellus.engine.EngineSettings;
import dev.tellus.engine.TerrainEngine;
import dev.tellus.engine.tools.MapColors;
import dev.tellus.lod.core.TerrainSource;
import dev.tellus.world.TellusChunkGenerator;
import net.minecraft.server.level.ServerLevel;

/**
 * Reads the Tellus Orogeny terrain engine. The only class that names classes of the main mod, so that without it
 * nothing of it is loaded.
 */
public final class TellusSource implements TerrainSource {
    /** Up to this spacing with rivers and the wear of mountains. */
    static final int FULL_CELL = 8;
    /** Up to this spacing with rivers; beyond it the land alone, or a square takes many seconds. */
    static final int RIVER_CELL = 32;

    private final TerrainEngine engine;

    public TellusSource(TerrainEngine engine) {
        this.engine = engine;
    }

    /** The source for a world, or null when another generator makes it. */
    public static TerrainSource of(ServerLevel level) {
        if (!(level.getChunkSource().getGenerator() instanceof TellusChunkGenerator generator)) return null;
        return new TellusSource(generator.engine(level.getChunkSource().randomState()));
    }

    @Override
    public Reader reader() {
        TerrainEngine.Column c = new TerrainEngine.Column();
        return (x, z, cell, out) -> {
            if (cell <= FULL_CELL) engine.sample(x, z, c);
            else if (cell <= RIVER_CELL) engine.sampleFar(x, z, c);
            else engine.sampleMap(x, z, c);
            int ground = (int) Math.floor(c.height);
            if (c.waterTop > ground) {
                out.y = c.waterTop + 1;
                // Deeper water is darker.
                double deep = Math.min(1, (c.waterTop - ground) / 60.0);
                out.rgb = mix(0x3F76C4, 0x1C3C78, deep);
            } else {
                out.y = ground + 1;
                int biome = engine.biome(x, z, c);
                out.rgb = ground < EngineSettings.SEA_LEVEL - 1 ? 0x8E8E8A : MapColors.biome(biome);
            }
        };
    }

    private static int mix(int a, int b, double t) {
        int r = (int) ((a >> 16 & 255) * (1 - t) + (b >> 16 & 255) * t);
        int g = (int) ((a >> 8 & 255) * (1 - t) + (b >> 8 & 255) * t);
        int bl = (int) ((a & 255) * (1 - t) + (b & 255) * t);
        return r << 16 | g << 8 | bl;
    }
}
