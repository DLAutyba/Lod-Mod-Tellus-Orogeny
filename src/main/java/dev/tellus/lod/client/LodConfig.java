package dev.tellus.lod.client;

import net.neoforged.neoforge.common.ModConfigSpec;

/** {@code config/tellus_lod-client.toml}, or Mods, Tellus LOD, Config. */
public final class LodConfig {
    public static final ModConfigSpec.BooleanValue ENABLED, DISK_CACHE, AUTO;
    public static final ModConfigSpec.EnumValue<Smooth> SMOOTH;
    public static final ModConfigSpec.IntValue DISK_MB;
    public static final ModConfigSpec.IntValue DISTANCE, MEMORY, THREADS, HAZE, CURVATURE, COLOUR;
    public static final ModConfigSpec.DoubleValue DETAIL;
    public static final ModConfigSpec.EnumValue<Resolution> RESOLUTION;
    public static final ModConfigSpec.IntValue UPLOAD;
    public static final ModConfigSpec SPEC;

    public enum Resolution { AUTO, HALF, NORMAL, DOUBLE }

    public enum Smooth { AUTO, ON, OFF }

    static {
        ModConfigSpec.Builder b = new ModConfigSpec.Builder();
        ENABLED = b.comment("Draw the far terrain.").define("enabled", true);
        DISTANCE = b.comment("How far the far terrain goes, in chunks. Up to 32768 is the usual; more, up to 262144, is experimental.")
                .defineInRange("distance", 32768, 32, 262144);
        MEMORY = b.comment("Most video memory for prepared terrain, MB. A limit, not taken at once.").defineInRange("memory_mb", 256, 64, 4096);
        THREADS = b.comment("Threads that prepare terrain; 0: by the processor (half; all but four from twelve on).").defineInRange("threads", 0, 0, 16);
        DISK_CACHE = b.comment("Keep prepared terrain in the world's folder, so that it is not worked out again.").define("disk_cache", true);
        DISK_MB = b.comment("Most disk space for that in one world, MB; past it what was prepared longest ago goes.").defineInRange("disk_mb", 2048, 128, 65536);
        DETAIL = b.comment("Sharpness of the far terrain: 1.5 is the coarsest and quickest, 8 the finest (several times the work and video memory; raise memory_mb with it).")
                .defineInRange("sharpness", 3.0, 1.5, 8.0);
        HAZE = b.comment("How much the air pales the far land, in percent; 0: none.").defineInRange("haze", 40, 0, 90);
        COLOUR = b.comment("How rich the colours of the far land are, in percent; 100: those of the textures.").defineInRange("colour", 108, 100, 160);
        CURVATURE = b.comment("Radius of the globe the far land bends over, in thousands of blocks; 0: flat. 2000 shows it well from high up.")
                .defineInRange("curvature_radius", 0, 0, 100000);
        AUTO = b.comment("Set sharpness and video memory by themselves; sharpness and memory_mb are then not used.").define("auto_quality", true);
        RESOLUTION = b.comment("At what size the far land is drawn. DOUBLE: twice and shrunk, no shimmer, four times the pixels. HALF: half each way, a quarter of the pixels, softer; for weak graphics. AUTO: HALF on large screens where the video memory is not told (phones, built-in graphics), else NORMAL.")
                .defineEnum("resolution", Resolution.AUTO);
        SMOOTH = b.comment("Smooth the edges of the far land (four samples to a pixel). AUTO: on video cards that tell of their memory.").defineEnum("smooth_edges", Smooth.AUTO);
        UPLOAD = b.comment("Most milliseconds of a frame spent putting new land on the video card: more fills in faster, less keeps frames even.")
                .defineInRange("upload_ms", 3, 1, 16);
        SPEC = b.build();
    }

    private LodConfig() {}
}
