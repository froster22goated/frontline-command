package com.frontline.client;

import com.frontline.compat.Mods;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.ModelLayers;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.player.PlayerRenderer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.FastColor;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.item.ArmorItem;
import net.minecraft.world.item.ArmorMaterial;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.DyedItemColor;
import net.neoforged.neoforge.client.ClientHooks;
import net.neoforged.neoforge.client.event.RenderArmEvent;

/**
 * First-person sleeves. Minecraft (and TACZ, whose gun viewmodel calls the same PlayerRenderer#renderRightHand /
 * renderLeftHand) only draw the bare skin arm. Every one of those calls fires {@link RenderArmEvent}; here we draw
 * the arm part of whatever the player wears on top of it:
 * <ol>
 *   <li>Fracture Point uniforms / clothing from Curios (any GeckoLib uniform, e.g. the black uniform),</li>
 *   <li>the chest armor: GeckoLib armor (Fracture Point plate carriers, jackets...) or vanilla-style armor.</li>
 * </ol>
 * The vanilla skin arm is still drawn underneath, the sleeve models are slightly larger so they cover it.
 */
public final class SleeveRenderer {
    /** While set, GeoArmorRenderer only shows this arm's bone (see GeoArmorArmOnlyMixin). */
    public static HumanoidArm onlyArm;

    private static HumanoidModel<AbstractClientPlayer> armorModel;
    private static boolean enabled = true;

    private SleeveRenderer() {}

    public static void render(RenderArmEvent e) {
        if (!enabled) return;
        AbstractClientPlayer player = e.getPlayer();
        EntityRenderer<?> r = Minecraft.getInstance().getEntityRenderDispatcher().getRenderer(player);
        if (!(r instanceof PlayerRenderer pr)) return;
        PlayerModel<AbstractClientPlayer> model = pr.getModel();
        HumanoidArm arm = e.getArm();
        try {
            ItemStack chest = player.getItemBySlot(EquipmentSlot.CHEST);
            boolean uniforms = Mods.GECKOLIB && Mods.CURIOS && Mods.FRACTURE_POINT && Geo.hasUniform(player);
            if (chest.isEmpty() && !uniforms) return;   // nothing to add: vanilla draws the bare arm

            // Same model setup as PlayerRenderer#renderHand, including what other mods hook into it: we cancel that method,
            // so without this the model keeps the pose of its last third-person frame (Player Animator's third-person
            // gun animation raised the left arm over the gun after switching back from F5).
            ((com.frontline.mixin.PlayerRendererAccessor) pr).frontline$setModelProperties(player);
            PlayerAnimatorHook.prepForFirstPerson(model, player);
            model.attackTime = 0;
            model.young = false;   // left over from whatever entity this model rendered last; GeckoLib would halve the sleeve
            model.crouching = false;
            model.swimAmount = 0;
            model.setupAnim(player, 0, 0, 0, 0, 0);
            ModelPart armPart = arm == HumanoidArm.RIGHT ? model.rightArm : model.leftArm;
            armPart.xRot = 0;

            PoseStack pose = e.getPoseStack();
            MultiBufferSource buffers = e.getMultiBufferSource();
            int light = e.getPackedLight();
            // Draw the skin arm ourselves first (exactly like PlayerRenderer#renderHand) and cancel the vanilla one,
            // so the sleeves are always drawn after and on top of it, also inside TACZ's gun viewmodel.
            e.setCanceled(true);
            drawSkinArm(player, model, arm, pose, buffers, light);
            model.setAllVisible(false);
            armPart.visible = true;
            if (uniforms) Geo.renderUniforms(player, model, arm, pose, buffers, light);
            if (!chest.isEmpty()) {
                if (!(Mods.GECKOLIB && Geo.renderGeoArmor(player, chest, model, arm, pose, buffers, light))) {
                    renderVanilla(player, chest, model, armPart, arm, pose, buffers, light);
                }
            }
        } catch (Throwable t) {
            enabled = false;
            com.frontline.Frontline.LOG.error("First-person sleeve rendering failed and was disabled", t);
        } finally {
            onlyArm = null;
            model.setAllVisible(true);
        }
    }

