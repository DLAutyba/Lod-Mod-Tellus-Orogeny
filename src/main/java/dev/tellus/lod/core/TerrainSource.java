package dev.tellus.lod.core;

/** Where the far terrain comes from. Implementations are called from several worker threads. */
public interface TerrainSource {
    /** Set over the colour of a point of water: it is drawn even, without the grain of the land. */
    int WATER = 1 << 24;

    /** One point of the surface seen from above: the Y of the face on top, and its colour as 0xRRGGBB. */
    final class Point {
        public float y;
        public int rgb;
        /** The biome of the land here, where the source says; else -1. */
        public int biome = -1;
    }

    /** A reader for one thread. {@code cell} is the spacing of the points asked for: wider spacing may be cheaper and rougher. */
    /** Up to this spacing blocks are told apart and textured. */
    int BLOCK_CELL = 32;
    int TREE_BLOCK = 5;
    /** Up to this spacing single trees stand: block by block where it is the finest, else by their outline. */
    int SHAPE_CELL = 2, TREE_CELL = 8;

    interface Reader {
        /**
         * Puts the blocks of the game on a grid just read, in full, at every point of it: materials, and where a
         * material is given also the height and the tint in place of the colour.
         */
        default void blocks(TileKey key, TileGrid grid) {}

        /**
         * The blocks of a tree of {@link TileGrid.Trees}, {@link #TREE_BLOCK} numbers to one: blocks east, up and
         * south of the foot, the material, and how many eighths narrower than a block it is.
         */
        default void trees(TileKey key, TileGrid grid) {}

        /**
         * The crown of a tree of {@link TileGrid.Trees} seen from afar: how high over the foot it begins and ends, how
         * far it reaches to the sides, and 1 if it runs to a point; null for a bare tree.
         */
        default float[] crown(int tree) {
            return null;
        }

        default int[] tree(int tree) {
            return new int[0];
        }

        /** The faces of {@link #tree}, as {@link TreeFaces} makes them, block by block or coarse; a source may keep them. */
        default int[] treeFaces(int tree, boolean coarse) {
            return coarse ? TreeFaces.coarse(tree(tree)) : TreeFaces.of(tree(tree));
        }

        void read(int x, int z, int cell, Point out);

        /** Called when a square is finished: what was remembered for it alone can be let go. */
        default void done() {}

        /** While set, points are read the quickest way, for a first picture that is made better later. */
        default void draft(boolean draft) {}
    }

    Reader reader();
}
