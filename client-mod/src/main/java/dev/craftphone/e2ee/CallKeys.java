package dev.craftphone.e2ee;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.List;

/** The keys of one call in one epoch of its conversation's group, from the MLS exporter. The server cannot derive them. */
public final class CallKeys {
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final String SIGN_LABEL = "CraftPhone call signal";
    final long generation, epoch;
    final int myLeaf;
    final List<MlsGroup.Member> members;
    final byte[] audioKey;
    private final byte[] signalKey;
    final String callId, group;

    CallKeys(MlsGroup g, long generation, String callId) {
        byte[] context = callId.getBytes(StandardCharsets.UTF_8);
        this.generation = generation;
        this.epoch = g.epoch();
        this.myLeaf = g.myLeaf();
        this.members = g.members();
        this.audioKey = g.export("CraftPhone call audio", context, SFrame.KEY);
        this.signalKey = g.export("CraftPhone call signal", context, SFrame.KEY);
        this.callId = callId;
        this.group = new String(g.id(), StandardCharsets.UTF_8);
    }

    MlsGroup.Member member(int leaf) { return members.stream().filter(m -> m.leaf() == leaf).findFirst().orElse(null); }

    public boolean has(long userId) { return members.stream().anyMatch(m -> m.userId() == userId); }

    /** Seals a video signal (it carries the WebRTC fingerprints) and signs it, so other members cannot pose as us either. */
    String sealSignal(MlsKeys.Device me, long to, String kind, String payload) { return sealSignal(me, me.userId(), myLeaf, to, kind, payload); }

    String sealSignal(MlsKeys.Device me, long from, int leaf, long to, String kind, String payload) {
        byte[] nonce = new byte[Aes.NONCE], context = context(from, leaf, to, kind);
        RANDOM.nextBytes(nonce);
        byte[] sealed = Aes.seal(signalKey, nonce, context, payload.getBytes(StandardCharsets.UTF_8));
        JsonObject o = new JsonObject();
        o.addProperty("g", generation);
        o.addProperty("e", epoch);
        o.addProperty("l", leaf);
        o.addProperty("n", Base64.getEncoder().encodeToString(nonce));
        o.addProperty("c", Base64.getEncoder().encodeToString(sealed));
        synchronized (MlsGroup.LOCK) {
            try { o.addProperty("s", Base64.getEncoder().encodeToString(MlsKeys.SUITE.signWithLabel(me.signaturePrivate(), SIGN_LABEL, signed(context, nonce, sealed)))); }
            catch (Exception e) { throw new E2eeException("Could not sign", e); }
        }
        return o.toString();
    }

    String openSignal(long from, long to, String kind, String json) {
        try {
            JsonObject o = JsonParser.parseString(json).getAsJsonObject();
            int leaf = o.get("l").getAsInt();
            byte[] nonce = Base64.getDecoder().decode(o.get("n").getAsString()), sealed = Base64.getDecoder().decode(o.get("c").getAsString());
            byte[] context = context(from, leaf, to, kind);
            MlsGroup.Member m = member(leaf);
            if (m == null || m.userId() != from) throw new E2eeException("The call signal is not from this member");
            synchronized (MlsGroup.LOCK) {
                if (!MlsKeys.SUITE.verifyWithLabel(m.signatureKey(), SIGN_LABEL, signed(context, nonce, sealed), Base64.getDecoder().decode(o.get("s").getAsString())))
                    throw new E2eeException("The call signal has an invalid signature");
            }
            return new String(Aes.open(signalKey, nonce, context, sealed, 0), StandardCharsets.UTF_8);
        } catch (E2eeException e) {
            throw e;
        } catch (Exception e) {
            throw new E2eeException("The call signal is not encrypted correctly", e);
        }
    }

    /** Who a sealed signal says it is from, or null. {@link #openSignal} checks that it is true. */
    MlsGroup.Member signer(String json) {
        try { return member(JsonParser.parseString(json).getAsJsonObject().get("l").getAsInt()); }
        catch (RuntimeException e) { return null; }
    }

    /** Whether a sealed signal was made with these keys; false also for anything unreadable. */
    static boolean madeWith(String json, long generation, long epoch) {
        try { JsonObject o = JsonParser.parseString(json).getAsJsonObject(); return o.get("g").getAsLong() == generation && o.get("e").getAsLong() == epoch; }
        catch (RuntimeException e) { return false; }
    }

    private byte[] context(long from, int leaf, long to, String kind) {
        return (callId + "|" + from + "|" + leaf + "|" + to + "|" + kind + "|" + generation + "|" + epoch).getBytes(StandardCharsets.UTF_8);
    }

    private static byte[] signed(byte[] context, byte[] nonce, byte[] sealed) {
        return java.nio.ByteBuffer.allocate(4 + context.length + nonce.length + sealed.length).putInt(context.length).put(context).put(nonce).put(sealed).array();
    }

    @Override public String toString() { return "CallKeys[" + generation + ":" + epoch + "]"; } // never the keys
}
