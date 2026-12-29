package dev.tellus.lod.core;

/**
 * What the terrain says about one square: height and colour at its points and one point around them (for the shading
 * of the edges). This is what costs time, so this is what is kept on disk.
 */
public record TileGrid(float[] y, int[] rgb, int[] mat, Trees trees) {
    /** Trees standing on the square, {@link #EACH} numbers to one: blocks from its corner east and south, the y of the foot, which tree, and the colour of its leaves. */
    public static final class Trees {
        public static final int EACH = 5, MOST = 1024;
        public int[] at = new int[0];
        public int count;

        public void add(int x, int z, int y, int tree, int colour) {
            if (count == MOST) return;
            if ((count + 1) * EACH > at.length) at = java.util.Arrays.copyOf(at, Math.max(8, count * 2) * EACH);
            int i = count++ * EACH;
            at[i] = x;
            at[i + 1] = z;
            at[i + 2] = y;
            at[i + 3] = tree;
            at[i + 4] = colour;
        }
    }

    public static final int WIDTH = TileKey.QUADS + 3;
    /**
     * Over kilometres between points only every second, and farther still every fourth, is asked for: each costs
     * seconds per square there, and continents smaller than the spacing are noise however many are read.
     */
    static int step(int level) {
        return level >= 12 ? 4 : level >= 10 ? 2 : 1;
    }

    public static TileGrid sample(TileKey key, TerrainSource.Reader source) {
        return sample(key, source, false);
    }

    /** A draft asks for half as many points each way, and reads them the quick way. */
    public static TileGrid sample(TileKey key, TerrainSource.Reader source, boolean draft) {
        int w = WIDTH, cell = key.cell(), step = step(key.level()) * (draft ? 2 : 1);
        source.draft(draft);
        float[] y = new float[w * w];
        int[] rgb = new int[w * w];
        TerrainSource.Point p = new TerrainSource.Point();
        // Index i stands at (i - 1) cells from the corner. The read points are a lattice from "from" that reaches past both ends.
        int from = -step, to = Math.floorDiv(w - 2 + step - 1, step) * step;
        int n = (to - from) / step + 1;
        float[] ry = new float[n * n];
        int[] rc = new int[n * n];
        for (int b = 0; b < n; b++) {
            for (int a = 0; a < n; a++) {
                source.read(key.minX() + (from + a * step) * cell, key.minZ() + (from + b * step) * cell, cell, p);
                ry[b * n + a] = p.y;
                rc[b * n + a] = p.rgb;
            }
        }
        for (int j = 0; j < w; j++) {
            for (int i = 0; i < w; i++) {
                // Between read points: by the nearness to the four around.
                int u = i - 1 - from, v = j - 1 - from, a = u / step, b = v / step;
                double du = (u % step) / (double) step, dv = (v % step) / (double) step;
                int k0 = b * n + a, k1 = du > 0 ? k0 + 1 : k0, k2 = dv > 0 ? k0 + n : k0, k3 = dv > 0 ? k1 + n : k1;
                double w0 = (1 - du) * (1 - dv), w1 = du * (1 - dv), w2 = (1 - du) * dv, w3 = du * dv;
                y[j * w + i] = (float) (ry[k0] * w0 + ry[k1] * w1 + ry[k2] * w2 + ry[k3] * w3);
                int out = 0;
                for (int s = 16; s >= 0; s -= 8) {
                    out |= (int) ((rc[k0] >> s & 255) * w0 + (rc[k1] >> s & 255) * w1 + (rc[k2] >> s & 255) * w2 + (rc[k3] >> s & 255) * w3) << s;
                }
                rgb[j * w + i] = out | rc[k0] & TerrainSource.WATER;
            }
        }
        int[] mat = new int[w * w];
        TileGrid grid = new TileGrid(y, rgb, mat, new Trees());
        // Close by, the very blocks of the game. (The read points are then those of the grid, one for one.)
        if (!draft && cell <= TerrainSource.BLOCK_CELL) source.blocks(key, grid);
        if (!draft && cell <= TerrainSource.TREE_CELL) source.trees(key, grid);
        source.done();
        return grid;
    }
}
