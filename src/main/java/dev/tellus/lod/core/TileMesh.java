package dev.tellus.lod.core;

/**
 * The faces of one square, made away from the render thread: a column for every cell, as the game's own land is built
 * of blocks, with flat tops and upright sides. Quads of four vertices, x and z from the square's corner, y as in the
 * world. Skirts hang from the four edges, so no crack shows between squares of different detail.
 */
public record TileMesh(float[] pos, int[] rgb, float minY, float maxY, float[] floors) {
    /** The square is cut into this many pieces each way, and for each the lowest ground is told: what surely hides. */
    public static final int PIECES = 2;

    /** How bright a side that looks east or west, and one that looks north or south, against a top: as the game's blocks. */
    private static final double SIDE_X = 0.62, SIDE_Z = 0.8;
    private static final int ROCK = 0x7C7A74;

    public int vertices() {
        return rgb.length;
    }

    public static TileMesh build(TileKey key, TerrainSource.Reader source) {
        return build(key, TileGrid.sample(key, source));
    }

    public static TileMesh build(TileKey key, TileGrid grid) {
        int n = TileKey.QUADS, cell = key.cell(), w = TileGrid.WIDTH;
        float[] y = grid.y();
        int[] base = grid.rgb();
        float depth = Math.min(1100, Math.max(16, cell * 3)); // (no land is higher than that over its neighbour)
        // Higher than this a side is a wall of rock. (More than a tree stands over the ground beside it.)
        float cliff = Math.max(9, cell * 1.1f);
        Builder b = new Builder();
        // Far off a side is thinner than a pixel: dark ones make stripes there, so the slopes are shaded on top instead.
        double dim = key.level() <= 1 ? 1 : 0.45, relief = key.level() <= 1 ? 0.6 : 0.85;
        float min = Float.MAX_VALUE, max = -Float.MAX_VALUE;
        float[] heights = new float[n * n];
        int[] tops = new int[n * n];
        for (int j = 0; j < n; j++) {
            for (int i = 0; i < n; i++) {
                int at = (j + 1) * w + i + 1;
                float h = y[at], x0 = i * cell, x1 = x0 + cell, z0 = j * cell, z1 = z0 + cell;
                min = Math.min(min, h);
                max = Math.max(max, h);
                double east = (y[at + 1] - y[at - 1]) / (2.0 * cell), south = (y[at + w] - y[at - w]) / (2.0 * cell);
                // A little of the slope's light on the tops, and no two cells quite alike.
                double grain = (base[at] & TerrainSource.WATER) != 0 ? 1 : grain(key.minX() + i * cell, key.minZ() + j * cell);
                heights[j * n + i] = h;
                tops[j * n + i] = shade(base[at], (1 + relief * (light(east, south) - 1)) * grain);
                // The sides to the east and to the south; those to the west and north belong to the cell over there.
                float e = y[at + 1], so = y[at + w];
                if (e != h) {
                    int side = side(base[e < h ? at : at + 1], Math.abs(h - e), cliff, cell, 1 - (1 - SIDE_X) * dim);
                    b.quad(x1, h, z0, x1, e, z0, x1, e, z1, x1, h, z1, side);
                }
                if (so != h) {
                    int side = side(base[so < h ? at : at + w], Math.abs(h - so), cliff, cell, 1 - (1 - SIDE_Z) * dim);
                    b.quad(x0, h, z1, x0, so, z1, x1, so, z1, x1, h, z1, side);
                }
            }
        }
        tops(b, heights, tops, cell);
        float[] floors = new float[PIECES * PIECES];
        java.util.Arrays.fill(floors, Float.MAX_VALUE);
        for (int j = 0; j < n; j++) {
            for (int i = 0; i < n; i++) {
                int piece = j * PIECES / n * PIECES + i * PIECES / n;
                floors[piece] = Math.min(floors[piece], heights[j * n + i]);
            }
        }
        float far = n * cell;
        for (int i = 0; i < n; i++) {
            float a = i * cell, c = a + cell;
            float north = y[w + i + 1], south = y[n * w + i + 1], west = y[(i + 1) * w + 1], east = y[(i + 1) * w + n];
            b.skirt(a, 0, c, 0, north, depth, shade(base[w + i + 1], SIDE_Z));
            b.skirt(a, far, c, far, south, depth, shade(base[n * w + i + 1], SIDE_Z));
            b.skirt(0, a, 0, c, west, depth, shade(base[(i + 1) * w + 1], SIDE_X));
            b.skirt(far, a, far, c, east, depth, shade(base[(i + 1) * w + n], SIDE_X));
        }
        return new TileMesh(b.positions(), b.colours(), min - depth, max, floors);
    }

