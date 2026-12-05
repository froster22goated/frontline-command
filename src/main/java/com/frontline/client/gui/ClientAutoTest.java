package com.frontline.client.gui;

import com.frontline.Frontline;
import com.frontline.client.CommanderClient;
import com.frontline.command.SpawnService;
import com.frontline.entity.SoldierEntity;
import com.frontline.entity.UnitLoadout;
import com.frontline.net.Net;
import com.frontline.weapon.DefaultGear;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;

/**
 * Development smoke test of the client side (rendering, commander UI, loadout editor, possession).
 * Only active when the JVM is started with {@code -Dfrontline.autotest=true}; it drives the game through a fixed
 * script and saves screenshots to {@code screenshots/}. Never active for players.
 */
@EventBusSubscriber(modid = Frontline.MODID, value = Dist.CLIENT)
public final class ClientAutoTest {
    private static final boolean ON = Boolean.getBoolean("frontline.autotest");
    private static int t = -1;
    private static int showcaseId = -1;
    /** -Dfrontline.autotest.sleeves=true: only possess soldiers in different outfits and screenshot the first-person arms. */
    private static final boolean SLEEVES = Boolean.getBoolean("frontline.autotest.sleeves");
    private static final String[][] OUTFITS = {
            {"none", "", ""},
            {"uniform", "", "fracturepoint:beta7_uniform"},
            {"uniform_nogun", "", "fracturepoint:beta7_uniform"},
            {"plate_carrier", "fracturepoint:beta7_chestplate", ""},
            {"full", "fracturepoint:beta7_chestplate", "fracturepoint:beta7_uniform"},
            {"iron", "minecraft:iron_chestplate", ""},
    };
    private static final int[] outfitIds = new int[OUTFITS.length];

    private ClientAutoTest() {}

    /** -Dfrontline.autotest.gun=namespace:id: the TACZ gun the sleeve-test soldiers hold (default: first TACZ rifle). */
    private static final String GUN = System.getProperty("frontline.autotest.gun", "");
    private static boolean worldRequested;

