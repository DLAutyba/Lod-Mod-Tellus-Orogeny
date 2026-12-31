package dev.tellus.lod.client;

import dev.tellus.lod.TellusLod;
import net.caffeinemc.mods.sodium.api.config.ConfigEntryPoint;
import net.caffeinemc.mods.sodium.api.config.ConfigEntryPointForge;
import net.caffeinemc.mods.sodium.api.config.ConfigState;
import net.caffeinemc.mods.sodium.api.config.StorageEventHandler;
import net.caffeinemc.mods.sodium.api.config.structure.BooleanOptionBuilder;
import net.caffeinemc.mods.sodium.api.config.structure.ConfigBuilder;
import net.caffeinemc.mods.sodium.api.config.structure.EnumOptionBuilder;
import net.caffeinemc.mods.sodium.api.config.structure.IntegerOptionBuilder;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.common.ModConfigSpec;

import java.util.function.IntFunction;

/**
 * The settings in Sodium's video settings, through its public interface. Sodium finds the class by the annotation; nobody
 * else names it, so without Sodium it is never loaded.
 */
@ConfigEntryPointForge(TellusLod.MODID)
public final class SodiumOptions implements ConfigEntryPoint {
    private static final int[] DISTANCES = {256, 512, 1024, 2048, 4096, 8192, 16384, 32768, 65536, 131072, 262144};

    private final StorageEventHandler save = LodConfig.SPEC::save;
    private ConfigBuilder b;

    @Override
    public void registerConfigLate(ConfigBuilder builder) {
        b = builder;
        var terrain = b.createOptionGroup()
                .addOption(bool("enabled", LodConfig.ENABLED))
                .addOption(distance())
                .addOption(bool("auto_quality", LodConfig.AUTO))
                // (Grey while quality sets itself: it then decides both.)
                .addOption(sharpness().setEnabledProvider(SodiumOptions::byHand, id("auto_quality")))
                .addOption(number("memory_mb", LodConfig.MEMORY, 64, 4096, 64, v -> v + " MB")
                        .setEnabledProvider(SodiumOptions::byHand, id("auto_quality")));
        var picture = b.createOptionGroup()
                .addOption(choice("resolution", LodConfig.RESOLUTION, LodConfig.Resolution.class))
                .addOption(choice("smooth_edges", LodConfig.SMOOTH, LodConfig.Smooth.class))
                .addOption(number("haze", LodConfig.HAZE, 0, 90, 5, v -> v + "%"))
                .addOption(number("colour", LodConfig.COLOUR, 100, 160, 2, v -> v + "%"))
                .addOption(number("curvature_radius", LodConfig.CURVATURE, 0, 20000, 500, Integer::toString));
        var work = b.createOptionGroup()
                .addOption(number("threads", LodConfig.THREADS, 0, 16, 1, Integer::toString)
                        .setValueFormatter(v -> v == 0 ? text("resolution.auto") : Component.literal(Integer.toString(v)))
                        .setApplyHook(s -> LodClient.reload()))
                .addOption(number("upload_ms", LodConfig.UPLOAD, 1, 16, 1, v -> v + " ms"))
                .addOption(bool("disk_cache", LodConfig.DISK_CACHE).setApplyHook(s -> LodClient.reload()))
                .addOption(number("disk_mb", LodConfig.DISK_MB, 128, 16384, 128, v -> v + " MB").setApplyHook(s -> LodClient.reload()));
        // A section of its own in the list at the side, with its pages under it.
        b.registerOwnModOptions()
                .setIcon(id("textures/gui/icon.png"))
                .setColorTheme(b.createColorTheme().setBaseThemeRGB(0x8FD18A))
                .addPage(b.createOptionPage().setName(text("group.terrain")).addOptionGroup(terrain))
                .addPage(b.createOptionPage().setName(text("group.picture")).addOptionGroup(picture))
                .addPage(b.createOptionPage().setName(text("group.work")).addOptionGroup(work));
    }

    private static boolean byHand(ConfigState state) {
        return !state.readBooleanOption(id("auto_quality"));
    }

    private static Component text(String key) {
        return Component.translatable("tellus_lod.configuration." + key);
    }

    private static ResourceLocation id(String key) {
        return ResourceLocation.fromNamespaceAndPath(TellusLod.MODID, key);
    }

    private BooleanOptionBuilder bool(String key, ModConfigSpec.BooleanValue value) {
        return b.createBooleanOption(id(key)).setName(text(key)).setTooltip(text(key + ".tooltip")).setStorageHandler(save)
                .setDefaultValue(value.getDefault()).setBinding(value::set, value::get);
    }

    private IntegerOptionBuilder number(String key, ModConfigSpec.IntValue value, int least, int most, int step,
                                        IntFunction<String> shown) {
        return b.createIntegerOption(id(key)).setName(text(key)).setTooltip(text(key + ".tooltip")).setStorageHandler(save)
                .setDefaultValue(value.getDefault()).setRange(least, most, step)
                .setValueFormatter(v -> Component.literal(shown.apply(v)))
                // (A value set by hand in the file may lie outside what the slider can show.)
                .setBinding(value::set, () -> Math.clamp(least + (value.get() - least) / step * step, least, most));
    }

    /** By steps that double: a slider of every chunk up to a quarter of a million cannot be set. */
    private IntegerOptionBuilder distance() {
        return b.createIntegerOption(id("distance")).setName(text("distance")).setTooltip(text("distance.tooltip"))
                .setStorageHandler(save).setDefaultValue(nearest(LodConfig.DISTANCE.getDefault()))
                .setRange(0, DISTANCES.length - 1, 1).setValueFormatter(v -> Component.literal(Integer.toString(DISTANCES[v])))
                .setBinding(v -> LodConfig.DISTANCE.set(DISTANCES[v]), () -> nearest(LodConfig.DISTANCE.get()));
    }

    private static int nearest(int chunks) {
        int at = 0;
        while (at < DISTANCES.length - 1 && DISTANCES[at] < chunks) at++;
        return at;
    }

    /** The slider counts tenths. */
    private IntegerOptionBuilder sharpness() {
        return b.createIntegerOption(id("sharpness")).setName(text("sharpness")).setTooltip(text("sharpness.tooltip"))
                .setStorageHandler(save).setDefaultValue((int) Math.round(LodConfig.DETAIL.getDefault() * 10))
                .setRange(15, 80, 5).setValueFormatter(v -> Component.literal(v / 10 + "." + v % 10))
                .setBinding(v -> LodConfig.DETAIL.set(v / 10.0),
                        () -> Math.clamp(Math.round(LodConfig.DETAIL.get() * 2) * 5, 15, 80));
    }

    private <E extends Enum<E>> EnumOptionBuilder<E> choice(String key, ModConfigSpec.EnumValue<E> value, Class<E> type) {
        return b.createEnumOption(id(key), type).setName(text(key)).setTooltip(text(key + ".tooltip")).setStorageHandler(save)
                .setDefaultValue(value.getDefault()).setBinding(value::set, value::get)
                .setElementNameProvider(e -> text(key + "." + e.name().toLowerCase(java.util.Locale.ROOT)));
    }
}
