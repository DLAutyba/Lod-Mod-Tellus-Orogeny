package dev.tellus.lod.client;

import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.VertexBuffer;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.tellus.lod.TellusLod;
import dev.tellus.lod.core.Materials;
import dev.tellus.lod.core.Selection;
import dev.tellus.lod.core.TerrainSource;
import dev.tellus.lod.core.TileCache;
import dev.tellus.lod.core.TileGrid;
import dev.tellus.lod.core.TileKey;
import dev.tellus.lod.core.TileMesh;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * The prepared squares of one world: made on worker threads, put on the graphics card on the render thread a few per
 * frame, and kept while memory allows. All methods are for the render thread.
 */
final class TileStore implements AutoCloseable {
    static final class Tile {
        final VertexBuffer buffer;
        final float minY, maxY;
        final long bytes;
        long used;
        /** A quick first picture, to be made again in full. */
        final boolean draft;
        /** See {@link TileMesh#floors}. */
        float[] floors;

        Tile(VertexBuffer buffer, float minY, float maxY, long bytes, boolean draft) {
            this.draft = draft;
            this.buffer = buffer;
            this.minY = minY;
            this.maxY = maxY;
            this.bytes = bytes;
        }
    }

    private record Built(TileKey key, TileMesh mesh, boolean draft) {}

    /** A square to make: as a draft when there is none yet, in full when there is a draft. */
    private record Job(TileKey key, boolean draft) {}

    /** No more than so many squares are begun for each millisecond allowed: a long frame is felt, a square a frame later is not. */
    private static final int UPLOADS_PER_MILLI = 11;
    /** Made squares that may wait for the video card; past this the threads rest, or they fill the memory. */
    private static final int MOST_WAITING = 128;
    private static final int BYTES_PER_VERTEX = 24;

    private final ArrayDeque<Job> queue = new ArrayDeque<>();
    private final Set<TileKey> failed = ConcurrentHashMap.newKeySet();
    private final int threads;
    private final Palette palette = new Palette();
    private final ThreadLocal<TerrainSource.Reader> readers;
    private final Map<TileKey, Tile> tiles = new HashMap<>();
    private final Set<TileKey> working = ConcurrentHashMap.newKeySet();
    /** On the video card since the last request: until the next one the queue may still ask for them. */
    private final List<TileKey> arrived = new ArrayList<>();
    private final ConcurrentLinkedQueue<Built> built = new ConcurrentLinkedQueue<>();
    private final ByteBufferBuilder scratch = new ByteBufferBuilder(1 << 17);
    private volatile boolean closed;
    /** Null when nothing is kept on disk. */
    private final TileCache cache;
    private final AtomicInteger read = new AtomicInteger();
    private final AtomicBoolean warned = new AtomicBoolean();
    private long bytes, made, dropped;
    private double buildMillis;

    TileStore(TerrainSource source, TileCache cache, int threads) {
        this.cache = cache;
        this.threads = threads;
        this.readers = ThreadLocal.withInitial(source::reader);
        for (int i = 0; i < threads; i++) {
            Thread t = new Thread(this::work, "Tellus LOD " + i);
            t.setDaemon(true);
            t.setPriority(Thread.MIN_PRIORITY);
            t.start();
        }
    }

    Tile get(TileKey key) {
        return tiles.get(key);
    }

    /** The size of one block texture on the sheet, for the shader. */
    float spriteWidth() {
        return palette.width;
    }

    float spriteHeight() {
        return palette.height;
    }

    Palette palette() {
        return palette;
    }

    boolean has(TileKey key) {
        return tiles.containsKey(key);
    }

    /**
     * Replaces what waits to be made by what is wanted now, the most urgent first. A thread that gets free takes the
     * first of it, so nothing that stopped being wanted is made, and what became urgent does not stand in line.
     */
    void request(List<Selection.Want> want) {
        want.sort(Comparator.comparingDouble(Selection.Want::urgency));
        synchronized (queue) {
            queue.clear();
            for (Selection.Want w : want) queue.add(new Job(w.key(), !tiles.containsKey(w.key())));
            arrived.forEach(working::remove);
            arrived.clear();
            queue.notifyAll();
        }
    }

    private Job take() throws InterruptedException {
        synchronized (queue) {
            while (!closed) {
                // (Woken by the next request, which the render thread makes every frame.)
                Job job = built.size() < MOST_WAITING ? queue.poll() : null;
                if (job == null) queue.wait();
                else if (!failed.contains(job.key()) && working.add(job.key())) return job;
            }
            return null;
        }
    }