    /** The tops, those alike and beside each other as one: open water is then a few faces instead of hundreds. */
    private static void tops(Builder b, float[] y, int[] rgb, int cell) {
        int n = TileKey.QUADS;
        boolean[] done = new boolean[n * n];
        for (int j = 0; j < n; j++) {
            for (int i = 0; i < n; i++) {
                int at = j * n + i;
                if (done[at]) continue;
                float h = y[at];
                int colour = rgb[at], wide = 1, deep = 1;
                while (i + wide < n && !done[at + wide] && y[at + wide] == h && rgb[at + wide] == colour) wide++;
                grow:
                for (; j + deep < n; deep++) {
                    for (int k = 0; k < wide; k++) {
                        int under = at + deep * n + k;
                        if (done[under] || y[under] != h || rgb[under] != colour) break grow;
                    }
                }
                for (int d = 0; d < deep; d++) java.util.Arrays.fill(done, at + d * n, at + d * n + wide, true);
                float x0 = i * cell, x1 = (i + wide) * cell, z0 = j * cell, z1 = (j + deep) * cell;
                b.quad(x0, h, z0, x0, h, z1, x1, h, z1, x1, h, z0, colour);
            }
        }
    }

    private static int side(int top, float height, float cliff, int cell, double light) {
        // A low step is hardly a side at all: it is darkened by as much as it stands against the width of the cell.
        double part = Math.min(1, 0.3 + height / (2.0 * cell));
        return shade(height > cliff ? ROCK : top, 1 - (1 - light) * part);
    }

    /** A steady brightness of a cell, a few percent either way. */
    private static double grain(int x, int z) {
        int h = x * 0x27D4EB2D ^ z * 0x165667B1;
        h = (h ^ h >>> 15) * 0x2C1B3C6D;
        return 0.94 + ((h >>> 16) & 127) / 127.0 * 0.12;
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
        private float[] pos = new float[3 * 8192];
        private int[] rgb = new int[8192];
        private int at;

        void quad(float ax, float ay, float az, float bx, float by, float bz, float cx, float cy, float cz,
                  float dx, float dy, float dz, int colour) {
            if (at + 4 > rgb.length) {
                pos = java.util.Arrays.copyOf(pos, pos.length * 2);
                rgb = java.util.Arrays.copyOf(rgb, rgb.length * 2);
            }
            add(ax, ay, az, colour);
            add(bx, by, bz, colour);
            add(cx, cy, cz, colour);
            add(dx, dy, dz, colour);
        }

        void skirt(float x0, float z0, float x1, float z1, float top, float depth, int colour) {
            quad(x0, top, z0, x0, top - depth, z0, x1, top - depth, z1, x1, top, z1, colour);
        }

        private void add(float x, float y, float z, int colour) {
            pos[at * 3] = x;
            pos[at * 3 + 1] = y;
            pos[at * 3 + 2] = z;
            rgb[at++] = colour;
        }

        float[] positions() {
            return java.util.Arrays.copyOf(pos, at * 3);
        }

        int[] colours() {
            return java.util.Arrays.copyOf(rgb, at);
        }
    }
}
