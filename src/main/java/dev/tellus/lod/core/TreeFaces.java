package dev.tellus.lod.core;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * The faces of a tree given block by block (as {@link TerrainSource.Reader#tree}): only those no other block covers, and
 * of those the ones that lie side by side in one plane as one. A picture repeats over a large face as over small ones,
 * so it looks the same and takes a fraction of the vertices.
 */
public final class TreeFaces {
    /** To a face: which way it looks, its least corner and its greatest in sixteenths of a block, its material. */
    public static final int EACH = 8;
    public static final int UP = 0, DOWN = 1, EAST = 2, WEST = 3, SOUTH = 4, NORTH = 5;

    private TreeFaces() {}

    public static int[] of(int[] blocks) {
        int each = TerrainSource.TREE_BLOCK;
        Set<Integer> whole = new HashSet<>();
        for (int i = 0; i < blocks.length; i += each) {
            if (blocks[i + 4] == 0) whole.add(spot(blocks[i], blocks[i + 1], blocks[i + 2]));
        }
        List<int[]> faces = new ArrayList<>();
        for (int i = 0; i < blocks.length; i += each) {
            int x = blocks[i], y = blocks[i + 1], z = blocks[i + 2], material = blocks[i + 3], in = blocks[i + 4];
            int x0 = x * 16 + in, x1 = x * 16 + 16 - in, y0 = y * 16, y1 = y * 16 + 16, z0 = z * 16 + in, z1 = z * 16 + 16 - in;
            boolean open = in > 0;
            if (open || !whole.contains(spot(x, y + 1, z))) faces.add(new int[] {UP, x0, y1, z0, x1, y1, z1, material});
            if (open || !whole.contains(spot(x, y - 1, z))) faces.add(new int[] {DOWN, x0, y0, z0, x1, y0, z1, material});
            if (open || !whole.contains(spot(x + 1, y, z))) faces.add(new int[] {EAST, x1, y0, z0, x1, y1, z1, material});
            if (open || !whole.contains(spot(x - 1, y, z))) faces.add(new int[] {WEST, x0, y0, z0, x0, y1, z1, material});
            if (open || !whole.contains(spot(x, y, z + 1))) faces.add(new int[] {SOUTH, x0, y0, z1, x1, y1, z1, material});
            if (open || !whole.contains(spot(x, y, z - 1))) faces.add(new int[] {NORTH, x0, y0, z0, x1, y1, z0, material});
        }
        // Joined along one of its two directions, then along the other.
        for (int pass = 0; pass < 2; pass++) faces = join(faces, pass);
        int[] out = new int[faces.size() * EACH];
        for (int i = 0; i < faces.size(); i++) System.arraycopy(faces.get(i), 0, out, i * EACH, EACH);
        return out;
    }

    /**
     * The same tree of cubes of two blocks, for where the ground is of such cells too: a cube where a good part of its
     * eight blocks are leaves, and the trunk as it is up to the crown.
     */
    public static int[] coarse(int[] blocks) {
        int each = TerrainSource.TREE_BLOCK;
        java.util.Map<Integer, int[]> cubes = new java.util.TreeMap<>(); // (how many, of which)
        int lowest = Integer.MAX_VALUE;
        for (int i = 0; i < blocks.length; i += each) {
            if (blocks[i + 3] >= Materials.OAK_LOG) continue;
            int[] c = cubes.computeIfAbsent(spot(blocks[i] >> 1, blocks[i + 1] >> 1, blocks[i + 2] >> 1), k -> new int[2]);
            c[0]++;
            c[1] = blocks[i + 3];
        }
        List<Integer> out = new ArrayList<>();
        for (int need = 3; out.isEmpty() && need > 0; need--) { // (a thin crown is not lost)
            for (var e : cubes.entrySet()) {
                if (e.getValue()[0] < need) continue;
                int k = e.getKey(), y = (k >> 8 & 255) - 64;
                lowest = Math.min(lowest, y * 2);
                out.addAll(List.of((k >> 16) - 64, y, (k & 255) - 64, e.getValue()[1], 0));
            }
        }
        int[] crown = of(out.stream().mapToInt(Integer::intValue).toArray());
        for (int i = 0; i < crown.length; i += EACH) for (int k = 1; k < 7; k++) crown[i + k] *= 2;
        out.clear();
        for (int i = 0; i < blocks.length; i += each) {
            // (Boughs inside the crown are not seen; without a crown all is trunk.)
            if (blocks[i + 3] < Materials.OAK_LOG || blocks[i + 1] >= lowest) continue;
            for (int k = 0; k < each; k++) out.add(blocks[i + k]);
        }
        int[] trunk = of(out.stream().mapToInt(Integer::intValue).toArray());
        int[] both = java.util.Arrays.copyOf(crown, crown.length + trunk.length);
        System.arraycopy(trunk, 0, both, crown.length, trunk.length);
        return both;
    }

    /** The one of x, y, z (0..2) that faces of this way run along in this pass. */
    private static int axis(int way, int pass) {
        int first = way == EAST || way == WEST ? 1 : 0, second = way == UP || way == DOWN || way == EAST || way == WEST ? 2 : 1;
        return pass == 0 ? first : second;
    }

    private static List<int[]> join(List<int[]> faces, int pass) {
        // Those that could be joined stand together, in the order they lie in.
        Comparator<int[]> alike = (a, b) -> {
            int c = Integer.compare(a[0], b[0]);
            if (c == 0) c = Integer.compare(a[7], b[7]);
            int along = axis(a[0], pass);
            for (int k = 0; c == 0 && k < 3; k++) {
                if (k == along) continue;
                c = Integer.compare(a[1 + k], b[1 + k]);
                if (c == 0) c = Integer.compare(a[4 + k], b[4 + k]);
            }
            return c != 0 ? c : Integer.compare(a[1 + along], b[1 + along]);
        };
        faces.sort(alike);
        List<int[]> out = new ArrayList<>(faces.size());
        int[] last = null;
        for (int[] f : faces) {
            if (last != null && last[0] == f[0] && last[7] == f[7]) {
                int along = axis(f[0], pass), a = (along + 1) % 3, b = (along + 2) % 3;
                if (last[4 + along] == f[1 + along] && last[1 + a] == f[1 + a] && last[4 + a] == f[4 + a]
                        && last[1 + b] == f[1 + b] && last[4 + b] == f[4 + b]) {
                    last[4 + along] = f[4 + along];
                    continue;
                }
            }
            out.add(f);
            last = f;
        }
        return out;
    }

    private static int spot(int x, int y, int z) {
        return (x + 64) << 16 | (y + 64) << 8 | (z + 64);
    }
}