    private static void drawSkinArm(AbstractClientPlayer player, PlayerModel<AbstractClientPlayer> model, HumanoidArm arm,
                                    PoseStack pose, MultiBufferSource buffers, int light) {
        boolean right = arm == HumanoidArm.RIGHT;
        ModelPart armPart = right ? model.rightArm : model.leftArm;
        ModelPart sleeve = right ? model.rightSleeve : model.leftSleeve;
        armPart.visible = true;
        sleeve.visible = player.isModelPartShown(right ? net.minecraft.world.entity.player.PlayerModelPart.RIGHT_SLEEVE
                : net.minecraft.world.entity.player.PlayerModelPart.LEFT_SLEEVE);
        ResourceLocation skin = player.getSkin().texture();
        armPart.xRot = 0;
        armPart.render(pose, buffers.getBuffer(RenderType.entitySolid(skin)), light, OverlayTexture.NO_OVERLAY);
        sleeve.xRot = 0;
        sleeve.render(pose, buffers.getBuffer(RenderType.entityTranslucent(skin)), light, OverlayTexture.NO_OVERLAY);
    }

    private static void renderVanilla(AbstractClientPlayer player, ItemStack stack, PlayerModel<AbstractClientPlayer> model, ModelPart armPart,
                                      HumanoidArm arm, PoseStack pose, MultiBufferSource buffers, int light) {
        if (!(stack.getItem() instanceof ArmorItem armor) || armor.getEquipmentSlot() != EquipmentSlot.CHEST) return;
        if (Mods.FRACTURE_POINT && BuiltInRegistries.ITEM.getKey(stack.getItem()).getNamespace().equals("fracturepoint")) return;
        if (armorModel == null) armorModel = new HumanoidModel<>(Minecraft.getInstance().getEntityModels().bakeLayer(ModelLayers.PLAYER_OUTER_ARMOR));
        net.minecraft.client.model.Model custom = ClientHooks.getArmorModel(player, stack, EquipmentSlot.CHEST, armorModel);
        HumanoidModel<?> armModel = custom instanceof HumanoidModel<?> h ? h : armorModel;
        ModelPart target = arm == HumanoidArm.RIGHT ? armModel.rightArm : armModel.leftArm;
        target.copyFrom(armPart);
        target.visible = true;
        ArmorMaterial material = armor.getMaterial().value();
        int dyed = stack.is(net.minecraft.tags.ItemTags.DYEABLE) ? FastColor.ARGB32.opaque(DyedItemColor.getOrDefault(stack, -6265536)) : -1;
        for (ArmorMaterial.Layer layer : material.layers()) {
            int color = layer.dyeable() ? dyed : -1;
            ResourceLocation tex = ClientHooks.getArmorTexture(player, stack, layer, false, EquipmentSlot.CHEST);
            target.render(pose, buffers.getBuffer(RenderType.entityCutoutNoCull(tex)), light, OverlayTexture.NO_OVERLAY, color);
        }
        if (stack.hasFoil()) target.render(pose, buffers.getBuffer(RenderType.armorEntityGlint()), light, OverlayTexture.NO_OVERLAY);
        @SuppressWarnings("unused") Object unused = DataComponents.DYED_COLOR;
    }

    /** GeckoLib / Fracture Point parts; only class-loaded when those mods are present. */
    private static final class Geo {
        private static final java.util.Map<net.minecraft.world.item.Item, com.raiiiden.warborn.client.renderer.armor.WarbornGenericArmorRenderer> FP = new java.util.HashMap<>();

        static boolean hasUniform(AbstractClientPlayer player) {
            return !top.theillusivec4.curios.api.CuriosApi.getCuriosHelper().findCurios(player,
                    s -> s.getItem() instanceof com.raiiiden.warborn.common.item.WBArmorItem w && w.isUniform()).isEmpty();
        }

