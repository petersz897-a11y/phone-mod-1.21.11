package dev.craftphone.gametest;

import dev.craftphone.apps.CameraApp;
import dev.craftphone.hold.HeldPhoneController;
import dev.craftphone.hold.PhoneHold;
import dev.craftphone.os.PhoneOS;
import dev.craftphone.record.Ffmpeg;
import dev.craftphone.record.MediaProbe;
import dev.craftphone.record.FrameGrabber;
import dev.craftphone.record.Photos;
import dev.craftphone.record.Recorder;
import dev.craftphone.record.RecordingStudio;
import dev.craftphone.render.CameraFeed;
import dev.craftphone.render.CameraFrame;
import dev.craftphone.ui.PhoneDisplay;
import dev.craftphone.ui.PhoneScreen;
import dev.craftphone.ui.Rect;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.option.Perspective;
import org.lwjgl.glfw.GLFW;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/** The Camera app in a world: viewfinder on the phone, photos and videos of what it sees without the HUD, looking around while filming. */
final class CameraCheck {
    private final ClientGameTestContext ctx;
    private final BiConsumer<Boolean, String> check;
    private final Consumer<String> log;
    private Path folder;

    CameraCheck(ClientGameTestContext ctx, BiConsumer<Boolean, String> check, Consumer<String> log) { this.ctx = ctx; this.check = check; this.log = log; }

    private boolean waitFor(BooleanSupplier cond, int ticks) {
        for (int i = 0; i < ticks; i++) { if (ctx.computeOnClient(c -> cond.getAsBoolean())) return true; ctx.waitTick(); }
        return false;
    }

    private void pointAt(String label) {
        TwoClients.settled(ctx);
        double scale = ctx.computeOnClient(c -> c.getWindow().getScaleFactor());
        Rect r = ctx.computeOnClient(c -> PhoneScreen.buttonOnScreen(label));
        check.accept(r != null, "found on the phone: " + label);
        ctx.getInput().setCursorPos((r.x() + r.w() / 2.0) * scale, (r.y() + r.h() / 2.0) * scale);
    }

    private void click(String label) {
        pointAt(label);
        ctx.getInput().pressMouse(GLFW.GLFW_MOUSE_BUTTON_LEFT);
        ctx.waitTicks(3);
    }

    private Set<Path> photos() {
        if (!Files.isDirectory(folder)) return Set.of();
        try (var s = Files.list(folder)) { return new HashSet<>(s.filter(p -> p.getFileName().toString().startsWith("PhoneOS_")).toList()); }
        catch (IOException e) { throw new RuntimeException(e); }
    }

    private BufferedImage photo(String what, Runnable shutter) throws IOException {
        Set<Path> before = photos();
        shutter.run();
        check.accept(waitFor(() -> photos().size() == before.size() + 1 && !app().saving(), 100), what + ": one new photo is saved (note: " + ctx.computeOnClient(c -> app().note()) + ")");
        Path file = photos().stream().filter(p -> !before.contains(p)).findFirst().orElseThrow();
        BufferedImage image = ImageIO.read(file.toFile());
        log.accept("PHOTO " + what + ": " + image.getWidth() + "x" + image.getHeight() + " " + file.getFileName());
        return image;
    }

    private static CameraApp app() { return (CameraApp) PhoneOS.get().app("camera"); }

    /** The share of pixels that differ clearly between a photo and the part of a screenshot which the camera sees. */
    private static double differs(BufferedImage photo, BufferedImage window, CameraFrame f) {
        int n = 0, bad = 0;
        for (int y = 0; y < photo.getHeight(); y += 3) for (int x = 0; x < photo.getWidth(); x += 3) {
            int a = photo.getRGB(x, y), b = window.getRGB(f.x() + x * f.w() / photo.getWidth(), f.y() + y * f.h() / photo.getHeight());
            int d = Math.abs((a >> 16 & 255) - (b >> 16 & 255)) + Math.abs((a >> 8 & 255) - (b >> 8 & 255)) + Math.abs((a & 255) - (b & 255));
            n++;
            if (d > 60) bad++;
        }
        return bad / (double) n;
    }

