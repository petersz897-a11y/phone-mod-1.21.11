package dev.craftphone.gametest;

import dev.craftphone.os.PhoneOS;
import dev.craftphone.record.CallConsent;
import dev.craftphone.record.Recorder;
import dev.craftphone.record.RecordingRegions;
import dev.craftphone.record.RecordingSettings;
import dev.craftphone.record.RecordingStudio;
import dev.craftphone.voice.CallManager;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.function.BiConsumer;

/**
 * Consent for recording between two real clients in a live call. A records only the screen (no call sound, not the
 * "video call" mode), because that must need permission too: the other person can be in the picture.
 */
final class RecordingConsentCheck {
    private RecordingConsentCheck() {}

    static boolean available() { return RecordingStudio.ffmpeg() != null; }

    /** A, before calling: a gameplay recording runs without asking anyone. */
    static Recorder startBeforeCall(ClientGameTestContext ctx, BiConsumer<Boolean, String> check) {
        ctx.runOnClient(c -> {
            RecordingSettings s = RecordingStudio.settings();
            s.mode = "FULL_WITH_PHONE"; s.callAudio = false; s.gameAudio = false; s.micAudio = false; s.preset = "HQ_1080"; s.allowScaling = true;
            RecordingStudio.checkEncoders();
        });
        TwoClients.waitFor(ctx, () -> !RecordingStudio.checking(), 1200);
        String msg = ctx.computeOnClient(c -> RecordingStudio.start());
        Recorder r = ctx.computeOnClient(c -> Recorder.active());
        check.accept(r != null, "without a call, recording starts without asking (" + msg + ")");
        check.accept(RecordingRegions.message("secret").equals("(hidden while recording)"), "message text is hidden while recording");
        TwoClients.openPhone(ctx, "messages", null);
        ctx.waitTicks(30);
        ctx.takeScreenshot("craftphone-two-a-28-hidden-chat");
        TwoClients.openPhone(ctx, "notifications", null);
        ctx.waitTicks(10);
        ctx.takeScreenshot("craftphone-two-a-28-hidden-notifications");
        return r;
    }

    static void runA(ClientGameTestContext ctx, TwoClients.Sync sync, BiConsumer<Boolean, String> check, Recorder early) {
        check.accept(TwoClients.waitFor(ctx, () -> !early.isActive(), 600), "a recording started before the call stops when the call connects");
        check.accept(TwoClients.waitFor(ctx, () -> RecordingStudio.message().startsWith("A call started"), 100), "A is told why: " + ctx.computeOnClient(c -> RecordingStudio.message()));
        check.accept(early.result() != null && Files.exists(early.result()), "what was recorded before the call is kept");

        ask(ctx, check);
        sync.put("a-rec-1", "1");
        check.accept(sync.await(ctx, "b-rec-declined", 600) != null, "B declined");
        ctx.waitTicks(40);
        check.accept(ctx.computeOnClient(c -> Recorder.active()) == null, "declined: A does not record (" + ctx.computeOnClient(c -> RecordingStudio.message()) + ")");

        int volume = ctx.computeOnClient(c -> {
            RecordingStudio.settings().callAudio = true;
            int v = PhoneOS.get().settings().callVolume;
            PhoneOS.get().settings().callVolume = 10; // recorded as heard, and the test is silent otherwise
            PhoneOS.get().calls().settingsChanged();
            return v;
        });
        ask(ctx, check);
        sync.put("a-rec-2", "1");
        check.accept(TwoClients.waitFor(ctx, () -> Recorder.active() != null, 600), "B allowed it: A records");
        Recorder r = ctx.computeOnClient(c -> Recorder.active());
        TwoClients.waitFor(ctx, () -> r.clockNanos() > 100_000_000, 400); // FFmpeg starts in the background
        ctx.waitTicks(40);
        sync.put("a-rec-on", "1");
        check.accept(TwoClients.waitFor(ctx, () -> !r.isActive(), 900), "B withdrew: A's recording stops by itself");
        check.accept(TwoClients.waitFor(ctx, () -> RecordingStudio.message().contains("withdrew consent"), 100), "A is told why: " + ctx.computeOnClient(c -> RecordingStudio.message()));
        check.accept(ctx.computeOnClient(c -> PhoneOS.get().calls().state() == CallManager.State.IN_CALL), "the call goes on");
        TwoClients.waitFor(ctx, () -> r.result() != null, 600);
        hears(check, r, "the call's own track");

        ctx.runOnClient(c -> { RecordingStudio.settings().gameAudio = true; RecordingStudio.settings().gameAudioDevice = ""; });
        ask(ctx, check);
        sync.put("a-rec-3", "1");
        check.accept(TwoClients.waitFor(ctx, () -> Recorder.active() != null, 600), "B allowed it again: A records with game sound");
        Recorder withGame = ctx.computeOnClient(c -> Recorder.active());
        TwoClients.waitFor(ctx, () -> withGame.clockNanos() > 100_000_000, 400);
        ctx.waitTicks(60);
        ctx.runOnClient(c -> { RecordingStudio.stop(); RecordingStudio.settings().gameAudio = false; PhoneOS.get().settings().callVolume = volume; PhoneOS.get().calls().settingsChanged(); });
        check.accept(TwoClients.waitFor(ctx, () -> withGame.result() != null, 600), "A stopped the recording");
        if (!GameSoundCheck.MUTED) hears(check, withGame, "the game's sound");
        for (Recorder done : new Recorder[]{early, r, withGame}) delete(done.result());
        cameraA(ctx, sync, check);
    }

