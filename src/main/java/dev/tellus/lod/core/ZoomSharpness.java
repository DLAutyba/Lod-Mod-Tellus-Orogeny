package dev.tellus.lod.core;

/**
 * How fine the land in view is made through a zoom. As fine as the zoom asks, but only while the squares fit in the
 * memory they are given: looking far along the ground, a strong zoom would ask for many times more of them.
 */
public final class ZoomSharpness {
    /** A square is split while nearer than this many of its own sizes: never more, whatever the zoom. */
    public static final double MOST = 200;
    private static final double START = 24;

    private double allowed = START;

    /** The detail for squares in view this frame. */
    public double detail(double usual, double zoom) {
        return Math.max(usual, Math.min(usual * zoom, allowed));
    }

    /** Takes in what the last choice came to: finer while there is room, coarser when there is not. */
    public void fit(double usual, double zoom, long bytes, long limit) {
        if (zoom <= 1) allowed = START;
        else if (bytes > limit * 9 / 10) allowed = Math.max(usual, detail(usual, zoom) * 0.93);
        // (The gap between the two keeps it from going back and forth.)
        else if (bytes < limit * 7 / 10) allowed = Math.min(MOST, Math.max(allowed, usual) * 1.02);
    }
}
