package dev.tellus.lod.core;

/**
 * The triangles of one square, made away from the render thread: quads of four vertices, x and z from the square's
 * corner, y as in the world. Skirts hang from the four edges, so no crack shows between squares of different detail.
 */
public record TileMesh(float[] pos, int[] rgb, float minY, float maxY) {
    public int vertices() {
        return rgb.length;
    }

    public static TileMesh build(TileKey key, TerrainSource.Reader source) {
        int n = TileKey.QUADS, cell = key.cell(), w = n + 3;
        float[] y = new float[w * w];
        int[] base = new int[w * w];
        TerrainSource.Point p = new TerrainSource.Point();
        // One point more on every side, for the shading of the edges.
        for (int j = 0; j < w; j++) {
            for (int i = 0; i < w; i++) {
                source.read(key.minX() + (i - 1) * cell, key.minZ() + (j - 1) * cell, cell, p);
                y[j * w + i] = p.y;
                base[j * w + i] = p.rgb;
            }
        }
        int[] shaded = new int[(n + 1) * (n + 1)];
        float min = Float.MAX_VALUE, max = -Float.MAX_VALUE;
        for (int j = 0; j <= n; j++) {
            for (int i = 0; i <= n; i++) {
                int at = (j + 1) * w + i + 1;
                double east = (y[at + 1] - y[at - 1]) / (2.0 * cell), south = (y[at + w] - y[at - w]) / (2.0 * cell);
                shaded[j * (n + 1) + i] = shade(rock(base[at], Math.hypot(east, south), cell), light(east, south));
                min = Math.min(min, y[at]);
                max = Math.max(max, y[at]);
            }
        }
        Builder b = new Builder((n * n + 4 * n) * 4);
        for (int j = 0; j < n; j++) {
            for (int i = 0; i < n; i++) {
                for (int[] c : new int[][] {{i, j}, {i, j + 1}, {i + 1, j + 1}, {i + 1, j}}) {
                    b.add(c[0] * cell, y[(c[1] + 1) * w + c[0] + 1], c[1] * cell, shaded[c[1] * (n + 1) + c[0]]);
                }
            }
        }
        float depth = Math.min(1100, Math.max(16, cell * 3)); // (no land is higher than that over its neighbour)
        for (int i = 0; i < n; i++) {
            for (int[] e : new int[][] {{i, 0, i + 1, 0}, {i, n, i + 1, n}, {0, i, 0, i + 1}, {n, i, n, i + 1}}) {
                float y0 = y[(e[1] + 1) * w + e[0] + 1], y1 = y[(e[3] + 1) * w + e[2] + 1];
                int c0 = shaded[e[1] * (n + 1) + e[0]], c1 = shaded[e[3] * (n + 1) + e[2]];
                b.add(e[0] * cell, y0, e[1] * cell, c0);
                b.add(e[0] * cell, y0 - depth, e[1] * cell, c0);
                b.add(e[2] * cell, y1 - depth, e[3] * cell, c1);
                b.add(e[2] * cell, y1, e[3] * cell, c1);
            }
        }
        return new TileMesh(b.pos, b.rgb, min - depth, max);
    }

    /** Walls are bare rock. (Far off the slopes are evened out, so less of a slope counts there; crowns are no wall.) */
    private static int rock(int rgb, double slope, int cell) {
        double from = cell <= 8 ? 1.3 : cell <= 32 ? 0.8 : 0.5;
        double t = Math.max(0, Math.min(1, (slope - from) / 0.5));
        int out = 0;
        for (int shift = 16; shift >= 0; shift -= 8) {
            out |= (int) ((rgb >> shift & 255) * (1 - t) + (0x7C7A74 >> shift & 255) * t) << shift;
        }
        return out;
    }

    /** Light from the north-west, fairly high; 1 on level ground. */
    private static double light(double east, double south) {
        double facing = (0.55 * east + 0.73 + 0.4 * south) / Math.sqrt(east * east + 1 + south * south);
        return 0.45 + 0.55 * Math.max(0, facing) / 0.73;
    }

    private static int shade(int rgb, double k) {
        int r = (int) Math.min(255, (rgb >> 16 & 255) * k);
        int g = (int) Math.min(255, (rgb >> 8 & 255) * k);
        int b = (int) Math.min(255, (rgb & 255) * k);
        return r << 16 | g << 8 | b;
    }

    private static final class Builder {
        final float[] pos;
        final int[] rgb;
        private int at;

        Builder(int vertices) {
            pos = new float[vertices * 3];
            rgb = new int[vertices];
        }

        void add(float x, float y, float z, int colour) {
            pos[at * 3] = x;
            pos[at * 3 + 1] = y;
            pos[at * 3 + 2] = z;
            rgb[at++] = colour;
        }
    }
}
