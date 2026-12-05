package com.frontline.entity;

import com.frontline.ai.SoldierBrain;
import com.frontline.command.Order;
import com.frontline.compat.CuriosCompat;
import com.frontline.compat.Mods;
import com.frontline.net.KnockdownPayload;
import com.frontline.weapon.WeaponHandler;
import com.frontline.weapon.Weapons;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityDimensions;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.PathfinderMob;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.ai.attributes.AttributeSupplier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.goal.FloatGoal;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.network.PacketDistributor;
import org.jetbrains.annotations.Nullable;

import java.util.UUID;

/**
 * The Frontline soldier: a player-shaped PathfinderMob (Steve skin by default) driven by {@link SoldierBrain}.
 * It wears real armour slots, Curios slots (declared in data/frontline/curios/entities), and holds TACZ / Point
 * Blank guns in its main hand.
 */
public class SoldierEntity extends PathfinderMob {
    private static final EntityDataAccessor<Integer> TEAM = SynchedEntityData.defineId(SoldierEntity.class, EntityDataSerializers.INT);
    private static final EntityDataAccessor<Integer> STATE = SynchedEntityData.defineId(SoldierEntity.class, EntityDataSerializers.INT);
    private static final EntityDataAccessor<Integer> MODE = SynchedEntityData.defineId(SoldierEntity.class, EntityDataSerializers.INT);
    private static final EntityDataAccessor<Integer> SMARTNESS = SynchedEntityData.defineId(SoldierEntity.class, EntityDataSerializers.INT);
    private static final EntityDataAccessor<String> SKIN = SynchedEntityData.defineId(SoldierEntity.class, EntityDataSerializers.STRING);
    private static final EntityDataAccessor<Boolean> AIMING = SynchedEntityData.defineId(SoldierEntity.class, EntityDataSerializers.BOOLEAN);
    /** Moving at run speed (AI move speed >= 1.3); only drives the run animation, not the speed. */
    private static final EntityDataAccessor<Boolean> RUNNING = SynchedEntityData.defineId(SoldierEntity.class, EntityDataSerializers.BOOLEAN);
    private static final EntityDataAccessor<Float> SUPPRESSION = SynchedEntityData.defineId(SoldierEntity.class, EntityDataSerializers.FLOAT);
    private static final EntityDataAccessor<Integer> AMMO = SynchedEntityData.defineId(SoldierEntity.class, EntityDataSerializers.INT);
    private static final EntityDataAccessor<Integer> SPARE = SynchedEntityData.defineId(SoldierEntity.class, EntityDataSerializers.INT);

    private static final EntityDimensions CROUCH = EntityDimensions.scalable(0.6f, 1.5f).withEyeHeight(1.27f);

    private UnitLoadout loadout = new UnitLoadout();
    private final SoldierBrain brain = new SoldierBrain(this);
    @Nullable private WeaponHandler weapon;
    private ItemStack weaponStack = ItemStack.EMPTY;
    private int spareMagazines;
    private int grenades;
    private int bandages = 2;
    @Nullable private Order order;
    @Nullable private Vec3 anchor;
    @Nullable private UUID commander;
    private boolean possessedHidden;
    private int knockdownTicks;
    private int lastFiredTick = -1000;

    public SoldierEntity(EntityType<? extends PathfinderMob> type, Level level) {
        super(type, level);
        setPersistenceRequired();
        setCanPickUpLoot(false);
        getNavigation().setCanFloat(true);
        if (getNavigation() instanceof net.minecraft.world.entity.ai.navigation.GroundPathNavigation g) g.setCanOpenDoors(true);
        xpReward = 0;
    }

    public static AttributeSupplier.Builder createAttributes() {
        return PathfinderMob.createMobAttributes()
                .add(Attributes.MAX_HEALTH, 20)
                .add(Attributes.MOVEMENT_SPEED, 0.3)
                .add(Attributes.FOLLOW_RANGE, 128)
                .add(Attributes.ATTACK_DAMAGE, 3)
                .add(Attributes.STEP_HEIGHT, 1.0);
    }

