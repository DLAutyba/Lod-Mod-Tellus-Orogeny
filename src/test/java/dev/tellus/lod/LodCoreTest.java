package dev.tellus.lod;

import dev.tellus.lod.core.AutoQuality;
import dev.tellus.lod.core.TerrainSource;
import dev.tellus.lod.core.ZoomSharpness;
import dev.tellus.engine.EngineSettings;
import dev.tellus.engine.TerrainEngine;
import dev.tellus.lod.core.Selection;
import dev.tellus.lod.core.TileCache;
import dev.tellus.lod.core.TileGrid;
import dev.tellus.lod.core.TileKey;
import dev.tellus.lod.core.TileMesh;
import dev.tellus.lod.source.TellusSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import java.util.HashSet;
import java.util.Random;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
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
    void qualitySetsItself() {
        AutoQuality q = new AutoQuality();
        long limit = 1000;
        // Fast and with room: up to the finest, one step a pause.
        for (int i = 0; i < 200; i++) q.update(0.5, 120, 260, 100, limit);
        assertEquals(AutoQuality.MOST, q.detail());
        // Slow: down to the coarsest.
        for (int i = 0; i < 200; i++) q.update(0.5, 12, 260, 100, limit);
        assertEquals(AutoQuality.LEAST, q.detail());
        // A game limited to 30 frames is not slow at 30.
        for (int i = 0; i < 200; i++) q.update(0.5, 30, 30, 100, limit);
        assertEquals(AutoQuality.MOST, q.detail());
        // No room: it does not grow into it.
        AutoQuality full = new AutoQuality();
        for (int i = 0; i < 200; i++) full.update(0.5, 120, 260, 700, limit);
        assertEquals(AutoQuality.START, full.detail());
        assertEquals(1365, AutoQuality.budget(8192, 2048));
        assertEquals(512, AutoQuality.budget(0, 2048));
    }

    @Test
    void zoomSharpnessStaysWithinMemory() {
        ZoomSharpness z = new ZoomSharpness();
        // With room it climbs to what the zoom asks, up to the most.
        for (int i = 0; i < 400; i++) z.fit(2.5, 100, 0, 1000);
        assertEquals(ZoomSharpness.MOST, z.detail(2.5, 100));
        assertEquals(20, z.detail(2.5, 8));
        // Over the memory it falls, never below the usual sharpness.
        for (int i = 0; i < 400; i++) z.fit(2.5, 100, 2000, 1000);
        assertEquals(2.5, z.detail(2.5, 100));
    }

    @Test
    void everythingReadyCoversEachPlaceOnce() {
        checkCover(new Selection(100.5, -3000.5, 0, REACH, k -> 1.5, k -> true), 100.5, -3000.5);
    }

    @Test
    void preparingEverythingAskedForEndsWithFullCover() {
        Set<TileKey> ready = new HashSet<>();
        Selection s = new Selection(0.5, 0.5, 0, REACH, k -> 1.5, ready::contains);
        for (int i = 0; i < 20 && !s.want.isEmpty(); i++) {
            s.want.forEach(w -> ready.add(w.key()));
            s = new Selection(0.5, 0.5, 0, REACH, k -> 1.5, ready::contains);
        }
        assertTrue(s.want.isEmpty());
        checkCover(s, 0.5, 0.5);
    }

    @Test
    void coarseSquaresStandInForMissingFineOnes() {
        checkCover(new Selection(0.5, 0.5, 0, REACH, k -> 1.5, k -> k.level() == TileKey.rootLevel(REACH)), 0.5, 0.5);
    }

    @Test
    void flyingHighNeedsFewerSquares() {
        int low = new Selection(0.5, 0.5, 0, REACH, k -> 1.5, k -> true).draw.size();
        int high = new Selection(0.5, 0.5, 1500, REACH, k -> 1.5, k -> true).draw.size();
        assertTrue(high < low, high + " < " + low);
    }

    @Test
    void zoomMakesTheViewFinerAndStillCovers() {
        Selection plain = new Selection(0.5, 0.5, 0, REACH, k -> 1.5, k -> true);
        Selection zoomed = new Selection(0.5, 0.5, 0, REACH, k -> k.minX() >= 0 ? 12 : 1.5, k -> true);
        assertTrue(zoomed.draw.size() > plain.draw.size());
        checkCover(zoomed, 0.5, 0.5);
    }

    @Test
    void theFarthestReachStaysAFewHundredSquares() {
        double reach = 262144 * 16;
        Selection s = new Selection(0.5, 0.5, 0, reach, k -> 1.5, k -> true);
        assertTrue(s.draw.size() < 1200, "drawn " + s.draw.size());
        for (double x = -reach * 0.7; x < reach * 0.7; x += 4099) assertEquals(1, over(s, x, x * 0.37), "at " + x);
    }

    @Test
    void cacheGivesBackWhatWasSavedAndSurvivesDamage(@TempDir Path root) throws Exception {
        TileKey key = new TileKey(2, -3, 5);
        TileGrid grid = TileGrid.sample(key, (x, z, cell, out) -> {
            out.y = x * 0.5f + z;
            out.rgb = x * 31 + z & 0xFFFFFF;
        });
        TileCache cache = TileCache.open(root, "world A");
        assertNull(cache.load(key));
        cache.save(key, grid);
        assertArrayEquals(grid.y(), cache.load(key).y());
        assertArrayEquals(grid.rgb(), cache.load(key).rgb());
        try (var files = Files.walk(root)) {
            Path file = files.filter(f -> f.toString().endsWith(".tile")).findFirst().orElseThrow();
            Files.write(file, new byte[] {1, 2, 3});
        }
        assertNull(cache.load(key));
        cache.save(key, grid);
        assertNull(TileCache.open(root, "world B").load(key));
        assertNull(TileCache.open(root, "world A").load(key), "what was kept for another terrain is deleted");
    }

    @Test
    void sparseSamplingKeepsThePointsItReads() {
        TileKey key = new TileKey(9, 0, 0);
        TileGrid g = TileGrid.sample(key, (x, z, cell, out) -> {
            out.y = x / (float) cell + 2 * z / (float) cell;
            out.rgb = 0x102030;
        });
        // A slope stays a slope between the points read.
        for (int j = 0; j < TileGrid.WIDTH; j++)
            for (int i = 0; i < TileGrid.WIDTH; i++) assertEquals((i - 1) + 2 * (j - 1), g.y()[j * TileGrid.WIDTH + i], 0.01);
        assertEquals(0x102030, g.rgb()[40]);
    }

    @Test
    void theWorldsOwnSettingsShapeTheFarLand() {
        TileKey key = new TileKey(6, 0, 0);
        float[] usual = TileGrid.sample(key, new TellusSource(new TerrainEngine(12345L, EngineSettings.defaults())).reader()).y();
        for (EngineSettings preset : new EngineSettings[] {EngineSettings.tall(), EngineSettings.highlands()}) {
            float[] other = TileGrid.sample(key, new TellusSource(new TerrainEngine(12345L, preset)).reader()).y();
            assertFalse(java.util.Arrays.equals(usual, other));
        }
    }

    @Test
    void partsOfTheLandStandInWhenNotAllAreReady() {
        int root = TileKey.rootLevel(REACH);
        TileKey child = new TileKey(root, 0, 0).child(0);
        Selection s = new Selection(0.5, 0.5, 0, REACH, k -> 1.5, k -> k.equals(child));
        assertTrue(s.draw.contains(child));
    }

    @Test
    void draftsAskForFewerPointsAndSayThatTheyAreDrafts() {
        int[] read = new int[1];
        boolean[] draft = new boolean[1];
        TerrainSource.Reader r = new TerrainSource.Reader() {
            @Override
            public void read(int x, int z, int cell, TerrainSource.Point out) {
                read[0]++;
                out.y = x * 0.5f;
            }

            @Override
            public void draft(boolean d) {
                draft[0] = d;
            }
        };
        for (int level : new int[] {0, 8, 10}) {
            TileGrid full = TileGrid.sample(new TileKey(level, 0, 0), r);
            int whole = read[0];
            read[0] = 0;
            TileGrid rough = TileGrid.sample(new TileKey(level, 0, 0), r, true);
            assertTrue(draft[0] && read[0] < whole / 2);
            read[0] = 0;
            // An even slope comes out the same from half the points.
            for (int i = 0; i < full.y().length; i++) assertEquals(full.y()[i], rough.y()[i], 1e-2);
        }
    }

    @Test
    void openWaterIsOneFaceOnTop() {
        TerrainSource.Reader sea = (x, z, cell, out) -> {
            out.y = 63;
            out.rgb = TerrainSource.WATER | 0x3F76C4;
        };
        // One top and the four skirts of 32 faces each.
        assertEquals((1 + 4 * 32) * 4, TileMesh.build(new TileKey(0, 0, 0), sea).vertices());
    }

    @Test
    void meshFromTheEngine() {
        TellusSource source = new TellusSource(new TerrainEngine(12345L, EngineSettings.defaults()));
        for (int level = 0; level <= 6; level += 3) { // one level per way of reading
            TileMesh m = TileMesh.build(new TileKey(level, 1, -1), source.reader());
            assertTrue(m.vertices() >= 4 * 32 * 4 && m.vertices() <= (3 * 32 * 32 + 4 * 32) * 4 && m.vertices() % 4 == 0);
            assertTrue(m.minY() > -1600 && m.maxY() < 800 && m.minY() < m.maxY());
        }
    }
}
