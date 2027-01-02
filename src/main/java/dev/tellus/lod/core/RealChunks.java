package dev.tellus.lod.core;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.zip.Deflater;
import java.util.zip.DeflaterOutputStream;
import java.util.zip.InflaterInputStream;

/**
 * What the chunks the player has had really look like from above: the ground, and over it at most one layer of crown
 * with its trunk. Laid over the worked-out squares, so woods stand where they stand and what was built is seen.
 * Kept in files of {@link #REGION} x {@link #REGION} chunks. Safe for several threads.
 */
public final class RealChunks {
    /** Points farther apart than this take no real chunks: a column of one block would stand for far too much. */
    public static final int MOST_CELL = 8;
    static final int REGION = 32;
    private static final int MOST_LOADED = 48, FORMAT = 2;

    /**
     * One chunk, column by column (z * 16 + x). {@code y}: the face on top of the ground; {@code rgb} and {@code mat}
     * as of {@link TileGrid}. A crown from {@code from} to {@code to} where the two differ, of {@code leaf} in
     * {@code leafRgb}; under it a trunk of {@code stem}, or none. {@code plant} grows on the ground. Not changed once given to {@link #put}.
     */
    public record Chunk(short[] y, int[] rgb, short[] mat, short[] from, short[] to, int[] leafRgb, byte[] leaf, byte[] stem, byte[] plant) {
        public static Chunk empty() {
            return new Chunk(new short[256], new int[256], new short[256], new short[256], new short[256], new int[256],
                    new byte[256], new byte[256], new byte[256]);
        }

        boolean same(Chunk o) {
            return Arrays.equals(y, o.y) && Arrays.equals(rgb, o.rgb) && Arrays.equals(mat, o.mat) && Arrays.equals(from, o.from)
                    && Arrays.equals(to, o.to) && Arrays.equals(leafRgb, o.leafRgb) && Arrays.equals(leaf, o.leaf)
                    && Arrays.equals(stem, o.stem) && Arrays.equals(plant, o.plant);
        }
    }

    /** Over the points of a grid (as of {@link TileGrid}): which are real, and what stands over their ground. */
    public static final class Cover {
        public final boolean[] real = new boolean[TileGrid.WIDTH * TileGrid.WIDTH];
        public final short[] from = new short[real.length], to = new short[real.length];
        public final int[] rgb = new int[real.length];
        public final byte[] leaf = new byte[real.length], stem = new byte[real.length];
    }

    private static final class Region {
        final Chunk[] chunks = new Chunk[REGION * REGION];
        volatile boolean dirty;
        volatile long used;
    }

    /** Null when nothing is kept on disk. */
    private final Path dir;
    private final Map<Long, Region> regions = new ConcurrentHashMap<>();
    private final AtomicLong clock = new AtomicLong();

    public RealChunks(Path dir) throws IOException {
        this.dir = dir;
        if (dir != null) Files.createDirectories(dir);
    }

    private static long id(int x, int z) {
        return (long) x << 32 | z & 0xFFFFFFFFL;
    }

    private Region region(int chunkX, int chunkZ) {
        int x = Math.floorDiv(chunkX, REGION), z = Math.floorDiv(chunkZ, REGION);
        Region r = regions.computeIfAbsent(id(x, z), k -> load(x, z));
        r.used = clock.incrementAndGet();
        return r;
    }

    private static int index(int chunkX, int chunkZ) {
        return Math.floorMod(chunkZ, REGION) * REGION + Math.floorMod(chunkX, REGION);
    }

    public Chunk get(int chunkX, int chunkZ) {
        Region r = region(chunkX, chunkZ);
        synchronized (r) {
            return r.chunks[index(chunkX, chunkZ)];
        }
    }

    /** True when this is news: the squares that show the chunk are then to be made again. */
    public boolean put(int chunkX, int chunkZ, Chunk chunk) {
        Region r = region(chunkX, chunkZ);
        synchronized (r) {
            Chunk before = r.chunks[index(chunkX, chunkZ)];
            if (before != null && before.same(chunk)) return false;
            r.chunks[index(chunkX, chunkZ)] = chunk;
            r.dirty = true;
            return true;
        }
    }

