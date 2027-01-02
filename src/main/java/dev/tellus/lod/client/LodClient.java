package dev.tellus.lod.client;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.shaders.FogShape;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexBuffer;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.tellus.lod.TellusLod;
import dev.tellus.lod.core.AutoQuality;
import dev.tellus.lod.core.Horizon;
import dev.tellus.lod.core.TileMesh;
import dev.tellus.lod.core.Selection;
import dev.tellus.lod.core.TerrainSource;
import dev.tellus.lod.core.TileCache;
import dev.tellus.lod.core.TileKey;
import dev.tellus.lod.core.ZoomSharpness;
import dev.tellus.lod.source.TellusSource;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.client.Camera;
import net.minecraft.client.renderer.FogRenderer;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.material.FogType;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.ModList;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RegisterClientReloadListenersEvent;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import net.minecraft.world.inventory.InventoryMenu;
import net.neoforged.neoforge.client.event.CustomizeGuiOverlayEvent;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;
import net.neoforged.neoforge.client.event.RegisterShadersEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.client.event.ViewportEvent;
import net.neoforged.neoforge.client.gui.ConfigurationScreen;
import net.neoforged.neoforge.client.gui.IConfigScreenFactory;
import net.neoforged.neoforge.common.NeoForge;
import dev.tellus.lod.core.RealChunks;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.level.chunk.LevelChunk;
import net.neoforged.neoforge.event.level.ChunkEvent;
import org.joml.Matrix4f;
import org.lwjgl.glfw.GLFW;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.Set;
import java.util.List;

/** Ties the far terrain to the game: draws it behind the chunks, right after the sky. */
public final class LodClient {
    /**
     * A square is split while nearer than this many of its own sizes. The first picture is made at this much; what the
     * sharpness of the settings asks beyond it is prepared after.
     */
    private static final double FIRST_DETAIL = 1.5;
    private static final double MOST_ZOOM = 100;
    private static final double HAZE_BLOCKS = 40_000;
    /** Past this zoom, what is out of view is kept only as fine as the first picture: the memory is for what is seen. */
    private static final double NARROW_ZOOM = 2;
    /** How much is made fine beyond each side of the screen, as a part of half its width. */
    private static final double OVERSCAN = 0.15;
    private static final ZoomSharpness SHARPNESS = new ZoomSharpness();
    private static final AutoQuality QUALITY = new AutoQuality();
    /** MB for squares on the video card when it sets itself; 0 until asked. */
    private static int autoBudget;
    private static long frameNanos;
    private static final KeyMapping TOGGLE = new KeyMapping("key.tellus_lod.toggle",
            InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_K, "key.categories.tellus_lod");

    private static ShaderInstance shader, shrink;
    /** Memory of the video card in MB, 0 where not told. */
    private static long videoMb;
    /** Cells up to this are not asked for where the game's chunks cover all of their square. */
    private static final int COVERED_LEVEL = 2;
    private static final long CHOOSE_NANOS = 120_000_000;
    private static Selection chosen;
    private static TileStore chosenFor;
    private static long chosenNanos;
    private static Vec3 chosenFrom = Vec3.ZERO;
    private static double chosenZoom;
    private static long chosenArrivals;
    /** The squares of the choice that no hill hides, as seen from {@link #seenFrom}. */
    private static final List<TileKey> seen = new ArrayList<>();
    private static Selection seenOf;
    private static Vec3 seenFrom = Vec3.ZERO;
    /** How far a crown may reach over the edge of its square. */
    private static final int TREE_REACH = 14;
    private static TileStore store;
    /** Chunks of the game not looked at yet. (Filled and emptied on the client's thread.) */
    private static final ArrayDeque<LevelChunk> CHUNKS = new ArrayDeque<>();
    private static final int MOST_CHUNKS_WAITING = 8000;
    /** A tick gives this long to looking at chunks. */
    private static final long CHUNK_NANOS = 2_000_000;
    private static int around;
    private static Level storeLevel;
    private static long frame;
    private static int drawn, wanted, hidden;
    private static long vertices;
    /** The squares of the last frame that stood behind mountains. */
    private static final Set<TileKey> unseen = new HashSet<>();
    private static double lastZoom = 1;
    private static final double FAST = 20, AHEAD_SECONDS = 4;
    private static Vec3 lastEye, velocity = Vec3.ZERO;
    private static long lastNanos;