    private void work() {
        try {
            for (Job job; (job = take()) != null; ) {
                TileKey key = job.key();
                try {
                    long start = System.nanoTime();
                    TileGrid grid = cache == null ? null : cache.load(key);
                    boolean draft = grid == null && job.draft();
                    if (grid != null) read.incrementAndGet();
                    else grid = sample(key, draft);
                    TileMesh mesh = TileMesh.build(key, grid, readers.get());
                    double millis = (System.nanoTime() - start) / 1e6;
                    synchronized (this) {
                        buildMillis = buildMillis == 0 ? millis : buildMillis * 0.95 + millis * 0.05;
                    }
                    built.add(new Built(key, mesh, draft));
                } catch (Throwable e) {
                    // (Not tried again: it would fail the same way every frame.)
                    failed.add(key);
                    working.remove(key);
                    TellusLod.LOGGER.error("Could not prepare {}", key, e);
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** Works a square out; only the full one is kept on disk. */
    private TileGrid sample(TileKey key, boolean draft) {
        TileGrid grid = TileGrid.sample(key, readers.get(), draft);
        if (cache != null && !draft) {
            try {
                cache.save(key, grid);
            } catch (IOException e) {
                if (warned.compareAndSet(false, true)) TellusLod.LOGGER.warn("Far terrain cannot be kept on disk", e);
            }
        }
        return grid;
    }

    void upload(long frame, int millis) {
        long start = System.nanoTime();
        for (int i = 0; i < millis * UPLOADS_PER_MILLI && System.nanoTime() - start < millis * 1_000_000L; i++) {
            Built b = built.poll();
            if (b == null) break;
            TileMesh m = b.mesh();
            BufferBuilder builder = new BufferBuilder(scratch, VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_TEX_COLOR);
            float[] p = m.pos();
            for (int v = 0; v < m.vertices(); v++) {
                int material = m.mat()[v] & 127;
                boolean tree = (m.mat()[v] & TileMesh.TREE) != 0;
                builder.addVertex(p[v * 3], p[v * 3 + 1], p[v * 3 + 2])
                        .setUv(palette.u(material) + (tree && palette.u(material) >= 0 ? 4 : 0), palette.v(material))
                        .setColor(material == Materials.GRASS_SIDE ? m.rgb()[v] : 0xFF000000 | m.rgb()[v]);
            }
            MeshData data = builder.buildOrThrow();
            VertexBuffer buffer = new VertexBuffer(VertexBuffer.Usage.STATIC);
            buffer.bind();
            buffer.upload(data);
            VertexBuffer.unbind();
            Tile tile = new Tile(buffer, m.minY(), m.maxY(), (long) m.vertices() * BYTES_PER_VERTEX, b.draft());
            tile.used = frame;
            tile.floors = m.floors();
            Tile before = tiles.put(b.key(), tile);
            if (before != null) {
                bytes -= before.bytes;
                before.buffer.close();
            }
            arrived.add(b.key());
            bytes += tile.bytes;
            made++;
        }
    }

    /** Over the limit, lets go of what was not drawn for the longest time. What is drawn now stays. */
    void trim(long limit, long frame) {
        if (bytes <= limit) return;
        List<Map.Entry<TileKey, Tile>> old = new ArrayList<>();
        for (Map.Entry<TileKey, Tile> e : tiles.entrySet()) if (e.getValue().used < frame) old.add(e);
        old.sort(Comparator.comparingLong(e -> e.getValue().used));
        List<TileKey> gone = new ArrayList<>();
        // (Down to nine tenths, so that this does not run every frame.)
        for (Map.Entry<TileKey, Tile> e : old) {
            if (bytes <= limit * 9 / 10) break;
            bytes -= e.getValue().bytes;
            e.getValue().buffer.close();
            gone.add(e.getKey());
            dropped++;
        }
        gone.forEach(tiles::remove);
    }

    /** What a square takes on the video card, going by those there are. */
    long averageBytes() {
        return tiles.isEmpty() ? 180_000 : bytes / tiles.size();
    }

    String stats() {
        double millis;
        synchronized (this) {
            millis = buildMillis;
        }
        long drafts = tiles.values().stream().filter(t -> t.draft).count();
        return String.format("tiles %d (%d drafts), %d MB, preparing %d, made %d (%d from disk), dropped %d, %.0f ms per tile",
                tiles.size(), drafts, bytes >> 20, working.size(), made, read.get(), dropped, millis);
    }

    @Override
    public void close() {
        closed = true;
        // (Not interrupting: that would break a file being written. Threads stop after their square.)
        synchronized (queue) {
            queue.clear();
            queue.notifyAll();
        }
        tiles.values().forEach(t -> t.buffer.close());
        tiles.clear();
        scratch.close();
    }
}
