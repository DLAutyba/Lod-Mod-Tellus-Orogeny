package dev.tellus.lod.source;

import dev.tellus.engine.Biomes;
import dev.tellus.engine.EngineSettings;
import dev.tellus.engine.Surface;
import dev.tellus.engine.TerrainEngine;
import dev.tellus.engine.tools.MapColors;
import dev.tellus.lod.TellusLod;
import dev.tellus.lod.core.Materials;
import dev.tellus.lod.core.TileGrid;
import dev.tellus.lod.core.TileKey;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.biome.Biome;
import dev.tellus.lod.core.TerrainSource;
import dev.tellus.world.EngineSeed;
import dev.tellus.world.TellusChunkGenerator;
import net.minecraft.server.level.ServerLevel;

import java.util.function.Supplier;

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
    /** The same for a draft: there the biomes would take most of its time. */
    static final int DRAFT_BIOME_CELL = 32;
    /** How much of a far point is its own speck of wood or ground, and not the colour of the whole biome. */
    private static final double SPECKLE = 0.65;
    private static final int SAND = 0xD6CB98;
    /** Up to this spacing single crowns are shown. */
    static final int CROWN_CELL = 8;

    /**
     * From this spacing on each thread asks an engine of its own: on the shared one they stand in line for each
     * other where every point is in a new country.
     */
    static final int OWN_CELL = 2048;

    /** The colours of grass, leaves and water of a biome at a place. */
    public interface Tints {
        int[] at(int biome, int x, int z);
    }

    private static final int[] PLAIN_TINTS = {0x91BD59, 0x77AB2F, 0x3F76E4};
    private Tints tints = (biome, x, z) -> PLAIN_TINTS;
    /** False once the engine turned out to choose blocks another way than the one this was built for. */
    private volatile boolean blocks = true;

    private final TerrainEngine engine;
    /** Makes an engine of the same world; null when there is only the shared one. */
    private final Supplier<TerrainEngine> another;

    public TellusSource(TerrainEngine engine) {
        this(engine, null);
    }

    public TellusSource(TerrainEngine engine, Supplier<TerrainEngine> another) {
        this.engine = engine;
        this.another = another;
    }

    /** The source for a world, or null when another generator makes it. */
    public static TerrainSource of(ServerLevel level) {
        if (!(level.getChunkSource().getGenerator() instanceof TellusChunkGenerator generator)) return null;
        TerrainEngine shared = generator.engine(level.getChunkSource().randomState());
        long seed = EngineSeed.of(level.getSeed());
        // Only if it really is the same world: the seed is worked out here a second time.
        boolean same = same(shared, new TerrainEngine(seed, generator.settings()));
        TellusLod.LOGGER.info("Far threads have engines of their own: {}", same);
        TellusSource source = new TellusSource(shared, same ? () -> new TerrainEngine(seed, generator.settings()) : null);
        var biomes = level.registryAccess().registryOrThrow(Registries.BIOME);
        Biome[] of = new Biome[Biomes.count()];
        for (int b = 0; b < of.length; b++) of[b] = biomes.get(ResourceLocation.parse(Biomes.name(b)));
        source.tints = (b, x, z) -> {
            Biome biome = of[b];
            return biome == null ? PLAIN_TINTS
                    : new int[] {biome.getGrassColor(x, z) & 0xFFFFFF, biome.getFoliageColor() & 0xFFFFFF, biome.getWaterColor() & 0xFFFFFF};
        };
        return source;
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
        // (The last part is changed when this mod reads the land differently, so that what is kept is made anew.)
        return level.getSeed() + "|" + generator.settings() + "|" + algorithm + "|5";
    }

    private static boolean same(TerrainEngine a, TerrainEngine b) {
        TerrainEngine.Column c = new TerrainEngine.Column(), d = new TerrainEngine.Column();
        for (int x = -90_000; x <= 90_000; x += 60_000) {
            a.sampleMap(x, x / 3, c);
            b.sampleMap(x, x / 3, d);
            if (c.height != d.height) return false;
        }
        return true;
    }

    @Override
    public Reader reader() {
        return new Reader() {
            private final TerrainEngine.Column c = new TerrainEngine.Column();
            private final TerrainEngine.Column farColumn = new TerrainEngine.Column();
            private TerrainEngine own;
            private boolean used;
            private boolean draft;
            /** What {@link Surface} wants to know of the points of a grid close by, in the order they were read. */
            private Raw raw;

            @Override
            public void draft(boolean draft) {
                this.draft = draft;
            }

            @Override
            public void read(int x, int z, int cell, Point out) {
                if (cell >= OWN_CELL && another != null) {
                    if (own == null) own = another.get();
                    used = true;
                    TellusSource.this.read(own, farColumn, x, z, cell, draft, out);
                } else {
                    TellusSource.this.read(engine, c, x, z, cell, draft, out);
                    if (!draft && cell <= TerrainSource.BLOCK_CELL && blocks) {
                        if (raw == null) raw = new Raw();
                        raw.add(c, engine.biome(x, z, c)); // (also sets the country the block is chosen by)
                    }
                }
            }

            @Override
            public void blocks(TileKey key, TileGrid grid) {
                if (raw == null || raw.size != grid.y().length) return;
                try {
                    TellusSource.this.blocks(raw, key, grid);
                } catch (LinkageError e) {
                    blocks = false;
                    TellusLod.LOGGER.warn("This version of Tellus Orogeny chooses blocks in another way; no textures", e);
                }
            }

            @Override
            public void done() {
                if (used) own.release();
                if (raw != null) raw.size = 0;
                used = false;
            }
        };
    }

    private static final int NO_WATER = -100_000;

    private static final class Raw {
        static final int N = TileGrid.WIDTH * TileGrid.WIDTH;
        final double[] h = new double[N];
        final int[] water = new int[N];
        final short[] slide = new short[N];
        final byte[] kind = new byte[N], country = new byte[N], biome = new byte[N];
        final boolean[] beach = new boolean[N];
        final float[] green = new float[N];
        int size;

        void add(TerrainEngine.Column c, int here) {
            if (size == N) return;
            h[size] = c.height;
            water[size] = c.waterTop;
            slide[size] = Surface.running(c);
            kind[size] = Surface.kind(c);
            beach[size] = Surface.isBeach(c);
            country[size] = (byte) c.country;
            green[size] = (float) c.green;
            biome[size] = (byte) here;
            size++;
        }
    }

    /**
     * The blocks the chunk generator would put at the points of a grid. Each is decided on a small field of its own
     * around it: points farther apart than a block have their differences taken down to one block's, or every slope
     * would come out as a cliff.
     */
    private void blocks(Raw raw, TileKey key, TileGrid grid) {
        int w = TileGrid.WIDTH, cell = key.cell(), r = 2, s = 2 * r + 1;
        double[] h = new double[s * s];
        int[] water = new int[s * s];
        short[] slide = new short[s * s];
        byte[] kind = new byte[s * s], country = new byte[s * s];
        boolean[] beach = new boolean[s * s];
        Surface.Result res = new Surface.Result();
        float[] y = grid.y();
        int[] rgb = grid.rgb(), mat = grid.mat();
        for (int j = 0; j < w; j++) {
            for (int i = 0; i < w; i++) {
                int at = j * w + i, x = key.minX() + (i - 1) * cell, z = key.minZ() + (j - 1) * cell;
                double here = raw.h[at];
                for (int b = -r; b <= r; b++) {
                    for (int a = -r; a <= r; a++) {
                        int from = Math.clamp(j + b, 0, w - 1) * w + Math.clamp(i + a, 0, w - 1), to = (b + r) * s + a + r;
                        h[to] = here + (raw.h[from] - here) / cell;
                        // (Where there is no water at all it is told by a number far below, which stays as it is.)
                        water[to] = raw.water[from] < NO_WATER ? raw.water[from] : raw.water[from] - (int) Math.round(raw.h[from] - h[to]);
                        slide[to] = raw.slide[from];
                        kind[to] = raw.kind[from];
                        country[to] = raw.country[from];
                        beach[to] = raw.beach[from];
                    }
                }
                res.green = raw.green[at];
                Surface.decide(h, water, slide, kind, beach, country, r * s + r, s, x, z, res);
                block(res, raw.biome[at] & 255, x, z, cell, at, y, rgb, mat);
            }
        }
    }

    private void block(Surface.Result res, int biome, int x, int z, int cell, int at, float[] y, int[] rgb, int[] mat) {
        int[] tint = tints.at(biome, x, z);
        if (res.waterTop > res.top) {
            double deep = Math.min(1, (res.waterTop - res.top) / 60.0);
            y[at] = res.waterTop + 1;
            rgb[at] = TerrainSource.WATER | mix(tint[2], 0x10204A, Math.rint(deep * 12) / 16);
            mat[at] = Materials.cell(Materials.WATER, Materials.WATER);
            return;
        }
        y[at] = res.top + 1;
        // (A crown, as in the flat colours: see land().)
        int trees = Biomes.isRiver(biome) ? 0 : MapColors.trees(biome);
        int h = scatter(x & ~3, z & ~3), inX = x & 3, inZ = z & 3;
        boolean corner = cell < 4 && (inX == 0 || inX + cell >= 4) && (inZ == 0 || inZ + cell >= 4);
        if (!corner && trees > 0 && (h & 127) < trees * 127 / 100) {
            String name = Biomes.name(biome);
            int leaves = name.contains("taiga") || name.contains("grove") ? Materials.SPRUCE_LEAVES
                    : name.contains("birch") ? Materials.BIRCH_LEAVES : Materials.OAK_LEAVES;
            y[at] += 4 + (h >>> 8 & 3);
            rgb[at] = leaves == Materials.SPRUCE_LEAVES ? 0x619961 : leaves == Materials.BIRCH_LEAVES ? 0x80A755 : tint[1];
            mat[at] = Materials.cell(leaves, leaves);
            return;
        }
        int top = res.topBlock, under = Surface.below(res, x, z, res.top - 1);
        boolean grass = top == Surface.GRASS;
        if (grass && Biomes.snowy(biome)) {
            top = Surface.SNOW;
            grass = false;
        }
        rgb[at] = grass ? tint[0] : 0xFFFFFF;
        mat[at] = Materials.cell(top + 1, under + 1);
    }

    private void read(TerrainEngine engine, TerrainEngine.Column c, int x, int z, int cell, boolean draft, Point out) {
        if (draft) engine.sampleMap(x, z, c);
        else if (cell <= FULL_CELL) engine.sample(x, z, c);
        else if (cell <= RIVER_CELL) engine.sampleFar(x, z, c);
        else engine.sampleMap(x, z, c);
        int ground = (int) Math.floor(c.height);
        if (c.waterTop > ground) {
            out.y = c.waterTop + 1;
            // Deeper water is darker.
            double deep = Math.min(1, (c.waterTop - ground) / 60.0);
            // (In steps, so that open water is even over wide stretches and takes little of the video card.)
            out.rgb = WATER | mix(0x3F76C4, 0x1C3C78, Math.rint(deep * 12) / 12);
        } else {
            out.y = ground + 1;
            if (cell > (draft ? DRAFT_BIOME_CELL : BIOME_CELL)) {
                // Over kilometres between points the biomes cannot be told apart, and they cost most of the time.
                out.rgb = MapColors.height(ground);
                return;
            }
            int biome = engine.biome(x, z, c);
            if (ground < EngineSettings.SEA_LEVEL - 1) out.rgb = 0x8E8E8A;
            else land(x, z, cell, biome, ground, out);
        }
    }

    /**
     * Ground with its woods. Where points are close, single crowns stand up (not where the game will grow its trees,
     * but as many of them); farther off the whole wood lifts the ground a little and colours it.
     */
    private static void land(int x, int z, int cell, int biome, int ground, Point out) {
        int trees = Biomes.isRiver(biome) ? 0 : MapColors.trees(biome);
        if (cell <= CROWN_CELL && trees > 0) {
            // One crown to four by four blocks, at the same places at every spacing; finer points also round it off.
            int h = scatter(x & ~3, z & ~3), inX = x & 3, inZ = z & 3;
            boolean corner = cell < 4 && (inX == 0 || inX + cell >= 4) && (inZ == 0 || inZ + cell >= 4);
            if (!corner && (h & 127) < trees * 127 / 100) {
                out.y += 4 + (h >>> 8 & 3);
                out.rgb = mix(MapColors.leaves(biome), 0x000000, 0.2 + (h >>> 12 & 7) / 40.0);
            } else {
                out.rgb = MapColors.ground(biome);
            }
        } else {
            out.y += 5 * trees / 100f;
            // Not one flat colour for a whole wood: here more of the crowns shows, there more of the ground.
            int average = MapColors.biome(biome);
            if (trees > 0) {
                boolean wood = (scatter(x, z) & 127) < trees * 127 / 100;
                int speck = wood ? mix(MapColors.leaves(biome), 0x000000, 0.2) : MapColors.ground(biome);
                out.rgb = mix(average, speck, SPECKLE);
            } else {
                out.rgb = mix(average, (scatter(x, z) & 1) == 0 ? 0x000000 : 0xFFFFFF, 0.04);
            }
        }
        // Low shores are sandy, so that a coast has its edge; high land is a little lighter than low.
        int above = ground - EngineSettings.SEA_LEVEL;
        if (above <= 0 && !Biomes.isRiver(biome)) out.rgb = mix(out.rgb, SAND, 0.6);
        else out.rgb = mix(out.rgb, 0xFFFFFF, Math.min(0.18, Math.max(0, above - 40) / 1200.0));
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
