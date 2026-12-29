package dev.tellus.lod.core;

/** A square of far terrain: {@link #QUADS} x {@link #QUADS} cells of {@code 1 << level} blocks. */
public record TileKey(int level, int x, int z) {
    public static final int QUADS = 32;
    public static final int FINEST_CELL = 1;
    public static final int MAX_LEVEL = 15;

    /** The level of the largest squares used for a far terrain of that reach: coarser ones would only cost time. */
    public static int rootLevel(double reach) {
        int level = 0;
        while (level < MAX_LEVEL && (QUADS * FINEST_CELL << level) < reach / 4) level++;
        return level;
    }

    public int cell() {
        return FINEST_CELL << level;
    }

    public int size() {
        return QUADS * cell();
    }

    public int minX() {
        return x * size();
    }

    public int minZ() {
        return z * size();
    }

    /** One of the four squares of the next finer level, {@code i} in 0..3. */
    public TileKey child(int i) {
        return new TileKey(level - 1, x * 2 + (i & 1), z * 2 + (i >> 1));
    }

    /** Horizontal distance from a point to the square, 0 inside. */
    public double distance(double px, double pz) {
        double dx = Math.max(Math.max(minX() - px, px - (minX() + size())), 0);
        double dz = Math.max(Math.max(minZ() - pz, pz - (minZ() + size())), 0);
        return Math.sqrt(dx * dx + dz * dz);
    }
}
