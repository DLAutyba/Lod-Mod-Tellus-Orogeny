package dev.tellus.lod.core;

/**
 * The faces of one square, made away from the render thread: a column for every cell, as the game's own land is built
 * of blocks, with flat tops and upright sides. Quads of four vertices, x and z from the square's corner, y as in the
 * world. Skirts hang from the four edges, so no crack shows between squares of different detail.
 */
public record TileMesh(float[] pos, int[] rgb, byte[] mat, float minY, float maxY, float[] floors) {
    /** The square is cut into this many pieces each way, and for each the lowest ground is told: what surely hides. */
    public static final int PIECES = 2;

    /**
     * How bright a side that looks east or west, and one that looks north or south, against a top: as measured in the
     * game, its corner shading included. A slope seen from the ground is mostly sides, so lighter ones make far land
     * pale against the near.
     */
    private static final double SIDE_X = 0.55, SIDE_Z = 0.72;
    /**
     * How much slopes shade the tops. The same at every level of detail: otherwise a slope changes its brightness where
     * one level gives way to the next, a visible seam.
     */
    private static final double RELIEF = 0.7;
    private static final int ROCK = 0x7C7A74;

    public int vertices() {
        return rgb.length;
    }

    public static TileMesh build(TileKey key, TerrainSource.Reader source) {
        return build(key, TileGrid.sample(key, source), source);
    }

