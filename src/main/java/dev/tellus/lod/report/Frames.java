package dev.tellus.lod.report;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** The times of the frames of the last half minute, apart for frames with the far terrain and without it. */
final class Frames {
    private static final int MOST = 1 << 15;
    private static final long KEPT = 30_000_000_000L;
    private final long[] at = new long[MOST], took = new long[MOST];
    private final boolean[] far = new boolean[MOST];
    private int next, count;
    private long last;

    void frame(boolean lodOn) {
        long now = System.nanoTime();
        if (last != 0) {
            at[next] = now;
            took[next] = now - last;
            far[next] = lodOn;
            next = (next + 1) % MOST;
            count = Math.min(count + 1, MOST);
        }
        last = now;
    }

    List<String> lines() {
        List<String> out = new ArrayList<>();
        long since = System.nanoTime() - KEPT;
        for (boolean on : new boolean[] {true, false}) {
            long[] times = new long[count];
            int n = 0;
            for (int i = 0; i < count; i++) if (far[i] == on && at[i] >= since) times[n++] = took[i];
            if (n < 10) continue;
            out.add((on ? "far terrain on: " : "far terrain off (K): ") + summary(Arrays.copyOf(times, n)));
        }
        if (out.isEmpty()) out.add("too few frames yet");
        return out;
    }

    /** Average, the mean of the slowest hundredth (1% low) and the slowest frame. */
    static String summary(long[] times) {
        Arrays.sort(times);
        long all = 0;
        for (long t : times) all += t;
        int slow = Math.max(1, times.length / 100);
        long worst = 0;
        for (int i = times.length - slow; i < times.length; i++) worst += times[i];
        return String.format(java.util.Locale.ROOT, "%.0f fps, 1%% low %.0f fps, slowest frame %.0f ms (%d frames)",
                1e9 * times.length / all, 1e9 * slow / worst, times[times.length - 1] / 1e6, times.length);
    }
}
