package dev.tellus.lod.client;

import dev.tellus.lod.core.Materials;
import dev.tellus.lod.core.RealChunks;
import dev.tellus.lod.core.TerrainSource;
import net.minecraft.client.renderer.BiomeColors;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.tags.FluidTags;

import java.util.IdentityHashMap;
import java.util.Map;

/** Looks at a chunk of the game from above, for {@link RealChunks}. On the client's own thread. */
final class ChunkReader {
    /** No crown or trunk is followed down farther than this. */
    private static final int DEEPEST = 96;
    private static final Map<Block, Integer> MATERIALS = new IdentityHashMap<>();

    private ChunkReader() {}

    /** The material whose picture is the block's, or {@link Materials#NONE}: then its colour on maps stands for it. */
    private static int material(Block block) {
        return MATERIALS.computeIfAbsent(block, b -> {
            String name = BuiltInRegistries.BLOCK.getKey(b).getPath();
            if (b == Blocks.GRASS_BLOCK) return 1;
            if (b == Blocks.SNOW || b == Blocks.SNOW_BLOCK || b == Blocks.POWDER_SNOW) return 6;
            if (b == Blocks.SANDSTONE) return 12;
            if (b == Blocks.PODZOL) return 14;
            String[] rest = {"dirt", "sand", "gravel", "stone", null, "clay", "mud", "mossy_cobblestone", "coarse_dirt",
                    "cobblestone", null, "red_sand", null, "packed_ice", "andesite", "granite", "diorite", "calcite", "tuff",
                    "terracotta", "orange_terracotta", "yellow_terracotta", "white_terracotta", "light_gray_terracotta",
                    "red_terracotta", "brown_terracotta", "moss_block", "rooted_dirt", "packed_mud", "basalt",
                    "smooth_basalt", "magma_block", "lava", "deepslate"};
            for (int i = 0; i < rest.length; i++) if (name.equals(rest[i])) return i + 2;
            return switch (name) {
                case "ice", "blue_ice" -> 15;
                case "oak_leaves" -> Materials.OAK_LEAVES;
                case "spruce_leaves" -> Materials.SPRUCE_LEAVES;
                case "birch_leaves" -> Materials.BIRCH_LEAVES;
                case "acacia_leaves" -> Materials.ACACIA_LEAVES;
                case "dark_oak_leaves" -> Materials.DARK_OAK_LEAVES;
                case "jungle_leaves", "mangrove_leaves" -> Materials.JUNGLE_LEAVES;
                case "cherry_leaves" -> Materials.CHERRY_LEAVES;
                case "oak_log" -> Materials.OAK_LOG;
                case "spruce_log" -> Materials.SPRUCE_LOG;
                case "birch_log" -> Materials.BIRCH_LOG;
                case "acacia_log" -> Materials.ACACIA_LOG;
                case "dark_oak_log" -> Materials.DARK_OAK_LOG;
                case "jungle_log", "mangrove_log" -> Materials.JUNGLE_LOG;
                case "cherry_log" -> Materials.CHERRY_LOG;
                case "short_grass" -> Materials.SHORT_GRASS;
                case "fern" -> Materials.FERN;
                case "tall_grass" -> Materials.TALL_GRASS;
                case "large_fern" -> Materials.LARGE_FERN;
                case "dead_bush" -> Materials.DEAD_BUSH;
                case "poppy", "red_tulip", "rose_bush" -> Materials.POPPY;
                case "cornflower", "blue_orchid", "allium", "lilac" -> Materials.CORNFLOWER;
                case "oxeye_daisy", "azure_bluet", "white_tulip", "lily_of_the_valley" -> Materials.OXEYE_DAISY;
                case "dandelion", "orange_tulip", "sunflower" -> Materials.DANDELION;
                default -> Materials.NONE;
            };
        });
    }

    static RealChunks.Chunk read(Level level, LevelChunk chunk) {
        RealChunks.Chunk out = RealChunks.Chunk.empty();
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        int bottom = level.getMinBuildHeight();
        for (int z = 0; z < 16; z++) {
            for (int x = 0; x < 16; x++) {
                column(level, chunk, pos, chunk.getPos().getMinBlockX() + x, chunk.getPos().getMinBlockZ() + z, bottom, out, z * 16 + x);
            }
        }
        return out;
    }