    /** The Camera app needs permission too, and never leaves the others with a question or a "Recording" notice for a video that isn't made. */
    private static void cameraA(ClientGameTestContext ctx, TwoClients.Sync sync, BiConsumer<Boolean, String> check) {
        film(ctx, check);
        sync.put("a-cam-1", "1");
        check.accept(sync.await(ctx, "b-cam-asked", 600) != null, "B sees A's question");
        TwoClients.openPhone(ctx, "phone", null);
        check.accept(ctx.computeOnClient(c -> RecordingStudio.message()).contains("closed"), "leaving the Camera takes the question back");
        sync.put("a-cam-left", "1");
        check.accept(sync.await(ctx, "b-cam-gone", 600) != null, "B is not asked any more");

        film(ctx, check);
        sync.put("a-cam-2", "1");
        check.accept(TwoClients.waitFor(ctx, () -> Recorder.active() != null, 600), "B allowed it: A films (" + ctx.computeOnClient(c -> RecordingStudio.message()) + ")");
        Recorder r = ctx.computeOnClient(c -> Recorder.active());
        check.accept(r.session().mode().equals(RecordingStudio.CAMERA), "with the phone's camera");
        ctx.waitTicks(60);
        sync.put("a-cam-on", "1");
        check.accept(sync.await(ctx, "b-cam-seen", 600) != null, "B sees that A records");
        TwoClients.openPhone(ctx, "phone", null);
        check.accept(TwoClients.waitFor(ctx, () -> r.result() != null, 600), "leaving the Camera ends the video and keeps it");
        delete(r.result());
    }

    private static void film(ClientGameTestContext ctx, BiConsumer<Boolean, String> check) {
        TwoClients.openPhone(ctx, "camera", null);
        String msg = ctx.computeOnClient(c -> RecordingStudio.start(RecordingStudio.CAMERA));
        check.accept(ctx.computeOnClient(c -> Recorder.active()) == null && msg.contains("permission"), "in a call, the Camera asks first: " + msg);
    }

    private static void cameraB(ClientGameTestContext ctx, TwoClients.Sync sync, BiConsumer<Boolean, String> check) {
        check.accept(sync.await(ctx, "a-cam-1", 1800) != null, "A asks to film with the phone's camera");
        check.accept(TwoClients.waitFor(ctx, () -> CallConsent.state() != null && CallConsent.state().askMe(), 200), "B is asked");
        sync.put("b-cam-asked", "1");
        check.accept(sync.await(ctx, "a-cam-left", 600) != null, "A closes the Camera");
        check.accept(TwoClients.waitFor(ctx, () -> !CallConsent.state().askMe() && !CallConsent.callRecorded(), 200), "the question goes away for B, and no recording is shown");
        sync.put("b-cam-gone", "1");
        check.accept(sync.await(ctx, "a-cam-2", 600) != null, "A asks again");
        answer(ctx, check, "Allow");
        check.accept(sync.await(ctx, "a-cam-on", 900) != null && CallConsent.callRecorded(), "B sees that the call is being recorded");
        sync.put("b-cam-seen", "1");
        check.accept(TwoClients.waitFor(ctx, () -> !CallConsent.callRecorded(), 400), "the notice goes away when A leaves the Camera");
    }

