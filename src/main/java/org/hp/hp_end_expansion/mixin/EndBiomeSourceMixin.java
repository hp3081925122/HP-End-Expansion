package org.hp.hp_end_expansion.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import java.util.stream.Stream;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderGetter;
import net.minecraft.core.QuartPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.RegistryOps;
import net.minecraft.world.level.biome.*;
import net.minecraft.world.level.levelgen.DensityFunction;
import org.hp.hp_end_expansion.Hp_end_expansion;
import org.hp.hp_end_expansion.compat.TerrablenderCompat;
import org.hp.hp_end_expansion.worldgen.*;
import org.hp.hp_end_expansion.worldgen.tidelight.TidelightWorldgen;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.*;

@Mixin(TheEndBiomeSource.class)
public abstract class EndBiomeSourceMixin implements StarwreckBiomeAccess {
    @Unique private static final Logger HP_LOGGER = LoggerFactory.getLogger(Hp_end_expansion.MODID + "/end_biome");
    @Shadow @Final @Mutable public static MapCodec<TheEndBiomeSource> CODEC;
    @Unique private Holder<Biome> hp_starwreck;
    @Unique private Holder<Biome> hp_tidelight;
    @Unique private volatile StarwreckNoise.Sampling hp_sampling;

    @Override
    public void hp_setStarwreck(Holder<Biome> biome) { hp_starwreck = biome; }

    @Override
    public void hp_setTidelight(Holder<Biome> biome) { hp_tidelight = biome; }

    @Inject(method = "<clinit>", at = @At("TAIL"))
    private static void hp_codec(CallbackInfo ci) {
        CODEC = RecordCodecBuilder.mapCodec(instance -> instance.group(RegistryOps.<Biome, TheEndBiomeSource>retrieveGetter(Registries.BIOME))
            .apply(instance, TheEndBiomeSource::create));
    }

    @Inject(method = "create", at = @At("RETURN"))
    private static void hp_create(HolderGetter<Biome> registry, CallbackInfoReturnable<TheEndBiomeSource> cir) {
        if (!registry.getOrThrow(Biomes.END_HIGHLANDS).isBound()) {
            HP_LOGGER.debug("Skipping HP End Expansion biome binding because Biomes.END_HIGHLANDS is not bound yet");
            return;
        }
        StarwreckBiomeAccess access = (StarwreckBiomeAccess) cir.getReturnValue();
        boolean starwreckBound = registry.get(StarwreckWorldgen.BIOME).map(biome -> {
            access.hp_setStarwreck(biome);
            return true;
        }).orElse(false);
        boolean tidelightBound = registry.get(TidelightWorldgen.BIOME).map(biome -> {
            access.hp_setTidelight(biome);
            return true;
        }).orElse(false);
        HP_LOGGER.debug(
            "Bound HP End Expansion biomes on TheEndBiomeSource: starwreckBound={}, tidelightBound={}, terraBlenderEndApi={}",
            starwreckBound, tidelightBound, TerrablenderCompat.isLoaded()
        );
    }

    /**
     * 使用 WrapMethod 包裹 collectPossibleBiomes，避免被 TerraBlender 的 onCollectPossibleBiomes 调用 cir.setReturnValue 短路。
     */
    @WrapMethod(method = "collectPossibleBiomes")
    private Stream<Holder<Biome>> hp_possible(Operation<Stream<Holder<Biome>>> original) {
        Stream<Holder<Biome>> stream = original.call();
        if (hp_starwreck != null && StarwreckConfig.enabled()) {
            stream = Stream.concat(stream, Stream.of(hp_starwreck));
        }
        if (hp_tidelight != null && StarwreckConfig.tidelightEnabled()) {
            stream = Stream.concat(stream, Stream.of(hp_tidelight));
        }
        return stream;
    }

    /**
     * 使用 WrapMethod 包裹整个 getNoiseBiome，确保在 TerraBlender 的 HEAD 注入之后仍能对原版外岛做连片替换，
     * 同时完整保留其他末地群系模组返回的自定义群系以及主岛、虚空小岛区域。
     */
    @WrapMethod(method = "getNoiseBiome")
    private Holder<Biome> hp_replace(int x, int y, int z, Climate.Sampler sampler, Operation<Holder<Biome>> original) {
        Holder<Biome> base = original.call(x, y, z, sampler);
        if ((hp_starwreck == null || !StarwreckConfig.enabled()) && (hp_tidelight == null || !StarwreckConfig.tidelightEnabled())) {
            return base;
        }
        if (!base.is(Biomes.END_HIGHLANDS) && !base.is(Biomes.END_MIDLANDS) && !base.is(Biomes.END_BARRENS)) {
            return base;
        }
        // 防御 TerraBlender 1.21.1(4.1.0.8) 将虚空小岛层误映射为 END_BARRENS 的上游 Bug，避免在纯虚空中替换出本模组群系
        if (base.is(Biomes.END_BARRENS) && TerrablenderCompat.isLoaded()) {
            double erosion = sampler.erosion().compute(new DensityFunction.SinglePointContext(
                QuartPos.toBlock(x), QuartPos.toBlock(y), QuartPos.toBlock(z)
            ));
            if (erosion < -0.21875D) {
                return base;
            }
        }
        StarwreckNoise.Sampling sampling = hp_sampling;
        if (sampling == null || sampling.sampler() != sampler) {
            hp_sampling = sampling = new StarwreckNoise.Sampling(sampler, StarwreckNoise.forSampler(sampler));
        }
        StarwreckNoise.Region region = sampling.noise().region(x * 4, z * 4);
        if (region == StarwreckNoise.Region.TIDELIGHT && hp_tidelight != null && StarwreckConfig.tidelightEnabled()) {
            return hp_tidelight;
        }
        if (region == StarwreckNoise.Region.STARWRECK && hp_starwreck != null && StarwreckConfig.enabled()) {
            return hp_starwreck;
        }
        return base;
    }
}
