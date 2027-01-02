package dev.tellus.lod;

import dev.tellus.lod.core.Materials;
import dev.tellus.lod.core.Horizon;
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
import dev.tellus.lod.core.RealChunks;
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
    void ridgesHideOnlyWhatNoLineReaches() {
        Horizon h = new Horizon(0, 100, 0, 0, 0);
        // A wall 300 high at x 1000, wide across the view to the east.
        for (int z = -2000; z < 2000; z += 100) h.add(1000, z, 100, 300);
        assertFalse(h.hides(500, -50, 100, 80), "before the wall");
        assertTrue(h.hides(2000, -50, 100, 120), "low behind the wall");
        assertFalse(h.hides(2000, -50, 100, 900), "higher than the line over the wall");
        assertFalse(h.hides(-2100, -50, 100, 80), "the other way");
        assertFalse(h.hides(-50, -50, 100, 80), "under the eye");
    }

    /** For which parts of the way from a to b one is between lo and hi. */
    private static double[] over(double a, double b, double lo, double hi) {
        if (a == b) return a >= lo && a <= hi ? new double[] {0, 1} : new double[] {1, 0};
        double p = (lo - a) / (b - a), q = (hi - a) / (b - a);
        return new double[] {Math.min(p, q), Math.max(p, q)};
    }

    @Test
    void whatTheHorizonHidesNoLineReaches() {
        // Columns of ground of random heights; every square called hidden is checked by walking lines to it.
        int n = 64, c = 100;
        java.util.Random r = new java.util.Random(7);
        int hiddenSeen = 0;
        for (int round = 0; round < 20; round++) {
            float[][] y = new float[n][n];
            for (int i = 0; i < n; i++)
                for (int j = 0; j < n; j++) y[i][j] = 60 + (r.nextInt(9) == 0 ? r.nextInt(500) : r.nextInt(30)) + (i / 8 % 3 == 1 ? 200 : 0);
            double ex = 40 + r.nextInt(600), ez = 3000 + r.nextInt(400), ey = 70 + r.nextInt(400);
            Horizon h = new Horizon(ex, ey, ez, 0, 0);
            java.util.List<int[]> order = new java.util.ArrayList<>();
            for (int i = 0; i < n; i++) for (int j = 0; j < n; j++) order.add(new int[] {i, j});
            order.sort(java.util.Comparator.comparingDouble(a -> Math.hypot(
                    Math.max(0, Math.max(a[0] * c - ex, ex - a[0] * c - c)), Math.max(0, Math.max(a[1] * c - ez, ez - a[1] * c - c)))));
            for (int[] a : order) {
                boolean hidden = h.hides(a[0] * c, a[1] * c, c, y[a[0]][a[1]]);
                h.add(a[0] * c, a[1] * c, c, y[a[0]][a[1]]);
                if (!hidden) continue;
                hiddenSeen++;
                for (int s = 0; s < 12; s++) {
                    double tx = (a[0] + r.nextDouble()) * c, tz = (a[1] + r.nextDouble()) * c, ty = y[a[0]][a[1]];
                    // Exactly: for every column the part of the line over it, and its lowest point there.
                    boolean stopped = false;
                    for (int i = 0; i < n && !stopped; i++) {
                        for (int j = 0; j < n && !stopped; j++) {
                            if (i == a[0] && j == a[1]) continue;
                            double[] x = over(ex, tx, i * c, i * c + c), z = over(ez, tz, j * c, j * c + c);
                            double from = Math.max(0, Math.max(x[0], z[0])), to = Math.min(1, Math.min(x[1], z[1]));
                            if (from < to) stopped = Math.min(ey + (ty - ey) * from, ey + (ty - ey) * to) <= y[i][j];
                        }
                    }
                    assertTrue(stopped, "a line reaches a square called hidden, round " + round);
                }
            }
        }
        assertTrue(hiddenSeen > 100, "nothing was hidden: " + hiddenSeen);
    }

    @Test
    void qualitySetsItself() {
        AutoQuality q = new AutoQuality();
        long limit = 1000;
        // Fast and with room: up to the finest, one step a pause.
        for (int i = 0; i < 300; i++) q.update(0.5, 120, 260, 100, limit);
        assertEquals(AutoQuality.MOST, q.detail());
        // Slow: down to the coarsest.
        for (int i = 0; i < 300; i++) q.update(0.5, 12, 260, 100, limit);
        assertEquals(AutoQuality.LEAST, q.detail());
        // A game limited to 30 frames is not slow at 30.
        for (int i = 0; i < 300; i++) q.update(0.5, 30, 30, 100, limit);
        assertEquals(AutoQuality.MOST, q.detail());
        // No room: it does not grow into it.
        AutoQuality full = new AutoQuality();
        for (int i = 0; i < 200; i++) full.update(0.5, 120, 260, 700, limit);
        assertEquals(AutoQuality.START, full.detail());
        assertEquals(1, AutoQuality.forScreen(400));
        assertEquals(1.6, AutoQuality.forScreen(3000));
        assertEquals(2048, AutoQuality.budget(8192, 2048));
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
        TileKey key = new TileKey(11, 0, 0);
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
        TileKey key = new TileKey(8, 0, 0);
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
        for (int level : new int[] {0, 10, 12}) {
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
        // One top and the four skirts, each of one face as long as the edge.
        TileMesh m = TileMesh.build(new TileKey(0, 0, 0), sea);
        assertEquals(5 * 4, m.vertices());
        float round = 0;
        for (int q = 0; q < m.vertices(); q += 4) {
            if (m.pos()[q * 3 + 1] == m.pos()[q * 3 + 4] && m.pos()[q * 3 + 1] == m.pos()[q * 3 + 7]) continue; // (the top)
            float long0 = 0;
            for (int k : new int[] {0, 2}) {
                float lo = Float.MAX_VALUE, hi = -Float.MAX_VALUE;
                for (int v = q; v < q + 4; v++) {
                    lo = Math.min(lo, m.pos()[v * 3 + k]);
                    hi = Math.max(hi, m.pos()[v * 3 + k]);
                }
                long0 += hi - lo;
            }
            round += long0;
        }
        assertEquals(4 * 32, round, "the skirts go all round");
    }

    @Test
    void closeByTheBlocksOfTheGameAreChosen() {
        TellusSource source = new TellusSource(new TerrainEngine(12345L, EngineSettings.defaults()));
        for (int level = 0; level <= 6; level++) {
            TileKey key = new TileKey(level, 3, -2);
            TileGrid g = TileGrid.sample(key, source.reader());
            int textured = 0;
            for (int m : g.mat()) if (m != 0) textured++;
            // Up to some spacing every point has its blocks; wider, none.
            assertEquals(key.cell() <= TerrainSource.BLOCK_CELL ? g.mat().length : 0, textured, "level " + level);
            TileMesh mesh = TileMesh.build(key, g, source.reader());
            // Nothing stands up into the sky.
            for (int x = -40; x < 40; x += 7) {
                TileGrid far = TileGrid.sample(new TileKey(level, x, 5 * x), source.reader());
                for (float h : far.y()) assertTrue(h > -1100 && h < 800, "height " + h);
            }
            assertEquals(mesh.vertices(), mesh.mat().length);
            // Sorted by the way they look, and none before the edge of its group.
            assertEquals(mesh.vertices(), mesh.starts()[TileMesh.GROUPS]);
            for (int k = 0; k < TileMesh.BOTH; k++) {
                for (int v = mesh.starts()[k]; v < mesh.starts()[k + 1]; v++) {
                    float at = mesh.pos()[v * 3 + (k % 6 < 2 ? 1 : k % 6 < 4 ? 0 : 2)];
                    assertTrue(k % 2 == 0 ? at >= mesh.edges()[k] : at <= mesh.edges()[k], "group " + k);
                }
            }
            for (byte m : mesh.mat()) assertTrue((m & 127) < Materials.COUNT);
        }
        // A first quick picture has none.
        for (int m : TileGrid.sample(new TileKey(0, 3, -2), source.reader(), true).mat()) assertEquals(0, m);
    }

    @Test
    void treesStandOnTheirFeetAndSurviveTheCache(@TempDir Path root) throws Exception {
        TellusSource source = new TellusSource(new TerrainEngine(12345L, EngineSettings.defaults()));
        TerrainSource.Reader reader = source.reader();
        TileCache cache = TileCache.open(root, "trees");
        int found = 0;
        for (int x = 0; x < 400 && found < 5; x++) {
            TileKey key = new TileKey(0, x * 9, x * 4);
            TileGrid g = TileGrid.sample(key, reader);
            if (g.trees().count == 0) continue;
            found++;
            for (int t = 0; t < g.trees().count; t++) {
                int[] blocks = reader.tree(g.trees().at[t * TileGrid.Trees.EACH + 3]);
                assertTrue(blocks.length > 0 && blocks.length % TerrainSource.TREE_BLOCK == 0);
                for (int i = 0; i < blocks.length; i += TerrainSource.TREE_BLOCK) assertTrue(blocks[i + 1] >= 0 && Math.abs(blocks[i]) <= 14);
            }
            cache.save(key, g);
            TileGrid back = cache.load(key);
            assertEquals(g.trees().count, back.trees().count);
            assertArrayEquals(java.util.Arrays.copyOf(g.trees().at, g.trees().count * 5), java.util.Arrays.copyOf(back.trees().at, g.trees().count * 5));
            TileMesh m = TileMesh.build(key, g, reader);
            assertTrue(m.maxY() < 900 && m.vertices() < 400_000, "vertices " + m.vertices());
            for (int level = 2; level <= 3; level++) {
                TileKey wide = new TileKey(level, x * 9 >> level, x * 4 >> level);
                TileMesh far = TileMesh.build(wide, TileGrid.sample(wide, reader), reader);
                assertTrue(far.maxY() < 900 && far.vertices() < 400_000, "vertices " + far.vertices());
            }
        }
        assertTrue(found > 0);
    }

    @Test
    void theDiskCacheKeepsToItsLimit(@TempDir Path root) throws Exception {
        TellusSource source = new TellusSource(new TerrainEngine(12345L, EngineSettings.defaults()));
        TileGrid grid = TileGrid.sample(new TileKey(6, 0, 0), source.reader());
        TileCache cache = TileCache.open(root, "small").limit(40_000);
        for (int x = 0; x < 60; x++) cache.save(new TileKey(6, x, 0), grid);
        long total;
        try (var files = java.nio.file.Files.walk(root)) {
            total = files.filter(java.nio.file.Files::isRegularFile).mapToLong(f -> f.toFile().length()).sum();
        }
        assertTrue(total > 0 && total <= 40_000 + 40_000 / 8 + 20_000, "bytes " + total);
        assertTrue(cache.load(new TileKey(6, 59, 0)) != null, "the newest stays");
    }

    @Test
    void realChunksLieOverTheSquare(@TempDir Path root) throws Exception {
        TellusSource source = new TellusSource(new TerrainEngine(12345L, EngineSettings.defaults()));
        TileKey key = new TileKey(0, 0, 0);
        RealChunks.Chunk c = RealChunks.Chunk.empty();
        java.util.Arrays.fill(c.y(), (short) 500);
        java.util.Arrays.fill(c.mat(), (short) Materials.cell(1, 2));
        c.from()[17] = 503;
        c.to()[17] = 506;
        c.leaf()[17] = (byte) Materials.OAK_LEAVES;
        c.stem()[17] = (byte) Materials.OAK_LOG;
        RealChunks real = new RealChunks(root);
        assertTrue(real.put(0, 0, c), "new");
        assertTrue(!real.put(0, 0, c), "no news the second time");
        real.save();
        real = new RealChunks(root);
        assertTrue(real.get(0, 0) != null && real.get(0, 0).to()[17] == 506 && real.get(5, 5) == null, "read back");
        TileGrid grid = TileGrid.sample(key, source.reader());
        grid.trees().add(1, 1, 500, 0, 0);
        grid.trees().add(25, 25, 500, 0, 0);
        int trees = grid.trees().count;
        RealChunks.Cover cover = real.apply(key, grid);
        int at = 2 * TileGrid.WIDTH + 2; // (the column at 1, 1)
        assertTrue(cover != null && cover.real[at] && grid.y()[at] == 500 && cover.to[at] == 506, "laid over");
        assertTrue(grid.trees().count < trees, "worked-out trees of the chunk go");
        TileMesh mesh = TileMesh.build(key, grid, source.reader(), cover);
        assertTrue(mesh.maxY() >= 506, "the crown is drawn: " + mesh.maxY());
        assertTrue(real.apply(new TileKey(5, 0, 0), grid) == null, "not for coarse squares");
    }

    @Test
    void joinedTreeFacesCoverTheSame() {
        // Two by two by two leaves: 24 faces of a block each become six of four.
        int[] blocks = new int[8 * 5];
        for (int i = 0; i < 8; i++) {
            blocks[i * 5] = i & 1;
            blocks[i * 5 + 1] = i >> 1 & 1;
            blocks[i * 5 + 2] = i >> 2;
            blocks[i * 5 + 3] = Materials.OAK_LEAVES;
        }
        int[] f = dev.tellus.lod.core.TreeFaces.of(blocks);
        assertTrue(f.length == 6 * dev.tellus.lod.core.TreeFaces.EACH, "faces " + f.length / 8);
        for (int i = 0; i < f.length; i += 8) {
            long area = 1;
            for (int k = 0; k < 3; k++) area *= Math.max(1, f[i + 4 + k] - f[i + 1 + k]);
            assertTrue(area == 32 * 32, "area " + area);
        }
    }

    @Test
    void aWideCellShowsWhatMostOfItIs() throws Exception {
        RealChunks.Chunk c = RealChunks.Chunk.empty();
        java.util.Arrays.fill(c.y(), (short) 100);
        java.util.Arrays.fill(c.mat(), (short) Materials.cell(1, 2));
        java.util.Arrays.fill(c.rgb(), 0x406020);
        // A lone stone where the cell begins, and a crown over most of it but not there.
        c.mat()[0] = (short) Materials.cell(5, 5);
        c.y()[0] = 104;
        for (int z = 0; z < 4; z++) {
            for (int x = 1; x < 4; x++) {
                c.from()[z * 16 + x] = 103;
                c.to()[z * 16 + x] = 107;
            }
        }
        RealChunks real = new RealChunks(null);
        real.put(0, 0, c);
        TileGrid grid = new TileGrid(new float[TileGrid.WIDTH * TileGrid.WIDTH], new int[TileGrid.WIDTH * TileGrid.WIDTH],
                new int[TileGrid.WIDTH * TileGrid.WIDTH], new TileGrid.Trees());
        RealChunks.Cover cover = real.apply(new TileKey(2, 0, 0), grid);
        int at = TileGrid.WIDTH + 1;
        assertEquals(Materials.cell(1, 2), grid.mat()[at] & 0xFFFF);
        assertEquals(100, grid.y()[at]);
        assertEquals(0x406020, grid.rgb()[at]);
        assertTrue(cover.to[at] == 107 && cover.from[at] == 103, "crowned");
    }

    @Test
    void meshFromTheEngine() {
        TellusSource source = new TellusSource(new TerrainEngine(12345L, EngineSettings.defaults()));
        for (int level = 2; level <= 8; level += 3) { // one level per way of reading
            TileMesh m = TileMesh.build(new TileKey(level, 1, -1), source.reader());
            assertTrue(m.vertices() >= 5 * 4 && m.vertices() <= (3 * 32 * 32 + 4 * 32) * 4 && m.vertices() % 4 == 0);
            assertTrue(m.minY() > -1600 && m.maxY() < 800 && m.minY() < m.maxY());
        }
    }
}
