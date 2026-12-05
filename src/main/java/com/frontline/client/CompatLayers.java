package com.frontline.client;

import com.frontline.entity.SoldierEntity;
import net.minecraft.client.model.PlayerModel;

/** Layers from optional mods; each method is only called when that mod is installed. */
final class CompatLayers {
    private CompatLayers() {}

    static void addFracturePoint(SoldierRenderer r) {
        // Fracture Point already adds its goggle-mount layer to every humanoid renderer.
        r.addLayer(new com.raiiiden.warborn.client.renderer.layer.WarbornUniformLayer<SoldierEntity, PlayerModel<SoldierEntity>>(r));
        r.addLayer(new com.raiiiden.warborn.client.renderer.layer.WarbornBackpackLayer<SoldierEntity, PlayerModel<SoldierEntity>>(r));
        r.addLayer(new com.raiiiden.warborn.client.renderer.layer.WarbornShoulderpadsLayer<SoldierEntity, PlayerModel<SoldierEntity>>(r));
        r.addLayer(new com.raiiiden.warborn.client.renderer.layer.WarbornMaskLayer<SoldierEntity, PlayerModel<SoldierEntity>>(r));
    }

    static void addCurios(SoldierRenderer r) {
        r.addLayer(new top.theillusivec4.curios.client.render.CuriosLayer<>(r));
    }
}
