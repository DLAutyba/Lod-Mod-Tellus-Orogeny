package dev.tellus.lod.core;

/** Where the far terrain comes from. Implementations are called from several worker threads. */
public interface TerrainSource {
    /** One point of the surface seen from above: the Y of the face on top, and its colour as 0xRRGGBB. */
    final class Point {
        public float y;
        public int rgb;
    }

    /** A reader for one thread. {@code cell} is the spacing of the points asked for: wider spacing may be cheaper and rougher. */
    interface Reader {
        void read(int x, int z, int cell, Point out);

        /** Called when a square is finished: what was remembered for it alone can be let go. */
        default void done() {}
    }

    Reader reader();
}
