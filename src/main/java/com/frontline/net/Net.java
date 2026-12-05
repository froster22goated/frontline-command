package com.frontline.net;

import com.frontline.Frontline;
import com.frontline.command.CommandService;
import com.frontline.command.Possession;
import com.frontline.command.SpawnService;
import io.netty.buffer.ByteBuf;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

/** All Frontline packets. Client handlers live in {@code com.frontline.client.ClientNet} (only loaded on the client). */
public final class Net {
    private Net() {}

    static ResourceLocation id(String path) {
        return ResourceLocation.fromNamespaceAndPath(Frontline.MODID, path);
    }

    // ------------------------------------------------------------------ client → server

    /** Enter / leave commander (RTS) mode. */
    public record CommanderMode(boolean enable, double x, double y, double z) implements CustomPacketPayload {
        public static final Type<CommanderMode> TYPE = new Type<>(id("commander_mode"));
        public static final StreamCodec<ByteBuf, CommanderMode> CODEC = StreamCodec.composite(
                ByteBufCodecs.BOOL, CommanderMode::enable, ByteBufCodecs.DOUBLE, CommanderMode::x,
                ByteBufCodecs.DOUBLE, CommanderMode::y, ByteBufCodecs.DOUBLE, CommanderMode::z, CommanderMode::new);
        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    /** Spawn request; the tag holds kind, loadout, positions, vehicle settings (see SpawnService). */
    public record Spawn(CompoundTag data) implements CustomPacketPayload {
        public static final Type<Spawn> TYPE = new Type<>(id("spawn"));
        public static final StreamCodec<ByteBuf, Spawn> CODEC = ByteBufCodecs.COMPOUND_TAG.map(Spawn::new, Spawn::data);
        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    /** An order / setting for a set of selected units (entity ids). */
    public record Command(int[] ids, CompoundTag cmd) implements CustomPacketPayload {
        public static final Type<Command> TYPE = new Type<>(id("command"));
        public static final StreamCodec<FriendlyByteBuf, Command> CODEC = StreamCodec.of(
                (buf, p) -> {
                    buf.writeVarIntArray(p.ids);
                    buf.writeNbt(p.cmd);
                },
                buf -> new Command(buf.readVarIntArray(), buf.readNbt()));
        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    /** Battle-wide control: pause / play / speed / ai_pause / team / release. */
    public record Battle(String action, float value) implements CustomPacketPayload {
        public static final Type<Battle> TYPE = new Type<>(id("battle"));
        public static final StreamCodec<ByteBuf, Battle> CODEC = StreamCodec.composite(
                ByteBufCodecs.STRING_UTF8, Battle::action, ByteBufCodecs.FLOAT, Battle::value, Battle::new);
        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    // ------------------------------------------------------------------ server → client

