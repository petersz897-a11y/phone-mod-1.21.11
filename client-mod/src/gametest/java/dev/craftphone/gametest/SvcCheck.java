package dev.craftphone.gametest;

import com.google.gson.JsonObject;
import dev.craftphone.os.PhoneOS;
import dev.craftphone.svc.CallRouter;
import dev.craftphone.svc.SvcClient;
import dev.craftphone.svc.SvcServerBridge;
import dev.craftphone.svc.SvcStatus;
import dev.craftphone.video.AudioRoute;
import dev.craftphone.voice.AudioEngine;
import dev.craftphone.voice.CallManager;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.server.network.ServerPlayerEntity;

import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/**
 * Simple Voice Chat routing with two real clients on one server that runs Simple Voice Chat + the CraftPhone companion
 * (A's LAN world, then a dedicated server). Verified through voice chat's server API: during the call a private group holds
 * exactly A and B, both clients route the call to SVC_GROUP and their CraftPhone relay packet counters stop; after hanging up
 * both are out of it, A is back in its previous group and the call group is gone. Runs only when the voicechat mod is loaded.
 */
final class SvcCheck {
    private final ClientGameTestContext ctx;
    private final TwoClients.Sync sync;
    private final BiConsumer<Boolean, String> check;
    private final Consumer<String> log;

    SvcCheck(ClientGameTestContext ctx, TwoClients.Sync sync, BiConsumer<Boolean, String> check, Consumer<String> log) {
        this.ctx = ctx; this.sync = sync; this.check = check; this.log = log;
    }

    static boolean active() { return FabricLoader.getInstance().isModLoaded("voicechat"); }

    /** A non-silent test signal, so the CraftPhone relay really sends while it is the route (played at volume 0). */
    static AudioEngine.FrameSource tone() {
        long[] n = {0};
        return frame -> { for (int i = 0; i < frame.length; i++) frame[i] = (short) (2500 * Math.sin(2 * Math.PI * 440 * n[0]++ / 48_000.0)); return true; };
    }

    private AudioRoute route() { return ctx.computeOnClient(c -> PhoneOS.get().calls().audioRoute()); }