    private CameraFrame frame(boolean wide) { return ctx.computeOnClient(c -> CameraFrame.of(c.getFramebuffer().textureWidth, c.getFramebuffer().textureHeight, wide, 1, 0)); }
    private float yaw() { return ctx.computeOnClient(c -> c.player.getYaw()); }

    private void openPhone() {
        if (ctx.computeOnClient(c -> c.currentScreen == null)) {
            if (ctx.computeOnClient(c -> HeldPhoneController.get().hold().state()) == PhoneHold.State.STORED) { ctx.getInput().pressKey(HeldPhoneController.get().holdKey()); ctx.waitTicks(30); }
            ctx.getInput().pressKey(HeldPhoneController.get().interactKey());
            ctx.waitTicks(40);
        }
        check.accept(ctx.computeOnClient(c -> c.currentScreen instanceof PhoneScreen), "the phone is open");
    }

    void run() throws Exception {
        folder = ctx.computeOnClient(c -> Photos.folder());
        ctx.getInput().resizeWindow(1920, 1080);
        ctx.runOnClient(c -> {
            c.options.setPerspective(Perspective.FIRST_PERSON);
            c.player.setPitch(12);
            PhoneOS os = PhoneOS.get();
            if (os.locked()) os.unlock(null);
        });
        ctx.setScreen(() -> null);
        check.accept(ctx.computeOnClient(c -> CameraFeed.picture() == null), "no camera picture is made while nobody uses the camera");
        openPhone();
        ctx.runOnClient(c -> PhoneOS.get().open("camera"));
        check.accept(waitFor(() -> CameraFeed.picture() != null, 40), "the viewfinder has a picture");
        ctx.waitTicks(20);
        Path open = ctx.takeScreenshot("camera-01-viewfinder");
        photos(open);
        looking();
        selfie();
        sideways();
        video();
        thirdPerson();
        ctx.setScreen(() -> null);
        ctx.waitTicks(140); // the camera's memory is given back some seconds after the last picture
        check.accept(ctx.computeOnClient(c -> CameraFeed.picture() == null), "closed, the camera gives its memory back");
    }

    private void photos(Path open) throws Exception {
        BufferedImage photo = photo("upright", () -> click("Shutter"));
        CameraFrame f = frame(false);
        check.accept(photo.getWidth() == f.outW() && photo.getHeight() == f.outH() && Math.abs(photo.getWidth() / (double) photo.getHeight() - 9 / 16.0) < 0.01, "the photo has every pixel of a 9:16 part of the window");
        check.accept(waitFor(() -> app().lastPicture() != null, 40), "it is shown as the last picture");
        ctx.takeScreenshot("camera-02-after-photo");
        click("Last picture");
        ctx.waitTicks(5);
        ctx.takeScreenshot("camera-03-review");
        click("Camera");

        ctx.getInput().scroll(5);
        ctx.waitTicks(5);
        BufferedImage zoomed = photo("zoomed", () -> click("Shutter"));
        check.accept(zoomed.getWidth() == photo.getWidth() && zoomed.getHeight() == photo.getHeight(), "a zoomed photo has the same size");
        ctx.getInput().scroll(-10);
        ctx.waitTicks(3);

        // The same view with nothing over it, from the game itself.
        ctx.setScreen(() -> null);
        ctx.runOnClient(c -> { HeldPhoneController.get().hold().forceStore(); c.options.hudHidden = true; });
        ctx.waitTicks(10);
        BufferedImage bare = ImageIO.read(ctx.takeScreenshot("camera-04-bare-world").toFile());
        ctx.runOnClient(c -> c.options.hudHidden = false);
        double same = differs(photo, bare, f), covered = differs(photo, ImageIO.read(open.toFile()), f), other = differs(zoomed, bare, f);
        check.accept(same < 0.02, String.format("the photo is the world without HUD, hand and phone (%.1f%% of its pixels differ from the bare view)", same * 100));
        check.accept(covered > 0.2, String.format("while the player's own window shows phone and HUD there (%.0f%% differ)", covered * 100));
        check.accept(other > same, String.format("the zoomed photo shows something else (%.1f%% differ)", other * 100));
        openPhone();
        check.accept(ctx.computeOnClient(c -> "camera".equals(PhoneOS.get().currentId())), "the camera is still open");
        check.accept(waitFor(() -> CameraFeed.picture() != null, 40), "and sees again");
    }

