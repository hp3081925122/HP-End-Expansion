package org.hp.hp_end_expansion.entity.tidelight;

import com.mojang.logging.LogUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.PathfinderMob;
import net.minecraft.world.entity.ai.attributes.AttributeSupplier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.control.FlyingMoveControl;
import net.minecraft.world.entity.ai.navigation.FlyingPathNavigation;
import net.minecraft.world.entity.ai.navigation.PathNavigation;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;
import org.hp.hp_end_expansion.entity.FlightAvoidance;
import org.slf4j.Logger;
import software.bernie.geckolib.animatable.GeoEntity;
import software.bernie.geckolib.animatable.instance.AnimatableInstanceCache;
import software.bernie.geckolib.animatable.instance.SingletonAnimatableInstanceCache;
import software.bernie.geckolib.animation.AnimatableManager;
import software.bernie.geckolib.animation.AnimationController;
import software.bernie.geckolib.animation.RawAnimation;

/**
 * 萤鳍鱼：潮光礁海的空中漂浮鱼群生物。
 * 在空气中自由漂浮游曳，离水不会窒息，入水也不会溺水，受击后敏捷疾游逃离。
 */
public final class GlimmerfinEntity extends PathfinderMob implements GeoEntity {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final EntityDataAccessor<Boolean> DARTING = SynchedEntityData.defineId(GlimmerfinEntity.class, EntityDataSerializers.BOOLEAN);
    private static final RawAnimation SWIM = RawAnimation.begin().thenLoop("animation.glimmerfin.swim");
    private static final RawAnimation DART = RawAnimation.begin().thenLoop("animation.glimmerfin.dart");
    private final AnimatableInstanceCache cache = new SingletonAnimatableInstanceCache(this);
    private final FlightAvoidance flightAvoidance = new FlightAvoidance(this);
    private int dartTicks;
    private Vec3 destination;
    private Vec3 flockOffset = Vec3.ZERO;

    public GlimmerfinEntity(EntityType<? extends GlimmerfinEntity> type, Level level) {
        super(type, level);
        // 启用无重力空中漂浮飞行控制
        setNoGravity(true);
        moveControl = new FlyingMoveControl(this, 16, true);
        navigation = createNavigation(level);
    }

    public static AttributeSupplier.Builder createAttributes() {
        return PathfinderMob.createMobAttributes()
            .add(Attributes.MAX_HEALTH, 6.0)
            .add(Attributes.MOVEMENT_SPEED, 0.18)
            .add(Attributes.FLYING_SPEED, 0.30);
    }

    @Override
    protected void defineSynchedData(SynchedEntityData.Builder builder) {
        super.defineSynchedData(builder);
        builder.define(DARTING, false);
    }

    public boolean isDarting() {
        return entityData.get(DARTING);
    }

    @Override
    protected PathNavigation createNavigation(Level level) {
        FlyingPathNavigation nav = new FlyingPathNavigation(this, level);
        nav.setCanOpenDoors(false);
        nav.setCanFloat(true);
        nav.setCanPassDoors(true);
        return nav;
    }

    @Override
    protected int decreaseAirSupply(int currentAir) {
        // 水空双栖漂浮鱼，水中同样不消耗氧气
        return getMaxAirSupply();
    }

    @Override
    public boolean causeFallDamage(float distance, float multiplier, DamageSource source) {
        return false;
    }

    @Override
    protected void checkFallDamage(double y, boolean onGround, BlockState state, BlockPos pos) {
        // 空中漂浮生物不触发摔落结算
    }

    @Override
    public boolean hurt(DamageSource source, float amount) {
        boolean hit = super.hurt(source, amount);
        if (hit && !level().isClientSide) {
            dartTicks = 50;
            Entity attacker = source.getEntity();
            Vec3 away = attacker != null
                ? position().subtract(attacker.position())
                : new Vec3(random.nextDouble() - 0.5, 0.3, random.nextDouble() - 0.5);
            Vec3 horiz = new Vec3(away.x, 0.0, away.z);
            if (horiz.lengthSqr() < 0.01) {
                horiz = new Vec3(random.nextDouble() - 0.5, 0.0, random.nextDouble() - 0.5);
            }
            destination = position().add(horiz.normalize().scale(7.5)).add(0.0, 2.5 + random.nextDouble() * 2.0, 0.0);
            LOGGER.debug("Glimmerfin {} startled by {}, darting toward {}", getId(), attacker, destination);
        }
        return hit;
    }

