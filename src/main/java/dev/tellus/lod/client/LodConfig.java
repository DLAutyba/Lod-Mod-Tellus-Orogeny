package dev.tellus.lod.client;

import net.neoforged.neoforge.common.ModConfigSpec;

/** {@code config/tellus_lod-client.toml}, or Mods, Tellus LOD, Config. */
public final class LodConfig {
    public static final ModConfigSpec.BooleanValue ENABLED;
    public static final ModConfigSpec.IntValue DISTANCE, MEMORY, THREADS;
    public static final ModConfigSpec SPEC;

    static {
        ModConfigSpec.Builder b = new ModConfigSpec.Builder();
        ENABLED = b.comment("Draw the far terrain.").define("enabled", true);
        DISTANCE = b.comment("How far the far terrain goes, in chunks.").defineInRange("distance", 256, 32, 1024);
        MEMORY = b.comment("Most video memory for prepared terrain, MB. A limit, not taken at once.").defineInRange("memory_mb", 256, 64, 2048);
        THREADS = b.comment("Threads that prepare terrain; 0: a third of the processor's.").defineInRange("threads", 0, 0, 16);
        SPEC = b.build();
    }

    private LodConfig() {}
}