    private void looking() throws Exception {
        pointAt("Shutter");
        ctx.waitTicks(2);
        double[] pointer = ctx.computeOnClient(c -> new double[]{c.mouse.getX(), c.mouse.getY()});
        ctx.getInput().pressMouse(GLFW.GLFW_MOUSE_BUTTON_RIGHT);
        ctx.waitTicks(2);
        check.accept(ctx.computeOnClient(c -> c.currentScreen instanceof PhoneScreen s && s.lookingAround()), "a right click lets the mouse turn the view");
        float yaw = yaw();
        for (int i = 0; i < 10; i++) { ctx.getInput().moveCursor(20, 0); ctx.waitTick(); }
        ctx.waitTicks(8);
        ctx.takeScreenshot("camera-05-looking-around");
        check.accept(Math.abs(yaw() - yaw) > 5, String.format("and it does (%.1f degrees)", yaw() - yaw));
        photo("while looking around", () -> ctx.getInput().pressMouse(GLFW.GLFW_MOUSE_BUTTON_LEFT));
        ctx.getInput().pressMouse(GLFW.GLFW_MOUSE_BUTTON_RIGHT);
        ctx.waitTicks(2);
        check.accept(ctx.computeOnClient(c -> !((PhoneScreen) c.currentScreen).lookingAround() && Math.hypot(c.mouse.getX() - pointer[0], c.mouse.getY() - pointer[1]) < 2), "another right click brings the pointer back to where it was");
    }

    /** The front camera shows the player's face, and the player's own view stays as it is. */
    private void selfie() throws Exception {
        click(PhoneScreen.TURN);
        check.accept(ctx.computeOnClient(c -> c.currentScreen instanceof PhoneScreen s && s.lookingAround()), "the eye button lets the mouse turn the view");
        ctx.getInput().pressMouse(GLFW.GLFW_MOUSE_BUTTON_RIGHT);
        ctx.waitTicks(20); // its hint goes with the next picture
        BufferedImage before = ImageIO.read(ctx.takeScreenshot("camera-16-before-selfie").toFile());
        BufferedImage back = photo("back camera", () -> click("Shutter"));
        FrameTimes.Result speed = FrameTimes.measure(ctx, 60);
        click("\u21BB");
        check.accept(ctx.computeOnClient(c -> app().front()), "the button turns the camera round");
        ctx.waitTicks(20);
        BufferedImage window = ImageIO.read(ctx.takeScreenshot("camera-17-selfie").toFile());
        BufferedImage selfie = photo("selfie", () -> click("Shutter"));
        log.accept("SELFIE speed: back camera " + speed + ", front camera " + FrameTimes.measure(ctx, 60));
        ctx.runOnClient(c -> c.player.setInvisible(true));
        ctx.waitTicks(5);
        BufferedImage nobody = photo("selfie of nobody", () -> click("Shutter"));
        ctx.runOnClient(c -> c.player.setInvisible(false));
        CameraFrame whole = new CameraFrame(0, 0, selfie.getWidth(), selfie.getHeight(), selfie.getWidth(), selfie.getHeight());
        double player = differs(selfie, nobody, whole), turned = differs(selfie, back, whole);
        check.accept(player > 0.1, String.format("the player is in the selfie (%.0f%% of it)", player * 100));
        check.accept(turned > 0.1, String.format("which the back camera doesn't show (%.0f%% differ)", turned * 100));
        int side = window.getWidth() / 5, h = window.getHeight() * 3 / 4; // left of the phone and the hand, where other mods show nothing that moves
        double own = differs(window.getSubimage(0, 0, side, h), before.getSubimage(0, 0, side, h), new CameraFrame(0, 0, side, h, side, h));
        check.accept(own < 0.02 && ctx.computeOnClient(c -> c.options.getPerspective()) == Perspective.FIRST_PERSON, String.format("the player's own view stays as it is (%.1f%% differ)", own * 100));
        click(PhoneScreen.TURN);
        for (int i = 0; i < 10; i++) { ctx.getInput().moveCursor(20, 8); ctx.waitTick(); }
        ctx.waitTicks(8);
        ctx.takeScreenshot("camera-18-selfie-turned");
        ctx.getInput().pressKey(GLFW.GLFW_KEY_F);
        check.accept(!ctx.computeOnClient(c -> app().front()), "F turns it back, also while the mouse turns the view");
        ctx.getInput().pressMouse(GLFW.GLFW_MOUSE_BUTTON_RIGHT);
        ctx.runOnClient(c -> c.player.setPitch(12));
        ctx.waitTicks(5);
    }

