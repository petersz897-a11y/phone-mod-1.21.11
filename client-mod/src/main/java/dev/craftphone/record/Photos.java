package dev.craftphone.record;

import dev.craftphone.render.CameraFeed;
import net.minecraft.client.MinecraftClient;
import org.slf4j.LoggerFactory;

import javax.imageio.ImageIO;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.function.BiConsumer;

/** Photos of the Camera app: PNG files next to the game's screenshots, where the Gallery looks. They stay on this computer. */
public final class Photos {
    private Photos() {}

    private static final DateTimeFormatter NAME = DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss");
    private static final int PREVIEW = 1024; // the longer side of what is shown on the phone

    public static Path folder() { return MinecraftClient.getInstance().runDirectory.toPath().resolve("screenshots"); }

    /**
     * Saves what the camera sees now, without holding up the game.
     * @param done gets the file and a small PNG of it, or null for both when it failed; on a background thread
     * @return false when there is nothing to save yet
     */
    public static boolean take(BiConsumer<Path, byte[]> done) {
        var fb = CameraFeed.picture();
        if (fb == null) return false;
        Path dir = folder();
        var tex = fb.getColorAttachment();
        return FrameGrabber.photo(tex, image -> {
            Path file = null;
            byte[] small = null;
            if (image != null) try {
                file = save(image, dir, "PhoneOS_" + LocalDateTime.now().format(NAME));
                small = png(preview(image));
            } catch (IOException | RuntimeException | OutOfMemoryError e) {
                LoggerFactory.getLogger("PhoneOS").warn("[PhoneOS] Photo not saved: {}", e.toString());
                file = null;
            }
            done.accept(file, small);
        });
    }

    /** Never writes over another picture. */
    static Path save(BufferedImage image, Path dir, String base) throws IOException {
        Files.createDirectories(dir);
        byte[] png = png(image);
        for (int i = 1; ; i++) {
            Path file = dir.resolve(base + (i == 1 ? "" : "_" + i) + ".png");
            OutputStream out;
            try { out = Files.newOutputStream(file, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE); } catch (FileAlreadyExistsException e) { continue; }
            try (out) { out.write(png); } catch (IOException e) { Files.deleteIfExists(file); throw e; } // no half pictures
            return file;
        }
    }

    private static byte[] png(BufferedImage image) throws IOException {
        var out = new ByteArrayOutputStream();
        ImageIO.write(image, "png", out);
        return out.toByteArray();
    }

    private static BufferedImage preview(BufferedImage image) {
        double k = Math.min(1, PREVIEW / (double) Math.max(image.getWidth(), image.getHeight()));
        var out = new BufferedImage((int) (image.getWidth() * k), (int) (image.getHeight() * k), BufferedImage.TYPE_INT_RGB);
        var g = out.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        g.drawImage(image, 0, 0, out.getWidth(), out.getHeight(), null);
        g.dispose();
        return out;
    }
}