    void runA(String phase, TestServerContext server, long bId) {
        log.accept("SVC phase '" + phase + "'");
        UUID[] ids = server.computeOnServer(s -> {
            UUID a = null, b = null;
            for (ServerPlayerEntity p : s.getPlayerManager().getPlayerList()) if (p.getGameProfile().name().equals("PhoneB")) b = p.getUuid(); else a = p.getUuid();
            return new UUID[]{a, b};
        });
        UUID a = ids[0], b = ids[1];
        check.accept(a != null && b != null, phase + ": A and B are both on the server");
        boolean ready = false;
        for (int i = 0; i < 900 && !ready; i++) {
            ready = server.computeOnServer(s -> CallRouter.svcAvailable() && SvcServerBridge.isEligible(a) && SvcServerBridge.isEligible(b));
            if (!ready) ctx.waitTick();
        }
        check.accept(ready, phase + ": Simple Voice Chat server running, A and B connected to it (server API: installed, connected, not disabled)");
        check.accept(TwoClients.waitFor(ctx, () -> Boolean.TRUE.equals(SvcStatus.clientConnected), 400), phase + ": A's client API reports voice chat connected");
        check.accept(TwoClients.waitFor(ctx, () -> Boolean.TRUE.equals(SvcClient.serverSvc()), 200), phase + ": companion tells A the server routes calls through Simple Voice Chat");

        // A sits in an ordinary group before the call: it must get it back afterwards.
        check.accept(server.computeOnServer(s -> SvcServerBridge.testJoinGroup(a, "lobby")), phase + ": A joined a 'lobby' group");
        check.accept("lobby".equals(server.computeOnServer(s -> SvcServerBridge.groupNameOf(a))), phase + ": A is in 'lobby'");

        ctx.runOnClient(c -> PhoneOS.get().calls().setTestSource(tone()));
        sync.put(phase + "-a-call", "1");
        ctx.runOnClient(c -> PhoneOS.get().backend().post("/api/v1/conversations/direct", body("userId", bId))
                .thenAccept(r -> PhoneOS.get().calls().start(r.getAsJsonObject().get("id").getAsLong())));
        check.accept(TwoClients.waitFor(ctx, () -> PhoneOS.get().calls().state() == CallManager.State.IN_CALL, 1200), phase + ": B answered, A in the call");
        long callId = ctx.computeOnClient(c -> PhoneOS.get().calls().callId());
        check.accept(TwoClients.waitFor(ctx, () -> PhoneOS.get().calls().audioRoute() == AudioRoute.SVC_GROUP, 400), phase + ": A's call audio routed to SVC_GROUP");
        check.accept(ctx.computeOnClient(c -> !PhoneOS.get().calls().endToEnd() && PhoneOS.get().calls().protection().contains("not end-to-end encrypted")), phase + ": A's call screen says the sound is not end-to-end encrypted");
        long relayAtSwitch = ctx.computeOnClient(c -> PhoneOS.get().calls().audioPacketsSent());
        log.accept(phase + ": A sent " + relayAtSwitch + " relay packets before the switch (ringing + until the group formed)");

        Set<UUID> routed = server.computeOnServer(s -> CallRouter.svcMembers(callId));
        check.accept(routed.equals(Set.of(a, b)), phase + ": companion routed exactly A and B (" + routed.size() + ")");
        String key = server.computeOnServer(s -> CallRouter.callKeyOf(a));
        Set<UUID> inGroup = server.computeOnServer(s -> {
            Set<UUID> online = new HashSet<>();
            for (ServerPlayerEntity p : s.getPlayerManager().getPlayerList()) online.add(p.getUuid());
            return SvcServerBridge.membersOfGroupFor(key, online);
        });
        check.accept(inGroup.equals(Set.of(a, b)), phase + ": voice chat API: the call group contains exactly A and B");
        Map<String, Object> d = server.computeOnServer(s -> SvcServerBridge.describe());
        String g = String.valueOf(d.get("group:" + key));
        log.accept(phase + ": voice chat groups " + d);
        check.accept(g.contains("type=ISOLATED") && g.contains("hidden=true") && g.contains("password=true") && g.contains("persistent=false"),
                phase + ": call group is isolated, hidden, password-protected, not persistent (" + g + ")");
        check.accept("CraftPhone call".equals(server.computeOnServer(s -> SvcServerBridge.groupNameOf(b))), phase + ": B's voice chat connection is in the call group");

        // One audio path: the relay stops on both sides.
        long s1 = ctx.computeOnClient(c -> PhoneOS.get().calls().audioPacketsSent()), r1 = ctx.computeOnClient(c -> PhoneOS.get().calls().audioPacketsReceived());
        ctx.waitTicks(80);
        long s2 = ctx.computeOnClient(c -> PhoneOS.get().calls().audioPacketsSent()), r2 = ctx.computeOnClient(c -> PhoneOS.get().calls().audioPacketsReceived());
        check.accept(s1 == s2 && r1 == r2, phase + ": A's CraftPhone relay packets stopped (sent " + s1 + "->" + s2 + ", received " + r1 + "->" + r2 + ")");
        check.accept(ctx.computeOnClient(c -> PhoneOS.get().calls().engine() == null), phase + ": A's relay audio engine is off");
        String bReport = sync.await(ctx, phase + "-b-svc", 1200);
        check.accept(bReport != null && bReport.startsWith("SVC_GROUP frozen"), phase + ": B: " + bReport);

        TwoClients.openPhone(ctx, "phone", null);
        ctx.waitTicks(10);
        ctx.takeScreenshot("craftphone-svc-" + phase + "-call-screen");
        ctx.setScreen(() -> null);

        // CraftPhone mute is enforced in the group by dropping A's microphone packets on the server.
        ctx.runOnClient(c -> PhoneOS.get().calls().toggleMute());
        boolean mutedOk = false;
        for (int i = 0; i < 100 && !mutedOk; i++) { mutedOk = server.computeOnServer(s -> SvcServerBridge.mutedOnServer(a)); if (!mutedOk) ctx.waitTick(); }
        check.accept(mutedOk, phase + ": CraftPhone mute -> server drops A's voice chat microphone packets");
        ctx.runOnClient(c -> PhoneOS.get().calls().toggleMute());
        boolean unmutedOk = false;
        for (int i = 0; i < 100 && !unmutedOk; i++) { unmutedOk = !server.computeOnServer(s -> SvcServerBridge.mutedOnServer(a)); if (!unmutedOk) ctx.waitTick(); }
        check.accept(unmutedOk, phase + ": unmute -> A's microphone packets pass again");
        // CraftPhone push-to-talk must hold in the voice chat group too: not holding the key means nothing is transmitted.
        ctx.runOnClient(c -> PhoneOS.get().settings().pushToTalk = true);
        boolean pttSilent = false;
        for (int i = 0; i < 100 && !pttSilent; i++) { pttSilent = server.computeOnServer(s -> SvcServerBridge.mutedOnServer(a)); if (!pttSilent) ctx.waitTick(); }
        check.accept(pttSilent, phase + ": push-to-talk on, key not held -> server drops A's voice chat microphone packets");
        ctx.runOnClient(c -> PhoneOS.get().settings().pushToTalk = false);
        boolean pttOff = false;
        for (int i = 0; i < 100 && !pttOff; i++) { pttOff = !server.computeOnServer(s -> SvcServerBridge.mutedOnServer(a)); if (!pttOff) ctx.waitTick(); }
        check.accept(pttOff, phase + ": push-to-talk off -> A's microphone packets pass again");

        // Hang up: both out, A back in 'lobby', the call group removed.
        ctx.runOnClient(c -> PhoneOS.get().calls().hangUp());
        check.accept(TwoClients.waitFor(ctx, () -> !PhoneOS.get().calls().active(), 200), phase + ": A hung up");
        check.accept(route() == AudioRoute.NONE, phase + ": A's audio route back to NONE");
        boolean cleaned = false;
        for (int i = 0; i < 200 && !cleaned; i++) {
            cleaned = server.computeOnServer(s -> CallRouter.svcMembers(callId).isEmpty() && "lobby".equals(SvcServerBridge.groupNameOf(a))
                    && SvcServerBridge.groupNameOf(b) == null && !String.valueOf(SvcServerBridge.describe().get("group:" + key)).startsWith("exists"));
            if (!cleaned) ctx.waitTick();
        }
        Map<String, Object> after = server.computeOnServer(s -> SvcServerBridge.describe());
        log.accept(phase + ": after hang-up " + after + ", A in " + server.computeOnServer(s -> SvcServerBridge.groupNameOf(a)) + ", B in " + server.computeOnServer(s -> SvcServerBridge.groupNameOf(b)));
        check.accept(cleaned, phase + ": after hang-up A is back in 'lobby', B in no group, the call group is gone");
        check.accept(server.computeOnServer(s -> SvcServerBridge.groupCount()) == 1, phase + ": only 'lobby' remains on the voice chat server");
        server.runOnServer(s -> SvcServerBridge.testLeaveGroup(a));
        boolean none = false;
        for (int i = 0; i < 100 && !none; i++) { none = server.computeOnServer(s -> SvcServerBridge.groupCount()) == 0; if (!none) ctx.waitTick(); }
        check.accept(none, phase + ": A left 'lobby'; no groups left");
        String bEnd = sync.await(ctx, phase + "-b-ended", 600);
        check.accept(bEnd != null && bEnd.startsWith("NONE"), phase + ": B after hang-up: " + bEnd);
        ctx.runOnClient(c -> PhoneOS.get().calls().setTestSource(frame -> { java.util.Arrays.fill(frame, (short) 0); return true; }));
    }