    private void sideways() throws Exception {
        click("\u21F2");
        ctx.waitTicks(30);
        check.accept(ctx.computeOnClient(c -> PhoneDisplay.live().sideways()), "the button turns the phone onto its side");
        ctx.takeScreenshot("camera-06-sideways");
        ctx.runOnClient(c -> { ((PhoneScreen) c.currentScreen).lookAround(true); dev.craftphone.hold.Walking.look(30, 0); });
        TwoClients.settled(ctx);
        ctx.waitTicks(5);
        ctx.takeScreenshot("camera-20-sideways-moving");
        ctx.runOnClient(c -> ((PhoneScreen) c.currentScreen).lookAround(false));
        BufferedImage wide = photo("sideways", () -> click("Shutter"));
        check.accept(wide.getWidth() == 1920 && wide.getHeight() == 1080, "a photo is then as wide as the window");
        ctx.getInput().pressKey(GLFW.GLFW_KEY_ESCAPE);
        ctx.waitTicks(25);
        check.accept(ctx.computeOnClient(c -> c.currentScreen instanceof PhoneScreen && !PhoneDisplay.live().sideways()), "Esc turns it back");
    }

    private void video() throws Exception {
        Path ff = Ffmpeg.locate(null);
        if (ff == null) { log.accept("SKIP camera videos: FFmpeg not installed"); return; }
        check.accept(waitFor(() -> !RecordingStudio.verified().isEmpty() && !RecordingStudio.checking(), 600), "an encoder is ready");
        String mode = ctx.computeOnClient(c -> RecordingStudio.settings().mode);
        click("tab:Video");
        ctx.waitTicks(5);
        Recorder r = film();
        ctx.getInput().pressMouse(GLFW.GLFW_MOUSE_BUTTON_RIGHT);
        double x = ctx.computeOnClient(c -> c.player.getX()), z = ctx.computeOnClient(c -> c.player.getZ());
        ctx.getInput().holdKey(GLFW.GLFW_KEY_S);
        for (int i = 0; i < 40; i++) { ctx.getInput().moveCursor(6, i < 20 ? 2 : -2); ctx.waitTick(); }
        ctx.takeScreenshot("camera-07-filming");
        ctx.getInput().releaseKey(GLFW.GLFW_KEY_S);
        long filmed = r.stats().framesWritten(), again = r.stats().duplicated();
        ctx.getInput().pressKey(GLFW.GLFW_KEY_F);
        ctx.waitTicks(20);
        ctx.takeScreenshot("camera-19-filming-selfie");
        long more = r.stats().framesWritten() - filmed, repeats = r.stats().duplicated() - again;
        check.accept(app().front() && more > 20 && repeats < more / 2, "turned round, the camera films on (" + more + " pictures, " + repeats + " repeated)");
        ctx.getInput().pressKey(GLFW.GLFW_KEY_F);
        double far = ctx.computeOnClient(c -> Math.hypot(c.player.getX() - x, c.player.getZ() - z));
        check.accept(far > 2, String.format("walking while filming (%.1f blocks)", far));
        ctx.getInput().pressMouse(GLFW.GLFW_MOUSE_BUTTON_LEFT); // the shutter ends it
        check.accept(waitFor(() -> !r.isActive(), 400) && r.error() == null, "the shutter ends the video (" + r.error() + ")");
        ctx.getInput().pressMouse(GLFW.GLFW_MOUSE_BUTTON_RIGHT);
        String streams = MediaProbe.streams(Ffmpeg.ffprobe(ff), r.result());
        log.accept("VIDEO " + r.result().getFileName() + ": " + streams.replaceAll("\\R", " | ") + "; written " + r.stats().framesWritten() + ", repeated " + r.stats().duplicated() + ", dropped " + r.stats().dropped());
        CameraFrame f = ctx.computeOnClient(c -> CameraFrame.of(c.getFramebuffer().textureWidth, c.getFramebuffer().textureHeight, false, 1, 1080));
        BufferedImage picture = still(r.result(), "camera-08-video-frame.png", "-ss", "1");
        check.accept(picture.getWidth() == f.outW() && picture.getHeight() == f.outH(), "the video has the camera's shape (" + picture.getWidth() + "x" + picture.getHeight() + ")");
        check.accept(mode.equals(ctx.computeOnClient(c -> RecordingStudio.settings().mode)), "the Recording Studio's own settings stay");
        check.accept(waitFor(() -> app().lastPicture() != null, 100), "the video is shown as the last picture");
        ctx.waitTicks(10);
        ctx.takeScreenshot("camera-09-after-video");
        Recorder left = film();
        ctx.waitTicks(20);
        ctx.runOnClient(c -> PhoneOS.get().goHome());
        check.accept(waitFor(() -> !left.isActive(), 400) && left.error() == null && Files.size(left.result()) > 1000, "leaving the Camera app ends the video and keeps it (" + left.error() + ")");
        ctx.runOnClient(c -> PhoneOS.get().open("camera"));
        ctx.waitTicks(20);
        click("Last picture");
        ctx.waitTicks(20);
        ctx.takeScreenshot("camera-10-library");
        check.accept(!ctx.computeOnClient(c -> dev.craftphone.ui.PhoneDisplay.live().moving()), "the Camera's hint does not stay over the next app");
        check.accept(ctx.computeOnClient(c -> "recorder".equals(PhoneOS.get().currentId())), "the last video opens the Recording Studio's library");
        String closed = ctx.computeOnClient(c -> RecordingStudio.start(RecordingStudio.CAMERA));
        check.accept(ctx.computeOnClient(c -> Recorder.active()) == null && closed.contains("closed"), "no video starts once the Camera is closed: " + closed);
    }

