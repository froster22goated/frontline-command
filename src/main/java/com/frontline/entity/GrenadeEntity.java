package com.frontline.entity;

import com.frontline.ai.Stimulus;
import com.frontline.ai.StimulusManager;
import com.frontline.registry.ModEntities;
import com.frontline.registry.ModItems;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.projectile.ThrowableItemProjectile;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.Vec3;

/** Fragmentation grenade thrown by soldiers. Bounces, explodes after its fuse, never breaks blocks. */
public class GrenadeEntity extends ThrowableItemProjectile {
    private int fuse = 50;
    private int ownerTeam = -1;

    public GrenadeEntity(EntityType<? extends GrenadeEntity> type, Level level) {
        super(type, level);
    }

    public GrenadeEntity(Level level, LivingEntity owner) {
        super(ModEntities.GRENADE.get(), owner, level);
        if (owner instanceof SoldierEntity s) ownerTeam = s.getTeamId();
        else if (owner instanceof net.minecraft.world.entity.player.Player p) ownerTeam = Teams.playerTeam(p);
    }

    public int getOwnerTeam() {
        return ownerTeam;
    }

    @Override
    protected Item getDefaultItem() {
        return ModItems.FRAG_GRENADE.get();
    }

    @Override
    public void tick() {
        super.tick();
        if (!level().isClientSide) {
            if (--fuse <= 0) {
                explode();
            }
        } else if (tickCount % 3 == 0) {
            level().addParticle(ParticleTypes.SMOKE, getX(), getY() + 0.1, getZ(), 0, 0.02, 0);
        }
    }

    @Override
    protected void onHitBlock(BlockHitResult hit) {
        Vec3 v = getDeltaMovement();
        switch (hit.getDirection().getAxis()) {
            case X -> v = new Vec3(-v.x * 0.35, v.y * 0.6, v.z * 0.6);
            case Y -> v = new Vec3(v.x * 0.5, -v.y * 0.3, v.z * 0.5);
            case Z -> v = new Vec3(v.x * 0.6, v.y * 0.6, -v.z * 0.35);
        }
        if (v.lengthSqr() < 0.003) v = Vec3.ZERO;
        setDeltaMovement(v);
        if (v.lengthSqr() > 0.01) level().playSound(null, getX(), getY(), getZ(), SoundEvents.CHAIN_HIT, SoundSource.NEUTRAL, 0.5f, 1.6f);
    }

    @Override
    protected void onHitEntity(EntityHitResult hit) {
        setDeltaMovement(getDeltaMovement().scale(-0.2));
    }

    private void explode() {
        if (isRemoved()) return;
        level().explode(this, getX(), getY() + 0.2, getZ(), 3.2f, Level.ExplosionInteraction.NONE);
        StimulusManager.emit(level(), Stimulus.Kind.EXPLOSION, position(), 140, getOwner(), null);
        discard();
    }

    @Override
    protected double getDefaultGravity() {
        return 0.05;
    }

    @Override
    public void addAdditionalSaveData(CompoundTag tag) {
        super.addAdditionalSaveData(tag);
        tag.putInt("Fuse", fuse);
        tag.putInt("OwnerTeam", ownerTeam);
    }

    @Override
    public void readAdditionalSaveData(CompoundTag tag) {
        super.readAdditionalSaveData(tag);
        fuse = tag.getInt("Fuse");
        ownerTeam = tag.getInt("OwnerTeam");
    }
}