    void runB(String phase) {
        check.accept(sync.await(ctx, phase + "-a-call", 3000) != null, phase + ": A is about to call");
        check.accept(TwoClients.waitFor(ctx, () -> Boolean.TRUE.equals(SvcStatus.clientConnected), 400), phase + ": B's client API reports voice chat connected");
        ctx.runOnClient(c -> PhoneOS.get().calls().setTestSource(tone()));
        check.accept(TwoClients.waitFor(ctx, () -> PhoneOS.get().calls().state() == CallManager.State.INCOMING, 1200), phase + ": B's phone rings");
        ctx.runOnClient(c -> PhoneOS.get().calls().accept());
        check.accept(TwoClients.waitFor(ctx, () -> PhoneOS.get().calls().state() == CallManager.State.IN_CALL, 300), phase + ": B in the call");
        boolean svc = TwoClients.waitFor(ctx, () -> PhoneOS.get().calls().audioRoute() == AudioRoute.SVC_GROUP, 400);
        check.accept(svc, phase + ": B's call audio routed to SVC_GROUP");
        check.accept(ctx.computeOnClient(c -> !PhoneOS.get().calls().endToEnd() && PhoneOS.get().calls().protection().contains("not end-to-end encrypted")), phase + ": B's call screen says the sound is not end-to-end encrypted");
        long s1 = ctx.computeOnClient(c -> PhoneOS.get().calls().audioPacketsSent()), r1 = ctx.computeOnClient(c -> PhoneOS.get().calls().audioPacketsReceived());
        ctx.waitTicks(80);
        long s2 = ctx.computeOnClient(c -> PhoneOS.get().calls().audioPacketsSent()), r2 = ctx.computeOnClient(c -> PhoneOS.get().calls().audioPacketsReceived());
        boolean frozen = s1 == s2 && r1 == r2;
        check.accept(frozen, phase + ": B's CraftPhone relay packets stopped (sent " + s1 + "->" + s2 + ", received " + r1 + "->" + r2 + ")");
        sync.put(phase + "-b-svc", (svc ? "SVC_GROUP" : route()) + (frozen ? " frozen" : " NOT frozen") + " sent " + s1 + "->" + s2 + " received " + r1 + "->" + r2);
        check.accept(TwoClients.waitFor(ctx, () -> !PhoneOS.get().calls().active(), 1500), phase + ": call ended for B");
        sync.put(phase + "-b-ended", route() + " engine=" + ctx.computeOnClient(c -> PhoneOS.get().calls().engine() == null ? "off" : "on"));
        ctx.runOnClient(c -> PhoneOS.get().calls().setTestSource(frame -> { java.util.Arrays.fill(frame, (short) 0); return true; }));
    }

    private static JsonObject body(String k, long v) { JsonObject o = new JsonObject(); o.addProperty(k, v); return o; }
}