    @Override
    protected void customServerAiStep() {
        super.customServerAiStep();
        setNoGravity(true);
        if (dartTicks > 0) {
            dartTicks--;
        }
        entityData.set(DARTING, dartTicks > 0);

        // 定期或在抵达目标后挑选新的空中巡航点
        boolean needNewDest = destination == null
            || (dartTicks == 0 && tickCount % 10 == 0
                && (tickCount % 70 == 0 || destination.distanceToSqr(position()) < 2.25));
        if (needNewDest) {
            destination = pickCruiseDestination();
            LOGGER.debug("Glimmerfin {} picked cruise destination {} from {}", getId(), destination, position());
        }

        // 每 10 tick 计算同伴鱼群的轻微凝聚与防重叠分离偏移
        if (tickCount % 10 == 0) {
            flockOffset = computeFlockOffset();
        }

        if (destination != null) {
            Vec3 desired = dartTicks > 0 ? destination : destination.add(flockOffset);
            Vec3 steered = flightAvoidance.steer(desired);
            moveControl.setWantedPosition(steered.x, steered.y, steered.z, dartTicks > 0 ? 2.2 : 1.0);
        }
    }

    private Vec3 pickCruiseDestination() {
        for (int attempt = 0; attempt < 5; attempt++) {
            int dx = random.nextInt(17) - 8;
            int dz = random.nextInt(17) - 8;
            BlockPos candidate = blockPosition().offset(dx, 0, dz);
            if (!level().hasChunkAt(candidate)) {
                continue;
            }
            int surface = level().getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, candidate.getX(), candidate.getZ());
            if (surface > 20) {
                double targetY = surface + 2.0 + random.nextDouble() * 6.5;
                return new Vec3(candidate.getX() + 0.5, targetY, candidate.getZ() + 0.5);
            }
        }
        // 附近无岛屿地表时在当前位置略微上浮盘旋，避免飞入虚空
        double safeY = Math.max(getY() + (random.nextDouble() - 0.3) * 2.0, level().getMinBuildHeight() + 32.0);
        return new Vec3(getX() + (random.nextDouble() - 0.5) * 6.0, safeY, getZ() + (random.nextDouble() - 0.5) * 6.0);
    }

    private Vec3 computeFlockOffset() {
        Vec3 separation = Vec3.ZERO;
        Vec3 centerSum = Vec3.ZERO;
        int neighbors = 0;
        for (GlimmerfinEntity other : level().getEntitiesOfClass(GlimmerfinEntity.class, getBoundingBox().inflate(6.0))) {
            if (other == this || !other.isAlive()) {
                continue;
            }
            Vec3 delta = position().subtract(other.position());
            double distSqr = delta.lengthSqr();
            if (distSqr < 4.0 && distSqr > 0.01) {
                separation = separation.add(delta.normalize().scale(0.6));
            } else if (distSqr >= 6.25) {
                centerSum = centerSum.add(other.position());
                neighbors++;
            }
        }
        Vec3 cohesion = Vec3.ZERO;
        if (neighbors > 0) {
            Vec3 avg = centerSum.scale(1.0 / neighbors);
            Vec3 toCenter = avg.subtract(position());
            if (toCenter.lengthSqr() > 0.25) {
                cohesion = toCenter.normalize().scale(0.45);
            }
        }
        return separation.add(cohesion);
    }

    @Override
    public void registerControllers(AnimatableManager.ControllerRegistrar controllers) {
        controllers.add(new AnimationController<>(this, "base", 4, state -> state.setAndContinue(isDarting() ? DART : SWIM)));
    }

    @Override
    public AnimatableInstanceCache getAnimatableInstanceCache() {
        return cache;
    }
}