    /** Vehicles (especially removed or destroyed ones) can drop passengers inside blocks: climb to free space. */
    @Override
    public void stopRiding() {
        boolean was = isPassenger();
        super.stopRiding();
        if (!was || level().isClientSide) return;
        for (int dy = 0; dy <= 6; dy++) {
            Vec3 p = position().add(0, dy, 0);
            if (level().noCollision(this, getBoundingBox().move(0, dy, 0))) {
                if (dy > 0) teleportTo(p.x, Math.floor(p.y) + 0.01, p.z);
                return;
            }
        }
    }

    @Override
    protected void registerGoals() {
        goalSelector.addGoal(0, new FloatGoal(this));
    }

    @Override
    protected void defineSynchedData(SynchedEntityData.Builder b) {
        super.defineSynchedData(b);
        b.define(TEAM, 0);
        b.define(STATE, 0);
        b.define(MODE, 0);
        b.define(SMARTNESS, 60);
        b.define(SKIN, "steve");
        b.define(AIMING, false);
        b.define(RUNNING, false);
        b.define(SUPPRESSION, 0f);
        b.define(AMMO, 0);
        b.define(SPARE, 0);
    }

    // ------------------------------------------------------------------ loadout

    /** Applies a loadout: equipment, curios, attributes, AI stats. Server side. */
    public void applyLoadout(UnitLoadout l) {
        this.loadout = l;
        entityData.set(TEAM, l.team);
        entityData.set(MODE, l.mode);
        entityData.set(SMARTNESS, l.smartness);
        entityData.set(SKIN, l.skin == null || l.skin.isBlank() ? "steve" : l.skin);
        setCustomName(net.minecraft.network.chat.Component.literal(l.name));
        setCustomNameVisible(false);
        var hp = getAttribute(Attributes.MAX_HEALTH);
        if (hp != null) hp.setBaseValue(l.maxHealth);
        setHealth(l.maxHealth);
        var sp = getAttribute(Attributes.MOVEMENT_SPEED);
        if (sp != null) sp.setBaseValue(0.3 * l.speed);
        for (EquipmentSlot slot : EquipmentSlot.values()) {
            if (slot.getType() == EquipmentSlot.Type.ANIMAL_ARMOR) continue;
            setItemSlot(slot, l.armor(slot).copy());
            setDropChance(slot, 0f);
        }
        if (Mods.CURIOS) CuriosCompat.equip(this, l.curios);
        spareMagazines = l.spareMagazines;
        grenades = l.grenades;
        bandages = l.canBandage ? 2 : 0;
        weapon = null;
    }

    public UnitLoadout loadout() {
        return loadout;
    }

    /** Snapshot of the current state as a loadout (used by possession and the clone/edit tools). */
    public UnitLoadout snapshotLoadout() {
        UnitLoadout l = loadout.copy(registryAccess());
        l.mainHand = getMainHandItem().copy();
        l.offHand = getOffhandItem().copy();
        l.head = getItemBySlot(EquipmentSlot.HEAD).copy();
        l.chest = getItemBySlot(EquipmentSlot.CHEST).copy();
        l.legs = getItemBySlot(EquipmentSlot.LEGS).copy();
        l.feet = getItemBySlot(EquipmentSlot.FEET).copy();
        l.curios.clear();
        if (Mods.CURIOS) l.curios.putAll(CuriosCompat.read(this));
        l.spareMagazines = spareMagazines;
        l.grenades = grenades;
        return l;
    }

    public WeaponHandler weapon() {
        ItemStack main = getMainHandItem();
        if (weapon == null || weaponStack != main) {
            weaponStack = main;
            weapon = Weapons.create(main);
            if (!level().isClientSide) weapon.onEquip(this);
        }
        return weapon;
    }

    public SoldierBrain brain() {
        return brain;
    }

    // ------------------------------------------------------------------ synced getters

    public int getTeamId() {
        return entityData.get(TEAM);
    }

    public void setTeamId(int team) {
        loadout.team = team;
        entityData.set(TEAM, team);
    }

    public UnitEnums.Mode getMode() {
        return UnitEnums.Mode.byId(entityData.get(MODE));
    }

