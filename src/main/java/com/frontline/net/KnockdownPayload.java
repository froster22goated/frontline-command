package com.frontline.net;

import com.frontline.Frontline;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** Server → client: soldier was blown off its feet; client turns it into a temporary Ragdollified ragdoll. */
public record KnockdownPayload(int entityId, float vx, float vy, float vz, int ticks) implements CustomPacketPayload {
    public static final Type<KnockdownPayload> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(Frontline.MODID, "knockdown"));
    public static final StreamCodec<ByteBuf, KnockdownPayload> CODEC = StreamCodec.composite(
            ByteBufCodecs.VAR_INT, KnockdownPayload::entityId,
            ByteBufCodecs.FLOAT, KnockdownPayload::vx,
            ByteBufCodecs.FLOAT, KnockdownPayload::vy,
            ByteBufCodecs.FLOAT, KnockdownPayload::vz,
            ByteBufCodecs.VAR_INT, KnockdownPayload::ticks,
            KnockdownPayload::new);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
