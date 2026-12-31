package dev.craftphone.record;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class PhotosTest {
    @Test void openGlRowsAreTurnedTheRightWayUp() {
        ByteBuffer rgba = ByteBuffer.wrap(new byte[]{1, 2, 3, 0, 4, 5, 6, 0, (byte) 255, 0, 0, 0, 0, (byte) 200, 0, 0}); // the bottom row first
        BufferedImage image = FrameGrabber.image(rgba, 2, 2);
        assertEquals(0xFFFF0000, image.getRGB(0, 0));
        assertEquals(0xFF00C800, image.getRGB(1, 0));
        assertEquals(0xFF010203, image.getRGB(0, 1));
        assertEquals(0xFF040506, image.getRGB(1, 1));
    }

    @Test void aSecondPhotoInTheSameSecondGetsItsOwnName(@TempDir Path dir) throws IOException {
        BufferedImage red = new BufferedImage(3, 2, BufferedImage.TYPE_INT_RGB), black = new BufferedImage(3, 2, BufferedImage.TYPE_INT_RGB);
        red.setRGB(1, 1, 0xFF0000);
        Path folder = dir.resolve("new"), a = Photos.save(red, folder, "p"), b = Photos.save(black, folder, "p");
        assertEquals("p.png", a.getFileName().toString());
        assertEquals("p_2.png", b.getFileName().toString());
        assertEquals(0xFFFF0000, ImageIO.read(a.toFile()).getRGB(1, 1));
        try (var files = Files.list(folder)) { assertEquals(2, files.count()); }
    }
}
