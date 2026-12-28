package dev.tellus.lod.client;

import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.VertexBuffer;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.tellus.lod.TellusLod;
import dev.tellus.lod.core.Selection;
import dev.tellus.lod.core.TerrainSource;
import dev.tellus.lod.core.TileCache;
import dev.tellus.lod.core.TileGrid;
import dev.tellus.lod.core.TileKey;
import dev.tellus.lod.core.TileMesh;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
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

        Tile(VertexBuffer buffer, float minY, float maxY, long bytes) {
            this.buffer = buffer;
            this.minY = minY;
            this.maxY = maxY;
            this.bytes = bytes;
        }
    }

    private record Built(TileKey key, TileMesh mesh) {}

    private static final int UPLOADS_PER_FRAME = 8;
    private static final int BYTES_PER_VERTEX = 16;

    private final ExecutorService workers;
    private final int threads;
    private final ThreadLocal<TerrainSource.Reader> readers;
    private final Map<TileKey, Tile> tiles = new HashMap<>();
    private final Set<TileKey> working = ConcurrentHashMap.newKeySet();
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
        this.workers = Executors.newFixedThreadPool(threads, task -> {
            Thread t = new Thread(task, "Tellus LOD");
            t.setDaemon(true);
            t.setPriority(Thread.NORM_PRIORITY - 2);
            return t;
        });
    }

    Tile get(TileKey key) {
        return tiles.get(key);
    }

    boolean has(TileKey key) {
        return tiles.containsKey(key);
    }

    /** Hands the most urgent squares to idle threads. Only so many at a time, so that what stops being wanted is never made. */
    void request(List<Selection.Want> want) {
        want.sort(Comparator.comparingDouble(Selection.Want::urgency));
        for (Selection.Want w : want) {
            if (working.size() >= threads * 4) return;
            TileKey key = w.key();
            if (!working.add(key)) continue;
            workers.execute(() -> {
                try {
                    if (closed) return;
                    long start = System.nanoTime();
                    TileMesh mesh = TileMesh.build(key, grid(key));
                    double millis = (System.nanoTime() - start) / 1e6;
                    synchronized (this) {
                        buildMillis = buildMillis == 0 ? millis : buildMillis * 0.95 + millis * 0.05;
                    }
                    built.add(new Built(key, mesh));
                } catch (Throwable e) {
                    // (Stays in "working", so that a square that fails is not tried every frame.)
                    TellusLod.LOGGER.error("Could not prepare {}", key, e);
                }
            });
        }
    }

    private TileGrid grid(TileKey key) {
        TileGrid kept = cache == null ? null : cache.load(key);
        if (kept != null) {
            read.incrementAndGet();
            return kept;
        }
        TileGrid grid = TileGrid.sample(key, readers.get());
        if (cache != null) {
            try {
                cache.save(key, grid);
            } catch (IOException e) {
                if (warned.compareAndSet(false, true)) TellusLod.LOGGER.warn("Far terrain cannot be kept on disk", e);
            }
        }
        return grid;
    }

    void upload(long frame) {
        for (int i = 0; i < UPLOADS_PER_FRAME; i++) {
            Built b = built.poll();
            if (b == null) break;
            TileMesh m = b.mesh();
            BufferBuilder builder = new BufferBuilder(scratch, VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
            float[] p = m.pos();
            for (int v = 0; v < m.vertices(); v++) {
                builder.addVertex(p[v * 3], p[v * 3 + 1], p[v * 3 + 2]).setColor(0xFF000000 | m.rgb()[v]);
            }
            MeshData data = builder.buildOrThrow();
            VertexBuffer buffer = new VertexBuffer(VertexBuffer.Usage.STATIC);
            buffer.bind();
            buffer.upload(data);
            VertexBuffer.unbind();
            Tile tile = new Tile(buffer, m.minY(), m.maxY(), (long) m.vertices() * BYTES_PER_VERTEX);
            tile.used = frame;
            tiles.put(b.key(), tile);
            working.remove(b.key());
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

    String stats() {
        double millis;
        synchronized (this) {
            millis = buildMillis;
        }
        return String.format("tiles %d, %d MB, preparing %d, made %d (%d from disk), dropped %d, %.0f ms per tile",
                tiles.size(), bytes >> 20, working.size(), made, read.get(), dropped, millis);
    }

    @Override
    public void close() {
        closed = true;
        // (Not interrupting: that would break a file being written.)
        workers.shutdown();
        tiles.values().forEach(t -> t.buffer.close());
        tiles.clear();
        scratch.close();
    }
}