    public void setMode(UnitEnums.Mode mode) {
        loadout.mode = mode.ordinal();
        entityData.set(MODE, mode.ordinal());
        brain.onModeChanged();
    }

    public UnitEnums.FireDiscipline getFireDiscipline() {
        return UnitEnums.FireDiscipline.byId(loadout.fireDiscipline);
    }

    public void setFireDiscipline(UnitEnums.FireDiscipline d) {
        loadout.fireDiscipline = d.ordinal();
    }

    public int getSmartness() {
        return entityData.get(SMARTNESS);
    }

    public float smart() {
        return getSmartness() / 100f;
    }

    public void setSmartness(int v) {
        loadout.smartness = v;
        entityData.set(SMARTNESS, v);
    }

    public UnitEnums.State getState() {
        return UnitEnums.State.byId(entityData.get(STATE));
    }

    public void setStateSynced(UnitEnums.State state) {
        if (entityData.get(STATE) != state.ordinal()) entityData.set(STATE, state.ordinal());
    }

    public String getSkin() {
        return entityData.get(SKIN);
    }

    public boolean isAiming() {
        return entityData.get(AIMING);
    }

    public void setAimingSynced(boolean v) {
        if (entityData.get(AIMING) != v) entityData.set(AIMING, v);
    }

    public boolean isRunning() {
        return entityData.get(RUNNING);
    }

    public void setRunning(boolean v) {
        if (entityData.get(RUNNING) != v) entityData.set(RUNNING, v);
    }

    public float getSuppressionSynced() {
        return entityData.get(SUPPRESSION);
    }

    public void setSuppressionSynced(float v) {
        if (Math.abs(entityData.get(SUPPRESSION) - v) > 0.04f) entityData.set(SUPPRESSION, v);
    }

    public int getAmmoSynced() {
        return entityData.get(AMMO);
    }

    public int getSpareSynced() {
        return entityData.get(SPARE);
    }

    // ------------------------------------------------------------------ resources

    public boolean hasSpareMagazine() {
        return loadout.unlimitedAmmo || spareMagazines > 0;
    }

    public void consumeMagazine() {
        if (!loadout.unlimitedAmmo && spareMagazines > 0) spareMagazines--;
    }

    public int grenades() {
        return grenades;
    }

    public void useGrenade() {
        grenades = Math.max(0, grenades - 1);
    }

    public int bandages() {
        return bandages;
    }

    public void useBandage() {
        bandages = Math.max(0, bandages - 1);
    }

    public void resupply() {
        spareMagazines = loadout.spareMagazines;
        grenades = loadout.grenades;
        bandages = loadout.canBandage ? 2 : 0;
    }

    public void markFired() {
        lastFiredTick = tickCount;
    }

    private int lightCheckTick = Integer.MIN_VALUE;
    private boolean emitsLight;

    /**
     * Gun flashlight / laser or a light in the off hand. Other soldiers ask this for every look at us; reading TACZ
     * attachment data each time was 15 % of the server tick in a big fight, so it is refreshed once a second.
     */
    public boolean emitsLightCached() {
        if (tickCount - lightCheckTick >= 20 || tickCount < lightCheckTick) {
            lightCheckTick = tickCount;
            emitsLight = weapon().emitsLight(this) || com.frontline.ai.SoldierBrain.isLightItem(getOffhandItem());
        }
        return emitsLight;
    }

    /** Muzzle flash / recently fired: visible in the dark for a moment. */
    public boolean firedRecently() {
        return tickCount - lastFiredTick < 12;
    }

    // ------------------------------------------------------------------ orders

    @Nullable
    public Order getOrder() {
        return order;
    }

    public void setOrder(@Nullable Order order) {
        this.order = order;
        brain.onOrder(order);
    }

    public Vec3 getAnchor() {
        if (anchor == null) anchor = position();
        return anchor;
    }

    public void setAnchor(Vec3 anchor) {
        this.anchor = anchor;
    }

    @Nullable
    public UUID getCommander() {
        return commander;
    }

    public void setCommander(@Nullable UUID commander) {
        this.commander = commander;
    }