    /**
     * Puts the real chunks over a square: heights, colours and materials of their points, and takes away the trees
     * that were only worked out for them. Null where the square has none.
     */
    public Cover apply(TileKey key, TileGrid grid) {
        int cell = key.cell(), w = TileGrid.WIDTH;
        if (cell > MOST_CELL) return null;
        Cover cover = null;
        Area area = new Area();
        for (int j = 0; j < w; j++) {
            for (int i = 0; i < w; i++) {
                int x = key.minX() + (i - 1) * cell, z = key.minZ() + (j - 1) * cell;
                Chunk c = get(x >> 4, z >> 4);
                if (c == null) continue;
                if (cover == null) cover = new Cover();
                int at = j * w + i;
                cover.real[at] = true;
                if (cell == 1) column(c, (z & 15) * 16 + (x & 15), grid, cover, at);
                else area.take(x, z, cell, grid, cover, at);
            }
        }
        TileGrid.Trees trees = grid.trees();
        int kept = 0, each = TileGrid.Trees.EACH;
        for (int t = 0; t < trees.count; t++) {
            int x = key.minX() + trees.at[t * each], z = key.minZ() + trees.at[t * each + 1];
            if (get(x >> 4, z >> 4) != null) continue;
            System.arraycopy(trees.at, t * each, trees.at, kept++ * each, each);
        }
        trees.count = kept;
        return cover;
    }

    private static void column(Chunk c, int in, TileGrid grid, Cover cover, int at) {
        grid.y()[at] = c.y[in];
        grid.rgb()[at] = c.rgb[in];
        grid.mat()[at] = Materials.planted(c.mat[in] & 0xFFFF, c.plant[in]);
        cover.from[at] = c.from[in];
        cover.to[at] = c.to[in];
        cover.rgb[at] = c.leafRgb[in];
        cover.leaf[at] = c.leaf[in];
        cover.stem[at] = c.stem[in];
    }

    /**
     * What a cell of several blocks shows: the ground that most of it is, in the mean colour of that, and a crown where
     * at least half of it is under one. A single column of it would be noise: a lone stone in a meadow, a hole in a wood.
     */
    private final class Area {
        /** Of a cell of up to this many blocks each way every one is looked at, of a wider one every second. */
        private static final int ALL = 4, MOST = ALL * ALL;
        private final Chunk[] chunk = new Chunk[MOST];
        private final int[] in = new int[MOST];
        // (Samples side by side are mostly of one chunk: it is asked for once.)
        private int lastX = Integer.MIN_VALUE, lastZ;
        private Chunk last;

        void take(int x0, int z0, int cell, TileGrid grid, Cover cover, int at) {
            int step = cell <= ALL ? 1 : cell / ALL, n = 0;
            for (int z = z0; z < z0 + cell; z += step) {
                for (int x = x0; x < x0 + cell; x += step) {
                    if (x >> 4 != lastX || z >> 4 != lastZ) {
                        lastX = x >> 4;
                        lastZ = z >> 4;
                        last = get(lastX, lastZ);
                    }
                    Chunk c = last;
                    if (c == null) continue;
                    chunk[n] = c;
                    in[n++] = (z & 15) * 16 + (x & 15);
                }
            }
            int best = 0, most = 0, crowned = 0;
            for (int k = 0; k < n; k++) {
                if (chunk[k].to[in[k]] > chunk[k].from[in[k]]) crowned++;
                int same = 0;
                for (int o = 0; o < n; o++) if (chunk[o].mat[in[o]] == chunk[k].mat[in[k]]) same++;
                if (same > most) {
                    most = same;
                    best = k;
                }
            }
            column(chunk[best], in[best], grid, cover, at);
            short mat = chunk[best].mat[in[best]];
            int r = 0, g = 0, b = 0, high = 0;
            for (int k = 0; k < n; k++) {
                if (chunk[k].mat[in[k]] != mat) continue;
                int c = chunk[k].rgb[in[k]];
                r += c >> 16 & 255;
                g += c >> 8 & 255;
                b += c & 255;
                high += chunk[k].y[in[k]];
            }
            grid.rgb()[at] = chunk[best].rgb[in[best]] & TerrainSource.WATER | r / most << 16 | g / most << 8 | b / most;
            grid.y()[at] = Math.round((float) high / most);
            // (The plant stays that of the first column of the cell, as often as plants are.)
            grid.mat()[at] = Materials.planted(mat & 0xFFFF, chunk[0].plant[in[0]]);
            cover.from[at] = cover.to[at] = 0;
            if (crowned * 2 < n) return;
            int from = 0, to = 0, lr = 0, lg = 0, lb = 0, first = -1;
            for (int k = 0; k < n; k++) {
                Chunk c = chunk[k];
                int i = in[k];
                if (c.to[i] <= c.from[i]) continue;
                if (first < 0) first = k;
                from += c.from[i];
                to += c.to[i];
                lr += c.leafRgb[i] >> 16 & 255;
                lg += c.leafRgb[i] >> 8 & 255;
                lb += c.leafRgb[i] & 255;
            }
            cover.from[at] = (short) Math.round((float) from / crowned);
            cover.to[at] = (short) Math.round((float) to / crowned);
            cover.rgb[at] = lr / crowned << 16 | lg / crowned << 8 | lb / crowned;
            cover.leaf[at] = chunk[first].leaf[in[first]];
            cover.stem[at] = chunk[first].stem[in[first]];
        }
    }

