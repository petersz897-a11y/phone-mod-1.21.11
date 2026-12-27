package dev.craftphone.svc;

import dev.craftphone.os.PhoneOS;
import dev.craftphone.ui.Rect;
import dev.craftphone.ui.Ui;
import dev.craftphone.video.AudioRoute;
import dev.craftphone.voice.CallManager;

import java.util.ArrayList;
import java.util.List;

/** Simple Voice Chat state for Settings > Calls & audio and the call screen. Shows only what the API or companion reported. */
public final class SvcDiagnostics {
    private SvcDiagnostics() {}

    public record Line(String label, String value) {}

    public static List<Line> lines(CallManager cm) {
        List<Line> out = new ArrayList<>();
        boolean installed = SvcStatus.installed();
        out.add(new Line("Simple Voice Chat", installed ? "installed" : "not installed"));
        if (installed) {
            String v = SvcStatus.apiVersion();
            out.add(new Line("Voice chat API", (v == null ? "unknown" : v) + (SvcStatus.apiCompatible() ? " (compatible)" : " (needs " + SvcStatus.MIN_API + "+)")));
            if (SvcStatus.disabledReason != null) out.add(new Line("Integration", "off: " + SvcStatus.disabledReason));
            out.add(new Line("Voice server", SvcStatus.text(SvcStatus.clientConnected, "connected", "not connected")));
            out.add(new Line("Voice chat mic", SvcStatus.text(SvcStatus.clientMuted, "muted", "on")));
            out.add(new Line("Voice chat", SvcStatus.text(SvcStatus.clientDisabled, "disabled (deafened)", "enabled")));
        }
        Boolean server = SvcClient.serverSvc();
        out.add(new Line("This server", server == null ? "no CraftPhone companion" : server ? "companion with Simple Voice Chat" : "companion, no Simple Voice Chat"));
        out.add(new Line("Call audio now", routeLabel(cm)));
        if (cm.active() && !SvcClient.detail().isEmpty()) out.add(new Line("Why", SvcClient.detail()));
        return out;
    }

    public static String routeLabel(CallManager cm) {
        AudioRoute r = cm.audioRoute();
        return switch (r) {
            case NONE -> "no call";
            case CRAFTPHONE_VOICE -> cm.directAudio() ? "direct connection" : "CraftPhone server";
            case SVC_GROUP -> "Simple Voice Chat group";
        };
    }

    /** Draws the panel; returns the new y. */
    public static int render(Ui ui, Rect c, int y) {
        ui.text("In-game voice (Simple Voice Chat)", c.x(), y, ui.theme.text());
        y += 12;
        for (Line l : lines(PhoneOS.get().calls())) {
            ui.text(l.label(), c.x(), y, ui.theme.muted());
            ui.right(ui.trim(l.value(), c.w() - 70), c.right(), y, ui.theme.text());
            y += 10;
        }
        return y + ui.wrapped("When everyone in a call is on the same server and that server runs Simple Voice Chat with CraftPhone, the call moves into a private voice chat group (only call members hear it). Per-player volume, mute and deafen are then Simple Voice Chat's own controls; CraftPhone's Mute still works.",
                c.x(), y + 2, c.w(), ui.theme.muted()) + 6;
    }
}
