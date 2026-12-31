package dev.tellus.lod.source;

import dev.tellus.engine.Biomes;
import dev.tellus.engine.EngineSettings;
import dev.tellus.engine.Surface;
import dev.tellus.engine.TerrainEngine;
import dev.tellus.engine.TreeShapes;
import dev.tellus.engine.tools.MapColors;
import dev.tellus.lod.TellusLod;
import dev.tellus.lod.core.Materials;
import dev.tellus.lod.core.TileGrid;
import dev.tellus.lod.core.TileKey;
import dev.tellus.lod.core.TreeFaces;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.biome.Biome;
import dev.tellus.lod.core.TerrainSource;
import dev.tellus.world.EngineSeed;
import dev.tellus.world.TellusChunkGenerator;
import net.minecraft.server.level.ServerLevel;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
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
    private static final Map<Integer, int[]> TREE_FACES = new ConcurrentHashMap<>();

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
        return level.getSeed() + "|" + generator.settings() + "|" + algorithm + "|14";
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
            /** The biomes of the points just read, in their order: one for one with the grid where trees stand. */
            private final byte[] biomes = new byte[TileGrid.WIDTH * TileGrid.WIDTH];
            private int read;
            /** What {@link Surface} wants to know of the points of a grid close by, in the order they were read. */
            private Raw raw;

            @Override
            public void draft(boolean draft) {
                this.draft = draft;
                // (The start of a square: nothing is left of one that failed half way.)
                if (raw != null) raw.size = 0;
                read = 0;
            }

            @Override
            public void read(int x, int z, int cell, Point out) {
                out.biome = -1;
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
                if (!draft && cell <= TerrainSource.TREE_CELL && read < biomes.length) biomes[read++] = (byte) Math.max(0, out.biome);
            }

            @Override
            public float[] crown(int tree) {
                return crownOf(tree);
            }

            @Override
            public void trees(TileKey key, TileGrid grid) {
                if (read != grid.y().length) return;
                try {
                    TellusSource.this.trees(biomes, key, grid);
                } catch (LinkageError e) {
                    TellusLod.LOGGER.warn("The trees of this version of Tellus Orogeny are of another kind; none are drawn", e);
                }
            }

            @Override
            public int[] tree(int tree) {
                return blocksOf(tree);
            }

            @Override
            public int[] treeFaces(int tree, boolean coarse) {
                // (A few thousand shapes at most, each worked out once.)
                return TREE_FACES.computeIfAbsent(coarse ? ~tree : tree, t -> coarse ? TreeFaces.coarse(blocksOf(tree)) : TreeFaces.of(blocksOf(tree)));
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
                read = 0;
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

    /** One tree at most to a square of this many blocks. */
    private static final int TREE_ROOM = 5;

    /**
     * Trees of the shapes of Tellus, as many as the biome has of them. Where exactly the game grows its own is not known
     * before the chunk is made, so they stand at places of their own.
     */
    private void trees(byte[] biomes, TileKey key, TileGrid grid) {
        int size = key.size(), cell = key.cell(), w = TileGrid.WIDTH, room = Math.max(TREE_ROOM, cell);
        // (A foot is moved back onto the grid: from the room past the edge it may come onto this square.)
        for (int gz = Math.floorDiv(key.minZ(), room); gz * room < key.minZ() + size + cell; gz++) {
            for (int gx = Math.floorDiv(key.minX(), room); gx * room < key.minX() + size + cell; gx++) {
                int roll = scatter(gx * 31 + 11, gz * 17 + 7);
                // (Snapped to a point of the grid, so that the foot stands on the ground drawn there.)
                int x = Math.floorDiv(gx * room + (roll >>> 3 & 3), cell) * cell, z = Math.floorDiv(gz * room + (roll >>> 5 & 3), cell) * cell;
                if (x < key.minX() || z < key.minZ() || x >= key.minX() + size || z >= key.minZ() + size) continue;
                int at = ((z - key.minZ()) / cell + 1) * w + (x - key.minX()) / cell + 1;
                if (grid.mat()[at] != 0) {
                    int ground = Materials.top(grid.mat()[at]) - 1;
                    if (ground != Surface.GRASS && ground != Surface.PODZOL && ground != Surface.COARSE && ground != Surface.SNOW
                            && ground != Surface.DIRT && ground != Surface.MOSS && ground != Surface.MUD) continue;
                } else if ((grid.rgb()[at] & TerrainSource.WATER) != 0
                        || Math.max(Math.abs(grid.y()[at + 1] - grid.y()[at - 1]), Math.abs(grid.y()[at + w] - grid.y()[at - w])) > 2.5f * cell) {
                    continue; // (not on water nor on a cliff, told by the steepness: the blocks are not known this far)
                }
                int biome = biomes[at] & 255;
                if (Biomes.isRiver(biome) || (roll >>> 8 & 127) >= MapColors.trees(biome) * 127 / 100) continue;
                TreeShapes.Kind kind = kind(Biomes.name(biome), roll >>> 16 & 15);
                int age = new int[] {0, 1, 1, 2, 2, 2, 2, 3}[roll >>> 20 & 7];
                int tree = (kind.ordinal() * TreeShapes.AGES + age) * TreeShapes.SHAPES * 4 + (roll >>> 23 & 63);
                int colour = switch (kind) {
                    case SPRUCE, PINE, CROOKED_PINE -> 0x619961;
                    case BIRCH -> 0x80A755;
                    default -> tints.at(biome, x, z)[1];
                };
                grid.trees().add(x - key.minX(), z - key.minZ(), (int) Math.floor(grid.y()[at]), tree, colour);
                // (No tuft of grass inside the trunk.)
                grid.mat()[at] &= 0xFFFF;
            }
        }
    }

    private static TreeShapes.Kind kind(String biome, int roll) {
        if (biome.contains("taiga") || biome.contains("montane") || biome.contains("grove") || biome.contains("snowy")) {
            return roll < 4 ? TreeShapes.Kind.PINE : TreeShapes.Kind.SPRUCE;
        }
        if (biome.contains("birch")) return TreeShapes.Kind.BIRCH;
        if (biome.contains("dark_forest")) return TreeShapes.Kind.DARK_OAK;
        if (biome.contains("savanna") || biome.contains("desert")) return TreeShapes.Kind.ACACIA;
        if (biome.contains("jungle")) return TreeShapes.Kind.JUNGLE;
        if (biome.contains("cherry")) return TreeShapes.Kind.CHERRY;
        if (biome.contains("swamp") || biome.contains("wet")) return roll < 8 ? TreeShapes.Kind.WILLOW : TreeShapes.Kind.OAK;
        if (biome.contains("plains") || biome.contains("meadow") || biome.contains("steppe")) return TreeShapes.Kind.OLD_OAK;
        return roll < 4 ? TreeShapes.Kind.BIRCH : TreeShapes.Kind.OAK;
    }

    /** The outline of one of the trees of {@link #trees}, from the leaves of its shape; null without leaves. */
    static float[] crownOf(int tree) {
        TreeShapes.Kind kind = TreeShapes.Kind.values()[tree / 4 / TreeShapes.SHAPES / TreeShapes.AGES];
        byte[] leaves = TreeShapes.get(kind, tree / 4 / TreeShapes.SHAPES % TreeShapes.AGES, tree / 4 % TreeShapes.SHAPES).leaves();
        if (leaves.length == 0) return null;
        int low = 127, high = 0;
        double reach = 0;
        for (int k = 0; k < leaves.length; k += 4) {
            low = Math.min(low, leaves[k + 1]);
            high = Math.max(high, leaves[k + 1] + 1);
            reach += Math.max(Math.abs(leaves[k]), Math.abs(leaves[k + 2]));
        }
        // (By the mean distance of the leaves, not the farthest: one long bough does not make the whole crown wide.)
        float r = (float) Math.max(1.2, reach / (leaves.length / 4) * 1.5 + 0.5);
        boolean pointed = kind == TreeShapes.Kind.SPRUCE || kind == TreeShapes.Kind.PINE || kind == TreeShapes.Kind.CROOKED_PINE;
        return new float[] {low, high, r, pointed ? 1 : 0};
    }

    /** The blocks of one of the trees of {@link #trees}; its shape and which way it is turned are in the number. */
    static int[] blocksOf(int tree) {
        TreeShapes.Kind[] kinds = TreeShapes.Kind.values();
        int turn = tree & 3, shape = tree / 4 % TreeShapes.SHAPES, age = tree / 4 / TreeShapes.SHAPES % TreeShapes.AGES;
        TreeShapes.Kind kind = kinds[tree / 4 / TreeShapes.SHAPES / TreeShapes.AGES];
        TreeShapes.Shape s = TreeShapes.get(kind, age, shape);
        byte[] logs = s.logs(), leaves = s.leaves();
        int[] out = new int[(logs.length + leaves.length) / 4 * TerrainSource.TREE_BLOCK];
        int n = 0;
        int log = switch (kind) {
            case SPRUCE, PINE, CROOKED_PINE -> Materials.SPRUCE_LOG;
            case BIRCH -> Materials.BIRCH_LOG;
            case ACACIA, DEAD -> Materials.ACACIA_LOG;
            case DARK_OAK -> Materials.DARK_OAK_LOG;
            case JUNGLE -> Materials.JUNGLE_LOG;
            case CHERRY -> Materials.CHERRY_LOG;
            default -> Materials.OAK_LOG;
        };
        int leaf = switch (kind) {
            case SPRUCE, PINE, CROOKED_PINE -> Materials.SPRUCE_LEAVES;
            case BIRCH -> Materials.BIRCH_LEAVES;
            case ACACIA -> Materials.ACACIA_LEAVES;
            case DARK_OAK -> Materials.DARK_OAK_LEAVES;
            case JUNGLE -> Materials.JUNGLE_LEAVES;
            case CHERRY -> Materials.CHERRY_LEAVES;
            default -> Materials.OAK_LEAVES;
        };
        for (int part = 0; part < 2; part++) {
            byte[] from = part == 0 ? logs : leaves;
            for (int k = 0; k < from.length; k += 4) {
                // (Roots under the ground are never seen.)
                if (from[k + 1] < 0) continue;
                int x = from[k], z = from[k + 2];
                out[n++] = turn == 0 ? x : turn == 1 ? -z : turn == 2 ? -x : z;
                out[n++] = from[k + 1];
                out[n++] = turn == 0 ? z : turn == 1 ? x : turn == 2 ? -z : -x;
                out[n++] = part == 0 ? log : leaf;
                out[n++] = part == 0 ? from[k + 3] >> 2 : 0;
            }
        }
        return java.util.Arrays.copyOf(out, n);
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
        if (cell > TerrainSource.TREE_CELL && !corner && trees > 0 && (h & 127) < trees * 127 / 100) {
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
        int plant = cell <= 2 ? plant(Biomes.name(biome), top, x, z) : Materials.NONE;
        // (On coarse earth and podzol the cell's colour is white, and their grass is left a shade paler.)
        if (plant != Materials.NONE) mat[at] = Materials.planted(mat[at], plant);
    }

    /**
     * What grows on a block: as often as was counted in worlds the game made, though not at the very same places.
     * Shares are in thousandths.
     */
    private static int plant(String biome, int top, int x, int z) {
        int roll = scatter(x * 7 + 3, z * 13 + 5) >>> 4 & 1023;
        if (top == Surface.SAND || top == Surface.RED_SAND) {
            return biome.contains("desert") && roll < 5 ? Materials.DEAD_BUSH : Materials.NONE;
        }
        if (top != Surface.GRASS && top != Surface.PODZOL && top != Surface.COARSE) return Materials.NONE;
        if (biome.contains("taiga") || biome.contains("montane")) {
            return share(roll, Materials.FERN, 205, Materials.SHORT_GRASS, 70, Materials.LARGE_FERN, 55);
        }
        if (biome.contains("semi_desert")) return share(roll, Materials.SHORT_GRASS, 560, Materials.OXEYE_DAISY, 20, Materials.CORNFLOWER, 17);
        if (biome.contains("meadow")) {
            return share(roll, Materials.SHORT_GRASS, 245, Materials.TALL_GRASS, 135, Materials.POPPY, 20, Materials.CORNFLOWER, 7, Materials.DANDELION, 4);
        }
        if (biome.contains("plains") || biome.contains("steppe") || biome.contains("savanna")) {
            return share(roll, Materials.SHORT_GRASS, 260, Materials.TALL_GRASS, 40, Materials.POPPY, 15, Materials.CORNFLOWER, 8, Materials.OXEYE_DAISY, 5, Materials.DANDELION, 5);
        }
        if (biome.contains("desert") || biome.contains("badlands")) return Materials.NONE;
        return share(roll, Materials.SHORT_GRASS, 90);
    }

    /** One of pairs of a plant and its share of a thousand, by a roll of 0..1023. */
    private static int share(int roll, int... pairs) {
        int upTo = 0;
        for (int i = 0; i < pairs.length; i += 2) {
            upTo += pairs[i + 1] * 1024 / 1000;
            if (roll < upTo) return pairs[i];
        }
        return Materials.NONE;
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
            // (As the blocks of water close by come out: tint, depth, and the grey of the picture.)
            out.rgb = WATER | mix(0x000000, mix(PLAIN_TINTS[2], 0x10204A, Math.rint(deep * 12) / 16), 0.694);
        } else {
            out.y = ground + 1;
            if (cell > (draft ? DRAFT_BIOME_CELL : BIOME_CELL)) {
                // Over kilometres between points the biomes cannot be told apart, and they cost most of the time.
                // (Its greens are those of a map, not of grass as it looks in the game: taken down to that.)
                out.rgb = mix(0x000000, MapColors.height(ground), 0.6 + 0.35 * Math.max(0, Math.min(1, (ground - 120) / 140.0)));
                return;
            }
            int biome = engine.biome(x, z, c);
            out.biome = biome;
            if (ground < EngineSettings.SEA_LEVEL - 1) out.rgb = 0x8E8E8A;
            else land(x, z, cell, biome, ground, !draft && cell <= TerrainSource.TREE_CELL, out);
        }
    }

    /**
     * Ground with its woods. Where points are close, single crowns stand up (not where the game will grow its trees,
     * but as many of them); farther off the whole wood lifts the ground a little and colours it.
     */
    private void land(int x, int z, int cell, int biome, int ground, boolean treesApart, Point out) {
        int trees = Biomes.isRiver(biome) ? 0 : MapColors.trees(biome);
        int[] tint = tints.at(biome, x, z);
        int bare = ground(biome, tint);
        // (Where the trees are put up one by one, the ground under them stays the ground.)
        if (treesApart) out.rgb = bare;
        else if (cell <= CROWN_CELL && trees > 0) {
            // One crown to four by four blocks, at the same places at every spacing; finer points also round it off.
            int h = scatter(x & ~3, z & ~3), inX = x & 3, inZ = z & 3;
            boolean corner = cell < 4 && (inX == 0 || inX + cell >= 4) && (inZ == 0 || inZ + cell >= 4);
            if (!corner && (h & 127) < trees * 127 / 100) {
                out.y += 4 + (h >>> 8 & 3);
                out.rgb = mix(leaves(biome, tint), 0x000000, (h >>> 12 & 7) / 40.0);
            } else {
                out.rgb = bare;
            }
        } else {
            out.y += 5 * trees / 100f;
            // Not one flat colour for a whole wood: here more of the crowns shows, there more of the ground.
            int average = Biomes.isRiver(biome) ? MapColors.biome(biome) : mix(bare, leaves(biome, tint), trees / 100.0);
            if (trees > 0) {
                boolean wood = (scatter(x, z) & 127) < trees * 127 / 100;
                int speck = wood ? leaves(biome, tint) : bare;
                out.rgb = mix(average, speck, SPECKLE);
            } else {
                out.rgb = mix(average, (scatter(x, z) & 1) == 0 ? 0x000000 : 0xFFFFFF, 0.04);
            }
        }
        // Low shores are sandy, so that a coast has its edge; high land is a little lighter than low.
        int above = ground - EngineSettings.SEA_LEVEL;
        if (above <= 0 && !Biomes.isRiver(biome)) out.rgb = mix(out.rgb, SAND, 0.6);
        else out.rgb = mix(out.rgb, 0xFFFFFF, Math.min(0.06, Math.max(0, above - 40) / 3000.0));
    }

    /** The mean brightness of the grey pictures of grass and of leaves (with the shade in their holes and on their sides). */
    private static final double GRASS = 0.577, LEAVES = 0.38;

    /**
     * The ground of a biome as its blocks look from afar: grass is the tint of the biome times the grey of its picture.
     * (The colours of the map are the bare tints, nearly twice as bright.)
     */
    private static int ground(int biome, int[] tint) {
        int c = MapColors.ground(biome), r = c >> 16 & 255, g = c >> 8 & 255, b = c & 255;
        return g > 0.9 * r && b < 0.68 * g ? mix(0x000000, tint[0], GRASS) : c;
    }

    private static int leaves(int biome, int[] tint) {
        String name = Biomes.name(biome);
        if (name.contains("cherry")) return 0xC493A6;
        return mix(0x000000, name.contains("taiga") || name.contains("grove") || name.contains("montane") ? 0x619961
                : name.contains("birch") ? 0x80A755 : tint[1], LEAVES);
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
