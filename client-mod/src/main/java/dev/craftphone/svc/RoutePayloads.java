package dev.craftphone.svc;

import dev.craftphone.companion.CraftPhoneCommon;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.codec.PacketCodecs;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

/** Payloads between a client and the server companion that decide where call audio flows (Simple Voice Chat group or CraftPhone relay). */
public final class RoutePayloads {
    private RoutePayloads() {}

    /**
     * Client -> companion: "I am in CraftPhone call {@code callId}, which has {@code participants} joined people; here is the
     * call's route key (only joined participants can get it from the backend)". callId -1 = not in a call.
     */
    public record Announce(long callId, String key, int participants, boolean muted) implements CustomPayload {
        public static final Id<Announce> ID = new Id<>(Identifier.of(CraftPhoneCommon.MOD_ID, "call_announce"));
        public static final PacketCodec<RegistryByteBuf, Announce> CODEC = PacketCodec.tuple(
                PacketCodecs.VAR_LONG, Announce::callId, PacketCodecs.string(64), Announce::key,
                PacketCodecs.VAR_INT, Announce::participants, PacketCodecs.BOOLEAN, Announce::muted, Announce::new);
        public static final Announce NONE = new Announce(-1, "", 0, false);

        @Override public Id<? extends CustomPayload> getId() { return ID; }
    }

    /**
     * Companion -> client: whether this server can route calls through Simple Voice Chat at all ({@code serverSvc}), and the
     * decision for the client's announced call ({@code svcGroup}; callId -1 when there is none) with a short reason.
     */
    public record Route(boolean serverSvc, long callId, boolean svcGroup, String detail) implements CustomPayload {
        public static final Id<Route> ID = new Id<>(Identifier.of(CraftPhoneCommon.MOD_ID, "call_route"));
        public static final PacketCodec<RegistryByteBuf, Route> CODEC = PacketCodec.tuple(
                PacketCodecs.BOOLEAN, Route::serverSvc, PacketCodecs.VAR_LONG, Route::callId,
                PacketCodecs.BOOLEAN, Route::svcGroup, PacketCodecs.string(200), Route::detail, Route::new);

        @Override public Id<? extends CustomPayload> getId() { return ID; }
    }
}
