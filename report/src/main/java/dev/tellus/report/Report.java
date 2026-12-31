package dev.tellus.report;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.brigadier.arguments.StringArgumentType;
import net.minecraft.ChatFormatting;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RegisterClientCommandsEvent;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import net.neoforged.neoforge.common.NeoForge;
import org.lwjgl.glfw.GLFW;
import org.lwjgl.opengl.GL11;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

/**
 * Writes on a key press what is needed to find a fault, and only that: the machine, the mods, the frame rate of the last
 * half minute, what Tellus LOD says of itself, and the warnings and errors since the start. Names of the computer's user,
 * tokens and addresses are taken out ({@link Scrub}). Nothing is sent anywhere.
 */
@Mod(value = "tellus_report", dist = Dist.CLIENT)
public final class Report {
    private static final KeyMapping WRITE = new KeyMapping("key.tellus_report.write",
            InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_F8, "key.categories.tellus_report");
    private static final Frames FRAMES = new Frames();
    private static final Messages MESSAGES = new Messages();
    private static final List<String> NOTES = new ArrayList<>();

    public Report(IEventBus modBus) {
        MESSAGES.listen();
        modBus.addListener((RegisterKeyMappingsEvent e) -> e.register(WRITE));
        NeoForge.EVENT_BUS.addListener((RenderFrameEvent.Post e) -> FRAMES.frame(lodOn()));
        NeoForge.EVENT_BUS.addListener((ClientTickEvent.Post e) -> {
            while (WRITE.consumeClick()) write();
        });
        // /tellusreport what is wrong: goes into the next report in the player's own words.
        NeoForge.EVENT_BUS.addListener((RegisterClientCommandsEvent e) -> e.getDispatcher().register(
                Commands.literal("tellusreport").then(Commands.argument("note", StringArgumentType.greedyString()).executes(c -> {
                    NOTES.add(StringArgumentType.getString(c, "note"));
                    c.getSource().sendSystemMessage(Component.translatable("tellus_report.note"));
                    return 1;
                }))));
    }

    /** True, false, or null when there is no Tellus LOD: by its own account of itself. */
    private static Boolean lodOn() {
        List<String> lines = lod();
        return lines.isEmpty() ? null : lines.get(0).startsWith("enabled true");
    }

    private static java.lang.reflect.Method diagnostics;
    private static boolean looked;
    private static List<String> lodCache = List.of();
    private static long lodAt;

    @SuppressWarnings("unchecked")
    private static List<String> lod() {
        if (!looked) {
            looked = true;
            try {
                if (ModList.get().isLoaded("tellus_lod")) {
                    diagnostics = Class.forName("dev.tellus.lod.client.LodClient").getMethod("diagnostics");
                }
            } catch (ReflectiveOperationException e) {
                diagnostics = null; // (an older Tellus LOD)
            }
        }
        // (Asked once a second only: it is called every frame.)
        if (diagnostics != null && System.nanoTime() - lodAt > 1_000_000_000L) {
            lodAt = System.nanoTime();
            try {
                lodCache = (List<String>) diagnostics.invoke(null);
            } catch (ReflectiveOperationException | RuntimeException e) {
                lodCache = List.of("could not ask Tellus LOD: " + e);
            }
        }
        return lodCache;
    }

    private static void write() {
        Minecraft mc = Minecraft.getInstance();
        String name = "report-" + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss"));
        Path dir = mc.gameDirectory.toPath().resolve("tellus_report");
        try {
            Files.createDirectories(dir);
            lodAt = 0;
            List<String> out = new ArrayList<>();
            out.add("Tellus Report 1.0.0, " + LocalDateTime.now().withNano(0));
            if (!NOTES.isEmpty()) {
                out.add("\n== What the player says ==");
                out.addAll(NOTES);
            }
            out.add("\n== Machine ==");
            out.add("OS " + System.getProperty("os.name") + " " + System.getProperty("os.arch") + ", Java " + System.getProperty("java.version"));
            out.add("Processor threads " + Runtime.getRuntime().availableProcessors() + ", memory for the game "
                    + (Runtime.getRuntime().maxMemory() >> 20) + " MB, used " + ((Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory()) >> 20) + " MB");
            out.add("Video " + GL11.glGetString(GL11.GL_RENDERER) + " | " + GL11.glGetString(GL11.GL_VERSION));
            out.add("Window " + mc.getWindow().getWidth() + "x" + mc.getWindow().getHeight() + ", render distance "
                    + mc.options.getEffectiveRenderDistance() + ", vsync " + mc.options.enableVsync().get()
                    + ", fps cap " + mc.options.framerateLimit().get() + ", fov " + mc.options.fov().get());
            out.add("\n== Frame rate, last 30 seconds ==");
            out.addAll(FRAMES.lines());
            out.add("\n== Tellus LOD ==");
            out.addAll(lod().isEmpty() ? List.of("not there") : lod());
            if (mc.player != null && mc.level != null) {
                out.add("dimension " + mc.level.dimension().location() + ", at " + mc.player.blockPosition().toShortString()
                        + ", looking yaw " + Math.round(mc.player.getYRot()) + " pitch " + Math.round(mc.player.getXRot()));
            }
            out.add("\n== Mods ==");
            ModList.get().getMods().forEach(m -> out.add(m.getModId() + " " + m.getVersion()));
            out.add("\n== Warnings and errors since the start ==");
            out.addAll(MESSAGES.lines());
            crash(mc.gameDirectory.toPath().resolve("crash-reports"), out);
            Path file = dir.resolve(name + ".txt");
            Files.write(file, Scrub.clean(out), StandardCharsets.UTF_8);
            Screenshot.grab(dir.toFile(), name + ".png", mc.getMainRenderTarget(), c -> {});
            say(mc, Component.translatable("tellus_report.written", "tellus_report/" + name + ".txt").withStyle(ChatFormatting.GREEN));
        } catch (IOException | RuntimeException e) {
            say(mc, Component.translatable("tellus_report.failed", e.toString()).withStyle(ChatFormatting.RED));
        }
    }

    private static void say(Minecraft mc, Component text) {
        if (mc.player != null) mc.player.displayClientMessage(text, false);
    }

    /** The newest crash report of the last two days, its beginning: the game could not write one of these itself. */
    private static void crash(Path dir, List<String> out) throws IOException {
        if (!Files.isDirectory(dir)) return;
        try (Stream<Path> files = Files.list(dir)) {
            long since = System.currentTimeMillis() - 2 * 24 * 3600 * 1000L;
            Path newest = files.filter(p -> p.toString().endsWith(".txt") && time(p).toMillis() > since)
                    .max(java.util.Comparator.comparing(Report::time)).orElse(null);
            if (newest == null) return;
            out.add("\n== Last crash: " + newest.getFileName() + " ==");
            try (Stream<String> lines = Files.lines(newest, StandardCharsets.UTF_8)) {
                lines.limit(150).forEach(out::add);
            }
        }
    }

    private static FileTime time(Path p) {
        try {
            return Files.getLastModifiedTime(p);
        } catch (IOException e) {
            return FileTime.fromMillis(0);
        }
    }
}