    private LodClient() {}

    public static void init(IEventBus modBus, ModContainer container) {
        container.registerConfig(ModConfig.Type.CLIENT, LodConfig.SPEC);
        container.registerExtensionPoint(IConfigScreenFactory.class, ConfigurationScreen::new);
        dev.tellus.lod.report.Report.init(modBus);
        modBus.addListener((RegisterKeyMappingsEvent e) -> e.register(TOGGLE));
        modBus.addListener(LodClient::shaders);
        // (Another resource pack moves the pictures on the sheet: the squares are built with their places.)
        modBus.addListener((RegisterClientReloadListenersEvent e) ->
                e.registerReloadListener((ResourceManagerReloadListener) manager -> drop()));
        NeoForge.EVENT_BUS.addListener(LodClient::render);
        NeoForge.EVENT_BUS.addListener(LodClient::fog);
        NeoForge.EVENT_BUS.addListener(LodClient::tick);
        NeoForge.EVENT_BUS.addListener(LodClient::debug);
        NeoForge.EVENT_BUS.addListener((ChunkEvent.Load e) -> chunk(e));
        // (Once more when it goes: with what was built or cut meanwhile.)
        NeoForge.EVENT_BUS.addListener((ChunkEvent.Unload e) -> chunk(e));
        NeoForge.EVENT_BUS.addListener((ClientPlayerNetworkEvent.LoggingOut e) -> {
            drop();
            CHUNKS.clear();
        });
    }

    private static void shaders(RegisterShadersEvent event) {
        try {
            event.registerShader(new ShaderInstance(event.getResourceProvider(),
                    ResourceLocation.fromNamespaceAndPath(TellusLod.MODID, "lod"), DefaultVertexFormat.POSITION_COLOR), s -> shader = s);
            event.registerShader(new ShaderInstance(event.getResourceProvider(),
                    ResourceLocation.fromNamespaceAndPath(TellusLod.MODID, "shrink"), DefaultVertexFormat.POSITION), s -> shrink = s);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static void tick(ClientTickEvent.Post event) {
        readChunks();
        while (TOGGLE.consumeClick()) {
            boolean on = !LodConfig.ENABLED.get();
            LodConfig.ENABLED.set(on);
            LodConfig.ENABLED.save();
            Minecraft mc = Minecraft.getInstance();
            if (mc.player != null) mc.player.displayClientMessage(Component.translatable(on ? "tellus_lod.on" : "tellus_lod.off"), true);
        }
    }

    /** Lets the far terrain go, to be taken up anew with the settings as they now are. */
    static void reload() {
        drop();
    }

    private static void drop() {
        if (store != null) store.close();
        store = null;
        storeLevel = null;
        Smoother.close();
        chosen = null;
        chosenFor = null;
        seenOf = null;
        seen.clear();
    }

    /**
     * The store of the world being shown, or null when there is nothing to read: only the overworld of a world of this
     * computer (also opened to the LAN) that Tellus Orogeny generates. A client of a server knows no seed and gets none.
     */
    private static TileStore store() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level != storeLevel) {
            drop();
            storeLevel = mc.level;
            MinecraftServer server = mc.getSingleplayerServer();
            if (mc.level != null && server != null && mc.level.dimension() == Level.OVERWORLD && ModList.get().isLoaded("tellus_orogeny")) {
                TerrainSource source = TellusSource.of(server.overworld());
                if (source != null) {
                    int threads = LodConfig.THREADS.get();
                    store = new TileStore(source, LodConfig.DISK_CACHE.get() ? cache(server) : null, real(server),
                            threads > 0 ? threads : threads(Runtime.getRuntime().availableProcessors()));
                }
            }
        }
        return store;
    }

