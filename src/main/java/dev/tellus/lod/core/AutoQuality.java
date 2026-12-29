package dev.tellus.lod.core;

/**
 * Sharpness that sets itself: finer while the frames come fast and the squares fit in their memory, coarser when not.
 * It changes by small steps and rarely, so that the land does not keep being made anew.
 */
public final class AutoQuality {
    public static final double LEAST = 2.0, START = 2.5, SHARP_START = 4.0, MOST = 8.0;
    /** The most a large screen adds, see {@link #forScreen}. */
    public static final double MOST_FOR_SCREEN = 1.6;
    /** How many pixels high the picture is that the sharpness is meant for: 1080 of a screen at the usual field of view. */
    private static final double FOCAL = 771;
    private static final double STEP = 0.5;
    /** Seconds between two changes: time for the last one to show what it costs. */
    private static final double PAUSE = 4;

    private double detail = START, since;

    /**
     * How much finer the land is made on a screen with more pixels, so that a block of it stays as large in pixels:
     * {@code focal} is how many pixels a thing one block wide covers one block away, without any zoom.
     */
    public static double forScreen(double focal) {
        return Math.max(1, Math.min(MOST_FOR_SCREEN, focal / FOCAL));
    }

    /** The memory for squares on the video card, in MB, from what the machine has; 0 where that is not known. */
    public static int budget(long videoMb, long heapMb) {
        if (videoMb > 0) return (int) Math.max(256, Math.min(2048, videoMb / 4));
        // (Not told: often a phone or a built-in chip, where this comes out of the same memory as all else.)
        return (int) Math.max(256, Math.min(640, heapMb / 4));
    }

    /** Where there is much video memory, sharp from the beginning; else from the middle, and finer only as it goes well. */
    public void begin(int budgetMb) {
        detail = budgetMb >= 1024 ? SHARP_START : START;
        since = 0;
    }

    public double detail() {
        return detail;
    }

    /**
     * Called each frame.
     *
     * @param fps   frames a second now
     * @param cap   the limit of frames set in the game: slow only counts against what is possible
     * @param bytes what all the squares asked for at this sharpness take
     * @param limit what they may take
     */
    public double update(double seconds, int fps, int cap, long bytes, long limit) {
        since += Math.min(seconds, 0.5);
        if (since < PAUSE) return detail;
        double low = Math.min(30, cap * 0.6), enough = Math.min(45, cap * 0.9);
        double finer = Math.min(MOST, detail + STEP);
        // (The squares go by the square of the sharpness.)
        if ((bytes > limit * 9 / 10 || fps < low) && detail > LEAST) {
            detail = Math.max(LEAST, detail - STEP);
            since = 0;
        } else if (fps >= enough && finer > detail && bytes * (finer / detail) * (finer / detail) < limit * 3 / 4) {
            detail = finer;
            since = 0;
        }
        return detail;
    }
}