    /** Seen from behind the camera shows the player too, and a video goes on when the view changes. */
    /** The flat phone goes to the corner too while the player walks, and its buttons are where they are seen. */
    private void flatInTheCorner() throws Exception {
        ctx.getInput().holdKey(GLFW.GLFW_KEY_W);
        photo("flat, while walking", () -> click("Shutter"));
        ctx.takeScreenshot("camera-21-flat-moving");
        ctx.getInput().releaseKey(GLFW.GLFW_KEY_W);
        click("\u21F2");
        ctx.waitTicks(30);
        ctx.getInput().holdKey(GLFW.GLFW_KEY_S);
        BufferedImage wide = photo("flat and sideways, while walking", () -> click("Shutter"));
        Rect shutter = ctx.computeOnClient(c -> PhoneScreen.buttonOnScreen("Shutter"));
        int width = ctx.computeOnClient(c -> c.getWindow().getScaledWidth());
        ctx.takeScreenshot("camera-22-flat-sideways-moving");
        ctx.getInput().releaseKey(GLFW.GLFW_KEY_S);
        check.accept(wide.getWidth() > wide.getHeight() && shutter.x() > width * 0.8, "taken from the lower right corner (" + shutter + " of " + width + ")");
        ctx.getInput().pressKey(GLFW.GLFW_KEY_ESCAPE);
        ctx.waitTicks(25);
        TwoClients.settled(ctx);
    }