    public boolean isPossessedHidden() {
        return possessedHidden;
    }

    public void setPossessedHidden(boolean v) {
        possessedHidden = v;
    }

    public boolean isKnockedDown() {
        return knockdownTicks > 0;
    }

    // ------------------------------------------------------------------ ticking

    @Override
    protected void customServerAiStep() {
        super.customServerAiStep();
        if (isRunning() && (getNavigation().isDone() || isPassenger())) setRunning(false);
        if (knockdownTicks > 0) {
            knockdownTicks--;
            getNavigation().stop();
            setStateSynced(UnitEnums.State.KNOCKED_DOWN);
            return;
        }
        if (com.frontline.command.BattleState.isAiPaused()) {
            getNavigation().stop();
            return;
        }
        WeaponHandler w = weapon();
        w.tick(this);
        brain.tick();
        if (tickCount % 5 == 0) {
            entityData.set(AMMO, Math.min(9999, w.ammoInMagazine(this)));
            entityData.set(SPARE, loadout.unlimitedAmmo ? -1 : spareMagazines);
        }
    }

    /**
     * Client side only. Vanilla's BodyRotationControl clamps the head to 75 degrees from the body whenever the mob
     * "moves" (any position wobble counts), using a body yaw the client only guesses. The server's real head yaw then
     * arrives and gets clamped again: the head snapped back and forth every tick. With the TACZ gun animations the
     * whole upper body follows the head, so the soldier visibly shook. Here the body follows the head instead: towards
     * the walking direction while moving, never more than 75 degrees from the head, and catching up when standing.
     */
    @Override
    protected float tickHeadTurn(float yRot, float animStep) {
        if (!level().isClientSide) return super.tickHeadTurn(yRot, animStep);
        float head = getYHeadRot();
        double dx = getX() - xo, dz = getZ() - zo;
        float target = dx * dx + dz * dz > 2.5e-7 ? getYRot() : head;
        float body = net.minecraft.util.Mth.rotLerp(0.35f, yBodyRot, target);
        float off = net.minecraft.util.Mth.wrapDegrees(body - head);
        if (off > 75) body = head + 75;
        else if (off < -75) body = head - 75;
        yBodyRot = body;
        return animStep;
    }

    @Override
    public void aiStep() {
        super.aiStep();
        updateSwingTime();
    }

    /**
     * Shoving apart from neighbours searches the entities around us every tick. Crew inside a vehicle never need it, and
     * on foot every other tick is plenty (a dense formation of hundreds spent a lot of time here).
     */
    @Override
    protected void pushEntities() {
        if (isPassenger()) return;
        if (!level().isClientSide && ((tickCount + getId()) & 1) != 0) return;
        super.pushEntities();
    }

    @Override
    protected EntityDimensions getDefaultDimensions(Pose pose) {
        return pose == Pose.CROUCHING ? CROUCH : super.getDefaultDimensions(pose);
    }

    public void setCrouching(boolean crouch) {
        Pose want = crouch ? Pose.CROUCHING : Pose.STANDING;
        if (getPose() != want && (crouch || canStandUp())) {
            setPose(want);
            setShiftKeyDown(crouch);
        }
    }

    private boolean canStandUp() {
        return level().noCollision(this, getDefaultDimensions(Pose.STANDING).makeBoundingBox(position()).deflate(1.0E-7));
    }

    // ------------------------------------------------------------------ combat hooks

    @Override
    public boolean hurt(DamageSource source, float amount) {
        Entity attacker = source.getEntity();
        if (attacker instanceof SoldierEntity other && other.getTeamId() == getTeamId() && other != this) {
            return false; // no friendly fire between soldiers of one side
        }
        boolean result = super.hurt(source, amount);
        if (result && !level().isClientSide && isAlive()) {
            brain.onHurt(source, amount);
            if (source.is(DamageTypeTags.IS_EXPLOSION) && amount > 3f && getVehicle() == null) {
                knockDown(source.getSourcePosition());
            }
        }
        return result;
    }

