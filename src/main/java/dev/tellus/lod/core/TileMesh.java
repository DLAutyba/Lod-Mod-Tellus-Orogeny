package dev.tellus.lod.core;

/**
 * The faces of one square, made away from the render thread: a column for every cell, as the game's own land is built
 * of blocks, with flat tops and upright sides. Quads of four vertices, x and z from the square's corner, y as in the
 * world. Skirts hang from the four edges, so no crack shows between squares of different detail.
 *
 * <p>The faces lie sorted by the way they look: group g is the vertices from {@code starts[g]} to {@code starts[g + 1]}.
 * The first six are those of {@link TreeFaces}, the next six the same of trees, the last what is seen from both sides.
 * {@code edges[g]} is the face of the group that is the first to be seen as one comes from behind it.
 */
public record TileMesh(float[] pos, int[] rgb, byte[] mat, float minY, float maxY, float[] floors, int[] starts, float[] edges) {
    public static final int GROUPS = 13, TREES = 6, BOTH = 12;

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
    /** Up to this the corners of tops are shaded, and the highest block of a side is told from those under it. */
    private static final int SHADED_CELL = 4;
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
        b.fine = cell <= SHADED_CELL;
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
                mats[j * n + i] = blocks[at] == 0 && (base[at] & TerrainSource.WATER) != 0 ? Materials.PLAIN_WATER : Materials.top(blocks[at]);
                // (A picture gets a little of it too, or hills look flat from above; in steps, so that alike still merge.)
                tops[j * n + i] = blocks[at] == 0 ? shade(base[at], (1 + RELIEF * (light(east, south) - 1)) * grain)
                        : (base[at] & TerrainSource.WATER) != 0 ? base[at] & 0xFFFFFF
                        : shade(base[at], Math.min(1.08, Math.round((1 + TEXTURED_RELIEF * (light(east, south) - 1)) * 24) / 24.0));
            }
        }
        sides(b, y, base, blocks, real, cell, cliff);
        tops(b, heights, tops, mats, cell <= SHADED_CELL ? corners(y, base) : null, cell);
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
                max = Math.max(max, b.tree(source.treeFaces(tree, cell > 1), x, foot, z, colour));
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
        // Along each edge, turned outward; what is alike in a row hangs as one.
        for (int edge = 0; edge < 4; edge++) {
            int first = edge == 0 ? w + 1 : edge == 1 ? n * w + 1 : edge == 2 ? w + 1 : w + n, along = edge < 2 ? 1 : w;
            for (int from = 0, to; from < n; from = to) {
                int at = first + from * along;
                for (to = from + 1; to < n; to++) {
                    int next = first + to * along;
                    if (y[next] != y[at] || base[next] != base[at] || blocks[next] != blocks[at]) break;
                }
                float lo = from * cell, hi = to * cell;
                switch (edge) {
                    case 0 -> b.skirt(lo, 0, hi, 0, y[at], depth, base[at], blocks[at], SIDE_Z);
                    case 1 -> b.skirt(hi, far, lo, far, y[at], depth, base[at], blocks[at], SIDE_Z);
                    case 2 -> b.skirt(0, hi, 0, lo, y[at], depth, base[at], blocks[at], SIDE_X);
                    default -> b.skirt(far, lo, far, hi, y[at], depth, base[at], blocks[at], SIDE_X);
                }
            }
        }
        return b.finish(min - depth, max, floors);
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
                    // (Its ends in the order that tells which way it looks: see Builder.way.)
                    if (way == 0 == h < o) {
                        float t = a;
                        a = c;
                        c = t;
                    }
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

    /** The crowns and trunks of real chunks: boxes without the faces that the next one covers, alike ones in a row as one. */
    private static float crowns(Builder b, RealChunks.Cover c, float[] y, int cell) {
        int n = TileKey.QUADS, w = TileGrid.WIDTH;
        float max = -Float.MAX_VALUE;
        for (int way = 0; way < 6; way++) {
            boolean side = way >= TreeFaces.EAST, turned = way == TreeFaces.EAST || way == TreeFaces.WEST;
            int next = way == TreeFaces.EAST ? 1 : way == TreeFaces.WEST ? -1 : way == TreeFaces.SOUTH ? w : -w;
            int along = turned ? w : 1, across = turned ? 1 : w;
            for (int line = 0; line < n; line++) {
                for (int from = 0, to; from < n; from = to) {
                    int at = w + 1 + line * across + from * along;
                    to = from + 1;
                    if (!crowned(c, y, at) || (side ? covered(c, at + next, c.from[at], c.to[at])
                            : way == TreeFaces.DOWN && c.from[at] <= y[at])) continue;
                    for (; to < n; to++) {
                        int o = w + 1 + line * across + to * along;
                        if (!crowned(c, y, o) || c.from[o] != c.from[at] || c.to[o] != c.to[at] || c.leaf[o] != c.leaf[at]
                                || c.rgb[o] != c.rgb[at] || (side ? covered(c, o + next, c.from[o], c.to[o])
                                : way == TreeFaces.DOWN && c.from[o] <= y[o])) break;
                    }
                    float low = c.from[at], high = c.to[at], a = from * cell, e = to * cell, l = line * cell, r = l + cell;
                    int leaf = c.leaf[at] & 255, rgb = c.rgb[at];
                    max = Math.max(max, high);
                    switch (way) {
                        case TreeFaces.UP -> b.quad(a, high, l, a, high, r, e, high, r, e, high, l, rgb, leaf);
                        case TreeFaces.DOWN -> b.quad(a, low, l, e, low, l, e, low, r, a, low, r, shade(rgb, 0.5), leaf);
                        case TreeFaces.EAST -> b.wall(r, a, r, e, high, low, shade(rgb, 0.62), leaf);
                        case TreeFaces.WEST -> b.wall(l, e, l, a, high, low, shade(rgb, 0.62), leaf);
                        case TreeFaces.SOUTH -> b.wall(e, r, a, r, high, low, shade(rgb, 0.8), leaf);
                        default -> b.wall(a, l, e, l, high, low, shade(rgb, 0.8), leaf);
                    }
                }
            }
        }
        for (int j = 0; j < n; j++) {
            for (int i = 0; i < n; i++) {
                int at = (j + 1) * w + i + 1, stem = c.stem[at] & 255;
                if (stem == Materials.NONE || !crowned(c, y, at) || c.from[at] <= y[at]) continue;
                b.box(i * cell, y[at], j * cell, (i + 1) * cell, c.from[at], (j + 1) * cell, 0xFFFFFF, stem, false);
            }
        }
        return max;
    }

    private static boolean crowned(RealChunks.Cover c, float[] y, int at) {
        return c.real[at] && c.to[at] > y[at];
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
        private byte[] mat = new byte[8192], ways = new byte[2048];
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
            // (Far off that one block is less than a pixel: the side is all of one, of what most of it is.)
            if (!fine) cut = high - low < 2 ? low : high;
            int tint = Materials.top(block) == Materials.under(block) ? colour & 0xFFFFFF : 0xFFFFFF;
            int upper = Materials.top(block) == Materials.WATER || Materials.top(block) >= Materials.OAK_LEAVES ? colour & 0xFFFFFF : tint;
            int side = Materials.side(block);
            // (The side of grass is earth with a fringe in the colour of the biome: the shader gets that colour unlit
            // and lights the two by the way the side is turned.)
            boolean foot = cut <= low;
            if (cut >= high) {
                // (Nothing of the top is seen.)
            } else if (side == Materials.GRASS_SIDE) {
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
                ways = java.util.Arrays.copyOf(ways, ways.length * 2);
            }
            int way = way(ax, ay, az, bx, by, dx, dz);
            ways[at / 4] = (byte) (way < BOTH && flag != 0 ? way + TREES : way);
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
            boolean tiny = cell > 4; // (some pixels high: two tiers do, and no trunk)
            if (!tiny) box(x, deep, z, x + 1, from, z + 1, 0xFFFFFF, log, false);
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
            for (int i = tiny ? 1 : 0; i < 3; i++) {
                int w = reach[i], high0 = ends[i];
                float x0 = x - w, x1 = x + 1 + w, z0 = z - w, z1 = z + 1 + w;
                box(x0, low, z0, x1, high0, z1, colour, leaf, false);
                quad(x0, high0, z0, x0, high0, z1, x1, high0, z1, x1, high0, z0, colour, leaf);
                // (Undersides only where one can look under: not where a tier stands on another.)
                if (i == 0) quad(x0, low, z0, x1, low, z0, x1, low, z1, x0, low, z1, shade(colour, 0.5), leaf);
                low = high0;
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
         * A tree with its foot on the block at x, y, z, by its faces (of {@link TreeFaces}). Returns the height of its
         * top.
         */
        float tree(int[] faces, int x, int y, int z, int colour) {
            float top = y;
            for (int i = 0; i < faces.length; i += TreeFaces.EACH) {
                float x0 = x + faces[i + 1] / 16f, y0 = y + faces[i + 2] / 16f, z0 = z + faces[i + 3] / 16f;
                float x1 = x + faces[i + 4] / 16f, y1 = y + faces[i + 5] / 16f, z1 = z + faces[i + 6] / 16f;
                int material = faces[i + 7];
                // (Logs have the colours of their pictures; leaves are grey in them.)
                int c = material >= Materials.OAK_LOG || material == Materials.CHERRY_LEAVES ? 0xFFFFFF : colour;
                top = Math.max(top, y1);
                switch (faces[i]) {
                    case TreeFaces.UP -> quad(x0, y1, z0, x0, y1, z1, x1, y1, z1, x1, y1, z0, c, material);
                    case TreeFaces.DOWN -> quad(x0, y0, z0, x1, y0, z0, x1, y0, z1, x0, y0, z1, shade(c, 0.5), material);
                    case TreeFaces.EAST -> wall(x1, z0, x1, z1, y1, y0, shade(c, 0.62), material);
                    case TreeFaces.WEST -> wall(x0, z1, x0, z0, y1, y0, shade(c, 0.62), material);
                    case TreeFaces.SOUTH -> wall(x1, z1, x0, z1, y1, y0, shade(c, 0.8), material);
                    default -> wall(x0, z0, x1, z0, y1, y0, shade(c, 0.8), material);
                }
            }
            return top;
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

        /** Whether a single block is more than a pixel. */
        boolean fine;

        /** Added to the material of what is put in now. */
        int flag;

        private void add(float x, float y, float z, int colour, int block) {
            pos[at * 3] = x;
            pos[at * 3 + 1] = y;
            pos[at * 3 + 2] = z;
            mat[at] = (byte) (block | flag);
            rgb[at++] = colour;
        }

        /**
         * Which way a face looks, by the order of its corners: a top goes south first, an underside east; a wall seen
         * from the east runs south along its upper edge, from the south west, from the west north, from the north east.
         */
        private static int way(float ax, float ay, float az, float bx, float by, float dx, float dz) {
            if (ay == by) return ax == bx ? TreeFaces.UP : TreeFaces.DOWN;
            if (ax != dx && az != dz) return BOTH;
            if (ax == dx) return dz > az ? TreeFaces.EAST : TreeFaces.WEST;
            return dx < ax ? TreeFaces.SOUTH : TreeFaces.NORTH;
        }

        /** The faces sorted by the way they look. */
        TileMesh finish(float low, float high, float[] floors) {
            int[] starts = new int[GROUPS + 1];
            for (int q = 0; q < at / 4; q++) starts[ways[q] + 1] += 4;
            for (int g = 0; g < GROUPS; g++) starts[g + 1] += starts[g];
            float[] edges = new float[GROUPS], p = new float[at * 3];
            for (int g = 0; g < BOTH; g++) edges[g] = g % 2 == 0 ? Float.MAX_VALUE : -Float.MAX_VALUE;
            int[] next = starts.clone(), c = new int[at];
            byte[] m = new byte[at];
            for (int q = 0; q < at / 4; q++) {
                int g = ways[q], to = next[g];
                next[g] += 4;
                System.arraycopy(pos, q * 12, p, to * 3, 12);
                System.arraycopy(rgb, q * 4, c, to, 4);
                System.arraycopy(mat, q * 4, m, to, 4);
                if (g == BOTH) continue;
                float edge = pos[q * 12 + (g % 6 < 2 ? 1 : g % 6 < 4 ? 0 : 2)];
                edges[g] = g % 2 == 0 ? Math.min(edges[g], edge) : Math.max(edges[g], edge);
            }
            return new TileMesh(p, c, m, low, high, floors, starts, edges);
        }
    }
}
