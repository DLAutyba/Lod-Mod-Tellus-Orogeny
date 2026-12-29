package dev.tellus.lod.client;

import dev.tellus.lod.core.Materials;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.inventory.InventoryMenu;

/** Where the pictures of the materials lie on the game's sheet of block textures. Read anew after resources change. */
final class Palette {
    /** By {@link Materials}; 1 to 35 in the order of the engine's surface materials. */
    private static final String[] NAMES = names();

    private final float[] u = new float[Materials.COUNT], v = new float[Materials.COUNT];
    /** The corners of the side of grass and of the fringe over it. */
    final float grassU, grassV, fringeU, fringeV;
    /** The size of one picture on the sheet. */
    final float width, height;

    private static String[] names() {
        String[] n = new String[Materials.COUNT];
        String[] surface = {"grass_block_top", "dirt", "sand", "gravel", "stone", "snow", "clay", "mud", "mossy_cobblestone",
                "coarse_dirt", "cobblestone", "sandstone_top", "red_sand", "podzol_top", "packed_ice", "andesite", "granite",
                "diorite", "calcite", "tuff", "terracotta", "orange_terracotta", "yellow_terracotta", "white_terracotta",
                "light_gray_terracotta", "red_terracotta", "brown_terracotta", "moss_block", "rooted_dirt", "packed_mud",
                "basalt_top", "smooth_basalt", "magma", "lava_still", "deepslate_top"};
        System.arraycopy(surface, 0, n, 1, surface.length);
        n[Materials.OAK_LEAVES] = "oak_leaves";
        n[Materials.SPRUCE_LEAVES] = "spruce_leaves";
        n[Materials.BIRCH_LEAVES] = "birch_leaves";
        n[Materials.WATER] = "water_still";
        n[Materials.GRASS_SIDE] = "grass_block_side";
        n[Materials.SANDSTONE_SIDE] = "sandstone";
        n[Materials.PODZOL_SIDE] = "podzol_side";
        String[] plants = {"short_grass", "fern", "tall_grass_bottom", "tall_grass_top", "large_fern_bottom", "large_fern_top",
                "dead_bush", "poppy", "cornflower", "oxeye_daisy", "dandelion"};
        System.arraycopy(plants, 0, n, Materials.SHORT_GRASS, plants.length);
        String[] trees = {"acacia_leaves", "dark_oak_leaves", "jungle_leaves", "cherry_leaves", "oak_log", "spruce_log", "birch_log",
                "acacia_log", "dark_oak_log", "jungle_log", "cherry_log"};
        System.arraycopy(trees, 0, n, Materials.ACACIA_LEAVES, trees.length);
        return n;
    }

    Palette() {
        TextureAtlas atlas = Minecraft.getInstance().getModelManager().getAtlas(InventoryMenu.BLOCK_ATLAS);
        float w = 0, h = 0;
        for (int i = 1; i < NAMES.length; i++) {
            if (NAMES[i] == null) continue;
            TextureAtlasSprite s = atlas.getSprite(ResourceLocation.withDefaultNamespace("block/" + NAMES[i]));
            u[i] = s.getU0();
            v[i] = s.getV0();
            if (i == 3) { // (sand stands for the size of all)
                w = s.getU1() - s.getU0();
                h = s.getV1() - s.getV0();
            }
        }
        TextureAtlasSprite fringe = atlas.getSprite(ResourceLocation.withDefaultNamespace("block/grass_block_side_overlay"));
        fringeU = fringe.getU0();
        fringeV = fringe.getV0();
        grassU = u[Materials.GRASS_SIDE];
        grassV = v[Materials.GRASS_SIDE];
        width = w;
        height = h;
    }

    /** The corner of the picture of a material on the sheet; negative for none. */
    float u(int material) {
        // (Pictures with holes are marked by two added, which the shader takes off again.)
        return material == Materials.NONE ? -1 : material >= Materials.SHORT_GRASS && material <= Materials.DANDELION ? u[material] + 2 : u[material];
    }

    float v(int material) {
        return material == Materials.NONE ? -1 : v[material];
    }
}
