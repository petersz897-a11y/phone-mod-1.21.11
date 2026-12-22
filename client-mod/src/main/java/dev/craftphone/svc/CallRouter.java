package dev.craftphone.svc;

import dev.craftphone.svc.RouteDecision.Announcement;
import dev.craftphone.svc.RouteDecision.Decision;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Server companion side of call audio routing. Clients announce their CraftPhone call; when all of a call's participants are
 * on this server and connected to Simple Voice Chat, they are moved into a private voice chat group and told to stop the
 * CraftPhone relay; otherwise everyone stays on the relay. Holds no Simple Voice Chat types: those live in
 * {@link SvcServerBridge}, which exists only when Simple Voice Chat is installed. All state is touched on the server thread.
 */
public final class CallRouter {
    private static final Logger LOG = LoggerFactory.getLogger("CraftPhone");
    private static final Map<UUID, Announcement> ANNOUNCED = new HashMap<>();
    private static Map<UUID, Decision> last = new HashMap<>();
    private static final Set<String> OPTED_OUT = new HashSet<>();
    private static volatile VoiceGroups groups;
    private static volatile MinecraftServer server;

    private CallRouter() {}

    /** Both sides: the payload types (clients must know them even on servers without the companion). */
    public static void registerPayloads() {
        PayloadTypeRegistry.playC2S().register(RoutePayloads.Announce.ID, RoutePayloads.Announce.CODEC);
        PayloadTypeRegistry.playS2C().register(RoutePayloads.Route.ID, RoutePayloads.Route.CODEC);
    }

    /** Companion enabled: receive announcements and track players. */
    public static void initServer() {
        ServerLifecycleEvents.SERVER_STARTING.register(s -> server = s);
        ServerLifecycleEvents.SERVER_STOPPED.register(s -> { server = null; ANNOUNCED.clear(); last = new HashMap<>(); OPTED_OUT.clear(); });
        ServerPlayNetworking.registerGlobalReceiver(RoutePayloads.Announce.ID, (p, ctx) -> {
            UUID id = ctx.player().getUuid();
            if (p.callId() <= 0) ANNOUNCED.remove(id);
            else ANNOUNCED.put(id, new Announcement(p.callId(), p.key(), Math.max(0, Math.min(p.participants(), 64)), p.muted()));
            reevaluate();
        });
        ServerPlayConnectionEvents.JOIN.register((h, sender, s) -> s.execute(() -> send(h.player, null)));
        ServerPlayConnectionEvents.DISCONNECT.register((h, s) -> s.execute(() -> { ANNOUNCED.remove(h.player.getUuid()); reevaluate(); }));
    }

    /** Simple Voice Chat's server started (bridge) or stopped (null). */
    public static void setVoiceGroups(VoiceGroups g) {
        groups = g;
        onServerThread(() -> {
            MinecraftServer s = server;
            if (s != null) for (ServerPlayerEntity p : s.getPlayerManager().getPlayerList()) send(p, last.get(p.getUuid()));
            reevaluate();
        });
    }

    public static boolean svcAvailable() { return groups != null; }

    /** A participant left the call's group by themselves: that call goes back to the relay for everyone. */
    public static void optOut(String callKey) { onServerThread(() -> { OPTED_OUT.add(callKey); reevaluate(); }); }

    /** A player's voice chat state changed (connected, disconnected, disabled). */
    public static void voiceStateChanged() { onServerThread(CallRouter::reevaluate); }

    public static void onServerThread(Runnable r) {
        MinecraftServer s = server;
        if (s == null) return;
        if (s.isOnThread()) r.run(); else s.execute(r);
    }

    /** Members of a call currently routed through the voice chat group (server thread; for tests and diagnostics). */
    public static Set<UUID> svcMembers(long callId) {
        Set<UUID> out = new HashSet<>();
        for (Map.Entry<UUID, Decision> e : last.entrySet()) if (e.getValue().svc() && e.getValue().callId() == callId) out.add(e.getKey());
        return out;
    }

    /** The call key players of an SVC-routed call share, or null. */
    public static String callKeyOf(UUID player) {
        Decision d = last.get(player);
        return d != null && d.svc() ? d.callKey() : null;
    }

    private static void reevaluate() {
        VoiceGroups g = groups;
        Map<UUID, Decision> now = RouteDecision.decide(ANNOUNCED, g != null, g == null ? u -> false : g::eligible, OPTED_OUT);
        Set<String> live = new HashSet<>();
        for (Announcement a : ANNOUNCED.values()) live.add(a.callKey());
        OPTED_OUT.retainAll(live);
        // 1. Leave call groups first (back to each player's previous group), then 2. tell clients, then 3. form groups:
        // relay stops before the group carries audio, and starts only after the group is gone, so nothing is heard twice.
        try {
            for (Map.Entry<UUID, Decision> e : last.entrySet()) {
                Decision d = now.get(e.getKey());
                if (e.getValue().svc() && (d == null || !d.svc() || !d.callKey().equals(e.getValue().callKey())) && g != null) g.release(e.getKey());
            }
        } catch (RuntimeException | LinkageError ex) { LOG.warn("[CraftPhone] Leaving voice chat group failed", ex); }
        Set<UUID> everyone = new HashSet<>(last.keySet());
        everyone.addAll(now.keySet());
        MinecraftServer s = server;
        for (UUID u : everyone) {
            if (Objects.equals(now.get(u), last.get(u))) continue;
            ServerPlayerEntity p = s == null ? null : s.getPlayerManager().getPlayer(u);
            if (p != null) send(p, now.get(u));
        }
        last = now;
        if (g == null) return;
        try {
            Map<String, Set<UUID>> svcCalls = new HashMap<>();
            Set<UUID> muted = new HashSet<>();
            for (Map.Entry<UUID, Decision> e : now.entrySet()) {
                if (!e.getValue().svc()) continue;
                svcCalls.computeIfAbsent(e.getValue().callKey(), k -> new HashSet<>()).add(e.getKey());
                if (ANNOUNCED.get(e.getKey()).muted()) muted.add(e.getKey());
            }
            g.setMuted(muted);
            for (Map.Entry<String, Set<UUID>> c : svcCalls.entrySet()) {
                boolean ok;
                try { ok = g.group(c.getKey(), c.getValue()); }
                catch (RuntimeException | LinkageError ex) { LOG.warn("[CraftPhone] Forming voice chat group failed", ex); ok = false; }
                if (!ok) { // never leave clients believing in a group that isn't there: back to the relay
                    LOG.warn("[CraftPhone] Voice chat group for a call could not be formed; using the CraftPhone relay");
                    OPTED_OUT.add(c.getKey());
                    if (s != null) s.execute(CallRouter::reevaluate);
                }
            }
        } catch (RuntimeException | LinkageError ex) { LOG.warn("[CraftPhone] Voice chat routing failed", ex); }
    }

    private static void send(ServerPlayerEntity p, Decision d) {
        if (!ServerPlayNetworking.canSend(p, RoutePayloads.Route.ID)) return;
        ServerPlayNetworking.send(p, new RoutePayloads.Route(groups != null, d == null ? -1 : d.callId(), d != null && d.svc(), d == null ? "" : d.detail()));
    }
}
