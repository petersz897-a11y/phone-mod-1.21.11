package dev.craftphone.svc;

import de.maxhenkel.voicechat.api.Group;
import de.maxhenkel.voicechat.api.VoicechatConnection;
import de.maxhenkel.voicechat.api.VoicechatServerApi;
import de.maxhenkel.voicechat.api.events.JoinGroupEvent;
import de.maxhenkel.voicechat.api.events.LeaveGroupEvent;
import de.maxhenkel.voicechat.api.events.MicrophonePacketEvent;

import java.security.SecureRandom;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Simple Voice Chat server side, through its official API only (de.maxhenkel.voicechat:voicechat-api). One private group per
 * routed call: ISOLATED (members hear only each other and nearby players don't hear them), hidden from the group list,
 * non-persistent (Simple Voice Chat deletes it when empty) and protected by a random password so nobody can join it from the
 * group screen. Only loaded when Simple Voice Chat is installed (created from {@link CraftPhoneSvcPlugin}).
 * Group calls run on the server thread; the event handlers may run on voice chat threads and only read/post.
 */
public final class SvcServerBridge implements VoiceGroups {
    private static final SecureRandom RANDOM = new SecureRandom();
    private static volatile SvcServerBridge current;

    private final VoicechatServerApi api;
    /** call key -> our group id. */
    private final Map<String, UUID> callGroups = new ConcurrentHashMap<>();
    /** player -> the group they were in before the call (null value: none). */
    private final Map<UUID, UUID> previous = new ConcurrentHashMap<>();
    /** player -> call key, for members we put into a call group. */
    private final Map<UUID, String> memberOf = new ConcurrentHashMap<>();
    private volatile Set<UUID> muted = Set.of();
    private volatile boolean applying; // our own setGroup calls fire join/leave events too

    SvcServerBridge(VoicechatServerApi api) { this.api = api; }

    static SvcServerBridge current() { return current; }

    static void started(VoicechatServerApi api) { current = new SvcServerBridge(api); CallRouter.setVoiceGroups(current); }

    static void stopped() { current = null; CallRouter.setVoiceGroups(null); }

    @Override
    public boolean eligible(UUID player) {
        VoicechatConnection c = api.getConnectionOf(player);
        return c != null && c.isInstalled() && c.isConnected() && !c.isDisabled();
    }

    @Override
    public boolean group(String callKey, Set<UUID> members) {
        UUID gid = callGroups.get(callKey);
        Group g = gid == null ? null : api.getGroup(gid);
        if (g == null) {
            byte[] pw = new byte[12];
            RANDOM.nextBytes(pw);
            g = api.groupBuilder().setName("CraftPhone call").setPassword(java.util.HexFormat.of().formatHex(pw))
                    .setHidden(true).setPersistent(false).setType(Group.Type.ISOLATED).build();
            callGroups.put(callKey, g.getId());
        }
        applying = true;
        try {
            for (UUID m : members) {
                VoicechatConnection c = api.getConnectionOf(m);
                if (c == null) return false;
                Group now = c.getGroup();
                if (now != null && now.getId().equals(g.getId())) continue;
                if (!memberOf.containsKey(m)) previous.put(m, now == null ? NO_GROUP : now.getId());
                memberOf.put(m, callKey);
                c.setGroup(g); // creates the group with its first member
            }
        } finally { applying = false; }
        for (UUID m : members) { // read back: the connection object is a snapshot, so fetch it again
            VoicechatConnection c = api.getConnectionOf(m);
            if (c == null || c.getGroup() == null || !c.getGroup().getId().equals(g.getId())) return false;
        }
        return true;
    }

    private static final UUID NO_GROUP = new UUID(0, 0);

    @Override
    public void release(UUID player) {
        String key = memberOf.remove(player);
        UUID prev = previous.remove(player);
        if (key == null) return;
        UUID gid = callGroups.get(key);
        VoicechatConnection c = api.getConnectionOf(player);
        applying = true;
        try {
            if (c != null && c.getGroup() != null && c.getGroup().getId().equals(gid)) {
                Group back = prev == null || prev.equals(NO_GROUP) ? null : api.getGroup(prev); // previous group may be gone
                c.setGroup(back);
            }
        } finally { applying = false; }
        if (gid != null && !memberOf.containsValue(key)) {
            callGroups.remove(key);
            api.removeGroup(gid); // usually already removed by voice chat when it emptied; false is fine
        }
    }

    @Override
    public void setMuted(Set<UUID> muted) { this.muted = Set.copyOf(muted); }

    // ---- events (registered by the plugin) ----

    /** CraftPhone mute inside a call group: drop the player's microphone packets on the server. */
    void onMicrophone(MicrophonePacketEvent e) {
        VoicechatConnection sender = e.getSenderConnection();
        if (sender != null && muted.contains(sender.getPlayer().getUuid()) && memberOf.containsKey(sender.getPlayer().getUuid())) e.cancel();
    }

    void onJoin(JoinGroupEvent e) {
        if (applying || e.getConnection() == null) return;
        UUID p = e.getConnection().getPlayer().getUuid();
        Group target = e.getGroup();
        boolean ours = target != null && callGroups.containsValue(target.getId());
        String key = memberOf.get(p);
        if (ours && (key == null || !target.getId().equals(callGroups.get(key)))) { e.cancel(); return; } // nobody else joins a call group
        if (key != null && !ours) CallRouter.optOut(key); // a member switched to another group by themselves
    }

    void onLeave(LeaveGroupEvent e) {
        if (applying || e.getConnection() == null) return;
        String key = memberOf.get(e.getConnection().getPlayer().getUuid());
        if (key != null) CallRouter.optOut(key);
    }

    // ---- diagnostics / tests ----

    /** Our call groups as seen through the API: group id -> names of the players in it, plus whether it still exists. */
    public static Map<String, Object> describe() {
        SvcServerBridge b = current;
        Map<String, Object> out = new LinkedHashMap<>();
        if (b == null) { out.put("running", false); return out; }
        out.put("running", true);
        Map<String, Set<UUID>> members = new HashMap<>();
        Map<UUID, Group> all = new HashMap<>();
        for (Group g : b.api.getGroups()) all.put(g.getId(), g);
        for (Map.Entry<String, UUID> e : b.callGroups.entrySet()) {
            Group g = all.get(e.getValue());
            members.put(e.getKey(), new HashSet<>());
            out.put("group:" + e.getKey(), g == null ? "missing" : "exists type=" + typeName(g.getType()) + " hidden=" + g.isHidden() + " password=" + g.hasPassword() + " persistent=" + g.isPersistent());
        }
        out.put("callGroups", b.callGroups.size());
        out.put("allGroups", all.size());
        return out;
    }

    /** Players (UUIDs) whose voice chat connection is currently in a group with this id. */
    public static Set<UUID> membersOfGroupFor(String callKey, Iterable<UUID> candidates) {
        SvcServerBridge b = current;
        Set<UUID> out = new HashSet<>();
        if (b == null) return out;
        UUID gid = b.callGroups.get(callKey);
        for (UUID u : candidates) {
            VoicechatConnection c = b.api.getConnectionOf(u);
            if (c != null && c.getGroup() != null && c.getGroup().getId().equals(gid)) out.add(u);
        }
        return out;
    }

    /** Number of groups on the voice chat server right now (API getGroups). */
    public static int groupCount() { SvcServerBridge b = current; return b == null ? -1 : b.api.getGroups().size(); }

    /** The group the player's voice chat connection is in right now (name), or null. */
    public static String groupNameOf(UUID player) {
        SvcServerBridge b = current;
        VoicechatConnection c = b == null ? null : b.api.getConnectionOf(player);
        return c == null || c.getGroup() == null ? null : c.getGroup().getName();
    }

    public static boolean isEligible(UUID player) { SvcServerBridge b = current; return b != null && b.eligible(player); }

    /** Server drops this player's microphone packets (CraftPhone mute in a call group). */
    public static boolean mutedOnServer(UUID player) { SvcServerBridge b = current; return b != null && b.muted.contains(player) && b.memberOf.containsKey(player); }

    /** Tests: put a player into a new ordinary group, as if they had joined one themselves. */
    public static boolean testJoinGroup(UUID player, String name) {
        SvcServerBridge b = current;
        VoicechatConnection c = b == null ? null : b.api.getConnectionOf(player);
        if (c == null) return false;
        c.setGroup(b.api.groupBuilder().setName(name).setType(Group.Type.NORMAL).build());
        return true;
    }

    /** Tests: take a player out of their group. */
    public static void testLeaveGroup(UUID player) {
        SvcServerBridge b = current;
        VoicechatConnection c = b == null ? null : b.api.getConnectionOf(player);
        if (c != null) c.setGroup(null);
    }

    private static String typeName(Group.Type t) {
        return t == Group.Type.ISOLATED ? "ISOLATED" : t == Group.Type.OPEN ? "OPEN" : t == Group.Type.NORMAL ? "NORMAL" : "?";
    }
}