    private void thirdPerson() throws Exception {
        ctx.setScreen(() -> null);
        ctx.runOnClient(c -> { HeldPhoneController.get().hold().forceStore(); c.options.setPerspective(Perspective.THIRD_PERSON_BACK); c.options.hudHidden = true; });
        ctx.waitTicks(20);
        BufferedImage bare = ImageIO.read(ctx.takeScreenshot("camera-11-third-person-bare").toFile());
        ctx.runOnClient(c -> { c.options.hudHidden = false; PhoneOS.get().open("camera"); });
        openPhone();
        check.accept(waitFor(() -> CameraFeed.picture() != null, 40), "third person: the viewfinder has a picture");
        ctx.waitTicks(10);
        click("tab:Photo");
        Path window = ctx.takeScreenshot("camera-12-third-person");
        BufferedImage photo = photo("third person", () -> click("Shutter"));
        flatInTheCorner();
        ctx.runOnClient(c -> c.options.setPerspective(Perspective.FIRST_PERSON));
        ctx.waitTicks(10);
        BufferedImage first = photo("first person again", () -> click("Shutter"));
        CameraFrame f = frame(false);
        double same = differs(photo, bare, f), covered = differs(photo, ImageIO.read(window.toFile()), f), player = differs(photo, first, new CameraFrame(0, 0, first.getWidth(), first.getHeight(), first.getWidth(), first.getHeight()));
        log.accept(String.format("THIRD PERSON photo differs: bare view %.1f%%, window %.1f%%, first person %.1f%%", same * 100, covered * 100, player * 100));
        check.accept(player > 0.02 && same < player, "third person: the photo shows the player, without HUD and phone screen");
        if (Ffmpeg.locate(null) == null) return;
        click("tab:Video");
        ctx.waitTicks(5);
        Recorder r = film();
        for (Perspective view : new Perspective[]{Perspective.THIRD_PERSON_BACK, Perspective.THIRD_PERSON_FRONT, Perspective.FIRST_PERSON}) {
            ctx.runOnClient(c -> c.options.setPerspective(view));
            ctx.waitTicks(5);
            long before = r.stats().framesWritten(), repeated = r.stats().duplicated();
            ctx.waitTicks(20);
            if (view == Perspective.THIRD_PERSON_FRONT) ctx.takeScreenshot("camera-13-filming-third-person");
            long made = r.stats().framesWritten() - before, still = r.stats().duplicated() - repeated;
            check.accept(made > 20 && still < made / 2, "filming goes on in " + view + " (" + made + " pictures, " + still + " repeated)");
        }
        ctx.setScreen(() -> null);
        ctx.waitTicks(20);
        long before = r.stats().framesWritten();
        ctx.waitTicks(20);
        ctx.takeScreenshot("camera-14-filming-phone-in-hand");
        check.accept(r.isActive() && r.stats().framesWritten() - before > 20, "filming goes on with the phone only held in the hand");
        ctx.runOnClient(c -> HeldPhoneController.get().hold().forceStore());
        check.accept(waitFor(() -> !r.isActive(), 400) && r.error() == null, "putting the phone away ends the video with changing views and keeps it (" + r.error() + ")");
        BufferedImage last = still(r.result(), "camera-15-last-video-frame.png", "-sseof", "-0.5");
        double inHand = last.getWidth() == first.getWidth() ? differs(last, first, new CameraFrame(0, 0, first.getWidth(), first.getHeight(), first.getWidth(), first.getHeight())) : 1;
        check.accept(inHand < 0.05, String.format("the phone in the hand is not in the video (%.1f%% differ)", inHand * 100));
        ctx.runOnClient(c -> PhoneOS.get().goHome()); // held in the hand with the Camera open, the viewfinder goes on
    }

    private BufferedImage still(Path video, String name, String seek, String to) throws Exception {
        Path still = folder.resolve(name);
        new ProcessBuilder(Ffmpeg.locate(null).toString(), "-y", "-v", "error", seek, to, "-i", video.toString(), "-frames:v", "1", still.toString()).inheritIO().start().waitFor(30, TimeUnit.SECONDS);
        return ImageIO.read(still.toFile());
    }

    private Recorder film() {
        click("Shutter");
        check.accept(waitFor(() -> Recorder.active() != null, 40), "the shutter starts a video (note: " + ctx.computeOnClient(c -> app().note()) + ")");
        Recorder r = ctx.computeOnClient(c -> Recorder.active());
        long drawn = ctx.computeOnClient(c -> FrameGrabber.frames());
        boolean written = waitFor(() -> r.stats().framesWritten() > 20, 200);
        check.accept(written, "and pictures are written" + (written ? "" : ctx.computeOnClient(c -> " (minimised, there are none: " + (GLFW.glfwGetWindowAttrib(c.getWindow().getHandle(), GLFW.GLFW_ICONIFIED) == 1)
                + ", drawn since: " + (FrameGrabber.frames() - drawn) + ", " + r.stats() + ")")));
        return r;
    }
}