    /** Explosion blast: the soldier is thrown and lies as a ragdoll for a moment (client ragdoll via Ragdollified). */
    public void knockDown(@Nullable Vec3 from) {
        Vec3 push = from == null ? new Vec3(0, 0.5, 0) : position().subtract(from).normalize().scale(0.9).add(0, 0.55, 0);
        setDeltaMovement(push);
        hurtMarked = true;
        knockdownTicks = 40 + random.nextInt(30);
        setCrouching(false);
        brain.onKnockedDown();
        if (level() instanceof ServerLevel sl) {
            PacketDistributor.sendToPlayersTrackingEntity(this, new KnockdownPayload(getId(), (float) push.x, (float) push.y, (float) push.z, knockdownTicks));
        }
    }

    @Override
    public boolean isAlliedTo(Entity entity) {
        if (entity instanceof SoldierEntity s) return s.getTeamId() == getTeamId();
        if (entity instanceof Player p) return Teams.playerTeam(p) == getTeamId();
        return super.isAlliedTo(entity);
    }

    @Override
    public boolean removeWhenFarAway(double distance) {
        return false;
    }

    @Override
    protected boolean shouldDespawnInPeaceful() {
        return false;
    }

    @Override
    public boolean canBeLeashed() {
        return false;
    }

    @Override
    protected void dropCustomDeathLoot(ServerLevel level, DamageSource source, boolean recentlyHit) {
        // Units do not drop their kit by default (configurable in a later version).
    }

    @Override
    public boolean canPickUpLoot() {
        return false;
    }

    @Override
    @Nullable
    public net.minecraft.world.entity.SpawnGroupData finalizeSpawn(net.minecraft.world.level.ServerLevelAccessor level,
            net.minecraft.world.DifficultyInstance difficulty, net.minecraft.world.entity.MobSpawnType reason,
            @Nullable net.minecraft.world.entity.SpawnGroupData data) {
        var result = super.finalizeSpawn(level, difficulty, reason, data);
        if (reason != net.minecraft.world.entity.MobSpawnType.COMMAND && getMainHandItem().isEmpty()) {
            // spawn egg / summon: a basic rifleman on the side of the nearest player
            UnitLoadout l = new UnitLoadout();
            l.mainHand = com.frontline.weapon.DefaultGear.rifle(level.getLevel());
            Player near = level.getNearestPlayer(this, 32);
            if (near != null) l.team = Teams.playerTeam(near);
            applyLoadout(l);
        }
        return result;
    }

    // ------------------------------------------------------------------ persistence

    @Override
    public void addAdditionalSaveData(CompoundTag tag) {
        super.addAdditionalSaveData(tag);
        tag.put("FrontlineLoadout", loadout.toTag(registryAccess()));
        tag.putInt("Spare", spareMagazines);
        tag.putInt("Grenades", grenades);
        tag.putInt("Bandages", bandages);
        if (order != null) tag.put("Order", order.save());
        if (anchor != null) {
            tag.putDouble("AX", anchor.x);
            tag.putDouble("AY", anchor.y);
            tag.putDouble("AZ", anchor.z);
        }
        if (commander != null) tag.putUUID("Commander", commander);
    }

    @Override
    public void readAdditionalSaveData(CompoundTag tag) {
        super.readAdditionalSaveData(tag);
        if (tag.contains("FrontlineLoadout")) {
            loadout = UnitLoadout.fromTag(tag.getCompound("FrontlineLoadout"), registryAccess());
            entityData.set(TEAM, loadout.team);
            entityData.set(MODE, loadout.mode);
            entityData.set(SMARTNESS, loadout.smartness);
            entityData.set(SKIN, loadout.skin);
        }
        spareMagazines = tag.getInt("Spare");
        grenades = tag.getInt("Grenades");
        bandages = tag.getInt("Bandages");
        if (tag.contains("Order")) order = Order.load(tag.getCompound("Order"));
        if (tag.contains("AX")) anchor = new Vec3(tag.getDouble("AX"), tag.getDouble("AY"), tag.getDouble("AZ"));
        if (tag.hasUUID("Commander")) commander = tag.getUUID("Commander");
    }
}
