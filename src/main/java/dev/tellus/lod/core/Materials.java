package dev.tellus.lod.core;

/**
 * What a face is textured with. 0 is no texture: the face has its colour alone. 1 to 35 are the surface materials of
 * the terrain engine, each one up; the others are named here. A cell keeps its top and what lies under it.
 */
public final class Materials {
    public static final int NONE = 0, OAK_LEAVES = 40, SPRUCE_LEAVES = 41, BIRCH_LEAVES = 42, WATER = 43,
            GRASS_SIDE = 44, SANDSTONE_SIDE = 45, PODZOL_SIDE = 46, COUNT = 47;

    private Materials() {}

    public static int cell(int top, int under) {
        return top | under << 8;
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