    @SubscribeEvent
    static void tick(ClientTickEvent.Post e) {
        if (!ON) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null && !worldRequested && mc.screen instanceof net.minecraft.client.gui.screens.TitleScreen) {
            worldRequested = true;
            openTestWorld(mc);
            return;
        }
        if (mc.screen instanceof net.minecraft.client.gui.screens.PauseScreen) mc.setScreen(null);
        if (mc.player == null || mc.level == null || mc.getSingleplayerServer() == null) return;
        t++;
        try {
            step(mc);
        } catch (Throwable ex) {
            Frontline.LOG.error("[autotest] step {} failed", t, ex);
        }
    }

    private static void sleeveStep(Minecraft mc) {
        if (t == 40) server(mc, "time set 6000", "gamerule doDaylightCycle false", "weather clear",
                "kill @e[type=!player]", "tp @p 0 -60 -20 0 10", "gamemode creative @p", "difficulty peaceful");
        if (t == 60) {
            MinecraftServer srv = mc.getSingleplayerServer();
            srv.execute(() -> {
                ServerLevel level = srv.overworld();
                for (int i = 0; i < OUTFITS.length; i++) {
                    UnitLoadout l = new UnitLoadout();
                    l.name = "sleeve " + OUTFITS[i][0];
                    if (!OUTFITS[i][0].contains("nogun")) l.mainHand = GUN.isEmpty() ? DefaultGear.rifle(level) : taczGun(level, GUN);
                    if (!OUTFITS[i][1].isEmpty()) l.chest = item(OUTFITS[i][1]);
                    if (!OUTFITS[i][2].isEmpty()) l.curios.put("uniform", item(OUTFITS[i][2]));
                    l.mode = com.frontline.entity.UnitEnums.Mode.HOLD.ordinal();
                    l.fireDiscipline = com.frontline.entity.UnitEnums.FireDiscipline.HOLD_FIRE.ordinal();
                    SoldierEntity s = SpawnService.soldier(level, l, new Vec3(-8 + i * 4 + 0.5, -60, -14.5), 0, null);
                    outfitIds[i] = s == null ? -1 : s.getId();
                }
            });
        }
        if (t == 120) CommanderClient.toggleCommander();
        int rel = t - 200;
        if (rel < 0) return;
        // per outfit: possess, first person shot, third person, back to first person, second shot (the arm must match)
        int i = rel / 220, k = rel % 220;
        if (i >= OUTFITS.length) {
            if (k == 0) mc.stop();
            return;
        }
        String name = "sleeve_" + i + "_" + OUTFITS[i][0];
        if (k == 0) {
            log("possess outfit " + OUTFITS[i][0] + " id=" + outfitIds[i]);
            mc.options.setCameraType(CameraType.FIRST_PERSON);
            CommanderClient.selected.clear();
            CommanderClient.selected.add(outfitIds[i]);
            CommanderClient.command("possess", null);
            server(mc, "kill @e[type=item]");
        }
        if (k == 90) shot(mc, name + "_1_first");
        if (k == 100) mc.options.setCameraType(CameraType.THIRD_PERSON_BACK);
        if (k == 140) shot(mc, name + "_2_third");
        if (k == 150) mc.options.setCameraType(CameraType.FIRST_PERSON);
        if (k == 190) shot(mc, name + "_3_first_again");
        if (k == 200) CommanderClient.send(new Net.Battle("release", 0));
    }

    /** -Dfrontline.autotest.range=true: units at 100..900 blocks; checks they reach the client, follow the server and get drawn. */
    private static final boolean RANGE = Boolean.getBoolean("frontline.autotest.range");
    private static final int[] RANGE_Z = {100, 300, 600, 900};
    private static final int[] rangeIds = new int[RANGE_Z.length + 1];
    private static final long[] rangeTicks = new long[RANGE_Z.length + 1];

    /** Like Distant Horizons (enableVanillaFog = false): no vanilla fog, which would hide everything past the render distance. */
    @SubscribeEvent
    static void rangeNoFog(net.neoforged.neoforge.client.event.ViewportEvent.RenderFog e) {
        if (!ON || !RANGE) return;
        e.setNearPlaneDistance(4000);
        e.setFarPlaneDistance(5000);
        e.setCanceled(true);
    }

    @SubscribeEvent
    static void rangeJoin(net.neoforged.neoforge.event.entity.EntityJoinLevelEvent e) {
        if (ON && RANGE && e.getLevel().isClientSide() && !(e.getEntity() instanceof net.minecraft.world.entity.player.Player))
            log(String.format("client join %s id=%d x=%.1f y=%.1f z=%.1f", e.getEntity().getType().getDescriptionId(), e.getEntity().getId(), e.getEntity().getX(), e.getEntity().getY(), e.getEntity().getZ()));
    }

    @SubscribeEvent
    static void rangeLeave(net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent e) {
        if (ON && RANGE && e.getLevel().isClientSide() && !(e.getEntity() instanceof net.minecraft.world.entity.player.Player))
            log(String.format("client leave %s id=%d x=%.1f y=%.1f z=%.1f reason=%s", e.getEntity().getType().getDescriptionId(), e.getEntity().getId(), e.getEntity().getX(), e.getEntity().getY(), e.getEntity().getZ(), e.getEntity().getRemovalReason()));
    }

    private static void rangeStep(Minecraft mc) {
        MinecraftServer srv = mc.getSingleplayerServer();
        if (t == 40) {
            mc.options.fov().set(30);
            server(mc, "time set 6000", "gamerule doDaylightCycle false", "weather clear", "kill @e[type=!player]",
                    "tp @p 0.5 -60 0.5 0 0", "gamemode creative @p", "difficulty peaceful",
                    "forceload add 0 96 16 112", "forceload add 0 288 16 304", "forceload add 0 592 16 608",
                    "forceload add 0 896 16 912", "forceload add 0 496 16 512");
        }
        if (t == 80) srv.execute(() -> {
            ServerLevel level = srv.overworld();
            for (int i = 0; i < RANGE_Z.length; i++) {
                UnitLoadout l = new UnitLoadout();
                l.mainHand = DefaultGear.rifle(level);
                l.mode = com.frontline.entity.UnitEnums.Mode.HOLD.ordinal();
                l.fireDiscipline = com.frontline.entity.UnitEnums.FireDiscipline.HOLD_FIRE.ordinal();
                SoldierEntity s = SpawnService.soldier(level, l, new Vec3(4.5, -60, RANGE_Z[i] + 0.5), 180, null);
                rangeIds[i] = s == null ? -1 : s.getId();
            }
            Entity tank = BuiltInRegistries.ENTITY_TYPE.get(ResourceLocation.parse("superbwarfare:t_90a")).create(level);
            if (tank != null) {
                tank.moveTo(8.5, -60, 500.5, 180, 0);
                level.addFreshEntity(tank);
                rangeIds[RANGE_Z.length] = tank.getId();
            }
            log("spawned " + java.util.Arrays.toString(rangeIds));
        });
        if (t == 120) server(mc, "forceload remove all");
        if (t > 80 && t < 140 && t % 6 == 0) {
            Entity c = mc.level.getEntity(rangeIds[RANGE_Z.length]);
            if (c != null) log(String.format("tank y=%.2f base=%s dm=%s chunkLoaded=%s", c.getY(), c.getPositionCodec().getBase(), c.getDeltaMovement(),
                    mc.level.getChunkSource().hasChunk(c.chunkPosition().x, c.chunkPosition().z)));
        }
        if (t >= 200 && t <= 400 && t % 20 == 0) srv.execute(() -> {
            // move every unit 1 block east per second on the server; the client copy must follow
            for (int id : rangeIds) {
                Entity e = srv.overworld().getEntity(id);
                if (e != null) e.teleportTo(e.getX() + 1, e.getY(), e.getZ());
            }
        });
        if (t == 200 || t == 400) srv.execute(() -> {
            for (int i = 0; i < rangeIds.length; i++) {
                Entity e = srv.overworld().getEntity(rangeIds[i]);
                long now = e == null ? -1 : e.tickCount;
                if (t == 400) log("server unit " + i + " " + (e == null ? "UNLOADED" : String.format("x=%.1f z=%.1f ticked=%d", e.getX(), e.getZ(), now - rangeTicks[i])));
                rangeTicks[i] = now;
            }
        });
        if (t == 380) server(mc, "kill @e[type=!player,type=!frontline:soldier,type=!superbwarfare:t_90a]", "tp @p 0.5 -55 0.5 0 2");
        if (t == 410) {
            for (int i = 0; i < rangeIds.length; i++) {
                Entity c = mc.level.getEntity(rangeIds[i]);
                log("client unit " + i + " " + (c == null ? "MISSING" : String.format("%s x=%.1f z=%.1f dist=%.0f",
                        c.getType().getDescriptionId(), c.getX(), c.getZ(), c.distanceTo(mc.player))));
            }
            log("renderer " + mc.levelRenderer.getEntityStatistics());
            shot(mc, "range_1");
        }
        if (t == 430) log("renderer " + mc.levelRenderer.getEntityStatistics());
        if (t == 440) mc.stop();
    }

    /**
     * -Dfrontline.autotest.anim=true: five soldiers with a TACZ gun in front of the camera (idle, aiming, walking,
     * running, firing then reloading), to check they play the players' third-person gun animations (Player Animator).
     */
    private static final boolean ANIM = Boolean.getBoolean("frontline.autotest.anim");
    private static final String[] ANIM_ROLES = {"idle", "aim", "walk", "run", "fire"};
    private static final int[] animIds = new int[ANIM_ROLES.length];

    private static void animStep(Minecraft mc) {
        MinecraftServer srv = mc.getSingleplayerServer();
        if (t == 40) {
            mc.options.hideGui = true;
            mc.options.setCameraType(CameraType.FIRST_PERSON);
            server(mc, "time set 6000", "gamerule doDaylightCycle false", "weather clear", "kill @e[type=!player]",
                    "tp @p 0.5 -59 -6.5 0 12", "gamemode spectator @p", "difficulty peaceful");
        }
        if (t == 60) srv.execute(() -> {
            ServerLevel level = srv.overworld();
            for (int i = 0; i < ANIM_ROLES.length; i++) {
                UnitLoadout l = new UnitLoadout();
                l.name = "anim " + ANIM_ROLES[i];
                l.mainHand = GUN.isEmpty() ? DefaultGear.rifle(level) : taczGun(level, GUN);
                l.mode = com.frontline.entity.UnitEnums.Mode.HOLD.ordinal();
                l.fireDiscipline = com.frontline.entity.UnitEnums.FireDiscipline.HOLD_FIRE.ordinal();
                SoldierEntity s = SpawnService.soldier(level, l, new Vec3(-5.5 + i * 3, -60, 0.5), 180, null);
                if (s == null) continue;
                if (!ANIM_ROLES[i].equals("fire")) s.setNoAi(true);   // the test drives them
                animIds[i] = s.getId();
            }
            log("anim spawned " + java.util.Arrays.toString(animIds));
        });
        if (t > 60) srv.execute(() -> {
            ServerLevel level = srv.overworld();
            for (int i = 0; i < ANIM_ROLES.length; i++) {
                if (!(level.getEntity(animIds[i]) instanceof SoldierEntity s)) continue;
                var w = new com.frontline.weapon.TaczWeapon(s.getMainHandItem());
                switch (ANIM_ROLES[i]) {
                    case "aim" -> {
                        w.setAiming(s, true);
                        s.setAimingSynced(true);
                    }
                    case "walk", "run" -> {
                        boolean run = ANIM_ROLES[i].equals("run");
                        s.setRunning(run);
                        double z = s.getZ() - (run ? 0.28 : 0.13);
                        if (z < 0.5) z = 6.5;
                        s.moveTo(s.getX(), s.getY(), z, 180, 0);
                        s.setYHeadRot(180);
                        s.yBodyRot = 180;
                    }
                    case "fire" -> {
                        if (t < 100) break;
                        w.setAiming(s, true);
                        s.setAimingSynced(true);
                        if (w.ammoInMagazine(s) == 0 && !w.isReloading(s)) w.startReload(s);
                        else if (t % 4 == 0) {
                            var op = com.tacz.guns.api.entity.IGunOperator.fromLivingEntity(s);
                            s.setYRot(240); s.setYHeadRot(240); s.yBodyRot = 240;
                            Object ok = op.shoot(() -> -5f, () -> 240f);
                            if (t < 140) log("fire ok=" + ok + " ammo=" + w.ammoInMagazine(s) + " reloading=" + w.isReloading(s)
                                    + " cd=" + com.tacz.guns.api.entity.IGunOperator.fromLivingEntity(s).getSynShootCoolDown());
                        }
                    }
                    default -> {}
                }
            }
        });
        if (t >= 100 && t < 140 && mc.level.getEntity(animIds[4]) instanceof SoldierEntity fs)
            log("client fire cd=" + com.tacz.guns.api.entity.IGunOperator.fromLivingEntity(fs).getSynShootCoolDown() + " ammo=" + fs.getAmmoSynced()
                    + " " + com.frontline.client.SoldierAnimations.describe(fs));
        if (t == 150 || t == 157 || t == 164 || t == 250 || t == 290) {
            for (int i = 0; i < ANIM_ROLES.length; i++) {
                Entity c = mc.level.getEntity(animIds[i]);
                log("anim " + ANIM_ROLES[i] + " " + (c instanceof SoldierEntity s ? com.frontline.client.SoldierAnimations.describe(s) : "MISSING"));
            }
            shot(mc, "anim_t" + t);
        }
        if (t == 310) mc.stop();
    }

    /**
     * -Dfrontline.autotest.fight=true: blue squad with 2-high walls (full cover) vs red squad with 1-high walls
     * (half cover), 30 blocks apart, AI on. Logs shots fired per soldier (total and while in cover) and traces one
     * soldier's animated pose every frame ([animtrace]) to find jitter. Both squads start in the open; the walls are to
     * their sides, so they see each other and go to cover when pinned or reloading.
     */
    private static final boolean FIGHT = Boolean.getBoolean("frontline.autotest.fight");
    private static final int[] fightIds = new int[6];
    private static final int[] fightShots = new int[6];
    private static final int[] fightCoverShots = new int[6];
    private static final int[] fightCoverTicks = new int[6];
    private static final int[] fightAmmo = new int[6];
    private static final int[] fightPeekShots = new int[6];

    private static void fightStep(Minecraft mc) {
        MinecraftServer srv = mc.getSingleplayerServer();
        if (t == 40) {
            mc.options.hideGui = true;
            mc.options.setCameraType(CameraType.FIRST_PERSON);
            server(mc, "time set 6000", "gamerule doDaylightCycle false", "weather clear", "kill @e[type=!player]",
                    "fill -20 -60 -25 20 -55 25 air", "fill -12 -60 -10 -8 -59 -10 stone", "fill 8 -60 -10 12 -59 -10 stone",
                    "fill -12 -60 10 -8 -60 10 stone", "fill 8 -60 10 12 -60 10 stone",
                    "tp @p -26.5 -55 0.5 -90 14", "gamemode spectator @p", "difficulty peaceful");
        }
        if (t == 60) srv.execute(() -> {
            ServerLevel level = srv.overworld();
            for (int i = 0; i < 6; i++) {
                boolean blue = i < 3;
                UnitLoadout l = new UnitLoadout();
                l.name = (blue ? "blue " : "red ") + i;
                l.team = blue ? 0 : 1;
                l.maxHealth = 400;
                l.smartness = 80;
                l.mainHand = GUN.isEmpty() ? DefaultGear.rifle(level) : taczGun(level, GUN);
                l.mode = com.frontline.entity.UnitEnums.Mode.DEFEND.ordinal();
                if (!blue) {
                    // kit for the death test: an iron helmet and the first Fracture Point curio that fits a soldier slot
                    l.head = new ItemStack(net.minecraft.world.item.Items.IRON_HELMET);
                    if (com.frontline.compat.Mods.CURIOS) fightCurio(l);
                }
                double x = -4 + (i % 3) * 4 + 0.5;
                SoldierEntity s = SpawnService.soldier(level, l, new Vec3(x, -60, blue ? -13.5 : 13.5), blue ? 0 : 180, null);
                fightIds[i] = s == null ? -1 : s.getId();
                fightAmmo[i] = -1;
            }
            log("fight spawned " + java.util.Arrays.toString(fightIds));
        });
        if (t == 70) com.frontline.client.SoldierAnimations.trace(fightIds[1]);
        if (t > 60) srv.execute(() -> {
            for (int i = 0; i < 6; i++) {
                if (!(srv.overworld().getEntity(fightIds[i]) instanceof SoldierEntity s)) continue;
                int ammo = s.weapon().ammoInMagazine(s);
                boolean inCover = s.brain().state() == com.frontline.entity.UnitEnums.State.COVER;
                if (inCover) fightCoverTicks[i]++;
                if (fightAmmo[i] >= 0 && ammo < fightAmmo[i]) {
                    fightShots[i] += fightAmmo[i] - ammo;
                    if (inCover) fightCoverShots[i] += fightAmmo[i] - ammo;
                    if (s.brain().isSidePeeking()) fightPeekShots[i] += fightAmmo[i] - ammo;
                }
                fightAmmo[i] = ammo;
                if (t % 100 == 0 || (inCover && t % 10 == 0)) log("fight " + s.getName().getString() + " hp=" + (int) s.getHealth() + " " + s.brain().debugString());
            }
        });
        if (t == 200 || t == 400 || t == 600 || t == 800) shot(mc, "fight_t" + t);
        if (t == 1300) srv.execute(() -> {
            for (int i = 0; i < 6; i++)
                log("fight result " + (i < 3 ? "blue(full wall) " : "red(half wall) ") + i + " shots=" + fightShots[i]
                        + " coverShots=" + fightCoverShots[i] + " sidestepShots=" + fightPeekShots[i] + " coverTicks=" + fightCoverTicks[i]);
            // death test: the red squad wears a helmet and a curio; killing them must drop nothing
            ServerLevel level = srv.overworld();
            for (int i = 3; i < 6; i++) {
                if (level.getEntity(fightIds[i]) instanceof SoldierEntity s) {
                    log("death test before: " + s.getName().getString() + " head=" + s.getItemBySlot(net.minecraft.world.entity.EquipmentSlot.HEAD)
                            + " curios=" + (com.frontline.compat.Mods.CURIOS ? com.frontline.compat.CuriosCompat.read(s).toString() : "n/a"));
                    s.hurt(level.damageSources().generic(), 10000f);
                }
            }
        });
        if (t == 1330) srv.execute(() -> {
            var items = srv.overworld().getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class,
                    new net.minecraft.world.phys.AABB(-30, -70, -30, 30, -40, 30));
            log("death test: dropped item entities=" + items.size() + " " + items.stream().map(e -> e.getItem().toString()).toList());
        });
        // preset test: save a live soldier's configuration, then spawn two from it by name
        if (t == 1340) server(mc, "frontline preset save \"Autotest Unit\" @e[type=frontline:soldier,limit=1,sort=nearest]");
        if (t == 1350) server(mc, "frontline preset spawn \"Autotest Unit\" 2 0 -60 0");
        if (t == 1360) srv.execute(() -> {
            var found = com.frontline.entity.PresetStore.find("Autotest Unit", srv.registryAccess());
            long spawned = srv.overworld().getEntitiesOfClass(SoldierEntity.class, new net.minecraft.world.phys.AABB(-3, -62, -3, 3, -56, 3)).size();
            log("preset test: saved=" + found.isPresent() + found.map(l -> " name=" + l.name + " smart=" + l.smartness + " hp=" + l.maxHealth
                    + " gun=" + l.mainHand.getHoverName().getString()).orElse("") + " spawned near 0,0=" + spawned);
            com.frontline.entity.PresetStore.delete("Autotest Unit");
        });
        if (t == 1380) mc.stop();
    }

    private static void fightCurio(UnitLoadout l) {
        for (var item : BuiltInRegistries.ITEM) {
            var id = BuiltInRegistries.ITEM.getKey(item);
            if (!id.getNamespace().equals("fracturepoint")) continue;
            ItemStack st = new ItemStack(item);
            for (String slot : new String[]{"uniform", "body", "backpack", "back", "mask", "shoulderpads", "belt", "head"}) {
                if (com.frontline.compat.CuriosCompat.canEquipStrict(slot, st)) {
                    l.curios.put(slot, st);
                    return;
                }
            }
        }
    }

    private static ItemStack taczGun(ServerLevel level, String id) {
        var rl = ResourceLocation.parse(id);
        // no lambda here: a lambda taking a TACZ type would make this event-subscriber class fail to load without TACZ
        var index = com.tacz.guns.api.TimelessAPI.getCommonGunIndex(rl);
        int ammo = index.isPresent() ? index.get().getGunData().getAmmoAmount() : 30;
        return com.tacz.guns.api.item.builder.GunItemBuilder.create().setId(rl).setAmmoCount(ammo).setAmmoInBarrel(true).build(level.registryAccess());
    }

    /** Open (or create, as a superflat creative world) the save "ftest". */
    private static void openTestWorld(Minecraft mc) {
        log("opening test world ftest");
        if (mc.getLevelSource().levelExists("ftest")) {
            mc.createWorldOpenFlows().openWorld("ftest", () -> log("could not open ftest"));
            return;
        }
        var rules = new net.minecraft.world.level.GameRules();
        var settings = new net.minecraft.world.level.LevelSettings("ftest", net.minecraft.world.level.GameType.CREATIVE, false,
                net.minecraft.world.Difficulty.PEACEFUL, true, rules, net.minecraft.world.level.WorldDataConfiguration.DEFAULT);
        mc.createWorldOpenFlows().createFreshLevel("ftest", settings, new net.minecraft.world.level.levelgen.WorldOptions(1L, false, false),
                reg -> reg.registryOrThrow(net.minecraft.core.registries.Registries.WORLD_PRESET)
                        .getHolderOrThrow(net.minecraft.world.level.levelgen.presets.WorldPresets.FLAT).value().createWorldDimensions(),
                mc.screen);
    }

    // ------------------------------------------------------------------ addon vehicles
    /** -Dfrontline.autotest.addons=true: addon vehicles are listed, and AI crews start (FCP engines) and drive them. */
    private static final boolean ADDONS = Boolean.getBoolean("frontline.autotest.addons");
    private static final String[] addonPicks = new String[3];
    private static final int[] addonIds = {-1, -1, -1};
    private static final Vec3[] addonStart = new Vec3[3];

    private static void addonsStep(Minecraft mc) {
        MinecraftServer srv = mc.getSingleplayerServer();
        if (t == 40) {
            mc.options.hideGui = false;
            server(mc, "time set 6000", "gamerule doDaylightCycle false", "weather clear", "kill @e[type=!player]",
                    "gamemode spectator @p", "difficulty peaceful", "tp @p 0.5 -35 -35 0 25");
        }
        if (t == 60) {
            var all = VehicleCatalog.all();
            java.util.Map<String, int[]> per = new java.util.TreeMap<>();
            for (var e : all) per.computeIfAbsent(e.mod(), k -> new int[2])[e.kind() == com.frontline.compat.SuperbCompat.Kind.HELICOPTER || e.kind() == com.frontline.compat.SuperbCompat.Kind.JET ? 1 : 0]++;
            per.forEach((ns, c) -> log("addons catalog " + ns + " ground=" + c[0] + " air=" + c[1]));
            log("addons search 'btr' (all mods) = " + VehicleCatalog.filter(VehicleCatalog.ground(), "", "btr").size()
                    + ", mod=fcp only = " + VehicleCatalog.filter(VehicleCatalog.ground(), "fcp", "").size());
            addonPicks[0] = pick(VehicleCatalog.ground(), "fcp", "btr80", "gaz66");
            addonPicks[1] = pick(VehicleCatalog.air(), "fcp", "mi17", "mi8");
            addonPicks[2] = pick(VehicleCatalog.ground(), "ashvehicle");
            log("addons picks " + java.util.Arrays.toString(addonPicks));
            srv.execute(() -> {
                ServerLevel level = srv.overworld();
                UnitLoadout crew = new UnitLoadout();
                crew.name = "Crew";
                crew.maxHealth = 100;
                for (int i = 0; i < 3; i++) {
                    if (addonPicks[i] == null) continue;
                    net.minecraft.nbt.CompoundTag data = new net.minecraft.nbt.CompoundTag();
                    data.putString("vehicle", addonPicks[i]);
                    data.putBoolean("crew", true);
                    data.putInt("team", 0);
                    data.putInt("mode", com.frontline.entity.UnitEnums.Mode.ATTACK.ordinal());
                    data.putDouble("cruise", 20);
                    Vec3 at = new Vec3(-20 + i * 20 + 0.5, -60, 0.5);
                    Entity v = SpawnService.spawnVehicle(null, level, data, crew, at, 0);
                    addonIds[i] = v == null ? -1 : v.getId();
                    if (v == null) {
                        log("addons spawn FAILED " + addonPicks[i]);
                        continue;
                    }
                    addonStart[i] = v.position();
                    var d = v.getData(com.frontline.registry.ModAttachments.VEHICLE_AI);
                    d.order = new com.frontline.command.Order(com.frontline.command.Order.Type.MOVE, at.add(0, 0, 70), null, 0, false);
                    log("addons spawned " + addonPicks[i] + " id=" + v.getId() + " kind=" + com.frontline.compat.SuperbCompat.kind(v)
                            + " crew=" + v.getPassengers().size() + " fcpEngine=" + com.frontline.compat.FcpCompat.manages(v)
                            + " energy=" + String.format("%.2f", com.frontline.compat.SuperbCompat.energy(v)));
                }
            });
        }
        if (t > 60 && t % 40 == 0) srv.execute(() -> {
            for (int i = 0; i < 3; i++) {
                if (addonIds[i] < 0) continue;
                Entity v = srv.overworld().getEntity(addonIds[i]);
                if (v == null) {
                    log("addons " + addonPicks[i] + " GONE");
                    continue;
                }
                log(String.format("addons %s t=%d moved=%.1f y=%.1f running=%s ready=%s energy=%.2f crew=%d hp=%.2f",
                        addonPicks[i], t, v.position().distanceTo(addonStart[i]), v.getY(),
                        com.frontline.compat.FcpCompat.running(v), com.frontline.compat.SuperbCompat.engineReady(v),
                        com.frontline.compat.SuperbCompat.energy(v), v.getPassengers().size(), com.frontline.compat.SuperbCompat.health(v)));
            }
        });
        if (t == 200 || t == 400) shot(mc, "addons_t" + t);
        if (t == 420) {
            CommanderClient.toggleCommander();
        }
        if (t == 440) tab(mc, CommanderScreen.Tab.VEHICLES);
        if (t == 460) shot(mc, "addons_menu_ground");
        if (t == 470) {
            CommanderScreen.vehicleMod = "fcp";
            CommanderScreen.vehicleSearch = "btr";
            if (mc.screen instanceof CommanderScreen cs) cs.resize(mc, cs.width, cs.height);
        }
        if (t == 490) shot(mc, "addons_menu_filtered");
        if (t == 500) {
            CommanderScreen.vehicleMod = "";
            CommanderScreen.vehicleSearch = "";
            tab(mc, CommanderScreen.Tab.AIR);
        }
        if (t == 520) shot(mc, "addons_menu_air");
        if (t == 540) mc.stop();
    }

    /** First catalog entry of {@code mod} whose id path is one of {@code prefer}, else the first of that mod. */
    private static String pick(java.util.List<VehicleCatalog.Entry> list, String mod, String... prefer) {
        for (String p : prefer)
            for (var e : list) if (e.mod().equals(mod) && e.id().getPath().equals(p)) return e.id().toString();
        for (var e : list) if (e.mod().equals(mod)) return e.id().toString();
        return null;
    }

    // ------------------------------------------------------------------ battle benchmark
    /**
     * -Dfrontline.autotest.bench=soldiersPerSide,tanksPerSide,ticks: two armies face each other on the flat test world;
     * every 100 ticks the server tick time (mean and worst), client FPS and the surviving units are logged.
     */
    private static final String BENCH = System.getProperty("frontline.autotest.bench", "");
    private static long benchServerTicks0;
    private static long benchWall0;

    private static void benchStep(Minecraft mc) {
        MinecraftServer srv = mc.getSingleplayerServer();
        String[] a = BENCH.split(",");
        int soldiers = Integer.parseInt(a[0].trim());
        int tanks = a.length > 1 ? Integer.parseInt(a[1].trim()) : 0;
        int ticks = a.length > 2 ? Integer.parseInt(a[2].trim()) : 1200;
        if (t == 40) {
            mc.options.hideGui = false;
            server(mc, "time set 6000", "gamerule doDaylightCycle false", "weather clear", "kill @e[type=!player]",
                    "gamemode spectator @p", "difficulty peaceful",
                    a.length > 3 ? "tp @p -190 -20 -10 -90 22" : "tp @p 0.5 -10 -130 0 25");
        }
        if (t == 60) srv.execute(() -> {
            ServerLevel level = srv.overworld();
            String tank = null;
            for (var e : VehicleCatalog.ground()) {
                if (e.kind() == com.frontline.compat.SuperbCompat.Kind.TRACKED && e.mod().equals("superbwarfare")) {
                    tank = e.id().toString();
                    if (tank.contains("t_90") || tank.contains("type_99") || tank.contains("m1a2")) break;
                }
            }
            long t0 = System.nanoTime();
            int made = 0, madeTanks = 0;
            if (a.length > 3 && a[3].trim().equals("army")) {
                // mass battle: one prototype per side and kind, copied into records 300 blocks apart
                var sim = com.frontline.sim.BattleSim.get(level);
                for (int side = 0; side < 2; side++) {
                    int dir = side == 0 ? -1 : 1;
                    float yaw = side == 0 ? 0 : 180;
                    UnitLoadout l = new UnitLoadout();
                    l.name = side == 0 ? "blue" : "red";
                    l.team = side;
                    l.smartness = 60;
                    l.mainHand = DefaultGear.rifle(level);
                    l.mode = com.frontline.entity.UnitEnums.Mode.ATTACK.ordinal();
                    Vec3 c = new Vec3(0.5, -60, dir * 150.5);
                    SoldierEntity s = SpawnService.soldier(level, l, c, yaw, null);
                    if (s != null) made += sim.spawnArmy(level, s, soldiers, c, yaw);
                    if (tank != null && tanks > 0) {
                        net.minecraft.nbt.CompoundTag data = new net.minecraft.nbt.CompoundTag();
                        data.putString("vehicle", tank);
                        data.putBoolean("crew", true);
                        data.putInt("team", side);
                        data.putInt("mode", com.frontline.entity.UnitEnums.Mode.ATTACK.ordinal());
                        UnitLoadout crew = new UnitLoadout();
                        crew.name = "Crew";
                        crew.team = side;
                        Vec3 tc = new Vec3(0.5, -60, dir * 260.5);
                        Entity v = SpawnService.spawnVehicle(null, level, data, crew, tc, yaw);
                        if (v != null) madeTanks += sim.spawnArmy(level, v, tanks, tc, yaw);
                    }
                }
                log(String.format("bench army soldiers=%d tanks=%d (%s) in %.0f ms", made, madeTanks, tank, (System.nanoTime() - t0) / 1e6));
                benchServerTicks0 = srv.getTickCount();
                benchWall0 = System.nanoTime();
                return;
            }
            for (int side = 0; side < 2; side++) {
                int dir = side == 0 ? -1 : 1;
                for (int i = 0; i < soldiers; i++) {
                    UnitLoadout l = new UnitLoadout();
                    l.name = (side == 0 ? "blue " : "red ") + i;
                    l.team = side;
                    l.smartness = 60;
                    l.mainHand = DefaultGear.rifle(level);
                    l.mode = com.frontline.entity.UnitEnums.Mode.ATTACK.ordinal();
                    double x = -60 + (i % 40) * 3 + 0.5;
                    double z = dir * (20 + (i / 40) * 3) + 0.5;
                    SoldierEntity s = SpawnService.soldier(level, l, new Vec3(x, -60, z), side == 0 ? 0 : 180, null);
                    if (s == null) continue;
                    made++;
                    s.setOrder(new com.frontline.command.Order(com.frontline.command.Order.Type.ATTACK_MOVE, new Vec3(x, -60, -dir * 60.5), null, Float.NaN, false));
                }
                for (int i = 0; tank != null && i < tanks; i++) {
                    net.minecraft.nbt.CompoundTag data = new net.minecraft.nbt.CompoundTag();
                    data.putString("vehicle", tank);
                    data.putBoolean("crew", true);
                    data.putInt("team", side);
                    data.putInt("mode", com.frontline.entity.UnitEnums.Mode.ATTACK.ordinal());
                    UnitLoadout crew = new UnitLoadout();
                    crew.name = "Crew";
                    crew.team = side;
                    double x = -70 + (i % 15) * 10 + 0.5;
                    double z = dir * (45 + (i / 15) * 12) + 0.5;
                    Entity v = SpawnService.spawnVehicle(null, level, data, crew, new Vec3(x, -60, z), side == 0 ? 0 : 180);
                    if (v == null) continue;
                    madeTanks++;
                    v.getData(com.frontline.registry.ModAttachments.VEHICLE_AI).order =
                            new com.frontline.command.Order(com.frontline.command.Order.Type.ATTACK_MOVE, new Vec3(x, -60, -dir * 80.5), null, Float.NaN, false);
                }
            }
            log(String.format("bench spawned soldiers=%d tanks=%d (%s) in %.0f ms", made, madeTanks, tank, (System.nanoTime() - t0) / 1e6));
            benchServerTicks0 = srv.getTickCount();
            benchWall0 = System.nanoTime();
        });
        if (t > 60 && t % 100 == 0 && t <= 100 + ticks) srv.execute(() -> {
            long[] times = srv.getTickTimesNanos();
            long sum = 0, max = 0;
            for (long x : times) {
                sum += x;
                max = Math.max(max, x);
            }
            int sold = 0, veh = 0, real = 0;
            for (Entity e : srv.overworld().getAllEntities()) {
                if (e instanceof SoldierEntity) sold++;
                else if (com.frontline.compat.SuperbCompat.isVehicle(e)) veh++;
            }
            double secs = (System.nanoTime() - benchWall0) / 1e9;
            double tps = secs <= 0 ? 0 : (srv.getTickCount() - benchServerTicks0) / secs;
            log(String.format("bench t=%d mspt=%.1f max=%.1f tps=%.1f fps=%d soldiers=%d vehicles=%d virtual=%d proxies=%d | %s",
                    t, sum / (double) times.length / 1e6, max / 1e6, tps, mc.getFps(), sold, veh,
                    com.frontline.sim.BattleSim.virtualCount(srv.overworld()), com.frontline.client.SimClient.count(),
                    com.frontline.sim.BattleSim.get(srv.overworld()).status()));
            benchServerTicks0 = srv.getTickCount();
            benchWall0 = System.nanoTime();
        });
        if (t == 300 || t == 900 || t == 1300 || t == 100 + ticks) shot(mc, "bench_t" + t);
        if (t == 120 + ticks) mc.stop();
    }

    private static void step(Minecraft mc) {
        if (!BENCH.isEmpty()) {
            benchStep(mc);
            return;
        }
        if (ADDONS) {
            addonsStep(mc);
            return;
        }
        if (FIGHT) {
            fightStep(mc);
            return;
        }
        if (ANIM) {
            animStep(mc);
            return;
        }
        if (RANGE) {
            rangeStep(mc);
            return;
        }
        if (SLEEVES) {
            sleeveStep(mc);
            return;
        }
        switch (t) {
            case 40 -> {
                log("setup");
                server(mc, "time set 6000", "gamerule doDaylightCycle false", "weather clear",
                        "kill @e[type=!player]", "tp @p 0 -60 -20 0 10", "gamemode creative @p");
            }
            case 60 -> {
                log("spawn units");
                MinecraftServer srv = mc.getSingleplayerServer();
                srv.execute(() -> {
                    ServerLevel level = srv.overworld();
                    UnitLoadout fancy = new UnitLoadout();
                    fancy.name = "Beta-7 operator";
                    fancy.skin = "alex_slim";
                    fancy.mainHand = DefaultGear.rifle(level);
                    fancy.head = item("fracturepoint:beta7_helmet");
                    fancy.chest = item("fracturepoint:beta7_chestplate");
                    fancy.legs = item("fracturepoint:beta7_leggings");
                    fancy.feet = item("fracturepoint:beta7_boots");
                    fancy.curios.put("uniform", item("fracturepoint:beta7_uniform"));
                    fancy.curios.put("shoulderpads", item("fracturepoint:beta7_shoulderpads"));
                    fancy.curios.put("mask", item("fracturepoint:balaclava_eye_slit"));
                    fancy.mode = com.frontline.entity.UnitEnums.Mode.HOLD.ordinal();
                    fancy.fireDiscipline = com.frontline.entity.UnitEnums.FireDiscipline.HOLD_FIRE.ordinal();
                    SoldierEntity s = SpawnService.soldier(level, fancy, new Vec3(0.5, -60, -14.5), 180, null);
                    if (s != null) showcaseId = s.getId();
                    UnitLoadout plain = new UnitLoadout();
                    plain.mainHand = DefaultGear.rifle(level);
                    plain.mode = com.frontline.entity.UnitEnums.Mode.HOLD.ordinal();
                    plain.fireDiscipline = com.frontline.entity.UnitEnums.FireDiscipline.HOLD_FIRE.ordinal();
                    SpawnService.soldier(level, plain.copy(level.registryAccess()), new Vec3(-2.5, -60, -12.5), 180, null);
                    SpawnService.soldier(level, plain.copy(level.registryAccess()), new Vec3(3.5, -60, -12.5), 160, null);
                });
                server(mc, "frontline deploy superbwarfare:t_90a 0 -9 -60 -4 true");
            }
            case 160 -> shot(mc, "01_world");
            case 180 -> {
                log("enter commander");
                CommanderClient.toggleCommander();
            }
            case 260 -> shot(mc, "02_commander_infantry");
            case 270 -> tab(mc, CommanderScreen.Tab.VEHICLES);
            case 290 -> shot(mc, "03_commander_ground");
            case 300 -> tab(mc, CommanderScreen.Tab.AIR);
            case 320 -> shot(mc, "04_commander_air");
            case 330 -> {
                tab(mc, CommanderScreen.Tab.INFANTRY);
                CommanderScreen.spawnTool = true;
            }
            case 340 -> {
                log("place infantry by clicking the map");
                if (mc.screen instanceof CommanderScreen cs) {
                    double x = (cs.width - CommanderScreen.SIDE) * 0.5, y = cs.height * 0.45;
                    cs.mouseClicked(x, y, 0);
                    cs.mouseReleased(x, y, 0);
                }
            }
            case 400 -> shot(mc, "05_after_place");
            case 410 -> {
                log("select own units");
                CommanderClient.selected.clear();
                for (Entity en : CommanderClient.units())
                    if (CommanderClient.clientTeam(en) == CommanderClient.team) CommanderClient.selected.add(en.getId());
                tab(mc, CommanderScreen.Tab.ORDERS);
            }
            case 430 -> shot(mc, "06_orders");
            case 440 -> {
                log("right-click move");
                if (mc.screen instanceof CommanderScreen cs) {
                    double x = (cs.width - CommanderScreen.SIDE) * 0.3, y = cs.height * 0.35;
                    cs.mouseClicked(x, y, 1);
                    cs.mouseReleased(x, y, 1);
                }
            }
            case 520 -> shot(mc, "07_moving");
            case 530 -> {
                log("loadout editor");
                UnitLoadout l = new UnitLoadout();
                l.mainHand = DefaultGear.rifle(mc.getSingleplayerServer().overworld());
                l.chest = item("fracturepoint:beta7_chestplate");
                l.curios.put("uniform", item("fracturepoint:beta7_uniform"));
                LoadoutScreen.tab = LoadoutScreen.Tab.GEAR;
                mc.setScreen(new LoadoutScreen(mc.screen, "Autotest loadout", l, x -> {}));
            }
            case 550 -> shot(mc, "08_loadout_gear");
            case 560 -> loadoutTab(mc, LoadoutScreen.Tab.CURIOS);
            case 580 -> shot(mc, "09_loadout_curios");
            case 590 -> loadoutTab(mc, LoadoutScreen.Tab.AI);
            case 610 -> shot(mc, "10_loadout_ai");
            case 620 -> {
                if (mc.screen != null) mc.screen.onClose();
            }
            case 640 -> {
                log("possess showcase soldier " + showcaseId);
                CommanderClient.selected.clear();
                if (showcaseId >= 0) CommanderClient.selected.add(showcaseId);
                CommanderClient.command("possess", null);
            }
            case 720 -> shot(mc, "11_possess_firstperson");
            case 730 -> mc.options.setCameraType(CameraType.THIRD_PERSON_FRONT);
            case 770 -> shot(mc, "12_possess_thirdperson");
            case 780 -> {
                mc.options.setCameraType(CameraType.FIRST_PERSON);
                log("release");
                CommanderClient.send(new Net.Battle("release", 0));
            }
            case 860 -> shot(mc, "13_after_release");
            case 870 -> {
                log("explosion near soldiers (ragdolls)");
                server(mc, "summon tnt -1 -60 -11 {fuse:1}");
            }
            case 900 -> shot(mc, "14_explosion");
            case 960 -> shot(mc, "15_after_explosion");
            case 1000 -> {
                log("done");
                mc.stop();
            }
            default -> {
            }
        }
    }

    private static void tab(Minecraft mc, CommanderScreen.Tab tab) {
        CommanderScreen.tab = tab;
        if (mc.screen instanceof CommanderScreen cs) cs.resize(mc, cs.width, cs.height);
    }

    private static void loadoutTab(Minecraft mc, LoadoutScreen.Tab tab) {
        LoadoutScreen.tab = tab;
        if (mc.screen != null) mc.screen.resize(mc, mc.screen.width, mc.screen.height);
    }

    private static ItemStack item(String id) {
        return BuiltInRegistries.ITEM.getOptional(ResourceLocation.parse(id)).map(ItemStack::new).orElse(ItemStack.EMPTY);
    }

    private static void server(Minecraft mc, String... cmds) {
        MinecraftServer srv = mc.getSingleplayerServer();
        var player = srv.getPlayerList().getPlayers().isEmpty() ? null : srv.getPlayerList().getPlayers().get(0);
        srv.execute(() -> {
            var src = srv.createCommandSourceStack();
            if (player != null) src = src.withPosition(player.position()).withRotation(player.getRotationVector()).withEntity(player);
            src = src.withPermission(4).withSuppressedOutput();
            for (String c : cmds) srv.getCommands().performPrefixedCommand(src, c);
        });
    }

    private static void shot(Minecraft mc, String name) {
        log("screenshot " + name + " screen=" + (mc.screen == null ? "none" : mc.screen.getClass().getSimpleName()));
        Screenshot.grab(mc.gameDirectory, name + ".png", mc.getMainRenderTarget(), msg -> {});
    }

    private static void log(String s) {
        Frontline.LOG.info("[autotest] t={} {}", t, s);
    }
}