        static void renderUniforms(AbstractClientPlayer player, PlayerModel<AbstractClientPlayer> model, HumanoidArm arm,
                                   PoseStack pose, MultiBufferSource buffers, int light) {
            var found = top.theillusivec4.curios.api.CuriosApi.getCuriosHelper().findCurios(player,
                    s -> s.getItem() instanceof com.raiiiden.warborn.common.item.WBArmorItem w && w.isUniform());
            for (var res : found) {
                if (!res.slotContext().visible()) continue;
                var item = (com.raiiiden.warborn.common.item.WBArmorItem) res.stack().getItem();
                var renderer = FP.computeIfAbsent(item, i -> new com.raiiiden.warborn.client.renderer.armor.WarbornGenericArmorRenderer((com.raiiiden.warborn.common.item.WBArmorItem) i));
                draw(renderer, player, res.stack(), model, arm, pose, buffers, light, renderer.getTextureLocation(item));
            }
        }

        static boolean renderGeoArmor(AbstractClientPlayer player, ItemStack stack, PlayerModel<AbstractClientPlayer> model, HumanoidArm arm,
                                      PoseStack pose, MultiBufferSource buffers, int light) {
            HumanoidModel<?> m = null;
            if (stack.getItem() instanceof software.bernie.geckolib.animatable.GeoItem)
                m = software.bernie.geckolib.animatable.client.GeoRenderProvider.of(stack).getGeoArmorRenderer(player, stack, EquipmentSlot.CHEST, model);
            // Fracture Point (and most armor mods) hand out their GeckoLib renderer through NeoForge's client item extension
            if (!(m instanceof software.bernie.geckolib.renderer.GeoArmorRenderer<?>))
                m = net.neoforged.neoforge.client.extensions.common.IClientItemExtensions.of(stack)
                        .getHumanoidArmorModel(player, stack, EquipmentSlot.CHEST, model);
            if (!(m instanceof software.bernie.geckolib.renderer.GeoArmorRenderer<?> geo)) return false;
            drawAny(geo, player, stack, model, arm, pose, buffers, light);
            return true;
        }

        @SuppressWarnings({"unchecked", "rawtypes"})
        private static void drawAny(software.bernie.geckolib.renderer.GeoArmorRenderer geo, AbstractClientPlayer player, ItemStack stack,
                                    PlayerModel<AbstractClientPlayer> model, HumanoidArm arm, PoseStack pose, MultiBufferSource buffers, int light) {
            geo.prepForRender(player, stack, EquipmentSlot.CHEST, model);
            draw(geo, player, stack, model, arm, pose, buffers, light, geo.getTextureLocation((software.bernie.geckolib.animatable.GeoItem) geo.getAnimatable()));
        }

        @SuppressWarnings({"unchecked", "rawtypes"})
        private static void draw(software.bernie.geckolib.renderer.GeoArmorRenderer renderer, AbstractClientPlayer player, ItemStack stack,
                                 PlayerModel<AbstractClientPlayer> model, HumanoidArm arm, PoseStack pose, MultiBufferSource buffers, int light,
                                 ResourceLocation texture) {
            model.copyPropertiesTo(renderer);
            renderer.prepForRender(player, stack, EquipmentSlot.CHEST, model);
            onlyArm = arm;
            try {
                // GeoArmorRenderer#renderToBuffer ignores the buffer it is given and writes into the level's buffer source;
                // render into the arm event's buffers instead. The arm pose is vanilla model space; GeoArmorRenderer's own
                // translate(0, 1.5, 0) + scale(-1, -1, 1) maps its entity-space bones into exactly that space.
                float pt = Minecraft.getInstance().getTimer().getGameTimeDeltaPartialTick(true);
                RenderType type = RenderType.entityCutoutNoCull(texture);
                renderer.defaultRender(pose, (software.bernie.geckolib.animatable.GeoAnimatable) (Object) renderer.getAnimatable(), buffers, type,
                        buffers.getBuffer(type), 0f, pt, light);
            } finally {
                onlyArm = null;
            }
        }
    }
}
