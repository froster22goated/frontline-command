package com.frontline.registry;

import com.frontline.Frontline;
import com.frontline.vehicle.VehicleAiData;
import net.neoforged.neoforge.attachment.AttachmentType;
import net.neoforged.neoforge.registries.DeferredRegister;
import net.neoforged.neoforge.registries.NeoForgeRegistries;

import java.util.function.Supplier;

public final class ModAttachments {
    public static final DeferredRegister<AttachmentType<?>> ATTACHMENTS = DeferredRegister.create(NeoForgeRegistries.ATTACHMENT_TYPES, Frontline.MODID);

    public static final Supplier<AttachmentType<VehicleAiData>> VEHICLE_AI = ATTACHMENTS.register("vehicle_ai",
            () -> AttachmentType.builder(VehicleAiData::new).serialize(VehicleAiData.SERIALIZER).build());

    private ModAttachments() {}
}
