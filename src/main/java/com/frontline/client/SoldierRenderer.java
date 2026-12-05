package com.frontline.client;

import com.frontline.compat.Mods;
import com.frontline.entity.SoldierEntity;
import com.frontline.weapon.Weapons;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.model.HumanoidArmorModel;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.ModelLayers;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.HumanoidMobRenderer;
import net.minecraft.client.renderer.entity.layers.HumanoidArmorLayer;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.CrossbowItem;
import net.minecraft.world.item.ItemStack;

/**
 * A player-shaped soldier: Steve / Alex / player-name skins, vanilla + GeckoLib armor (Fracture Point plates
 * and helmets go through the armor layer), Curios, and the Fracture Point uniform / backpack / mask /
 * shoulder-pad layers that Fracture Point normally only gives to players. TACZ animates the arms itself
 * (its HumanoidModel mixin works for any entity holding a TACZ gun); with Player Animator installed soldiers get the
 * players' third-person gun animations instead ({@link SoldierAnimations}). Everything renders through normal entity
 * render types, so Iris / Oculus shader packs treat soldiers like players.
 */
public class SoldierRenderer extends HumanoidMobRenderer<SoldierEntity, PlayerModel<SoldierEntity>> {
    private final PlayerModel<SoldierEntity> wide;
    private final PlayerModel<SoldierEntity> slim;

    public SoldierRenderer(EntityRendererProvider.Context ctx) {
        super(ctx, new SoldierModel(ctx.bakeLayer(ModelLayers.PLAYER), false), 0.5f);
        this.wide = this.model;
        this.slim = new SoldierModel(ctx.bakeLayer(ModelLayers.PLAYER_SLIM), true);
        addLayer(new HumanoidArmorLayer<>(this,
                new HumanoidArmorModel<>(ctx.bakeLayer(ModelLayers.PLAYER_INNER_ARMOR)),
                new HumanoidArmorModel<>(ctx.bakeLayer(ModelLayers.PLAYER_OUTER_ARMOR)),
                ctx.getModelManager()));
        if (Mods.FRACTURE_POINT) CompatLayers.addFracturePoint(this);
        if (Mods.CURIOS) CompatLayers.addCurios(this);
    }

    @Override
    public boolean shouldRender(SoldierEntity e, net.minecraft.client.renderer.culling.Frustum frustum, double x, double y, double z) {
        // crew inside a tank hull / cockpit are hidden, like Superb Warfare does for players
        if (Mods.SUPERB_WARFARE && e.getVehicle() != null && com.frontline.compat.SuperbCompat.isEnclosed(e.getVehicle(), e)) return false;
        return super.shouldRender(e, frustum, x, y, z);
    }

    @Override
    public void render(SoldierEntity e, float yaw, float partialTicks, PoseStack pose, MultiBufferSource buffers, int light) {
        Skins.Skin skin = Skins.get(e.getSkin());
        this.model = skin.slim() ? slim : wide;
        model.setAllVisible(true);
        boolean hideHead = e.isPossessedHidden();
        model.head.visible = !hideHead;
        model.hat.visible = !hideHead;
        ItemStack main = e.getMainHandItem();
        ItemStack off = e.getOffhandItem();
        HumanoidModel.ArmPose mainPose = main.isEmpty() ? HumanoidModel.ArmPose.EMPTY : HumanoidModel.ArmPose.ITEM;
        if (!main.isEmpty() && !(Mods.TACZ && isTacz(main))) {
            if (main.getItem() instanceof CrossbowItem) mainPose = HumanoidModel.ArmPose.CROSSBOW_HOLD;
            else if (e.isAiming() || Weapons.isGun(main)) mainPose = e.isAiming() ? HumanoidModel.ArmPose.BOW_AND_ARROW : HumanoidModel.ArmPose.CROSSBOW_HOLD;
        }
        HumanoidModel.ArmPose offPose = off.isEmpty() ? HumanoidModel.ArmPose.EMPTY : HumanoidModel.ArmPose.ITEM;
        if (mainPose.isTwoHanded()) offPose = off.isEmpty() ? HumanoidModel.ArmPose.EMPTY : HumanoidModel.ArmPose.ITEM;
        boolean rightHanded = e.isLeftHanded() == false;
        model.rightArmPose = rightHanded ? mainPose : offPose;
        model.leftArmPose = rightHanded ? offPose : mainPose;
        SoldierAnimations.beginRender(e, partialTicks);
        super.render(e, yaw, partialTicks, pose, buffers, light);
    }

    private static boolean isTacz(ItemStack s) {
        return com.tacz.guns.api.item.IGun.getIGunOrNull(s) != null;
    }

    @Override
    protected void setupRotations(SoldierEntity e, PoseStack pose, float bob, float yBodyRot, float partialTick, float scale) {
        super.setupRotations(e, pose, bob, yBodyRot, partialTick, scale);
        SoldierAnimations.bodyTransform(e, pose, partialTick);   // TACZ gun animations (Player Animator)
    }

    @Override
    protected void scale(SoldierEntity e, PoseStack pose, float partialTicks) {
        pose.scale(0.9375f, 0.9375f, 0.9375f);
    }

    @Override
    public ResourceLocation getTextureLocation(SoldierEntity e) {
        return Skins.get(e.getSkin()).texture();
    }

    @Override
    protected boolean shouldShowName(SoldierEntity e) {
        return super.shouldShowName(e) && !CommanderClient.active;
    }
}
