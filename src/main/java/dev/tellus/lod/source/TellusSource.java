package dev.tellus.lod.source;

import dev.tellus.engine.Biomes;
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

    /** Beyond this spacing the colour is by height alone. */
    static final int BIOME_CELL = 1024;
    /** Up to this spacing single crowns are shown. */
    static final int CROWN_CELL = 8;

    private final TerrainEngine engine;

    public TellusSource(TerrainEngine engine) {
        this.engine = engine;
    }

    /** The source for a world, or null when another generator makes it. */
    public static TerrainSource of(ServerLevel level) {
        if (!(level.getChunkSource().getGenerator() instanceof TellusChunkGenerator generator)) return null;
        return new TellusSource(generator.engine(level.getChunkSource().randomState()));
    }

    /** Everything about a world of Tellus that decides what its land is. */
    public static String fingerprint(ServerLevel level) {
        TellusChunkGenerator generator = (TellusChunkGenerator) level.getChunkSource().getGenerator();
        int algorithm;
        try {
            // (Read at run time: written as a constant it would be the one this mod was built against.)
            algorithm = TerrainEngine.class.getField("ALGORITHM_VERSION").getInt(null);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
        return level.getSeed() + "|" + generator.settings() + "|" + algorithm;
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
                if (cell > BIOME_CELL) {
                    // Over kilometres between points the biomes cannot be told apart, and they cost most of the time.
                    out.rgb = MapColors.height(ground);
                    return;
                }
                int biome = engine.biome(x, z, c);
                if (ground < EngineSettings.SEA_LEVEL - 1) out.rgb = 0x8E8E8A;
                else land(x, z, cell, biome, out);
            }
        };
    }

    /**
     * Ground with its woods. Where points are close, single crowns stand up (not where the game will grow its trees,
     * but as many of them); farther off the whole wood lifts the ground a little and colours it.
     */
    private static void land(int x, int z, int cell, int biome, Point out) {
        int trees = Biomes.isRiver(biome) ? 0 : MapColors.trees(biome);
        if (cell <= CROWN_CELL && trees > 0) {
            int h = scatter(x, z);
            if ((h & 127) < trees * 127 / 100) {
                out.y += 4 + (h >>> 8 & 3);
                out.rgb = mix(MapColors.leaves(biome), 0x000000, 0.2 + (h >>> 12 & 7) / 40.0);
            } else {
                out.rgb = MapColors.ground(biome);
            }
        } else {
            out.y += 5 * trees / 100f;
            out.rgb = MapColors.biome(biome);
        }
    }

    private static int scatter(int x, int z) {
        int h = x * 0x27D4EB2D ^ z * 0x165667B1;
        h = (h ^ h >>> 15) * 0x2C1B3C6D;
        return h ^ h >>> 16;
    }

    private static int mix(int a, int b, double t) {
        int r = (int) ((a >> 16 & 255) * (1 - t) + (b >> 16 & 255) * t);
        int g = (int) ((a >> 8 & 255) * (1 - t) + (b >> 8 & 255) * t);
        int bl = (int) ((a & 255) * (1 - t) + (b & 255) * t);
        return r << 16 | g << 8 | bl;
    }
}
