package dev.craftphone.svc;

import dev.craftphone.os.PhoneOS;
import dev.craftphone.voice.CallManager;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.MinecraftClient;

/**
 * Client side of call audio routing. While in a call it tells the server companion (if the current server has one) the
 * call id, the call's route key from the backend, the number of joined participants and the CraftPhone mute; the companion
 * answers whether this call now runs in a Simple Voice Chat group, and {@link CallManager} stops or restarts the relay.
 * Without a companion nothing is sent and calls stay on the CraftPhone relay (works across servers).
 */
public final class SvcClient {
    private static RoutePayloads.Announce sent;
    private static long keyFor = -1;
    private static String key;
    /** From the companion: null = no companion answer on this server yet; true = server routes calls through Simple Voice Chat. */
    private static volatile Boolean serverSvc;
    private static volatile String detail = "";

    private SvcClient() {}

    public static void init() {
        ClientPlayNetworking.registerGlobalReceiver(RoutePayloads.Route.ID, (p, ctx) -> onRoute(p));
        ClientPlayConnectionEvents.JOIN.register((h, s, c) -> c.execute(() -> { sent = null; serverSvc = null; detail = ""; }));
        ClientPlayConnectionEvents.DISCONNECT.register((h, c) -> c.execute(() -> {
            sent = null; serverSvc = null; detail = "";
            CallManager cm = calls();
            if (cm != null) cm.setSvcRoute(cm.callId(), false); // left the server: its voice chat group is gone, back to the relay
        }));
        ClientTickEvents.END_CLIENT_TICK.register(SvcClient::tick);
    }

    public static Boolean serverSvc() { return serverSvc; }
    public static String detail() { return detail; }

    private static CallManager calls() { PhoneOS os = PhoneOS.get(); return os == null ? null : os.calls(); }

    private static void onRoute(RoutePayloads.Route r) {
        serverSvc = r.serverSvc();
        detail = r.detail();
        CallManager cm = calls();
        if (cm == null) return;
        if (r.callId() == cm.callId()) cm.setSvcRoute(r.callId(), r.svcGroup());
        else cm.setSvcRoute(cm.callId(), false);
    }

    private static void tick(MinecraftClient client) {
        CallManager cm = calls();
        if (cm == null || client.getNetworkHandler() == null) return;
        long id = cm.state() == CallManager.State.IN_CALL ? cm.callId() : -1;
        if (id != keyFor) {
            keyFor = id;
            key = null;
            if (id > 0) PhoneOS.get().backend().get("/api/v1/calls/" + id + "/route-key").whenComplete((r, e) -> client.execute(() -> {
                if (e == null && keyFor == id) key = r.getAsJsonObject().get("key").getAsString();
            }));
        }
        RoutePayloads.Announce a = id > 0 && key != null ? new RoutePayloads.Announce(id, key, cm.joinedCount(), cm.micSilenced()) : RoutePayloads.Announce.NONE;
        if (a.equals(sent) || !ClientPlayNetworking.canSend(RoutePayloads.Announce.ID)) return;
        ClientPlayNetworking.send(a);
        sent = a;
    }
}
