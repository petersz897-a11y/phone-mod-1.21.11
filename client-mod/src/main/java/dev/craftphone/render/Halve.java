package dev.craftphone.render;

//? if >=1.21.5
import com.mojang.blaze3d.opengl.GlStateManager;
import net.minecraft.client.texture.GlTexture;
//? else
//- import com.mojang.blaze3d.platform.GlStateManager;
//? end
import net.minecraft.client.gl.Framebuffer;
import net.minecraft.client.gl.SimpleFramebuffer;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;
import org.lwjgl.system.MemoryStack;

/**
 * Copies a picture into one of another size: of half its size, each pixel is the average of four. Plain OpenGL: Minecraft's
 * own copy cannot scale. Render thread only.
 */
final class Halve {
    private Halve() {}

    private static int read, draw; // two small framebuffer objects, kept for the whole game

    static void copy(SimpleFramebuffer from, SimpleFramebuffer to) { copy(from, 0, 0, from.textureWidth, from.textureHeight, to, false); }

    /** Fills to with a part of from, without its transparency: Minecraft leaves some in its own picture, which nobody sees there. */
    static void part(Framebuffer from, int x, int y, int w, int h, SimpleFramebuffer to) { copy(from, x, y, w, h, to, true); }

    private static void copy(Framebuffer from, int x, int y, int w, int h, SimpleFramebuffer to, boolean opaque) {
        if (read == 0) { read = GL30.glGenFramebuffers(); draw = GL30.glGenFramebuffers(); }
        int readBefore = GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING), drawBefore = GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING);
        GlStateManager._disableScissorTest(); // it would cut the copy as well
        attach(GL30.GL_READ_FRAMEBUFFER, read, id(from));
        attach(GL30.GL_DRAW_FRAMEBUFFER, draw, id(to));
        GL30.glBlitFramebuffer(x, y, x + w, y + h, 0, 0, to.textureWidth, to.textureHeight, GL11.GL_COLOR_BUFFER_BIT, GL11.GL_LINEAR);
        if (opaque) fillAlpha();
        attach(GL30.GL_READ_FRAMEBUFFER, read, 0); // or the textures would not be freed
        attach(GL30.GL_DRAW_FRAMEBUFFER, draw, 0);
        GlStateManager._glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, readBefore);
        GlStateManager._glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, drawBefore);
    }

    private static void fillAlpha() {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            var mask = stack.malloc(4);
            GL11.glGetBooleanv(GL11.GL_COLOR_WRITEMASK, mask);
            GL11.glColorMask(false, false, false, true);
            GL30.glClearBufferfv(GL11.GL_COLOR, 0, stack.floats(0, 0, 0, 1));
            GL11.glColorMask(mask.get(0) != 0, mask.get(1) != 0, mask.get(2) != 0, mask.get(3) != 0);
        }
    }

    private static void attach(int which, int framebuffer, int texture) {
        GlStateManager._glBindFramebuffer(which, framebuffer);
        GL30.glFramebufferTexture2D(which, GL30.GL_COLOR_ATTACHMENT0, GL11.GL_TEXTURE_2D, texture, 0);
    }

    private static int id(Framebuffer fb) {
        //? if >=1.21.5
        return ((GlTexture) fb.getColorAttachment()).getGlId();
        //? else
        //- return dev.craftphone.compat.GlDevice.color(fb).id();
        //? end
    }
}
