package dev.tellus.lod.client;

import net.neoforged.neoforge.common.ModConfigSpec;

/** {@code config/tellus_lod-client.toml}, or Mods, Tellus LOD, Config. */
public final class LodConfig {
    public static final ModConfigSpec.BooleanValue ENABLED, DISK_CACHE;
    public static final ModConfigSpec.IntValue DISTANCE, MEMORY, THREADS;
    public static final ModConfigSpec.DoubleValue DETAIL;
    public static final ModConfigSpec SPEC;

    static {
        ModConfigSpec.Builder b = new ModConfigSpec.Builder();
        ENABLED = b.comment("Draw the far terrain.").define("enabled", true);
        DISTANCE = b.comment("How far the far terrain goes, in chunks. Up to 32768 is the usual; more, up to 262144, is experimental.")
                .defineInRange("distance", 32768, 32, 262144);
        MEMORY = b.comment("Most video memory for prepared terrain, MB. A limit, not taken at once.").defineInRange("memory_mb", 256, 64, 2048);
        THREADS = b.comment("Threads that prepare terrain; 0: half of the processor's.").defineInRange("threads", 0, 0, 16);
        DISK_CACHE = b.comment("Keep prepared terrain in the world's folder, so that it is not worked out again.").define("disk_cache", true);
        DETAIL = b.comment("Sharpness of the far terrain: 1.5 is the coarsest and quickest, 4 the finest (several times the work and video memory; raise memory_mb with it).")
                .defineInRange("sharpness", 2.5, 1.5, 4.0);
        SPEC = b.build();
    }

    private LodConfig() {}
}
