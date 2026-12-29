package dev.tellus.lod.core;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;
import java.util.function.ToDoubleFunction;

/**
 * Picks which squares to draw and which to prepare. All around the camera, whatever it looks at: turning the head must
 * not wait for anything. A square that is not ready is stood in for by its parent or its children, so no hole opens.
 */
public final class Selection {
    /** Squares of this size and larger are made coarser where they are seen along the ground. */
    private static final int FAR_SIZE = 16384;
    private static final double FAR_PART = 0.65;
    /** A square to prepare; the lower the urgency value, the sooner. */
    public record Want(TileKey key, double urgency) {}

    public final List<TileKey> draw = new ArrayList<>();
    public final List<Want> want = new ArrayList<>();
    /** Ready squares over the ones drawn: not drawn now, but what is shown the moment the fine ones are not enough. */
    public final List<TileKey> keep = new ArrayList<>();

    private final double px, pz, above, reach;
    private final ToDoubleFunction<TileKey> detail;
    private final Predicate<TileKey> ready;

    /**
     * @param above  height of the camera over the usual ground: the higher, the less detail is needed below
     * @param reach  how far the far terrain goes, in blocks
     * @param detail a square is split while nearer than this many of its own sizes; asked for each, so that what is
     *               looked at through a zoom can be finer
     */
    public Selection(double px, double pz, double above, double reach, ToDoubleFunction<TileKey> detail, Predicate<TileKey> ready) {
        this.px = px;
        this.pz = pz;
        this.above = Math.max(0, above);
        this.reach = reach;
        this.detail = detail;
        this.ready = ready;
        int root = TileKey.rootLevel(reach), size = TileKey.QUADS * TileKey.FINEST_CELL << root;
        for (int x = Math.floorDiv((int) Math.floor(px - reach), size); x <= Math.floorDiv((int) Math.floor(px + reach), size); x++)
            for (int z = Math.floorDiv((int) Math.floor(pz - reach), size); z <= Math.floorDiv((int) Math.floor(pz + reach), size); z++)
                cover(new TileKey(root, x, z));
    }

    /** True when the whole of the square (as far as it is within reach) is in {@link #draw}. */
    private boolean cover(TileKey key) {
        double flat = key.distance(px, pz);
        if (flat > reach) return true;
        double distance = Math.hypot(flat, above);
        boolean has = ready.test(key);
        double sharp = detail.applyAsDouble(key);
        // Far off along the ground the land is a few rows of pixels deep and pale with air, while its squares cost
        // the most by far: they are split less. (Not through a zoom, nor seen from high above.)
        if (sharp <= AutoQuality.MOST * AutoQuality.MOST_FOR_SCREEN && key.size() >= FAR_SIZE && flat > 4 * above) sharp *= FAR_PART;
        if (key.level() > 0 && distance < sharp * key.size()) {
            int mark = draw.size();
            boolean all = true;
            for (int i = 0; i < 4; i++) all &= cover(key.child(i));
            if (all) {
                // Covered. The coarse one is still prepared, after everything else: flying on, it stands in.
                if (has) keep.add(key);
                else wanted(key, distance, 50);
                return true;
            }
            if (!has) {
                wanted(key, distance, 0); // (it fills the view until the fine ones come)
                return false;
            }
            draw.subList(mark, draw.size()).clear();
            draw.add(key);
            return true;
        }
        if (has) {
            draw.add(key);
            return true;
        }
        wanted(key, distance, 0);
        return standIn(key, 2);
    }

    /**
     * Draws whatever finer squares are ready in place of one that is not, also when only some are: a part of the land is
     * better than none. True when they cover all of it.
     */
    private boolean standIn(TileKey key, int deeper) {
        if (key.level() == 0 || deeper == 0) return false;
        boolean all = true;
        for (int i = 0; i < 4; i++) {
            TileKey child = key.child(i);
            if (child.distance(px, pz) > reach) continue;
            if (ready.test(child)) draw.add(child);
            else all &= standIn(child, deeper - 1);
        }
        return all;
    }

    private void wanted(TileKey key, double distance, double later) {
        // (The very coarse squares take seconds each: not before what is near.)
        want.add(new Want(key, distance / key.size() + (key.level() >= 10 ? 1 : 0) + later));
    }
}
