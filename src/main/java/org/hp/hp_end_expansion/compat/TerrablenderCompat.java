package org.hp.hp_end_expansion.compat;

import java.util.Set;
import net.minecraft.core.Holder;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeSource;
import net.minecraft.world.level.biome.TheEndBiomeSource;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import org.hp.hp_end_expansion.Hp_end_expansion;
import org.hp.hp_end_expansion.worldgen.StarwreckConfig;
import org.hp.hp_end_expansion.worldgen.StarwreckWorldgen;
import org.hp.hp_end_expansion.worldgen.tidelight.TidelightWorldgen;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class TerrablenderCompat {
    private static final Logger LOGGER = LoggerFactory.getLogger(Hp_end_expansion.MODID + "/terrablender");
    private static volatile Boolean terrablenderPresent;

    private TerrablenderCompat() {
    }

    /**
     * 检测类路径中是否存在 TerraBlender 的末地群系注册表。
     */
    public static boolean isLoaded() {
        Boolean present = terrablenderPresent;
        if (present != null) {
            return present;
        }
        try {
            Class.forName("terrablender.api.EndBiomeRegistry", false, TerrablenderCompat.class.getClassLoader());
            terrablenderPresent = true;
            return true;
        } catch (ClassNotFoundException | LinkageError exception) {
            terrablenderPresent = false;
            return false;
        }
    }

    /**
     * 注册末地群系诊断监听。
     * 不再向 TerraBlender 的 EndBiomeRegistry 注册，而是由 EndBiomeSourceMixin 直接与 TerraBlender 兼容共存，
     * 以避开 TerraBlender 末地虚空层错配、四层独立噪声撕裂以及 possibleBiomes 缓存未刷新的问题。
     */
    public static void registerListener() {
        if (isLoaded()) {
            LOGGER.info("Detected TerraBlender EndBiomeRegistry; using direct TheEndBiomeSource coexistence mode instead of EndBiomeRegistry registration");
        }
        net.neoforged.neoforge.common.NeoForge.EVENT_BUS.addListener(TerrablenderCompat::logEndDiagnostics);
    }

    private static void logEndDiagnostics(ServerStartedEvent event) {
        ServerLevel end = event.getServer().getLevel(Level.END);
        if (end == null) {
            LOGGER.warn("End biome diagnostics: Level.END is null on ServerStartedEvent");
            return;
        }
        BiomeSource source = end.getChunkSource().getGenerator().getBiomeSource();
        Set<Holder<Biome>> possible = source.possibleBiomes();
        boolean hasStarwreck = possible.stream().anyMatch(holder -> holder.is(StarwreckWorldgen.BIOME));
        boolean hasTidelight = possible.stream().anyMatch(holder -> holder.is(TidelightWorldgen.BIOME));
        LOGGER.info(
            "End biome diagnostics: biomeSource={}, terraBlenderEndApi={}, enableStarwreck={}, enableTidelight={}, possibleBiomesHasStarwreck={}, possibleBiomesHasTidelight={}, possibleBiomeCount={}",
            source.getClass().getName(),
            isLoaded(),
            StarwreckConfig.enabled(),
            StarwreckConfig.tidelightEnabled(),
            hasStarwreck,
            hasTidelight,
            possible.size()
        );
        if (!(source instanceof TheEndBiomeSource)) {
            LOGGER.warn(
                "End BiomeSource was replaced by {} instead of TheEndBiomeSource; HP End Expansion custom End biomes cannot inject into this BiomeSource",
                source.getClass().getName()
            );
        }
    }
}
