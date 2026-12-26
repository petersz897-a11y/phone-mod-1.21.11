//? file <1.21.5
package dev.craftphone.compat;

import java.nio.ByteBuffer;
import org.lwjgl.opengl.GL15;

/** Minecraft's own class of this name, over a plain OpenGL buffer that pixels are read back through. Render thread only. */
public final class GpuBuffer implements AutoCloseable {
    public interface ReadView extends AutoCloseable {
        ByteBuffer data();
        @Override void close();
    }

    final int id = GL15.glGenBuffers();
    private final int size;
    private boolean closed;

    GpuBuffer(int size) { this.size = size; }
    public int size() { return size; }
    public boolean isClosed() { return closed; }

    @Override public void close() {
        if (closed) return;
        closed = true;
        GL15.glDeleteBuffers(id);
    }
}