    /** Writes what changed, and lets go of what was not asked for the longest. */
    public synchronized void save() throws IOException {
        for (Map.Entry<Long, Region> e : regions.entrySet()) write(e.getKey(), e.getValue());
        if (dir == null || regions.size() <= MOST_LOADED) return;
        List<Map.Entry<Long, Region>> old = new ArrayList<>(regions.entrySet());
        old.sort(Comparator.comparingLong(e -> e.getValue().used));
        for (Map.Entry<Long, Region> e : old.subList(0, old.size() - MOST_LOADED)) {
            if (!e.getValue().dirty) regions.remove(e.getKey(), e.getValue());
        }
    }

    private Path file(int x, int z) {
        return dir.resolve("r." + x + "." + z + ".chunks");
    }

    private Region load(int x, int z) {
        Region r = new Region();
        if (dir == null || !Files.isRegularFile(file(x, z))) return r;
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(
                new InflaterInputStream(Files.newInputStream(file(x, z)))))) {
            int format = in.readInt();
            if (format < 1 || format > FORMAT) return r;
            for (int i; (i = in.readShort()) >= 0; ) {
                Chunk c = Chunk.empty();
                for (int k = 0; k < 256; k++) c.y[k] = in.readShort();
                for (int k = 0; k < 256; k++) c.rgb[k] = in.readInt();
                for (int k = 0; k < 256; k++) c.mat[k] = in.readShort();
                for (int k = 0; k < 256; k++) c.from[k] = in.readShort();
                for (int k = 0; k < 256; k++) c.to[k] = in.readShort();
                for (int k = 0; k < 256; k++) c.leafRgb[k] = in.readInt();
                in.readFully(c.leaf);
                in.readFully(c.stem);
                if (format > 1) in.readFully(c.plant); // (the first files had none)
                r.chunks[i] = c;
            }
        } catch (IOException | IndexOutOfBoundsException e) {
            // A broken file is as none: the chunks are remembered again when they are next there.
        }
        return r;
    }

    private void write(long id, Region r) throws IOException {
        if (dir == null || !r.dirty) return;
        Chunk[] chunks;
        synchronized (r) {
            r.dirty = false;
            chunks = r.chunks.clone();
        }
        Path to = file((int) (id >> 32), (int) id), temp = Files.createTempFile(dir, "part", ".tmp");
        Deflater deflater = new Deflater(Deflater.BEST_SPEED);
        try {
            try (DataOutputStream out = new DataOutputStream(new BufferedOutputStream(
                    new DeflaterOutputStream(Files.newOutputStream(temp), deflater)))) {
                out.writeInt(FORMAT);
                for (int i = 0; i < chunks.length; i++) {
                    Chunk c = chunks[i];
                    if (c == null) continue;
                    out.writeShort(i);
                    for (short v : c.y) out.writeShort(v);
                    for (int v : c.rgb) out.writeInt(v);
                    for (short v : c.mat) out.writeShort(v);
                    for (short v : c.from) out.writeShort(v);
                    for (short v : c.to) out.writeShort(v);
                    for (int v : c.leafRgb) out.writeInt(v);
                    out.write(c.leaf);
                    out.write(c.stem);
                    out.write(c.plant);
                }
                out.writeShort(-1);
            }
            Files.move(temp, to, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            deflater.end();
            Files.deleteIfExists(temp);
        }
    }
}