    /** In the world's own folder: it goes when the world is deleted. */
    private static TileCache cache(MinecraftServer server) {
        try {
            return TileCache.open(server.getWorldPath(LevelResource.ROOT).resolve("tellus_lod"), TellusSource.fingerprint(server.overworld())
                    + "|" + version("tellus_orogeny") + "|" + version(TellusLod.MODID))
                    .limit((long) LodConfig.DISK_MB.get() << 20);
        } catch (IOException | RuntimeException e) {
            TellusLod.LOGGER.warn("Far terrain will not be kept on disk", e);
            return null;
        }
    }

    private static RealChunks real(MinecraftServer server) {
        try {
            if (LodConfig.DISK_CACHE.get()) return new RealChunks(server.getWorldPath(LevelResource.ROOT).resolve("tellus_lod_chunks"));
        } catch (IOException | RuntimeException e) {
            TellusLod.LOGGER.warn("Chunks will not be kept on disk", e);
        }
        try {
            return new RealChunks(null);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** A chunk of the game came or goes: it is looked at on the next ticks, a few at a time. */
    private static void chunk(ChunkEvent event) {
        if (event.getLevel() instanceof ClientLevel level && event.getChunk() instanceof LevelChunk chunk
                && level.dimension() == Level.OVERWORLD && CHUNKS.size() < MOST_CHUNKS_WAITING) {
            CHUNKS.add(chunk);
        }
    }

    private static void readChunks() {
        if (store == null) {
            // (A world that was looked at and has no far terrain: its chunks are not to pile up and stay in memory.)
            Level level = Minecraft.getInstance().level;
            if (level == null || level == storeLevel) CHUNKS.clear();
            return;
        }
        long start = System.nanoTime();
        for (LevelChunk c; System.nanoTime() - start < CHUNK_NANOS && (c = CHUNKS.poll()) != null; ) {
            if (c.getLevel() == storeLevel) store.chunk(c.getPos().x, c.getPos().z, ChunkReader.read(storeLevel, c));
        }
        lookAround();
        store.keep();
    }

    /**
     * One more chunk around the player each tick, round and round: what was built or cut since it came is then seen
     * too. (The game does not tell of chunks left behind by a jump.)
     */
    private static void lookAround() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level != storeLevel || mc.level.dimension() != Level.OVERWORLD) return;
        int reach = mc.options.getEffectiveRenderDistance(), side = 2 * reach + 1;
        int i = around++ % (side * side);
        LevelChunk c = mc.level.getChunkSource().getChunkNow(mc.player.chunkPosition().x + i % side - reach,
                mc.player.chunkPosition().z + i / side - reach);
        if (c != null) store.chunk(c.getPos().x, c.getPos().z, ChunkReader.read(storeLevel, c));
    }

    private static String version(String mod) {
        return ModList.get().getModContainerById(mod).orElseThrow().getModInfo().getVersion().toString();
    }

    private static double reach() {
        return LodConfig.DISTANCE.get() * 16.0;
    }

    private static void render(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_SKY || shader == null) return;
        if (!LodConfig.ENABLED.get()) {
            // Switched off: nothing more is worked out, or it would pile up unused.
            if (store != null) store.request(new java.util.ArrayList<>());
            return;
        }
        TileStore tiles = store();
        if (tiles == null) return;
        frame++;
        Minecraft mc = Minecraft.getInstance();
        Vec3 eye = event.getCamera().getPosition();
        // The game's projection with its own far end: depth alone changes, so view bobbing and zoom stay.
        float near = 6, far = (float) (reach() * 2 + 4096);
        float a = -(far + near) / (far - near), b = -2 * far * near / (far - near);
        Matrix4f projection = new Matrix4f(event.getProjectionMatrix());
        projection.m02(-a * projection.m03());
        projection.m12(-a * projection.m13());
        projection.m22(-a * projection.m23());
        projection.m32(-a * projection.m33() + b);

        // Not the game's frustum: that one ends at the game's render distance.
        Frustum frustum = new Frustum(event.getModelViewMatrix(), projection);
        frustum.prepare(eye.x, eye.y, eye.z);

