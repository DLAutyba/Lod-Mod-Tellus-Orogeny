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
    /** A square to prepare; the lower the urgency value, the sooner. */
    public record Want(TileKey key, double urgency) {}

    public final List<TileKey> draw = new ArrayList<>();
    public final List<Want> want = new ArrayList<>();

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
        if (key.level() > 0 && distance < detail.applyAsDouble(key) * key.size()) {
            int mark = draw.size();
            boolean all = true;
            for (int i = 0; i < 4; i++) all &= cover(key.child(i));
            if (!has) wanted(key, distance); // (the coarse one first: it fills the view until the fine ones come)
            if (all) return true;
            if (!has) return false;
            draw.subList(mark, draw.size()).clear();
            draw.add(key);
            return true;
        }
        if (has) {
            draw.add(key);
            return true;
        }
        wanted(key, distance);
        if (key.level() == 0) return false;
        for (int i = 0; i < 4; i++) if (key.child(i).distance(px, pz) <= reach && !ready.test(key.child(i))) return false;
        for (int i = 0; i < 4; i++) if (key.child(i).distance(px, pz) <= reach) draw.add(key.child(i));
        return true;
    }

    private void wanted(TileKey key, double distance) {
        // (The very coarse squares take seconds each: not before what is near.)
        want.add(new Want(key, distance / key.size() + (key.level() >= 8 ? 1 : 0)));
    }
}
