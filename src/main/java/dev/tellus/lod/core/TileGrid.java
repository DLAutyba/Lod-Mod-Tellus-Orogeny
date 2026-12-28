package dev.tellus.lod.core;

/**
 * What the terrain says about one square: height and colour at its points and one point around them (for the shading
 * of the edges). This is what costs time, so this is what is kept on disk.
 */
public record TileGrid(float[] y, int[] rgb) {
    public static final int WIDTH = TileKey.QUADS + 3;
    /** From this level on only every second point is asked for: kilometres apart, and seconds per square. */
    static final int SPARSE_LEVEL = 8;

    public static TileGrid sample(TileKey key, TerrainSource.Reader source) {
        int w = WIDTH, cell = key.cell();
        float[] y = new float[w * w];
        int[] rgb = new int[w * w];
        TerrainSource.Point p = new TerrainSource.Point();
        boolean sparse = key.level() >= SPARSE_LEVEL;
        // Index i stands at (i - 1) cells from the corner. Sparse: the odd indices are read, -1 and w among them.
        int from = sparse ? -1 : 0, to = sparse ? w : w - 1, step = sparse ? 2 : 1;
        int n = (to - from) / step + 1;
        float[] ry = new float[n * n];
        int[] rc = new int[n * n];
        for (int b = 0; b < n; b++) {
            for (int a = 0; a < n; a++) {
                source.read(key.minX() + (from + a * step - 1) * cell, key.minZ() + (from + b * step - 1) * cell, cell, p);
                ry[b * n + a] = p.y;
                rc[b * n + a] = p.rgb;
            }
        }
        for (int j = 0; j < w; j++) {
            for (int i = 0; i < w; i++) {
                if (!sparse) {
                    y[j * w + i] = ry[j * n + i];
                    rgb[j * w + i] = rc[j * n + i];
                    continue;
                }
                // Between read points: the mean of the two (or four) around.
                int a0 = (i - from) / 2, a1 = (i - from + 1) / 2, b0 = (j - from) / 2, b1 = (j - from + 1) / 2;
                int k0 = b0 * n + a0, k1 = b0 * n + a1, k2 = b1 * n + a0, k3 = b1 * n + a1;
                y[j * w + i] = (ry[k0] + ry[k1] + ry[k2] + ry[k3]) / 4;
                int out = 0;
                for (int s = 16; s >= 0; s -= 8) {
                    out |= ((rc[k0] >> s & 255) + (rc[k1] >> s & 255) + (rc[k2] >> s & 255) + (rc[k3] >> s & 255)) / 4 << s;
                }
                rgb[j * w + i] = out;
            }
        }
        return new TileGrid(y, rgb);
    }
}