        // Through a zoom (a mod or the spyglass) far things look near: what is in view is made finer by as much.
        double zoom = zoom(event.getProjectionMatrix().m11());
        lastZoom = zoom;
        boolean auto = LodConfig.AUTO.get();
        if (autoBudget == 0) {
            videoMb = videoMemory();
            autoBudget = AutoQuality.budget(videoMb, Runtime.getRuntime().maxMemory() >> 20);
        }
        long limit = (long) (auto ? autoBudget : LodConfig.MEMORY.get()) << 20;
        // (More pixels on the screen, finer land: a block of it stays about as large to the eye.)
        double screenFactor = AutoQuality.forScreen(mc.getMainRenderTarget().height / 2.0 * event.getProjectionMatrix().m11() / zoom);
        double detail = (auto ? QUALITY.detail() : LodConfig.DETAIL.get()) * screenFactor, above = Math.max(0, eye.y - 200);
        double sharp = SHARPNESS.detail(detail, zoom), aside = zoom > NARROW_ZOOM ? FIRST_DETAIL : detail;
        // A little more than the screen is made fine, so that moving the view does not show coarse edges.
        double margin = OVERSCAN / Math.abs(projection.m00());
        double covered = mc.options.getEffectiveRenderDistance() * 16 * 0.75;
        // Which squares to draw is chosen anew a few times a second only: with thousands of them, doing it every frame
        // took more of the frame than drawing them.
        Selection s = chosen;
        long now = System.nanoTime();
        if (s == null || chosenFor != tiles || now - chosenNanos > (tiles.busy() || tiles.arrivals() != chosenArrivals ? CHOOSE_NANOS : 4 * CHOOSE_NANOS) || chosenFrom.distanceToSqr(eye) > 256
                || Math.abs(chosenZoom - zoom) > 0.05) {
            s = new Selection(eye.x, eye.z, above, reach(),
                    // (The finest cells would lie wholly under the game's chunks there and never be seen.)
                    k -> k.level() <= COVERED_LEVEL && farthest(k, eye) < covered ? 0
                            : zoom <= 1 ? detail : nearView(frustum, k, eye, margin) ? sharp : aside, tiles::has);
            // What lies in a hidden square is not seen either. Through a zoom, where the finest squares are asked for in
            // thousands, they are not made; else they wait until all that is seen is there.
            if (zoom > 1) s.want.removeIf(w -> unseen(w.key()));
            long size = tiles.averageBytes() * (s.draw.size() + s.keep.size() + s.want.size());
            SHARPNESS.fit(detail, zoom, size, limit);
            // (Through a zoom the sharpness of the view has its own rule.)
            if (auto && zoom <= 1) {
                int cap = mc.options.framerateLimit().get();
                // (With vertical sync no more frames come than the screen shows: that is then all there is to have.)
                if (mc.options.enableVsync().get() && mc.getWindow().getRefreshRate() > 0) cap = Math.min(cap, mc.getWindow().getRefreshRate());
                QUALITY.update((now - frameNanos) / 1e9, mc.getFps(), cap, size, limit);
            }
            frameNanos = now;

            // What is in view is prepared first; the rest after it.
            for (int i = 0; i < s.want.size(); i++) {
                Selection.Want w = s.want.get(i);
                TileKey k = w.key();
                boolean seen = inView(frustum, k);
                double urgency = seen ? w.urgency() : w.urgency() * 3 + 0.5;
                // What only sharpens waits until the whole first picture is there.
                if (!(zoom > 1 && seen) && sharpensOnly(k, eye, above)) urgency += 100;
                if (unseen(k)) urgency += 200;
                s.want.set(i, new Selection.Want(k, urgency));
            }

            // Flying, climbing or diving fast, what will be near in a few seconds is prepared next to what is near now.
            Vec3 speed = speed(eye);
            if (speed.lengthSqr() > FAST * FAST) {
                double px = eye.x + speed.x * AHEAD_SECONDS, pz = eye.z + speed.z * AHEAD_SECONDS;
                double high = Math.max(0, eye.y + speed.y * AHEAD_SECONDS - 200);
                for (Selection.Want w : new Selection(px, pz, high, reach(), k -> detail, tiles::has).want) {
                    s.want.add(new Selection.Want(w.key(), w.urgency() + 0.5));
                }
            }
            // Drafts that are shown (or stand ready) are made in full once nothing is missing.
            refine(tiles, frustum, s.draw, eye, above, s.want);
            refine(tiles, frustum, s.keep, eye, above, s.want);
            wanted = s.want.size();
            tiles.request(s.want);
            chosen = s;
            chosenFor = tiles;
            chosenNanos = now;
            chosenFrom = eye;
            chosenZoom = zoom;
            chosenArrivals = tiles.arrivals();
            // From near to far, so that what stands in front can hide what is behind it.
            s.draw.sort(Comparator.comparingDouble(k -> k.distance(eye.x, eye.z)));
        }
        tiles.upload(frame, LodConfig.UPLOAD.get());
        for (TileKey k : s.keep) {
            TileStore.Tile t = tiles.get(k);
            if (t != null) t.used = frame;
        }

