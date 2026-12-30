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
    /** How much of the slope's light a top with a picture gets; how much a corner darkens per neighbour; the foot. */
    private static final double TEXTURED_RELIEF = 0.35, SHUT = 0.11, FOOT = 0.76;

    public int vertices() {
        return rgb.length;
    }

    /** Added to the material of a face of a tree: not drawn where the game has chunks, and its own trees. */
    public static final int TREE = 128;

    public static TileMesh build(TileKey key, TerrainSource.Reader source) {
        return build(key, TileGrid.sample(key, source), source);
    }

    public static TileMesh build(TileKey key, TileGrid grid, TerrainSource.Reader source) {
        return build(key, grid, source, null);
    }

    /** {@code real}: what of the grid comes from chunks of the game, or null for none. */
    public static TileMesh build(TileKey key, TileGrid grid, TerrainSource.Reader source, RealChunks.Cover real) {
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
                float h = y[at];
                min = Math.min(min, h);
                max = Math.max(max, h);
                double east = (y[at + 1] - y[at - 1]) / (2.0 * cell), south = (y[at + w] - y[at - w]) / (2.0 * cell);
                // A little of the slope's light on the tops, and no two cells quite alike.
                double grain = (base[at] & TerrainSource.WATER) != 0 ? 1 : grain(key.minX() + i * cell, key.minZ() + j * cell);
                heights[j * n + i] = h;
                // (A textured top is as the game shows it: evenly lit, the grain is in the picture.)
                mats[j * n + i] = Materials.top(blocks[at]);
                // (A picture gets a little of it too, or hills look flat from above; in steps, so that alike still merge.)
                tops[j * n + i] = blocks[at] == 0 ? shade(base[at], (1 + RELIEF * (light(east, south) - 1)) * grain)
                        : (base[at] & TerrainSource.WATER) != 0 ? base[at] & 0xFFFFFF
                        : shade(base[at], Math.min(1.08, Math.round((1 + TEXTURED_RELIEF * (light(east, south) - 1)) * 24) / 24.0));
            }
        }
        sides(b, y, base, blocks, real, cell, cliff);
        tops(b, heights, tops, mats, cell <= TerrainSource.BLOCK_CELL ? corners(y, base) : null, cell);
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
        b.flag = TREE;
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
        if (real != null) max = Math.max(max, crowns(b, real, y, cell));
        b.flag = 0;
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

    /**
     * The sides to the east and to the south of every cell (those to the west and north belong to the cell over there),
     * alike ones in a row as one face.
     */
    private static void sides(Builder b, float[] y, int[] base, int[] blocks, RealChunks.Cover real, int cell, float cliff) {
        int n = TileKey.QUADS, w = TileGrid.WIDTH;
        for (int way = 0; way < 2; way++) {
            // Eastern faces run south along a line of cells, southern ones run east.
            int across = way == 0 ? 1 : w, along = way == 0 ? w : 1;
            for (int line = 0; line < n; line++) {
                for (int from = 0, to; from < n; from = to) {
                    int at = w + 1 + line * across + from * along;
                    float h = y[at], o = y[at + across];
                    to = from + 1;
                    if (h == o) continue;
                    int owner = o < h ? at : at + across;
                    boolean as = real != null && real.real[owner];
                    for (; to < n; to++) {
                        int next = w + 1 + line * across + to * along;
                        int own = o < h ? next : next + across;
                        if (y[next] != h || y[next + across] != o || base[own] != base[owner] || blocks[own] != blocks[owner]
                                || (real != null && real.real[own]) != as) break;
                    }
                    float edge = (line + 1) * cell, a = from * cell, c = to * cell;
                    // (A tall wall of something without a picture is rock in worked-out land; in real it is what it is.)
                    float rock = as ? Float.MAX_VALUE : cliff;
                    if (way == 0) b.side(edge, a, edge, c, h, o, base[owner], blocks[owner], rock, SIDE_X);
                    else b.side(a, edge, c, edge, h, o, base[owner], blocks[owner], rock, SIDE_Z);
                }
            }
        }
    }

    /**
     * For every cell how shut in each corner of its top is by higher cells beside it, as the game darkens its blocks:
     * two bits for each of the corners north-west, south-west, south-east, north-east.
     */
    private static int[] corners(float[] y, int[] base) {
        int n = TileKey.QUADS, w = TileGrid.WIDTH;
        int[] out = new int[n * n];
        int[] dx = {-1, -1, 1, 1}, dz = {-1, 1, 1, -1};
        for (int j = 0; j < n; j++) {
            for (int i = 0; i < n; i++) {
                int at = (j + 1) * w + i + 1;
                if ((base[at] & TerrainSource.WATER) != 0) continue;
                float h = y[at] + 0.5f;
                for (int c = 0; c < 4; c++) {
                    boolean a = y[at + dx[c]] > h, b = y[at + dz[c] * w] > h;
                    int shut = a && b ? 3 : (a ? 1 : 0) + (b ? 1 : 0) + (y[at + dz[c] * w + dx[c]] > h ? 1 : 0);
                    out[j * n + i] |= shut << c * 2;
                }
            }
        }
        return out;
    }

    /** The crowns and trunks of real chunks: a box for each cell, without the faces that the next one covers. */
    private static float crowns(Builder b, RealChunks.Cover c, float[] y, int cell) {
        int n = TileKey.QUADS, w = TileGrid.WIDTH;
        float max = -Float.MAX_VALUE;
        for (int j = 0; j < n; j++) {
            for (int i = 0; i < n; i++) {
                int at = (j + 1) * w + i + 1;
                float from = c.from[at], to = c.to[at];
                if (!c.real[at] || to <= y[at]) continue;
                max = Math.max(max, to);
                float x0 = i * cell, x1 = x0 + cell, z0 = j * cell, z1 = z0 + cell;
                int leaf = c.leaf[at] & 255, stem = c.stem[at] & 255, rgb = c.rgb[at];
                b.quad(x0, to, z0, x0, to, z1, x1, to, z1, x1, to, z0, rgb, leaf);
                if (from > y[at]) {
                    b.quad(x0, from, z0, x1, from, z0, x1, from, z1, x0, from, z1, shade(rgb, 0.5), leaf);
                    if (stem != Materials.NONE) b.box(x0, y[at], z0, x1, from, z1, 0xFFFFFF, stem, false);
                }
                if (!covered(c, at + 1, from, to)) b.wall(x1, z0, x1, z1, to, from, shade(rgb, 0.62), leaf);
                if (!covered(c, at - 1, from, to)) b.wall(x0, z1, x0, z0, to, from, shade(rgb, 0.62), leaf);
                if (!covered(c, at + w, from, to)) b.wall(x1, z1, x0, z1, to, from, shade(rgb, 0.8), leaf);
                if (!covered(c, at - w, from, to)) b.wall(x0, z0, x1, z0, to, from, shade(rgb, 0.8), leaf);
            }
        }
        return max;
    }

    private static boolean covered(RealChunks.Cover c, int at, float from, float to) {
        return c.real[at] && c.to[at] > c.from[at] && c.from[at] <= from && c.to[at] >= to;
    }

    /** The tops, those alike and beside each other as one: open water is then a few faces instead of hundreds. */
    private static void tops(Builder b, float[] y, int[] rgb, int[] mat, int[] shut, int cell) {
        int n = TileKey.QUADS;
        boolean[] done = new boolean[n * n];
        for (int j = 0; j < n; j++) {
            for (int i = 0; i < n; i++) {
                int at = j * n + i;
                if (done[at]) continue;
                float h = y[at];
                int colour = rgb[at], block = mat[at], wide = 1, deep = 1;
                if (shut != null && shut[at] != 0) {
                    // (Shaded in its corners: a face of its own.)
                    float x0 = i * cell, x1 = x0 + cell, z0 = j * cell, z1 = z0 + cell;
                    int c = shut[at];
                    b.shaded(x0, h, z0, x0, h, z1, x1, h, z1, x1, h, z0, corner(colour, c), corner(colour, c >> 2),
                            corner(colour, c >> 4), corner(colour, c >> 6), block);
                    done[at] = true;
                    continue;
                }
                while (i + wide < n && !done[at + wide] && (shut == null || shut[at + wide] == 0) && y[at + wide] == h && rgb[at + wide] == colour && mat[at + wide] == block) wide++;
                grow:
                for (; j + deep < n; deep++) {
                    for (int k = 0; k < wide; k++) {
                        int under = at + deep * n + k;
                        if (done[under] || shut != null && shut[under] != 0 || y[under] != h || rgb[under] != colour || mat[under] != block) break grow;
                    }
                }
                for (int d = 0; d < deep; d++) java.util.Arrays.fill(done, at + d * n, at + d * n + wide, true);
                float x0 = i * cell, x1 = (i + wide) * cell, z0 = j * cell, z1 = (j + deep) * cell;
                b.quad(x0, h, z0, x0, h, z1, x1, h, z1, x1, h, z0, colour, block);
            }
        }
    }

    private static int corner(int colour, int shut) {
        return shade(colour, 1 - SHUT * (shut & 3));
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
            // (The side of grass is earth with a fringe in the colour of the biome: the shader gets that colour unlit
            // and lights the two by the way the side is turned.)
            boolean foot = cut <= low;
            if (side == Materials.GRASS_SIDE) {
                wall(x0, z0, x1, z1, high, cut, colour & 0xFFFFFF, light == SIDE_X ? Materials.GRASS_SIDE : Materials.GRASS_SIDE_Z);
            } else if (foot) {
                footed(x0, z0, x1, z1, high, cut, shade(upper, light), side);
            } else {
                wall(x0, z0, x1, z1, high, cut, shade(upper, light), side);
            }
            if (cut > low) {
                int under = Materials.under(block);
                footed(x0, z0, x1, z1, cut, low, shade(under >= Materials.OAK_LEAVES ? colour & 0xFFFFFF : 0xFFFFFF, light), under);
            }
        }

        /** A wall that stands on the ground: darker at its foot. */
        private void footed(float x0, float z0, float x1, float z1, float from, float to, int colour, int block) {
            int dim = shade(colour, FOOT);
            shaded(x0, from, z0, x0, to, z0, x1, to, z1, x1, from, z1, colour, dim, dim, colour, block);
        }

        private void wall(float x0, float z0, float x1, float z1, float from, float to, int colour, int block) {
            quad(x0, from, z0, x0, to, z0, x1, to, z1, x1, from, z1, colour, block);
        }

        void quad(float ax, float ay, float az, float bx, float by, float bz, float cx, float cy, float cz,
                  float dx, float dy, float dz, int colour, int block) {
            shaded(ax, ay, az, bx, by, bz, cx, cy, cz, dx, dy, dz, colour, colour, colour, colour, block);
        }

        /** A quad with a colour at each corner. */
        void shaded(float ax, float ay, float az, float bx, float by, float bz, float cx, float cy, float cz,
                    float dx, float dy, float dz, int a, int b, int c, int d, int block) {
            if (at + 4 > rgb.length) {
                pos = java.util.Arrays.copyOf(pos, pos.length * 2);
                rgb = java.util.Arrays.copyOf(rgb, rgb.length * 2);
                mat = java.util.Arrays.copyOf(mat, mat.length * 2);
            }
            add(ax, ay, az, a, block);
            add(bx, by, bz, b, block);
            add(cx, cy, cz, c, block);
            add(dx, dy, dz, d, block);
        }

        /**
         * A tree seen from afar: a short trunk and a crown stepped out of whole blocks, after the outline of the real
         * one, pointed or broad, in place of the square column it was. Returns the height of its top.
         */
        float outline(float[] crown, int x, int y, int z, int colour, int cell, int tree) {
            // (Where trees stand farther apart than in a wood, each takes more room, so that the wood stays closed.)
            int r = Math.max(1, Math.round(crown[2] * (cell > 4 ? 1.3f : 1f) - 0.5f));
            int from = y + (int) crown[0], to = y + Math.max((int) crown[1], (int) crown[0] + 3), high = to - from;
            boolean pointed = crown[3] > 0;
            int log = pointed ? Materials.SPRUCE_LOG : Materials.OAK_LOG;
            // (Down into the ground: between far points the ground may lie lower than the foot.)
            float deep = y - cell / 2f;
            box(x, deep, z, x + 1, from, z + 1, 0xFFFFFF, log, false);
            int leaf = pointed ? Materials.SPRUCE_LEAVES : Materials.OAK_LEAVES;
            // (No two quite alike.)
            colour = shade(colour, 0.86 + 0.14 * ((tree * 0x9E3779B1 >>> 24) / 255.0));
            // Three tiers one over another: how high each ends, and how far it reaches from the trunk.
            int one = from + Math.max(1, Math.round(high * (pointed ? 0.4f : 0.3f)));
            int two = Math.max(one + 1, from + Math.round(high * (pointed ? 0.72f : 0.75f)));
            int[] ends = {one, two, Math.max(two + 1, to)};
            int[] reach = pointed ? new int[] {r, Math.max(1, r * 2 / 3), Math.max(0, r / 3)}
                    : new int[] {Math.max(1, r * 3 / 4), r, Math.max(0, r / 2)};
            int low = from;
            for (int i = 0; i < 3; i++) {
                int w = reach[i];
                box(x - w, low, z - w, x + 1 + w, ends[i], z + 1 + w, colour, leaf, true);
                low = ends[i];
            }
            return low;
        }

        /** The four sides of a box, and its top and underside when closed; lit as blocks are. */
        private void box(float x0, float y0, float z0, float x1, float y1, float z1, int colour, int block, boolean closed) {
            wall(x1, z0, x1, z1, y1, y0, shade(colour, 0.62), block);
            wall(x0, z1, x0, z0, y1, y0, shade(colour, 0.62), block);
            wall(x1, z1, x0, z1, y1, y0, shade(colour, 0.8), block);
            wall(x0, z0, x1, z0, y1, y0, shade(colour, 0.8), block);
            if (!closed) return;
            quad(x0, y1, z0, x0, y1, z1, x1, y1, z1, x1, y1, z0, colour, block);
            quad(x0, y0, z0, x1, y0, z0, x1, y0, z1, x0, y0, z1, shade(colour, 0.5), block);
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

        /** Added to the material of what is put in now. */
        int flag;

        private void add(float x, float y, float z, int colour, int block) {
            pos[at * 3] = x;
            pos[at * 3 + 1] = y;
            pos[at * 3 + 2] = z;
            mat[at] = (byte) (block | flag);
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
