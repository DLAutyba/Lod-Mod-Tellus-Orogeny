package dev.tellus.lod.core;

/**
 * What a face is textured with. 0 is no texture: the face has its colour alone. 1 to 35 are the surface materials of
 * the terrain engine, each one up; the others are named here. A cell keeps its top and what lies under it.
 */
public final class Materials {
    public static final int NONE = 0, OAK_LEAVES = 40, SPRUCE_LEAVES = 41, BIRCH_LEAVES = 42, WATER = 43,
            GRASS_SIDE = 44, SANDSTONE_SIDE = 45, PODZOL_SIDE = 46;
    /** Plants: crosses of two pictures with holes. The tall ones are two, one over the other. */
    public static final int SHORT_GRASS = 47, FERN = 48, TALL_GRASS = 49, TALL_GRASS_TOP = 50, LARGE_FERN = 51,
            LARGE_FERN_TOP = 52, DEAD_BUSH = 53, POPPY = 54, CORNFLOWER = 55, OXEYE_DAISY = 56, DANDELION = 57;
    /** Of trees. */
    public static final int ACACIA_LEAVES = 58, DARK_OAK_LEAVES = 59, JUNGLE_LEAVES = 60, CHERRY_LEAVES = 61, OAK_LOG = 62,
            SPRUCE_LOG = 63, BIRCH_LOG = 64, ACACIA_LOG = 65, DARK_OAK_LOG = 66, JUNGLE_LOG = 67, CHERRY_LOG = 68;
    /** The side of grass turned north or south: lit otherwise than the one turned east or west. */
    public static final int GRASS_SIDE_Z = 69;
    /** Water by its colour alone: told from land without a picture, which gets a grain. */
    public static final int PLAIN_WATER = 70, COUNT = 71;

    private Materials() {}

    public static int cell(int top, int under) {
        return top | under << 8;
    }

    /** A cell with a plant on it. */
    public static int planted(int cell, int plant) {
        return cell | plant << 16;
    }

    public static int plant(int cell) {
        return cell >>> 16 & 255;
    }

    public static int top(int cell) {
        return cell & 255;
    }

    /** What the highest block of a side shows. */
    public static int side(int cell) {
        return switch (top(cell)) {
            case 1 -> GRASS_SIDE;
            case 12 -> SANDSTONE_SIDE;
            case 14 -> PODZOL_SIDE;
            default -> top(cell);
        };
    }

    public static int under(int cell) {
        return cell >>> 8 & 255;
    }
}
