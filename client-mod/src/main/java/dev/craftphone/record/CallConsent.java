package dev.craftphone.record;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.craftphone.os.PhoneOS;
import dev.craftphone.ui.Gfx;
import dev.craftphone.ui.Rect;
import dev.craftphone.ui.Ui;

import java.util.LinkedHashSet;
import java.util.Set;

/**
 * Informed consent for recording a call. Everyone in the call must press Allow before a recording that shows or
 * plays the call can start; one Decline blocks it; withdrawing stops it. The backend relays these events only
 * between members of the same call and refuses "started" until everyone agreed. Everyone sees the red
 * "Recording" banner in the call UI and on the HUD while it runs.
 */
public final class CallConsent {
    private static ConsentState state;

    private CallConsent() {}

    public static ConsentState state() { return state; }

    /** True while someone records the call we are in (shown to every participant). */
    public static boolean callRecorded() { return state != null && state.recording(); }

    static void request() { send("request"); }

    static void send(String what) {
        var cm = PhoneOS.get().calls();
        if (!cm.active()) return;
        JsonObject e = new JsonObject();
        e.addProperty("type", "call.recording." + what);
        e.addProperty("callId", cm.callId());
        PhoneOS.get().backend().sendEvent(e);
    }

    /** Backend events (client thread). */
    static void onEvent(JsonObject ev) {
        String type = ev.has("type") ? ev.get("type").getAsString() : "";
        if (!type.startsWith("call.recording.")) return;
        String what = type.substring("call.recording.".length());
        JsonObject d = ev.getAsJsonObject("data");
        long callId = d.get("callId").getAsLong();
        if (what.equals("error")) { RecordingStudio.cancelPending("Can't record the call: " + d.get("reason").getAsString()); return; }
        long me = PhoneOS.get().backend().myId();
        if (state == null || state.callId() != callId) state = new ConsentState(callId, me);
        Set<Long> participants = null;
        if (d.has("participants")) {
            participants = new LinkedHashSet<>();
            for (JsonElement p : d.getAsJsonArray("participants")) participants.add(p.getAsLong());
        }
        long user = d.has("userId") ? d.get("userId").getAsLong() : -1;
        boolean mustStop = state.apply(what, user, participants);
        Recorder r = Recorder.active();
        if (mustStop && r != null && r.session().callId() == callId) {
            r.stop(what.equals("withdrawn") ? name(user) + " withdrew consent: recording stopped" : "Call recording stopped");
        }
        switch (what) {
            case "request" -> { if (!state.iAmRequester()) PhoneOS.get().notify("phone", name(user) + " wants to record this call", "Open the phone to allow or decline.", null); }
            case "decline" -> RecordingStudio.cancelPending(name(user) + " declined. This call can't be recorded.");
            case "consent" -> { if (RecordingStudio.pendingCallStart() && state.iAmRequester() && state.everyoneAgreed()) send("started"); }
            case "started" -> {
                if (!state.iAmRequester() || Recorder.active() != null) return;
                RecordingStudio.setMessage(RecordingStudio.begin(callId));
                if (Recorder.active() == null) send("stopped"); // it could not start: nobody may go on seeing "Recording"
            }
            default -> { }
        }
    }

    /** Client tick: a call that ended takes its consent (and any recording of it) with it. */
    static void tick() {
        var cm = PhoneOS.get().calls();
        Recorder active = Recorder.active();
        if (active != null) {
            String why = ConsentState.stopReason(active.session().callId(), RecordingStudio.inCall(), PhoneOS.get().backend().state() == dev.craftphone.net.BackendClient.State.ONLINE);
            if (why != null) active.stop(why);
        }
        if (state != null && (!cm.active() || cm.callId() != state.callId())) {
            Recorder r = Recorder.active();
            if (r != null && r.session().callId() == state.callId()) r.stop("The call ended");
            state = null;
        }
    }

    static String name(long userId) {
        if (userId == PhoneOS.get().backend().myId()) return "You";
        JsonObject call = PhoneOS.get().calls().call();
        if (call != null) for (JsonElement pe : call.getAsJsonArray("participants")) {
            JsonObject u = pe.getAsJsonObject().getAsJsonObject("user");
            if (u.get("id").getAsLong() == userId) return u.get("displayName").getAsString();
        }
        return "Someone";
    }

    /** Banner at the top of the call screen: recording notice, the Allow/Decline question, or our request's progress. */
    public static void render(Ui ui, Rect s) {
        ConsentState c = state;
        if (c == null) return;
        Rect r = new Rect(s.x() + 6, s.y() + 16, s.w() - 12, 30);
        if (c.recording()) {
            Gfx.round(ui.ctx, r, 6, 0xE0B00020);
            Gfx.circle(ui.ctx, r.x() + 8, r.y() + 8, 3, 0xFFFFFFFF);
            ui.text(ui.trim("Recording by " + name(c.requester()), r.w() - 20), r.x() + 15, r.y() + 4, 0xFFFFFFFF);
            if (!c.iAmRequester()) ui.button(new Rect(r.x() + 4, r.y() + 15, r.w() - 8, 12), "Withdraw consent", () -> send("withdrawn"));
            else ui.button(new Rect(r.x() + 4, r.y() + 15, r.w() - 8, 12), "Stop recording", RecordingStudio::stop);
        } else if (c.askMe()) {
            Gfx.round(ui.ctx, r, 6, 0xF0202630);
            String asks = " wants to record"; // a long name is shortened, never the question
            ui.text(ui.trim(name(c.requester()), r.w() - 8 - ui.font.getWidth(asks)) + asks, r.x() + 4, r.y() + 3, 0xFFFFFFFF);
            int half = (r.w() - 12) / 2;
            ui.button(new Rect(r.x() + 4, r.y() + 15, half, 12), "Allow", true, () -> send("consent"));
            ui.button(new Rect(r.x() + 8 + half, r.y() + 15, half, 12), "Decline", () -> send("decline"));
        } else if (c.phase() == ConsentState.Phase.REQUESTED && c.iAmRequester()) {
            Gfx.round(ui.ctx, r.row(0, 16), 6, 0xF0202630);
            ui.text("Waiting for consent " + c.consentCount() + "/" + c.needed(), r.x() + 4, r.y() + 4, 0xFFFFFFFF);
        } else if (c.phase() == ConsentState.Phase.DECLINED) {
            Gfx.round(ui.ctx, r.row(0, 16), 6, 0xF0202630);
            ui.text(ui.trim(name(c.declinedBy()) + " declined recording", r.w() - 8), r.x() + 4, r.y() + 4, 0xFFFF8A80);
        }
    }
}