        float[] fog = RenderSystem.getShaderFogColor();
        float sunk = mc.options.getEffectiveRenderDistance() * 16;
        shader.safeGetUniform("LodFogColor").set(fog[0], fog[1], fog[2], 1);
        shader.safeGetUniform("LodTrees").set(sunk);
        shader.safeGetUniform("LodRange").set(sunk, (float) reach() * 0.6f, (float) reach());

        // (Haze thickens over some tens of kilometres, more slowly seen from high up, where the air is thin.)
        shader.safeGetUniform("LodHaze").set((float) (HAZE_BLOCKS + 2 * above), LodConfig.HAZE.get() / 100f);
        double curve = LodConfig.CURVATURE.get() == 0 ? 0 : 1 / (2000.0 * LodConfig.CURVATURE.get());
        shader.safeGetUniform("LodRich").set(LodConfig.COLOUR.get() / 100f);
        shader.safeGetUniform("LodCurve").set((float) curve);

        var screen = mc.getMainRenderTarget();
        float scale = switch (LodConfig.RESOLUTION.get()) {
            case HALF -> 0.5f;
            case NORMAL -> 1;
            case DOUBLE -> 2;
            case AUTO -> videoMb == 0 && (long) screen.width * screen.height > 1_500_000 ? 0.5f : 1;
        };
        boolean edges = switch (LodConfig.SMOOTH.get()) {
            case ON -> true;
            case OFF -> false;
            case AUTO -> videoMb > 0;
        };
        boolean apart = scale != 1 || edges;
        if (apart) Smoother.begin(screen, scale, edges);
        var sheet = mc.getTextureManager().getTexture(InventoryMenu.BLOCK_ATLAS);
        sheet.setBlurMipmap(false, mc.options.mipmapLevels().get() > 0);
        RenderSystem.setShaderTexture(0, sheet.getId());
        Palette p = tiles.palette();
        RenderSystem.setShaderTexture(3, p.places.getId());
        shader.safeGetUniform("LodSprite").set(p.width, p.height);
        shader.safeGetUniform("LodGrass").set(p.fringeU, p.fringeV);
        RenderSystem.enableDepthTest();
        RenderSystem.depthFunc(GL11.GL_LEQUAL);
        RenderSystem.depthMask(true);
        RenderSystem.disableBlend();
        RenderSystem.disableCull();
        drawn = 0;
        mc.gameRenderer.lightTexture().turnOnLightLayer();
        // Under water, in lava or snow one sees a few blocks: the far land would show through them. It is still prepared.
        boolean submerged = event.getCamera().getFluidInCamera() != FogType.NONE || blind(event.getCamera());
        // Hills are tried anew only for a new choice or after a step: standing still it comes out the same. Hidden
        // squares are only not drawn: they stay ready for the next look.
        if (seenOf != s || seenFrom.distanceToSqr(eye) > 1) {
            seenOf = s;
            seenFrom = eye;
            seen.clear();
            unseen.clear();
            Horizon horizon = new Horizon(eye.x, eye.y, eye.z, curve, sunk * 2);
            for (TileKey k : s.draw) {
                TileStore.Tile t = tiles.get(k);
                if (t == null) continue;
                boolean behind = horizon.hides(k.minX(), k.minZ(), k.size(), t.maxY);
                double piece = (double) k.size() / TileMesh.PIECES;
                for (int i = 0; i < t.floors.length; i++) {
                    horizon.add(k.minX() + i % TileMesh.PIECES * piece, k.minZ() + i / TileMesh.PIECES * piece, piece, t.floors[i]);
                }
                if (behind) unseen.add(k);
                else seen.add(k);
            }
            hidden = unseen.size();
        }
        for (TileKey k : s.draw) {
            TileStore.Tile t = tiles.get(k);
            if (t != null) t.used = frame;
        }
        if (!submerged && !seen.isEmpty()) {
            Arena arena = tiles.arena();
            RenderSystem.setShaderTexture(4, arena.places());
            // (Where the eye is, in two parts: far from the middle of the world one float is not fine enough.)
            double bigX = Math.floor(eye.x / 1024) * 1024, bigZ = Math.floor(eye.z / 1024) * 1024;
            shader.safeGetUniform("LodEyeBig").set((float) bigX, 0, (float) bigZ);
            shader.safeGetUniform("LodEye").set((float) (eye.x - bigX), (float) eye.y, (float) (eye.z - bigZ));
            for (TileKey k : seen) {
                TileStore.Tile t = tiles.get(k);
                if (t == null) continue;
                // (Bent land lies lower: the box that is looked for reaches down by as much.)
                double nearest = k.distance(eye.x, eye.z), farthest = nearest + k.size() * 1.5;
                if (!frustum.isVisible(new AABB(k.minX() - TREE_REACH, t.minY - farthest * farthest * curve, k.minZ() - TREE_REACH,
                        k.minX() + k.size() + TREE_REACH, t.maxY - nearest * nearest * curve, k.minZ() + k.size() + TREE_REACH))) continue;
                // Only the faces that look this way; and no trees nor plants where the game's chunks cover the whole square.
                boolean trees = farthest(k, eye) + TREE_REACH * 1.5 > sunk;
                int from = -1;
                for (int g = 0; g <= TileMesh.GROUPS; g++) {
                    boolean show = g < TileMesh.GROUPS && t.starts[g + 1] > t.starts[g] && (trees || g < TileMesh.TREES)
                            && faces(t.edges, g, eye.x - k.minX(), eye.y, eye.z - k.minZ(), curve > 0);
                    if (show && from < 0) from = t.starts[g];
                    // (Parts beside each other go as one; an empty one between them does not matter.)
                    if (!show && from >= 0 && (g == TileMesh.GROUPS || t.starts[g + 1] > t.starts[g])) {
                        arena.add(t.place, from, t.starts[g]);
                        from = -1;
                    }
                }
                drawn++;
            }
            shader.setDefaultUniforms(VertexFormat.Mode.QUADS, event.getModelViewMatrix(), projection, mc.getWindow());
            shader.apply();
            vertices = arena.draw();
            shader.clear();
        }
        VertexBuffer.unbind();
        mc.gameRenderer.lightTexture().turnOffLightLayer();
        RenderSystem.enableCull();
        // The chunks of the game come over all of it, whatever their depth.
        if (apart) Smoother.end(screen, shrink);
        else RenderSystem.clear(GL11.GL_DEPTH_BUFFER_BIT, Minecraft.ON_OSX);
        tiles.trim(limit, frame);
    }

    /**
     * Two fifths of the processor, two at least and six at most: the game, its chunks and its frames need the rest,
     * or the frames come in jerks.
     */
    private static int threads(int processors) {
        return Math.max(2, Math.min(6, processors * 2 / 5));
    }

    /** Whether some face of the group can be seen from there: x and z from the corner of the square. */
    private static boolean faces(float[] edges, int g, double x, double y, double z, boolean bent) {
        if (g == TileMesh.BOTH) return true;
        double at = switch (g % 6 / 2) {
            case 0 -> y;
            case 1 -> x;
            default -> z;
        };
        if (g % 6 < 2) {
            if (bent) return true;
            // (Under the game's chunks the land is sunk by up to twelve blocks.)
            return g % 2 == 0 ? at > edges[g] - 13 : at < edges[g];
        }
        return g % 2 == 0 ? at > edges[g] : at < edges[g];
    }

    /** The memory of the video card in MB, where the driver tells it; else 0. */
    private static long videoMemory() {
        var has = GL.getCapabilities();
        int kb = 0;
        if (has.GL_NVX_gpu_memory_info) {
            kb = GL11.glGetInteger(0x9047); // (dedicated)
        } else if (has.GL_ATI_meminfo) {
            int[] free = new int[4];
            GL11.glGetIntegerv(0x87FB, free); // (free for buffers)
            kb = free[0];
        }
        // (Some drivers answer with nonsense: less than nothing, or more than any card has. Then it is not told.)
        long mb = kb / 1024;
        return mb > 0 && mb <= 256 * 1024 ? mb : 0;
    }

    /** How many times the view is magnified against the field of view set in the options; 1 when it is not. */
    private static double zoom(float projectionScale) {
        double usual = 1 / Math.tan(Math.toRadians(Minecraft.getInstance().options.fov().get()) / 2);
        double zoom = projectionScale / usual;
        // (Small changes, as of running, are none. Past the limit the finest squares are reached anyway.)
        return zoom < 1.3 ? 1 : Math.min(zoom, MOST_ZOOM);
    }

    /** Whether the square, or one it is a part of, was hidden. */
    private static boolean unseen(TileKey k) {
        if (unseen.isEmpty()) return false;
        for (int level = k.level(), x = k.x(), z = k.z(); level <= TileKey.MAX_LEVEL; level++, x >>= 1, z >>= 1) {
            if (unseen.contains(new TileKey(level, x, z))) return true;
        }
        return false;
    }

    /** Horizontal distance to the farthest corner of a square. */
    private static double farthest(TileKey k, Vec3 eye) {
        return Math.hypot(Math.max(eye.x - k.minX(), k.minX() + k.size() - eye.x),
                Math.max(eye.z - k.minZ(), k.minZ() + k.size() - eye.z));
    }

    private static boolean inView(Frustum frustum, TileKey k) {
        return frustum.isVisible(new AABB(k.minX(), -512, k.minZ(), k.minX() + k.size(), 2032, k.minZ() + k.size()));
    }

    private static void refine(TileStore tiles, Frustum frustum, List<TileKey> keys, Vec3 eye, double above,
                               List<Selection.Want> want) {
        for (TileKey k : keys) {
            TileStore.Tile t = tiles.get(k);
            if (t == null || !t.draft) continue;
            double near = Math.hypot(k.distance(eye.x, eye.z), above) / k.size();
            want.add(new Selection.Want(k, 200 + (inView(frustum, k) ? near : near * 3 + 0.5)));
        }
    }

    /** Like {@link #inView}, with room around the screen that grows with the distance. */
    private static boolean nearView(Frustum frustum, TileKey k, Vec3 eye, double margin) {
        double m = margin * Math.hypot(k.distance(eye.x, eye.z), Math.max(0, eye.y - 200));
        return frustum.isVisible(new AABB(k.minX() - m, -512 - m, k.minZ() - m,
                k.minX() + k.size() + m, 2032 + m, k.minZ() + k.size() + m));
    }

    /** Blocks per second, smoothed over about half a second. */
    private static Vec3 speed(Vec3 eye) {
        long now = System.nanoTime();
        double seconds = (now - lastNanos) / 1e9;
        if (lastEye == null || seconds > 1 || eye.distanceTo(lastEye) > 500) velocity = Vec3.ZERO; // (a jump is no flight)
        else if (seconds > 0) velocity = velocity.lerp(eye.subtract(lastEye).scale(1 / seconds), Math.min(1, seconds * 2));
        lastEye = eye;
        lastNanos = now;
        return velocity;
    }

    /** Whether the first, coarse picture would do without this square. */
    private static boolean sharpensOnly(TileKey k, Vec3 eye, double above) {
        if (k.level() >= TileKey.rootLevel(reach())) return false;
        TileKey parent = new TileKey(k.level() + 1, Math.floorDiv(k.x(), 2), Math.floorDiv(k.z(), 2));
        return Math.hypot(parent.distance(eye.x, eye.z), above) >= FIRST_DETAIL * parent.size();
    }

    /** Blindness and darkness take the sight away: then neither is their fog lifted nor far land drawn. */
    private static boolean blind(Camera camera) {
        return camera.getEntity() instanceof LivingEntity living
                && (living.hasEffect(MobEffects.BLINDNESS) || living.hasEffect(MobEffects.DARKNESS));
    }

    /** The game hides its last chunks in fog; with land behind them that fog would be a wall in front of it. */
    private static void fog(ViewportEvent.RenderFog event) {
        if (store == null || !LodConfig.ENABLED.get() || event.getType() != FogType.NONE || event.getMode() != FogRenderer.FogMode.FOG_TERRAIN
                || blind(event.getCamera())) return;
        event.setNearPlaneDistance((float) reach() * 0.6f);
        event.setFarPlaneDistance((float) reach());
        event.setFogShape(FogShape.CYLINDER);
        event.setCanceled(true);
    }

    /**
     * What the mod is doing, a line to a thing, for the report ({@link dev.tellus.lod.report.Report}).
     */
    public static List<String> diagnostics() {
        List<String> out = new ArrayList<>();
        out.add("enabled " + LodConfig.ENABLED.get() + ", distance " + LodConfig.DISTANCE.get() + ", auto " + LodConfig.AUTO.get()
                + ", sharpness " + LodConfig.DETAIL.get() + ", memory_mb " + LodConfig.MEMORY.get() + ", resolution " + LodConfig.RESOLUTION.get()
                + ", smooth " + LodConfig.SMOOTH.get() + ", haze " + LodConfig.HAZE.get() + ", colour " + LodConfig.COLOUR.get()
                + ", curvature " + LodConfig.CURVATURE.get() + ", threads " + LodConfig.THREADS.get() + ", disk " + LodConfig.DISK_CACHE.get());
        if (store == null) {
            out.add("no far terrain in this world");
            return out;
        }
        out.add("drawn " + drawn + " (" + vertices / 1000 + "k vertices), hidden " + hidden + ", waiting " + wanted
                + ", zoom " + String.format("%.1f", lastZoom) + ", video memory told " + videoMb + " MB");
        out.add(store.stats());
        out.add("quality now: sharpness " + String.format("%.2f", QUALITY.detail()) + ", budget " + autoBudget + " MB");
        return out;
    }

    private static void debug(CustomizeGuiOverlayEvent.DebugText event) {
        if (!Minecraft.getInstance().getDebugOverlay().showDebugScreen()) return;
        if (store == null) {
            event.getLeft().add("Tellus LOD: no Tellus Orogeny world of this computer");
            return;
        }
        event.getLeft().add("Tellus LOD: " + (LodConfig.ENABLED.get() ? "drawn " + drawn + " (" + vertices / 1000 + "k vertices), hidden " + hidden + ", waiting " + wanted + ", zoom " + String.format("%.1f", lastZoom) : "off (K)"));
        event.getLeft().add("Tellus LOD: " + store.stats());
        boolean auto = LodConfig.AUTO.get();
        event.getLeft().add(String.format("Tellus LOD: %s, sharpness %.2f, video memory up to %d MB",
                auto ? "auto" : "by hand", auto ? QUALITY.detail() : LodConfig.DETAIL.get(),
                auto ? autoBudget : LodConfig.MEMORY.get()));
    }
}
