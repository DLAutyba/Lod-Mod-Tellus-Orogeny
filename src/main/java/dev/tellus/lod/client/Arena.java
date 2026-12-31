package dev.tellus.lod.client;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.vertex.VertexBuffer;
import org.lwjgl.PointerBuffer;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL21;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL32;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * The vertices of all squares in a few large buffers, so that hundreds of squares are one call to the driver. A vertex
 * is {@link #VERTEX} bytes: x, y and z as steps from the place of its square, the number of that place, and the colour.
 * The places lie in a texture the shader reads. All methods are for the render thread, but for {@link #slot} and
 * {@link #release}.
 */
final class Arena implements AutoCloseable {
    static final int VERTEX = 12;
    /** To a block upward; the lowest step stands for the foot of the square. */
    static final int STEPS_Y = 8, LOWEST = -32768;
    /** To a cell sideways. */
    static final int STEPS_CELL = 256;
    private static final int WIDTH = 128, HEIGHT = 256;
    /** Vertices to a buffer, about 32 MB. */
    private static final int PAGE = 1 << 21 | 1 << 19;

    /** A stretch of one of the buffers. */
    record Place(Page page, int start, int count) {}

    static final class Page {
        final int size;
        int array, buffer;
        /** What is free: from which vertex, how many. */
        final TreeMap<Integer, Integer> free = new TreeMap<>();
        IntBuffer counts = MemoryUtil.memAllocInt(1024), bases = MemoryUtil.memAllocInt(1024);
        PointerBuffer zeros = MemoryUtil.memCallocPointer(1024);

        Page(int size) {
            this.size = size;
            free.put(0, size);
        }
    }

    private final List<Page> pages = new ArrayList<>();
    private final BitSet slots = new BitSet();
    private int places, indices, quads;

    /** A number for the place of a square, from any thread; -1 when there are no more. */
    int slot() {
        synchronized (slots) {
            int s = slots.nextClearBit(0);
            if (s >= WIDTH * HEIGHT) return -1;
            slots.set(s);
            return s;
        }
    }

    void release(int slot) {
        synchronized (slots) {
            slots.clear(slot);
        }
    }

    /** Where the square lies: its corner, its foot, and how long a step sideways is. */
    void place(int slot, int x, int y, int z, float step) {
        if (places == 0) {
            places = GL11.glGenTextures();
            GlStateManager._bindTexture(places);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL12.GL_TEXTURE_MAX_LEVEL, 0);
            GL15.glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, 0);
            GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL30.GL_RGBA32F, WIDTH, HEIGHT, 0, GL11.GL_RGBA, GL11.GL_FLOAT, (ByteBuffer) null);
        }
        GlStateManager._bindTexture(places);
        // (The game leaves these as its last picture needed them.)
        GlStateManager._pixelStore(GL11.GL_UNPACK_ROW_LENGTH, 0);
        GlStateManager._pixelStore(GL11.GL_UNPACK_SKIP_PIXELS, 0);
        GlStateManager._pixelStore(GL11.GL_UNPACK_SKIP_ROWS, 0);
        GlStateManager._pixelStore(GL11.GL_UNPACK_ALIGNMENT, 4);
        FloatBuffer f = MemoryUtil.memAllocFloat(4);
        f.put(0, x).put(1, y).put(2, z).put(3, step);
        GL11.glTexSubImage2D(GL11.GL_TEXTURE_2D, 0, slot % WIDTH, slot / WIDTH, 1, 1, GL11.GL_RGBA, GL11.GL_FLOAT, f);
        MemoryUtil.memFree(f);
    }

    int places() {
        return places;
    }

    Place put(ByteBuffer vertices) {
        int count = vertices.remaining() / VERTEX;
        for (Page p : pages) {
            Place at = take(p, count);
            if (at != null) return fill(at, vertices);
        }
        Page p = new Page(Math.max(PAGE, count));
        p.array = GL30.glGenVertexArrays();
        p.buffer = GL15.glGenBuffers();
        VertexBuffer.unbind();
        GlStateManager._glBindVertexArray(p.array);
        GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, p.buffer);
        GL15.glBufferData(GL15.GL_ARRAY_BUFFER, (long) p.size * VERTEX, GL15.GL_DYNAMIC_DRAW);
        GL20.glEnableVertexAttribArray(0);
        GL20.glVertexAttribPointer(0, 4, GL11.GL_SHORT, false, VERTEX, 0);
        GL20.glEnableVertexAttribArray(1);
        GL20.glVertexAttribPointer(1, 4, GL11.GL_UNSIGNED_BYTE, true, VERTEX, 8);
        if (indices != 0) GL15.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, indices);
        GlStateManager._glBindVertexArray(0);
        pages.add(p);
        return fill(take(p, count), vertices);
    }

    private static Place take(Page p, int count) {
        for (Map.Entry<Integer, Integer> e : p.free.entrySet()) {
            int start = e.getKey(), room = e.getValue();
            if (room < count) continue;
            p.free.remove(start);
            if (room > count) p.free.put(start + count, room - count);
            return new Place(p, start, count);
        }
        return null;
    }

    private static Place fill(Place at, ByteBuffer vertices) {
        GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, at.page.buffer);
        GL15.glBufferSubData(GL15.GL_ARRAY_BUFFER, (long) at.start * VERTEX, vertices);
        GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, 0);
        return at;
    }

    void free(Place at) {
        TreeMap<Integer, Integer> free = at.page.free;
        int start = at.start, count = at.count;
        Map.Entry<Integer, Integer> before = free.lowerEntry(start);
        if (before != null && before.getKey() + before.getValue() == start) {
            start = before.getKey();
            count += before.getValue();
        }
        Integer after = free.remove(at.start + at.count);
        if (after != null) count += after;
        free.put(start, count);
        // (An empty buffer goes back to the card, but for the last one.)
        if (count == at.page.size && pages.size() > 1) {
            pages.remove(at.page);
            delete(at.page);
        }
    }

    /** Notes a part of a square to be drawn by {@link #draw}. */
    void add(Place at, int from, int to) {
        Page p = at.page;
        if (p.counts.remaining() == 0) {
            int more = p.counts.capacity() * 2;
            p.counts = MemoryUtil.memRealloc(p.counts, more).limit(more);
            p.bases = MemoryUtil.memRealloc(p.bases, more).limit(more);
            MemoryUtil.memFree(p.zeros);
            p.zeros = MemoryUtil.memCallocPointer(more);
        }
        p.counts.put((to - from) / 4 * 6);
        p.bases.put(at.start + from);
        quads = Math.max(quads, (to - from) / 4);
    }

    private int indexed;

    /** Draws what was noted, a call to each buffer. Returns how many vertices that was. */
    long draw() {
        VertexBuffer.unbind();
        if (indexed < quads) index(Math.max(1 << 14, Integer.highestOneBit(quads) * 2));
        long total = 0;
        for (Page p : pages) {
            if (p.counts.position() == 0) continue;
            p.counts.flip();
            p.bases.flip();
            p.zeros.limit(p.counts.limit());
            for (int i = 0; i < p.counts.limit(); i++) total += p.counts.get(i) / 6 * 4;
            GlStateManager._glBindVertexArray(p.array);
            GL32.glMultiDrawElementsBaseVertex(GL11.GL_TRIANGLES, p.counts, GL11.GL_UNSIGNED_INT, p.zeros, p.bases);
            p.counts.clear();
            p.bases.clear();
            p.zeros.clear();
        }
        GlStateManager._glBindVertexArray(0);
        return total;
    }

    /** The two triangles of each of so many quads, for all buffers. */
    private void index(int count) {
        IntBuffer b = MemoryUtil.memAllocInt(count * 6);
        for (int q = 0; q < count; q++) {
            int v = q * 4;
            b.put(v).put(v + 1).put(v + 2).put(v + 2).put(v + 3).put(v);
        }
        b.flip();
        if (indices == 0) indices = GL15.glGenBuffers();
        for (Page p : pages) {
            GlStateManager._glBindVertexArray(p.array);
            GL15.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, indices);
        }
        GL15.glBufferData(GL15.GL_ELEMENT_ARRAY_BUFFER, b, GL15.GL_STATIC_DRAW);
        GlStateManager._glBindVertexArray(0);
        MemoryUtil.memFree(b);
        indexed = count;
    }

    private static void delete(Page p) {
        GL30.glDeleteVertexArrays(p.array);
        GL15.glDeleteBuffers(p.buffer);
        MemoryUtil.memFree(p.counts);
        MemoryUtil.memFree(p.bases);
        MemoryUtil.memFree(p.zeros);
    }

    @Override
    public void close() {
        VertexBuffer.unbind();
        pages.forEach(Arena::delete);
        pages.clear();
        if (indices != 0) GL15.glDeleteBuffers(indices);
        if (places != 0) GlStateManager._deleteTexture(places);
        indices = places = indexed = 0;
    }
}