    private static void column(Level level, LevelChunk chunk, BlockPos.MutableBlockPos pos, int x, int z, int bottom,
                               RealChunks.Chunk out, int at) {
        int y = chunk.getHeight(Heightmap.Types.WORLD_SURFACE, x & 15, z & 15);
        int crownTop = 0, crownFrom = 0, leaf = 0, stem = 0, snow = 0, deep = 0, plant = 0, plantY = 0;
        BlockState state = Blocks.AIR.defaultBlockState();
        for (; y >= bottom; y--) {
            state = chunk.getBlockState(pos.set(x, y, z));
            boolean leaves = state.is(BlockTags.LEAVES), log = state.is(BlockTags.LOGS);
            if ((leaves || log && crownTop != 0) && (crownTop == 0 || crownTop - y < DEEPEST)) {
                if (crownTop == 0) {
                    crownTop = y + 1;
                    leaf = material(state.getBlock());
                    pos.set(x, y, z);
                }
                if (leaves) crownFrom = y;
                else stem = material(state.getBlock());
                continue;
            }
            if (state.is(Blocks.SNOW) && state.getFluidState().isEmpty()) {
                snow = 6;
                continue;
            }
            // Grass and flowers are kept if they stand on the ground; under a crown there is air down to it.
            boolean solid = !state.getFluidState().isEmpty() || !state.getCollisionShape(level, pos).isEmpty();
            if (solid) break;
            if (!state.isAir()) {
                plant = material(state.getBlock());
                plantY = y;
            }
            if (crownTop != 0 && ++deep > DEEPEST) break;
        }
        pos.set(x, y, z);
        int top = y + 1;
        out.y()[at] = (short) top;
        if (plantY == top && plant >= Materials.SHORT_GRASS && plant <= Materials.DANDELION) out.plant()[at] = (byte) plant;
        if (crownTop != 0) {
            // (With a trunk in it the crown ends where its lowest leaves are, and the trunk goes on to the ground.)
            out.to()[at] = (short) crownTop;
            out.from()[at] = (short) Math.max(crownFrom, top);
            out.leaf()[at] = (byte) leaf;
            out.stem()[at] = (byte) stem;
            out.leafRgb()[at] = switch (leaf) {
                case Materials.SPRUCE_LEAVES -> 0x619961;
                case Materials.BIRCH_LEAVES -> 0x80A755;
                case Materials.CHERRY_LEAVES -> 0xFFFFFF;
                default -> BiomeColors.getAverageFoliageColor(level, pos.set(x, crownTop - 1, z)) & 0xFFFFFF;
            };
            pos.set(x, y, z);
        }
        FluidState fluid = state.getFluidState();
        if (fluid.is(FluidTags.WATER)) {
            out.rgb()[at] = TerrainSource.WATER | BiomeColors.getAverageWaterColor(level, pos) & 0xFFFFFF;
            out.mat()[at] = (short) Materials.cell(Materials.WATER, Materials.WATER);
            return;
        }
        int own = material(state.getBlock()), under = own;
        if (own == 1) under = 2;
        int shown = snow != 0 ? snow : own;
        out.mat()[at] = (short) Materials.cell(shown, under);
        if (shown == 1) out.rgb()[at] = BiomeColors.getAverageGrassColor(level, pos) & 0xFFFFFF;
        else if (shown != Materials.NONE && shown < Materials.OAK_LEAVES) out.rgb()[at] = 0xFFFFFF;
        else if (shown != Materials.NONE) {
            // (Leaves lying on the ground itself, or a log: coloured as such.)
            out.rgb()[at] = shown >= Materials.OAK_LOG ? 0xFFFFFF : BiomeColors.getAverageFoliageColor(level, pos) & 0xFFFFFF;
        } else out.rgb()[at] = state.getMapColor(level, pos).col;
    }
}
