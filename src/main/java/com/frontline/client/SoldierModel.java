package com.frontline.client;

import com.frontline.entity.SoldierEntity;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.ModelPart;

/** The player model, plus the TACZ / Player Animator third-person gun animations players get (see {@link SoldierAnimations}). */
public class SoldierModel extends PlayerModel<SoldierEntity> {
    public SoldierModel(ModelPart root, boolean slim) {
        super(root, slim);
    }

    @Override
    public void setupAnim(SoldierEntity e, float limbSwing, float limbSwingAmount, float ageInTicks, float netHeadYaw, float headPitch) {
        super.setupAnim(e, limbSwing, limbSwingAmount, ageInTicks, netHeadYaw, headPitch);
        SoldierAnimations.afterSetupAnim(this, e);
    }
}
