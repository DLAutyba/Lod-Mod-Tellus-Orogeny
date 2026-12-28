package dev.tellus.lod;

import dev.tellus.engine.EngineSettings;
import dev.tellus.engine.TerrainEngine;
import dev.tellus.lod.core.Selection;
import dev.tellus.lod.core.TileKey;
import dev.tellus.lod.core.TileMesh;
import dev.tellus.lod.source.TellusSource;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.Random;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LodCoreTest {
    private static final double REACH = 4096;

    /** How many of the drawn squares cover a place. */
    private static int over(Selection s, double x, double z) {
        int n = 0;
        for (TileKey k : s.draw) if (k.distance(x, z) == 0 && x < k.minX() + k.size() && z < k.minZ() + k.size()) n++;
        return n;
    }

    private static void checkCover(Selection s, double px, double pz) {
        Random r = new Random(1);
        for (int i = 0; i < 4000; i++) {
            double a = r.nextDouble() * Math.PI * 2, d = r.nextDouble() * REACH;
            double x = px + Math.cos(a) * d, z = pz + Math.sin(a) * d;
            assertEquals(1, over(s, x, z), "at " + x + " " + z);
        }
    }

    @Test
    void everythingReadyCoversEachPlaceOnce() {
        checkCover(new Selection(100.5, -3000.5, 0, REACH, 1.5, k -> true), 100.5, -3000.5);
    }

    @Test
    void preparingEverythingAskedForEndsWithFullCover() {
        Set<TileKey> ready = new HashSet<>();
        Selection s = new Selection(0.5, 0.5, 0, REACH, 1.5, ready::contains);
        for (int i = 0; i < 20 && !s.want.isEmpty(); i++) {
            s.want.forEach(w -> ready.add(w.key()));
            s = new Selection(0.5, 0.5, 0, REACH, 1.5, ready::contains);
        }
        assertTrue(s.want.isEmpty());
        checkCover(s, 0.5, 0.5);
    }

    @Test
    void coarseSquaresStandInForMissingFineOnes() {
        checkCover(new Selection(0.5, 0.5, 0, REACH, 1.5, k -> k.level() == TileKey.MAX_LEVEL), 0.5, 0.5);
    }

    @Test
    void flyingHighNeedsFewerSquares() {
        int low = new Selection(0.5, 0.5, 0, REACH, 1.5, k -> true).draw.size();
        int high = new Selection(0.5, 0.5, 1500, REACH, 1.5, k -> true).draw.size();
        assertTrue(high < low, high + " < " + low);
    }

    @Test
    void meshFromTheEngine() {
        TellusSource source = new TellusSource(new TerrainEngine(12345L, EngineSettings.defaults()));
        for (int level = 0; level <= TileKey.MAX_LEVEL; level += 3) { // one level per way of reading
            TileMesh m = TileMesh.build(new TileKey(level, 1, -1), source.reader());
            assertEquals((32 * 32 + 4 * 32) * 4, m.vertices());
            assertTrue(m.minY() > -1000 && m.maxY() < 800 && m.minY() < m.maxY());
        }
    }
}
