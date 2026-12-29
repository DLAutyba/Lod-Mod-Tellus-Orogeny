package dev.tellus.lod.core;

import java.util.Arrays;
import java.util.PriorityQueue;

/**
 * What the land nearer to the eye hides. Ask for squares in the order of their distance: each is tried against the
 * ridges that are wholly nearer than it, and only then added. Everything is rounded toward seeing: a square is called
 * hidden only when no line from the eye reaches any part of it.
 */
public final class Horizon {
    private static final int SECTORS = 1024;
    private static final double QUARTER = SECTORS / 4.0;

    /**
     * A piece of ground that hides: from how far on it counts, how steep a line it stops, and between which directions
     * (in sectors, with parts of them).
     */
    private record Ridge(double from, double slope, double first, double last) {}

    private final double ex, ey, ez, curve, closest;
    private final double[] slopes = new double[SECTORS];
    /** A sector covered in part: from its start up to how far and how steeply, and the same from its end. */
    private final double[] head = new double[SECTORS], headSlope = new double[SECTORS];
    private final double[] tail = new double[SECTORS], tailSlope = new double[SECTORS];
    private double first, last;
    private final PriorityQueue<Ridge> waiting = new PriorityQueue<>((a, b) -> Double.compare(a.from, b.from));

    /**
     * @param curve   one over twice the radius the land is bent over; 0: flat
     * @param closest ground nearer than this hides nothing (there the game's own chunks are seen, which may differ)
     */
    public Horizon(double ex, double ey, double ez, double curve, double closest) {
        this.ex = ex;
        this.ey = ey;
        this.ez = ez;
        this.curve = curve;
        this.closest = closest;
        Arrays.fill(slopes, -Double.MAX_VALUE);
    }

    /** Whether nothing of a square of ground, nowhere higher than {@code top}, can be seen. */
    public boolean hides(double minX, double minZ, double size, double top) {
        double dx = Math.max(0, Math.max(minX - ex, ex - minX - size));
        double dz = Math.max(0, Math.max(minZ - ez, ez - minZ - size));
        double near = Math.hypot(dx, dz);
        if (near <= closest) return false;
        while (!waiting.isEmpty() && waiting.peek().from <= near) {
            take(waiting.poll());
        }
        double far = Math.hypot(Math.max(Math.abs(minX - ex), Math.abs(minX + size - ex)),
                Math.max(Math.abs(minZ - ez), Math.abs(minZ + size - ez)));
        double height = top - ey - curve * near * near;
        double slope = height / (height > 0 ? near : far); // (the steepest line that could reach it)

        span(minX, minZ, size);
        for (int s = (int) Math.floor(first), end = (int) Math.floor(last); s <= end; s++) {
            if (slope >= slopes[s & SECTORS - 1]) return false;
        }
        return true;
    }

    /** Takes in a square of ground that is drawn and is everywhere at least {@code floor} high. */
    public void add(double minX, double minZ, double size, double floor) {
        double dx = Math.max(0, Math.max(minX - ex, ex - minX - size));
        double dz = Math.max(0, Math.max(minZ - ez, ez - minZ - size));
        double near = Math.hypot(dx, dz);
        if (near <= closest || near < size) return; // (close by, it spans too much to be worth the care)
        double height = floor - ey;
        // Ground below the eye hides only what lies still lower: not worth its cost.
        if (height <= 0) return;
        double far = Math.hypot(Math.max(Math.abs(minX - ex), Math.abs(minX + size - ex)),
                Math.max(Math.abs(minZ - ez), Math.abs(minZ + size - ez)));
        height -= curve * far * far;
        span(minX, minZ, size);
        // Every line in these directions goes over the square; the least steep one it surely stops.
        waiting.add(new Ridge(far, height / (height > 0 ? far : near), first, last));
    }

    /**
     * The directions a square (not around the eye) lies in, into {@link #first} and {@link #last}. An angle is not
     * measured by the arc but along a diamond: the same order, much cheaper.
     */
    private void span(double minX, double minZ, double size) {
        double middle = turn(minX + size / 2 - ex, minZ + size / 2 - ez), least = 0, most = 0;
        for (int i = 0; i < 4; i++) {
            double off = turn(minX + (i & 1) * size - ex, minZ + (i >> 1) * size - ez) - middle;
            if (off > SECTORS / 2) off -= SECTORS;
            else if (off < -SECTORS / 2) off += SECTORS;
            least = Math.min(least, off);
            most = Math.max(most, off);
        }
        first = middle + least;
        last = middle + most;
    }

    private static double turn(double x, double z) {
        double p = x / (Math.abs(x) + Math.abs(z));
        return (z >= 0 ? 1 - p : 3 + p) * QUARTER;
    }

    private void take(Ridge r) {
        for (int s = (int) Math.floor(r.first), end = (int) Math.floor(r.last); s <= end; s++) {
            int at = s & SECTORS - 1;
            double from = Math.max(0, r.first - s), to = Math.min(1, r.last - s);
            if (from <= 0 && to >= 1) {
                slopes[at] = Math.max(slopes[at], r.slope);
                continue;
            }
            // In part: kept from the side it reaches, the farthest one, and joined when the two sides meet.
            if (from <= 0 && (to > head[at] || to == head[at] && r.slope > headSlope[at])) {
                head[at] = to;
                headSlope[at] = r.slope;
            }
            if (to >= 1 && (1 - from > tail[at] || 1 - from == tail[at] && r.slope > tailSlope[at])) {
                tail[at] = 1 - from;
                tailSlope[at] = r.slope;
            }
            if (head[at] + tail[at] >= 1 && head[at] > 0 && tail[at] > 0) {
                slopes[at] = Math.max(slopes[at], Math.min(headSlope[at], tailSlope[at]));
            }
        }
    }
}