    public static TileMesh build(TileKey key, TileGrid grid, TerrainSource.Reader source) {
        int n = TileKey.QUADS, cell = key.cell(), w = TileGrid.WIDTH;
        float[] y = grid.y();
        int[] base = grid.rgb();
        float depth = Math.min(1100, Math.max(16, cell * 3)); // (no land is higher than that over its neighbour)
        // Higher than this a side is a wall of rock. (More than a tree stands over the ground beside it.)
        float cliff = Math.max(9, cell * 1.1f);
        Builder b = new Builder();
        float min = Float.MAX_VALUE, max = -Float.MAX_VALUE;
        float[] heights = new float[n * n];
        int[] tops = new int[n * n];
        int[] mats = new int[n * n];
        int[] blocks = grid.mat();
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
                // (A textured top is as the game shows it: evenly lit, the grain is in the picture.)
                mats[j * n + i] = Materials.top(blocks[at]);
                tops[j * n + i] = blocks[at] != 0 ? base[at] & 0xFFFFFF : shade(base[at], (1 + RELIEF * (light(east, south) - 1)) * grain);
                // The sides to the east and to the south; those to the west and north belong to the cell over there.
                float e = y[at + 1], so = y[at + w];
                if (e != h) {
                    int owner = e < h ? at : at + 1;
                    b.side(x1, z0, x1, z1, h, e, base[owner], blocks[owner], cliff, SIDE_X);
                }
                if (so != h) {
                    int owner = so < h ? at : at + w;
                    b.side(x0, z1, x1, z1, h, so, base[owner], blocks[owner], cliff, SIDE_Z);
                }
            }
        }
        tops(b, heights, tops, mats, cell);
        // Grass and flowers, only where a cell is hardly more than a block: farther out they are smaller than a pixel.
        if (cell <= 2) {
            for (int j = 0; j < n; j++) {
                for (int i = 0; i < n; i++) {
                    int at = (j + 1) * w + i + 1, plant = Materials.plant(blocks[at]);
                    if (plant == Materials.NONE) continue;
                    b.plant(i * cell, y[at], j * cell, base[at] & 0xFFFFFF, plant);
                    max = Math.max(max, y[at] + 2);
                }
            }
        }
        TileGrid.Trees trees = grid.trees();
        for (int t = 0; t < trees.count; t++) {
            int i = t * TileGrid.Trees.EACH;
            int x = trees.at[i], z = trees.at[i + 1], foot = trees.at[i + 2], tree = trees.at[i + 3], colour = trees.at[i + 4];
            if (cell <= TerrainSource.SHAPE_CELL) {
                max = Math.max(max, b.tree(source.tree(tree), x, foot, z, colour));
            } else {
                float[] crown = source.crown(tree);
                if (crown != null) max = Math.max(max, b.outline(crown, x, foot, z, colour, cell, tree));
            }
        }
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
            b.skirt(a, 0, c, 0, north, depth, base[w + i + 1], blocks[w + i + 1], SIDE_Z);
            b.skirt(a, far, c, far, south, depth, base[n * w + i + 1], blocks[n * w + i + 1], SIDE_Z);
            b.skirt(0, a, 0, c, west, depth, base[(i + 1) * w + 1], blocks[(i + 1) * w + 1], SIDE_X);
            b.skirt(far, a, far, c, east, depth, base[(i + 1) * w + n], blocks[(i + 1) * w + n], SIDE_X);
        }
        return new TileMesh(b.positions(), b.colours(), b.materials(), min - depth, max, floors);
    }

    /** The tops, those alike and beside each other as one: open water is then a few faces instead of hundreds. */
    private static void tops(Builder b, float[] y, int[] rgb, int[] mat, int cell) {
        int n = TileKey.QUADS;
        boolean[] done = new boolean[n * n];
        for (int j = 0; j < n; j++) {
            for (int i = 0; i < n; i++) {
                int at = j * n + i;
                if (done[at]) continue;
                float h = y[at];
                int colour = rgb[at], block = mat[at], wide = 1, deep = 1;
                while (i + wide < n && !done[at + wide] && y[at + wide] == h && rgb[at + wide] == colour && mat[at + wide] == block) wide++;
                grow:
                for (; j + deep < n; deep++) {
                    for (int k = 0; k < wide; k++) {
                        int under = at + deep * n + k;
                        if (done[under] || y[under] != h || rgb[under] != colour || mat[under] != block) break grow;
                    }
                }
                for (int d = 0; d < deep; d++) java.util.Arrays.fill(done, at + d * n, at + d * n + wide, true);
                float x0 = i * cell, x1 = (i + wide) * cell, z0 = j * cell, z1 = (j + deep) * cell;
                b.quad(x0, h, z0, x0, h, z1, x1, h, z1, x1, h, z0, colour, block);
            }
        }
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
        private byte[] mat = new byte[8192];
        private int at;

        /** The side between two heights, x and z along it, lit by {@code light}. */
        void side(float x0, float z0, float x1, float z1, float h, float other, int colour, int block, float cliff, double light) {
            float high = Math.max(h, other), low = Math.min(h, other);
            boolean wall = high - low > cliff;
            if (block == 0) {
                wall(x0, z0, x1, z1, h, other, shade(wall ? ROCK : colour, light), Materials.NONE);
                return;
            }
            // The highest block shows the side of the top material, all below it what lies underneath. (Turned so that
            // the face has the same winding either way up.)
            float cut = Math.max(low, high - 1);
            int tint = Materials.top(block) == Materials.under(block) ? colour & 0xFFFFFF : 0xFFFFFF;
            int upper = Materials.top(block) == Materials.WATER || Materials.top(block) >= Materials.OAK_LEAVES ? colour & 0xFFFFFF : tint;
            int side = Materials.side(block);
            // (The side of grass is earth with a fringe in the colour of the biome: the shader needs that colour and
            // the light apart, so the light goes in the fourth byte.)
            wall(x0, z0, x1, z1, high, cut, side == Materials.GRASS_SIDE ? (int) (light * 255) << 24 | colour & 0xFFFFFF : shade(upper, light), side);
            if (cut > low) {
                int under = Materials.under(block);
                wall(x0, z0, x1, z1, cut, low, shade(under >= Materials.OAK_LEAVES ? colour & 0xFFFFFF : 0xFFFFFF, light), under);
            }
        }

        private void wall(float x0, float z0, float x1, float z1, float from, float to, int colour, int block) {
            quad(x0, from, z0, x0, to, z0, x1, to, z1, x1, from, z1, colour, block);
        }

        void quad(float ax, float ay, float az, float bx, float by, float bz, float cx, float cy, float cz,
                  float dx, float dy, float dz, int colour, int block) {
            if (at + 4 > rgb.length) {
                pos = java.util.Arrays.copyOf(pos, pos.length * 2);
                rgb = java.util.Arrays.copyOf(rgb, rgb.length * 2);
                mat = java.util.Arrays.copyOf(mat, mat.length * 2);
            }
            add(ax, ay, az, colour, block);
            add(bx, by, bz, colour, block);
            add(cx, cy, cz, colour, block);
            add(dx, dy, dz, colour, block);
        }

        /**
         * A tree seen from afar: a short trunk and a crown of the outline of the real one, pointed or round, in place
         * of the square column it was. Returns the height of its top.
         */
        float outline(float[] crown, int x, int y, int z, int colour, int cell, int tree) {
            // (Where trees stand farther apart than in a wood, each takes more room, so that the wood stays closed.)
            float wide = cell > 4 ? 1.35f : 1.1f;
            float cx = x + 0.5f, cz = z + 0.5f, from = y + crown[0], to = y + crown[1], high = to - from, r = crown[2] * wide;
            boolean pointed = crown[3] > 0;
            int log = pointed ? Materials.SPRUCE_LOG : Materials.OAK_LOG;
            // (Down into the ground: between far points the ground may lie lower than the foot.)
            float deep = y - cell / 2f;
            wall(cx + 0.5f, cz - 0.5f, cx + 0.5f, cz + 0.5f, from + 1, deep, shade(0xFFFFFF, 0.62), log);
            wall(cx - 0.5f, cz + 0.5f, cx - 0.5f, cz - 0.5f, from + 1, deep, shade(0xFFFFFF, 0.62), log);
            wall(cx + 0.5f, cz + 0.5f, cx - 0.5f, cz + 0.5f, from + 1, deep, shade(0xFFFFFF, 0.8), log);
            wall(cx - 0.5f, cz - 0.5f, cx + 0.5f, cz - 0.5f, from + 1, deep, shade(0xFFFFFF, 0.8), log);
            int leaf = pointed ? Materials.SPRUCE_LEAVES : Materials.OAK_LEAVES;
            // (No two quite alike.)
            colour = shade(colour, 0.86 + 0.14 * ((tree * 0x9E3779B1 >>> 24) / 255.0));
            int sides = cell > 4 || pointed ? 4 : 8;
            double turn = (tree * 0x85EBCA6B >>> 24) / 255.0 * Math.PI / 2;
            if (pointed) {
                ring(cx, cz, sides, turn, from, r * 1.3f, from + high * 0.6f, r * 0.45f, colour, leaf);
                ring(cx, cz, sides, turn + Math.PI / 4, from + high * 0.4f, r * 0.95f, to, 0, colour, leaf);
            } else {
                ring(cx, cz, sides, turn, from, r * 0.65f, from + high * 0.45f, r * 1.15f, shade(colour, 0.82), leaf);
                ring(cx, cz, sides, turn, from + high * 0.45f, r * 1.15f, from + high * 0.85f, r * 0.75f, colour, leaf);
                ring(cx, cz, sides, turn, from + high * 0.85f, r * 0.75f, to, 0, colour, leaf);
            }
            return to;
        }

        /** The faces between a ring of the given radius at the height "low" and one at "high". */
        private void ring(float cx, float cz, int sides, double turn, float low, float wide, float high, float narrow,
                          int colour, int block) {
            for (int i = 0; i < sides; i++) {
                double a = turn + 2 * Math.PI * i / sides, c = turn + 2 * Math.PI * (i + 1) / sides;
                float ax = (float) Math.cos(a), az = (float) Math.sin(a), bx = (float) Math.cos(c), bz = (float) Math.sin(c);
                // (Lighter toward the south and north, as the sides of blocks are; lighter the flatter the face.)
                double mid = (a + c) / 2, side = 0.62 + 0.18 * Math.abs(Math.sin(mid));
                double flat = Math.max(0, Math.min(1, (wide - narrow) / Math.max(0.001, high - low)));
                quad(cx + ax * wide, low, cz + az * wide, cx + ax * narrow, high, cz + az * narrow,
                        cx + bx * narrow, high, cz + bz * narrow, cx + bx * wide, low, cz + bz * wide,
                        shade(colour, side + (1 - side) * flat), block);
            }
        }

        /**
         * A tree with its foot on the block at x, y, z: of every block the faces that no other block of the tree
         * covers. Returns the height of its top.
         */
        float tree(int[] blocks, int x, int y, int z, int colour) {
            int each = TerrainSource.TREE_BLOCK;
            java.util.HashSet<Integer> whole = new java.util.HashSet<>(blocks.length);
            for (int i = 0; i < blocks.length; i += each) {
                if (blocks[i + 4] == 0) whole.add(spot(blocks[i], blocks[i + 1], blocks[i + 2]));
            }
            float top = y;
            for (int i = 0; i < blocks.length; i += each) {
                int dx = blocks[i], dy = blocks[i + 1], dz = blocks[i + 2], material = blocks[i + 3];
                float in = blocks[i + 4] / 16f;
                float x0 = x + dx + in, x1 = x + dx + 1 - in, y0 = y + dy, y1 = y + dy + 1, z0 = z + dz + in, z1 = z + dz + 1 - in;
                // (Logs have the colours of their pictures; leaves are grey in them.)
                int c = material >= Materials.OAK_LOG || material == Materials.CHERRY_LEAVES ? 0xFFFFFF : colour;
                top = Math.max(top, y1);
                boolean open = in > 0;
                if (open || !whole.contains(spot(dx, dy + 1, dz))) quad(x0, y1, z0, x0, y1, z1, x1, y1, z1, x1, y1, z0, c, material);
                if (open || !whole.contains(spot(dx, dy - 1, dz))) quad(x0, y0, z0, x1, y0, z0, x1, y0, z1, x0, y0, z1, shade(c, 0.5), material);
                if (open || !whole.contains(spot(dx + 1, dy, dz))) wall(x1, z0, x1, z1, y1, y0, shade(c, 0.62), material);
                if (open || !whole.contains(spot(dx - 1, dy, dz))) wall(x0, z1, x0, z0, y1, y0, shade(c, 0.62), material);
                if (open || !whole.contains(spot(dx, dy, dz + 1))) wall(x1, z1, x0, z1, y1, y0, shade(c, 0.8), material);
                if (open || !whole.contains(spot(dx, dy, dz - 1))) wall(x0, z0, x1, z0, y1, y0, shade(c, 0.8), material);
            }
            return top;
        }

        private static int spot(int x, int y, int z) {
            return (x + 64) << 16 | (y + 64) << 8 | (z + 64);
        }

        /** Two crossed faces on the block at x, y, z. */
        void plant(float x, float y, float z, int grass, int plant) {
            boolean tall = plant == Materials.TALL_GRASS || plant == Materials.LARGE_FERN;
            // (Flowers and dead bushes have colours of their own.)
            int colour = plant >= Materials.DEAD_BUSH ? 0xFFFFFF : grass;
            for (int level = 0; level <= (tall ? 1 : 0); level++) {
                float from = y + level, to = from + 1, a = 0.002f, c = 0.998f;
                quad(x + a, to, z + a, x + a, from, z + a, x + c, from, z + c, x + c, to, z + c, colour, plant + level);
                quad(x + a, to, z + c, x + a, from, z + c, x + c, from, z + a, x + c, to, z + a, colour, plant + level);
            }
        }

        void skirt(float x0, float z0, float x1, float z1, float top, float depth, int colour, int block, double light) {
            int under = block == 0 ? Materials.NONE : Materials.under(block);
            int tint = under == Materials.NONE || under >= Materials.OAK_LEAVES ? colour & 0xFFFFFF : 0xFFFFFF;
            wall(x0, z0, x1, z1, top, top - depth, shade(tint, light), under);
        }

        private void add(float x, float y, float z, int colour, int block) {
            pos[at * 3] = x;
            pos[at * 3 + 1] = y;
            pos[at * 3 + 2] = z;
            mat[at] = (byte) block;
            rgb[at++] = colour;
        }

        float[] positions() {
            return java.util.Arrays.copyOf(pos, at * 3);
        }

        int[] colours() {
            return java.util.Arrays.copyOf(rgb, at);
        }

        byte[] materials() {
            return java.util.Arrays.copyOf(mat, at);
        }
    }
}
