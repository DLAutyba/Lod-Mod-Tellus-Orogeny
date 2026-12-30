package dev.tellus.lod.client;

import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.VertexBuffer;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.tellus.lod.TellusLod;
import dev.tellus.lod.core.RealChunks;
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

    /** A square ready for the video card: its vertices as bytes, made on the thread that worked it out. */
    private record Built(TileKey key, ByteBufferBuilder memory, MeshData data, long bytes, float minY, float maxY,
                         float[] floors, boolean draft) {
        void free() {
            data.close();
            memory.close();
        }
    }

    /** A square to make: as a draft when there is none yet, in full when there is a draft. */
    private record Job(TileKey key, boolean draft) {}

    /** No more than so many squares are begun for each millisecond allowed: a long frame is felt, a square a frame later is not. */
    private static final int UPLOADS_PER_MILLI = 11;
    /** Made squares that may wait for the video card; past this the threads rest, or they fill the memory. */
    private static final int MOST_WAITING = 128;
    private static final int BYTES_PER_VERTEX = 16; // (three floats and a colour)

    private final ArrayDeque<Job> queue = new ArrayDeque<>();
    private final Set<TileKey> failed = ConcurrentHashMap.newKeySet();
    private final int threads;
    private final Palette palette = new Palette();
    /** Counts what arrived on the video card: the choice of squares is made anew when it grows. */
    private long arrivals;
    private final ThreadLocal<TerrainSource.Reader> readers;
    private final Map<TileKey, Tile> tiles = new HashMap<>();
    private final Set<TileKey> working = ConcurrentHashMap.newKeySet();
    /** On the video card since the last request: until the next one the queue may still ask for them. */
    private final List<TileKey> arrived = new ArrayList<>();
    private final ConcurrentLinkedQueue<Built> built = new ConcurrentLinkedQueue<>();
    private volatile boolean closed;
    /** Null when nothing is kept on disk. */
    private final TileCache cache;
    private final AtomicInteger read = new AtomicInteger();
    private final AtomicBoolean warned = new AtomicBoolean();
    private long bytes, made, dropped;
    private double buildMillis;

    /** What the chunks of the game look like; laid over the squares worked out. */
    private final RealChunks real;
    /** Squares that show a chunk seen anew since they were made, and since when. */
    private final Map<TileKey, Long> stale = new ConcurrentHashMap<>();
    /** A square is made again only so long after the first news of it: chunks come by the hundred. */
    private static final long SETTLE_NANOS = 1_500_000_000L, SAVE_NANOS = 20_000_000_000L;
    private long savedAt = System.nanoTime();
    private final AtomicBoolean saving = new AtomicBoolean();

    TileStore(TerrainSource source, TileCache cache, RealChunks real, int threads) {
        this.cache = cache;
        this.real = real;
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

    Palette palette() {
        return palette;
    }

    /** Whether there is still land being made or waiting for the video card. */
    boolean busy() {
        synchronized (queue) {
            return !queue.isEmpty() || !built.isEmpty() || !working.isEmpty();
        }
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
            long now = System.nanoTime();
            stale.keySet().removeIf(k -> !tiles.containsKey(k) && !working.contains(k));
            stale.forEach((k, since) -> {
                if (now - since > SETTLE_NANOS && tiles.containsKey(k)) queue.addFirst(new Job(k, false));
            });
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
                    stale.remove(key); // (news from now on is for the next making)
                    TileGrid grid = cache == null ? null : cache.load(key);
                    boolean draft = grid == null && job.draft();
                    if (grid != null) read.incrementAndGet();
                    else grid = sample(key, draft);
                    RealChunks.Cover cover = real.apply(key, grid);
                    TileMesh mesh = TileMesh.build(key, grid, readers.get(), cover);
                    double millis = (System.nanoTime() - start) / 1e6;
                    synchronized (this) {
                        buildMillis = buildMillis == 0 ? millis : buildMillis * 0.95 + millis * 0.05;
                    }
                    Built ready = pack(key, mesh, draft);
                    synchronized (built) {
                        // (Nobody will take it from a closed store, and its bytes are outside of Java's memory.)
                        if (closed) ready.free();
                        else built.add(ready);
                    }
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

    private static Built pack(TileKey key, TileMesh m, boolean draft) {
        ByteBufferBuilder memory = new ByteBufferBuilder(m.vertices() * BYTES_PER_VERTEX);
        BufferBuilder builder = new BufferBuilder(memory, VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
        float[] p = m.pos();
        for (int v = 0; v < m.vertices(); v++) {
            // (The material and the mark of trees ride in the fourth byte of the colour.)
            builder.addVertex(p[v * 3], p[v * 3 + 1], p[v * 3 + 2]).setColor(m.mat()[v] << 24 | m.rgb()[v] & 0xFFFFFF);
        }
        return new Built(key, memory, builder.buildOrThrow(), (long) m.vertices() * BYTES_PER_VERTEX, m.minY(), m.maxY(),
                m.floors(), draft);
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

    /** Takes in what a chunk of the game looks like; the squares that show it are made again in a moment. */
    void chunk(int chunkX, int chunkZ, RealChunks.Chunk chunk) {
        if (!real.put(chunkX, chunkZ, chunk)) return;
        int x = chunkX << 4, z = chunkZ << 4;
        long now = System.nanoTime();
        for (int level = 0; 1 << level <= RealChunks.MOST_CELL; level++) {
            int cell = TileKey.FINEST_CELL << level, size = TileKey.QUADS * cell;
            // (A square reads one point before its edge and one past it.)
            for (int i = Math.floorDiv(x - cell, size); i <= Math.floorDiv(x + 15 + cell, size); i++) {
                for (int j = Math.floorDiv(z - cell, size); j <= Math.floorDiv(z + 15 + cell, size); j++) {
                    stale.putIfAbsent(new TileKey(level, i, j), now);
                }
            }
        }
    }

    /** Now and then writes what was seen of the chunks, away from the render thread. */
    void keep() {
        if (System.nanoTime() - savedAt < SAVE_NANOS || !saving.compareAndSet(false, true)) return;
        savedAt = System.nanoTime();
        Thread t = new Thread(() -> {
            save();
            saving.set(false);
        }, "Tellus LOD save");
        t.setPriority(Thread.MIN_PRIORITY);
        t.start();
    }

    private void save() {
        try {
            real.save();
        } catch (IOException | RuntimeException e) {
            if (warned.compareAndSet(false, true)) TellusLod.LOGGER.warn("Chunks cannot be kept on disk", e);
        }
    }

    void upload(long frame, int millis) {
        long start = System.nanoTime();
        boolean any = false;
        for (int i = 0; i < millis * UPLOADS_PER_MILLI && System.nanoTime() - start < millis * 1_000_000L; i++) {
            Built b = built.poll();
            if (b == null) break;
            any = true;
            VertexBuffer buffer = new VertexBuffer(VertexBuffer.Usage.STATIC);
            buffer.bind();
            buffer.upload(b.data()); // (closes the data)
            b.memory().close();
            Tile tile = new Tile(buffer, b.minY(), b.maxY(), b.bytes(), b.draft());
            tile.used = frame;
            tile.floors = b.floors();
            Tile before = tiles.put(b.key(), tile);
            if (before != null) {
                bytes -= before.bytes;
                before.buffer.close();
            }
            arrived.add(b.key());
            bytes += tile.bytes;
            made++;
            arrivals++;
        }
        if (any) {
            VertexBuffer.unbind();
            // (Threads that rested because too much was waiting go on at once.)
            synchronized (queue) {
                queue.notifyAll();
            }
        }
    }

    long arrivals() {
        return arrivals;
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
        synchronized (built) {
            closed = true;
            for (Built b; (b = built.poll()) != null; ) b.free();
        }
        palette.places.close();
        save();
        // (Not interrupting: that would break a file being written. Threads stop after their square.)
        synchronized (queue) {
            queue.clear();
            queue.notifyAll();
        }
        tiles.values().forEach(t -> t.buffer.close());
        tiles.clear();
    }
}