    /** Commander / battle state for the HUD. */
    public record State(boolean commanding, boolean possessing, boolean paused, boolean aiPaused, float tickRate, int team, String message)
            implements CustomPacketPayload {
        public static final Type<State> TYPE = new Type<>(id("state"));
        public static final StreamCodec<FriendlyByteBuf, State> CODEC = StreamCodec.of(
                (buf, p) -> {
                    buf.writeBoolean(p.commanding);
                    buf.writeBoolean(p.possessing);
                    buf.writeBoolean(p.paused);
                    buf.writeBoolean(p.aiPaused);
                    buf.writeFloat(p.tickRate);
                    buf.writeVarInt(p.team);
                    buf.writeUtf(p.message);
                },
                buf -> new State(buf.readBoolean(), buf.readBoolean(), buf.readBoolean(), buf.readBoolean(), buf.readFloat(), buf.readVarInt(), buf.readUtf()));
        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    /**
     * A placed soldier's full configuration (gear, curios, AI stats), sent on request ("get_loadout" command) so the
     * commander can edit it or save it as a preset. {@code purpose} is "edit" or "preset".
     */
    public record LoadoutData(int entityId, String purpose, CompoundTag loadout) implements CustomPacketPayload {
        public static final Type<LoadoutData> TYPE = new Type<>(id("loadout_data"));
        public static final StreamCodec<FriendlyByteBuf, LoadoutData> CODEC = StreamCodec.of(
                (buf, p) -> {
                    buf.writeVarInt(p.entityId);
                    buf.writeUtf(p.purpose);
                    buf.writeNbt(p.loadout);
                },
                buf -> new LoadoutData(buf.readVarInt(), buf.readUtf(), buf.readNbt()));
        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    /**
     * Mass battle records near the player (sent every 10 ticks): per unit id, side, kind, position, yaw (1/256 turn) and
     * health (0..255); shots (from xyz, to xyz) and deaths (xyz) since the last snapshot, for tracers and explosions.
     */
    public record SimSnapshot(int[] ids, byte[] teams, byte[] kinds, float[] pos, byte[] yaws, byte[] hps,
                              float[] shots, byte[] shotKinds, float[] deaths, byte[] deathKinds) implements CustomPacketPayload {
        public static final Type<SimSnapshot> TYPE = new Type<>(id("sim_snapshot"));
        public static final StreamCodec<FriendlyByteBuf, SimSnapshot> CODEC = StreamCodec.of(
                (buf, p) -> {
                    int n = p.ids.length;
                    buf.writeVarInt(n);
                    for (int i = 0; i < n; i++) {
                        buf.writeVarInt(p.ids[i]);
                        buf.writeByte(p.teams[i]);
                        buf.writeByte(p.kinds[i]);
                        buf.writeFloat(p.pos[i * 3]);
                        buf.writeFloat(p.pos[i * 3 + 1]);
                        buf.writeFloat(p.pos[i * 3 + 2]);
                        buf.writeByte(p.yaws[i]);
                        buf.writeByte(p.hps[i]);
                    }
                    buf.writeVarInt(p.shotKinds.length);
                    for (int i = 0; i < p.shotKinds.length; i++) {
                        for (int j = 0; j < 6; j++) buf.writeFloat(p.shots[i * 6 + j]);
                        buf.writeByte(p.shotKinds[i]);
                    }
                    buf.writeVarInt(p.deathKinds.length);
                    for (int i = 0; i < p.deathKinds.length; i++) {
                        for (int j = 0; j < 3; j++) buf.writeFloat(p.deaths[i * 3 + j]);
                        buf.writeByte(p.deathKinds[i]);
                    }
                },
                buf -> {
                    int n = buf.readVarInt();
                    int[] ids = new int[n];
                    byte[] teams = new byte[n], kinds = new byte[n], yaws = new byte[n], hps = new byte[n];
                    float[] pos = new float[n * 3];
                    for (int i = 0; i < n; i++) {
                        ids[i] = buf.readVarInt();
                        teams[i] = buf.readByte();
                        kinds[i] = buf.readByte();
                        pos[i * 3] = buf.readFloat();
                        pos[i * 3 + 1] = buf.readFloat();
                        pos[i * 3 + 2] = buf.readFloat();
                        yaws[i] = buf.readByte();
                        hps[i] = buf.readByte();
                    }
                    int s = buf.readVarInt();
                    float[] shots = new float[s * 6];
                    byte[] sk = new byte[s];
                    for (int i = 0; i < s; i++) {
                        for (int j = 0; j < 6; j++) shots[i * 6 + j] = buf.readFloat();
                        sk[i] = buf.readByte();
                    }
                    int d = buf.readVarInt();
                    float[] deaths = new float[d * 3];
                    byte[] dk = new byte[d];
                    for (int i = 0; i < d; i++) {
                        for (int j = 0; j < 3; j++) deaths[i * 3 + j] = buf.readFloat();
                        dk[i] = buf.readByte();
                    }
                    return new SimSnapshot(ids, teams, kinds, pos, yaws, hps, shots, sk, deaths, dk);
                });
        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    public static void register(RegisterPayloadHandlersEvent event) {
        PayloadRegistrar r = event.registrar("1");
        r.playToServer(CommanderMode.TYPE, CommanderMode.CODEC, (p, ctx) -> ctx.enqueueWork(() -> CommandService.commanderMode((ServerPlayer) ctx.player(), p)));
        r.playToServer(Spawn.TYPE, Spawn.CODEC, (p, ctx) -> ctx.enqueueWork(() -> SpawnService.handle((ServerPlayer) ctx.player(), p.data())));
        r.playToServer(Command.TYPE, Command.CODEC, (p, ctx) -> ctx.enqueueWork(() -> CommandService.handle((ServerPlayer) ctx.player(), p.ids(), p.cmd())));
        r.playToServer(Battle.TYPE, Battle.CODEC, (p, ctx) -> ctx.enqueueWork(() -> CommandService.battle((ServerPlayer) ctx.player(), p.action(), p.value())));
        r.playToClient(KnockdownPayload.TYPE, KnockdownPayload.CODEC, (p, ctx) -> ctx.enqueueWork(() -> com.frontline.client.ClientNet.knockdown(p)));
        r.playToClient(State.TYPE, State.CODEC, (p, ctx) -> ctx.enqueueWork(() -> com.frontline.client.ClientNet.state(p)));
        r.playToClient(LoadoutData.TYPE, LoadoutData.CODEC, (p, ctx) -> ctx.enqueueWork(() -> com.frontline.client.ClientNet.loadoutData(p)));
        r.playToClient(SimSnapshot.TYPE, SimSnapshot.CODEC, (p, ctx) -> ctx.enqueueWork(() -> com.frontline.client.ClientNet.simSnapshot(p)));
    }

    @SuppressWarnings("unused")
    private static void unused(IPayloadContext c) {}
    @SuppressWarnings("unused")
    private static final Class<?> POSSESSION = Possession.class;
}