    /** B talks (a 440 Hz tone) all the time: after B agreed, that must be in A's file. */
    private static void hears(BiConsumer<Boolean, String> check, Recorder r, String where) {
        try {
            float[] pcm = GameSoundCheck.decode(RecordingStudio.ffmpeg(), r.result());
            int from = pcm.length / 2, quarter = pcm.length / 10;
            double all = GameSoundCheck.tone(pcm, from, from + 4 * quarter, 440), best = all;
            for (int i = 0; i < 4; i++) best = Math.max(best, GameSoundCheck.tone(pcm, from + i * quarter, from + (i + 1) * quarter, 440)); // one break of 40 ms takes the whole from 50 to 20 dB
            check.accept(best > 20, String.format(java.util.Locale.ROOT, "B's voice is in A's recording, through %s (%.1f dB above its surroundings, %.1f dB with any short breaks)", where, best, all));
        } catch (Exception e) { throw new RuntimeException(e); }
    }

    private static void ask(ClientGameTestContext ctx, BiConsumer<Boolean, String> check) {
        String msg = ctx.computeOnClient(c -> RecordingStudio.start());
        check.accept(ctx.computeOnClient(c -> Recorder.active()) == null && msg.contains("permission"), "in a call, a screen recording asks first: " + msg);
    }

    /** A records a video call with B's permission; then someone joins who was never asked. */
    static void thirdPersonA(ClientGameTestContext ctx, TwoClients.Sync sync, BiConsumer<Boolean, String> check, java.util.concurrent.Callable<?> join) throws Exception {
        boolean ffmpeg = RecordingStudio.ffmpeg() != null;
        if (ffmpeg) ask(ctx, check);
        sync.put("a-v2-rec", ffmpeg ? "1" : "skip");
        if (!ffmpeg) { join.call(); return; }
        check.accept(TwoClients.waitFor(ctx, () -> Recorder.active() != null, 600), "B allowed it in the video call: A records");
        Recorder r = ctx.computeOnClient(c -> Recorder.active());
        ctx.waitTicks(40);
        check.accept(r.isActive(), "A is still recording");
        join.call();
        check.accept(TwoClients.waitFor(ctx, () -> !r.isActive(), 600), "C joins and was not asked: A's recording stops by itself");
        TwoClients.waitFor(ctx, () -> r.result() != null, 600);
        delete(r.result());
    }

    static void thirdPersonB(ClientGameTestContext ctx, TwoClients.Sync sync, BiConsumer<Boolean, String> check) {
        if (!"skip".equals(sync.await(ctx, "a-v2-rec", 1200))) answer(ctx, check, "Allow");
    }

    static void runB(ClientGameTestContext ctx, TwoClients.Sync sync, BiConsumer<Boolean, String> check) {
        check.accept(sync.await(ctx, "a-rec-1", 2400) != null, "A asks to record");
        answer(ctx, check, "Decline");
        sync.put("b-rec-declined", "1");
        check.accept(sync.await(ctx, "a-rec-2", 600) != null, "A asks again");
        answer(ctx, check, "Allow");
        check.accept(sync.await(ctx, "a-rec-on", 900) != null, "A is recording");
        check.accept(TwoClients.waitFor(ctx, CallConsent::callRecorded, 100), "B sees that the call is being recorded");
        ctx.takeScreenshot("craftphone-two-b-30-being-recorded");
        check.accept(TwoClients.click(ctx, "Withdraw consent"), "B can withdraw consent");
        check.accept(TwoClients.waitFor(ctx, () -> !CallConsent.callRecorded(), 200), "the recording notice goes away for B");
        check.accept(sync.await(ctx, "a-rec-3", 900) != null, "A asks a third time");
        answer(ctx, check, "Allow");
        cameraB(ctx, sync, check);
    }

    private static void answer(ClientGameTestContext ctx, BiConsumer<Boolean, String> check, String button) {
        check.accept(TwoClients.waitFor(ctx, () -> CallConsent.state() != null && CallConsent.state().askMe(), 200), "B is asked for permission");
        check.accept(TwoClients.hasNotification("wants to record this call"), "B gets a notification, so the question is seen with the phone closed");
        TwoClients.openPhone(ctx, "phone", null);
        ctx.waitTicks(10);
        if (button.equals("Decline")) ctx.takeScreenshot("craftphone-two-b-29-record-question");
        check.accept(TwoClients.click(ctx, button), "B presses '" + button + "'");
    }

    private static void delete(Path p) {
        try { if (p != null) Files.deleteIfExists(p); } catch (IOException e) { throw new RuntimeException(e); }
    }
}
