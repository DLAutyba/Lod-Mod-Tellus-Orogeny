package dev.tellus.lod;

import dev.tellus.lod.client.LodClient;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

@Mod(value = TellusLod.MODID, dist = Dist.CLIENT)
public final class TellusLod {
    public static final String MODID = "tellus_lod";
    public static final Logger LOGGER = LoggerFactory.getLogger(MODID);

    public TellusLod(IEventBus modBus, ModContainer container) {
        LodClient.init(modBus, container);
    }
}
